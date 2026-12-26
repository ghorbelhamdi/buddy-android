#!/usr/bin/env python3
"""Checks that Gradle and the phone build make the same app from tools/editions.list.

  manifest_compare.py <app> <gradle apk> [--phone <apk>] [--classes]
  manifest_compare.py --self-test

It compares the manifest of an APK Gradle built for <app> (github, fdroid, play, mcp or watch) with the one the phone build
makes: tools/manifest.py's manifest linked by aapt2, as tools/build-steps.sh does. Without --phone it runs those steps
itself in a temporary folder, which needs aapt2 (on PATH or under $ANDROID_HOME/build-tools) and the framework jar
(SDK_JAR, or $ANDROID_HOME/platforms/android-<compileSdk>); --phone compares with an APK build.sh made instead.
--classes also compares the classes the two define (tools/guard.py --list-classes, which leaves out the synthetic
classes each compiler names its own way), compiling the phone side's Java when there is no --phone.

The manifests are read with aapt2 dump xmltree and normalised before they are compared:
- the version attributes of <manifest> and uses-sdk's target come from each build's settings rather than from the
  manifest files, so they are left out (a difference is printed as a note). uses-sdk's minimum is compared: both builds
  take it from the list;
- line numbers and aapt2's raw strings are left out, a resource id is written as its name (@string/app_name), and
  class names are written in full against the package;
- the order of sibling elements is ignored: Gradle's merger and tools/manifest.py place added entries differently,
  and Android reads them in any order, except that an activity-alias must come after its target activity, which is
  checked in both manifests.
Exit codes: 0 the same, 1 different, 2 bad arguments or a step that failed.
"""
import difflib
import os
import re
import shutil
import subprocess
import sys
import tempfile

TOOLS = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(TOOLS)
sys.path.insert(0, TOOLS)
sys.dont_write_bytecode = True
import guard  # noqa: E402  (find_tool and the class reader)

ANDROID = "http://schemas.android.com/apk/res/android"
# set by each build from its settings (BuildInfo.java, the framework jar), not by the manifest files
SETTINGS_ATTRS = ("versionCode", "versionName", "compileSdkVersion", "compileSdkVersionCodename",
                  "platformBuildVersionCode", "platformBuildVersionName")
# from tools/editions.list in both builds, so it counts
MIN_SDK = "android:minSdkVersion"
# the attributes that hold a class name, on the elements where they do
CLASS_ATTRS = {
    "application": ("name", "backupAgent", "manageSpaceActivity"),
    "activity": ("name", "parentActivityName"),
    "activity-alias": ("name", "targetActivity", "parentActivityName"),
    "service": ("name",), "receiver": ("name",), "provider": ("name",), "instrumentation": ("name",),
}


class CompareError(Exception):
    pass


class Element(object):
    def __init__(self, tag):
        self.tag = tag
        self.attrs = []  # (name, value), name with 'android:' for the android namespace
        self.children = []

    def attr(self, name):
        """The attribute's value, a string without its quotes."""
        for n, v in self.attrs:
            if n == name:
                return v[1:-1] if len(v) >= 2 and v.startswith('"') and v.endswith('"') else v
        return None


ATTR = re.compile(r"(?:(https?://[^ =]*?):)?([^:=( ]+)(?:\(0x[0-9a-f]+\))?=(.*)$")
RAW = re.compile(r' \(Raw: ".*"\)$')


def parse_dump(text, names):
    """The element tree of `aapt2 dump xmltree` output. names maps a resource id ('0x7f100012') to 'string/app_name'
    so references read the same whatever ids each build gave."""
    root, stack = None, []
    for line in text.splitlines():
        m = re.match(r"( *)([NEATC]): (.*)$", line)
        if not m:
            continue
        depth, kind, rest = len(m.group(1)), m.group(2), re.sub(r" \(line=\d+\)$", "", m.group(3))
        if kind == "E":
            while stack and stack[-1][0] >= depth:
                stack.pop()
            e = Element(rest)
            if stack:
                stack[-1][1].children.append(e)
            elif root is None:
                root = e
            else:
                raise CompareError("a second root element <%s>" % rest)
            stack.append((depth, e))
        elif kind == "A":
            if not stack:
                raise CompareError("an attribute outside any element: %s" % rest)
            a = ATTR.match(rest)
            if not a:
                raise CompareError("can't read the attribute: %s" % rest)
            ns, name, value = a.group(1), a.group(2), RAW.sub("", a.group(3))
            if ns == ANDROID:
                name = "android:" + name
            elif ns:
                name = ns + ":" + name
            ref = re.match(r"@(0x[0-9a-f]{8})$", value)
            if ref and ref.group(1) in names:
                value = "@" + names[ref.group(1)]
            stack[-1][1].attrs.append((name, value))
    if root is None or root.tag != "manifest":
        raise CompareError("no <manifest> in the dump")
    return root


