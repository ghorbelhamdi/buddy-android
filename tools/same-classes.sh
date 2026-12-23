#!/data/data/com.termux/files/usr/bin/bash
# Proves that a change leaves an app's compiled classes as they were:
#   tools/same-classes.sh <ref> <app> [--allow <class>...] [--map <Old>=<New>...] [--classes-to <dir>]
#   tools/same-classes.sh --self-test
# Compiles <app> as it was at <ref> (in a scratch git worktree under $TMPDIR) and as it is in this checkout's working
# tree, and compares every .class file byte for byte. Prints the added, removed and differing classes, with a javap
# diff for each differing one, and fails when one of them isn't allowed.
#
# Both sides are compiled with javac -g:none, so code that only moved lines compares equal. Their resources get the
# same ids (aapt2 --stable-ids from the union of both sides' ids), so a string that moved between folders doesn't
# change the R values javac inlines into every class. A class whose class file differs but which d8 makes into the
# same dex as before counts as the same, as the APK carries the dex, and is listed apart: javac 9 and later name the
# class an inlined constant comes from in the constant pool (static final int PORT = Edition.PORT compiles to the same
# 8765, with Edition in the pool), and the entry can turn a later ldc into an ldc_w; d8 drops both.
#   --allow Guard ...      classes that may be added, removed or differ; a name covers its inner classes, and a name
#                          without a package is in app.buddy.assistant
#   --map Old=New ...      a class renamed from Old to New: compared under its new name, and a class that differs only
#                          in naming it (javap -v equal after the rename) counts as the same. A nested class that
#                          becomes a top-level one (Bubble$Kind=Kind) leaves its users' InnerClasses attribute and
#                          the end of their constant pool, so the comparison reads javap -v by value: without the
#                          pool listing, the pool numbers and the renamed classes' InnerClasses entries
#   --classes-to <dir>     only compiles: copies the two sides' classes to <dir>/ref and <dir>/here and stops there,
#                          for tools that read the classes themselves (tools/schema-literals.sh)
# A ref without tools/editions.list is read in the old layout: main, app/src/<app>/java and jlatexmath.
# --self-test checks the stable ids on a small app in a scratch git repository (see self_test below).
set -uo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"
source tools/build-steps.sh

# min_sdk_at <checkout>: the app's oldest API level there. A ref from before the list had min-sdk lines used 30.
min_sdk_at() {
  local n=
  n=$(cd "$1" && python3 tools/editions.py min-sdk "$APP" 2>/dev/null) || n=
  echo "${n:-30}"
}

usage() {
  echo "usage: tools/same-classes.sh <ref> <app> [--allow <class>...] [--map <Old>=<New>...] [--classes-to <dir>]" >&2
  echo "       tools/same-classes.sh --self-test" >&2
  exit 2
}

