#!/usr/bin/env python3
"""One player switches between the hub and a home through the real proxy, again and again.

  ci/switching.py [switches]
"""
import sys, time
import downloads, plugin
from stack import Checks, Client, Database, DRIVER, Failure, JAR, Proxy, Server

switches = int(sys.argv[1]) if len(sys.argv) > 1 else 20
things = []
check = Checks()


def run():
    db = Database(); things.append(db); db.start()
    hub = Server("hub", 25701, [JAR, DRIVER], properties={"level-type": "tendrils\\:hub"}).behind_proxy()
    home = Server("home-1", 25702, [JAR, DRIVER]).behind_proxy()
    things.extend([hub, home])
    hub.start(wait=False), home.start(wait=False)
    hub.wait_started(), home.wait_started()
    proxy = Proxy([hub, home], plugins=[plugin.OUTPUT]); things.append(proxy); proxy.start()
    client = Client("Alex"); things.append(client); client.start()

    s = client.connect(proxy.port)
    check(s["playing"], "joins the hub through the proxy", s)
    hub.wait_log("Alex joined the game", 10)
    # The mod must see the real ID that the proxy passes on.
    hub.command("op Alex", "Made Alex a server operator")      # for the shortcuts, which save walking
    time.sleep(1)
    client.send("command tendrils go home")
    client.wait("no home yet", lambda s: any("don't have your own world" in c for c in s["chat"]))
    hub.command("tendrils home assign home-1 Alex", "now belongs to Alex")

    def switch(times):
        slowest = 0
        for n in range(times):
            there, command = (home, "tendrils go home") if n % 2 == 0 else (hub, "tendrils go hub")
            after, start = len(there.log()), time.time()
            client.send(f"command {command}")
            there.wait_log("Alex joined the game", 60, after)
            client.wait("the new world", lambda s: s["playing"] and s["screen"] is None, 60)
            slowest = max(slowest, time.time() - start)
        check(True, f"{times} switches without a disconnect, the slowest took {slowest:.1f} s")

    client.send("command tendrils go home")
    home.wait_log("Alex joined the game", 60)
    home.command("op Alex", "Made Alex a server operator")     # it only knows players who have been there
    client.send("command tendrils go hub")
    client.wait("the hub", lambda s: s["playing"] and s["screen"] is None and s["y"] > 0, 60)
    switch(switches // 2 * 2)          # always ends in the hub
    # Minecraft used to drop about 1 in 200 switches: see ClientProtocolMixin. This makes it every one.
    client.send("slowswitch")
    switch(6)
    lost = [l for l in proxy.log().splitlines() if "[connected player] Alex" in l and "disconnected" in l]
    check(not lost, "the proxy never lost the player", lost)
    check("Removed the /server command" in proxy.log(), "the proxy plugin is loaded")

    client.chat.clear()
    client.send("command server home-1")
    time.sleep(3)
    s = client.wait("staying in the hub", lambda s: s["playing"])
    check(any("Unknown" in c for c in s["chat"]) and s["playing"], "/server doesn't exist", s["chat"])

    check(client.connect(proxy.port)["playing"], "joining works too when the client is slow")

    # Straight to a game server, past the proxy.
    s = client.connect(hub.port)
    check(not s["playing"], "a game server refuses players who don't come through the proxy", s)
    print("     " + repr(s.get("disconnected")))
    check.finish()


try:
    run()
    print("PASS")
except Failure as e:
    sys.exit(f"FAILED: {e}")
finally:
    for t in things:
        t.kill()
