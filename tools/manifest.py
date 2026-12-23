#!/usr/bin/env python3
"""Builds an app's AndroidManifest.xml for aapt2 on the phone, the way Gradle's merger does for these manifests.

  manifest.py --namespace <java package> --app-id <application id> -o <out> <manifest> [<manifest-add>...]
  manifest.py --self-test

It adds the uses-permission, queries and application entries of each manifest-add file to the base manifest, and
fails on an entry that is already there. Entries are only ever added: a tools:node or similar merge instruction
fails, because this script can't apply it the way Gradle would. Then it replaces ${applicationId}, writes every
component's class name (and an alias's targetActivity) in full against the namespace, sets package= to the
application id and drops the tools: attributes. Names have to be written in full: Android resolves a relative name
against the application id, which isn't the Java package in Buddy Code and Buddy MCP.
"""
import argparse
import io
import os
import sys
import tempfile
import xml.etree.ElementTree as ET

ANDROID = "http://schemas.android.com/apk/res/android"
TOOLS = "http://schemas.android.com/tools"
NAME = "{%s}name" % ANDROID

# Gradle's merger applies these; adding entries is the only merge this script does.
MERGE_RULES = ("node", "remove", "replace", "merge", "selector", "strict", "overrideLibrary")
# where android:name (and the other attributes listed) is a class
CLASS_ATTRS = {
    "application": ("name", "backupAgent", "manageSpaceActivity"),
    "activity": ("name", "parentActivityName"),
    "activity-alias": ("name", "targetActivity", "parentActivityName"),
    "service": ("name",),
    "receiver": ("name",),
    "provider": ("name",),
    "instrumentation": ("name",),
}
# top-level elements a manifest-add file may hold
TOP_LEVEL = ("uses-permission", "uses-permission-sdk-23", "uses-feature", "permission", "queries", "application")
ET.register_namespace("android", ANDROID)


class ManifestError(Exception):
    pass


def read(path):
    parser = ET.XMLParser(target=ET.TreeBuilder(insert_comments=True))
    try:
        root = ET.parse(path, parser).getroot()
    except ET.ParseError as e:
        raise ManifestError("%s: %s" % (path, e))
    if root.tag != "manifest":
        raise ManifestError("%s: the root element is <%s>, not <manifest>" % (path, root.tag))
    for el in root.iter():
        if not isinstance(el.tag, str):
            continue
        for a in el.attrib:
            if a.startswith("{%s}" % TOOLS) and a[len(TOOLS) + 2:] in MERGE_RULES:
                raise ManifestError("%s: <%s tools:%s> is a merge rule; manifests here only add entries"
                                    % (path, el.tag, a[len(TOOLS) + 2:]))
    return root


def qualify(value, namespace):
    if value.startswith("."):
        return namespace + value
    if "." not in value:
        return namespace + "." + value
    return value


def key(el):
    """What makes two entries the same: the tag and android:name, or for a nameless entry (a queries intent) its
    whole content."""
    if NAME in el.attrib:
        return el.tag, el.attrib[NAME]
    return el.tag, ET.tostring(strip_space(el), encoding="unicode")


def strip_space(el):
    copy = ET.fromstring(ET.tostring(el))
    for e in copy.iter():
        e.text = e.text.strip() if e.text else None
        e.tail = None
    return copy


def children(el):
    return [c for c in el if isinstance(c.tag, str)]


def fix_names(root, namespace):
    for el in root.iter():
        for local in CLASS_ATTRS.get(el.tag, ()) if isinstance(el.tag, str) else ():
            a = "{%s}%s" % (ANDROID, local)
            if a in el.attrib:
                el.attrib[a] = qualify(el.attrib[a], namespace)


def check_unique(root, where):
    seen = set()
    for parent in [root] + [e for e in children(root) if e.tag in ("queries", "application")]:
        for el in children(parent):
            k = (parent.tag,) + key(el)
            if k in seen:
                raise ManifestError("%s: <%s> %s is declared twice" % (where, el.tag, el.attrib.get(NAME, "entry")))
            seen.add(k)


