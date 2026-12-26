#!/usr/bin/env python3
"""Checks an app's strings against its res folders, as tools/editions.list puts them together:

  strings_check.py <app>|all      apps: github, fdroid, play, mcp, watch, watch-play
  strings_check.py play|watch|watch-play --wording

- Every R.string, R.plurals and R.array the app's Java names, and every name it looks up with a literal
  getIdentifier("name", "string", ...), has a default (values/) in one of the app's res folders. javac only proves
  the name exists somewhere, and a string with no default crashes in every language that lacks it.
- Every resource that has a translation in some values-<language> folder also has a default.
- Every string, plurals and array in a res-overlay folder (Buddy Code's rewordings) is in that folder's values/ and in
  each values-<language> folder of app/src/main/res; one marked translatable="false" needs only the languages where
  a base folder has it. Otherwise the base's translation wins for people who use the phone in that language.
- Each base res folder (app/src/main/res and the folders strings move into) holds each translatable string in all the
  languages, which are the values-<language> folders of app/src/main/res: one that is missing would show in English.
  No two base folders define the same resource in the same values folder.

With --wording it also reads what Buddy Code says: the English text it ends up with, its own wording first, of every
string its Java, manifest and res name, and of the tools' names, which are looked up by name. None may name a part only
the full Buddy has, or say that Buddy does what only its accessibility service can (WORDS). EXCEPTIONS lists the
strings that do and never show in Buddy Code, each with what keeps it off its screens; one that is no longer needed is
a problem too. The watch app goes with either Buddy and can't know which one it is talking to, so none of its texts may
say those words either.

Prints the problems and PASS or FAIL per app; exits 1 when any app fails, 2 on bad arguments.
"""
import os
import re
import sys
import xml.etree.ElementTree as ET

TOOLS = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(TOOLS)
sys.path.insert(0, TOOLS)
import editions  # noqa: E402  (tools/editions.py, next to this file)

MAIN_RES = "app/src/main/res"
# the resource types R.string, R.plurals and R.array name, by XML element
TYPES = {"string": "string", "plurals": "plurals", "string-array": "array", "integer-array": "array",
         "array": "array"}
LANGUAGE_DIR = re.compile(r"values(-[a-z]{2,3}(-r[A-Z]{2})?|-b\+[\w+]+)?$")

# What Buddy Code may not say (--wording), in any case: it has none of these parts, and without the accessibility
# service it can't come to the front or read a code off the browser's page by itself.
WORDS = ("bubble", "accessibility", "phone control", "background mode", "hidden screen", "comes back by itself",
         "picks up the code", "restricted settings")
# Strings with one of those words that Buddy Code's code names all the same: what keeps each off its screens, or the
# stage of the editions' plan that takes it out.
EXCEPTIONS = {
    "chat_keep_awake_bg_info": "ChatActivity, WebSettings: only where a hidden screen was seen to sleep with the phone's "
                               "own (Prefs.backgroundSharedPower), which only the full Buddy's helper finds out",
    "onphone_free_needs_helper": "OnPhonePanel: the Free memory row is only in the full Buddy (Edition.FULL)",
    "parakeet_low_memory": "SetupActivity: Parakeet's row is only where Buddy may download engines "
                           "(Edition.DOWNLOADED_NATIVE)",
    "perms_modes_intro": "AppPermissionsActivity, WebSettings: only in an app that reaches the screen itself "
                         "(Edition.localScreen)",
    "rules_access_restricted": "RulesActivity: in Buddy Code only when Google Play didn't install it, and then "
                               "the words are Android's own",
    "settings_bubble": "SetupActivity.pages: the page is taken out where Edition.full() is null",
    "settings_bubble_sub": "SetupActivity.pages: the page is taken out where Edition.full() is null",
    "schedule_wifi_named_note": "ChatActivity, the web page: only where a schedule can wait for a named network "
                                "(Events.NAMED_WIFI), which is off in Buddy Code",
    "setup_agents_tap_info": "WebDevices.LABELS: the web page shows it only in its preview, with T.caps.phoneControl",
    "setup_step_try_body": "SetupActivity.setupSection: only with phone control",
    "setup_step_try_done": "SetupActivity.setupSection: only with phone control",
    "team_q_apps_no_background": "WebDevices.LABELS: the web page's team sheet asks about apps only with "
                                 "T.caps.background",
    "web_screens_info": "OtherDevicesActivity: the switch is there only where Edition.full() isn't null",
}
# Strings looked up by a name that is put together (ToolsActivity, WebSettings): the tools and their groups.
BY_NAME = re.compile(r"tool_\w+$|tools_group_\w+$")


