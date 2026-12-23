#!/usr/bin/env bash
# What an agent's update says of its download (linux/buddy-progress). For the npm agents from a registry of its own on
# this machine: the package and one it needs for this system, of known sizes and sent slowly, and one for another
# system, which isn't counted. The numbers are what npm's cache holds, never more than all, and the update goes as it
# does without them. For an agent's own updater or installer, and for apk, from a stand-in: its last lines and its exit status are kept. Needs npm.
set -u
cd "$(dirname "$0")" || exit 2
L=$(cd .. && pwd)
if ! command -v npm >/dev/null || ! command -v node >/dev/null; then
  echo "skip progress (no npm here)"
  exit 0
fi
T=$(mktemp -d) || exit 2
server=""
trap '[ -z "$server" ] || kill "$server" 2>/dev/null; rm -rf "${T:?}"' EXIT
failed=0
check() { # name, got, want
  if [ "$2" = "$3" ]; then echo "ok   progress: $1"; else echo "FAIL progress: $1: got '$2', want '$3'"; failed=$((failed + 1)); fi
}

R=$T/reg
mkdir -p "$R/codex/package/bin" "$R/big/package" "$R/other/package" "$T/tmp"
export TMPDIR=$T/tmp
cat > "$R/codex/package/package.json" <<'EOF'
{"name": "@openai/codex", "version": "9.9.7", "bin": {"codex": "bin/codex.js"},
 "optionalDependencies": {"codex-big": "1.0.0", "codex-other": "1.0.0"}}
EOF
printf '#!%s\nconsole.log("codex-cli 9.9.7");\n' "$(command -v node)" > "$R/codex/package/bin/codex.js"
node -e 'console.log(JSON.stringify({name: "codex-big", version: "1.0.0", os: [process.platform], cpu: [process.arch]}))' > "$R/big/package/package.json"
echo '{"name": "codex-other", "version": "1.0.0", "os": ["none"]}' > "$R/other/package/package.json"
head -c 3000000 /dev/urandom > "$R/big/package/data"
head -c 500000 /dev/urandom > "$R/other/package/data"
for n in codex big other; do tar czf "$R/$n.tgz" -C "$R/$n" package; done
cat > "$R/server.js" <<'EOF'
const http = require("http"), fs = require("fs"), crypto = require("crypto"), dir = __dirname;
const files = {"@openai/codex": ["9.9.7", "codex"], "codex-big": ["1.0.0", "big"], "codex-other": ["1.0.0", "other"]};
const s = http.createServer((q, a) => {
  const u = decodeURIComponent(q.url.split("?")[0].slice(1)), base = "http://127.0.0.1:" + s.address().port + "/";
  if (files[u]) {
    const [v, f] = files[u], p = JSON.parse(fs.readFileSync(`${dir}/${f}/package/package.json`));
    const sum = crypto.createHash("sha512").update(fs.readFileSync(`${dir}/${f}.tgz`)).digest("base64");
    p.dist = {tarball: `${base}${f}.tgz`, integrity: "sha512-" + sum};
    a.setHeader("content-type", "application/json");
    return a.end(JSON.stringify({name: u, "dist-tags": {latest: v}, versions: {[v]: p}}));
  }
  if (!/^[a-z]+\.tgz$/.test(u)) { a.statusCode = 404; return a.end(); }
  const d = fs.readFileSync(`${dir}/${u}`);
  if (q.headers.range) { a.writeHead(206, {"content-range": "bytes 0-0/" + d.length}); return a.end(d.subarray(0, 1)); }
  let i = 0; // (the big one comes in about five seconds, begun once its size was asked for)
  const more = () => { if (i >= d.length) return a.end(); a.write(d.subarray(i, i += 100000)); setTimeout(more, 150); };
  setTimeout(more, u === "big.tgz" ? 5000 : 0);
});
s.listen(0, "127.0.0.1", () => fs.writeFileSync(dir + "/port", String(s.address().port)));
EOF
node "$R/server.js" &
server=$!
for _ in $(seq 20); do [ -s "$R/port" ] && break; sleep 0.5; done

