#!/usr/bin/env python3
"""Two players, two homes and the hub, through the real proxy: friends with a charm, and raiders without."""
import sys, time
import plugin
from stack import Checks, Client, Database, DRIVER, Failure, JAR, Proxy, Server, player_id

things = []
check = Checks()
ALEX = player_id("Alex")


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
    x, y, z = hub.hub_spawn()
    bx, by, bz = home1.way_back()
    # A place outside spawn, on ground that we know.
    px, pz = x + 30, z
    hub.command(f"fill {px - 5} {y - 1} {pz - 5} {px + 9} {y - 1} {pz + 5} end_stone")
    hub.command(f"fill {px - 5} {y} {pz - 5} {px + 9} {y + 5} {pz + 5} air")

    def told(client, text, seconds=20):
        return client.wait(f"'{text}'", lambda s: any(text in c for c in s["chat"]), seconds)

    def step_in(server, client, x, y, z):
        client.chat.clear()
        server.command(f"tp {client.player} {x + 0.5} {y} {z + 3.5}")
        client.wait("stepping out", lambda s: abs(s["z"] - z - 3.5) < 1)      # a busy server may take both steps at once
        time.sleep(0.7)
        server.command(f"tp {client.player} {x + 0.5} {y} {z + 0.5}")

    def arrives(client, server, after):
        server.wait_log(f"{client.player} joined the game", 60, after)
        return client.wait("the world", lambda s: s["playing"] and s["screen"] is None, 60)

    def go(client, there, server, *portal):
        after = len(there.log())
        step_in(server, client, *portal)
        return arrives(client, there, after)

    def use(client, item, bx, by, bz):
        hub.command(f"tp {client.player} {bx + 0.5} {y} {pz + 2.5} 180 30")
        if item:
            hub.command(f"item replace entity {client.player} hotbar.0 with {item}")
        time.sleep(1)
        client.chat.clear()
        client.send(f"use {bx} {by} {bz}")

    def turned_away(client, text, why):
        step_in(hub, client, *portal)
        told(client, text)
        check(client.send("state")["playing"], why)

    use(alex, "tendrils:rift_key", px, y - 1, pz)
    told(alex, "The portal to your world is open")
    portal = px, y, pz

    # ---- a stranger ----
    turned_away(steve, "only opens for whoever carries a Rift Charm", "without raids, a stranger can't go through")
    steve.chat.clear()
    before = len(home1.log())
    hub.command("citest connect Steve home-1")
    told(steve, "The only way into that world is its portal")
    time.sleep(2)
    check(steve.send("state")["playing"] and "Steve joined" not in home1.log()[before:],
          "if the hub sends a stranger anyway, the home refuses, and they stay in the hub")

    # ---- a friend ----
    use(steve, "tendrils:rift_charm", *portal)
    told(steve, "This isn't your portal")
    check(True, "nobody can make a charm for someone else's portal")
    turned_away(steve, "only opens for whoever carries a Rift Charm", "an empty charm opens nothing")
    use(alex, "tendrils:rift_charm", *portal)
    told(alex, "Whoever carries this charm can go through")
    hub.command("item replace entity Steve hotbar.0 from entity Alex hotbar.0")
    hub.command("clear Alex")
    alex.send("leave")
    time.sleep(1)
    db.sql(f"UPDATE players SET last_seen = CURRENT_TIMESTAMP - INTERVAL 1 HOUR WHERE id = '{ALEX}'")
    s = go(steve, home1, hub, *portal)
    check(abs(s["x"] - bx - 0.5) < 1 and abs(s["z"] - bz - 0.5) < 1, "with a charm, a friend can visit while the owner is away", s)
    s = go(steve, hub, home1, bx, by, bz)
    check(True, "and leaves through the portal there")

    alex.connect(proxy.port)
    use(alex, "tendrils:rift_key", px + 4, y - 1, pz)
    told(alex, "its charms are useless now")
    portal = px + 4, y, pz
    turned_away(steve, "only opens for whoever carries a Rift Charm", "a new portal makes old charms useless")

    # ---- raids ----
    config = hub.dir / "config/tendrils-common.toml"
    text = config.read_text()
    check("raids = false" in text, "raids are off at first")
    config.write_text(text.replace("raids = false", "raids = true"))
    time.sleep(5)
    alex.chat.clear()
    s = go(steve, home1, hub, *portal)
    told(steve, "The portal is the only way out")
    told(alex, "Steve has come through your portal without a charm")
    check(abs(s["x"] - bx - 0.5) < 1, "with raids on, anyone can go through, and the owner hears about it in the hub", s)
    steve.chat.clear()
    steve.send("command list")
    told(steve, "Commands don't work in someone else's world")
    steve.chat.clear()
    steve.send("command msg Steve hello")
    told(steve, "hello")
    check(True, "raiders can talk, but not use other commands")
    steve.send("claim")
    go(alex, home1, hub, *portal)
    alex.send("claim")
    home1.wait_log("CITEST claim from Alex", 10)
    time.sleep(1)
    check("CITEST claim from Steve" not in home1.log(), "the owner can claim land at home, a raider can't")
    before = len(hub.log())
    home1.command("kill Steve")
    steve.wait("dying", lambda s: s.get("health") == 0)
    steve.send("respawn")
    arrives(steve, hub, before)
    check(True, "a raider who dies is back in the hub")

    go(steve, home1, hub, *portal)
    alex.send("leave")
    home1.wait_log("Alex left the game", 20)
    time.sleep(12)
    check(steve.send("state")["playing"] and "Steve left" not in home1.log()[-300:], "a raid goes on when the owner leaves")
    before = len(hub.log())
    db.sql(f"UPDATE players SET last_seen = CURRENT_TIMESTAMP - INTERVAL 6 MINUTE WHERE id = '{ALEX}'")
    arrives(steve, hub, before)
    check(True, "but ends when they've been away for 5 minutes")
    turned_away(steve, "It only opens while they're online", "nobody can start a raid while the owner is away")

    # ---- a home that goes down ----
    before = len(home1.log())
    alex.connect(proxy.port)
    arrives(alex, home1, before)
    check(True, "the owner logged out at home, and is back there")
    home1.command("give Alex diamond 7", "Gave")
    home1.command("save-all flush", "Saved the game", 30)
    home1.kill()
    s = alex.wait("being refused", lambda s: "disconnected" in s, 60)
    check("still in home-1" in s["disconnected"], "when a home crashes, whoever was in it has to wait, because it has their items", s["disconnected"])
    db.sql(f"UPDATE players SET last_seen = CURRENT_TIMESTAMP WHERE id = '{ALEX}'")
    s = step_in(hub, steve, *portal)
    s = told(steve, "isn't running right now")
    check(s["playing"], "nobody else can go there, and they stay in the hub", s)
    home1.start()
    time.sleep(2)
    check(alex.connect(proxy.port)["playing"], "once it runs again, they can join")
    home1.wait_log("Alex joined the game", 20)
    check(home1.test("items entity Alex container.* diamond[count=7]"), "and are back there with their items")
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
