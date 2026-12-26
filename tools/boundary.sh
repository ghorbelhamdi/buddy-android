#!/data/data/com.termux/files/usr/bin/bash
# Keeps the screen layer apart from Buddy's core, so Buddy MCP can carry it without the rest of Buddy:
#   tools/boundary.sh [--fatal] [<file>...]
# Lists every place where a screen-layer file names one of the core classes below, any class of app/src/full that is no
# screen target of tools/move-list.txt (but Edition, which each app has), or one of the members below, which read the
# calling chat or its approvals from this app's own core: in Buddy MCP they would compile and find nothing there. The
# screen layer asks ScreenHost and ScreenCall for all of it. Comments and string literals don't count.
# Without files it checks the screen targets of tools/move-list.txt, wherever they are now (main, full
# or screen), and every file under app/src/screen/java. Prints the names found; --fatal exits 1 when there are any.
set -uo pipefail
cd "$(dirname "$0")/.."

CORE=(BuddyCore ChatHub Helpers Triggers Team Schedules Lite McpServer Linux Helper Account WebDevices Hidden
  Background Bubble BuddyService OutsideSessions Tips MainActivity ChatActivity Voice)
# <class> <its members that read the calling chat, or its approvals>
MEMBERS='Tools ruleRun othersRun screenKey pictureKey stoppedNow
ToolSwitch onForCaller caller filter
Guard takeApproval approved approvedPlan afterSearch forget runRule'
# the same of the core's Tools object, whatever it is called there; ScreenHost has a countStep of its own
OBJECT=(countStep noteInChat launchables)

while IFS= read -r c; do CORE+=("$c"); done < <(
  find app/src/full/java -name '*.java' | sed 's|.*/||' | LC_ALL=C sort \
    | grep -vxF -f <(sed 's/#.*//' tools/move-list.txt | awk '$2 == "screen" { print $1 }'; echo Edition.java) | sed 's/\.java$//')
FATAL=0
FILES=()
for a in "$@"; do
  case $a in
    --fatal) FATAL=1 ;;
    -*) echo "usage: tools/boundary.sh [--fatal] [<file>...]" >&2; exit 2 ;;
    *) FILES+=("$a") ;;
  esac
done

if (( ${#FILES[@]} == 0 )); then
  while read -r file target; do
    [[ $target == screen ]] || continue
    found=
    for dir in main full screen; do
      p=app/src/$dir/java/app/buddy/assistant/$file
      if [[ -f $p ]]; then FILES+=("$p"); found=1; break; fi
    done
    [[ -n $found ]] || echo "boundary: $file (tools/move-list.txt) is in none of main, full or screen" >&2
  done < <(sed 's/#.*//' tools/move-list.txt | awk 'NF == 2')
  if [[ -d app/src/screen/java ]]; then
    while IFS= read -r p; do
      [[ " ${FILES[*]} " == *" $p "* ]] || FILES+=("$p")
    done < <(find app/src/screen/java -name '*.java' | LC_ALL=C sort)
  fi
  if (( ${#FILES[@]} == 0 )); then
    echo "boundary: no screen-layer files yet (no screen target in tools/move-list.txt, no app/src/screen/java)"
    exit 0
  fi
fi

python3 - "$FATAL" "${CORE[*]}" "$MEMBERS" "${OBJECT[*]}" "${FILES[@]}" <<'EOF'
import os, re, sys
sys.path.insert(0, "tools")
from strings_check import strip_comments

fatal, core, files = sys.argv[1] == "1", sys.argv[2].split(), sys.argv[5:]
rx = [re.compile(r"\b(%s)\b" % "|".join(core))]
for line in sys.argv[3].splitlines():
    cls, *members = line.split()
    rx.append(re.compile(r"\b(%s\s*(?:\.|::)\s*(?:%s))\b" % (cls, "|".join(members))))
rx.append(re.compile(r"(?<!\bhost)(?<!\bScreenHost\.get\(\))\s*(?:\.|::)\s*(%s)\b" % "|".join(sys.argv[4].split())))
hits = 0
for path in files:
    if not os.path.isfile(path):
        print("boundary: %s: no such file" % path, file=sys.stderr)
        sys.exit(2)
    with open(path, encoding="utf-8", errors="replace") as f:
        src = strip_comments(f.read(), literals=False)
    found = {}
    for r in rx:
        for m in r.finditer(src):
            found.setdefault(src.count("\n", 0, m.start(1)) + 1, set()).add(re.sub(r"\s+", "", m.group(1)))
    for n in sorted(found):
        hits += 1
        print("%s:%d: %s" % (path, n, ", ".join(sorted(found[n]))))
verdict = "PASS" if not hits else ("FAIL" if fatal else "%d lines (not fatal)" % hits)
print("boundary: %d files checked: %s" % (len(files), verdict))
sys.exit(1 if hits and fatal else 0)
EOF
