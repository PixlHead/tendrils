#!/usr/bin/env bash
# Prepares the network. Safe to run again: it keeps your .env and secret.
set -euo pipefail
cd "$(dirname "$0")"

fail() { echo "ERROR: $*" >&2; exit 1; }
set_env() { sed -i "s|^$1=.*|$1=$2|" .env; }
get_env() { grep -E "^$1=" .env | tail -1 | cut -d= -f2-; }

command -v docker >/dev/null || fail "Docker isn't installed: https://docs.docker.com/engine/install/"
docker compose version >/dev/null 2>&1 || fail "The Docker Compose plugin is missing."
command -v python3 >/dev/null || fail "Python 3 is missing."
[ "$(id -u)" -ne 0 ] || fail "Run this as your normal user, not root."

[ -f .env ] || cp .env.example .env
[ -n "$(get_env HOST_UID)" ] || set_env HOST_UID "$(id -u)"
[ -n "$(get_env HOST_GID)" ] || set_env HOST_GID "$(id -g)"

if [ "$(get_env EULA)" != "TRUE" ]; then
  [ -t 0 ] || fail "A person must accept the Minecraft EULA: run ./setup.sh in a terminal."
  echo "Minecraft servers require you to accept https://aka.ms/MinecraftEULA"
  read -r -p "Do you accept it? Type yes: " answer
  [ "$answer" = "yes" ] || fail "The servers can't run without accepting the EULA."
  set_env EULA TRUE
fi

# One secret, shared by the proxy and every game server.
umask 077
if [ ! -s proxy/forwarding.secret ]; then
  secret=$(od -An -N24 -tx1 /dev/urandom | tr -d ' \n')
  printf '%s' "$secret" > proxy/forwarding.secret
fi
mkdir -p secrets
if [ ! -s secrets/db.password ]; then
  # Once the database exists, a new password would lock the servers out of it.
  [ ! -d data/db/mysql ] || fail "secrets/db.password is missing, but the database exists. Restore that file."
  secret=$(od -An -N24 -tx1 /dev/urandom | tr -d ' \n')
  printf '%s' "$secret" > secrets/db.password
fi
mkdir -p shared/config
sed "s|@SECRET@|$(cat proxy/forwarding.secret)|" \
  shared/proxy-compatible-forge.toml.template > shared/config/proxy-compatible-forge.toml
umask 022

# Fails if any server can't have its own cores, or memory is too low.
python3 plan.py
docker compose config --quiet || fail "The Docker files have a problem (see above)."

pack="pack/$(get_env SERVER_PACK)"
if [ ! -f "$pack" ]; then
  echo
  echo "Almost done. Download $(get_env SERVER_PACK) from CurseForge"
  echo "(ATM10 > Files > your version > Additional Files) and save it as:"
  echo "  $PWD/$pack"
  echo "Then run ./setup.sh again."
  exit 1
fi
echo "Ready. Start with: ./deploy.sh"
