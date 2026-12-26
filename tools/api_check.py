#!/usr/bin/env python3
"""Finds the calls that the oldest Android an app runs on doesn't have, before a phone or a watch crashes on them.

  api_check.py <app> <apk, dex or folder of dex files>...
  api_check.py --self-test

javac compiles against the newest android.jar and d8 replaces only some of what is missing on an older Android, neither
with a word: Collection.removeIf, java.util.Base64 or Context.getMainExecutor crash when they are reached. This looks up
every class, method and field of the framework (java, javax, android, org, dalvik) that the app's code uses in the SDK's
api-versions.xml, at the app's min-sdk (tools/editions.list). A method counts with what it returns, as the machine looks
for it: ConcurrentHashMap.keySet() on a variable of that type is another method than Map.keySet(), and newer. One that
isn't in the file at all is a problem too, and so is one that a later Android took out again.

tools/api-allow.txt has the exceptions, one a line:
  <class>[.<member>] <class of the app>... # what keeps older ones from it
A class stands for all its members and for itself, a member for all methods or fields of that name, and either only in the
classes named (with their inner classes). A line that no longer allows anything is a problem.

Prints the problems and PASS or FAIL. Exit codes: 0 passed, 1 problems, 2 bad arguments or nothing to read.
"""
import collections
import os
import struct
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile

TOOLS = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, TOOLS)
sys.dont_write_bytecode = True
import editions  # noqa: E402
import guard  # noqa: E402  (its reading of dex files)

ALLOW = os.path.join(TOOLS, "api-allow.txt")


class CheckError(Exception):
    pass


# ------------------------------------------------------------------------------------------------- what the app uses

class Dex(object):
    """The classes a dex defines with what each one uses: types, and members as (class, name and signature)."""

    def __init__(self, data, where):
        if data[:4] != b"dex\n":
            raise CheckError("%s: not a dex file" % where)
        (n_str, o_str, n_type, o_type, n_proto, o_proto, n_field, o_field, n_meth, o_meth, n_cls,
         o_cls) = struct.unpack_from("<12I", data, 56)
        self.data = data
        strings = []
        for (off,) in struct.iter_unpack("<I", data[o_str:o_str + 4 * n_str]):
            _, p = guard.uleb(data, off)
            strings.append(guard.mutf8(data[p:data.index(b"\x00", p)]))
        self.types = [strings[i] for (i,) in struct.iter_unpack("<I", data[o_type:o_type + 4 * n_type])]
        protos = []
        for i in range(n_proto):
            _, ret, params = struct.unpack_from("<III", data, o_proto + 12 * i)
            protos.append("(%s)%s" % ("".join(self.types[t] for t in self.type_list(params)), self.types[ret]))
        fields = [struct.unpack_from("<HHI", data, o_field + 8 * i) for i in range(n_field)]
        self.fields = [(self.types[c], strings[n]) for c, _, n in fields]
        methods = [struct.unpack_from("<HHI", data, o_meth + 8 * i) for i in range(n_meth)]
        self.methods = [(self.types[c], strings[n] + protos[p]) for c, p, n in methods]
        self.classes = {}  # descriptor -> [its super classes and interfaces, its own members, types used, members used]
        for k in range(n_cls):
            cls, _, sup, ifs, _, _, body, _ = struct.unpack_from("<8I", data, o_cls + 32 * k)
            above = ([self.types[sup]] if sup != 0xffffffff else []) + [self.types[t] for t in self.type_list(ifs)]
            own, types, members = set(), set(above), set()
            if body:
                self.read_body(body, own, types, members, where, self.types[cls])
            self.classes[self.types[cls]] = (above, own, types, members)

    def type_list(self, off):
        if not off:
            return []
        (n,) = struct.unpack_from("<I", self.data, off)
        return struct.unpack_from("<%dH" % n, self.data, off + 4)

    def read_body(self, p, own, types, members, where, cls):
        data, counts = self.data, []
        for _ in range(4):
            n, p = guard.uleb(data, p)
            counts.append(n)
        for part, count in enumerate(counts):  # static fields, instance fields, direct and virtual methods
            index = 0
            for _ in range(count):
                diff, p = guard.uleb(data, p)
                _, p = guard.uleb(data, p)
                index += diff
                own.add((self.fields if part < 2 else self.methods)[index][1])
                if part > 1:
                    code, p = guard.uleb(data, p)
                    if code:
                        self.read_code(code, types, members, where, cls)

    def read_code(self, off, types, members, where, cls):
        sets = str_ids, class_ids, meth_ids, field_ids, ref_ids = set(), set(), set(), set(), set()
        guard._dex_code(self.data, off, sets, where, cls)
        types.update(self.types[t] for t in class_ids | ref_ids)
        members.update(self.methods[m] for m in meth_ids)
        members.update(self.fields[f] for f in field_ids)
        # what a catch names: the class is looked for when something is thrown
        (tries,) = struct.unpack_from("<H", self.data, off + 6)
        (units,) = struct.unpack_from("<I", self.data, off + 12)
        if tries:
            p = off + 16 + 2 * (units + (units & 1)) + 8 * tries
            n, p = guard.uleb(self.data, p)
            for _ in range(n):
                size, p = sleb(self.data, p)
                for _ in range(abs(size)):
                    t, p = guard.uleb(self.data, p)
                    _, p = guard.uleb(self.data, p)
                    types.add(self.types[t])
                if size <= 0:
                    _, p = guard.uleb(self.data, p)


