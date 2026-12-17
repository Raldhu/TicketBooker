#!/usr/bin/env bash
# Starts the fake booking server in the background and prints the address phones should use.
#   ./scripts/start-server.sh            start the server
#   ./scripts/start-server.sh --install  also build the app for this address and install it on a USB-connected phone
#   ./scripts/start-server.sh --reset-db delete all bookings first (asks to confirm)
# Settings (environment): PORT (8080), HOLD_TTL_SECONDS (120), SIMULATE_CROWD (true),
#                         DB_PATH (server/data/bookings.db), STAFF_EMAILS (gate scanner users),
#                         FIREBASE_PROJECT_ID (read from app/google-services.json when present)
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
RUN_DIR="$ROOT/server/run"
PID_FILE="$RUN_DIR/server.pid"
LOG_FILE="$RUN_DIR/server.log"
PORT="${PORT:-8080}"
export DB_PATH="${DB_PATH:-$ROOT/server/data/bookings.db}"
# Sign-in: use the Firebase project from the app's google-services.json, unless set already.
# Without it the server runs in development mode (trusts the X-User-Id header).
if [[ -z "${FIREBASE_PROJECT_ID:-}" && -f "$ROOT/app/google-services.json" ]]; then
  FIREBASE_PROJECT_ID="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["project_info"]["project_id"])' "$ROOT/app/google-services.json" 2>/dev/null || true)"
fi
export FIREBASE_PROJECT_ID="${FIREBASE_PROJECT_ID:-}"
# Emails allowed to use the gate scanner, comma-separated (e.g. STAFF_EMAILS=you@gmail.com).
export STAFF_EMAILS="${STAFF_EMAILS:-}"
mkdir -p "$RUN_DIR"

for arg in "$@"; do
  if [[ "$arg" == "--reset-db" ]]; then
    if [[ -f "$PID_FILE" ]] && kill -0 "$(cat "$PID_FILE")" 2>/dev/null; then
      echo "Stop the server first: ./scripts/stop-server.sh"; exit 1
    fi
    read -r -p "Delete every booking in $DB_PATH? [y/N] " answer
    if [[ "$answer" == [yY] ]]; then rm -f "$DB_PATH" "$DB_PATH-wal" "$DB_PATH-shm"; echo "Database deleted."; else echo "Kept."; fi
  fi
done

if [[ -f "$PID_FILE" ]] && kill -0 "$(cat "$PID_FILE")" 2>/dev/null; then
  echo "Server already running (pid $(cat "$PID_FILE")). Stop it with ./scripts/stop-server.sh"
else
  echo "Building server..."
  (cd "$ROOT" && ./gradlew -q :server:installDist)
  PORT="$PORT" nohup "$ROOT/server/build/install/server/bin/server" >"$LOG_FILE" 2>&1 &
  echo $! >"$PID_FILE"
  echo -n "Starting (pid $!)"
  for _ in $(seq 1 60); do
    if curl -sf "http://127.0.0.1:$PORT/health" >/dev/null; then break; fi
    if ! kill -0 "$(cat "$PID_FILE")" 2>/dev/null; then echo; echo "Server exited. Log: $LOG_FILE"; tail -20 "$LOG_FILE"; rm -f "$PID_FILE"; exit 1; fi
    echo -n "."; sleep 1
  done
  echo
  curl -sf "http://127.0.0.1:$PORT/health" >/dev/null || { echo "Server did not answer in 60s. Log: $LOG_FILE"; exit 1; }
fi

# Same choice of address as the app build: the interface on the default route.
IP="$(ip -4 route get 1.1.1.1 2>/dev/null | awk '{for (i=1;i<NF;i++) if ($i=="src") print $(i+1)}')"
[[ -z "$IP" ]] && IP="$(ipconfig getifaddr en0 2>/dev/null || true)"   # macOS
URL="http://${IP:-127.0.0.1}:$PORT"
echo "Server is up."
echo "  Phones on the same Wi-Fi: $URL"
if [[ -n "$FIREBASE_PROJECT_ID" ]]; then echo "  Sign-in: Firebase project $FIREBASE_PROJECT_ID; gate staff: ${STAFF_EMAILS:-(none, set STAFF_EMAILS)}"; else echo "  Sign-in: OFF (development mode, X-User-Id trusted)"; fi
echo "  Logs: $LOG_FILE"
echo "  Bookings database: $DB_PATH"

if [[ " $* " == *" --install "* ]]; then
  echo "Building and installing the app for $URL..."
  (cd "$ROOT" && ./gradlew -q :app:installDebug -PbookingBaseUrl="$URL")
  echo "Installed. The USB cable can be unplugged."
fi
