#!/usr/bin/env bash
# Deploy/update the Filmografo server on the NAS. Run from the repo root:
#   NAS=user@nas-ip bash deploy/deploy.sh      (or put NAS=… in deploy/local.env, see local.env.example)
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
# Your own addresses live in deploy/local.env (git-ignored); a value given on the command line wins.
_nas="${NAS:-}"
[ -f "$ROOT/deploy/local.env" ] && . "$ROOT/deploy/local.env"
NAS="${_nas:-${NAS:-}}"
: "${NAS:?set NAS=user@nas-ip, or put it in deploy/local.env}"
DEST="/volume1/docker/filmografo"
DOCKER="sudo -n /usr/local/bin/docker"

echo "→ copying server to $NAS:$DEST"
ssh "$NAS" "sudo -n mkdir -p $DEST/server $DEST/data && sudo -n chown -R \$(id -u):\$(id -g) $DEST/server"
tar -C "$ROOT" --exclude='.venv' --exclude='__pycache__' --exclude='.pytest_cache' --exclude='tests' \
    -cf - server deploy/docker-compose.yml \
  | ssh "$NAS" "cd $DEST && rm -rf server/app && tar -xf - && mv -f deploy/docker-compose.yml . && rmdir deploy"

# First deploy: create .env with a random token (kept on the NAS only).
ssh "$NAS" "cd $DEST && if [ ! -f .env ]; then
  printf 'FILMOGRAFO_TOKEN=%s\nTMDB_TOKEN=\nFILMOGRAFO_LANGUAGE=it-IT\nFILMOGRAFO_SCAN_MINUTES=15\n' \"\$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n')\" > .env
  chmod 600 .env; echo '→ created .env with a new token'; fi"

# Consistent copy of the database before every update (keeps the last 5). Skipped on the first deploy.
echo "→ backing up the database"
ssh "$NAS" "cd $DEST && if $DOCKER ps -q --filter name=^filmografo\$ | grep -q .; then
  $DOCKER exec filmografo python -c \"import sqlite3,time; s=sqlite3.connect('/data/filmografo.db'); d=sqlite3.connect('/data/backup-'+time.strftime('%Y%m%d-%H%M%S')+'.db'); s.backup(d); d.close()\" \
    && ls -1t data/backup-*.db | tail -n +6 | xargs -r sudo -n rm -f; ls -1t data/backup-*.db | head -1; fi"

echo "→ building and starting"
ssh "$NAS" "cd $DEST && $DOCKER compose up -d --build 2>&1 | tail -5 && $DOCKER ps --filter name=filmografo --format '{{.Names}}  {{.Status}}'"