P=$T/prefix
out=$(npm_config_registry=http://127.0.0.1:$(cat "$R/port")/ npm_config_cache=$T/npm-cache BUDDY_UPDATE_VERSION=9.9.7 \
  BUDDY_UPDATE_LIB=$P/lib/node_modules BUDDY_UPDATE_BIN=$P/bin BUDDY_UPDATE_NEW=$T/new BUDDY_UPDATE_GATE=$T/gate \
  BUDDY_UPDATE_LOG=$T/log BUDDY_UPDATE_LOCK=$T/lock sh -c 'mkdir -p "$BUDDY_UPDATE_BIN"; exec sh "$1" codex' - "$L/buddy-update" 2>&1); rc=$?
check "updated" "$rc|$("$P/bin/codex" --version 2>/dev/null)" "0|codex-cli 9.9.7"
all=$(($(stat -c %s "$R/codex.tgz") + $(stat -c %s "$R/big.tgz")))
said=$(printf '%s\n' "$out" | grep "^BUDDY_PROGRESS download [0-9]* $all\$" | awk '{print $3}')
check "of how much" "$([ "$(printf '%s\n' "$said" | wc -l)" -ge 2 ] && echo yes)" "yes"
check "only grows" "$said" "$(printf '%s\n' "$said" | sort -n)"
check "never more than all" "$(printf '%s\n' "$said" | awk -v all="$all" '$1 > all')" ""
check "then it is installed" "$(printf '%s\n' "$out" | grep -E '^BUDDY_(PROGRESS i|STEP)' | uniq | tr '\n' '|')" \
  "BUDDY_PROGRESS install 0 0|BUDDY_STEP check|BUDDY_STEP switch|"
sleep 1
check "nothing left running or behind" "$(pgrep -f "[c]odex@9.9.7")$(ls -d "$T/tmp"/buddy-progress-* 2>/dev/null)$(ls -d "$T/new" 2>/dev/null)" ""

# An agent's own updater: this one writes its download where Claude Code's does (no size can be asked for: no network)
mkdir -p "$T/home" "$T/no-net"
printf '#!/bin/sh\nexit 6\n' > "$T/no-net/curl"
cat > "$T/updater" <<'EOF'
#!/bin/sh
d=$HOME/.cache/claude/staging/9.8.7.1.2
mkdir -p "$d"
for i in 1 2 3; do head -c 200000 /dev/zero >> "$d/claude"; sleep 1.2; done
rm -f "$d/claude"
sleep 2
printf 'one\ntwo\nthree\nfour\n'
exit 7
EOF
chmod +x "$T/updater" "$T/no-net/curl"
out=$(HOME=$T/home PATH=$T/no-net:$PATH sh "$L/buddy-progress" run claude sh "$T/updater" 2>&1); rc=$?
check "own updater: its status and last lines" "$rc|$(printf '%s\n' "$out" | grep -v '^BUDDY_' | tr '\n' ' ')" "7|one two three four "
check "own updater: the version it brings" "$(printf '%s\n' "$out" | grep '^BUDDY_TO')" "BUDDY_TO 9.8.7"
check "own updater: no size known, none said" "$(printf '%s\n' "$out" | grep '^BUDDY_PROGRESS' | sed 's/download [1-9][0-9]* 0/download some 0/' | uniq | tr '\n' '|')" \
  "BUDDY_PROGRESS download some 0|BUDDY_PROGRESS install 0 0|"
out=$(HOME=$T/home sh "$L/buddy-progress" run grok sh -c 'echo done' 2>&1); rc=$?
check "own updater: nothing to see" "$rc|$out" "0|done"

# An agent's own installer: the curl it runs says where it writes and what it fetches. This one gets the file in pieces
# at once, as Grok's does (eight there, two here), and then whole, as Claude Code's does.
cat > "$T/no-net/curl" <<'EOF'
#!/bin/sh
case "$*" in
  *-I*) printf 'HTTP/2 200\r\ncontent-length: 600000\r\n'; exit 0 ;;
  *-r*) n=3 ;;
  *) n=6 ;;
