# Tendrils

A private ATM10 world for every player, joined by one shared hub.

One Velocity proxy, one shared hub, and a separate ATM10 server for each player.
**Every server gets its own physical CPU cores, which no other server can use.**

Building this with a cloud coding agent? Start with `KICKOFF.md`.

## Start

You need Linux, Docker Engine with the Compose plugin, and Python 3.9 or newer.

1. Download `ServerFiles-8.8.zip` from ATM10's CurseForge page and put it in `pack/`.
2. Run `./setup.sh`. It shows which cores each server gets.
3. Run `./deploy.sh`. The first boot is slow.
4. Run `./check.py` any time to check the running network.

To see progress: `docker compose logs -f hub home-1`

## Cores and memory

On a 16-core Ryzen AI Halo, the default of 2 cores per server fits the hub and
6 homes, with 2 cores left for the proxy and Linux. That needs about 96 GB.
Setup refuses to continue if cores or memory don't fit.

If Linux sees far less than 128 GB (`free -h`), lower the GPU's share in the BIOS.

## Add a home

Add a line such as `home-2  10` to the end of `instances.conf`, then run `./deploy.sh`.

## Join

Every player needs two things, or the server refuses them and says why:

- ATM10 8.8, the same version as the server. Leave Better Compatibility Checker on.
- `tendrils.jar` from `shared/mods/`, in the `mods` folder of their ATM10 instance.
  Give everyone the new file whenever it changes. Its version changes too, so old copies are refused.

Add this machine's IP address in
Multiplayer. The first time, you arrive in the hub, a barren world that everyone shares. Your own world is on the
other side of a portal that you have to earn: see "The hub" below. After that, you're always back where you logged out.
If your home isn't running then, you're in the hub, with all your items.

It works like one server: the chat and the player list (Tab) are for everyone, whatever world they're in.
Only `/msg`, deaths and advancements stay within a world.

Give each player their home once. They must have joined the hub before:

    docker compose exec hub rcon-cli tendrils home assign home-1 TheirName

To become an operator, do this while you're online on that server:

    docker compose exec hub rcon-cli op YourName

Players need no commands: everything works with portals and items. What you carry comes along: inventory,
armor, ender chest, curios, backpacks, disks, experience and health. A few items can't leave a world. You're told, and they wait there for you.
Operators can skip the walk with `/tendrils go home` and `/tendrils go hub`.

## Power from home

Power on **channel 1** of Powah's ender network at home goes to channel 1 in the hub.

1. At home, connect your generators to an Ender Cell on channel 1, with Ender Extenders in it.
   That's Powah's normal way to give a channel room for power.
2. In the hub, put down an Ender Cell or Ender Gate on channel 1 and connect your machines.
   It needs no extenders there: everyone gets a buffer of 1 billion FE.

It goes one way, up to 20 million FE per second (1 million per tick), and the hub keeps running
on its buffer when your home is offline. Use another channel for power you want to keep at home.
Click your portal with an empty hand to see what's happening. The limits are in `config/tendrils-common.toml`.

## The hub

The hub is a barren world under a black sky: end stone, dead trees, no animals, no villages, no
rain, and monsters at night. There's no bedrock: dig through the bottom and you fall out, and
wake up at spawn with all your items. To get to your own world:

1. Survive. Wood comes from the dead trees and food from chorus fruit. The only water is ice, in
   pockets in the stone below. Iron, coal, gold, diamonds and redstone are where you'd expect them.
2. Find **Rift Ore** in the deepslate, below height -8. It needs an iron pickaxe, and exists
   nowhere else. Fortune works.
3. Craft a **Rift Key** from 4 Rift Shards, 2 diamonds, 2 gold ingots and an ender pearl.
4. Use the key on the ground, at least 17 blocks from spawn. It turns into a portal to your world.

Only you can break your portal, and nobody can open one on land that someone else has claimed.
Another portal in your world leads back. You have one of each:

- **Move the portal in the hub:** hold the attack button on it for 3 seconds. You get the key back to open a
  portal somewhere else, but from then on it only works for you. If you can't reach your portal, use
  another Rift Key: the old portal closes, and you get its key back.
- **Move the portal at home:** use a Rift Key at home, in the Overworld. That uses up the key. Visitors arrive here too.

## Friends

Craft a **Rift Charm** from a Rift Shard, a gold ingot and 3 string, and use it on your portal in the
hub. Whoever carries it can go through at any time, also when you're away. It asks for no name, so it
can be lent, lost or stolen. To make all your charms useless, open a new portal.

Friends who log out in your world are back there when they join, until you open a new portal or break the old one.

Friends can build and open chests like you can, except where you've claimed land and they aren't in your team.

## Raids

Raids are **off** until you turn them on. Then anyone who reaches a player's portal can go through it
while that player is online, and only walls and claims stop them. Claim the land around your portal
in the hub, and build walls around it, with no gaps.

- The owner gets a message when a raider comes in.
- Raiders arrive at the portal at home. Going back through it is the only way out, unless they die or
  the raid ends. Whoever logs out keeps what they carry, like on any server. They're back in the raid when they join again,
  or in the hub if it's over by then.
- They can't use commands there, except to talk, and can't claim land.
- They can break, take and fight for everything that isn't claimed.
- A raid can't start while the owner is offline. If the owner leaves during one, it ends after 5 minutes.

Don't turn raids on before the inventory checks in `HALO_CHECKS.md` have passed. And back up first. To turn them on, set `raids = true` in
`data/hub/config/tendrils-common.toml`. It works within seconds, without a restart.

## Spawn

Everything within 16 blocks of spawn is protected, and everyone can build further out. To decorate spawn, be an operator in creative
mode. To change the size, edit `config/tendrils-common.toml` in the hub's data.

## If it doesn't work

| What you see | What to do |
|---|---|
| "Your versions don't match this server" | Do what the message says |
| Kicked with a mod or channel mismatch | A mod was added, removed or changed on the client |
| "Your items are still in home-1" | That server crashed or is still saving. Once it runs again, they can join |
| The same, and that server is gone for good | `docker compose exec hub rcon-cli tendrils unlock TheirName`. It explains what they get |
| "You're in the shared world now" when you join | You can't be where you logged out. The message says why. Your items are with you |
| "This world is being backed up" | Wait until `./backup.sh` is done. Nobody can travel until then |
| A link is frozen | See "Frozen links" below |
| `Unable to verify player details` | Run `./deploy.sh`, then `docker compose restart` |
| `too many known packs`, or a limit error in the proxy log | Raise the matching number in `base.yml` |
| Kicked with a timeout while switching | Raise `read-timeout` in `proxy/velocity.toml.template` |
| `Permission denied` in the logs (Fedora and similar) | SELinux: add `:z` to the volumes in `base.yml` and `plan.py` |
| Velocity 4.4.1 won't download or misbehaves | Set `VELOCITY_VERSION=4.3.1` in `.env` |

## Frozen links

Every transfer between servers is checked after a crash. If the books can't be made to
match, for example after restoring a backup, Tendrils stops that link and tells operators
instead of guessing. `tendrils status` in a server's console shows why.

- `tendrils link reset "<link>" confirm` writes off what's unfinished on one link.
- `tendrils accept-world confirm` does that for a whole server after restoring its backup.

## Safety

- Don't open port 25565 on your router yet. Homes refuse strangers, but that hasn't been tested on
  the real network.
- Keep `secrets/` and `proxy/forwarding.secret` private, and never commit them.
- Backups go to `backups/` on the same disk. Copy them somewhere else too.
- `./try.sh back` returns to the last approved version if a new one doesn't work.
- `docker compose down` stops everything and keeps your worlds.
