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
# test account of a throwaway server in a temp directory, the password is a test value

SHOOTBOX_DATA_DIR=$WORK/data SHOOTBOX_PORT=$API_PORT SHOOTBOX_COOKIE_SECURE=false SHOOTBOX_ORG_NAME='Rebel Photo' SHOOTBOX_ADMIN_NAME='Han Solo' \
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

# a gallery with real files and the marks of a client
json() { python3 -c "import sys,json; d=json.load(sys.stdin); print($1)"; }
GALLERY=$(seed '{"name":"E2E Gallery","mode":"collaboration","clientName":"Naboo Couture"}')
declare -A ASSET
# upload SHOOT PREFIX: the three test photos, ids in ASSET[PREFIX0401] and so on
upload() {
  for n in 0401 0402 0403; do
    f=$ROOT/cli/e2e/fixtures/IMG_$n.jpg
    up=$(curl -sf -b "$JAR" -H 'Content-Type: application/json' \
      -d "{\"filename\":\"IMG_$n.jpg\",\"size\":$(stat -c %s "$f"),\"contentType\":\"image/jpeg\"}" "$A/shoots/$1/assets" | json 'd["id"]')
    curl -sf -b "$JAR" -X PUT --data-binary @"$f" "$A/uploads/$up/parts/1" >/dev/null
    ASSET[$2$n]=$(curl -sf -b "$JAR" -X POST "$A/uploads/$up/complete" | json 'd["id"]')
  done
  for n in 0401 0402 0403; do
    for _ in $(seq 1 60); do
      [[ $(curl -sf -b "$JAR" "$A/assets/${ASSET[$2$n]}" | json 'd["state"]') == ready ]] && break; sleep 0.5
    done
  done
}
upload "$GALLERY" ""
LINK=$(curl -sf -b "$JAR" -H 'Content-Type: application/json' -d '{"role":"client"}' "$A/shoots/$GALLERY/shares" | json 'd["url"].split("/s/")[1]')
GUEST=$(curl -sf -H 'Content-Type: application/json' -d '{"displayName":"Leia O."}' "$A/share/$LINK/session" | json 'd["sessionToken"]')
mark() { curl -sf -X PUT -H "X-Share-Session: $GUEST" -H 'Content-Type: application/json' -d "$3" "$A/assets/${ASSET[$1]}/$2" >/dev/null; }
mark 0401 rating '{"stars":5}'; mark 0401 labels '{"labels":["green","blue"]}'; mark 0401 flag '{"flag":"yes"}'
mark 0402 rating '{"stars":3}'; mark 0402 like '{"liked":true}'
export SHOOTBOX_E2E_API=$A SHOOTBOX_E2E_GALLERY=$GALLERY SHOOTBOX_E2E_GUEST=$GUEST SHOOTBOX_E2E_ASSET1=${ASSET[0401]} SHOOTBOX_E2E_ASSET3=${ASSET[0403]}

# the client gallery: its own shoot, an open link, a link with a password and a revoked one
CLIENT=$(seed '{"name":"E2E Client","mode":"collaboration","clientName":"Mos Eisley Eats"}')
upload "$CLIENT" c
share() { curl -sf -b "$JAR" -H 'Content-Type: application/json' -d "$1" "$A/shoots/$CLIENT/shares"; }
CLIENT_LINK=$(share '{"role":"client"}' | json 'd["url"].split("/s/")[1]')
LOCKED_LINK=$(share '{"role":"client","password":"secret1"}' | json 'd["url"].split("/s/")[1]')
GONE=$(share '{"role":"client"}')
curl -sf -b "$JAR" -X DELETE "$A/shares/$(echo "$GONE" | json 'd["id"]')" >/dev/null
export SHOOTBOX_E2E_CLIENT_ASSET=${ASSET[c0401]}
export SHOOTBOX_E2E_CLIENT=$CLIENT SHOOTBOX_E2E_CLIENT_LINK=$CLIENT_LINK SHOOTBOX_E2E_LOCKED_LINK=$LOCKED_LINK
export SHOOTBOX_E2E_GONE_LINK=$(echo "$GONE" | json 'd["url"].split("/s/")[1]')

# two short clips for the video review
CLIPS=$(seed '{"name":"E2E Clips","mode":"collaboration","clientName":"Mos Eisley Eats"}')
for c in a b; do
  f=$WEB/e2e/fixtures/clip-$c.mp4
  up=$(curl -sf -b "$JAR" -H 'Content-Type: application/json' \
    -d "{\"filename\":\"CLIP_$c.mp4\",\"size\":$(stat -c %s "$f"),\"contentType\":\"video/mp4\"}" "$A/shoots/$CLIPS/assets" | json 'd["id"]')
  curl -sf -b "$JAR" -X PUT --data-binary @"$f" "$A/uploads/$up/parts/1" >/dev/null
  ASSET[clip$c]=$(curl -sf -b "$JAR" -X POST "$A/uploads/$up/complete" | json 'd["id"]')
done
for c in a b; do
  for _ in $(seq 1 120); do
    [[ $(curl -sf -b "$JAR" "$A/assets/${ASSET[clip$c]}" | json 'd["state"]') == ready ]] && break; sleep 0.5
  done
done
export SHOOTBOX_E2E_CLIPS=$CLIPS SHOOTBOX_E2E_CLIP_A=${ASSET[clipa]} SHOOTBOX_E2E_CLIP_B=${ASSET[clipb]}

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
SHOOTBOX_WEB_URL=http://127.0.0.1:$WEB_PORT pnpm exec playwright test "$@"
