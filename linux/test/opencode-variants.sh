#!/usr/bin/env bash
# linux/opencode-variants.js: OpenCode's effort levels from the catalogue it keeps in opencode.db, and the model list
# buddy-run's ping reports with them. Needs Node with node:sqlite (22.5 or newer).
set -u
cd "$(dirname "$0")" || exit 2
JS=$(cd .. && pwd)/opencode-variants.js
if ! node -e 'require("node:sqlite")' 2>/dev/null; then
  echo "skip opencode-variants (no node:sqlite here)"
  exit 0
fi
T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT
failed=0
check() { # name, got, want
  if [ "$2" = "$3" ]; then echo "ok   opencode-variants: $1"; else echo "FAIL opencode-variants: $1: got '$2', want '$3'"; failed=$((failed + 1)); fi
}

# OpenCode 2's catalogue: opencode.db, table kv, key models-dev:<version>:catalog -> JSON whose "base" is the gzipped
# models.dev snapshots in base64
H=$T/home
mkdir -p "$H/.local/share/opencode"
node --no-warnings -e '
const { DatabaseSync } = require("node:sqlite");
const zlib = require("node:zlib");
const db = new DatabaseSync(process.argv[1]);
db.exec("CREATE TABLE kv (key text PRIMARY KEY, value text NOT NULL, time_updated integer NOT NULL)");
const snaps = [
  { info: { id: "opencode-go", name: "OpenCode Go" }, models: [
    { id: "deepseek-v4.1-flash", providerID: "opencode-go", variants: [{ id: "low" }, { id: "high" }, { id: "max" }] },
    { id: "plain", providerID: "opencode-go" },
    { id: "odd", providerID: "opencode-go", variants: [{ id: "High" }, { id: "medium" }, { id: "xreasoningverylongname" }] },
  ] },
  { info: { id: "other", name: "Other" }, models: [
    { id: "m1", modelID: "m1", variants: [{ id: "thinking" }] },
  ] },
];
const base = zlib.gzipSync(Buffer.from(JSON.stringify(snaps))).toString("base64");
db.prepare("INSERT INTO kv VALUES (?, ?, ?)").run("models-dev:v11:catalog", JSON.stringify({ base }), 1);
db.close();' "$H/.local/share/opencode/opencode.db"
ids=$T/ids
printf 'opencode-go/deepseek-v4.1-flash\nopencode-go/plain\nopencode-go/odd\nother/m1\nnot/listed\n' > "$ids"
out=$(HOME=$H node --no-warnings "$JS" "$ids")
levels() { printf '%s' "$out" | jq -r --arg k "$1" '.[$k] // "none"'; }
check "levels of a model" "$(levels opencode-go/deepseek-v4.1-flash)" "low,high,max"
check "only listed models are printed" "$(printf '%s' "$out" | jq -r 'keys | sort | join(",")')" \
  "opencode-go/deepseek-v4.1-flash,opencode-go/odd,other/m1"
check "no variants: no row" "$(levels opencode-go/plain)" "none"
check "level names the helper rejects" "$(levels opencode-go/odd)" "medium"
check "no database: nothing" "$(HOME=$T/none XDG_DATA_HOME= node --no-warnings "$JS" "$ids" | wc -c | tr -d ' ')" "0"
out=$(HOME=$H node --no-warnings "$JS")
check "without a list: every model with variants" "$(printf '%s' "$out" | jq -r 'keys | sort | join(",")')" \
  "opencode-go/deepseek-v4.1-flash,opencode-go/odd,other/m1"

# ping: the model list the app gets carries those levels as each row's third column
P=$T/ping
mkdir -p "$P/bin" "$P/.local/bin" "$P/.local/lib/node_modules/@opencode/cli/bin" "$P/.local/share/opencode"
for t in jq bash timeout readlink node; do p=$(command -v "$t") && ln -sf "$p" "$P/bin/$t"; done
cat > "$P/.local/lib/node_modules/@opencode/cli/bin/opencode" <<EOF
#!$P/bin/bash
[ "\${1:-}" = models ] && printf 'opencode-go/deepseek-v4.1-flash\nother/m1\n'
exit 0
EOF
chmod +x "$P/.local/lib/node_modules/@opencode/cli/bin/opencode"
echo '{"name":"@opencode/cli","version":"2.7.0"}' > "$P/.local/lib/node_modules/@opencode/cli/package.json"
ln -sf "$P/.local/lib/node_modules/@opencode/cli/bin/opencode" "$P/.local/bin/opencode"
cp "$JS" "$P/bin/opencode-variants.js"
cp "$H/.local/share/opencode/opencode.db" "$P/.local/share/opencode/opencode.db"
HOME=$P BUDDY_TEST_EVENTS="$T/events" bash ../buddy-run test ping >/dev/null 2>&1
check "ping's OpenCode models carry their levels" \
  "$(jq -c 'select(.type == "buddy_pong") | .opencode_models' "$T/events" 2>/dev/null)" \
  '[["opencode-go/deepseek-v4.1-flash","deepseek-v4.1-flash","low,high,max"],["other/m1","m1","thinking"]]'
# no catalogue (an older OpenCode): the same list, with no levels
rm -rf "$P/.local/share/opencode"
HOME=$P BUDDY_TEST_EVENTS="$T/events2" bash ../buddy-run test ping >/dev/null 2>&1
check "ping without a catalogue: no levels" \
  "$(jq -c 'select(.type == "buddy_pong") | .opencode_models' "$T/events2" 2>/dev/null)" \
  '[["opencode-go/deepseek-v4.1-flash","deepseek-v4.1-flash",""],["other/m1","m1",""]]'

exit $((failed > 0))