def sleb(data, p):
    value = shift = 0
    while True:
        b = data[p]
        p += 1
        value |= (b & 0x7f) << shift
        shift += 7
        if b < 0x80:
            return (value - (1 << shift) if b & 0x40 else value), p


def read(paths):
    """All classes of the inputs, as in Dex.classes."""
    classes = {}
    for path in paths:
        if os.path.isdir(path):
            found = [os.path.join(d, f) for d, _, files in os.walk(path) for f in sorted(files) if f.endswith(".dex")]
        else:
            found = [path]
        for f in found:
            if zipfile.is_zipfile(f):
                with zipfile.ZipFile(f) as z:
                    parts = [(f + "!" + n, z.read(n)) for n in z.namelist() if n.endswith(".dex")]
            else:
                with open(f, "rb") as fh:
                    parts = [(f, fh.read())]
            for where, data in parts:
                classes.update(Dex(data, where).classes)
    if not classes:
        raise CheckError("no code in %s" % " ".join(paths))
    return classes


# --------------------------------------------------------------------------------------------------- what Android has

NEVER = 10 ** 9


class Versions(object):
    """api-versions.xml: from which Android on there is a class or a member of it."""

    def __init__(self, path):
        self.classes = {}  # name -> (since, removed, [(what it extends or implements, since)], {member: (since, removed)})
        for c in ET.parse(path).getroot().iter("class"):
            since, removed = level(c, "since", 1), level(c, "removed", NEVER)
            above = [(e.get("name"), level(e, "since", since)) for e in c if e.tag in ("extends", "implements")]
            members = {e.get("name"): (max(since, level(e, "since", since)), level(e, "removed", removed))
                       for e in c if e.tag in ("method", "field")}
            self.classes[c.get("name")] = (since, removed, above, members)

    def type(self, name):
        """(since, removed), or None for a class that isn't in the file."""
        c = self.classes.get(name)
        return c and c[:2]

    def member(self, cls, name):
        """(since, removed) of a member of a class or of what is above it, the oldest there is; None without one."""
        c = self.classes.get(cls)
        if c is None:
            return None
        found = [c[3][name]] if name in c[3] else []
        for above, since in c[2]:
            m = self.member(above, name)
            if m:
                found.append((max(m[0], since, c[0]), m[1]))
        return joined(found)


def joined(spans):
    """The time a member is there without a gap up to its last Android, or None. One that moved to the class above (as
    Bundle.getString did) was taken out of the first when the other got it, which nobody who calls it notices."""
    if not spans:
        return None
    since, removed = max(spans, key=lambda s: (s[1], -s[0]))
    for start, end in sorted(spans, reverse=True):
        if start < since <= end:
            since = start
    return since, removed


def level(e, name, default):
    v = e.get(name)
    return default if v is None else float(v) if "." in v else int(v)


# --------------------------------------------------------------------------------------------------------- the check

def simple(descriptor):
    """The app's class a problem names, without its inner classes and what d8 made for it: 'WearHome'."""
    return descriptor[1:-1].rsplit("/", 1)[-1].split("$", 1)[0]


def uses(classes):
    """{(framework class, member or None): the app's classes that use it}. What the app itself defines or inherits from its
    own classes doesn't count; what it inherits from the framework does, as "above <the app's class>"."""
    out = collections.defaultdict(set)

    def defined(cls, member):
        """Does a class of the app have the member, or one of its own above it?"""
        above, own = classes[cls][:2]
        return member in own or any(defined(a, member) for a in above if a in classes)

    for cls, (_, _, types, members) in classes.items():
        for t in types:
            t = t.lstrip("[")
            if t.startswith("L") and t not in classes:
                out[t[1:-1], None].add(simple(cls))
        for owner, member in members:
            if owner.startswith("["):  # (only clone(), which every array has)
                continue
            if owner not in classes:
                out[owner[1:-1], member].add(simple(cls))
            elif not defined(owner, member):
                out["above " + owner[1:-1], member].add(simple(cls))
    return out


