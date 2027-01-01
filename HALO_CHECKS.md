# Halo checks

Everything the owner still has to test on the real machine. Nothing here has been
tried on real ATM10. "Passed in the cloud" only means that automated tests passed.

Do the checks in order. If one fails, stop, and paste the newest file in `reports/` to the agent.
Agents: add checks when a package passes in the cloud. Only the owner ticks them.

## Before the first check

- [ ] **Get the new `try.sh`.** The copy on `master` looks for a branch that doesn't exist. Until `dev`
      is merged into `master`, run this first, also before `./setup.sh`:
      `git fetch origin && git checkout --detach origin/dev`
      Pass: `./try.sh dev` lists the changes instead of stopping with an error.
      Ignore the old advice to rename `master` to `main`. It isn't needed.
- [ ] Put `ServerFiles-8.8.zip` in `pack/` and run `./setup.sh` (gate G1).
      Pass: it ends with `Ready.`

## WP0 First boot

- [ ] **Deploy.** Run `./try.sh dev` when nobody is playing, then `./deploy.sh` once more.
      Pass: both runs end with `PASS`.
- [ ] **Dedicated cores (R1).** Run `./check.py` while both servers are running.
      Pass: `every server has its own physical cores` says `ok`.
- [ ] **Switching (G2).** Join with ATM10 8.8 and `tendrils.jar`. Give yourself the home, with
      `docker compose exec hub rcon-cli tendrils home assign home-1 YourName`. Make yourself an
      operator on both servers, because `/home` is for operators only. Then switch 20 times with
      `/home` and `/hub`.
      Pass: no disconnects.
- [ ] **Better Compatibility Checker is off.** Look at `./check.py` after the first boot.
      Pass: `incompatible mod is off` says `ok` for every server. If not, run the command it shows,
      and send the agent the file name.
- [ ] **Backup while running.** Run `./backup.sh` while both servers are running.
      Pass: it prints a file for the database, the hub and `home-1`, and no errors.
- [ ] **Go back.** Run `./try.sh back`, and then `./try.sh dev` again.
      Pass: both end with `PASS`, and your worlds are unchanged.
- [ ] **Load.** While a script loads terrain in the hub, run `./check.py` and watch the tick
      time in `home-1`. Pass: `PASS`, and `home-1` keeps its normal tick time.

## WP3 Mod foundation

Passed in the cloud, needs a real check. The cloud used bare NeoForge servers without ATM10.

- [ ] **Loads in ATM10.** Run `./try.sh dev`.
      Pass: `PASS`, and `./check.py` says `has the current tendrils.jar` for every server.
- [ ] **Database.** In the same `./check.py` output, look at `db`.
      Pass: running, healthy, on the system CPUs, and not exposed outside Docker.
- [ ] **Right versions.** Join with ATM10 8.8 and `tendrils.jar` in your `mods` folder.
      Pass: you get in. If it says your ATM10 version is unknown, send the agent the name and
      contents of the Better Compatibility Checker file in your `config` folder: the cloud
      tests used a stand-in for that file.
- [ ] **Mod missing.** Take `tendrils.jar` out of your `mods` folder and join.
      Pass: a message says Tendrils is missing and how to fix it. Put the jar back.
- [ ] **Wrong ATM10 version.** Join with another ATM10 version, for example 8.7, and the jar.
      Pass: the message shows both versions. A general NeoForge "incompatible" message is a fail.
- [ ] **Transfers.** Run `docker compose exec hub rcon-cli tendrils status`, then the same for `home-1`.
      Pass: both say `Transfers: READY`.

## WP4 Hub world

Passed in the cloud, needs a real check. The cloud couldn't test any ATM10 item or block.

- [ ] **Barren world.** Join the hub for the first time.
      Pass: a small platform between end stone hills and dead trees, and a welcome message.
      If the world is empty or green, it was made before this version. Ask the agent before
      deleting anything (gate G4).
- [ ] **Nothing from other mods.** Fly around as an operator in spectator mode for a few minutes,
      also underground.
      Pass: no villages, dungeons, plants, animals or ores from ATM10's mods, and no water.
      Send the agent the names of whatever you find.
- [ ] **Rift Ore.** Search for it in JEI. Pass: JEI shows no recipe and no machine that makes Rift Ore
      or Rift Shards. In your own world, dig or fly around below height -8. Pass: there is none.
