#!/usr/bin/env bash
# Deploy/update the Filmografo server on the NAS. Run from the repo root: bash deploy/deploy.sh
set -euo pipefail

NAS="${NAS:-jacopo@192.168.50.3}"
DEST="/volume1/docker/filmografo"
DOCKER="sudo -n /usr/local/bin/docker"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"

echo "→ copying server to $NAS:$DEST"
ssh "$NAS" "sudo -n mkdir -p $DEST/server $DEST/data && sudo -n chown -R \$(id -u):\$(id -g) $DEST/server"
tar -C "$ROOT" --exclude='.venv' --exclude='__pycache__' --exclude='.pytest_cache' --exclude='tests' \
    -cf - server deploy/docker-compose.yml \
  | ssh "$NAS" "cd $DEST && rm -rf server/app && tar -xf - && mv -f deploy/docker-compose.yml . && rmdir deploy"

# First deploy: create .env with a random token (kept on the NAS only).
ssh "$NAS" "cd $DEST && if [ ! -f .env ]; then
  printf 'FILMOGRAFO_TOKEN=%s\nTMDB_TOKEN=\nFILMOGRAFO_LANGUAGE=it-IT\nFILMOGRAFO_SCAN_MINUTES=15\n' \"\$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n')\" > .env
  chmod 600 .env; echo '→ created .env with a new token'; fi"

echo "→ building and starting"
ssh "$NAS" "cd $DEST && $DOCKER compose up -d --build 2>&1 | tail -5 && $DOCKER ps --filter name=filmografo --format '{{.Names}}  {{.Status}}'"
