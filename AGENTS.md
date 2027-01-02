# Tendrils: agent handoff

Read this whole file before doing anything. It is the source of truth for scope,
rules and what "done" means.

## What we're building

Every player (or team) gets their own full ATM10 server, so all dimensions are
private to them. Everyone shares one hub server. A Velocity proxy moves players
between them, and a small custom mod passes power, items and fluids from a
player's home to the hub.

    players -> proxy -> hub (shared)
                     -> home-1, home-2, ... (one per player or team)

Target: one Linux machine, AMD Ryzen AI Halo, 16 cores / 32 threads, 128 GB.
Versions: ATM10 8.8, Minecraft 1.21.1, NeoForge 21.1.268, Java 21 for servers,
Velocity 4.4.1 on Java 25.

## Hard requirements

These can't be traded away. If a task conflicts with one, stop and ask.

- **R1. Dedicated cores.** Every game server has at least one physical core that
  no other server can use. Default is 2. Hyperthreads of one core count as the
  same core. `plan.py` assigns them, the kernel enforces them through Docker's
  `cpuset`, and `check.py` proves it on the live processes. If there aren't enough
  cores, refuse to deploy. Never "temporarily" share.
- **R2. System work stays on system cores.** The proxy, database, backups,
  builds and any new container run on the `system` CPUs in `cpu-plan.json`.
  Give containers that `cpuset`. Start heavy commands with `taskset -c <those CPUs>`.
- **R3. Real separation.** Homes share no worlds, seeds or dimensions.
- **R4. No lost or duplicated items.** See "Transfer protocol".
- **R5. Game servers are never reachable directly.** They trust whoever
  connects. No `ports:` on them, ever.
- **R6. One version everywhere.** All servers and players use the same ATM10 version,
  and the same `tendrils.jar`. Players install the jar from day one.

## Current state

| File | Purpose |
|---|---|
| `instances.conf` | The list of servers. Add new ones at the end |
| `plan.py` | Assigns cores, checks memory, writes `compose.yaml` and the proxy config |
| `base.yml` | Settings shared by all servers |
| `setup.sh` | First-time setup, safe to repeat |
| `try.sh` | Halo only: tries a branch and saves a report. `./try.sh back` returns to `master` |
| `deploy.sh` | **The only way to deploy**: test, plan, back up, start, verify |
| `mod/` | The Tendrils mod: Java 21, built with Gradle |
| `ci/` | Cloud tests with real servers, a real client and a real database. See `ci/README.md` |
| `check.py` | Read-only check of the running network |
| `backup.sh` | Backs up worlds without stopping servers, on the system cores |
| `tests/` | Unit tests for the planner, the checks and the scripts, and whether the jar is up to date |
| `HALO_CHECKS.md` | Everything the owner still has to test on the Halo |

WP2, WP3, WP4, WP5, WP6 and WP11 passed in the cloud, and wait for the owner's checks in `HALO_CHECKS.md`.
Nothing has run on real ATM10 yet.

The scripts were tested with simulated CPUs and a simulated Docker.
**The real containers have never been started.** Treat WP0 as unproven.

Never edit `compose.yaml`, `cpu-plan.json` or `proxy/velocity.toml`: they are generated.

## What needs the owner

Ask once, clearly, then carry on with other work while you wait.

| Gate | When |
|---|---|
| G1 | Accepting the Minecraft EULA, and downloading the server pack into `pack/` |
| G2 | Any test that needs a real player joining. The proxy checks real accounts, so agents can't join |
| G3 | Opening a port to the internet, or changing the router or firewall |
| G4 | Deleting or resetting a world, a backup, or a database with player data |
| G5 | Changing the ATM10 version |
| G6 | First use of WP2 or WP7 on a server with real player progress |
| G7 | Giving a container the Docker socket, or anything that needs root |

Everything else goes ahead without asking, if it follows the rules below.

## Two places, two jobs

| | Cloud | Halo |
|---|---|---|
| Who | Agents | The owner, with one command |
| Does | Writes code, builds the mod, runs automated tests | Runs the real ATM10 network, core checks, join tests |
| Can't | Run the full network: it needs about 31 GB, and cloud machines often have 16 | |

Cloud agents: you have no access to the Halo. Never claim that something works on
real ATM10, or that R1 is met. Say "passed in the cloud, needs a Halo check".

