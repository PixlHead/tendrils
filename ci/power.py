#!/usr/bin/env python3
"""Real Powah Ender Cells in a home and the hub: is power out equal to power in?

  ci/power.py [minutes] [seed] [kill]

The home goes offline now and then. In the end, every FE that went into the home's cell must
have come out of the hub's cell, or still be in exactly one place on the way.

With "kill", servers aren't stopped but killed, the hub too, and more often. Some of those
crashes come right between writing Powah's file and the ledger, so that only one is new.
"""
import random, shutil, sys, time
import downloads
from stack import Checks, Client, Database, DRIVER, Failure, JAR, Server, player_id, wait_for

minutes = float(sys.argv[1]) if len(sys.argv) > 1 else 3
seed = int(sys.argv[2]) if len(sys.argv) > 2 else int(time.time())
kill = "kill" in sys.argv[3:]
dice = random.Random(seed)
things = []
check = Checks()
ALEX = player_id("Alex")
LINK = f"power/{ALEX}"
LIMIT = 20_000_000                       # Config.POWER_PER_SECOND
MODS = [JAR, DRIVER, *(downloads.get(m) for m in ("powah", "cloth-config", "guideme"))]


def crash_between_files(server):
    """Saves twice, and dies when only one of the two files of the second save is on disk.

    Returns what happened, and whether power moved between the two saves."""
    def moved():
        return server.report().get(f"power-moved/{ALEX}", 0)
    data = server.dir / "world/data"
    newest = dice.choice(["powah_network.dat", "tendrils_ledger.dat"])
    old = data / ("tendrils_ledger.dat" if newest.startswith("powah") else "powah_network.dat")
    server.command("save-all flush", "Saved the game")
    before = moved()
    time.sleep(3)                         # so that the database knows this save
    kept = server.dir / "kept.dat"
    shutil.copy(old, kept)
    if old.name.startswith("tendrils"):   # the ledger may not think that it was saved
        old.unlink()
        (old / "in the way").mkdir(parents=True)
    time.sleep(dice.uniform(3, 12))
    difference = moved() != before
    server.command("save-all flush", "Saved the game")
    if old.is_dir() and difference:
        server.wait_log("Could not save the transfer ledger", 10)
    time.sleep(1)
    server.kill()
    if old.is_dir():
        shutil.rmtree(old)
    shutil.copy(kept, old)
    return f", only {newest} saved", difference


def books(db, hub, home):
    a, b = home.report(), hub.report()
    transit = int(db.sql(f"SELECT COALESCE(SUM(amount), 0) FROM transfers WHERE link = '{LINK}' AND state = 1")[0][0])
    places = {"home channel": a["channel"], "home ledger": a.get(LINK, 0), "on the way": transit,
              "hub ledger": b.get(LINK, 0), "hub channel": b["channel"], "used": b.get("used", 0)}
    return a.get("made", 0), places


