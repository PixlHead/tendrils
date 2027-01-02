#!/usr/bin/env python3
"""Does a player keep exactly their items between servers?  ci/sync_check.py [switch|mods|crash|database] [times] [seed]

switch:   everything a player carries is the same after every switch, and what can't travel waits.
mods:     the same with Curios, Sophisticated Backpacks, AE2 cells and Refined Storage disks.
crash:    a server is killed around a switch. All diamonds, in chests and on the player, are counted before
          and after. A player who left a server has changed its world too, so both have to agree.
database: the database goes away at the worst moments, and a server stops normally with someone on it.
"""
import json, random, sys, threading, time
import downloads, plugin
from stack import Checks, Client, Database, DRIVER, DB_PORT, Failure, JAR, Proxy, Server, wait_for

what = sys.argv[1] if len(sys.argv) > 1 else "switch"
times = int(sys.argv[2]) if len(sys.argv) > 2 else 20
seed = int(sys.argv[3]) if len(sys.argv) > 3 else 1
things = []
check = Checks()
CHEST = "8 100 8"
GEMS = 640


def settings(server):
    """Something that can't travel. Bare servers have none of the mods in the real list."""
    (server.dir / "config").mkdir(exist_ok=True)
    (server.dir / "config/tendrils-common.toml").write_text('[sync]\nstaysBehind = ["minecraft:dragon_egg"]\n')


