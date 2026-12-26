#!/usr/bin/env bash
# linux/buddy-update on a stand-in npm package (named @openai/codex, from a file: nothing is downloaded) whose install
# script hard-links one of its files, as OpenCode's does. Under proot (Buddy's Linux) that link is a symlink to an
# absolute path (as here where Android allows no hard link), which led back into the folder it was installed in once
# moved (2.9.1's test build 525 broke OpenCode so). After an update nothing may lead there and the new version must
# answer; one that doesn't answer once in place, one cut off midway and one stopped before it goes in place must each
# leave the old version answering. Needs npm.
set -u
cd "$(dirname "$0")" || exit 2
U=$(cd .. && pwd)/buddy-update
if ! command -v npm >/dev/null || ! command -v node >/dev/null; then
  echo "skip update (no npm here)"
  exit 0
fi
T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT
failed=0
check() { # name, got, want
  if [ "$2" = "$3" ]; then echo "ok   update: $1"; else echo "FAIL update: $1: got '$2', want '$3'"; failed=$((failed + 1)); fi
}
P=$T/prefix
D=$P/lib/node_modules/@openai/codex
# (npm 12 runs a package's install scripts only when allowed: this one is the test's own, and there is no other)
export npm_config_dangerously_allow_all_scripts=true
export npm_config_cache=$T/npm-cache BUDDY_UPDATE_LIB=$P/lib/node_modules BUDDY_UPDATE_BIN=$P/bin BUDDY_UPDATE_NEW=$T/new \
  BUDDY_UPDATE_GATE=$T/gate BUDDY_UPDATE_LOG=$T/log BUDDY_UPDATE_LOCK=$T/lock

# pack <version> [a first line for its program]: the stand-in's file. Its program reads the hard-linked file.
pack() {
  local d=$T/src-$1/package
  mkdir -p "$d/bin" "$d/vendor"
  cat > "$d/package.json" <<EOF
{"name": "@openai/codex", "version": "$1", "bin": {"codex": "bin/codex.js"},
 "scripts": {"postinstall": "node link.js"}}
EOF
  cat > "$d/link.js" <<'JS'
const fs = require("fs");
try { fs.linkSync("vendor/real.js", "bin/real.js"); }
catch (e) { fs.symlinkSync(process.cwd() + "/vendor/real.js", "bin/real.js"); }
JS
  printf 'module.exports = "%s";\n' "$1" > "$d/vendor/real.js"
  printf '#!%s\n%s\nconsole.log("codex-cli " + require("./real.js"));\n' "$(command -v node)" "${2:-}" > "$d/bin/codex.js"
  chmod +x "$d/bin/codex.js"
  tar czf "$T/codex-$1.tgz" -C "$T/src-$1" package
}
update() { # update <version>: its output
  BUDDY_UPDATE_SPEC=$T/codex-$1.tgz BUDDY_UPDATE_VERSION=$1 sh "$U" codex 2>&1
}
now() { timeout 60 "$P/bin/codex" --version 2>/dev/null; }
# links that lead nowhere, or into the folder it was installed in
loose() {
  find "$P" -type l | while IFS= read -r l; do
    case "$(readlink "$l")" in "$T/new"*) echo "into-new:$l" ;; esac
    [ -e "$l" ] || echo "dangling:$l"
  done
}
left() { ls -d "$T/new" "$D.old" "$D".gone* 2>/dev/null; }

pack 9.9.1
pack 9.9.2
pack 9.9.3 'if (!__dirname.includes("/new/")) process.exit(1); // (answers only where it was installed)'
pack 9.9.4
pack 9.9.6 'console.log("codex-cli 9.9.6"); process.exit(1); // (says its version, then fails)'
npm install -g --prefix "$P" --no-fund --no-audit "$T/codex-9.9.1.tgz" >/dev/null 2>&1
check "installed" "$(now)" "codex-cli 9.9.1"

