#!/usr/bin/env bash
# SPDX-License-Identifier: AGPL-3.0-only
#
# Starts a real ShootBox server (SQLite) and the built web app, seeds a few shoots and runs the Playwright tests.
# Build the server first: cd server && ./gradlew installDist
#
#   cd web && pnpm build && e2e/run.sh
set -euo pipefail

WEB=$(cd "$(dirname "$0")/.." && pwd)
ROOT=$(cd "$WEB/.." && pwd)
WORK=$(mktemp -d)
API_PORT=${SHOOTBOX_E2E_API_PORT:-18091}
WEB_PORT=${SHOOTBOX_E2E_WEB_PORT:-13000}
SERVER_BIN=$ROOT/server/build/install/shootbox-server/bin/shootbox-server

cleanup() {
  [[ -n "${WEB_PID:-}" ]] && kill "$WEB_PID" 2>/dev/null || true
  [[ -n "${SERVER_PID:-}" ]] && kill "$SERVER_PID" 2>/dev/null || true
  rm -rf "$WORK"
}
trap cleanup EXIT

[[ -x $SERVER_BIN ]] || { echo "build the server first: cd server && ./gradlew installDist" >&2; exit 1; }
newest_source=$(find "$ROOT/server/src/main" -type f -newer "$(ls "$ROOT"/server/build/install/shootbox-server/lib/shootbox-server-*.jar | head -1)" -print -quit)
[[ -z $newest_source ]] || { echo "the server build is older than $newest_source: run ./gradlew installDist" >&2; exit 1; }
newest_web=$(find "$WEB/src" -type f -newer "$WEB/.next/BUILD_ID" -print -quit 2>/dev/null || true)
[[ -z $newest_web || ! -f $WEB/.next/BUILD_ID ]] || { echo "the web build is older than $newest_web: run pnpm build" >&2; exit 1; }
[[ -f $WEB/.next/BUILD_ID ]] || { echo "build the web app first: pnpm build" >&2; exit 1; }

SHOOTBOX_DATA_DIR=$WORK/data SHOOTBOX_PORT=$API_PORT SHOOTBOX_COOKIE_SECURE=false \
  SHOOTBOX_ADMIN_EMAIL=han@rebels.example SHOOTBOX_ADMIN_PASSWORD='a long passphrase here' \
  "$SERVER_BIN" >"$WORK/server.log" 2>&1 &
SERVER_PID=$!
for _ in $(seq 1 60); do curl -sf "http://127.0.0.1:$API_PORT/v1/health" >/dev/null 2>&1 && break; sleep 0.5; done
curl -sf "http://127.0.0.1:$API_PORT/v1/health" >/dev/null || { tail -20 "$WORK/server.log" >&2; exit 1; }

A=http://127.0.0.1:$API_PORT/v1
JAR=$WORK/jar
curl -sf -c "$JAR" -H 'Content-Type: application/json' \
  -d '{"email":"han@rebels.example","password":"a long passphrase here"}' "$A/auth/login" >/dev/null
seed() { curl -sf -b "$JAR" -H 'Content-Type: application/json' -d "$1" "$A/shoots" | python3 -c 'import sys,json; print(json.load(sys.stdin)["id"])'; }
SUMMER=$(seed '{"name":"Summer campaign","mode":"collaboration","clientName":"Tatooine Sports"}')
# sharing it is activity, so the card shows somebody is in the shoot
curl -sf -b "$JAR" -H 'Content-Type: application/json' -d '{"role":"client"}' "$A/shoots/$SUMMER/shares" >/dev/null
seed '{"name":"Skywalker wedding","mode":"presentation","clientName":"Private client"}' >/dev/null
seed '{"name":"Autumn lookbook","mode":"collaboration","clientName":"Naboo Couture"}' >/dev/null

# the standalone server expects the built files beside it
mkdir -p "$WEB/.next/standalone/.next" && rm -rf "$WEB/.next/standalone/.next/static" && cp -r "$WEB/.next/static" "$WEB/.next/standalone/.next/static"
[[ -d $WEB/public ]] && cp -r "$WEB/public" "$WEB/.next/standalone/" || true

if curl -s -o /dev/null "http://127.0.0.1:$WEB_PORT/"; then
  echo "port $WEB_PORT is in use: stop what runs there or set SHOOTBOX_E2E_WEB_PORT" >&2; exit 1
fi
SHOOTBOX_API_URL=http://127.0.0.1:$API_PORT PORT=$WEB_PORT HOSTNAME=127.0.0.1 \
  node "$WEB/.next/standalone/server.js" >"$WORK/web.log" 2>&1 &
WEB_PID=$!
for _ in $(seq 1 60); do curl -s -o /dev/null "http://127.0.0.1:$WEB_PORT/login" && break; sleep 0.5; done

cd "$WEB"
SHOOTBOX_WEB_URL=http://127.0.0.1:$WEB_PORT pnpm exec playwright test