def insert_after_last(root, tag_group, el):
    """Puts el after the last top-level element of the same group, or first when there is none."""
    kids = list(root)
    at = 0
    for i, k in enumerate(kids):
        if isinstance(k.tag, str) and k.tag in tag_group:
            at = i + 1
    root.insert(at, el)


PERMISSIONS = ("uses-permission", "uses-permission-sdk-23", "uses-feature", "permission")


def merge(base, add, add_path):
    if any(not a.startswith("{%s}" % TOOLS) for a in add.attrib):
        raise ManifestError("%s: <manifest> attributes belong in the base manifest" % add_path)
    for el in children(add):
        if el.tag not in TOP_LEVEL:
            raise ManifestError("%s: <%s> can't be added (only %s)" % (add_path, el.tag, ", ".join(TOP_LEVEL)))
        if el.tag in PERMISSIONS:
            insert_after_last(base, PERMISSIONS, el)
            continue
        if el.tag == "application" and any(not a.startswith("{%s}" % TOOLS) for a in el.attrib):
            raise ManifestError("%s: <application> attributes belong in the base manifest" % add_path)
        target = base.find(el.tag)
        if target is None:
            target = ET.Element(el.tag)
            if el.tag == "queries":
                insert_after_last(base, PERMISSIONS, target)
            else:
                base.append(target)
        for c in children(el):
            target.append(c)


def replace_placeholders(root, app_id):
    for el in root.iter():
        if not isinstance(el.tag, str):
            continue
        for a, v in el.attrib.items():
            if "${applicationId}" in v:
                el.attrib[a] = v.replace("${applicationId}", app_id)
        if el.text and "${applicationId}" in el.text:
            el.text = el.text.replace("${applicationId}", app_id)
    for el in root.iter():
        if not isinstance(el.tag, str):
            continue
        for a, v in el.attrib.items():
            if "${" in v:
                raise ManifestError("<%s %s=\"%s\">: unknown placeholder" % (el.tag, a, v))


def strip_tools(root):
    for el in root.iter():
        if isinstance(el.tag, str):
            for a in [a for a in el.attrib if a.startswith("{%s}" % TOOLS)]:
                del el.attrib[a]


def build(namespace, app_id, base_path, add_paths):
    base = read(base_path)
    fix_names(base, namespace)
    check_unique(base, base_path)
    for p in add_paths:
        add = read(p)
        fix_names(add, namespace)
        merge(base, add, p)
        check_unique(base, "%s + %s" % (base_path, p))
    replace_placeholders(base, app_id)
    strip_tools(base)
    base.attrib["package"] = app_id
    out = io.StringIO()
    ET.ElementTree(base).write(out, encoding="unicode", xml_declaration=False)
    return '<?xml version="1.0" encoding="utf-8"?>\n' + out.getvalue() + "\n"


SELF_TEST_BASE = """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:tools="http://schemas.android.com/tools">
    <uses-permission android:name="android.permission.INTERNET" />
    <queries>
        <intent><action android:name="android.intent.action.MAIN" /></intent>
    </queries>
    <application android:name=".App" android:label="x" tools:ignore="Something">
        <activity android:name=".AssistActivity" android:exported="true" />
        <activity-alias android:name=".AssistButtons" android:targetActivity=".AssistActivity" />
        <activity android:name="Plain" />
        <provider android:name=".FilesProvider" android:authorities="${applicationId}.files" />
        <meta-data android:name="some.key" android:value="kept" />
    </application>
</manifest>
"""
SELF_TEST_ADD = """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-permission android:name="android.permission.CAMERA" />
    <queries>
        <intent><action android:name="android.intent.action.VIEW" /></intent>
    </queries>
    <application>
        <service android:name=".Extra" />
    </application>
</manifest>
"""


