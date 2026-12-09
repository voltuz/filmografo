#!/usr/bin/env bash
# Install/update the Filmografo app on the Shield and hand it the server address + token.
# Usage: bash deploy/install-shield.sh <shield-ip>
# Env:   NAS=user@nas-ip (default jacopo@192.168.50.3)   ADB=path/to/adb   APK=path/to/apk
set -euo pipefail
SHIELD="${1:?usage: install-shield.sh <shield-ip>}"
NAS="${NAS:-jacopo@192.168.50.3}"
NAS_HOST="${NAS#*@}"
ADB="${ADB:-/c/Android/sdk/platform-tools/adb.exe}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
APK="${APK:-$ROOT/client/app/build/outputs/apk/release/app-release.apk}"

"$ADB" connect "$SHIELD:5555"
"$ADB" -s "$SHIELD:5555" install -r "$APK"
TOKEN=$(ssh -o BatchMode=yes "$NAS" 'sudo -n grep FILMOGRAFO_TOKEN /volume1/docker/filmografo/.env | cut -d= -f2' 2>/dev/null)
# The token is only accepted on first launch (while the app is not configured yet).
"$ADB" -s "$SHIELD:5555" shell am start -n it.filmografo.tv/.MainActivity \
  --es fg_server "http://$NAS_HOST:8484" --es fg_token "$TOKEN" >/dev/null
echo "Installed and launched on $SHIELD"
