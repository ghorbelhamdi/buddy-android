#!/data/data/com.termux/files/usr/bin/bash
# Shows that moving the tool schemas between classes left what agents read unchanged:
#   tools/schema-literals.sh <ref> <app>
# Compiles <app> at <ref> and in the working tree (tools/same-classes.sh --classes-to) and compares the string
# constants of the schema methods of Tools, ScreenTools, PhoneTools, BrowserTools and SideloadTools, read with
# javap -c -constants, on both sides:
# - the list methods (list() and the lambdas in it) as a multiset: every tool name, description, property name,
#   enum value and required list, so a schema that moves from one class to another still counts once;
# - the helpers that build a schema (tool, props, the *Prop methods, BrowserTools' str, integer and bool, all
#   returning a JSONObject) as a set, so a second copy of a helper in a new class doesn't count as a change.
# The keys and values of a schema's _meta block don't count: methods with 'meta' in their name are skipped, and the
# _meta key names are ignored wherever they are. This is a heuristic; the exact tools/list answer is a phone check.
# Prints 'equal' or the literals only one side has; exits 0 when equal, 1 when not, 2 when a side doesn't compile.
set -uo pipefail
cd "$(dirname "$0")/.."
[[ $# -eq 2 ]] || { echo "usage: tools/schema-literals.sh <ref> <app>" >&2; exit 2; }
REF=$1 APP=$2

WORK=$(mktemp -d "${TMPDIR:-/tmp}/schema-literals.XXXXXX")
trap 'rm -rf "$WORK"' EXIT
if ! tools/same-classes.sh "$REF" "$APP" --classes-to "$WORK" >"$WORK/compile.log" 2>&1; then
  cat "$WORK/compile.log" >&2
  exit 2
fi

python3 - "$WORK" "$REF" "$APP" <<'EOF'
import collections, glob, os, re, subprocess, sys

work, ref, app = sys.argv[1:]
CLASSES = ("Tools", "ScreenTools", "PhoneTools", "BrowserTools", "SideloadTools")
HELPERS = re.compile(r"(tool|props|str|integer|bool|\w+Prop)$")
META = {"_meta", "app.buddy/tool", "group", "lite", "counted", "stepped", "unseen", "acts", "needsUnlock", "label",
        "info"}
HEADER = re.compile(r"^  (?:[\w$.<>\[\], ]+ )?([\w$<>]+)\(.*\)(?: throws [\w.$, ]+)?;$")
LDC = re.compile(r"\bldc(?:_w)?\s+#\d+\s+// String (.*)$")


def side(top):
    """(multiset of the list methods' literals, set of the helpers' literals, the methods read) for one side."""
    files = []
    for c in CLASSES:
        base = os.path.join(top, "app", "buddy", "assistant", c)
        files += sorted(glob.glob(glob.escape(base) + ".class") + glob.glob(glob.escape(base) + "$*.class"))
    listed, helpers, read = collections.Counter(), set(), []
    if not files:
        return listed, helpers, read
    out = subprocess.run(["javap", "-c", "-p", "-constants"] + files, capture_output=True, text=True)
    if out.returncode:
        sys.exit("javap: " + out.stderr)
    cls = method = kind = None
    for line in out.stdout.splitlines():
        m = re.match(r"^(?:[\w ]+ )?(?:class|interface|enum) ([\w.$]+)", line)
        if m and not line.startswith(" "):
            cls = m.group(1).rsplit(".", 1)[-1]
            continue
        m = HEADER.match(line)
        if m:
            method, kind = m.group(1), None
            returns_object = " org.json.JSONObject %s(" % method in line
            if "meta" in method.lower():
                kind = None
            elif method == "list" or method.startswith("lambda$list$"):
                kind = "list"
            elif HELPERS.match(method) and returns_object:
                kind = "helper"
            if kind:
                read.append("%s.%s" % (cls, method))
            continue
        m = LDC.search(line)
        if m and kind and m.group(1) not in META:
            if kind == "list":
                listed[m.group(1)] += 1
            else:
                helpers.add(m.group(1))
    return listed, helpers, read


a_list, a_help, a_read = side(os.path.join(work, "ref"))
b_list, b_help, b_read = side(os.path.join(work, "here"))
print("schema-literals %s %s" % (ref, app))
print("  at %s: %s" % (ref, ", ".join(a_read) or "no schema methods"))
print("  here: %s" % (", ".join(b_read) or "no schema methods"))
diff = []
for title, x, y in (("only at %s" % ref, a_list - b_list, a_help - b_help),
                    ("only here", b_list - a_list, b_help - a_help)):
    if x or y:
        diff.append("  %s:" % title)
        for s, n in sorted(x.items()):
            diff.append("    list   %dx \"%s\"" % (n, s[:160]))
        for s in sorted(y):
            diff.append("    helper    \"%s\"" % s[:160])
if not a_list and not b_list:
    print("schema-literals: no list method found on either side")
    sys.exit(2)
if diff:
    print("\n".join(diff))
    print("schema-literals: DIFFERENT")
    sys.exit(1)
print("schema-literals: equal (%d literals in the list methods, %d in the helpers)" % (
    sum(a_list.values()), len(a_help)))
EOF