def run():
    db = Database(); things.append(db); db.start()
    both = [JAR, DRIVER]
    if what == "mods":
        both += map(downloads.get, ("curios", "sophisticated-core", "sophisticated-backpacks", "sophisticated-storage", "ae2", "guideme", "refined-storage"))
    hub = Server("hub", 25701, both, properties={"level-type": "tendrils\\:hub"}).behind_proxy()
    home = Server("home-1", 25702, both).behind_proxy()
    for s in (hub, home):
        things.append(s)
        settings(s)
        s.start(wait=False)
    hub.wait_started(), home.wait_started()
    proxy = Proxy([hub, home], plugins=[plugin.OUTPUT]); things.append(proxy); proxy.start()
    alex = Client("Alex", mods=both); things.append(alex); alex.start()
    check(alex.connect(proxy.port)["playing"], "joins the hub")
    hub.wait_log("Alex joined the game", 10)
    hub.command("tendrils home assign home-1 Alex", "now belongs to Alex")
    for s in (hub, home):
        s.command("forceload add 8 8")
        wait_for("the chunk with the chest", lambda: s.test("loaded 8 100 8"), 60)
        s.command(f"setblock {CHEST} chest", "Changed the block")
        # Something always runs in a real base. Minecraft saves a quiet chunk at once, but one that keeps
        # changing only every 10 seconds. Two hoppers that pass a stone back and forth are enough.
        s.command("setblock 10 100 8 hopper[facing=east]{Items:[{Slot:0b,id:stone,count:1}]}", "Changed the block")
        s.command("setblock 11 100 8 hopper[facing=west]", "Changed the block")

    def bag(server):
        return json.loads(server.command("citest bag Alex", r"CITEST bag (\{.*\})")[1])

    def settled(server, good, seconds=15):
        """The bag once it's good, or what it was at the end. Syncing may take a moment after joining."""
        end = time.time() + seconds
        while True:
            b = bag(server)
            if good(b) or time.time() > end:
                return b
            time.sleep(0.2)

    def go(to, wait=True):
        away = home if to is hub else hub
        after = len(to.log())
        away.command(f"citest send Alex {to.name}")
        if wait:
            to.wait_log("Alex joined the game", 60, after)
            alex.wait("the world", lambda s: s["playing"] and s["screen"] is None, 60)

    def gems(b):
        return b["total"].get("minecraft:diamond", 0)

    def chest(server):
        return int(server.command(f"citest count {CHEST} diamond", r"CITEST count (\d+)")[1])

    def found(tries=4):
        """The server the player is on. Joins again if they were thrown out."""
        for _ in range(tries):
            state = alex.wait("joining or being refused", lambda s: s["playing"] and s["screen"] is None or "disconnected" in s, 60)
            if state["playing"]:
                time.sleep(1)
                here = next((s for s in (hub, home) if s.running() and "There are 1 of" in s.command("list", r"There are \d+ of.*")[0]), None)
                if here:
                    return here
            time.sleep(2)
            alex.connect(proxy.port)
        raise Failure(f"the player can't get in: {alex.send('state')}")

    time.sleep(3)
    if what == "mods":
        # Bags that aren't simply in the inventory: one is worn, one is in a shulker box.
        worn, packed = ("sophisticatedbackpacks:gold_backpack[sophisticatedcore:storage_uuid=[I;9,9,9,1]]",
                        "sophisticatedbackpacks:netherite_backpack[sophisticatedcore:storage_uuid=[I;9,9,9,2]]")
        hub.command(f"item replace entity Alex hotbar.0 with {worn}", "Replaced a slot")
        hub.command(f"item replace entity Alex hotbar.1 with {packed}", "Replaced a slot")
        hub.command("citest fill Alex")
        hub.command("clear Alex", "Removed")
        hub.command(f"curios replace back 0 Alex with {worn}")
        hub.command("item replace entity Alex hotbar.0 with shulker_box[container=[{slot:3,item:{id:\"sophisticatedbackpacks:netherite_backpack\","
                    "count:1,components:{\"sophisticatedcore:storage_uuid\":[I;9,9,9,2]}}}]]", "Replaced a slot")
        time.sleep(0.5)
        go(home)
        time.sleep(1)
        # Another item with the same ID shows what's in the one in the box.
        home.command(f"item replace entity Alex hotbar.2 with {packed}", "Replaced a slot")
        seen = json.loads(home.command("citest inside Alex", r"CITEST inside (\{.*\})")[1])
        check(seen == {"minecraft:shulker_box": 1, "worn sophisticatedbackpacks:gold_backpack": 64, "sophisticatedbackpacks:netherite_backpack": 64},
              "a bag that's worn, or inside another box, keeps its contents", seen)
        home.command("clear Alex", "Removed")
        go(hub)
        time.sleep(1)

        # A backpack gets its storage when a player first opens it. These have been opened.
        for slot, item in {
            "hotbar.0": "sophisticatedbackpacks:backpack[sophisticatedcore:storage_uuid=[I;1,2,3,4]]",
            "hotbar.1": "sophisticatedbackpacks:diamond_backpack[sophisticatedcore:storage_uuid=[I;5,6,7,8]]",
            "hotbar.2": "refinedstorage:1k_storage_disk",
            "hotbar.4": "sophisticatedstorage:shulker_box[sophisticatedcore:storage_uuid=[I;3,3,3,3]]",
            "hotbar.3": "ae2:item_storage_cell_1k[ae2:storage_cell_inv=[{\"#\":64L,\"#t\":\"ae2:i\",id:\"minecraft:diamond\"}]]"}.items():
            hub.command(f"item replace entity Alex {slot} with {item}", "Replaced a slot")
        hub.command("curios replace back 0 Alex with sophisticatedbackpacks:iron_backpack[sophisticatedcore:storage_uuid=[I;9,9,9,3]]")
        time.sleep(2)
        hub.command("citest fill Alex")
        time.sleep(1)

        def inside(server):
            return json.loads(server.command("citest inside Alex", r"CITEST inside (\{.*\})")[1])
        start, full = bag(hub), inside(hub)
        print("     " + json.dumps(full) + "\n     " + start["nbt"])
        check(len(full) == 5 and sorted(full.values()) == [0, 64, 64, 64, 64] and "iron_backpack" in start["nbt"], "everything is filled", full)
        wrong, different = [], []
        for n in range(times * 2):
            to = home if n % 2 == 0 else hub
            go(to)
            time.sleep(1.5)
            now, b = inside(to), bag(to)
            if now != full:
                wrong.append((n + 1, to.name, now))
            if b["hash"] != start["hash"]:
                different.append((n + 1, to.name, b["nbt"]))
            # Change something on each side, so that an old copy can't pass for the new one.
            to.command(f"citest {'empty' if n % 4 == 1 else 'fill'} Alex")
            time.sleep(0.3)
            full, start = inside(to), bag(to)
        check(not wrong, f"{times * 2 - len(wrong)} of {times * 2} switches kept what's in backpacks and disks", wrong[:2])
        for how in ("stops normally", "is killed after its world was saved"):
            go(home)
            home.command("citest fill Alex" if how.startswith("is") else "citest empty Alex")
            time.sleep(0.3)
            full = inside(home)
            if how.startswith("is"):
                home.command("save-all flush", "Saved the game", 30)
                home.kill()
                home.start()
            else:
                home.stop()
            here = found()
            if not home.running():
                home.start()
            check(inside(here) == full, f"a server that {how} hands on what's in bags and disks", (inside(here), full))
        check(not different, f"{times * 2 - len(different)} of {times * 2} switches kept every item and curio as it was", different[:1])
        check.finish()
        return
    if what == "switch":
        for slot, item in {
            "hotbar.0": "diamond_sword[enchantments={levels:{sharpness:5,looting:3}},custom_name='\"Ünï ☃ \\'q\\'\"',damage=7]",
            "hotbar.8": "diamond 64", "inventory.3": "ender_pearl 16", "weapon.offhand": "shield[damage=12]",
            "inventory.5": "shulker_box[container=[{slot:0,item:{id:stone,count:64}},{slot:26,item:{id:netherite_ingot,count:3}}]]",
            "inventory.26": "written_book[written_book_content={title:\"T\",author:\"A\",pages:['{\"text\":\"a, b: {c} [d]\"}']}]",
            "armor.head": "netherite_helmet[enchantments={levels:{protection:4}}]", "armor.chest": "elytra[damage=100]",
            "armor.legs": "iron_leggings", "armor.feet": "diamond_boots", "enderchest.0": "emerald 64",
            "enderchest.26": "bundle[bundle_contents=[{id:gold_ingot,count:32}]]"}.items():
            hub.command(f"item replace entity Alex {slot} with {item}", "Replaced a slot")
        egg = lambda b: b["total"].get("minecraft:dragon_egg", 0) + b["nbt"].count("dragon_egg")
        hub.command("give Alex dragon_egg")
        hub.command("item replace entity Alex inventory.7 with shulker_box[container=[{slot:0,item:{id:dragon_egg,count:1}}]]", "Replaced a slot")
        hub.command("item replace entity Alex player.cursor with netherite_scrap 5", "Replaced a slot")
        hub.command("item replace entity Alex player.crafting.1 with netherite_scrap 2", "Replaced a slot")
        hub.command("execute at Alex run summon horse ~ ~ ~ {Tame:1b,NoAI:1b}", "Summoned")
        hub.command("ride Alex mount @e[type=horse,limit=1]", "started riding")
        before = bag(hub)
        go(home)
        time.sleep(1)
        there = bag(home)
        check("dragon_egg" in before["nbt"] and "dragon_egg" not in there["nbt"], "what can't travel stays behind, also in a box", there["nbt"])
        check(any("dragon_egg" in str(c) or "Dragon Egg" in str(c) for c in alex.send("state")["chat"]), "and the player is told", alex.chat)
        check(there["total"].get("minecraft:netherite_scrap") == 7, "what's on the cursor and in the crafting grid comes along", there["total"])
        check(hub.test("entity @e[type=horse]") and not home.test("entity @e[type=horse]"), "a horse stays in its own world")
        go(hub)
        time.sleep(1)
        check(egg(bag(hub)) >= 2 and bag(hub)["nbt"].count("dragon_egg") == before["nbt"].count("dragon_egg"),
              "and waits for its owner", bag(hub)["nbt"])
        hub.command("kill @e[type=horse]")
        for item in ("dragon_egg", "netherite_scrap", "shulker_box"):
            hub.command(f"clear Alex {item}", "Removed")
        start = bag(hub)
        wrong, slowest = 0, 0
        for n in range(times * 2):
            to = home if n % 2 == 0 else hub
            go(to)
            begin = time.time()
            now = settled(to, lambda b: b["hash"] == start["hash"])
            slowest = max(slowest, time.time() - begin)
            if now["hash"] != start["hash"]:
                wrong += 1
                if wrong == 1:
                    print(f"     switch {n + 1}, before: {start['nbt']}\n     after: {now['nbt']}")
        check(wrong == 0, f"{times} switches each way: {times * 2 - wrong} of {times * 2} kept every item. "
                          f"The slowest took {slowest:.1f} s after joining")
        check.finish()
        return

    if what == "database":
        database(db, hub, home, proxy, alex, go, bag, gems, found)
        check.finish()
        return

    names = {"left": "the first server is killed after someone took items from its chest and arrived in the second",
             "gave": "the first server is killed after someone put items in its chest and arrived in the second",
             "during": "the first server is killed while they're on their way",
             "saved": "the first server is killed when its world is saved, and the database may not know yet",
             "arrived": "the second server is killed right after they arrived",
             "stayed": "the second server is killed after they took items from its chest and the world was saved"}
    bad, cut_short = {k: [] for k in names}, []
    dice = random.Random(seed)
    for n in range(times):
        for kind in names:
            # Everything starts in the hub, saved: all gems in one place, on disk.
            hub.command("clear Alex diamond")
            for s in (hub, home):
                s.command(f"setblock {CHEST} air")
            time.sleep(0.3)
            for s in (hub, home):
                s.command(f"setblock {CHEST} chest")
            first = home if kind == "stayed" else hub
            for i in range(10):
                first.command(f"item replace block {CHEST} container.{i} with diamond 64")
            time.sleep(0.5)
            if kind == "gave":
                hub.command(f"citest move Alex {CHEST} diamond out", "moved 640")
            for s in (hub, home):
                s.command("save-all flush", "Saved the game", 30)
            time.sleep(0.5)
            if kind != "stayed":
                hub.command(f"citest move Alex {CHEST} diamond " + ("in" if kind == "gave" else "out"), "moved 640")
            after = len(hub.log())
            go(home, wait=kind not in ("during", "saved"))
            victim = home if kind in ("arrived", "stayed") else hub
            if kind == "during":
                time.sleep(dice.uniform(0, 1))
            elif kind == "saved":
                while "Saved this world in" not in hub.log()[after:]:
                    time.sleep(0.001)
            elif kind == "stayed":
                home.command(f"citest move Alex {CHEST} diamond out", "moved 640")
                home.command("save-all flush", "Saved the game", 30)
            else:
                time.sleep(dice.uniform(0, 1))
            victim.kill()
            hub_log = hub.log()[after:]
            victim.start()
            here = found()
            on, a, b = gems(bag(here)), chest(hub), chest(home)
            # Killed while it was still saving, it's an ordinary crash: nobody had left yet, and Minecraft itself
            # doesn't save a player and a chest in one step.
            early = kind == "during" and "Saved this world in" not in hub_log
            if early:
                cut_short.append(on + a + b - GEMS)
            else:
                bad[kind].append(on + a + b - GEMS)
            print(f"     {kind}: {on} on the player in {here.name}, {a} in the hub's chest, {b} at home: {on + a + b - GEMS:+d}{' (before the world was saved)' if early else ''}", flush=True)
            if here is home:
                go(hub)
            time.sleep(1)
    if cut_short:
        print(f"     {len(cut_short)} crashes came before the world was saved: {cut_short}")
    for kind, text in names.items():
        off = [d for d in bad[kind] if d]
        check(not off, f"{text}: {len(bad[kind]) - len(off)} of {len(bad[kind])} times nothing was lost or duplicated", off)
    check.finish()


