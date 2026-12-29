# Halo checks

Everything the owner still has to test on the real machine. Nothing here has been
tried on real ATM10. "Passed in the cloud" only means that automated tests passed.

Do the checks in order. If one fails, stop, and paste the newest file in `reports/` to the agent.
Agents: add checks when a package passes in the cloud. Only the owner ticks them.

## Before the first check

- [ ] **The repository needs a branch called `main`.** GitHub only has `master`, and `try.sh`
      compares against `origin/main`, so it stops with an error.
      Steps: on GitHub, open Settings > General > Default branch and rename `master` to `main`.
      Pass: `git ls-remote --heads origin main` prints one line.
- [ ] Put `ServerFiles-8.8.zip` in `pack/` and run `./setup.sh` (gate G1).
      Pass: it ends with `Ready.`

## WP0 First boot

- [ ] **Deploy.** Run `./try.sh dev` when nobody is playing, then `./deploy.sh` once more.
      Pass: both runs end with `PASS`.
- [ ] **Dedicated cores (R1).** Run `./check.py` while both servers are running.
      Pass: `every server has its own physical cores` says `ok`.
- [ ] **Switching (G2).** Join with ATM10 8.8 and switch between the hub and `home-1` 20 times.
      Pass: no disconnects.
- [ ] **Load.** While a script loads terrain in the hub, run `./check.py` and watch the tick
      time in `home-1`. Pass: `PASS`, and `home-1` keeps its normal tick time.