def parse_resource_names(text):
    """Resource id -> 'type/name' from `aapt2 dump resources`."""
    names = {}
    for line in text.splitlines():
        m = re.match(r"\s+resource (0x[0-9a-f]{8}) ([\w-]+/\S+)", line)
        if m:
            names[m.group(1)] = m.group(2)
    return names


def normalise(root):
    """Leaves out what each build sets from its own settings and writes class names in full. Returns the notes: the
    settings that were left out, as 'name=value' lines."""
    package = root.attr("package")
    settings = []
    for e in list(root.children):
        if e.tag == "uses-sdk":
            settings += ["uses-sdk %s=%s" % a for a in sorted(e.attrs) if a[0] != MIN_SDK]
            e.attrs = [a for a in e.attrs if a[0] == MIN_SDK]
    for n, v in list(root.attrs):
        if n.startswith("android:") and n[8:] in SETTINGS_ATTRS or n in SETTINGS_ATTRS:
            root.attrs.remove((n, v))
            settings.append("%s=%s" % (n, v))

    def walk(e):
        keys = ["android:" + k for k in CLASS_ATTRS.get(e.tag, ())]
        for i, (n, v) in enumerate(e.attrs):
            if n in keys and package and len(v) > 2 and v.startswith('"') and v.endswith('"'):
                c = v[1:-1]
                if c.startswith("."):
                    c = package + c
                elif "." not in c:
                    c = package + "." + c
                e.attrs[i] = (n, '"%s"' % c)
        for c in e.children:
            walk(c)
    walk(root)
    return sorted(settings)


def render(e, depth=0):
    """The element as indented lines, with attributes and children sorted, so the order in the file doesn't count."""
    pad = "  " * depth
    lines = [pad + "<%s>" % e.tag] + [pad + "    %s=%s" % a for a in sorted(e.attrs)]
    kids = sorted(render(c, depth + 1) for c in e.children)
    for k in kids:
        lines.extend(k)
    return lines


def alias_order(root):
    """Problems with activity-aliases that come before their target activity (Android rejects those)."""
    problems = []
    for app in root.children:
        if app.tag != "application":
            continue
        seen = set()
        for c in app.children:
            if c.tag == "activity":
                seen.add(c.attr("android:name"))
            elif c.tag == "activity-alias":
                target = c.attr("android:targetActivity")
                if target not in seen:
                    problems.append("activity-alias %s comes before its target activity %s"
                                    % (c.attr("android:name"), target))
    return problems


