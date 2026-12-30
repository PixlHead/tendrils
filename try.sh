#!/usr/bin/env bash
# Tries an agent's branch on this machine:  ./try.sh dev
# Run it when nobody is playing. Worlds are backed up before anything restarts.
set -euo pipefail

# In a function, so bash has read it all before git replaces this file.
main() {
  cd "$(dirname "$0")"
  local branch=${1:-dev} report status=0
  if [ -n "$(git status --porcelain)" ]; then
    echo "ERROR: you have uncommitted changes. Commit or stash them first." >&2; exit 1
  fi
  git fetch --quiet origin master "$branch"
  echo "Changes in $branch compared with master:"
  git --no-pager log --oneline -20 "origin/master..origin/$branch"
  git --no-pager diff --stat "origin/master...origin/$branch"
  read -r -p "Run this on this machine? Type yes: " answer
  [ "$answer" = yes ] || { echo "Nothing changed."; exit 1; }

  git checkout --quiet --detach "origin/$branch"
  mkdir -p reports
  report="reports/$(date +%Y%m%d-%H%M%S)-${branch//\//-}.txt"
  { echo "branch $branch, commit $(git rev-parse --short HEAD)"; ./deploy.sh; } 2>&1 | tee "$report" || status=$?
  echo
  if [ "$status" -eq 0 ]; then
    echo "PASSED. Now do the in-game checks, then merge $branch into master."
  else
    echo "FAILED. Paste $report to your agent."
  fi
  echo "To go back:  git checkout master && ./deploy.sh"
  exit "$status"
}
main "$@"
