#!/data/data/com.termux/files/usr/bin/bash
# Compiles apps the way build.sh does (resources, manifest, Java), without signing them, and checks them:
#   tools/check.sh <app>|all                    apps: tools/editions.list (github, fdroid, play, mcp, watch,
#                                               watch-play)
#   tools/check.sh <app> --simulate-split
# For each app it says PASS or FAIL: FAIL when the app doesn't compile, tools/strings_check.py finds a problem (in play,
# Buddy Code, and in the watch app also a text that names a part Buddy Code doesn't have), or play, mcp or a watch app breaks a
# rule of tools/guard.py, or the watch app calls what its oldest Android doesn't have (tools/api_check.py), or
# tools/full-tools.txt no longer lists the tools only the full Buddy declares. The guard only counts what it finds in the
# other apps. It also fails when a class of the screen layer, or one of Buddy MCP's own, names Buddy's core
# (tools/boundary.sh).
#
# --simulate-split compiles the app without the files tools/move-list.txt takes out of app/src/main (for play: main
# minus those files, plus play) and prints how many javac errors that leaves, in total and per file: the core code
# that still names a class that is leaving. It never fails; the count is a progress measure that reaches 0 once
# nothing left in main needs those files.
# Everything goes into a folder under $TMPDIR that is removed afterwards, so it never touches build/.
set -uo pipefail
cd "$(dirname "$0")/.."
usage() { echo "usage: tools/check.sh <app>|all [--simulate-split]" >&2; exit 2; }
SPLIT=
case $# in
  1) ;;
  2) [[ $2 == --simulate-split && $1 != all ]] || usage; SPLIT=1 ;;
  *) usage ;;
esac
source tools/build-steps.sh

if [[ $1 == all ]]; then
  APPS=$(editions apps) || exit 2
else
  APPS=$1
  editions id "$1" >/dev/null || exit 2
fi

WORK=$(mktemp -d "${TMPDIR:-/tmp}/buddy-check.XXXXXX")
trap 'rm -rf "$WORK"' EXIT

# simulate_split <app>: compiles the app's Java without the move-list files still in main and sums up the errors
simulate_split() {
  local app=$1 out=$WORK/$1 file target moved=()
  mkdir -p "$out"
  if ! steps_resources "$app" "$out" >"$out.log" 2>&1; then
    echo "simulate-split $app: the resources don't link"
    tail -n 20 "$out.log" | sed 's/^/  /'
    return 0
  fi
  while read -r file target; do
    if [[ -f app/src/main/java/app/buddy/assistant/$file ]]; then moved+=("app/src/main/java/app/buddy/assistant/$file"); fi
  done < <(sed 's/#.*//' tools/move-list.txt | awk 'NF == 2')
  paths java "$app" || return 0
  find "${PATHS[@]}" "$out/gen" -name '*.java' | LC_ALL=C sort | grep -vxF -f <(printf '%s\n' "${moved[@]}") \
    >"$out/sources.txt"
  mkdir -p "$out/classes"
  javac --release 8 -classpath "$SDK_JAR" -nowarn -Xlint:none -Xmaxerrs 1000000 -encoding UTF-8 \
    -d "$out/classes" @"$out/sources.txt" >"$out/javac.log" 2>&1
  python3 - "$app" "${#moved[@]}" "$out/javac.log" <<'EOF'
import collections, os, re, sys

app, moved, log = sys.argv[1], int(sys.argv[2]), sys.argv[3]
files, symbols = collections.Counter(), collections.Counter()
error = None
for line in open(log, encoding="utf-8", errors="replace"):
    m = re.match(r"(\S+\.java):\d+: error: (.*)$", line)
    if m:
        files[os.path.basename(m.group(1))] += 1
        error = m.group(2)
        # a nested type such as Background.Step reads as a package name once Background is gone
        p = re.match(r"package (\w+) does not exist", error)
        if p:
            symbols[p.group(1)] += 1
        continue
    m = re.match(r"\s+symbol:\s+(?:class|variable|method) (\S+)", line)
    if m and error and error.startswith("cannot find symbol"):
        symbols[m.group(1).split("(")[0]] += 1
total = sum(files.values())
print("simulate-split %s: %d errors in %d files (main without the %d move-list files still there)" % (
    app, total, len(files), moved))
for f, n in sorted(files.items(), key=lambda x: (-x[1], x[0])):
    print("  %5d  %s" % (n, f))
if symbols:
    print("  missing names, most used first:")
    for s, n in symbols.most_common(25):
        print("  %5d  %s" % (n, s))
EOF
}

