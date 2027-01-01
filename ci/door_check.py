#!/usr/bin/env python3
"""A home must refuse strangers itself, even if they get past the hub and the proxy.

The client connects straight to the home, which can't happen in the real network.
"""
import sys, time
from stack import Checks, Client, Database, DRIVER, Failure, JAR, Server, player_id

things = []
check = Checks()
ALEX, STEVE = player_id("Alex"), player_id("Steve")


def run():
    db = Database(); things.append(db); db.start()
    home = Server("home-1", 25701, [JAR, DRIVER]); things.append(home); home.start()
    home.wait_log("Transfers are ready", 30)
    client = Client("Steve"); things.append(client); client.start()

    def refused(what, text):
        s = client.connect(home.port)
        check(not s["playing"] and text in s.get("disconnected", ""), f"refused: {what}", s)

    def enters(what):
        s = client.connect(home.port)
        ok = check(s["playing"], f"may enter: {what}", s)
        return ok and client.wait("the world", lambda s: s["playing"] and s["screen"] is None)

    refused("nobody owns the home", "doesn't belong to anyone")
    home.command("tendrils home assign home-1 Alex", "has to join the hub once first")
    db.sql(f"INSERT INTO players (id, name) VALUES ('{ALEX}', 'Alex')")
    home.command("tendrils home assign home-1 Alex", "now belongs to Alex")
    refused("a stranger", "only way into this world is its portal")
    db.sql(f"INSERT INTO passes VALUES ('{STEVE}', '{ALEX}', FALSE, UTC_TIMESTAMP() - INTERVAL 1 SECOND)")
    refused("someone who was in the portal too long ago", "only way into this world is its portal")
    db.sql(f"UPDATE passes SET owner = '{STEVE}', ends_at = UTC_TIMESTAMP() + INTERVAL 1 HOUR")
    refused("someone who was in another player's portal", "only way into this world is its portal")

    db.sql(f"UPDATE passes SET owner = '{ALEX}'")
    enters("someone who has just stepped into the portal")
    db.sql(f"UPDATE players SET last_seen = CURRENT_TIMESTAMP - INTERVAL 10 MINUTE WHERE id = '{ALEX}'")
    s = client.wait("being sent away", lambda s: not s["playing"] and "disconnected" in s, 40)
    check("visit has ended" in s["disconnected"], "a raider has to go when the owner has been away for a while", s["disconnected"])
    db.sql("UPDATE passes SET friend = TRUE")
    enters("a friend")
    time.sleep(25)
    check(client.send("state")["playing"], "friends can stay while the owner is away")
    client.send("leave")

    db.kill()
    refused("the database can't be reached", "can't check who may enter")
    db.boot()
    db.sql("DELETE FROM passes")
    time.sleep(2)
    refused("a stranger, after the database is back", "only way into this world is its portal")
    home.command("op Steve")
    enters("an operator")
    client.send("leave")
    home.command("deop Steve")

    # Joining as an operator above recorded Steve, so that name is known now.
    home.command("tendrils home release home-1", "no owner now")
    home.command("tendrils home assign home-1 Steve", "now belongs to Steve")
    enters("the owner")
    client.send("leave")
    db.kill()
    refused("the owner too, while the database is away: it has their items", "can't check who may enter")
    check.finish()


try:
    run()
    print("PASS")
except Failure as e:
    sys.exit(f"FAILED: {e}")
finally:
    for t in things:
        t.kill()