**Cloud rules**
- Don't run `setup.sh`, `deploy.sh` or `backup.sh`. `python3 -m unittest discover -s tests` is fine.
- Never ask for, create or commit `.env`, `proxy/forwarding.secret`, `secrets/`, account details or world data.
- Test with a small stack in `ci/`: two bare NeoForge servers with only the mods the test
  needs, small heaps, and a database. Not the ATM10 pack. It is separate from `base.yml`
  and may ignore R1, because it is never deployed.
- CPU and memory are shared by all agents in a session. Don't run more than 2 builds at once.
- Running any Minecraft server needs the owner's EULA acceptance (G1). Ask if it wasn't given.

## How to work

1. One coordinator owns this file and merges into `dev`. Only the owner merges `dev` into `master`.
2. Each worker takes one work package on its own branch, and edits only the paths that
   package owns. Ask the coordinator for anything else.
3. Merge a package into `dev` when its cloud checks pass. Show the output.
   "Should work" is not done.
4. Put the built mod in the branch as `shared/mods/tendrils.jar`, always with that name.
   The Halo doesn't build anything. Servers restart when that file changes.
   `python3 ci/unit.py` does this. The version ends in a hash of the sources, so every change gives
   a new version that players need, and `tests/` fails if the jar is older than the sources.
5. At the end of a wave, stop. Give the owner a short checklist: what changed, what to try
   in the game, and what a pass looks like. Then wait for the Halo report, unless the
   owner has said to carry on without it.
6. A package is finished only when its Halo check passes too. If it fails, fix that first.
   Until the owner's checks happen, a package may build on others that passed in the cloud.
   Add every open check to `HALO_CHECKS.md`: the steps, what a pass looks like, and the package.
7. If the same step fails three times, stop and report what you tried.

### On the Halo

The owner runs `./try.sh dev`. It fetches the branch, shows what changed, runs
`./deploy.sh`, and saves a report to paste back.

- `./deploy.sh` is the only way to deploy. Run it when nobody is playing.
- Once real players have progress, add `test-home` to the end of `instances.conf` and try new
  features there first. It uses a normal slot, so it counts toward cores and memory.
- If a deployment fails, run `./try.sh back`. It also removes Tendrils' own jars from `data/`:
  the server image never removes old mods, and versions without Tendrils can't run with them. Restoring a world backup is G4.
- Scheduled jobs may run `check.py`, `backup.sh` and reports. They must not deploy,
  update versions or delete anything.

## Work packages

| Wave | Package | Needs | Owns | Halo check |
|---|---|---|---|---|
| 0 | WP0 First boot | G1, G2 | `base.yml`, `*.py`, `*.sh` | All of it |
| 0 | WP3 Mod foundation | nothing | `mod/` core and transport, `ci/` | Loads in ATM10 |
| 1 | WP1 Operations | WP0 | `ops/`, `*.sh` | Restore and rollback |
| 1 | WP2 Inventory sync | WP3 | `mod/` sync package | Real modded items |
| 1 | WP4 Hub world | WP3 | `mod/` hub package | Try to escape the hub |
| 1 | WP5 Home and visiting | WP3 | `mod/` travel package, `proxy/` | Two accounts |
| 1 | WP6 Power link | WP3 | `mod/` power package | Real Powah setup |
| 2 | WP11 One server feel | WP2, WP5 | `mod/` travel package, `proxy/plugin/` | Two accounts |
| 2 | WP7 Item and fluid buffer | WP2, WP6 | `mod/` storage package | Real AE2 setup |
| 3 | WP8 Remote terminal, then crafting | WP7 | `mod/` terminal package | Real AE2 setup |
| 3 | WP10 Rift Link | WP8 | `mod/` rift and terminal packages | Two accounts, a raid |
| 3 | WP9 Sleeping homes (optional) | WP1, G7 | `ops/` | All of it |

Packages in the same wave can run in parallel. WP3 doesn't have to wait for WP0.

### WP0 First boot
Done by the owner on the Halo. Cloud agents fix what the reports show.
Start the proxy, hub and `home-1`. Fix whatever real life breaks.
Afterwards pin what worked: image digests, the Proxy Compatible Forge version,
and the Velocity build.