- [ ] **Survive and get home.** Play it as a normal player, without cheats, until you have a Rift Key.
      Pass: it can be done, and takes about one evening. This is a guess: tell the agent whether it was
      too easy or too hard. ATM10's tools and starting items may make it much faster.
- [ ] **Try to escape.** In the hub, as a normal player, try everything ATM10 has for changing
      dimension: a Nether portal, the ATM10 teleport pad or portal blocks for the Mining Dimension,
      The Other and The Beyond, the Twilight Forest portal, Waystones, warp stones and scrolls,
      teleport items from mods such as Ars Nouveau and Mekanism, and `/home`, `/warp`, `/tpa` and
      `/rtp` from FTB Essentials.
      Pass: you stay in the hub every time, and lose nothing. Write down whatever works or crashes.
- [ ] **Try to damage spawn.** Within 16 blocks of spawn, as a normal player, try a hammer or
      other tool that breaks an area, a building gadget, a quarry or digital miner placed just
      outside, and explosives.
      Pass: nothing at spawn changes. Further out, building works.
- [ ] **Fall into the void.** As an operator, type `/tp ~ -100 ~`.
      Pass: you're back at spawn, alive, with all your items.

## WP5 Home and visiting

Passed in the cloud, needs a real check (gate G2, with two accounts). The cloud used two real
clients and the real proxy, but offline accounts and no ATM10.

- [ ] **`/server` is gone.** Type `/server home-1` as a normal player.
      Pass: "Unknown command", and `./check.py` says `/server is disabled`.
- [ ] **The portal.** As a normal player with a Rift Key, use it on the ground outside spawn.
      Pass: a portal appears, the key is gone, and stepping in takes you to your own world. `/hub`
      brings you back to the same portal, and it doesn't send you off again until you step out and in.
- [ ] **Nobody else can move the portal.** With a second account, try ATM10's tools on it: hammers, a
      building gadget, Mekanism's cardboard box, a quarry, and explosives.
      Pass: the portal stays.
- [ ] **You can break your own portal.** Hold the attack button on it.
      Pass: both halves are gone after about 3 seconds, and you have a Rift Key that says it's locked
      to you. The second account can't open a portal with it. You can.
- [ ] **`/home` is no shortcut.** Type `/home` as a normal player.
      Pass: a message about Rift Keys, and you stay. It doesn't use a place saved with `/sethome`.
      `/sethome base` and `/home base` still work inside your world.
- [ ] **Refused visit.** With a second account that isn't invited, type `/visit YourName`.
      Pass: a message says an invitation is needed, and they stay in the hub.
- [ ] **Invited visit.** At home, stand somewhere and type `/home spot`. Then `/home invite TheirName`.
      They type `/visit YourName`.
      Pass: they see the invitation, and arrive at your spot.
- [ ] **Invitation taken back.** While they're visiting, type `/home untrust TheirName`.
      Pass: they're in the hub within about 10 seconds, without being disconnected.
- [ ] **A home that stops.** While you're home, run `docker compose stop home-1`.
      Pass: you land in the hub. The portal then gives a message. Start it again with
      `docker compose start home-1`.

## WP6 Power link

Passed in the cloud with the real Powah mod, needs a real check with a real power setup in ATM10.

- [ ] **First power.** At home, connect a generator to an Ender Cell on channel 1 that has Ender
      Extenders in it. In the hub, put an Ender Cell or Gate on channel 1 next to a machine.
      Pass: the machine runs, and `/home power` shows amounts in both places.
- [ ] **One way.** In the hub, put power into your channel 1 cell.
      Pass: it doesn't show up at home.
- [ ] **Home offline.** Run `docker compose stop home-1` while the machine in the hub is running.
      Pass: it keeps running from the buffer, and `docker compose logs hub` shows no new Tendrils
      errors. Run `docker compose start home-1`, and the buffer fills up again.
- [ ] **The books, for an hour.** Note the amounts from `/home power` in both places, with the
      generator and the machine disconnected. Connect a full Energy Cell with a known amount to the
      home cell, and an empty one to the hub cell. Come back after an hour.
      Pass: nothing is missing. What left the first cell is in the second, or shown by `/home power`.
- [ ] **Your limits.** The limit of 20 million FE per second and the buffer of 1 billion FE are
      guesses. Pass: they suit your setup. If not, tell the agent what you'd like.
