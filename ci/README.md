# Cloud tests

Real NeoForge servers, a real client and a real MariaDB, without ATM10 and without Docker.
Nothing here is deployed. These tests share CPU cores and use a throwaway password.

| Script | What it proves | Time |
|---|---|---|
| `unit.py` | Builds the mod, copies it to `shared/mods/tendrils.jar`, and runs the unit tests. Includes a crash at every step of the transfer protocol | 1 min |
| `version_check.py` | A client with the wrong versions is refused with a clear message | 2 min |
| `hub_check.py` | A real client can't leave the hub, damage its spawn, or lose items in the void | 2 min |
| `door_check.py` | A home refuses strangers itself, also when the proxy or the database lets it down | 1 min |
| `portal_check.py` | The way home and back: ore, key, portals, moving them, and no shortcuts | 1.5 min |
| `switching.py [switches]` | A real client switches servers through the real Velocity and Proxy Compatible Forge, with the templates from `proxy/` and `shared/`. The last switches run with a slowed-down client, which brings out a race in Minecraft that breaks the connection | 2 min |
| `visit_check.py` | Two players: friends with a charm, raiders without, and a home that crashes | 2 min |
| `one_server_check.py [chat\|rejoin]` | One chat and player list for three players, no messages when someone only changes worlds, and everyone rejoins where they logged out, or in the hub if they may not or can't | 5 min |
| `power.py [minutes] [seed] [kill]` | Real Powah Ender Cells in both worlds: power out equals power in, also when a home goes offline. With `kill`, servers are killed instead, also right between writing Powah's file and the ledger | As long as you ask, plus 1 min |
| `crash.py [rounds] [seed]` | Killing servers and the database at random loses and duplicates nothing | 7 min for 20 rounds |
| `sync_check.py [switch\|mods\|crash\|database] [times] [seed]` | Players keep exactly their items between servers: after many switches, with modded bags and disks, when servers are killed around a switch, and without the database | 2 to 10 min each |

Run `unit.py` first, or `all.sh` for everything except `power.py`, `crash.py` and `sync_check.py`. Logs and worlds are in `ci/work/`, or in `$TENDRILS_CI_DIR`.

They all use the same ports. To run two at once, give the second its own network and folder:

    TENDRILS_CI_DIR=$PWD/ci/work-2 unshare -n sh -c 'ip link set lo up; python3 ci/power.py 60' 

Network access: `maven.neoforged.net`, `piston-meta.mojang.com`, `piston-data.mojang.com`,
`libraries.minecraft.net`, `resources.download.minecraft.net`, `fill-data.papermc.io` and
`cdn.modrinth.com`, besides the usual Java package sites. Downloads are pinned in `downloads.py`.

Needs Linux, Java 21 (and 25 for the proxy), Gradle, `mariadb-server`, `Xvfb`, Mesa and ImageMagick.
On Ubuntu: `apt-get install openjdk-21-jdk openjdk-25-jdk-headless mariadb-server xvfb libgl1-mesa-dri imagemagick`

`driver/` is a separate test mod. It lets the scripts control the client and makes a test link
that needs no other mods. It must never be on a real server.
