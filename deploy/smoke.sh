#!/usr/bin/env bash
# SPDX-License-Identifier: AGPL-3.0-only
#
# A check of a running ShootBox, through the address people use: sign in, upload a photo and a clip, wait for
# the thumbnails and the video version (libvips and ffmpeg), fetch a signed link, make a collection and download it,
# and, when COMPOSE is set, restart the server and look for the data again.
#
#   deploy/smoke.sh http://localhost:3000
#   COMPOSE="docker compose -f deploy/docker-compose.dev.yml" deploy/smoke.sh http://localhost:3000
#
# The first owner is the one of docker-compose.dev.yml unless SMOKE_EMAIL and SMOKE_PASSWORD say otherwise.
set -euo pipefail

BASE=${1:?usage: smoke.sh BASE_URL}
BASE=${BASE%/}
EMAIL=${SMOKE_EMAIL:-dev@example.com}
# the default is the public development password of docker-compose.dev.yml, never a real one
PASSWORD=${SMOKE_PASSWORD:-a long passphrase here}
ROOT=$(cd "$(dirname "$0")/.." && pwd)
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
JAR=$WORK/jar

say() { printf '\n== %s\n' "$*"; }
fail() { printf 'FAILED: %s\n' "$*" >&2; exit 1; }
json() { python3 -c "import sys,json; d=json.load(sys.stdin); print($1)"; }
api() { curl -sf -b "$JAR" -c "$JAR" -H 'Content-Type: application/json' "$@"; }

say "the web app answers"
for _ in $(seq 1 60); do
  [[ $(curl -s -o /dev/null -w '%{http_code}' "$BASE/login") == 200 ]] && break
  sleep 1
done
[[ $(curl -s -o /dev/null -w '%{http_code}' "$BASE/login") == 200 ]] || fail "$BASE/login does not answer 200"
curl -sf "$BASE/v1/health" | json 'd["status"]' | grep -qx up || fail "the server is not up"

say "sign in"
api -d "{\"email\":\"$EMAIL\",\"password\":\"$PASSWORD\"}" "$BASE/v1/auth/login" >/dev/null || fail "sign-in was refused"

say "make a shoot and upload a photo and a clip"
SHOOT=$(api -d "{\"name\":\"Smoke $(date +%s)\",\"mode\":\"collaboration\"}" "$BASE/v1/shoots" | json 'd["id"]')
upload() { # file, content type -> asset id
  local file=$1 type=$2 up
  up=$(api -d "{\"filename\":\"$(basename "$file")\",\"size\":$(stat -c %s "$file"),\"contentType\":\"$type\"}" \
    "$BASE/v1/shoots/$SHOOT/assets" | json 'd["id"]')
  curl -sf -b "$JAR" -X PUT --data-binary @"$file" "$BASE/v1/uploads/$up/parts/1" >/dev/null
  api -X POST "$BASE/v1/uploads/$up/complete" | json 'd["id"]'
}
PHOTO=$(upload "$ROOT/cli/e2e/fixtures/IMG_0401.jpg" image/jpeg)
CLIP=$(upload "$ROOT/web/e2e/fixtures/clip-a.mp4" video/mp4)

say "wait for the renditions (libvips and ffmpeg)"
for id in "$PHOTO" "$CLIP"; do
  state=
  for _ in $(seq 1 120); do
    state=$(api "$BASE/v1/assets/$id" | json 'd["state"]')
    [[ $state == ready || $state == failed ]] && break
    sleep 1
  done
  [[ $state == ready ]] || fail "asset $id is $state, not ready"
done

say "a signed link works through the public address"
type=$(curl -sf -b "$JAR" -L -o "$WORK/thumb" -w '%{content_type}' "$BASE/v1/assets/$PHOTO/renditions/thumb")
[[ $type == image/* ]] || fail "the thumbnail is $type"
type=$(curl -sf -b "$JAR" -L -o "$WORK/poster" -w '%{content_type}' "$BASE/v1/assets/$CLIP/renditions/poster")
[[ $type == image/* ]] || fail "the poster is $type"

say "a collection and its ZIP"
COLLECTION=$(api -d "{\"name\":\"Smoke $(date +%s)\"}" "$BASE/v1/collections" | json 'd["id"]')
api -d "{\"assetIds\":[\"$PHOTO\",\"$CLIP\"]}" "$BASE/v1/collections/$COLLECTION/assets" | json 'd["added"]' | grep -qx 2 \
  || fail "the photos were not added"
curl -sf -b "$JAR" -L -o "$WORK/c.zip" "$BASE/v1/collections/$COLLECTION/download"
names=$(python3 -c "import zipfile,sys; print(' '.join(sorted(zipfile.ZipFile(sys.argv[1]).namelist())))" "$WORK/c.zip")
[[ $names == "IMG_0401.jpg clip-a.mp4" ]] || fail "the ZIP holds: $names"

if [[ -n ${COMPOSE:-} ]]; then
  say "restart the server: the data stays"
  $COMPOSE restart api >/dev/null
  for _ in $(seq 1 90); do
    [[ $(curl -s -o /dev/null -w '%{http_code}' "$BASE/v1/health") == 200 ]] && break
    sleep 1
  done
  api "$BASE/v1/assets/$PHOTO" | json 'd["filename"]' | grep -qx IMG_0401.jpg || fail "the photo is gone after the restart"
  api "$BASE/v1/collections/$COLLECTION" | json 'd["photoCount"]' | grep -qx 2 || fail "the collection changed"
  say "memory"
  $COMPOSE ps -q | xargs docker stats --no-stream --format 'table {{.Name}}\t{{.MemUsage}}\t{{.CPUPerc}}'
fi

say "OK"
