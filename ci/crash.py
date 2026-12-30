#!/usr/bin/env python3
"""Kills real servers and the real database at random moments, then checks the books.

Two homes make something and send it to the hub all the time. "kill -9" gives nothing a
chance to save. In the end, everything the homes made must be in one place exactly once.

  ci/crash.py [rounds] [seed]
"""
import random, sys, time
from stack import Database, DRIVER, Failure, JAR, Server, wait_for

rounds = int(sys.argv[1]) if len(sys.argv) > 1 else 12
seed = int(sys.argv[2]) if len(sys.argv) > 2 else int(time.time())
dice = random.Random(seed)
things = []
RATE = 1500


def ready(server):
    server.wait_log("Transfers are ready", 60)
    if server.name != "hub":
        server.command(f"citest make {RATE}", "CITEST making")


def run():
    print(f"{rounds} rounds, seed {seed}", flush=True)
    db = Database(); things.append(db); db.start()
    servers = [Server("hub", 25701, [JAR, DRIVER]), Server("home-1", 25702, [JAR, DRIVER]),
               Server("home-2", 25703, [JAR, DRIVER])]
    things.extend(servers)
    for s in servers:
        s.start()
        ready(s)
    kills = {"db": 0, **{s.name: 0 for s in servers}}
    replayed = 0
    for n in range(rounds):
        end = time.time() + dice.uniform(3, 9)
        while time.time() < end:
            time.sleep(dice.uniform(0.2, 1.5))
            if dice.random() < 0.4:
                dice.choice(servers).command("save-all" + dice.choice(["", " flush"]))
        victims = dice.sample(servers, dice.choice([1, 1, 1, 2, 3]))
        if dice.random() < 0.35:
            victims.append(db)
        for v in victims:
            if v is not db and dice.random() < 0.3:
                v.command("save-all flush")          # die while writing
                time.sleep(dice.uniform(0, 0.08))
            v.kill()
            kills[v.name] += 1
            time.sleep(dice.choice([0, 0, dice.uniform(0, 2)]))
        if db in victims:
            db.boot()
        for v in victims:
            if v is not db:
                v.start(wait=False)
        for v in victims:
            if v is not db:
                v.wait_started()
                ready(v)
                replayed += v.log().count("Replayed")
        print(f"  round {n + 1}: killed {', '.join(v.name for v in victims)}", flush=True)

    # Stop making, let everything arrive, and save. Then look only at what's really there.
    for s in servers[1:]:
        s.command("citest make 0", "CITEST making 0")

    def finished():
        for s in servers:
            s.command("save-all flush", "Saved the game")
        time.sleep(1.5)
        left = db.sql("SELECT COUNT(*) FROM transfers")[0][0]
        return left == "0"
    try:
        wait_for("all transfers to finish", finished, 120)
    except Failure:
        raise Failure(f"transfers left over: {db.sql('SELECT * FROM transfers LIMIT 5')}")
    reports = {s.name: s.report() for s in servers}
    for name, r in reports.items():
        if r["status"] != "READY" or r["frozen"] != "{}":
            raise Failure(f"{name} is {r['status']}, frozen: {r['frozen']}")
    made = sum(r.get("made", 0) for r in reports.values())
    used = reports["hub"].get("used", 0)
    here = sum(v for r in reports.values() for k, v in r.items() if k.startswith("test/"))
    print(f"kills: {kills}, starts that replayed something: {replayed}")
    print(f"made {made:,} = used {used:,} + still stored {here:,} -> difference {used + here - made}")
    if used + here != made or used == 0:
        raise Failure("something was lost or duplicated")
    # And a normal stop must leave nothing to repair.
    for s in servers:
        s.stop()


try:
    run()
    print("PASS")
except Failure as e:
    sys.exit(f"FAILED (seed {seed}): {e}")
finally:
    for t in things:
        t.kill()