Done when:
- `./deploy.sh` finishes with `PASS`, twice in a row
- G2: the owner switches servers 20 times without a disconnect
- while a script loads terrain in the hub, `check.py` still passes and `home-1`
  keeps its normal tick time (find the right NeoForge tick command and record it here)

### WP1 Operations
Nightly backups by systemd timer, disk-space and health alerts, rollback to the last
good commit, and a written restore guide. Old backups are only removed by a
retention rule the owner has approved.

Done when a backup of `test-home` has been restored to a new name and boots, and a
deliberately broken commit is rolled back without touching any world.

### WP2 Inventory sync
Built into the mod, in `mod/.../sync`. The owner chose this after PlayerSync failed: it never saves the world, so a server
killed around a switch lost or duplicated what had just been moved, 12 of 12 times. Its release also crashes with ATM10 8.8's backpacks.

How it works (`PlayerSync` explains each step):
- One row per player in `player_data`: what they carry, and which server has it now. Only one server can have it.
- **The order matters.** Whoever leaves, through a portal or by logging out, is first taken out of the world. Then the world is
  saved and flushed to disk, and their items go from their own player file to the database, which frees them in the same step.
  Only then does the proxy move them. The next server waits for that during login.
- After a crash, the server hands on its players' last saved files before anyone can join. Until then they can't join anywhere,
  because nobody else knows what they have. `/tendrils unlock <player>` is for a server that won't come back.
- Everything in a player's data travels, except places and what belongs to one world (`Luggage.LOCAL`). So mods that keep items
  in the player's data need nothing extra.
- `Contents` takes along what some items keep in the world instead: Sophisticated Backpacks and Storage, and Refined Storage disks.
- Items on the list `sync.staysBehind` can't leave a world, nor can whatever they're packed in. They wait there for their owner. Add a mod's
  data component there when its items keep their contents in the world, and there's no `Contents` for it.
- During a backup the world can't be saved, so nobody can leave until it's done.
- Move players with `PlayerSync.send`, never with `ProxyLink.connect`: the next server would refuse them.

A server that crashes while someone is playing, or while it's saving the world for someone who leaves, is like a normal Minecraft crash:
chunks and player files aren't saved in one step, so what was just moved between them can be lost or doubled. From then on, it can't.
Statistics, advancements and EnderDrives contents stay on each server.

Done when these survive 50 switches in each direction, with counts compared before
and after: inventory, armor, ender chest, Curios, Sophisticated Backpacks, full AE2
cells, Refined Storage disks, and enchanted gear. Also kill a server mid-switch and
show nothing was lost or duplicated. Mods that can't be synced are listed, and
blocked from travelling if they could duplicate.

### WP3 Mod foundation
A NeoForge 21.1.268 / Java 21 mod with the ID `tendrils` (display name Tendrils), with its jar in `shared/mods/`
under a fixed file name. Include server roles (hub or home), home ownership by
player UUID, and the transfer protocol below. Never block the main game thread on the
database: use a worker thread, and hand results back on the main thread.
A server learns who it is from its environment (`TENDRILS_*`, written by `plan.py` and
`base.yml`), and won't start without it. The server named `hub` is the hub, the rest are homes.

The mod is required on the client: players install `tendrils.jar` from day one.

It also checks versions. On join, compare the player's ATM10 and Tendrils versions with
the server's. The client can read the pack version from Better Compatibility Checker,
which stays enabled on clients. The server's version comes from config, because that mod is
disabled on servers. On a mismatch, disconnect with a message that shows both versions and
how to fix it.

Done when the protocol passes automated crash tests at every step, and a player with the
wrong version is refused with that message.

### WP4 Hub world
A void world with a protected spawn, first-join handling and respawns. Block every way
out to the hub's other dimensions: portals, teleport pads, commands and items.

The owner wants it barren and hard: players survive there and collect resources to open a portal
to their own world, under a sky that's always dark, with no bedrock. The world type `tendrils:hub`
makes the first dimension from `tendrils:barrens` (dimension type, terrain, biome and sky)
and leaves the other two empty, and the mod keeps players and items in the first one. A world's type
can't change once it exists. Spawn is the nearest flat place to 0, 0. The hub remembers where that is.

The biome is in no biome tags on purpose, and the ore isn't in `c:ores`: other mods use those tags
to add their ores and structures, and to make ores out of nothing.