esac
while [ "$1" != -o ]; do shift; done
for i in $(seq $n); do head -c 100000 /dev/zero >> "$2"; sleep 1; done
EOF
cat > "$T/installer" <<'EOF'
#!/bin/sh
mkdir "$HOME/pieces"
u=https://x.ai/cli/grok-1.2.3-linux-aarch64.gz
curl -fsSL -r 0-299999 -o "$HOME/pieces/chunk.000" $u &
curl -fsSL -r 300000-599999 -o "$HOME/pieces/chunk.001" $u &
wait
rm -r "$HOME/pieces"
sleep 2
[ -z "$1" ] || curl -fsSL -o "$HOME/whole" https://downloads.claude.ai/claude-code-releases/2.3.4/linux-arm64-musl/claude
sleep 2
echo installed
EOF
installer() { HOME=$T/home PATH=$T/no-net:$PATH sh "$L/buddy-progress" run installer sh "$T/installer" "$@" 2>&1; }
out=$(installer); rc=$?
check "installer: its status and words" "$rc|$(printf '%s\n' "$out" | grep -v '^BUDDY_')" "0|installed"
check "installer: the version it brings" "$(printf '%s\n' "$out" | grep '^BUDDY_TO')" "BUDDY_TO 1.2.3"
said=$(printf '%s\n' "$out" | sed -n 's/^BUDDY_PROGRESS download \([0-9]*\) 600000$/\1/p')
check "installer: the pieces together, of how much" "$([ "$(printf '%s\n' "$said" | tail -n 1)" -gt 300000 ] && echo yes)" "yes"
check "installer: only grows" "$said" "$(printf '%s\n' "$said" | sort -n)"
check "installer: then it is put together" "$(printf '%s\n' "$out" | grep '^BUDDY_PROGRESS' | tail -n 1)" "BUDDY_PROGRESS install 0 0"
out=$(installer whole)
check "installer: another file is counted from its start" "$(printf '%s\n' "$out" | grep -E '^BUDDY_(TO|PROGRESS i)' | tr '\n' '|')" \
  "BUDDY_TO 1.2.3|BUDDY_PROGRESS install 0 0|BUDDY_TO 2.3.4|BUDDY_PROGRESS install 0 0|"

# Muse Code's, which keeps its release's description beside the download, at a first install as at an update
cat > "$T/muse" <<'EOF'
#!/bin/sh
d=$HOME/.local/share/muse-code/.muse-update.abc
mkdir -p "$d"
echo '{"version": "3.4.5", "artifacts": {"aarch64_linux": {"size": 300000}}}' > "$d/release.json"
for i in 1 2 3; do head -c 100000 /dev/zero >> "$d/muse-bin"; sleep 1.2; done
rm -r "$d"
sleep 2
EOF
out=$(HOME=$T/home sh "$L/buddy-progress" run muse sh "$T/muse" 2>&1)
check "Muse's installer" "$(printf '%s\n' "$out" | sed 's/download [1-9][0-9]* 300000/download some 300000/' | uniq | tr '\n' '|')" \
  "BUDDY_TO 3.4.5|BUDDY_PROGRESS download some 300000|BUDDY_PROGRESS install 0 0|"

# apk: its bytes, a hundred times at most, its own words and its exit status
cat > "$T/no-net/apk" <<'EOF'
#!/bin/sh
[ "$1 $2" = "--progress-fd 3" ] || exit 9
shift 2
echo "$*"
i=0
while [ $i -le 1000 ]; do echo "$((i * 20))/20000 install" >&3; i=$((i + 1)); done
echo "ERROR: no such package" >&2
exit 4
EOF
chmod +x "$T/no-net/apk"
out=$(PATH=$T/no-net:$PATH sh "$L/buddy-progress" apk --wait 5 add -q nothing 2>&1); rc=$?
check "apk: its status and words" "$rc|$(printf '%s\n' "$out" | grep -v '^BUDDY_' | sort | tr '\n' '|')" "4|--wait 5 add -q nothing|ERROR: no such package|"
check "apk: how much" "$(printf '%s\n' "$out" | grep -c '^BUDDY_PROGRESS tools [0-9]* 20000$') $(printf '%s\n' "$out" | grep '^BUDDY_P' | tail -n 1)" \
  "100 BUDDY_PROGRESS tools 20000 20000"
[ "$failed" -eq 0 ]
