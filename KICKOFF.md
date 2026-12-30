# Build in the cloud, check on the Halo

Agents write and test the code in the cloud. You run one command on the Halo to
try it for real. The full network can't run in most cloud environments, because
it needs about 31 GB of memory for just the hub and one home.

## 1. Put the project on GitHub

Make an empty **private** repository, then in this folder:

    git init -b master
    git add .
    git commit -m "Tendrils starting point"
    git remote add origin git@github.com:YOU/tendrils.git
    git push -u origin master
    git push origin master:dev

`.gitignore` already leaves out your password file, worlds, backups and the server pack.

## 2. Set up the cloud environment

- **Repository:** the one you just made
- **Java:** 21, with Gradle
- **Network:** keep the package-manager sites allowed, and add these:

      *.neoforged.net
      *.mojang.com
      *.minecraft.net
      *.modrinth.com
      *.papermc.io
      modmaven.dev

If the agent reports another blocked site, check what it is before adding it.
Don't put any passwords or keys in the environment. It doesn't need them.

## 3. Start the agent

Paste this. Remove the EULA line if you don't accept it (https://aka.ms/MinecraftEULA).

> Read AGENTS.md completely. You are the coordinator, working in the cloud. You can't
> reach my server. I check work there with `./try.sh dev` and paste you the report.
>
> I accept the Minecraft EULA for the test servers in `ci/`.
>
> First run `python3 -m unittest discover -s tests`, check that you can download NeoForge
> and build an empty mod, and tell me what is blocked or unclear in AGENTS.md.
> Then build WP3. While you do that, I'll run WP0 on my server.
>
> Use a separate agent and branch for each work package. Merge into `dev`, never `master`.
> R1 (dedicated cores for every server) is mandatory. Ask me at gates G1 to G7.
> At the end of each wave, stop and give me a checklist to test in the game.

## 4. Check on the Halo

First time only: clone the repository, put `ServerFiles-8.8.zip` in `pack/`, and run
`./setup.sh`. Then:

1. Run `./deploy.sh` for WP0, and do the 20-switch test in `README.md`.
2. After each wave, run `./try.sh dev` when nobody is playing.
3. Do the agent's in-game checklist.
4. If it all passes, merge `dev` into `master`. If not, paste the report to the agent.

`try.sh` runs the agent's code on your machine. It shows what changed and asks first.