if [[ -n $SPLIT ]]; then
  simulate_split "$1"
  exit 0
fi

failed=0
# The guard reads the full-only tools from tools/full-tools.txt, so a tool added to SideloadTools or ScreenTools must
# land there too, or its strings could reach Buddy Code unnoticed.
if ! tools_diff=$(diff <(sed 's/#.*//' tools/full-tools.txt | awk 'NF') <(python3 tools/move_strings.py --full-tools)); then
  echo "FAIL tools/full-tools.txt differs from the tools only the full Buddy declares (< the file, > the code):"
  printf '%s\n' "$tools_diff" | sed 's/^/  /'
  failed=1
fi
# The screen layer goes into Buddy MCP, where the core's classes compile but have nothing in them: a name that slips in
# would look at no chats and no approvals without an error.
if ! bounds=$(bash tools/boundary.sh --fatal 2>&1); then
  echo "FAIL a class of the screen layer names Buddy's core:"
  printf '%s\n' "$bounds" | sed 's/^/  /'
  failed=1
fi
# Buddy MCP's own classes too. Edition is left out: it has the same members in every app, and some name the core.
mapfile -t mcp_java < <(find mcp-app/src/main/java -name '*.java' ! -name Edition.java | LC_ALL=C sort)
if ! bounds=$(bash tools/boundary.sh --fatal "${mcp_java[@]}" 2>&1); then
  echo "FAIL a class of Buddy MCP names Buddy's core, which doesn't run there:"
  printf '%s\n' "$bounds" | sed 's/^/  /'
  failed=1
fi
for app in $APPS; do
  out=$WORK/$app
  mkdir -p "$out"
  if ! (steps_resources "$app" "$out" && steps_java "$app" "$out") >"$out.log" 2>&1; then
    echo "FAIL $app"
    tail -n 40 "$out.log" | sed 's/^/  /'
    failed=1
    continue
  fi
  ok=1
  wording=()
  # (what Buddy Code says about itself is checked too, and what the watch says of either Buddy)
  if [[ $app == play || $app == watch* ]]; then wording=(--wording); fi
  strings=$(python3 tools/strings_check.py "$app" "${wording[@]}" 2>&1) || ok=0
  # the native libraries build.sh would pack: all of them but those it leaves out of the app
  dirs=() but=() libs=()
  paths jnilibs "$app" && dirs+=("${PATHS[@]}")
  paths engine "$app" && dirs+=("${PATHS[@]}")
  for lib in $(leave_out "$app"); do but+=(! -name "$lib"); done
  if (( ${#dirs[@]} )); then
    mapfile -t libs < <(find -L "${dirs[@]}" -name '*.so' "${but[@]}" | LC_ALL=C sort)
  fi
  mode=(--warn)
  if [[ $app == play || $app == mcp || $app == watch* ]]; then mode=(); fi
  guard=$(python3 tools/guard.py "$app" "$out/base.apk" "$out/classes" "${libs[@]}" "${mode[@]}" --summary 2>&1) || ok=0
  # d8 replaces some of the newer calls javac leaves in, so this is about the dex, as in the app
  api=
  if [[ $app == watch* ]]; then
    mkdir -p "$out/dex"
    api=$(d8 --release --min-api "$(min_sdk "$app")" --lib "$SDK_JAR" --output "$out/dex" \
      $(find "$out/classes" -name '*.class') 2>&1 && python3 tools/api_check.py "$app" "$out/dex" 2>&1) || ok=0
    api+=$(python3 tools/plain_paths.py watch-app/src/*/res/drawable/*.xml 2>&1 | sed '1s/^/\n/'; exit "${PIPESTATUS[0]}") || ok=0
  fi
  if (( ok )); then echo "PASS $app"; else echo "FAIL $app"; failed=1; fi
  printf '%s\n' "$strings" | sed 's/^/  /'
  printf '%s\n' "$guard" | grep -v '^guard [a-z-]*: [^ ]*/' | sed 's/^/  /'
  if [[ -n $api ]]; then printf '%s\n' "$api" | sed 's/^/  /'; fi
done
exit $failed
