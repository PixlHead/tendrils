#!/usr/bin/env python3
"""Uses a real client to try to leave the hub, and to damage its spawn."""
import sys, time
from stack import Checks, Client, Database, DRIVER, Failure, JAR, Server, player_id

things = []
check = Checks()
NAME = "Alex"
HUB = {"level-type": "tendrils\\:hub"}


def near_spawn(s):
    return s["playing"] and s["dimension"] == "minecraft:overworld" and abs(s["x"] - 0.5) < 3 and abs(s["z"] - 0.5) < 3 \
        and abs(s["y"] - 65) < 2


def stays(client, hub, what, action, seconds=3, setup="tp Alex 0.5 65 0.5"):
    hub.command(setup)
    time.sleep(0.5)
    action()
    end, seen = time.time() + seconds, set()
    while time.time() < end:
        s = client.send("state")
        seen.add(s.get("dimension"))
        time.sleep(0.1)
    check(seen == {"minecraft:overworld"}, f"no way out: {what}", seen)


def run():
    db = Database(); things.append(db); db.start()
    client = Client(NAME); things.append(client); client.start()

    # A save from before Tendrils: the player logged out in the Nether.
    early = Server("home-9", 25701, [JAR, DRIVER], properties=HUB); things.append(early); early.start()
    early.wait_log("Transfers are ready", 30)
    db.sql(f"INSERT INTO homes VALUES ('home-9', '{player_id(NAME)}')")      # or its door stays shut
    client.connect(early.port)
    early.command(f"gamemode creative {NAME}")
    early.command(f"execute in minecraft:the_nether run tp {NAME} 0 100 0", "Teleported")
    client.wait("the Nether", lambda s: s["playing"] and s["dimension"] == "minecraft:the_nether")
    early.command(f"gamemode survival {NAME}")
    client.send("leave")
    early.stop()
    db.sql("DELETE FROM homes")

    # The same world, now as the hub.
    (early.dir / "world").rename(things[0].dir.parent / "old-world")
    hub = Server("hub", 25702, [JAR, DRIVER], properties=HUB); things.append(hub)
    (things[0].dir.parent / "old-world").rename(hub.dir / "world")
    hub.start()
    db.sql("UPDATE servers SET saved_epoch = 0")
    check("isn't empty" not in hub.log(), "the hub's world is empty")
    s = client.connect(hub.port)
    s = client.wait("the hub's spawn", near_spawn)
    check(True, "someone who logged out in another dimension comes back at spawn")
    s = client.wait("a welcome", lambda s: any("Welcome to the hub" in c for c in s["chat"]))
    s = client.wait("being told about homes", lambda s: any("don't have your own world" in c for c in s["chat"]))
    check(True, "first join: welcome and what to do next")
    check(hub.test("block 0 64 0 minecraft:sea_lantern") and hub.test("block 12 64 11 minecraft:polished_deepslate"),
          "the spawn platform was built")
    check(hub.test("block 40 64 40 minecraft:air") and hub.test("block 0 0 0 minecraft:air"), "around it is nothing")

    # ---- ways out ----
    for dimension in ("the_nether", "the_end"):
        stays(client, hub, f"a command to {dimension}",
              lambda: hub.command(f"execute in minecraft:{dimension} run tp {NAME} 0 100 0"))
    stays(client, hub, "a Nether portal", lambda: hub.command(f"execute at {NAME} run setblock ~ ~ ~ minecraft:nether_portal"), 7)
    hub.command("fill -1 65 -1 1 68 1 air")
    stays(client, hub, "an End portal", lambda: hub.command(f"execute at {NAME} run setblock ~ ~ ~ minecraft:end_portal"))
    hub.command("fill -1 65 -1 1 68 1 air")
    stays(client, hub, "an End gateway", lambda: hub.command(f"execute at {NAME} run setblock ~ ~ ~ minecraft:end_gateway"))
    hub.command("fill -1 65 -1 1 68 1 air")
    # A lit frame must not turn into a portal.
    for blocks in ("60 64 0 63 68 0 obsidian", "61 65 0 62 67 0 air"):
        hub.command(f"fill {blocks}")
    hub.command("setblock 61 65 0 fire")
    time.sleep(1)
    check(not hub.test("block 61 66 0 minecraft:nether_portal"), "a portal frame doesn't light")
    hub.command("summon item 0.5 66 0.5 {Item:{id:'minecraft:diamond',count:1},PickupDelay:32767s,Tags:['probe']}")
    hub.command("execute in minecraft:the_nether run tp @e[tag=probe] 0 100 0")
    time.sleep(0.5)
    check(hub.test("entity @e[tag=probe,x=-20,y=0,z=-20,dx=40,dy=200,dz=40]"), "items can't leave either, and aren't lost")
    hub.command("kill @e[type=item]")

    # ---- coming back ----
    hub.command(f"give {NAME} minecraft:diamond 5")
    client.wait("the diamonds", lambda s: s["items"].get("minecraft:diamond") == 5)
    hub.command(f"tp {NAME} 200 10 200")
    s = client.wait("being caught", near_spawn, 30)
    check(s["health"] > 0 and s["items"].get("minecraft:diamond") == 5, "falling into the void costs nothing", s)
    hub.command(f"spawnpoint {NAME} 90 70 90")       # not a bed, so not valid
    hub.command(f"kill {NAME}")
    client.wait("death", lambda s: s.get("health") == 0)
    client.send("respawn")
    client.wait("respawning at spawn", near_spawn)
    check(True, "death leads back to spawn")

    # ---- the protected spawn ----
    hub.command("kill @e[type=item]")
    hub.command("setblock 2 65 0 minecraft:tnt")       # breaks in one hit
    client.send("break 2 65 0")
    time.sleep(1)
    check(hub.test("block 2 65 0 minecraft:tnt"), "spawn: a player can't break a block")

    def use(item, x, y, z):
        hub.command(f"item replace entity {NAME} hotbar.0 with {item}")
        client.wait("the item", lambda s: item in s["items"])
        time.sleep(0.2)
        client.send(f"use {x} {y} {z}")
        time.sleep(0.7)

    use("minecraft:dirt", 1, 64, 1)
    check(hub.test("block 1 65 1 minecraft:air"), "spawn: can't place a block")
    hub.command(f"tp {NAME} 0.5 65 0.5 0 60")
    time.sleep(0.5)
    hub.command(f"item replace entity {NAME} hotbar.0 with minecraft:water_bucket")
    client.wait("the bucket", lambda s: "minecraft:water_bucket" in s["items"])
    client.send("useitem")
    time.sleep(0.7)
    check(not hub.test(f"entity @a[nbt={{Inventory:[{{id:'minecraft:bucket'}}]}}]"), "spawn: can't empty a bucket")
    use("minecraft:flint_and_steel", 2, 65, 0)
    check(hub.test("block 2 65 0 minecraft:tnt"), "spawn: can't light TNT")
    hub.command("setblock 2 65 0 air")
    hub.command("setblock 0 65 2 minecraft:stone_button[face=floor]")
    client.send("use 0 65 2")
    time.sleep(0.3)
    check(hub.test("block 0 65 2 minecraft:stone_button[powered=true]"), "spawn: buttons still work")
    hub.command("summon tnt 5 66 5 {fuse:1}")
    time.sleep(1.5)
    check(hub.test("block 5 64 5 minecraft:smooth_stone"), "spawn: explosions break nothing")
    hub.command("fill 49 63 -10 60 63 10 stone")
    hub.command("setblock 50 64 0 water")
    time.sleep(4)
    check(hub.test("block 49 64 0 minecraft:water") and not hub.test("block 48 64 0 minecraft:water"),
          "spawn: water stops at the border")
    hub.command("fill 49 63 -10 60 70 10 air")
    hub.command("setblock 50 70 0 minecraft:piston[facing=west]")
    hub.command("setblock 49 70 0 stone")
    hub.command("setblock 51 70 0 redstone_block")
    time.sleep(1)
    check(hub.test("block 49 70 0 stone") and hub.test("block 48 70 0 air"), "spawn: pistons can't push in")

    # ---- further out, everyone can build ----
    hub.command("fill 80 63 -3 90 63 3 stone")
    hub.command(f"tp {NAME} 85.5 64 0.5")
    client.wait("the building area", lambda s: abs(s["x"] - 85.5) < 1)
    use("minecraft:dirt", 86, 63, 1)
    check(hub.test("block 86 64 1 minecraft:dirt"), "outside spawn: can place a block")
    hub.command("setblock 84 64 0 minecraft:tnt")
    time.sleep(0.3)
    client.send("break 84 64 0")
    time.sleep(1)
    check(hub.test("block 84 64 0 minecraft:air"), "outside spawn: can break a block")

    # ---- the owner can still decorate ----
    hub.command(f"op {NAME}")
    hub.command(f"gamemode creative {NAME}")
    hub.command(f"tp {NAME} 0.5 65 0.5")
    client.wait("spawn", near_spawn)
    use("minecraft:dirt", 1, 64, 1)
    check(hub.test("block 1 65 1 minecraft:dirt"), "operators in creative can change spawn")
    hub.stop()
    check.finish()


try:
    run()
    print("PASS")
except Failure as e:
    sys.exit(f"FAILED: {e}")
finally:
    for t in things:
        t.kill()
