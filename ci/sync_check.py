#!/usr/bin/env python3
"""Does a player keep exactly their items between servers?  ci/sync_check.py [switch|mods|crash|saved] [times] [seed]

switch: everything a player carries is the same after every switch.
mods:   the same with Curios, Sophisticated Backpacks, AE2 cells and Refined Storage disks.
crash:  a server is killed around a switch. All diamonds, in chests and on the player, are counted
        before and after. A player who left a server has changed its world too, so that world has to be
        on disk before the next server may hand out the items.
saved:  the same crashes, but the world is saved right before every switch.
"""
import json, os, random, sys, time
import downloads
from stack import Checks, Client, Database, DRIVER, DB_PORT, Failure, JAR, Proxy, Server

what = sys.argv[1] if len(sys.argv) > 1 else "switch"
times = int(sys.argv[2]) if len(sys.argv) > 2 else 20
seed = int(sys.argv[3]) if len(sys.argv) > 3 else 1
things = []
check = Checks()
CHEST = "8 100 8"
GEMS = 640


def playersync(server, number):
    (server.dir / "config").mkdir(exist_ok=True)
    (server.dir / "config/playersync-common.toml").write_text(
        f'[general]\nhost = "127.0.0.1"\ndb_port = {DB_PORT}\nuser_name = "playersync"\npassword = "ci-only"\n'
        f'db_name = "playersync"\nServer_id = {number}\nsync_advancements = false\n')


def run():
    db = Database(); things.append(db); db.start()
    db.sql("CREATE DATABASE playersync; CREATE USER playersync@'127.0.0.1' IDENTIFIED BY 'ci-only';"
           "GRANT ALL ON playersync.* TO playersync@'127.0.0.1';", db="")
    both = [JAR, DRIVER]
    if what == "mods":
        both += map(downloads.get, ("curios", "sophisticated-core", "sophisticated-backpacks", "ae2", "guideme", "refined-storage"))
    mods = [*both, os.environ.get("PLAYERSYNC_JAR") or downloads.get("playersync")]
    hub = Server("hub", 25701, mods, properties={"level-type": "tendrils\\:hub"}).behind_proxy()
    home = Server("home-1", 25702, mods).behind_proxy()
    for n, s in enumerate((hub, home)):
        things.append(s)
        playersync(s, n + 1)
        s.start(wait=False)
    hub.wait_started(), home.wait_started()
    proxy = Proxy([hub, home]); things.append(proxy); proxy.start()
    alex = Client("Alex", mods=both); things.append(alex); alex.start()
    check(alex.connect(proxy.port)["playing"], "joins the hub")
    hub.wait_log("Alex joined the game", 10)
    hub.command("tendrils home assign home-1 Alex", "now belongs to Alex")
    for s in (hub, home):
        s.command("forceload add 8 8")
        time.sleep(1)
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
        away.command(f"citest connect Alex {to.name}")
        if wait:
            to.wait_log("Alex joined the game", 60, after)
            alex.wait("the world", lambda s: s["playing"] and s["screen"] is None, 60)

    def gems(b):
        return b["total"].get("minecraft:diamond", 0)

    def chest(server):
        return int(server.command(f"citest count {CHEST} diamond", r"CITEST count (\d+)")[1])

    time.sleep(3)
    if what == "mods":
        # A backpack gets its storage when a player first opens it. These have been opened.
        for slot, item in {
            "hotbar.0": "sophisticatedbackpacks:backpack[sophisticatedcore:storage_uuid=[I;1,2,3,4]]",
            "hotbar.1": "sophisticatedbackpacks:diamond_backpack[sophisticatedcore:storage_uuid=[I;5,6,7,8]]",
            "hotbar.2": "refinedstorage:1k_storage_disk",
            "hotbar.3": "ae2:item_storage_cell_1k[ae2:storage_cell_inv=[{\"#\":64L,\"#t\":\"ae2:i\",id:\"minecraft:diamond\"}]]"}.items():
            hub.command(f"item replace entity Alex {slot} with {item}", "Replaced a slot")
        hub.command("curios replace back 0 Alex with sophisticatedbackpacks:iron_backpack")
        time.sleep(2)
        hub.command("citest fill Alex")
        time.sleep(1)

        def inside(server):
            return json.loads(server.command("citest inside Alex", r"CITEST inside (\{.*\})")[1])
        start, full = bag(hub), inside(hub)
        print("     " + json.dumps(full) + "\n     " + start["nbt"])
        check(len(full) == 3 and set(full.values()) == {64} and "iron_backpack" in start["nbt"], "everything is filled", full)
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
            to.command("citest fill Alex")
            time.sleep(0.3)
            full, start = inside(to), bag(to)
        check(not wrong, f"{times * 2 - len(wrong)} of {times * 2} switches kept what's in backpacks and disks", wrong[:2])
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

    names = {"left": "killed just after the player arrived somewhere else with items from its chest",
             "gave": "killed just after the player left items in its chest and arrived somewhere else",
             "during": "killed while the player was on their way"}
    bad = {k: [] for k in names}
    dice = random.Random(seed)
    for n in range(times):
        for kind in names:
            # Everything starts in the hub, saved: all gems in one place, on disk.
            hub.command("clear Alex diamond")
            hub.command(f"setblock {CHEST} air", None), home.command(f"setblock {CHEST} air", None)
            time.sleep(0.3)
            hub.command(f"setblock {CHEST} chest"), home.command(f"setblock {CHEST} chest")
            hub.command(f"item replace block {CHEST} container.0 with diamond 64")
            for i in range(1, 10):
                hub.command(f"item replace block {CHEST} container.{i} with diamond 64")
            time.sleep(0.5)
            if kind == "gave":
                hub.command(f"citest move Alex {CHEST} diamond out", "moved 640")
            for s in (hub, home):
                s.command("save-all flush", "Saved the game", 30)
            time.sleep(0.5)
            hub.command(f"citest move Alex {CHEST} diamond " + ("in" if kind == "gave" else "out"), "moved 640")
            if what == "saved":
                hub.command("save-all flush", "Saved the game", 30)
            after = len(home.log())
            go(home, wait=kind != "during")
            if kind == "during":
                time.sleep(dice.uniform(0, 1.5))
            else:
                settled(home, lambda b: gems(b) == (0 if kind == "gave" else GEMS), 5)
            hub.kill()
            hub.start()
            time.sleep(3)
            if not alex.send("state")["playing"]:
                alex.connect(proxy.port)
            time.sleep(4)
            here = next((s for s in (hub, home) if "There are 1 of" in s.command("list", r"There are \d+ of")[0]), None)
            if here is None:
                raise Failure("the player is nowhere")
            on, a, b = gems(bag(here)), chest(hub), chest(home)
            bad[kind].append(on + a + b - GEMS)
            print(f"     {kind}: {on} on the player in {here.name}, {a} in the hub's chest, {b} at home: {on + a + b - GEMS:+d}", flush=True)
            if here is home:
                go(hub)
                time.sleep(3)
    for kind, text in names.items():
        off = [d for d in bad[kind] if d]
        check(not off, f"a server {text}: {len(bad[kind]) - len(off)} of {len(bad[kind])} times nothing was lost or duplicated", off)
    check.finish()


try:
    run()
    print("PASS")
except Failure as e:
    sys.exit(f"FAILED: {e}")
finally:
    for t in things:
        t.kill()