def database(db, hub, home, proxy, alex, go, bag, gems, found):
    def said(text):
        alex.wait(f"the message '{text}'", lambda s: any(text in str(c) for c in s["chat"]), 45)

    def has(server, n, text):
        found = gems(bag(server))
        check(found == n, text, f"{found} instead of {n}")

    def lock(seconds):
        """Nobody can use the table for so long, as if the database were very slow."""
        t = threading.Thread(target=db.sql, args=(f"LOCK TABLES player_data WRITE; DO SLEEP({seconds})",))
        t.start()
        time.sleep(0.5)
        return t

    hub.command("give Alex diamond 5", "Gave")
    hub.command("save-off"), alex.chat.clear()
    hub.command("citest send Alex home-1")
    said("being backed up")
    check(found() is hub, "nobody leaves while a backup is made")
    hub.command("give Alex diamond 1", "Gave")
    alex.send("leave")
    time.sleep(1)
    check(alex.connect(proxy.port)["playing"], "but they can log out and come back to the same world")
    has(hub, 6, "with their items")
    hub.command("save-on")

    hub.command("citest connect Alex home-1")
    said("still in hub")
    check(found() is hub, "a server that someone is sent to without handing on their items refuses them")
    hub.command("give Alex diamond 1", "Gave")
    has(hub, 7, "and nothing changes")

    waiting = lock(6)
    go(home)
    waiting.join()
    has(home, 7, "a slow database only makes it take longer")
    home.command("give Alex diamond 1", "Gave")
    before = len(hub.log())
    waiting = lock(25)
    home.command("citest send Alex hub")
    waiting.join()
    hub.wait_log("Alex joined the game", 60, before)
    has(found(), 8, "also when it's so slow that the first tries fail")

    go(home) if found() is hub else None
    home.command("give Alex diamond 1", "Gave")
    db.kill()
    alex.send("leave")
    time.sleep(3)
    s = alex.connect(proxy.port)
    check(not s["playing"], "without the database, nobody joins", s)
    db.boot()
    time.sleep(6)
    has(found(), 9, "someone who logged out without the database has their items once it's back")

    go(home) if found() is hub else None
    home.command("give Alex diamond 1", "Gave")
    home.stop()
    has(found(), 10, "a server that stops normally hands on everything")
    alex.chat.clear()
    hub.command("citest send Alex home-1")
    said("isn't running")
    home.start()
    time.sleep(1)
    go(home)
    home.command("give Alex diamond 1", "Gave")
    home.kill()
    s = alex.wait("being refused", lambda s: "disconnected" in s, 60)
    check("still in home-1" in s["disconnected"], "while a crashed server is down, its players have to wait", s["disconnected"])
    hub.command("tendrils unlock Alex", "Use this only if")
    hub.command("tendrils unlock Alex confirm", "are free now")
    has(found(), 10, "unless an operator unlocks them, with what they came with")
    hub.command("clear Alex diamond 3", "Removed")
    home.start()
    time.sleep(3)
    go(home)
    has(home, 7, "and the old server can't bring the old items back")


try:
    run()
    print("PASS")
except Failure as e:
    sys.exit(f"FAILED: {e}")
finally:
    for t in things:
        t.kill()
