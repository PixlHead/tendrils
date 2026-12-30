#!/usr/bin/env bash
# Tries an agent's branch on this machine:  ./try.sh dev
# Goes back to the last approved version:   ./try.sh back
# Run it when nobody is playing. Worlds are backed up before anything restarts.
set -euo pipefail

confirm() {
  read -r -p "$1 Type yes: " answer
  [ "$answer" = yes ] || { echo "Nothing changed."; exit 1; }
}

go_back() {
  local names
  echo "This stops the servers and deploys $1 again. Worlds and the database stay as they are."
  confirm "Go back to $1?"
  if [ -f compose.yaml ] && [ -f cpu-plan.json ]; then
    mapfile -t names < <(python3 -c 'import json; print(*json.load(open("cpu-plan.json"))["servers"], sep="\n")')
    docker compose stop proxy "${names[@]}"
  fi
  # The images copy our jars into data/, but never remove them. An older version can't run with
  # them. If the version has its own, they're copied again when the servers start.
  rm -f data/*/mods/tendrils.jar data/proxy/plugins/tendrils-proxy.jar
  git checkout --quiet "$1"
  echo "Now on $1, commit $(git rev-parse --short HEAD)."
  exec ./deploy.sh
}

# In a function, so bash has read it all before git replaces this file.
main() {
  cd "$(dirname "$0")"
  local branch=${1:-dev} base report status=0
  if [ -n "$(git status --porcelain)" ]; then
    echo "ERROR: you have uncommitted changes. Commit or stash them first." >&2; exit 1
  fi
  # The approved branch is GitHub's default branch, whatever it's called. Offline, use what git remembers.
  base=$(git ls-remote --symref origin HEAD 2>/dev/null | sed -n 's|^ref: refs/heads/\(.*\)[[:space:]]HEAD$|\1|p') || true
  [ -n "$base" ] || base=$(git symbolic-ref --short refs/remotes/origin/HEAD 2>/dev/null | sed 's|^origin/||') || true
  [ -n "$base" ] || { echo "ERROR: can't find the repository's default branch." >&2; exit 1; }
  if [ "$branch" = back ]; then go_back "$base"; fi

  git fetch --quiet origin "$base" "$branch"
  echo "Changes in $branch compared with $base:"
  git --no-pager log --oneline -20 "origin/$base..origin/$branch"
  git --no-pager diff --stat "origin/$base...origin/$branch"
  confirm "Run this on this machine?"

  git checkout --quiet --detach "origin/$branch"
  mkdir -p reports
  report="reports/$(date +%Y%m%d-%H%M%S)-${branch//\//-}.txt"
  { echo "branch $branch, commit $(git rev-parse --short HEAD)"; ./deploy.sh; } 2>&1 | tee "$report" || status=$?
  echo
  if [ "$status" -eq 0 ]; then
    echo "PASSED. Now do the in-game checks, then merge $branch into $base."
  else
    echo "FAILED. Paste $report to your agent."
  fi
  echo "To go back:  ./try.sh back"
  exit "$status"
}
main "$@"
