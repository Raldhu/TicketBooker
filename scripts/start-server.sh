#!/usr/bin/env bash
# Starts the fake booking server in the background. Phones on the same Wi-Fi find it by themselves.
#   ./scripts/start-server.sh            start the server
#   ./scripts/start-server.sh --install  also build the app and install it on a USB-connected phone
#   ./scripts/start-server.sh --reset-db delete all bookings first (asks to confirm)
#   ./scripts/start-server.sh --no-sign-in  for working on the web app: anyone can say they're anyone,
#                                        so it keeps its own database, apart from your real bookings
# Settings (environment): PORT (8080), HOLD_TTL_SECONDS (120), SIMULATE_CROWD (true),
#                         DB_PATH (server/data/bookings.db), STAFF_EMAILS (gate scanner users),
#                         FIREBASE_PROJECT_ID (read from app/google-services.json when present)
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
RUN_DIR="$ROOT/server/run"
PID_FILE="$RUN_DIR/server.pid"
LOG_FILE="$RUN_DIR/server.log"
PORT="${PORT:-8080}"
SIGN_IN=true
if [[ " $* " == *" --no-sign-in "* ]]; then SIGN_IN=false; fi
if $SIGN_IN; then DEFAULT_DB="$ROOT/server/data/bookings.db"; else DEFAULT_DB="$ROOT/server/data/no-sign-in/bookings.db"; fi
export DB_PATH="${DB_PATH:-$DEFAULT_DB}"
# Sign-in: use the Firebase project from the app's google-services.json, unless set already.
# Without it the server runs in development mode (trusts the X-User-Id header).
if ! $SIGN_IN; then
  FIREBASE_PROJECT_ID=""
elif [[ -z "${FIREBASE_PROJECT_ID:-}" && -f "$ROOT/app/google-services.json" ]]; then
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
  # It keeps the sign-in settings it was started with, whatever was asked for now.
  RUNNING="$(curl -sf -m 5 "http://127.0.0.1:$PORT/server-info" | python3 -c 'import json,sys; print(json.load(sys.stdin).get("firebaseProject") or "")' 2>/dev/null || true)"
  if [[ "$RUNNING" != "$FIREBASE_PROJECT_ID" ]]; then
    echo "But its sign-in is ${RUNNING:-off}, and you asked for ${FIREBASE_PROJECT_ID:-off}. Stop it, then run this again."; exit 1
  fi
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

# For typing into the app, if a phone can't find the server by itself.
IP="$(ip -4 route get 1.1.1.1 2>/dev/null | awk '{for (i=1;i<NF;i++) if ($i=="src") print $(i+1)}')"
[[ -z "$IP" ]] && IP="$(ipconfig getifaddr en0 2>/dev/null || true)"   # macOS
URL="http://${IP:-127.0.0.1}:$PORT"
echo "Server is up."
echo "  Phones on the same Wi-Fi connect by themselves. Address, if asked for: $URL"
if [[ -n "$FIREBASE_PROJECT_ID" ]]; then echo "  Sign-in: Firebase project $FIREBASE_PROJECT_ID; gate staff: ${STAFF_EMAILS:-(none, set STAFF_EMAILS)}"; else echo "  Sign-in: OFF (development mode, X-User-Id trusted)"; fi
# The website only works with this server if both use the same Firebase project.
WEB_PROJECT="$(sed -n 's/^VITE_FIREBASE_PROJECT_ID=["'\'']\{0,1\}\([a-z0-9-]*\).*/\1/p' "$ROOT/web/.env.local" 2>/dev/null | tail -1 || true)"
if [[ -n "$WEB_PROJECT" && "$WEB_PROJECT" != "$FIREBASE_PROJECT_ID" ]]; then
  echo "  WARNING: web/.env.local uses Firebase project $WEB_PROJECT, but this server's sign-in is ${FIREBASE_PROJECT_ID:-off}. Signing in on the website won't work."
fi
echo "  Logs: $LOG_FILE"
echo "  Bookings database: $DB_PATH"

if [[ " $* " == *" --install "* ]]; then
  echo "Building and installing the app..."
  (cd "$ROOT" && ./gradlew -q :app:installDebug)
  echo "Installed. The USB cable can be unplugged."
fi
