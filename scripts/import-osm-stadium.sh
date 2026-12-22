#!/usr/bin/env bash
# Imports a real stadium's shape from OpenStreetMap as a bookable venue.
#   ./scripts/import-osm-stadium.sh --name "Wembley Stadium" --id wembley
#   ./scripts/import-osm-stadium.sh --osm relation/12942436
#   ./scripts/import-osm-stadium.sh --at 41.3809,2.1228 --display-name "Barcelona Stadium"
# Options: --id <venue id>  --display-name <name shown in the app>  --max-rows <rows per tier, default 20>
#          --pitch way/<id>  which field is the stadium's, when the importer can't tell
#          --force true  import a ground for another sport anyway (drawn with a football pitch)
#          --save-raw <file> / --from-raw <file>  keep the download / re-run offline from it
# Afterwards restart the server (./scripts/stop-server.sh && ./scripts/start-server.sh) to serve it.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
[[ $# -eq 0 ]] && set -- --help
ARGS=""
for a in "$@"; do ARGS+="'${a//\'/\'\\\'\'}' "; done
cd "$ROOT"
EXIT_FILE="server/build/tmp/importOsmStadium.exit"
rm -f "$EXIT_FILE"
./gradlew -q --console=plain :server:importOsmStadium -PexitCodeFile=true --args="$ARGS"
exit "$(cat "$EXIT_FILE")"
