#!/usr/bin/env python3
"""Joins a real server with a real client, using right and wrong versions."""
import sys
import downloads
from stack import Client, Database, DRIVER, Failure, JAR, Server, mod_version

things = []
MOD_VERSION = mod_version()


def run():
    db = Database(); things.append(db); db.start()
    hub = Server("hub", 25701, [JAR, DRIVER]); things.append(hub); hub.start()
    checker = downloads.get("better-compatibility-checker")      # the real one, as in ATM10
    cases = [("right versions", dict(mods=[JAR, DRIVER, checker]), None),
             ("wrong ATM10, with the real checker", dict(mods=[JAR, DRIVER, checker], pack_version="8.7"),
              ["you have 8.7, the server has 8.8"]),
             ("wrong ATM10", dict(pack_version="8.7"), ["you have 8.7, the server has 8.8", "Install ATM10 8.8",
                                                     f"Tendrils:  you have {MOD_VERSION}, the server has {MOD_VERSION}"]),
             ("wrong ATM10, and another mod differs too", dict(pack_version="8.7", java=["-Dtendrils.ci.channel=2"]),
              ["you have 8.7, the server has 8.8"]),
             ("no Better Compatibility Checker", dict(pack_version=None), ["an unknown version", "8.8"]),
             ("no Tendrils", dict(mods=[DRIVER]), ["you have none", f"tendrils.jar {MOD_VERSION}", "put it in your mods folder"])]
    for n, (what, options, expected) in enumerate(cases):
        client = Client(f"Tester{n}", **options); things.append(client); client.start()
        state = client.connect(hub.port)
        if expected is None:
            ok = state["playing"]
        else:
            ok = all(text in state.get("disconnected", "") for text in expected)
        client.screenshot(f"version-{n}")
        client.kill()
        print(f"{'ok  ' if ok else 'FAIL'} {what}: " + repr(state.get("disconnected", "joined")), flush=True)
        if not ok:
            raise Failure(what)


try:
    run()
    print("PASS")
except Failure as e:
    sys.exit(f"FAILED: {e}")
finally:
    for t in things:
        t.kill()
