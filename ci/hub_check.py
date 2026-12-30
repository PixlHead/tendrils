#!/usr/bin/env python3
"""Uses a real client to try to leave the hub, and to damage its spawn."""
import re, sys, time
from stack import Checks, Client, Database, DRIVER, Failure, JAR, Server, player_id

things = []
check = Checks()
NAME = "Alex"
HUB = {"level-type": "tendrils\\:hub"}


spawn = (0, 65, 0)


def near_spawn(s):
    return s["playing"] and s["dimension"] == "minecraft:overworld" and abs(s["x"] - spawn[0] - 0.5) < 3 \
        and abs(s["z"] - spawn[2] - 0.5) < 3 and abs(s["y"] - spawn[1]) < 2


def at(text):
    """Turns every "x y z", counted from the middle of the platform, into real coordinates."""
    def real(match):
        return " ".join(f"{float(n) + s:g}" for n, s in zip(match[0].split(), spawn))
    return re.sub(r"(?<![\w.~-])-?[\d.]+ -?[\d.]+ -?[\d.]+(?![\w.])", real, text)


def stays(client, hub, what, action, seconds=3, setup="tp Alex 0.5 0 0.5"):
    hub.command(at(setup))
    time.sleep(0.5)
    action()
    end, seen = time.time() + seconds, set()
    while time.time() < end:
        s = client.send("state")
        seen.add(s.get("dimension"))
        time.sleep(0.1)
    check(seen == {"minecraft:overworld"}, f"no way out: {what}", seen)


