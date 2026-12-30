# Cloud tests

Real NeoForge servers, a real client and a real MariaDB, without ATM10 and without Docker.
Nothing here is deployed. These tests share CPU cores and use a throwaway password.

| Script | What it proves | Time |
|---|---|---|
| `unit.py` | Builds the mod, copies it to `shared/mods/tendrils.jar`, and runs the unit tests. Includes a crash at every step of the transfer protocol | 1 min |
| `version_check.py` | A client with the wrong versions is refused with a clear message | 2 min |
| `hub_check.py` | A real client can't leave the hub, damage its spawn, or lose items in the void | 2 min |
| `door_check.py` | A home refuses strangers itself, also when the proxy or the database lets it down | 1 min |
| `crash.py [rounds] [seed]` | Killing servers and the database at random loses and duplicates nothing | 7 min for 20 rounds |

Run `unit.py` first. Logs and worlds are in `ci/work/`, or in `$TENDRILS_CI_DIR`.

Needs Linux, Java 21 (and 25 for the proxy), Gradle, `mariadb-server`, `Xvfb`, Mesa and ImageMagick.
On Ubuntu: `apt-get install openjdk-21-jdk openjdk-25-jre-headless mariadb-server xvfb libgl1-mesa-dri imagemagick`

`driver/` is a separate test mod. It lets the scripts control the client and makes a test link
that needs no other mods. It must never be on a real server.