# --self-test: runs this script on a small app in a scratch git repository, so the stable ids are known to work: a
# string that moves to another res folder and one that is renamed (the old name gone, the new one sorting elsewhere)
# leave a class that uses neither unchanged, and only the class that names the renamed string and R$string differ.
self_test() {
  local t repo out failed=0 p=app/src/main/java/app/buddy/assistant
  t=$(mktemp -d "${TMPDIR:-/tmp}/same-classes-test.XXXXXX") || return 1
  repo=$t/repo
  mkdir -p "$repo/tools" "$repo/$p" "$repo/app/src/main/res/values" "$repo/app/src/full/res/values"
  cp "$ROOT"/tools/{same-classes.sh,build-steps.sh,editions.py,manifest.py} "$repo/tools/"
  printf '%s\n' 'id github app.buddy.assistant' 'apk github build/github.apk' 'min-sdk github 30' 'java app/src/main/java github' \
    'res app/src/main/res github' 'res app/src/full/res github' 'manifest app/src/main/AndroidManifest.xml github' \
    >"$repo/tools/editions.list"
  printf '%s\n' '<manifest xmlns:android="http://schemas.android.com/apk/res/android">' \
    '    <application android:label="@string/app_name"/>' '</manifest>' >"$repo/app/src/main/AndroidManifest.xml"
  printf '%s\n' 'package app.buddy.assistant;' \
    'final class BuildInfo { static final String VERSION = "1"; static final int VERSION_CODE = 1; }' >"$repo/$p/BuildInfo.java"
  strings_xml() { # a values file with these names, each its own text
    printf '<resources>\n'; for n in $1; do printf '    <string name="%s">%s</string>\n' "$n" "$n"; done; printf '</resources>\n'
  }
  strings_xml "app_name b_close c_moves d_stays e_after" >"$repo/app/src/main/res/values/strings.xml"
  printf '%s\n' 'package app.buddy.assistant;' \
    'class Uses { int[] all = {R.string.b_close, R.string.c_moves, R.string.d_stays, R.string.e_after}; }' >"$repo/$p/Uses.java"
  printf '%s\n' 'package app.buddy.assistant;' \
    'class Other { int[] some = {R.string.c_moves, R.string.d_stays, R.string.e_after}; }' >"$repo/$p/Other.java"
  (cd "$repo" && git init -q && git add -A && git -c user.name=test -c user.email=test@invalid commit -qm base) || return 1

  out=$(cd "$repo" && bash tools/same-classes.sh HEAD github 2>&1)
  if ! grep -q '^differing (0)$' <<<"$out" || ! grep -q '^RESULT: PASS$' <<<"$out"; then
    echo "  no change: not the same"; failed=1
  fi
  # c_moves goes to the full res folder; b_close becomes z_close, at the other end of the names, and only Uses names it
  strings_xml "app_name d_stays e_after z_close" >"$repo/app/src/main/res/values/strings.xml"
  strings_xml "c_moves" >"$repo/app/src/full/res/values/strings_full.xml"
  sed -i 's/R\.string\.b_close/R.string.z_close/' "$repo/$p/Uses.java"
  out=$(cd "$repo" && bash tools/same-classes.sh HEAD github --allow Uses R 2>&1)
  if [[ $(sed -n '/^differing (/,/^[a-zR]/p' <<<"$out" | grep -c '^  app') != 2 ]] \
      || ! grep -qx '  app.buddy.assistant.Uses  \[allowed\]' <<<"$out" \
      || ! grep -qx '  app.buddy.assistant.R\$string  \[allowed\]' <<<"$out" || ! grep -q '^RESULT: PASS$' <<<"$out"; then
    echo "  a moved and a renamed string: other classes than Uses and R\$string differ"; failed=1
  fi
  out=$(cd "$repo" && bash tools/same-classes.sh HEAD github 2>&1)
  if ! grep -q '^RESULT: FAIL (2 not allowed)$' <<<"$out"; then
    echo "  a moved and a renamed string without --allow: not refused"; failed=1
  fi
  (( failed )) && printf '%s\n' "$out" | tail -n 30 | sed 's/^/    /'
  rm -rf "$t"
  echo "same-classes self-test: $( ((failed)) && echo FAIL || echo PASS)"
  return $failed
}
if [[ ${1:-} == --self-test && $# -eq 1 ]]; then self_test; exit; fi
[[ $# -ge 2 ]] || usage
REF=$1 APP=$2
shift 2
ALLOW=() MAP=() mode= KEEP=
for a in "$@"; do
  case $a in
    --allow) mode=allow ;;
    --map) mode=map ;;
    --classes-to) mode=keep ;;
    -*) usage ;;
    *)
      case $mode in
        allow) ALLOW+=("$a") ;;
        map) [[ $a == *=* ]] || usage; MAP+=("$a") ;;
        keep) KEEP=$a; mode= ;;
        *) usage ;;
      esac ;;
  esac
