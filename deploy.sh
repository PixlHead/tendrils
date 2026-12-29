#!/usr/bin/env bash
# The only way to deploy: test, plan, back up, start, verify.
# Stops at the first failure. Servers that didn't change keep running.
# A server removed from instances.conf is stopped, but its data is kept.
set -euo pipefail
cd "$(dirname "$0")"
echo "== 1/5 Tests";   python3 -m unittest discover -s tests -q
echo "== 2/5 Plan";    ./setup.sh
echo "== 3/5 Backup";  ./backup.sh
echo "== 4/5 Start";   docker compose up -d --remove-orphans --wait --wait-timeout 2700
echo "== 5/5 Verify";  python3 check.py