def self_test():
    failures = []

    def check(what, ok):
        print("%s %s" % ("ok  " if ok else "FAIL", what))
        if not ok:
            failures.append(what)

    with tempfile.TemporaryDirectory() as d:
        def file(name, text):
            p = os.path.join(d, name)
            with open(p, "w", encoding="utf-8") as f:
                f.write(text)
            return p

        base = file("base.xml", SELF_TEST_BASE)
        add = file("add.xml", SELF_TEST_ADD)
        out = build("app.buddy.assistant", "app.buddy.code", base, [add])
        root = ET.fromstring(out)
        app = root.find("application")
        names = [c.get(NAME) for c in children(app)]
        alias = app.find("activity-alias")
        check("package= is the application id", root.get("package") == "app.buddy.code")
        check("activity-alias targetActivity is written in full",
              alias.get("{%s}targetActivity" % ANDROID) == "app.buddy.assistant.AssistActivity")
        check("relative and bare class names are written in full",
              names[:3] == ["app.buddy.assistant.AssistActivity", "app.buddy.assistant.AssistButtons",
                            "app.buddy.assistant.Plain"] and app.get(NAME) == "app.buddy.assistant.App")
        check("meta-data names stay as they are", "some.key" in names)
        check("${applicationId} is replaced",
              app.find("provider").get("{%s}authorities" % ANDROID) == "app.buddy.code.files")
        check("tools: attributes and the tools namespace are gone", TOOLS not in out)
        check("the added uses-permission follows the base's",
              [c.get(NAME) for c in root.findall("uses-permission")]
              == ["android.permission.INTERNET", "android.permission.CAMERA"]
              and children(root)[1].tag == "uses-permission")
        check("the added queries intent joins the base's queries",
              len(root.findall("queries")) == 1 and len(root.find("queries")) == 2)
        check("the added service comes last in the application", names[-1] == "app.buddy.assistant.Extra")

        def fails(what, adds, base_text=SELF_TEST_BASE):
            try:
                build("app.buddy.assistant", "app.buddy.code", file("b.xml", base_text), adds)
            except ManifestError as e:
                check(what + " (" + str(e).split(": ", 1)[-1] + ")", True)
                return
            check(what, False)

        fails("an activity declared twice fails",
              [file("dup.xml", SELF_TEST_ADD.replace(".Extra", "app.buddy.assistant.Plain")
                    .replace("<service", "<activity"))])
        fails("a uses-permission declared twice fails",
              [file("dup2.xml", SELF_TEST_ADD.replace("CAMERA", "INTERNET"))])
        fails("a queries intent declared twice fails",
              [file("dup3.xml", SELF_TEST_ADD.replace("VIEW", "MAIN"))])
        fails("a tools:node merge rule fails",
              [file("rm.xml", SELF_TEST_ADD.replace('<uses-permission android:name="android.permission.CAMERA" />',
                                                    '<uses-permission xmlns:tools="http://schemas.android.com/tools" '
                                                    'android:name="android.permission.INTERNET" tools:node="remove" />'))])
        fails("application attributes in an addition fail",
              [file("attr.xml", SELF_TEST_ADD.replace("<application>", '<application android:label="y">'))])
        fails("an unknown placeholder fails", [], SELF_TEST_BASE.replace("${applicationId}", "${other}"))

        empty = file("empty.xml", '<manifest xmlns:android="http://schemas.android.com/apk/res/android" />\n')
        plain = build("app.buddy.assistant", "app.buddy.assistant", base, [empty])
        again = build("app.buddy.assistant", "app.buddy.assistant", base, [])
        check("an empty addition changes nothing", plain == again)
    print("self-test %s" % ("passed" if not failures else "FAILED: %d" % len(failures)))
    return 0 if not failures else 1


def main(argv):
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--self-test", action="store_true")
    p.add_argument("--namespace")
    p.add_argument("--app-id")
    p.add_argument("-o", dest="out")
    p.add_argument("manifests", nargs="*")
    a = p.parse_args(argv)
    if a.self_test:
        return self_test()
    if not (a.namespace and a.app_id and a.out and a.manifests):
        p.error("--namespace, --app-id, -o and a base manifest are needed")
    try:
        text = build(a.namespace, a.app_id, a.manifests[0], a.manifests[1:])
    except (OSError, ManifestError) as e:
        print("manifest.py: %s" % e, file=sys.stderr)
        return 1
    with open(a.out, "w", encoding="utf-8") as f:
        f.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
