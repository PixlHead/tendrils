#!/usr/bin/env bash
# Backs up every server, or just the ones you name: ./backup.sh home-1
# Skips logs, mods and libraries, which are reinstalled on start.
# Never deletes old backups.
set -euo pipefail
cd "$(dirname "$0")"
umask 077
mkdir -p backups
stamp=$(date +%Y%m%d-%H%M%S)
paused=""
rcon() { docker compose exec -T "$1" rcon-cli "${@:2}"; }
resume() { if [ -n "$paused" ]; then rcon "$paused" save-on >/dev/null || echo "WARNING: run 'save-on' on $paused" >&2; paused=""; fi; }
trap resume EXIT

if [ $# -eq 0 ]; then
  mapfile -t names < <(python3 -c 'import json; print(*json.load(open("cpu-plan.json"))["servers"], sep="\n")')
else
  names=("$@")
fi
if [ $# -eq 0 ] && [ -n "$(docker compose ps -q --status running db)" ]; then
  out="backups/db-$stamp.sql.gz"
  docker compose exec -T db sh -c \
    'exec mariadb-dump -utendrils -p"$(cat /run/tendrils/db.password)" --single-transaction tendrils' | gzip > "$out.partial"
  gzip -t "$out.partial"
  mv "$out.partial" "$out"
  echo "database: $out"
fi
for name in "${names[@]}"; do
  if ! compgen -G "data/$name/*/level.dat" >/dev/null; then
    echo "$name: no world yet, skipped"; continue
  fi
  if [ -n "$(docker compose ps -q --status running "$name")" ]; then
    paused=$name                       # stop saving, so files don't change mid-copy
    rcon "$name" save-off >/dev/null
    rcon "$name" save-all flush >/dev/null
  fi
  out="backups/$name-$stamp.tar.gz"
  tar -czf "$out.partial" --exclude="data/$name/logs" --exclude="data/$name/mods" \
    --exclude="data/$name/libraries" "data/$name"
  gzip -t "$out.partial"
  mv "$out.partial" "$out"
  resume
  echo "$name: $out ($(du -h "$out" | cut -f1))"
done