done
[[ $mode != keep ]] || usage
git rev-parse --verify --quiet "$REF^{commit}" >/dev/null || { echo "same-classes: unknown ref $REF" >&2; exit 2; }

WORK=$(mktemp -d "${TMPDIR:-/tmp}/same-classes.XXXXXX")
BASE=$WORK/ref
cleanup() {
  if [[ -d $BASE ]]; then git worktree remove --force "$BASE" >/dev/null 2>&1; fi
  rm -rf "$WORK"
}
trap cleanup EXIT
git worktree add --quiet --detach "$BASE" "$REF" || exit 2
# The native libraries are gitignored. Linking this checkout's keeps any build script run in the scratch worktree
# from building them, which would need the git submodules.
if [[ -d app/src/main/jniLibs && -d $BASE/app/src/main && ! -e $BASE/app/src/main/jniLibs ]]; then
  ln -s "$ROOT/app/src/main/jniLibs" "$BASE/app/src/main/jniLibs"
fi

# side <name> <checkout>: the side's Java folders, its manifest and compiled resources, and their ids in
# <work>/<name>/ids.txt
side() {
  local name=$1 dir=$2 out=$WORK/$1 id
  mkdir -p "$out"
  min_sdk_at "$dir" >"$out/min-sdk.txt"
  if [[ -f $dir/tools/editions.list ]]; then
    ed() { (cd "$dir" && python3 tools/editions.py "$@"); }
    id=$(ed id "$APP") || return 1
    ed paths java "$APP" >"$out/java.txt" || return 1
    ed paths res "$APP" >"$out/res.txt" || return 1
    ed paths res-overlay "$APP" >"$out/overlay.txt" || return 1
    local manifests
    manifests=$( (ed paths manifest "$APP" && ed paths manifest-add "$APP") | sed "s|^|$dir/|") || return 1
    python3 "$dir/tools/manifest.py" --namespace "$NAMESPACE" --app-id "$id" -o "$out/AndroidManifest.xml" \
      $manifests || return 1
  else
    if [[ ! -d $dir/app/src/$APP/java ]]; then echo "same-classes: no app '$APP' at $REF" >&2; return 1; fi
    id=$NAMESPACE
    printf '%s\n' app/src/main/java "app/src/$APP/java" third_party/jlatexmath/java >"$out/java.txt"
    echo app/src/main/res >"$out/res.txt"
    : >"$out/overlay.txt"
    sed "s|<manifest |<manifest package=\"$NAMESPACE\" |" "$dir/app/src/main/AndroidManifest.xml" \
      >"$out/AndroidManifest.xml"
  fi
  local i=0 p
  : >"$out/zips.txt"
  : >"$out/overlay-zips.txt"
  while read -r p; do
    [[ -n $p ]] || continue
    aapt2 compile --dir "$dir/$p" -o "$out/res-$i.zip" || return 1
    echo "$out/res-$i.zip" >>"$out/zips.txt"
    i=$((i + 1))
  done <"$out/res.txt"
  while read -r p; do
    [[ -n $p ]] || continue
    aapt2 compile --dir "$dir/$p" -o "$out/overlay-$i.zip" || return 1
    echo "$out/overlay-$i.zip" >>"$out/overlay-zips.txt"
    i=$((i + 1))
  done <"$out/overlay.txt"
  link "$name" --emit-ids "$out/ids.txt"
}

