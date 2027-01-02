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
      `docker compose exec hub rcon-cli tendrils home assign home-1 YourName`. While you're in
      the hub, make yourself an operator there, for the shortcuts:
      `docker compose exec hub rcon-cli op YourName`. Type `/tendrils go home`, and do the same there:
      `docker compose exec home-1 rcon-cli op YourName`. Then switch 20 times with `/tendrils go hub`
      and `/tendrils go home`.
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

## WP2 Inventory sync

Passed in the cloud with two bare servers and the versions of Curios, AE2, Refined Storage and Sophisticated Backpacks
in ATM10 8.8. Do these before anyone has real progress (gate G6).

- [ ] **Your items come along.** Fill your inventory, armor, ender chest and Curios slots with modded gear. Include a full backpack, an AE2
      cell and a Refined Storage disk with items on them. Go through your portal and back 5 times.
      Pass: everything is the same each time, also inside the backpack and on the disk.
- [ ] **How long it takes.** Each trip saves the whole world. Look at the times with
      `docker compose logs hub home-1 | grep "Saved this world"`, and have someone else play in the hub while you travel.
      Pass: they don't notice. Send the agent the times, whatever they are.
- [ ] **Big mods.** Try what you use most that holds other things: tool belts, toolboxes, Mekanism items, portable cells.
      Pass: full when you arrive. Write down whatever is empty or says it can't leave, and don't use it for travelling.
- [ ] **What stays behind.** Put something in a Mekanism personal chest, pick it up and go through a portal.
      Pass: a message says that it can't leave. Go through again. Pass: it's gone, and back in your inventory when you return.
- [ ] **Log out at home.** Take something from a chest at home, and log out there. Join again.
      Pass: you're at home with it, and it isn't in the chest as well.
- [ ] **A crash.** At home, take something from a chest and go to the hub. Right then, run `docker compose kill home-1`, and
      `docker compose start home-1`. Go home. Pass: you have it, and it isn't in the chest as well.
- [ ] **Crash while you're home.** Run `docker compose kill home-1` while you're in it, and join again at once.
      Pass: a message says your items are still in `home-1`. Start it, and join. Pass: you're at home with your items.

## WP4 Hub world

Passed in the cloud, needs a real check. The cloud couldn't test any ATM10 item or block.

- [ ] **Barren world.** Join the hub for the first time.
      Pass: a small platform between end stone hills and dead trees, a black sky also at noon, and a
      welcome message. If you use shaders, look with them on and off. If the world is empty or green, it was made before this version. Ask the agent before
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
- [ ] **Fall into the void.** Dig through the bottom of the world, at height -64. There's no bedrock.
      Or, as an operator, type `/tp ~ -100 ~`.
      Pass: you're back at spawn, alive, with all your items.

## WP5 Home and visiting

Passed in the cloud, needs a real check (gate G2, with two accounts). The cloud used two real
clients and the real proxy, but offline accounts and no ATM10.

- [ ] **`/server` is gone.** Type `/server home-1` as a normal player.
      Pass: "Unknown command", and `./check.py` says `/server is disabled`.
- [ ] **The portal.** As a normal player with a Rift Key, use it on the ground outside spawn.
      Pass: a portal appears, the key is gone, and stepping in takes you to your own world. You arrive
      in another portal, and it does nothing until you step out and in. Then it brings you back.
- [ ] **Nobody else can move the portal.** With a second account, try ATM10's tools on it: hammers, a
      building gadget, Mekanism's cardboard box, a quarry, and explosives.
      Pass: the portal stays.
- [ ] **You can break your own portal.** Hold the attack button on it.
      Pass: both halves are gone after about 3 seconds, and you have a Rift Key that says it's locked
      to you. The second account can't open a portal with it. You can.
- [ ] **The portal at home.** Look at where it stands in a new ATM10 world.
      Pass: it's near spawn and easy to reach, not in a tree, a cave or a building. Use a Rift Key somewhere
      else at home. Pass: it moves there.
- [ ] **A friend's charm.** Craft a Rift Charm and use it on your portal in the hub. Give it to a second account.
      Pass: without the charm they can't go through. With it they can, also while you're offline.
      Open a new portal with a second key. Pass: the old portal is gone, you get its key back, and the charm does nothing.
