#!/usr/bin/env bash
# Checks the venue files and explains any mistakes in plain words. Changes nothing, and is safe to
# run while the server is running.
#   ./scripts/check-venues.sh                 check every venue
#   ./scripts/check-venues.sh wembley         check one
#   ./scripts/check-venues.sh --dir <folder>  check another folder of venue files
# Exits with 1 if any venue has mistakes. The server leaves those venues out and serves the rest.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ARGS=""
for a in "$@"; do ARGS+="'${a//\'/\'\\\'\'}' "; done
cd "$ROOT"
EXIT_FILE="server/build/tmp/checkVenues.exit"
rm -f "$EXIT_FILE"
./gradlew -q --console=plain :server:checkVenues -PexitCodeFile=true ${ARGS:+--args="$ARGS"}
exit "$(cat "$EXIT_FILE")"