def look_up(versions, classes, key):
    cls, member = key
    if member is None:
        return versions.type(cls)
    if not cls.startswith("above "):
        return versions.member(cls, member)
    # called on a class of the app: the oldest of what its framework classes have
    found, todo = [], ["L%s;" % cls[6:]]
    while todo:
        for a in classes[todo.pop()][0]:
            if a in classes:
                todo.append(a)
            else:
                m = versions.member(a[1:-1], member)
                if m:
                    found.append(m)
    return joined(found)


def read_allow(path):
    """[(class, member or None, {the app's classes}, 'file:line')]"""
    out = []
    if not os.path.isfile(path):
        return out
    with open(path, encoding="utf-8") as f:
        for n, line in enumerate(f, 1):
            what, _, why = line.partition("#")
            fields = what.split()
            if not fields:
                continue
            where = "%s:%d" % (os.path.basename(path), n)
            if len(fields) < 2 or not why.strip():
                raise CheckError("%s: a class or a member, the app's classes, and after a # what keeps older ones from it" % where)
            cls, _, member = fields[0].replace("/", ".").rpartition(".")
            # (a class's last part begins with a capital letter, a method's or field's not: but a constant may be all capitals)
            if member[:1].isupper() and not (member.isupper() and cls.rpartition(".")[2][:1].isupper()):
                cls, member = cls + "." + member, None
            out.append((cls.replace(".", "/"), member, set(fields[1:]), where))
    return out


def check(classes, versions, oldest, allow):
    """The problems, one line each."""
    problems, used = [], set()
    for (cls, member), users in sorted(uses(classes).items(), key=lambda x: (x[0][0], x[0][1] or "")):
        got = look_up(versions, classes, (cls, member))
        if got and got[0] <= oldest and got[1] == NEVER:
            continue
        name = member and member.split("(")[0]
        left = set(users)
        for a_cls, a_member, a_users, where in allow:
            if a_cls == cls.replace("above ", "") and (a_member is None or a_member == name):
                if left & a_users:
                    used.add(where)
                left -= a_users
        if left:
            what = cls.replace("above ", "").replace("/", ".") + ("." + member if member else "")
            why = ("isn't in api-versions.xml" if not got else "is gone since API %s" % got[1] if got[1] != NEVER
                   else "needs API %s" % got[0])
            problems.append("%s %s: %s" % (what, why, ", ".join(sorted(left))))
    problems += ["%s allows nothing any more: take the line out" % where for _, _, _, where in allow if where not in used]
    return problems


def sdk():
    """android.jar and the api-versions.xml that comes with it."""
    jar = guard.framework()
    if jar.jar is None:
        raise CheckError("no android.jar (SDK_JAR)")
    path = os.path.join(os.path.dirname(jar.path), "data", "api-versions.xml")
    if not os.path.isfile(path):
        raise CheckError("no %s, which is part of the SDK's platform" % path)
    return jar.path, path


def main(argv):
    if argv == ["--self-test"]:
        return self_test()
    if len(argv) < 2 or argv[0].startswith("-"):
        print(__doc__.strip(), file=sys.stderr)
        return 2
    try:
        oldest = editions.min_sdk(os.path.join(TOOLS, "editions.list"), argv[0])
        classes = read(argv[1:])
        problems = check(classes, Versions(sdk()[1]), oldest, read_allow(ALLOW))
    except (CheckError, editions.ListError, guard.InputError, OSError, struct.error, IndexError) as e:
        print("api_check: %s" % e, file=sys.stderr)
        return 2
    for p in problems:
        print("  " + p)
    print("api_check %s: %s (%d classes, API %d and newer)" % (argv[0], "FAIL" if problems else "PASS", len(classes), oldest))
    return 1 if problems else 0


# --------------------------------------------------------------------------------------------------- the self-test

