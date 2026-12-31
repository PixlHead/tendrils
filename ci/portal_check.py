#!/usr/bin/env python3
"""The way home, through the real proxy: ore, key, portal, and who may go through it."""
import sys, time
import plugin
from stack import Checks, Client, Database, DRIVER, Failure, JAR, Proxy, Server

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
    alex, steve = Client("Alex", 25599, 77), Client("Steve", 25598, 78)
    things.extend([alex, steve])
    for c in (alex, steve):
        c.start()
        check(c.connect(proxy.port)["playing"], f"{c.player} joins")
        hub.wait_log(f"{c.player} joined the game", 10)
    x, y, z = hub.hub_spawn()

    def told(client, text, seconds=20):
        return client.wait(f"'{text}'", lambda s: any(text in c for c in s["chat"]), seconds)

    def keys(client):
        return client.send("state")["items"].get("tendrils:rift_key", 0)

    def arrives(client, server, after):
        server.wait_log(f"{client.player} joined the game", 60, after)
        return client.wait("the world", lambda s: s["playing"] and s["screen"] is None, 60)

    # ---- the work ----
    hub.command("gamerule commandModificationBlockLimit 9999999")
    found = hub.command(f"fill {x - 64} -64 {z - 64} {x + 63} 0 {z + 63} stone replace tendrils:rift_ore",
                        r"Successfully filled (\d+)|No blocks", 30)
    check(int(found[1] or 0) > 60, f"Rift Ore is in the ground: {found[1]} blocks in 64 chunks around spawn")
    hub.command(f"setblock {x} {y + 20} {z} tendrils:rift_ore")
    hub.command(f"loot give Alex mine {x} {y + 20} {z} minecraft:iron_pickaxe")
    alex.wait("a shard", lambda s: s["items"].get("tendrils:rift_shard", 0) >= 1)
    check(True, "the ore drops shards")
    hub.command(f"setblock {x} {y + 20} {z} air")
    hub.command("recipe give Alex tendrils:rift_key", r"Unlocked 1 recipe")
    check(True, "there's a recipe for the key")

    # ---- no shortcuts ----
    hub.command("give Alex tendrils:rift_key")
    alex.wait("the key", lambda s: s["items"].get("tendrils:rift_key") == 1)
    # A place outside spawn, on ground that we know.
    px, pz = x + 30, z
    hub.command(f"fill {px - 5} {y - 1} {pz - 5} {px + 5} {y - 1} {pz + 5} end_stone")
    hub.command(f"fill {px - 5} {y} {pz - 5} {px + 5} {y + 5} {pz + 5} air")

    def use_key(bx, by, bz):
        hub.command("item replace entity Alex hotbar.0 with tendrils:rift_key")
        time.sleep(0.5)
        alex.chat.clear()
        alex.send(f"use {bx} {by} {bz}")

    hub.command("clear Alex")
    use_key(x + 1, y - 1, z)
    told(alex, "Spawn is protected")
    check(keys(alex) == 1, "no portal at spawn, and the key isn't lost")
    hub.command(f"tp Alex {px + 0.5} {y} {pz + 3.5} 180 30")
    time.sleep(1)
    use_key(px, y - 1, pz)
    told(alex, "You don't have your own world yet")
    check(keys(alex) == 1, "a player without a world keeps the key")

    hub.command("tendrils home assign home-1 Alex", "now belongs to Alex")
    alex.send("command home")
    told(alex, "The only way home is through a portal")
    check(True, "/home is no shortcut")
    steve.send("command visit Alex")
    told(steve, "need an invitation")

    # ---- the portal ----
    use_key(px, y - 1, pz)
    told(alex, "The portal to your world is open")
    time.sleep(0.5)
    check(keys(alex) == 0, "opening a portal uses up the key")
    check(hub.test(f"block {px} {y} {pz} tendrils:home_portal[half=lower]")
          and hub.test(f"block {px} {y + 1} {pz} tendrils:home_portal[half=upper]"), "the portal is there")
    alex.screenshot("portal")
    hub.command(f"summon tnt {px} {y} {pz + 1} {{fuse:1}}")
    hub.command(f"tp Steve {px + 0.5} {y} {pz + 2.5}")
    steve.wait("the portal", lambda s: abs(s["x"] - px - 0.5) < 1)
    steve.send(f"mine 100 {px} {y} {pz}")
    steve.wait("letting go", lambda s: s["screen"] is None, 20)
    time.sleep(1)
    check(hub.test(f"block {px} {y} {pz} tendrils:home_portal"), "neither TNT nor another player can break it")
    hub.command(f"fill {px - 5} {y - 1} {pz - 5} {px + 5} {y - 1} {pz + 5} end_stone")      # the TNT took the floor

    before = len(home.log())
    hub.command(f"tp Alex {px + 0.5} {y} {pz + 0.5}")
    arrives(alex, home, before)
    check(True, "stepping in leads home")
    before = len(hub.log())
    alex.send("command hub")
    s = arrives(alex, hub, before)
    time.sleep(4)
    s = alex.wait("staying", lambda s: s["playing"])
    check(abs(s["x"] - px - 0.5) < 1 and abs(s["y"] - y) < 1 and not hub.log()[before:].count("Alex left"),
          "/hub leads back, and the portal under your feet doesn't take you away again", s)
    before = len(home.log())
    hub.command(f"tp Alex {px + 0.5} {y} {pz + 3.5}")
    time.sleep(0.5)
    hub.command(f"tp Alex {px + 0.5} {y} {pz + 0.5}")
    arrives(alex, home, before)
    check(True, "the portal keeps working")

    # ---- friends ----
    steve.chat.clear()
    hub.command(f"tp Steve {px + 0.5} {y} {pz + 0.5}")
    told(steve, "This portal leads to Alex's world. You need an invitation")
    check(steve.send("state")["playing"], "a stranger can't go through")
    alex.send("command home trust Steve")
    told(steve, "Alex trusts you")
    hub.command(f"tp Steve {px + 0.5} {y} {pz + 3.5}")
    time.sleep(0.5)
    before = len(home.log())
    hub.command(f"tp Steve {px + 0.5} {y} {pz + 0.5}")
    arrives(steve, home, before)
    check(True, "a friend can")

    # ---- breaking it ----
    before = len(hub.log())
    alex.send("command hub")
    arrives(alex, hub, before)
    hub.command("clear Alex")
    hub.command(f"tp Alex {px + 0.5} {y} {pz + 2.5}")
    alex.wait("the portal", lambda s: abs(s["z"] - pz - 2.5) < 0.5)
    time.sleep(1)
    alex.chat.clear()
    alex.send(f"mine 20 {px} {y + 1} {pz}")
    told(alex, "You get the Rift Key back")
    alex.wait("letting go", lambda s: s["screen"] is None, 20)
    time.sleep(3)
    check(hub.test(f"block {px} {y} {pz} tendrils:home_portal"), "hitting it for a second doesn't break it")
    hub.command("kill @e[type=item]")      # what the TNT left
    alex.send(f"mine 100 {px} {y + 1} {pz}")
    alex.wait("letting go", lambda s: s["screen"] is None, 20)
    time.sleep(1)
    check(hub.test(f"block {px} {y} {pz} air") and hub.test(f"block {px} {y + 1} {pz} air"),
          "its owner can break it, and both halves go")
    check(keys(alex) == 1 and not hub.test(f"entity @e[type=item,x={px},y={y},z={pz},distance=..10]"),
          "exactly one key comes back")
    before = len(hub.log())
    steve.send("command hub")
    arrives(steve, hub, before)
    hub.command("clear Steve")
    hub.command("item replace entity Steve hotbar.0 from entity Alex hotbar.0")
    hub.command(f"tp Steve {px + 0.5} {y} {pz + 3.5}")
    steve.wait("the key", lambda s: s["items"].get("tendrils:rift_key") == 1 and abs(s["z"] - pz - 3.5) < 0.5)
    steve.send(f"use {px} {y - 1} {pz}")
    told(steve, "This key is locked to Alex")
    check(keys(steve) == 1 and hub.test(f"block {px} {y} {pz} air"), "a friend can't use that key")
    alex.chat.clear()
    alex.send(f"use {px} {y - 1} {pz}")
    told(alex, "The portal to your world is open")
    time.sleep(0.5)
    check(keys(alex) == 0, "its owner can, and it's used up again")
    before = len(home.log())
    hub.command(f"tp Alex {px + 0.5} {y} {pz + 0.5}")
    arrives(alex, home, before)
    check(True, "the new portal works")

    home.command("item replace entity Alex hotbar.0 with tendrils:rift_key")
    alex.wait("a key at home", lambda s: s["items"].get("tendrils:rift_key") == 1)
    home.command("tp Alex 0.5 -60 0.5")
    time.sleep(0.5)
    alex.send("use 1 -61 1")
    told(alex, "only works in the shared world")
    check(keys(alex) == 1, "keys do nothing at home")
    check.finish()


try:
    run()
    print("PASS")
except Failure as e:
    sys.exit(f"FAILED: {e}")
finally:
    for t in things:
        t.kill()
