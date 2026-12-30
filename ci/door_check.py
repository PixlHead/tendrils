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
    refused("a stranger", "need an invitation")
    db.sql(f"INSERT INTO guests VALUES ('{ALEX}', '{STEVE}', UTC_TIMESTAMP() - INTERVAL 1 MINUTE)")
    refused("an old invitation", "need an invitation")

    db.sql("UPDATE guests SET ends_at = UTC_TIMESTAMP() + INTERVAL 1 HOUR")
    enters("an invited guest")
    # Another mod's /home may not hide ours, and its subcommands must still work.
    client.send("command home")
    s = client.wait("an answer to /home", lambda s: any("don't have your own world" in c for c in s["chat"]))
    check(True, "/home works, though another mod has a /home that players may not use")
    client.send("command home spot")
    time.sleep(1)
    check(not any("Visitors will arrive" in c for c in client.send("state")["chat"]), "a guest can't move the visitor spot")
    db.sql("DELETE FROM guests")
    s = client.wait("being sent away", lambda s: not s["playing"] and "disconnected" in s, 40)
    check("visit has ended" in s["disconnected"], "a guest has to go when the invitation ends", s["disconnected"])
    refused("a former guest", "need an invitation")
    db.sql(f"INSERT INTO guests VALUES ('{ALEX}', '{STEVE}', NULL)")
    enters("a trusted player")
    client.send("leave")

    db.kill()
    refused("the guest list can't be read", "can't check its guest list")
    db.boot()
    db.sql("DELETE FROM guests")
    time.sleep(2)
    refused("a stranger, after the database is back", "need an invitation")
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
    enters("the owner, while the database is away")
    check.finish()


try:
    run()
    print("PASS")
except Failure as e:
    sys.exit(f"FAILED: {e}")
finally:
    for t in things:
        t.kill()