- [ ] **Claimed land.** In the hub, claim the chunk around your portal on the map, and build walls with a door.
      With the second account, try to break a wall, open the door, and place a Rift Key's portal inside
      your claim. Pass: none of it works. Then try everything that moves a player through walls: ender pearls,
      chorus fruit, and teleport and phasing items from mods. Write down whatever gets in. Also claim the
      chunk below and above, if the map shows heights.
- [ ] **A raid.** Try this on worlds you can lose, or after `./backup.sh`. Set `raids = true` in
      `data/hub/config/tendrils-common.toml`. Take the charm away from the second account, and step into your portal with it.
      Pass: they arrive at your portal at home, and you get a message, also if you're in the hub.
- [ ] **What raiders can't do.** In the raid, as the raider, open the map and try to claim a chunk. Then
      type `/home` and `/spawn`, and try to break a block and open a chest in a chunk the owner has claimed.
      Pass: none of it works. Unclaimed blocks and chests do. Then die. Pass: you're in the hub.
- [ ] **The end of a raid.** Raid again, and log out with the owner's account.
      Pass: the raider can stay about 5 minutes, and is then in the hub. Until the owner is back, the portal stays shut.
- [ ] **A home that stops.** While you're home, run `docker compose stop home-1`.
      Pass: you land in the hub, or can join it again within a minute. The portal then gives a message. Start it again with
      `docker compose start home-1`.

## WP11 One server feel

Passed in the cloud, needs a real check with two accounts. The cloud used real clients and the real proxy, but no ATM10.

- [ ] **Back where you were.** Log out somewhere at home, far from the portal. Join again. Then do the same in the Nether, and in the hub.
      Pass: you're in the same world and the same spot each time.
- [ ] **Home isn't running.** Log out at home, run `docker compose stop home-1`, and join.
      Pass: you're in the hub with your items, and a message says why. Run `docker compose start home-1`, and join while it's still starting.
      Pass: you're in the hub within a few seconds.
- [ ] **A friend.** With a charm, go into the first account's home with the second one, log out there and join again.
      Pass: same spot. Log out again, open a new portal with the first account, and join.
      Pass: you're in the hub, and it says that your charm doesn't work any more.
- [ ] **A raider.** Turn raids on, go in without a charm, take something, log out and join again.
      Pass: same spot, with what you took. Log out there, log out with the owner too, and wait 6 minutes. Join with the raider.
      Pass: you're in the hub, still with what you took. Have the owner join first and try once more. Pass: still the hub.
- [ ] **One chat.** Write something with one account at home and the other in the hub, in both directions. Also link an item in chat.
      Pass: both see everything once, with the right name, and the item shows its details in the other world.
- [ ] **One player list.** Hold Tab while the other account travels.
      Pass: everyone is on it in both worlds. A name may be gone for half a second.
- [ ] **Joining and leaving.** Travel a few times, and watch the chat with the other account. Then log out and join.
      Pass: nothing while you travel, and one message each when you leave and join.

## WP6 Power link

Passed in the cloud with the real Powah mod, needs a real check with a real power setup in ATM10.

- [ ] **First power.** At home, connect a generator to an Ender Cell on channel 1 that has Ender
      Extenders in it. In the hub, put an Ender Cell or Gate on channel 1 next to a machine.
      Pass: the machine runs, and a click on a portal with an empty hand shows amounts in both places.
- [ ] **One way.** In the hub, put power into your channel 1 cell.
      Pass: it doesn't show up at home.
- [ ] **Home offline.** Run `docker compose stop home-1` while the machine in the hub is running.
      Pass: it keeps running from the buffer, and `docker compose logs hub` shows no new Tendrils
      errors. Run `docker compose start home-1`, and the buffer fills up again.
- [ ] **The books, for an hour.** Note the amounts that a click on each portal shows, with the
      generator and the machine disconnected. Connect a full Energy Cell with a known amount to the
      home cell, and an empty one to the hub cell. Come back after an hour.
      Pass: nothing is missing. What left the first cell is in the second, or shown by the portals.
- [ ] **Your limits.** The limit of 20 million FE per second and the buffer of 1 billion FE are
      guesses. Pass: they suit your setup. If not, tell the agent what you'd like.