def read_res(path):
    """{(type, name): {values folder: translatable}} for the string resources of one res folder."""
    out = {}
    if not os.path.isdir(path):
        return out
    for d in sorted(os.listdir(path)):
        if not LANGUAGE_DIR.match(d):
            continue
        for f in sorted(os.listdir(os.path.join(path, d))):
            if not f.endswith(".xml"):
                continue
            try:
                root = ET.parse(os.path.join(path, d, f)).getroot()
            except ET.ParseError as e:
                raise SystemExit("%s: %s" % (os.path.join(path, d, f), e))
            for e in root:
                kind = TYPES.get(e.tag)
                if e.tag == "item" and e.get("type") in ("string", "plurals", "array"):
                    kind = e.get("type")
                if kind and e.get("name"):
                    out.setdefault((kind, e.get("name")), {})[d] = e.get("translatable") != "false"
    return out


def strip_comments(src, literals=True):
    """Java source without its comments, and without the text of its string and char literals unless literals is
    true; line numbers stay the same."""
    out, i, n = [], 0, len(src)
    while i < n:
        c = src[i]
        if c in "\"'":
            j = i + 1
            while j < n and src[j] != c and src[j] != "\n":
                j += 2 if src[j] == "\\" else 1
            out.append(src[i:j + 1] if literals else c + c)
            i = j + 1
        elif src.startswith("//", i):
            j = src.find("\n", i)
            i = n if j < 0 else j
        elif src.startswith("/*", i):
            j = src.find("*/", i + 2)
            out.append("\n" * src.count("\n", i, n if j < 0 else j))  # keeps the line numbers
            i = n if j < 0 else j + 2
        else:
            out.append(c)
            i += 1
    return "".join(out)


# the app's R (not android.R, the framework's own strings)
USE = re.compile(r"(?<!android\.)(?<![\w$])R\s*\.\s*(string|plurals|array)\s*\.\s*(\w+)")
LOOKUP = re.compile(r"getIdentifier\(\s*\"(\w+)\"\s*,\s*\"(string|plurals|array)\"")


def uses(dirs):
    """{(type, name): first 'file:line' that uses it} in the Java files under dirs."""
    out = {}
    for d in dirs:
        for dirpath, dirnames, files in os.walk(os.path.join(ROOT, d)):
            dirnames.sort()
            for f in sorted(files):
                if not f.endswith(".java"):
                    continue
                p = os.path.join(dirpath, f)
                with open(p, encoding="utf-8", errors="replace") as fh:
                    text = fh.read()
                # R names outside literals; the names getIdentifier looks up are literals
                for rx, src in ((USE, strip_comments(text, literals=False)), (LOOKUP, strip_comments(text))):
                    for m in rx.finditer(src):
                        key = (m.group(1), m.group(2)) if rx is USE else (m.group(2), m.group(1))
                        out.setdefault(key, "%s:%d" % (os.path.relpath(p, ROOT), src.count("\n", 0, m.start()) + 1))
    return out


def check(app, entries):
    problems = []
    java = [p for k, p, apps, _ in entries if k == "java" and app in apps and os.path.isdir(os.path.join(ROOT, p))]
    base = [p for k, p, apps, _ in entries if k == "res" and app in apps and os.path.isdir(os.path.join(ROOT, p))]
    overlays = [p for k, p, apps, _ in entries
                if k == "res-overlay" and app in apps and os.path.isdir(os.path.join(ROOT, p))]
    languages = sorted(d for d in os.listdir(os.path.join(ROOT, MAIN_RES)) if LANGUAGE_DIR.match(d))
    res = {p: read_res(os.path.join(ROOT, p)) for p in base + overlays}

    defaults, anywhere = set(), {}
    for p in base + overlays:
        for key, dirs in res[p].items():
            if "values" in dirs:
                defaults.add(key)
            anywhere.setdefault(key, p)

    used = uses(java)
    for key in sorted(used):
        if key not in defaults:
            where = " (only in %s, without values/)" % anywhere[key] if key in anywhere else ""
            problems.append("%s: R.%s.%s has no default%s" % (used[key], key[0], key[1], where))
    for key in sorted(set(anywhere) - defaults):
        if key not in used:
            problems.append("%s/%s: translated in %s but has no default" % (key[0], key[1], anywhere[key]))

    seen = {}
    for p in base:
        for key, dirs in sorted(res[p].items()):
            for d in dirs:
                if (key, d) in seen:
                    problems.append("%s/%s in %s/%s and %s/%s" % (key[0], key[1], seen[key, d], d, p, d))
                seen[key, d] = p
        for key, dirs in sorted(res[p].items()):
            if dirs.get("values"):
                missing = [d for d in languages if d not in dirs]
                if missing:
                    problems.append("%s: %s/%s is missing in %s" % (p, key[0], key[1], ", ".join(missing)))

    for p in overlays:
        for key, dirs in sorted(res[p].items()):
            if "values" not in dirs:
                problems.append("%s: %s/%s has no default" % (p, key[0], key[1]))
                continue
            if dirs["values"]:
                need = languages
            else:
                need = sorted({"values"} | {d for b in base for d in res[b].get(key, {})})
            missing = [d for d in need if d not in dirs]
            if missing:
                problems.append("%s: %s/%s is missing in %s (the base's text would show there)" % (
                    p, key[0], key[1], ", ".join(missing)))

    summary = "%d names used, %d defaults in %s" % (len(used), len(defaults), ", ".join(base + overlays))
    return problems, summary