### WP5 Home and visiting
The owner's rules: no commands for players, only items and portals. Worlds can be raided by whoever
reaches a portal that isn't secured. Walls and land claims are the only defence: no locks.
Claims protect everywhere, inside homes too, so a fully claimed base is safe in a raid. Don't weaken them.
It should feel like one server as much as possible. So nothing special happens to someone who logs out, also in a raid:
they keep what they carry. Don't add penalties that a normal server doesn't have.

- The way home is a portal in the hub, opened with a Rift Key (`mod/.../rift`). The key takes about one
  evening. Everyone has one portal there: a new one closes the old one, so nobody is stuck with a
  portal that someone else has claimed the land around.
- Only its owner can break a portal. The key comes back then, and also when a new portal closes the old one. It's
  locked to the owner, or friends could pass one key around and share one evening's work.
- Every home has one portal back (`WayBack`). Visitors arrive in it, and it's their only way out.
- A Rift Charm belongs to one portal, and lets whoever carries it through at any time.
- Without a charm it's a raid. That needs `home.raids` in the hub's config, which is off by default
  until WP2 is checked and nightly backups (WP1) work, and the owner must be online. Servers report who is online every 10 seconds.
- The hub writes a pass to the database as someone steps in. Apart from visitors who logged out there (see WP11), the home
  lets nobody else in, so a proxy mistake doesn't let strangers in. Disable the proxy's `/server` command for players.
- Raiders can't use commands at home, or send anything to FTB Chunks: they could claim the owner's land.
- `/tendrils go home` and `/tendrils go hub` are shortcuts for operators.

A home must refuse during login, never later: once it has sent its registries, a refused
player's game drops out with "Network Protocol Error" instead of staying in the hub.
Look players up in the `players` table, never by Minecraft's own name lookup: the game servers
run in offline mode, where unknown names get a made-up ID.

Done when G2 passes with two accounts, including a refused visit and a raid.

### WP6 Power link
Powah keeps ender power per player UUID and channel, in
`owmii.powah.block.ender.EnderNetwork`, stored separately on each server.
Move power from home to hub on one reserved channel. Use the first, because lower
tiers have fewer channels.
- Move amounts, never copy totals.
- The hub channel starts with zero capacity, so give it a buffer.
- One direction only, with a configurable limit per second.
- When home is offline, the hub uses its buffer and nothing errors.

Power passes through the ledger on both sides, because Powah keeps its channels in another
file. A crash can come between writing those two files, and then one of them is a whole save
behind. So both files also keep the total ever moved between them, and the first use after a
start corrects the ledger by the difference. In Powah's file, that total is stored as the
power of a player who doesn't exist. This only works for numbers. Items need one file: see WP7.

Done when an hour-long run shows power out equals power in plus what's in transit.

### WP7 Item and fluid buffer
A Link Block that joins the home's ME network and keeps chosen items stocked, and one
in the hub that acts as ME storage. AE2 expects instant answers
(`MEStorage.extract` returns immediately), so the hub must serve from a local buffer
and never wait for the home. Link by owner UUID, never by coordinates.

Done when 10,000 random transfers with random server kills lose and duplicate nothing.

### WP8 Remote terminal, then crafting
Its own screen, not AE2's wireless terminal. It shows the home network, requests items
through WP7's protocol, and says clearly when home is offline. Then add autocrafting
requests.

### WP10 Rift Link
The owner's idea: a late-game item that connects players to their own world wherever they are, so that raiders who bring one
are much more dangerous. Normal wireless gear can't do that, because it only works inside one server.
- It takes items from the home's storage and charges gear from its power, both with a limit per second.
- Loot can't be sent home through it. It has to be carried out through the portal.
- It works for whoever holds it, like a charm: lose it in a raid, and the defender can use your storage until you shut it off at home.
- The recipe takes Rift Shards and expensive AE2 and Powah parts.
- Before raids are turned on: a raider's ordinary AE2 terminal must not open the victim's network. See "Known traps".

### WP11 One server feel
The owner wants it to feel like everyone is on the same server as much as possible. Four things do that:

- **Rejoin where you logged out.** The proxy plugin remembers each player's last server in a file (`data/proxy/plugins/tendrils-proxy/`) and
  sends them there first. Each world already keeps their position. The proxy only suggests: the home decides, as always.
  If it refuses or isn't running, they join the hub, and are told why.
