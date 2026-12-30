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
Multiplayer. You arrive in the hub.

Give each player their home once. They must have joined the hub before:

    docker compose exec hub rcon-cli tendrils home assign home-1 TheirName

To become an operator, do this while you're online on that server:

    docker compose exec hub rcon-cli op YourName

| Command | What it does |
|---|---|
| `/home` | Go to your own world |
| `/hub` | Go back to the hub |
| `/visit <player>` | Visit someone who invited or trusts you |
| `/home invite <player>` | Let someone in for an hour |
| `/home trust <player>` | Let someone in at any time, also when you're away |
| `/home untrust <player>` | Take that back. If they're visiting, they go to the hub |
| `/home guests` | See who can come in |
| `/home spot` | Visitors arrive where you're standing |
| `/home power` | See how much power is waiting, on its way, or in the hub |

Guests can build and open chests like you can, so only let in people you trust.
Test it by switching 20 times. Inventories are **not** shared yet.

## Power from home

Power on **channel 1** of Powah's ender network at home goes to channel 1 in the hub.

1. At home, connect your generators to an Ender Cell on channel 1, with Ender Extenders in it.
   That's Powah's normal way to give a channel room for power.
2. In the hub, put down an Ender Cell or Ender Gate on channel 1 and connect your machines.
   It needs no extenders there: everyone gets a buffer of 1 billion FE.

It goes one way, up to 20 million FE per second (1 million per tick), and the hub keeps running
on its buffer when your home is offline. Use another channel for power you want to keep at home.
`/home power` shows what's happening. The limits are in `config/tendrils-common.toml`.

## The hub

The hub is an empty world with a platform at spawn. Everything within 48 blocks of spawn is
protected, and everyone can build further out. To decorate spawn, be an operator in creative
mode. To change the size, edit `config/tendrils-common.toml` in the hub's data.

## If it doesn't work

| What you see | What to do |
|---|---|
| "Your versions don't match this server" | Do what the message says |
| Kicked with a mod or channel mismatch | A mod was added, removed or changed on the client |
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