def aapt2_dump(apk, *what):
    tool = guard.find_tool("aapt2")
    if not tool:
        raise CompareError("aapt2 not found (on PATH or under $ANDROID_HOME/build-tools)")
    r = subprocess.run([tool, "dump"] + list(what) + [apk], stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    if r.returncode != 0:
        raise CompareError("aapt2 dump %s %s: %s" % (what[0], apk, r.stderr.decode("utf-8", "replace").strip()))
    return r.stdout.decode("utf-8", "replace")


def read_manifest(apk):
    """(the normalised manifest, the settings left out, alias problems) of an APK."""
    names = parse_resource_names(aapt2_dump(apk, "resources"))
    root = parse_dump(aapt2_dump(apk, "xmltree", "--file", "AndroidManifest.xml"), names)
    order = alias_order(root)
    settings = normalise(root)
    return root, settings, order


def sdk_jar():
    """The framework jar Gradle compiles against, for build-steps.sh when SDK_JAR isn't set and its default (the
    phone's SDK) isn't there."""
    if os.environ.get("SDK_JAR") or os.path.isfile(os.path.expanduser("~/android-sdk/android-36/android.jar")):
        return None
    with open(os.path.join(ROOT, "app", "build.gradle.kts"), encoding="utf-8") as f:
        m = re.search(r"compileSdk\s*=\s*(\d+)", f.read())
    for env in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        base = os.environ.get(env)
        jar = base and m and os.path.join(base, "platforms", "android-" + m.group(1), "android.jar")
        if jar and os.path.isfile(jar):
            return jar
    raise CompareError("no framework jar: set SDK_JAR or ANDROID_HOME")


def phone_build(app, work, classes):
    """Runs the phone build's resource (and with classes, Java) steps for the app into work."""
    tool = guard.find_tool("aapt2")
    if not tool:
        raise CompareError("aapt2 not found (on PATH or under $ANDROID_HOME/build-tools)")
    env = dict(os.environ)
    env["PATH"] = os.path.dirname(tool) + os.pathsep + env.get("PATH", "")
    jar = sdk_jar()
    if jar:
        env["SDK_JAR"] = jar
    script = 'source tools/build-steps.sh && steps_resources "$1" "$2"'
    if classes:
        script += ' && steps_java "$1" "$2"'
    r = subprocess.run(["bash", "-c", script, "phone-build", app, work], cwd=ROOT, env=env,
                       stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    if r.returncode != 0:
        out = r.stdout.decode("utf-8", "replace").strip().splitlines()
        raise CompareError("the phone build's steps failed for %s:\n  %s" % (app, "\n  ".join(out[-30:])))
    return os.path.join(work, "base.apk"), os.path.join(work, "classes")


def class_list(path):
    return guard.list_classes(guard.load([path]))


def compare(app, gradle_apk, phone_apk=None, classes=False):
    work = tempfile.mkdtemp(prefix="manifest-compare-")
    try:
        phone_classes = phone_apk
        if phone_apk is None:
            phone_apk, phone_classes = phone_build(app, work, classes)
        g, g_settings, g_order = read_manifest(gradle_apk)
        p, p_settings, p_order = read_manifest(phone_apk)
        same = True
        for where, problems in (("Gradle", g_order), ("phone", p_order)):
            for problem in problems:
                print("manifest_compare %s: %s manifest: %s" % (app, where, problem))
                same = False
        left, right = render(g), render(p)
        if left != right:
            same = False
            print("manifest_compare %s: the manifests differ (- Gradle, + phone build):" % app)
            for line in difflib.unified_diff(left, right, "gradle", "phone", n=2, lineterm=""):
                print("  " + line)
        else:
            print("manifest_compare %s: the manifests are the same (%d lines)" % (app, len(left)))
        if g_settings != p_settings:
            print("manifest_compare %s: note: the build settings differ (not compared): Gradle %s; phone %s"
                  % (app, ", ".join(g_settings), ", ".join(p_settings)))
        if classes:
            gc, pc = class_list(gradle_apk), class_list(phone_classes)
            if gc != pc:
                same = False
                only_g, only_p = sorted(set(gc) - set(pc)), sorted(set(pc) - set(gc))
                print("manifest_compare %s: the classes differ: %d only in Gradle's, %d only in the phone build's"
                      % (app, len(only_g), len(only_p)))
                for c in only_g[:40]:
                    print("  - " + c)
                for c in only_p[:40]:
                    print("  + " + c)
            else:
                print("manifest_compare %s: the classes are the same (%d)" % (app, len(gc)))
        return 0 if same else 1
    finally:
        shutil.rmtree(work, ignore_errors=True)


# --------------------------------------------------------------------------------------------------- the self-test

SELF_TEST_A = """N: android=http://schemas.android.com/apk/res/android (line=2)
  E: manifest (line=2)
    A: http://schemas.android.com/apk/res/android:versionCode(0x0101021b)=563
    A: http://schemas.android.com/apk/res/android:versionName(0x0101021c)="2.9.2" (Raw: "2.9.2")
    A: package="app.buddy.code" (Raw: "app.buddy.code")
      E: uses-sdk (line=7)
        A: http://schemas.android.com/apk/res/android:minSdkVersion(0x0101020c)=30
        A: http://schemas.android.com/apk/res/android:targetSdkVersion(0x01010270)=36
      E: uses-permission (line=11)
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="android.permission.INTERNET" (Raw: "android.permission.INTERNET")
      E: uses-permission (line=12)
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="android.permission.VIBRATE" (Raw: "android.permission.VIBRATE")
      E: application (line=20)
        A: http://schemas.android.com/apk/res/android:label(0x01010001)=@0x7f100012
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="app.buddy.assistant.BuddyApp" (Raw: "app.buddy.assistant.BuddyApp")
          E: activity (line=30)
            A: http://schemas.android.com/apk/res/android:name(0x01010003)="app.buddy.assistant.AssistActivity" (Raw: "app.buddy.assistant.AssistActivity")
            A: http://schemas.android.com/apk/res/android:exported(0x01010010)=true
          E: activity-alias (line=40)
            A: http://schemas.android.com/apk/res/android:name(0x01010003)="app.buddy.assistant.AssistButtons" (Raw: "app.buddy.assistant.AssistButtons")
            A: http://schemas.android.com/apk/res/android:targetActivity(0x01010202)="app.buddy.assistant.AssistActivity" (Raw: "app.buddy.assistant.AssistActivity")
          E: meta-data (line=50)
            A: http://schemas.android.com/apk/res/android:name(0x01010003)="some.key" (Raw: "some.key")
            A: http://schemas.android.com/apk/res/android:value(0x01010024)="https://example.org/a:b" (Raw: "https://example.org/a:b")
"""
SELF_TEST_NAMES_A = {"0x7f100012": "string/app_name"}


def self_test():
    failures = []

    def check(what, ok):
        print("%s %s" % ("ok  " if ok else "FAIL", what))
        if not ok:
            failures.append(what)

    def tree(text, names=None):
        root = parse_dump(text, SELF_TEST_NAMES_A if names is None else names)
        order = alias_order(root)
        settings = normalise(root)
        return render(root), settings, order

    a, a_settings, a_order = tree(SELF_TEST_A)
    check("the resource id reads as its name", any("android:label=@string/app_name" in l for l in a))
    check("raw strings and line numbers are gone", not any("Raw:" in l or "line=" in l for l in a))
    check("a value with a colon in it is read whole",
          any('android:value="https://example.org/a:b"' in l for l in a))
    check("the version attributes and the target are left out, as notes",
          not any("targetSdk" in l or "version" in l for l in a)
          and a_settings == ['android:versionCode=563', 'android:versionName="2.9.2"',
                             'uses-sdk android:targetSdkVersion=36'])
    check("another minimum Android version is a difference",
          tree(SELF_TEST_A.replace("(0x0101020c)=30", "(0x0101020c)=33"))[0] != a)
    check("the alias after its target passes", a_order == [])

    lines = SELF_TEST_A.splitlines(True)
    perms = lines[8:12]
    reordered = "".join(lines[:8] + perms[2:] + perms[:2] + lines[12:])
    reordered = reordered.replace("=563", "=564").replace("(line=30)", "(line=31)")
    reordered = reordered.replace("@0x7f100012", "@0x7f100099")
    b, b_settings, _ = tree(reordered, {"0x7f100099": "string/app_name"})
    check("another order, other line numbers and another id for the same resource compare the same", a == b)
    check("a different versionCode shows only in the notes", a_settings != b_settings)

    full_name = '"app.buddy.assistant.BuddyApp" (Raw: "app.buddy.assistant.BuddyApp")'
    relative = SELF_TEST_A.replace(full_name, '".BuddyApp"')
    check("a relative class name reads against the package, here app.buddy.code, so it is a difference",
          tree(relative)[0] != a)
    in_full = SELF_TEST_A.replace('"app.buddy.code" (Raw: "app.buddy.code")', '"app.buddy.assistant"')
    check("a relative class name under the Java package compares the same as the full one",
          tree(in_full.replace(full_name, '".BuddyApp"'))[0] == tree(in_full)[0])

    extra = SELF_TEST_A.replace("android.permission.VIBRATE", "android.permission.CAMERA")
    check("a different permission is a difference", tree(extra)[0] != a)
    attr = SELF_TEST_A.replace("exported(0x01010010)=true", "exported(0x01010010)=false")
    check("a different attribute value is a difference", tree(attr)[0] != a)
    other = SELF_TEST_A.replace("@0x7f100012", "@0x7f100013")
    check("a reference to another resource is a difference",
          tree(other, {"0x7f100012": "string/app_name", "0x7f100013": "string/other"})[0] != a)

    act = lines[15:18]
    alias = lines[18:21]
    swapped = "".join(lines[:15] + alias + act + lines[21:])
    check("an alias before its target activity is reported",
          tree(swapped)[2] == ["activity-alias app.buddy.assistant.AssistButtons comes before its target activity "
                               "app.buddy.assistant.AssistActivity"])
    try:
        parse_dump("  E: application (line=1)\n", {})
        check("a dump without <manifest> fails", False)
    except CompareError:
        check("a dump without <manifest> fails", True)
    print("self-test %s" % ("passed" if not failures else "FAILED: %d" % len(failures)))
    return 0 if not failures else 1


def main(argv):
    if argv == ["--self-test"]:
        return self_test()
    pos, phone, classes = [], None, False
    it = iter(argv)
    for a in it:
        if a == "--phone":
            phone = next(it, None)
            if phone is None:
                pos = []
                break
        elif a == "--classes":
            classes = True
        elif a.startswith("-"):
            pos = []
            break
        else:
            pos.append(a)
    if len(pos) != 2:
        print(__doc__.strip(), file=sys.stderr)
        return 2
    app, gradle_apk = pos
    for p in [gradle_apk] + ([phone] if phone else []):
        if not os.path.isfile(p):
            print("manifest_compare: %s: no such file" % p, file=sys.stderr)
            return 2
    try:
        return compare(app, gradle_apk, phone, classes)
    except (CompareError, guard.InputError) as e:
        print("manifest_compare %s: %s" % (app, e), file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