- **One chat.** `ServerChat` sends what a player says to the other servers, through the proxy's own `Forward` message. It looks
  at the very end, so a mute or a linked item from another mod works everywhere. The console's `say` stays on its server.
- **One player list.** The plugin adds whoever is missing to everyone's list, twice a second. Servers take players out of the list when
  they travel, and nothing tells the plugin about that.
- **Joining and leaving.** Servers only write it to their log now. The plugin tells players, when someone really joins or leaves.

Who may rejoin in someone else's home:
- A raider, while the raid goes on: raids are on, and the owner was never away for longer than `home.raidMinutesAfterOwnerLeft`
  since. Otherwise they join in the hub, and keep everything. The table `visits` has who was where, and `hub_settings` tells homes whether raids are on.
- A friend, as long as the portal that their charm belongs to is still there, also when the owner is away. They don't need to have the
  charm any more, like a friend who never logged out. So opening a new portal, or breaking the old one, keeps them out too. The
  table `portals` has the current ones.
- A visit ends when they arrive in the hub, step into a portal again, or are thrown out. After that it's the portal or nothing.

Rules for the plugin:
- It never listens to what a player's game sends. The proxy throws away what players send on the channel between servers.
- Whoever was refused before their game started to load the home can go on to the hub. Later it's too late: see WP5.
- A player's game gives up after 30 seconds without news, and every server may take 20 to refuse. So whoever waited for more than 8 isn't sent on.
- A server that's still starting takes connections, but doesn't do anything with them. So the plugin asks for its status first.

Not done: `/msg`, deaths and advancements stay within one world, and whoever travels misses the chat of those seconds.

Done when two real accounts have tried all of it.

### WP9 Sleeping homes
Stop homes that have been empty for a while, and start them on demand. Keep a home
running while its owner is in the hub, or their links stop.

## Transfer protocol

Minecraft saves worlds every few minutes. A database saves instantly. After a crash
the two disagree, and that is where items get duplicated.

1. Every transfer has a unique ID and a state: `PREPARED`, `TAKEN`, `DELIVERED`, `DONE`.
2. Each server records the IDs it has applied **inside its own world save**, together
   with the inventory change, so both roll back together.
3. On startup, compare the world's IDs with the database before allowing transfers.
   Replay what the world lost. Never apply an ID twice.
4. Only remove an ID after both worlds have saved with it.
5. If the two can't be reconciled, freeze that link, log it, and tell the owner.
   Don't guess.

How `mod/.../transfer` does this:

- Changes and IDs must be in the same file (`tendrils_ledger.dat`), or a crash between two
  files can separate them. WP7 needs its item buffer in that file too.
- Every world save has a number. The database keeps the newest one, and the world keeps the
  newest one that the database confirmed. That's how a restored backup is noticed.
- After a database error, the server throws away what was in flight and compares everything
  again, exactly like after a restart.
- A source may have sent more than it has after a crash. For numbers such as power, that
  becomes a debt which is paid first. Items can't do that: `retake` must return false,
  which freezes the link.

## Known traps

- AE2 wireless terminals store only a dimension and coordinates. If two homes have an
  access point in the same place, a visitor's terminal can open the wrong network.
  Don't hand out template worlds with prebuilt AE2. Once WP2 works, raiders bring their own terminals.
- Better Compatibility Checker ships in ATM10 but breaks with the proxy. It's disabled on servers.
  Its file name changes between releases, so `check.py` looks for the mod's ID, `bcc`. The pattern
  in `base.yml` is only used when the pack is unpacked: changing it does nothing to a server that exists.
- `level.dat` and player files are still replaced while saving is off. `backup.sh` allows for that.
- Docker's published ports can bypass `ufw`. Don't rely on `ufw` to hide the proxy.
- Minecraft's client starts receiving before it can send when it changes servers, and about 1 in 200
  switches broke on that. `ClientProtocolMixin` fixes the order, so it only works for players with the current jar.
- FTB Chunks and FTB Teams keep claims and teams on each server. A team in the hub is no team at home.
- Quest progress stays on each server.
- Removing a line from `instances.conf` stops that server but keeps `data/<name>`.
- Changing `CORES_PER_INSTANCE`, or the order of `instances.conf`, restarts servers.
- The mod ID `tendrils` is saved into worlds, and so are the names of its blocks and items. Don't change
  them once anyone has played.