def run():
    global spawn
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
    check("isn't the barren one" not in hub.log(), "the hub's world is the barren one")
    spawn = hub.hub_spawn()
    s = client.connect(hub.port)
    s = client.wait("the hub's spawn", near_spawn)
    check(True, "someone who logged out in another dimension comes back at spawn")
    s = client.wait("a welcome", lambda s: any("Welcome to the barrens" in c for c in s["chat"]))
    s = client.wait("being told about homes", lambda s: any("still has to give you a world" in c for c in s["chat"]))
    check(True, "first join: welcome and what to do next")
    check(hub.test(at("block 0 -1 0 minecraft:sea_lantern")) and hub.test(at("block 8 -1 7 minecraft:polished_deepslate")),
          "the spawn platform was built")
    check(hub.test(at("biome 60 0 60 tendrils:barrens")), "around it are the barrens")
    hub.command("gamerule commandModificationBlockLimit 9999999")
    for block in ("water", "grass_block", "oak_leaves", "chest", "spawner"):
        found = hub.command(at(f"fill -60 -30 -60 60 40 60 air replace minecraft:{block}"), r"Successfully filled|No blocks", 20)
        check(found[0] == "No blocks", f"nothing friendly there: no {block}")

    x, _, z = spawn
    found = hub.command(f"fill {x - 60} -64 {z - 60} {x + 60} -55 {z + 60} air replace minecraft:bedrock",
                        r"Successfully filled|No blocks", 20)
    check(found[0] == "No blocks" and hub.test(f"block {x} -64 {z} minecraft:deepslate"),
          "the bottom is deepslate, without bedrock")

    # ---- ways out ----
    for dimension in ("the_nether", "the_end"):
        stays(client, hub, f"a command to {dimension}",
              lambda: hub.command(f"execute in minecraft:{dimension} run tp {NAME} 0 100 0"))
    stays(client, hub, "a Nether portal", lambda: hub.command(f"execute at {NAME} run setblock ~ ~ ~ minecraft:nether_portal"), 7)
    hub.command(at("fill -1 0 -1 1 3 1 air"))
    stays(client, hub, "an End portal", lambda: hub.command(f"execute at {NAME} run setblock ~ ~ ~ minecraft:end_portal"))
    hub.command(at("fill -1 0 -1 1 3 1 air"))
    stays(client, hub, "an End gateway", lambda: hub.command(f"execute at {NAME} run setblock ~ ~ ~ minecraft:end_gateway"))
    hub.command(at("fill -1 0 -1 1 3 1 air"))
    # A lit frame must not turn into a portal.
    for blocks in ("30 39 0 33 43 0 obsidian", "31 40 0 32 42 0 air"):
        hub.command(at(f"fill {blocks}"))
    hub.command(at("setblock 31 40 0 fire"))
    time.sleep(1)
    check(not hub.test(at("block 31 41 0 minecraft:nether_portal")), "a portal frame doesn't light")
    hub.command(at("summon item 0.5 1 0.5 ") + "{Item:{id:'minecraft:diamond',count:1},PickupDelay:32767s,Tags:['probe']}")
    hub.command("execute in minecraft:the_nether run tp @e[tag=probe] 0 100 0")
    time.sleep(0.5)
    check(hub.test(f"entity @e[tag=probe,x={spawn[0] - 20},y=0,z={spawn[2] - 20},dx=40,dy=200,dz=40]"), "items can't leave either, and aren't lost")
    hub.command("kill @e[type=item]")

    # ---- coming back ----
    hub.command(f"give {NAME} minecraft:diamond 5")
    client.wait("the diamonds", lambda s: s["items"].get("minecraft:diamond") == 5)
    hub.command(f"tp {NAME} 200 -90 200")
    s = client.wait("being caught", near_spawn, 30)
    check(s["health"] > 0 and s["items"].get("minecraft:diamond") == 5, "falling into the void costs nothing", s)
    hub.command(at(f"spawnpoint {NAME} 90 5 90"))       # not a bed, so not valid
    hub.command(f"kill {NAME}")
    client.wait("death", lambda s: s.get("health") == 0)
    client.send("respawn")
    client.wait("respawning at spawn", near_spawn)
    check(True, "death leads back to spawn")

    # ---- the protected spawn ----
    hub.command("kill @e[type=item]")
    hub.command(at("setblock 2 0 0 minecraft:tnt"))       # breaks in one hit
    client.send(at("break 2 0 0"))
    time.sleep(1)
    check(hub.test(at("block 2 0 0 minecraft:tnt")), "spawn: a player can't break a block")

    def use(item, x, y, z):
        hub.command(f"item replace entity {NAME} hotbar.0 with {item}")
        client.wait("the item", lambda s: item in s["items"])
        time.sleep(0.2)
        client.send(at(f"use {x} {y} {z}"))
        time.sleep(0.7)

    use("minecraft:dirt", 1, -1, 1)
    check(hub.test(at("block 1 0 1 minecraft:air")), "spawn: can't place a block")
    hub.command(at(f"tp {NAME} 0.5 0 0.5 0 60"))
    time.sleep(0.5)
    hub.command(f"item replace entity {NAME} hotbar.0 with minecraft:water_bucket")
    client.wait("the bucket", lambda s: "minecraft:water_bucket" in s["items"])
    client.send("useitem")
    time.sleep(0.7)
    check(not hub.test(f"entity @a[nbt={{Inventory:[{{id:'minecraft:bucket'}}]}}]"), "spawn: can't empty a bucket")
    use("minecraft:flint_and_steel", 2, 0, 0)
    check(hub.test(at("block 2 0 0 minecraft:tnt")), "spawn: can't light TNT")
    hub.command(at("setblock 2 0 0 air"))
    hub.command(at("setblock 0 0 2 minecraft:stone_button[face=floor]"))
    client.send(at("use 0 0 2"))
    time.sleep(0.3)
    check(hub.test(at("block 0 0 2 minecraft:stone_button[powered=true]")), "spawn: buttons still work")
    hub.command(at("summon tnt 5 1 5 ") + "{fuse:1}")
    time.sleep(1.5)
    check(hub.test(at("block 5 -1 5 minecraft:end_stone_bricks")), "spawn: explosions break nothing")
    hub.command(at("fill 17 40 -10 28 40 10 stone"))
    hub.command(at("setblock 18 41 0 water"))
    time.sleep(4)
    check(hub.test(at("block 17 41 0 minecraft:water")) and not hub.test(at("block 16 41 0 minecraft:water")),
          "spawn: water stops at the border")
    hub.command(at("fill 17 40 -10 28 47 10 air"))
    hub.command(at("setblock 18 47 0 minecraft:piston[facing=west]"))
    hub.command(at("setblock 17 47 0 stone"))
    hub.command(at("setblock 19 47 0 redstone_block"))
    time.sleep(1)
    check(hub.test(at("block 17 47 0 stone")) and hub.test(at("block 16 47 0 air")), "spawn: pistons can't push in")

    # ---- further out, everyone can build ----
    hub.command(at("fill 30 49 -3 40 49 3 stone"))
    hub.command(at(f"tp {NAME} 35.5 50 0.5"))
    client.wait("the building area", lambda s: abs(s["x"] - spawn[0] - 35.5) < 1)
    use("minecraft:dirt", 36, 49, 1)
    check(hub.test(at("block 36 50 1 minecraft:dirt")), "outside spawn: can place a block")
    hub.command(at("setblock 34 50 0 minecraft:tnt"))
    time.sleep(0.3)
    client.send(at("break 34 50 0"))
    time.sleep(1)
    check(hub.test(at("block 34 50 0 minecraft:air")), "outside spawn: can break a block")

    # ---- the owner can still decorate ----
    hub.command(f"op {NAME}")
    hub.command(f"gamemode creative {NAME}")
    hub.command(at(f"tp {NAME} 0.5 0 0.5"))
    client.wait("spawn", near_spawn)
    use("minecraft:dirt", 1, -1, 1)
    check(hub.test(at("block 1 0 1 minecraft:dirt")), "operators in creative can change spawn")
    hub.stop()
    hub.start()
    check(hub.hub_spawn() == spawn and hub.test(at("block 1 0 1 minecraft:dirt")), "a restart keeps spawn where and as it was")
    check.finish()


try:
    run()
    print("PASS")
except Failure as e:
    sys.exit(f"FAILED: {e}")
finally:
    for t in things:
        t.kill()
