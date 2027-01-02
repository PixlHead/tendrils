#!/usr/bin/env bash
# Runs every cloud test, one after the other. Stops at the first failure.
set -euo pipefail
cd "$(dirname "$0")/.."
python3 -m unittest discover -s tests -q
for test in unit version_check hub_check door_check portal_check switching visit_check one_server_check "$@"; do
  echo "== $test"
  python3 "ci/$test.py" > "ci/last-$test.log" 2>&1 || { grep -E "FAIL|error" "ci/last-$test.log" | head -20; exit 1; }
  echo "$(grep -c '^ok\| PASSED$' "ci/last-$test.log") checks, $(tail -n 5 "ci/last-$test.log" | grep PASS)"
done