out=$(update 9.9.2); rc=$?
check "updated" "$rc|$(now)" "0|codex-cli 9.9.2"
check "says the version" "$(printf '%s\n' "$out" | grep '^VER=')" "VER=9.9.2"
check "no link leads into its install folder or nowhere" "$(loose)" ""
check "nothing left behind" "$(left)" ""
check "no hard link left" "$(find "$P" -name '.l2s.*')" ""

rm -rf "$T/gate"
out=$(update 9.9.3); rc=$?
check "doesn't answer in place: fails" "$rc|$(printf '%s\n' "$out" | grep '^BUDDY_FAIL')" "1|BUDDY_FAIL back"
check "doesn't answer in place: old one back" "$(now)" "codex-cli 9.9.2"
check "doesn't answer in place: links" "$(loose)" ""
check "doesn't answer in place: nothing left" "$(left)" ""

# cut off as it went in place (the new copy in, the old one aside): --recover puts the old one back
rm -rf "$T/gate"
mkdir -p "$T/new"
printf 'codex\t%s\n' "$(readlink "$P/bin/codex")" > "$T/new/.bin-before"
mv "$D" "$D.old"
mkdir -p "$D/bin"
ln -sfn "$T/new/nowhere" "$P/bin/codex"
sh "$U" --recover codex; rc=$?
check "cut off: recovered" "$rc|$(now)" "0|codex-cli 9.9.2"
check "cut off: nothing left" "$(left)" ""

# Cancel came first: the gate is taken, it doesn't go in place
mkdir "$T/gate"
out=$(update 9.9.4); rc=$?
check "stopped" "$rc|$(printf '%s\n' "$out" | grep '^BUDDY_FAIL')" "1|BUDDY_FAIL stopped"
check "stopped: old one stays" "$(now)" "codex-cli 9.9.2"
check "stopped: nothing left" "$(left)" ""
rm -rf "$T/gate"

# says the version but exits 1: not taken for it
out=$(update 9.9.6); rc=$?
check "says its version but fails" "$rc|$(printf '%s\n' "$out" | grep '^BUDDY_FAIL')" "1|BUDDY_FAIL start"
check "says its version but fails: old one stays" "$(now)" "codex-cli 9.9.2"

# cut off as it was put back, where there was no package of that name before (OpenCode 1 to 2: the old one was
# another package): the links come back first, from what $NEW kept, then the new package goes
cp -RLp "$D" "$P/lib/node_modules/old-ai" # (its own files, no link into the folder that goes)
old=../lib/node_modules/old-ai/bin/codex.js
mkdir -p "$T/new" "$D.old"
: > "$D.old/.buddy-none"
printf 'codex\t%s\n' "$old" > "$T/new/.bin-before"
sh "$U" --recover codex; rc=$?
check "cut off putting back: recovered" "$rc|$(readlink "$P/bin/codex")|$(now)" "0|$old|codex-cli 9.9.2"
check "cut off putting back: new package gone" "$(ls -d "$D" 2>/dev/null)$(left)" ""

# a seen-through update's old copy that can't be removed yet blocks nothing: recovery and the next update go on
# (an rm that fails on it stands in for a folder that can't be removed)
mkdir -p "$D.gone.1/x" "$T/shim"
printf '#!/bin/sh\ncase "$*" in *.gone.1*) exit 1 ;; esac\nexec %s "$@"\n' "$(command -v rm)" > "$T/shim/rm"
chmod +x "$T/shim/rm"
PATH=$T/shim:$PATH sh "$U" --recover codex 2>/dev/null; rc=$?
check "leftover: recovery not blocked" "$rc|$(ls -d "$D.gone.1" 2>/dev/null)" "0|$D.gone.1"
rm -rf "$D.gone.1"

# one update runs (it holds the lock): --recover says "still busy" (3) rather than nothing to do
( exec 9>"$T/lock"; flock 9; exec sleep 20 ) &
holder=$!
sleep 1
BUDDY_UPDATE_WAIT=1 sh "$U" --recover codex; rc=$?
kill "$holder" 2>/dev/null
wait "$holder" 2>/dev/null
check "busy: says so" "$rc" "3"
[ "$failed" -eq 0 ]
