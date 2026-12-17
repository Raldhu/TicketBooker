#!/usr/bin/env bash
# Stops the server started by start-server.sh.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PID_FILE="$ROOT/server/build/run/server.pid"

if [[ ! -f "$PID_FILE" ]]; then echo "Server is not running (no pid file)."; exit 0; fi
PID="$(cat "$PID_FILE")"
if kill -0 "$PID" 2>/dev/null; then
  kill "$PID"
  for _ in $(seq 1 10); do kill -0 "$PID" 2>/dev/null || break; sleep 1; done
  if kill -0 "$PID" 2>/dev/null; then echo "Forcing stop..."; kill -9 "$PID"; fi
  echo "Server stopped (pid $PID)."
else
  echo "Server was not running."
fi
rm -f "$PID_FILE"
