#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
#
# Runs the CLI against a real ShootBox server (SQLite) and checks what happens on the server and in the sidecar
# files. Build the server first: cd server && ./gradlew installDist
#
#   cli/e2e/run.sh
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
WORK=$(mktemp -d)
PORT=${SHOOTBOX_E2E_PORT:-18090}
BASE=http://127.0.0.1:$PORT
SERVER_BIN=$ROOT/server/build/install/shootbox-server/bin/shootbox-server
CLI=$WORK/shootbox
PASSED=0

cleanup() {
  [[ -n "${SERVER_PID:-}" ]] && kill "$SERVER_PID" 2>/dev/null || true
  rm -rf "$WORK"
}
trap cleanup EXIT

fail() { printf "FAIL: %b\n" "$*" >&2; [[ -f "$WORK/server.log" ]] && tail -20 "$WORK/server.log" >&2; exit 1; }
pass() { PASSED=$((PASSED + 1)); echo "ok   $*"; }

# check "what" "text that must be in the output" -- command...
check() {
  local what=$1 want=$2; shift 3
  local out; out=$("$@" 2>&1) || fail "$what: the command failed ($?)\n$out"
  [[ "$out" == *"$want"* ]] || fail "$what: expected '$want' in:\n$out"
  pass "$what"
}
# expect_exit "what" code command...
expect_exit() {
  local what=$1 code=$2; shift 2
  set +e; local out; out=$("$@" 2>&1); local got=$?; set -e
  [[ $got -eq $code ]] || fail "$what: exit $got, expected $code\n$out"
  LAST_OUT=$out
  pass "$what"
}
# json "python expression on d" < stdin
json() { python3 -c "import sys,json; d=json.load(sys.stdin); print($1)"; }
equal() { [[ "$2" == "$3" ]] || fail "$1: got '$2', expected '$3'"; pass "$1"; }

[[ -x $SERVER_BIN ]] || fail "build the server first: cd server && ./gradlew installDist"
(cd "$ROOT/cli" && go build -o "$CLI" .)

# test account of a throwaway server in a temp directory, the password is a test value
SHOOTBOX_DATA_DIR=$WORK/data SHOOTBOX_PORT=$PORT SHOOTBOX_COOKIE_SECURE=false \
  SHOOTBOX_ADMIN_EMAIL=han@rebels.example SHOOTBOX_ADMIN_PASSWORD='a long passphrase here' \
  "$SERVER_BIN" >"$WORK/server.log" 2>&1 &
SERVER_PID=$!
for _ in $(seq 1 60); do curl -sf "$BASE/v1/health" >/dev/null 2>&1 && break; sleep 0.5; done
curl -sf "$BASE/v1/health" >/dev/null || fail "the server did not start"

A=$BASE/v1
JAR=$WORK/jar
curl -sf -c "$JAR" -H 'Content-Type: application/json' \
  -d '{"email":"han@rebels.example","password":"a long passphrase here"}' "$A/auth/login" >/dev/null
KEY=$(curl -sf -b "$JAR" -H 'Content-Type: application/json' -d '{"name":"e2e","scopes":["read","write","labels"]}' "$A/api-keys" | json 'd["secret"]')
SHOOT=$(curl -sf -b "$JAR" -H 'Content-Type: application/json' -d '{"name":"E2E Summer","mode":"collaboration"}' "$A/shoots" | json 'd["id"]')

declare -A ASSET
for n in 0401 0402 0403; do
  f=$ROOT/cli/e2e/fixtures/IMG_$n.jpg
  size=$(stat -c %s "$f")
  up=$(curl -sf -b "$JAR" -H 'Content-Type: application/json' \
    -d "{\"filename\":\"IMG_$n.jpg\",\"size\":$size,\"contentType\":\"image/jpeg\"}" "$A/shoots/$SHOOT/assets" | json 'd["id"]')
  curl -sf -b "$JAR" -X PUT --data-binary @"$f" "$A/uploads/$up/parts/1" >/dev/null
  ASSET[$n]=$(curl -sf -b "$JAR" -X POST "$A/uploads/$up/complete" | json 'd["id"]')
done
for n in 0401 0402 0403; do
  for _ in $(seq 1 60); do
    [[ $(curl -sf -b "$JAR" "$A/assets/${ASSET[$n]}" | json 'd["state"]') == ready ]] && break; sleep 0.5
  done
done