def run():
    print(f"{minutes:g} minutes, seed {seed}", flush=True)
    db = Database(); things.append(db); db.start()
    hub = Server("hub", 25701, MODS, properties={"level-type": "tendrils\\:hub"}); things.append(hub); hub.start()
    home = Server("home-1", 25702, MODS); things.append(home); home.start()
    alex = Client("Alex", mods=MODS); things.append(alex); alex.start()
    check(alex.connect(hub.port)["playing"], "a client with Powah joins the hub")
    hub.command("tendrils home assign home-1 Alex", "now belongs to Alex")
    hub.command(f"citest cell {ALEX} 0", "cell ready")

    def ready():
        return "capacity 1000000000" in hub.command(f"citest cell {ALEX} 0", r"cell ready, (capacity \d+)")[0]
    wait_for("the hub's buffer", ready, 30, every=1)
    check(True, "a hub channel that starts at zero gets a buffer of 1,000,000,000 FE")

    check(alex.connect(home.port)["playing"], "and their own home")
    home.command(f"citest cell {ALEX} 5000000000", "cell ready")
    home.command("citest flow 900000", "CITEST flow")
    hub.command("citest flow 800000", "CITEST flow")
    time.sleep(8)
    x, y, z = home.way_back()
    alex.send(f"use {x} {y} {z}")
    s = alex.wait("the power status", lambda s: any("Everything on channel 1 goes to the hub" in c for c in s["chat"]))
    check(True, "a click on the portal explains the link")
    alex.kill()

    end, last, worst, outages, half = time.time() + minutes * 60, None, 0, 0, 0
    next_outage = time.time() + 45
    while time.time() < end:
        time.sleep(5)
        now, r = time.time(), hub.report()
        arrived = r.get("used", 0) + r["channel"] + r.get(LINK, 0)
        if last and now - last[0] > 3:
            worst = max(worst, (arrived - last[1]) / (now - last[0]))
        last = (now, arrived)
        if kill and end - now > 30 and dice.random() < 0.35:
            victims = dice.choice([[home], [hub], [home, hub]])
            note, difference = "", False
            if len(victims) == 1 and dice.random() < 0.6:
                note, difference = crash_between_files(victims[0])
                half += difference
            elif dice.random() < 0.5:
                victims[0].command("save-all", "Saved the game")
                time.sleep(dice.uniform(0.5, 4))
            for v in victims:
                v.kill()
            for v in victims:
                v.start(wait=False)
            for v in victims:
                v.wait_started()
                v.command(f"citest cell {ALEX} 0", "cell ready")
                v.command(f"citest flow {900000 if v is home else 800000}", "CITEST flow")
                v.wait_log("Transfers are ready", 30)
                if difference:
                    corrected = v.wait_log(r"A crash came between two files.*by (-?\d+) FE", 30)
                    note += f", corrected by {int(corrected[1]):,} FE"
            outages += 1
            last = None
            print(f"  kill {outages}: {', '.join(v.name for v in victims)}{note}", flush=True)
        elif not kill and now > next_outage and end - now > 40:
            # Home goes offline. The hub's machines must keep running from the buffer.
            home.stop()
            time.sleep(6)
            before = hub.report()
            time.sleep(6)
            after = hub.report()
            if after["channel"] > 0 and after["used"] <= before["used"]:
                check(False, "the hub uses its buffer while home is offline", (before, after))
            home.start()
            home.command(f"citest cell {ALEX} 0", "cell ready")
            home.command("citest flow 900000", "CITEST flow")
            outages += 1
            last, next_outage = None, time.time() + dice.uniform(60, 240)
            made, places = books(db, hub, home)
            print(f"  outage {outages}, made {made:,}, used {places['used']:,}", flush=True)
    check(worst <= LIMIT * 1.35, f"never faster than the limit: at most {worst:,.0f} FE per second, measured in 5 s steps")

    home.command("citest flow 0", "CITEST flow 0")
    hub.command("citest flow 0", "CITEST flow 0")

    def quiet():
        for s in (hub, home):
            s.command("save-all flush", "Saved the game")
        time.sleep(2)
        return db.sql("SELECT COUNT(*) FROM transfers")[0][0] == "0" and home.report()["channel"] == 0 \
            and home.report().get(LINK, 0) == 0 or hub.report()["channel"] > 900_000_000
    wait_for("everything to arrive", quiet, 300)
    time.sleep(2)
    made, places = books(db, hub, home)
    total = sum(places.values())
    print("     " + ", ".join(f"{k} {v:,}" for k, v in places.items()))
    check(places["used"] > 0 and outages > 0, f"power was used, through {outages} outages")
    if kill:
        check(half > 0, f"{half} crashes came between the two files")
    check(made == total, f"power in {made:,} = power out plus what's on the way {total:,}, difference {total - made:,}")
    for s in (hub, home):
        bad = [l for l in s.log(everything=True).splitlines() if ("ERROR" in l and "Tendrils" in l or "FROZEN" in l)
               and "Could not save the transfer ledger" not in l]
        check(not bad, f"no errors in {s.name}'s log", bad[:3])
    check.finish()


try:
    run()
    print("PASS")
except Failure as e:
    sys.exit(f"FAILED (seed {seed}): {e}")
finally:
    for t in things:
        t.kill()