# link <name> <args>: links a side's resources (R.java into <work>/<name>/gen)
link() {
  local out=$WORK/$1 overlay=()
  shift
  local p
  while read -r p; do overlay+=(-R "$p"); done <"$out/overlay-zips.txt"
  if (( ${#overlay[@]} )); then overlay+=(--auto-add-overlay); fi
  rm -rf "$out/gen"
  mkdir -p "$out/gen"
  aapt2 link -I "$SDK_JAR" --manifest "$out/AndroidManifest.xml" --custom-package "$NAMESPACE" \
    --min-sdk-version "$(cat "$out/min-sdk.txt")" --target-sdk-version "$TARGET_SDK" "$@" "${overlay[@]}" \
    --java "$out/gen" -o "$out/res.apk" $(cat "$out/zips.txt")
}

# compile <name> <checkout>
compile() {
  local out=$WORK/$1 dir=$2 p dirs=()
  while read -r p; do [[ -n $p ]] && dirs+=("$dir/$p"); done <"$out/java.txt"
  find "${dirs[@]}" "$out/gen" -name '*.java' | LC_ALL=C sort >"$out/sources.txt"
  mkdir -p "$out/classes"
  javac --release 8 -g:none -nowarn -classpath "$SDK_JAR" -Xlint:none -encoding UTF-8 -d "$out/classes" \
    @"$out/sources.txt" 2>"$out/javac.log" || { cat "$out/javac.log" >&2; return 1; }
}

echo "Compiling $APP at $REF and in the working tree"
side ref "$BASE" || exit 2
side here "$ROOT" || exit 2

# the same id for every resource name on both sides: the ref's ids, then new ids for names only here
python3 - "$WORK/ref" "$WORK/here" <<'EOF' || exit 2
import re, sys
def read(d):
    ids = {}
    for line in open(d + "/ids.txt"):
        m = re.match(r"[^:]+:(\S+) = 0x([0-9a-f]{8})$", line.strip())
        if m:
            ids[m.group(1)] = int(m.group(2), 16)
    return ids
ref, here = read(sys.argv[1]), read(sys.argv[2])
union = dict(ref)
types = {}
for name, v in ref.items():
    types[name.split("/")[0]] = v & 0xffff0000
for name, v in here.items():
    if name in union:
        continue
    t = name.split("/")[0]
    if t not in types:
        types[t] = max(list(types.values()) + [0x7f000000]) + 0x10000
    used = [x & 0xffff for x in union.values() if x & 0xffff0000 == types[t]]
    union[name] = types[t] | (max(used) + 1 if used else 0)
for d in sys.argv[1:]:
    pkg = open(d + "/AndroidManifest.xml").read()
    pkg = re.search(r'package="([^"]+)"', pkg).group(1)
    with open(d + "/stable-ids.txt", "w") as f:
        for name in sorted(union):
            f.write("%s:%s = 0x%08x\n" % (pkg, name, union[name]))
EOF
for s in ref here; do
  link "$s" --stable-ids "$WORK/$s/stable-ids.txt" || exit 2
done
compile ref "$BASE" || exit 2
compile here "$ROOT" || exit 2
if [[ -n $KEEP ]]; then
  mkdir -p "$KEEP" && cp -r "$WORK/ref/classes" "$KEEP/ref" && cp -r "$WORK/here/classes" "$KEEP/here" || exit 2
  echo "Classes of $APP at $REF in $KEEP/ref, of the working tree in $KEEP/here"
  exit 0
fi

# one level for both sides' dex, so it shows the classes' difference and not the levels'
SDK_JAR=$SDK_JAR MIN_SDK=$(cat "$WORK/here/min-sdk.txt") python3 - "$WORK" "$REF" "$APP" "${#ALLOW[@]}" "${ALLOW[@]}" "${MAP[@]}" <<'EOF'
import difflib, filecmp, os, re, subprocess, sys

work, ref, app, n = sys.argv[1], sys.argv[2], sys.argv[3], int(sys.argv[4])
allow, maps = sys.argv[5:5 + n], [m.split("=", 1) for m in sys.argv[5 + n:]]
full = lambda c: c.replace("/", ".") if "." in c or "/" in c else "app.buddy.assistant." + c
allow = [full(a) for a in allow]
maps = [(full(o), full(w)) for o, w in maps]


def classes(d):
    out = {}
    for dirpath, _, files in os.walk(d):
        for f in files:
            if f.endswith(".class"):
                p = os.path.join(dirpath, f)
                out[os.path.relpath(p, d)[:-6].replace(os.sep, ".")] = p
    return out


def renamed(c):
    for old, new in maps:
        if c == old or c.startswith(old + "$"):
            return new + c[len(old):]
    return c


def rewrite(text):
    for old, new in maps:
        # The $ form is in the field javac makes for a switch over an enum: $SwitchMap$app$buddy$assistant$Kind.
        for o, w in ((old, new), (old.replace(".", "/"), new.replace(".", "/")),
                     (old.replace(".", "$"), new.replace(".", "$"))):
            text = re.sub(re.escape(o) + r"(?![A-Za-z0-9_])", w.replace("\\", "\\\\"), text)
    return text


# an InnerClasses entry's class: "  static final #184= #8 of #182;  // Kind=class app/buddy/assistant/Bubble$Kind of
# class app/buddy/assistant/Bubble", or "  #809;  // class app/buddy/assistant/ChatHub$1" for an anonymous class
INNER_CLASS = re.compile(r"// (?:\S+=)?class (\S+)")


def without_numbers(line):
    """A javap line without its constant pool numbers, which come before javap's // comment with their value."""
    code_part, sep, comment = line.partition("//")
    return re.sub(r"#\d+", "#", code_part) + sep + comment


def symbolic(text):
    """A javap -v text without what only a renamed class's nesting changes, for comparing the two sides after
    --map. When a nested class becomes a top-level one (Bubble$Kind to Kind), each class that uses it loses its
    InnerClasses entry for it and the constant pool entries only that entry used; javac adds those at the pool's end,
    so the code's own pool numbers stay. Left out here: the constant pool listing (javap writes the value of every
    reference beside it), the pool numbers, the class attribute count, and the InnerClasses entries of renamed
    classes. An instruction a shifted pool number changes (ldc to ldc_w) still shows."""
    renamed_to = {new.replace(".", "/") for _, new in maps}
    out, in_pool, inner = [], False, None

    def end_inner():
        if inner:
            out.append("InnerClasses:")
            out.extend(inner)

    for line in text.splitlines():
        if line == "Constant pool:":
            in_pool = True
            continue
        if in_pool:
            if not line.startswith("{"):
                continue
            in_pool = False
        if inner is not None:
            if line.startswith(" "):
                m = INNER_CLASS.search(line)
                if not m or m.group(1) not in renamed_to:
                    inner.append(without_numbers(line))
                continue
            end_inner()
            inner = None
        if line == "InnerClasses:":
            inner = []
            continue
        out.append(re.sub(r"(, methods: \d+), attributes: \d+", r"\1", without_numbers(line)))
    end_inner()
    return "\n".join(out)


def verbose(paths):
    """javap -v's text for each class file, without the lines that name the file or its checksum."""
    out = {}
    for i in range(0, len(paths), 100):
        text = subprocess.run(["javap", "-v", "-p", "-c"] + paths[i:i + 100], capture_output=True, text=True).stdout
        parts = re.split(r"^Classfile (.*)$", text, flags=re.M)
        for path, body in zip(parts[1::2], parts[2::2]):
            body = "\n".join(l for l in body.splitlines()
                             if not re.match(r"\s*(Last modified|SHA-256 checksum|MD5 checksum)", l))
            out[os.path.realpath(path.strip())] = body
    return [out.get(os.path.realpath(p), "") for p in paths]


def code(path):
    """javap -c's text for one class, without constant pool numbers, which shift with any change."""
    text = subprocess.run(["javap", "-p", "-c", path], capture_output=True, text=True).stdout
    return re.sub(r"#\d+(, *#?\d+)?", "#", text)


POOL_CLASS = re.compile(r"^\s*#\d+ = Class\s+#\d+\s+// (\S+)$", re.M)


def same_dex(names):
    """The names among these whose class files d8 makes into the same dex on both sides: the code the APK carries.
    Class files can differ where the dex doesn't. javac (9 and later) puts a constant pool entry in a class for each
    class an inlined constant comes from, used by nothing (a field set to Edition.PORT compiles to the same 8765 as
    before, with Edition named in the pool), and an entry more can turn a later ldc into an ldc_w."""
    if not names:
        return []
    out = os.path.join(work, "dex")
    for side, files in (("ref", [before[c] for c in names]), ("here", [after[c] for c in names])):
        os.makedirs(os.path.join(out, side))
        r = subprocess.run(["d8", "--release", "--min-api", os.environ["MIN_SDK"], "--lib", os.environ["SDK_JAR"],
                            "--classpath", os.path.join(work, side, "classes"), "--file-per-class-file",
                            "--output", os.path.join(out, side)] + files, capture_output=True, text=True)
        if r.returncode != 0:
            print("d8 failed at %s, so no class counts as the same dex: %s" % (side, (r.stderr.strip().splitlines()
                                                                                    or ["no message"])[0]))
            return []
    dex = lambda side, c: os.path.join(out, side, *c.split(".")) + ".dex"
    return [c for c in names if os.path.isfile(dex("ref", c)) and os.path.isfile(dex("here", c))
            and filecmp.cmp(dex("ref", c), dex("here", c), shallow=False)]


def pool_names(x, y):
    """The classes only one of two javap -v texts names in its constant pool's Class entries."""
    a, b = set(POOL_CLASS.findall(x)), set(POOL_CLASS.findall(y))
    return sorted(c.replace("/", ".") for c in a ^ b)


def allowed(c):
    return any(c == a or c.startswith(a + "$") for a in allow)


before = {renamed(c): p for c, p in classes(os.path.join(work, "ref", "classes")).items()}
after = classes(os.path.join(work, "here", "classes"))
added = sorted(set(after) - set(before))
removed = sorted(set(before) - set(after))
differ = sorted(c for c in set(before) & set(after) if not filecmp.cmp(before[c], after[c], shallow=False))
same_after_map, dex_same = [], []
if differ:
    texts = {c: (x, y) for c, x, y in zip(differ, verbose([before[c] for c in differ]),
                                         verbose([after[c] for c in differ]))}
    if maps:
        same_after_map = [c for c in differ if symbolic(rewrite(texts[c][0])) == symbolic(texts[c][1])]
    # (a class under a new name makes another dex anyway)
    dex_same = same_dex([c for c in differ if c not in same_after_map
                         and not any(c == w or c.startswith(w + "$") for _, w in maps)])
    differ = [c for c in differ if c not in same_after_map and c not in dex_same]

print("same-classes %s %s: %d classes at %s, %d here" % (ref, app, len(before), ref, len(after)))
bad = 0
for title, names in (("added", added), ("removed", removed), ("differing", differ)):
    print("%s (%d)" % (title, len(names)))
    for c in names:
        ok = allowed(c)
        bad += not ok
        print("  %s%s" % (c, "  [allowed]" if ok else ""))
if same_after_map:
    print("same after --map (%d)" % len(same_after_map))
if dex_same:
    print("class files differ, the dex is the same (%d)" % len(dex_same))
    for c in dex_same:
        named = pool_names(*texts[c])
        print("  %s%s" % (c, "  (class names in the constant pool differ: %s)" % ", ".join(named) if named else ""))
for c in differ:
    lines = list(difflib.unified_diff(rewrite(code(before[c])).splitlines(), code(after[c]).splitlines(),
                                      "%s at %s" % (c, ref), "%s here" % c, lineterm="", n=2))
    print("\n".join(lines[:150]))
    if len(lines) > 150:
        print("  ... %d more diff lines" % (len(lines) - 150))
print("RESULT: %s" % ("PASS" if not bad else "FAIL (%d not allowed)" % bad))
sys.exit(1 if bad else 0)
EOF
