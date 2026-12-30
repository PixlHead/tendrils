#!/usr/bin/env python3
"""Two players, two homes and the hub, through the real proxy: visits, refusals and invitations."""
import sys, time
import plugin
from stack import Checks, Client, Database, DRIVER, Failure, JAR, Proxy, Server, player_id

things = []
check = Checks()


def run():
    db = Database(); things.append(db); db.start()
    hub = Server("hub", 25701, [JAR, DRIVER], properties={"level-type": "tendrils\\:hub"}).behind_proxy()
    home1 = Server("home-1", 25702, [JAR, DRIVER]).behind_proxy()
    home2 = Server("home-2", 25703, [JAR, DRIVER]).behind_proxy()
    servers = [hub, home1, home2]
    things.extend(servers)
    for s in servers:
        s.start(wait=False)
    for s in servers:
        s.wait_started()
    proxy = Proxy(servers, plugins=[plugin.OUTPUT]); things.append(proxy); proxy.start()
    alex, steve = Client("Alex", 25599, 77), Client("Steve", 25598, 78)
    things.extend([alex, steve])
    for c in (alex, steve):
        c.start()
        check(c.connect(proxy.port)["playing"], f"{c.player} joins")
        hub.wait_log(f"{c.player} joined the game", 10)
        time.sleep(1)
    hub.command("tendrils home assign home-1 Alex", "now belongs to Alex")
    hub.command("tendrils home assign home-2 Steve", "now belongs to Steve")
    floor = hub.hub_spawn()[1]

    def go(client, command, server):
        after = len(server.log())
        client.send(f"command {command}")
        server.wait_log(f"{client.player} joined the game", 60, after)
        return client.wait("the world", lambda s: s["playing"] and s["screen"] is None, 60)

    def told(client, text, seconds=20):
        return client.wait(f"'{text}'", lambda s: any(text in c for c in s["chat"]), seconds)

    def in_hub(client):
        return client.wait("the hub", lambda s: s["playing"] and s["screen"] is None and abs(s["y"] - floor) < 2, 40)

    # portal_check.py tests the real way home. Here, Alex takes the operator's shortcut.
    hub.command("op Alex", "Made Alex a server operator")
    go(alex, "home", home1)
    check(True, "/home leads operators home")
    home1.command("fill 100 -61 100 110 -61 110 stone")
    home1.command("tp Alex 105.5 -60 105.5 90 0")
    alex.wait("the visitor spot", lambda s: abs(s["x"] - 105.5) < 1)
    alex.send("command home spot")
    told(alex, "Visitors will arrive here")
    home1.command("tp Alex 0.5 -60 0.5")

    steve.send("command visit Alex")
    told(steve, "You need an invitation from Alex")
    check(True, "a visit without an invitation is refused")
    steve.send("command visit Nobody")
    told(steve, "Nobody called Nobody")
    steve.chat.clear()
    before = len(home1.log())
    hub.command("citest connect Steve home-1")
    told(steve, "You need an invitation to visit this home")
    s = in_hub(steve)
    time.sleep(2)
    check(steve.send("state")["playing"] and "Steve joined" not in home1.log()[before:],
          "if the hub sends a stranger anyway, the home refuses, and they stay in the hub", s)

    alex.send("command home invite Steve")
    steve.chat.clear()
    steve.send("command visit Alex")
    told(steve, "Alex hasn't opened a portal to their world yet")
    check(True, "nobody can visit a world before its owner has opened a portal to it")
    db.sql(f"INSERT INTO portals (owner) VALUES ('{player_id('Alex')}')")
    alex.send("command home invite Steve")
    told(alex, "Invited Steve")
    told(steve, "Alex invited you to their home. Type /visit Alex")
    check(True, "the guest hears about the invitation on another server")
    s = go(steve, "visit Alex", home1)
    check(abs(s["x"] - 105.5) < 1 and abs(s["z"] - 105.5) < 1, "a guest arrives at the visitor spot", s)

    before = len(hub.log())
    alex.send("command home untrust Steve")
    told(alex, "Steve can't visit you anymore")
    hub.wait_log("Steve joined the game", 30, before)
    in_hub(steve)
    check(True, "taking the invitation back sends the guest to the hub")

    alex.send("command home trust Steve")
    told(steve, "Alex trusts you")
    go(alex, "hub", hub)
    s = go(steve, "visit Alex", home1)
    check(True, "a trusted friend can visit while the owner is away")
    s = go(alex, "home", home1)
    check(abs(s["x"] - 0.5) < 1, "the owner comes back to where they were, not to the visitor spot", s)

    # A home that goes down must not take its players off the network.
    before = len(hub.log())
    home1.kill()
    hub.wait_log("Steve joined the game", 40, before)
    hub.wait_log("Alex joined the game", 40, before)
    in_hub(alex), in_hub(steve)
    check(True, "when a home crashes, everyone in it lands in the hub")
    alex.chat.clear()
    alex.send("command home")
    time.sleep(5)
    s = alex.send("state")
    check(s["playing"] and s["chat"], "/home while it's down: a message, and you stay in the hub", s)
    print("     " + repr(s["chat"]))
    check.finish()


try:
    run()
    print("PASS")
except Failure as e:
    sys.exit(f"FAILED: {e}")
finally:
    for t in things:
        t.kill()
