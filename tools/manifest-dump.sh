#!/data/data/com.termux/files/usr/bin/bash
# Prints an APK's manifest as `aapt2 dump xmltree` shows it, normalised so two builds can be diffed:
#   tools/manifest-dump.sh <apk>
# Line numbers go, because they only follow the source file's layout. Component class names are written in full
# against the manifest's package, because the old phone build kept relative names (".MainActivity") while
# tools/manifest.py and Gradle write them in full; Android reads both the same way. A relative name in an APK whose
# package isn't the Java package is still shown under that package, so the mistake stays visible.
set -euo pipefail
[[ $# -eq 1 && -f $1 ]] || { echo "usage: tools/manifest-dump.sh <apk>" >&2; exit 2; }
aapt2 dump xmltree --file AndroidManifest.xml "$1" | python3 -c '
import re, sys
# the attributes that hold a class name, on the elements where they do
CLASS_ATTRS = {
    "application": ("name", "backupAgent", "manageSpaceActivity"),
    "activity": ("name", "parentActivityName"),
    "activity-alias": ("name", "targetActivity", "parentActivityName"),
    "service": ("name",), "receiver": ("name",), "provider": ("name",), "instrumentation": ("name",),
}
package, stack = None, []
for line in sys.stdin:
    line = re.sub(r" \(line=\d+\)", "", line.rstrip("\n"))
    m = re.match(r"( *)([NEAT]): (.*)", line)
    if not m:
        print(line)
        continue
    depth, kind, rest = len(m.group(1)), m.group(2), m.group(3)
    if kind == "E":
        while stack and stack[-1][0] >= depth:
            stack.pop()
        stack.append((depth, rest))
    elif kind == "A":
        if rest.startswith("package="):
            package = re.match(r"package=\"([^\"]*)\"", rest).group(1)
        a = re.match(r"http://schemas.android.com/apk/res/android:(\w+)\(0x[0-9a-f]+\)=\"([^\"]*)\" \(Raw: \"([^\"]*)\"\)$", rest)
        tag = stack[-1][1] if stack else ""
        if a and a.group(1) in CLASS_ATTRS.get(tag, ()) and package:
            v = a.group(2)
            full = package + v if v.startswith(".") else (package + "." + v if "." not in v else v)
            line = line.replace("=\"%s\" (Raw: \"%s\")" % (v, a.group(3)), "=\"%s\" (Raw: \"%s\")" % (full, full))
    print(line)
'
