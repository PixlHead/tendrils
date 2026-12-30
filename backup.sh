#!/usr/bin/env bash
# Backs up the database and every server, or just the servers you name: ./backup.sh home-1
# Skips logs, mods and libraries, which are reinstalled on start.
# Never deletes old backups.
set -euo pipefail
cd "$(dirname "$0")"
umask 077
[ -f cpu-plan.json ] || { echo "ERROR: there's no cpu-plan.json yet. Run ./setup.sh first." >&2; exit 1; }
# R2: compressing is heavy, so stay off the game servers' cores. Everything started below inherits this.
taskset -cp "$(python3 -c 'import json; print(*json.load(open("cpu-plan.json"))["system"], sep=",")')" $$ >/dev/null
mkdir -p backups
stamp=$(date +%Y%m%d-%H%M%S)
paused=""
rcon() { docker compose exec -T "$1" rcon-cli "${@:2}"; }
resume() { if [ -n "$paused" ]; then rcon "$paused" save-on >/dev/null || echo "WARNING: run 'save-on' on $paused" >&2; paused=""; fi; }
trap resume EXIT

# archive <name> <file>: copies data/<name>. A running server still replaces level.dat and player
# files with saving off. Tar then says that their folder changed, which is harmless: it has the
# old file or the new one, both complete. If a file itself changed or went missing, start again.
archive() {
  local name=$1 file=$2 try status output line path problems
  for try in 1 2 3; do
    status=0
    output=$(LC_ALL=C tar -czf "$file" --exclude="data/$name/logs" --exclude="data/$name/mods" \
      --exclude="data/$name/libraries" "data/$name" 2>&1) || status=$?
    [ "$status" -ne 0 ] || return 0
    problems=""
    while IFS= read -r line; do
      path=${line#tar: }
      path=${path%: file changed as we read it}
      if [ "$line" = "tar: $path: file changed as we read it" ] && [ -d "$path" ]; then continue; fi
      problems+="  $line"$'\n'
    done <<< "$output"
    if [ "$status" -eq 1 ] && [ -z "$problems" ]; then return 0; fi
    printf '%s: attempt %s of 3 is not a good copy:\n%s' "$name" "$try" "$problems" >&2
    [ "$status" -eq 1 ] || break       # 1 means "files changed". Anything else won't get better.
  done
  rm -f "$file"
  echo "ERROR: $name was not backed up." >&2
  return 1
}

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
    paused=$name                       # stop saving, so chunks don't change mid-copy
    rcon "$name" save-off >/dev/null
    rcon "$name" save-all flush >/dev/null
  fi
  out="backups/$name-$stamp.tar.gz"
  archive "$name" "$out.partial"
  gzip -t "$out.partial"
  mv "$out.partial" "$out"
  resume
  echo "$name: $out ($(du -h "$out" | cut -f1))"
done