LINK=$(curl -sf -b "$JAR" -H 'Content-Type: application/json' -d '{"role":"client"}' "$A/shoots/$SHOOT/shares" | json 'd["url"].split("/s/")[1]')
GUEST=$(curl -sf -H 'Content-Type: application/json' -d '{"displayName":"Leia O."}' "$A/share/$LINK/session" | json 'd["sessionToken"]')
mark() { curl -sf -X PUT -H "X-Share-Session: $GUEST" -H 'Content-Type: application/json' -d "$3" "$A/assets/${ASSET[$1]}/$2" >/dev/null; }
mark 0401 rating '{"stars":5}'; mark 0401 labels '{"labels":["green","blue"]}'; mark 0401 like '{"liked":true}'; mark 0401 flag '{"flag":"yes"}'
mark 0402 rating '{"stars":3}'

export SHOOTBOX_CONFIG=$WORK/config.json XDG_CACHE_HOME=$WORK/cache
unset SHOOTBOX_SERVER SHOOTBOX_API_KEY
FOLDER=$WORK/photos; mkdir -p "$FOLDER"
cp "$ROOT"/cli/e2e/fixtures/*.jpg "$FOLDER/"

# ---- login ----
check "login" "Logged in" -- bash -c "echo '$KEY' | '$CLI' login --server '$BASE' --key-stdin"
[[ $(stat -c %a "$SHOOTBOX_CONFIG") == 600 ]] && pass "the saved key is private" || fail "config mode"
check "shoots lists the shoot by slug" "e2e-summer" -- "$CLI" shoots

# ---- pull ----
check "pull reports without a folder" "2 files reported. 1 yes, 1 heart, 2 rated, 1 with a color label." -- "$CLI" pull e2e-summer
expect_exit "pull writes sidecars" 0 "$CLI" pull e2e-summer --into "$FOLDER"
[[ "$LAST_OUT" == *"2 files updated"* ]] || fail "pull output: $LAST_OUT"
grep -q 'xmp:Rating="5"' "$FOLDER/IMG_0401.jpg.xmp" && grep -q '<rdf:li>2</rdf:li>' "$FOLDER/IMG_0401.jpg.xmp" \
  && grep -q '<rdf:li>3</rdf:li>' "$FOLDER/IMG_0401.jpg.xmp" && pass "IMG_0401 has rating 5 and the green and blue labels" || fail "IMG_0401.jpg.xmp"
grep -q 'xmp:Rating="3"' "$FOLDER/IMG_0402.jpg.xmp" && pass "IMG_0402 has rating 3" || fail "IMG_0402.jpg.xmp"
[[ ! -e "$FOLDER/IMG_0403.jpg.xmp" ]] && pass "an unmarked file gets no sidecar" || fail "IMG_0403 got a sidecar"
check "pull with filters asks only for what matches" "The server reported 1 file" -- "$CLI" pull e2e-summer --into "$FOLDER" --min-stars 5 --label purple,blue --flag yes --dry-run
check "a second pull finds nothing new" "0 files updated" -- "$CLI" pull e2e-summer --into "$FOLDER" --since last

# ---- push what changed in the editor ----
sed -i 's/xmp:Rating="3"/xmp:Rating="4"/' "$FOLDER/IMG_0402.jpg.xmp"
check "push shows what it would send" "IMG_0402.jpg: rating 4" -- "$CLI" push e2e-summer --from "$FOLDER" --dry-run
check "push sends the change" "1 change sent" -- "$CLI" push e2e-summer --from "$FOLDER"
STARS=$(curl -sf -b "$JAR" "$A/shoots/$SHOOT/reviews" | json '[i for i in d["items"] if i["filename"]=="IMG_0402.jpg"][0]["state"]["stars"]')
equal "the server has the new rating" "$STARS" 4
VERSION=$(curl -sf -b "$JAR" "$A/assets/${ASSET[0402]}/picks" | json '[p for p in d["items"] if p["actorKind"]=="team"][0]["state"]["version"]')
equal "the team's own mark is version 1" "$VERSION" 1
check "nothing more to push" "nothing to send" -- "$CLI" push e2e-summer --from "$FOLDER"

# ---- a conflict: changed here and by the client ----
sed -i 's/xmp:Rating="5"/xmp:Rating="1"/' "$FOLDER/IMG_0401.jpg.xmp"
mark 0401 rating '{"stars":2}'
expect_exit "a conflict gives exit code 3" 3 "$CLI" pull e2e-summer --into "$FOLDER" --since last
[[ "$LAST_OUT" == *"1 conflict"* ]] || fail "conflict output: $LAST_OUT"
check "conflicts shows both values" "IMG_0401.jpg rating: here 1, server 2" -- "$CLI" conflicts e2e-summer --into "$FOLDER"
grep -q 'xmp:Rating="1"' "$FOLDER/IMG_0401.jpg.xmp" && pass "the file was left alone" || fail "the file was changed"
expect_exit "prefer remote settles it" 0 "$CLI" pull e2e-summer --into "$FOLDER" --prefer remote
grep -q 'xmp:Rating="2"' "$FOLDER/IMG_0401.jpg.xmp" && pass "the client's rating is in the file" || fail "IMG_0401.jpg.xmp after prefer remote"
check "no conflicts are left" "no conflicts" -- "$CLI" conflicts e2e-summer --into "$FOLDER"

# ---- a push that finds the server changed ----
sed -i 's/xmp:Rating="4"/xmp:Rating="5"/' "$FOLDER/IMG_0402.jpg.xmp"
curl -sf -b "$JAR" -X PUT -H 'Content-Type: application/json' -d '{"stars":1}' "$A/assets/${ASSET[0402]}/rating" >/dev/null
expect_exit "push finds the conflict" 3 "$CLI" push e2e-summer --from "$FOLDER"
[[ "$LAST_OUT" == *"IMG_0402.jpg rating: here 5, server 1"* ]] || fail "push conflict output: $LAST_OUT"
expect_exit "push --prefer local wins" 0 "$CLI" push e2e-summer --from "$FOLDER" --prefer local
STARS=$(curl -sf -b "$JAR" "$A/assets/${ASSET[0402]}/picks" | json '[p for p in d["items"] if p["actorKind"]=="team"][0]["state"]["stars"]')
equal "the local rating won" "$STARS" 5

# ---- a ratings file ----
printf '[{"filename":"IMG_0403.jpg","stars":2,"labels":["purple","red"]}]' >"$WORK/edit.json"
check "push --ratings" "1 change sent" -- "$CLI" push e2e-summer --ratings "$WORK/edit.json"
LABEL=$(curl -sf -b "$JAR" "$A/assets/${ASSET[0403]}/picks" | json '[p for p in d["items"] if p["actorKind"]=="team"][0]["state"]["labels"]')
equal "the labels from the file are on the server" "$LABEL" "['red', 'purple']"
expect_exit "a file that is not in the shoot is refused" 1 "$CLI" push e2e-summer --ratings <(printf '[{"filename":"NOPE.jpg","stars":2}]')

# ---- a revision ----
check "revise uploads" "is revision 2 of IMG_0401.jpg" -- "$CLI" revise e2e-summer "$FOLDER/IMG_0401.jpg" --label Retouched --note "Skin softened"
for _ in $(seq 1 60); do
  [[ $(curl -sf -b "$JAR" "$A/assets/${ASSET[0401]}/revisions" | json 'd["items"][0]["state"]') == ready ]] && break; sleep 0.5
done
equal "the revision is ready" "$(curl -sf -b "$JAR" "$A/assets/${ASSET[0401]}/revisions" | json 'd["items"][0]["state"]')" ready
equal "the revision has its label and note" "$(curl -sf -b "$JAR" "$A/assets/${ASSET[0401]}/revisions" | json 'd["items"][0]["label"] + "/" + d["items"][0]["note"]')" "Retouched/Skin softened"
equal "the asset now shows revision 2" "$(curl -sf -b "$JAR" "$A/assets/${ASSET[0401]}" | json 'd["currentRevision"]')" 2

# ---- a file renamed on the server keeps its local file and sidecar ----
expect_exit "pull links IMG_0403 to its asset" 0 "$CLI" pull e2e-summer --into "$FOLDER" --prefer remote
curl -sf -b "$JAR" -X PATCH -H 'Content-Type: application/json' -d '{"filename":"pier.jpg"}' "$A/assets/${ASSET[0403]}" >/dev/null
curl -sf -b "$JAR" -X PUT -H 'Content-Type: application/json' -d '{"stars":3}' "$A/assets/${ASSET[0403]}/rating" >/dev/null
check "pull says the server renamed a file" "IMG_0403.jpg is now called pier.jpg on the server" -- "$CLI" pull e2e-summer --into "$FOLDER"
grep -q 'xmp:Rating="3"' "$FOLDER/IMG_0403.jpg.xmp" && pass "the rating went into the sidecar of the local name" || fail "IMG_0403.jpg.xmp"
[[ ! -e "$FOLDER/pier.jpg.xmp" ]] && pass "no sidecar under the new name" || fail "pier.jpg.xmp was written"

# ---- a wrong key ----
expect_exit "a wrong key is refused" 1 env SHOOTBOX_API_KEY=sbk_wrong "$CLI" shoots
[[ "$LAST_OUT" == *"did not accept the API key"* ]] || fail "wrong key output: $LAST_OUT"

echo
echo "CLI e2e: $PASSED checks passed"