FIXTURE = """
package app.buddy.fixture;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
class Screen extends android.app.Activity {
    void own() { getWindow(); getSystemService(android.app.KeyguardManager.class).isDeviceLocked(); mine(); }
    void mine() { }
}
class Inner extends Screen {
    void newer() { getMainExecutor(); setShowWhenLocked(true); }
    void fine() { mine(); getWindow(); isFinishing(); }
}
class Fine {
    interface Two { default int two() { return 2; } static int one() { return 1; } }
    static class Both implements Two { }
    Runnable r = () -> new Both().two();
    Comparator<String> c = String::compareTo;
    String s = String.join(",", "a", "b") + Math.floorMod(5, 3) + Integer.hashCode(3) + Two.one();
    Set<String> keys(Map<String, String> m) { return m.keySet(); }
    int[] copy(int[] a) { return a.clone(); }
    String moved(android.os.Bundle b) { return b.getString("a", "b") + b.getBoolean("c"); }
    void close() throws Exception { try (java.io.InputStream in = new java.io.FileInputStream("x")) { in.read(); } }
}
class Newer {
    void a(List<String> l, Map<String, String> m) { l.removeIf(x -> x.isEmpty()); m.getOrDefault("a", "b"); }
    String b(byte[] b) { return java.util.Base64.getEncoder().encodeToString(b); }
    Object c(ConcurrentHashMap<String, String> m) { return m.keySet(); }
    int d() { return android.graphics.Insets.NONE.top; }
    void e() { try { own(); } catch (android.app.RecoverableSecurityException e) { e.getUserAction(); } }
    void own() { }
    boolean f(Object o) { return o instanceof java.time.Instant; }
}
class Guarded {
    void buzz(android.os.Vibrator v) {
        if (android.os.Build.VERSION.SDK_INT >= 26) v.vibrate(android.os.VibrationEffect.createOneShot(1, 2)); else v.vibrate(1);
    }
}
"""
WANT = {  # what a problem has to begin with, and its class
    "java.util.List.removeIf(Ljava/util/function/Predicate;)Z needs API 24": "Newer",
    "java.util.Map.getOrDefault(": "Newer",
    "java.util.Base64.getEncoder()": "Newer",
    "java.util.Base64$Encoder.encodeToString([B)": "Newer",
    "java.util.concurrent.ConcurrentHashMap.keySet()Ljava/util/concurrent/ConcurrentHashMap$KeySetView;": "Newer",
    "android.graphics.Insets.": "Newer",
    "android.app.RecoverableSecurityException needs API 29": "Newer",
    "android.app.RecoverableSecurityException.getUserAction()Landroid/app/RemoteAction; needs API 29": "Newer",
    "java.time.Instant needs API 26": "Newer",
    "app.buddy.fixture.Inner.getMainExecutor()Ljava/util/concurrent/Executor; needs API 28": "Inner",
    "app.buddy.fixture.Inner.setShowWhenLocked(Z)V needs API 27": "Inner",
    "android.os.VibrationEffect.createOneShot(JI)Landroid/os/VibrationEffect; needs API 26": "Guarded",
    "android.os.Vibrator.vibrate(Landroid/os/VibrationEffect;)V needs API 26": "Guarded",
}


def self_test():
    """A small app with calls that Android 6 has, that it doesn't, and that are guarded."""
    failures = []
    jar, xml = sdk()
    versions = Versions(xml)
    with tempfile.TemporaryDirectory(prefix="api-test-") as work:
        src = os.path.join(work, "Fixture.java")
        with open(src, "w", encoding="utf-8") as f:
            f.write(FIXTURE)
        subprocess.run([guard.find_tool("javac"), "--release", "8", "-nowarn", "-Xlint:none", "-classpath", jar, "-d", work, src],
                       check=True, capture_output=True)
        found = [os.path.join(d, f) for d, _, files in os.walk(work) for f in files if f.endswith(".class")]
        subprocess.run([guard.find_tool("d8"), "--release", "--min-api", "23", "--lib", jar, "--output", work] + found, check=True,
                       capture_output=True)
        classes = read([work])
        problems = check(classes, versions, 23, [])
        for want, user in WANT.items():
            hits = [p for p in problems if p.startswith(want)]
            if not hits or not all(h.endswith(": " + user) for h in hits):
                failures.append("no problem %s... in %s" % (want, user))
        for p in problems:
            if p.rsplit(": ", 1)[1] not in ("Newer", "Inner", "Guarded"):
                failures.append("no problem at all: " + p)
        allow = os.path.join(work, "allow.txt")
        with open(allow, "w", encoding="utf-8") as f:
            f.write("# the guarded ones\nandroid.os.VibrationEffect Guarded # SDK_INT\nandroid.os.Vibrator.vibrate Guarded # SDK_INT\n"
                    "java.util.Base64 Guarded # not where it is used\n")
        got = check(classes, versions, 23, read_allow(allow))
        if any(p.endswith(": Guarded") for p in got):
            failures.append("allowed, and still a problem: %s" % got)
        if not any(p.startswith("java.util.Base64 ") or p.startswith("java.util.Base64.") for p in got):
            failures.append("allowed in another class than the one that uses it")
        if [p for p in got if "allows nothing" in p] != ["allow.txt:4 allows nothing any more: take the line out"]:
            failures.append("a line for nothing isn't noticed: %s" % got)
        # (Android 10 and later do have that keySet(), but the file doesn't say so)
        if [p for p in check(classes, versions, 36, []) if "KeySetView" not in p]:
            failures.append("problems on the newest Android: %s" % check(classes, versions, 36, []))
    for f in failures:
        print("FAIL " + f)
    print("api_check self-test: %s" % ("PASS" if not failures else "FAIL (%d)" % len(failures)))
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
