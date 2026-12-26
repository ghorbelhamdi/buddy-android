#!/usr/bin/env bash
# The phone's time zone in Buddy's Linux (LinuxZone), on a stand-in for Android's zone file and an empty Linux, and the
# times programs there print (FreeUsage.iso). Needs a JDK (javac and java, 8 or newer) and python3, which reads the
# zone files as a program in the Linux would.
#   tools/linux-zone-test.sh
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
mkdir -p "$out/src/android/util"
echo 'package android.util; public class Log { public static int w(String a, String b, Throwable c) { return 0; } }' > "$out/src/android/util/Log.java"
{ # only the one method: the rest of its class needs Android
  echo 'package app.buddy.assistant; class Iso {'
  sed -n '/ static long iso(/,/^    }$/p' app/src/main/java/app/buddy/assistant/FreeUsage.java
  echo '}'
} > "$out/src/Iso.java"
javac -encoding UTF-8 -d "$out/classes" "$out/src/android/util/Log.java" "$out/src/Iso.java" \
  app/src/main/java/app/buddy/assistant/LinuxZone.java app/src/main/java/app/buddy/assistant/LinuxPath.java tools/LinuxZoneTest.java
mkdir "$out/files"
java -cp "$out/classes" app.buddy.assistant.LinuxZoneTest "$out/files"
python3 - "$out/files" <<'PY'
import datetime, sys, zoneinfo
bad = 0
def check(what, ok):
    global bad
    if not ok:
        bad += 1
        print("FAIL", what)
def offset(name, *when):
    with open(sys.argv[1] + "/" + name, "rb") as f:
        return datetime.datetime(*when, tzinfo=zoneinfo.ZoneInfo.from_file(f)).utcoffset().total_seconds() / 60
check("summer and winter, now and in years", [offset("Paris", y, m, 1) for y in (2026, 2050) for m in (1, 7)] == [60, 120] * 2)
for name, minutes in ("fixed330", 330), ("fixed-570", -570), ("fixed0", 0), ("fixed-210", -210):
    check(name, offset(name, 2027, 7, 1) == minutes)
print("zone files read" if not bad else "%d failed" % bad)
sys.exit(bad > 0)
PY