def read_texts(path):
    """{(type, name): text} of the default (values/) string resources of one res folder; a plural's or an array's items
    are joined."""
    out = {}
    folder = os.path.join(path, "values")
    for f in sorted(os.listdir(folder)) if os.path.isdir(folder) else ():
        if not f.endswith(".xml"):
            continue
        for e in ET.parse(os.path.join(folder, f)).getroot():
            if TYPES.get(e.tag) and e.get("name"):
                items = [e] if e.tag == "string" else list(e)
                out[TYPES[e.tag], e.get("name")] = " | ".join("".join(i.itertext()).strip() for i in items)
    return out


REFERENCE = re.compile(r"@(?:\+)?(string|plurals|array)/(\w+)")


def xml_uses(app, entries):
    """{(type, name): file} of the strings the app's manifests and its res files name. A file in a res-overlay folder
    replaces the base's of the same path, so what only the replaced one names doesn't count."""
    files = {}
    for kinds in (("manifest", "manifest-add", "res"), ("res-overlay",)):
        for kind, path, apps, _ in entries:
            top = os.path.join(ROOT, path)
            if kind not in kinds or app not in apps:
                continue
            if os.path.isfile(top):
                files[path] = top
            for dirpath, _, names in os.walk(top):
                for f in names:
                    if f.endswith(".xml") and not os.path.basename(dirpath).startswith("values"):
                        files[os.path.relpath(os.path.join(dirpath, f), top)] = os.path.join(dirpath, f)
    out = {}
    for key in sorted(files):
        with open(files[key], encoding="utf-8") as fh:
            for m in REFERENCE.finditer(re.sub(r"<!--.*?-->", "", fh.read(), flags=re.S)):
                out.setdefault(m.groups(), os.path.relpath(files[key], ROOT))
    return out


def check_wording(app, entries):
    """What the app's texts may not say (see the top of this file)."""
    texts = {}
    for kind in ("res", "res-overlay"):
        for k, p, apps, _ in entries:
            if k == kind and app in apps:
                texts.update(read_texts(os.path.join(ROOT, p)))
    named = uses([p for k, p, apps, _ in entries if k == "java" and app in apps and os.path.isdir(os.path.join(ROOT, p))])
    for key, where in xml_uses(app, entries).items():
        named.setdefault(key, where)
    for key in texts:
        if app.startswith("watch"):
            named.setdefault(key, "the watch app's own")
        elif BY_NAME.match(key[1]):
            named.setdefault(key, "looked up by its name")
    problems, excused, exceptions = [], set(), EXCEPTIONS if app == "play" else {}
    for key in sorted(named):
        text = texts.get(key, "")
        said = [w for w in WORDS if w in text.lower()]
        if said and key[1] in exceptions:
            excused.add(key[1])
        elif said:
            problems.append("%s/%s says %s (%s): %s" % (
                key[0], key[1], ", ".join("'%s'" % w for w in said), named[key], text))
    for name in sorted(set(exceptions) - excused):
        problems.append("%s is in EXCEPTIONS, but no text of the app needs it: take it out" % name)
    return problems, "wording of %d texts, %d exceptions" % (sum(k in texts for k in named), len(excused))


def main(argv):
    try:
        ids, _, entries = editions.parse(os.path.join(TOOLS, "editions.list"))
    except (OSError, editions.ListError) as e:
        print(e, file=sys.stderr)
        return 2
    wording = "--wording" in argv
    argv = [a for a in argv if a != "--wording"]
    if len(argv) != 1 or (argv[0] != "all" and argv[0] not in ids) or wording and argv[0] not in ("play", "watch", "watch-play"):
        print(__doc__.strip(), file=sys.stderr)
        return 2
    failed = 0
    for app in (list(ids) if argv[0] == "all" else argv):
        problems, summary = check(app, entries)
        if wording:
            more, about = check_wording(app, entries)
            problems += more
            summary += "; " + about
        for p in problems:
            print("  " + p)
        print("strings_check %s: %s (%s)" % (app, "FAIL" if problems else "PASS", summary))
        failed |= bool(problems)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
