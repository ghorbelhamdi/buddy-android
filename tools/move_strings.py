#!/usr/bin/env python3
"""Shows which code uses each string, and renames, deletes or moves strings in all their languages at once:

  move_strings.py --report <app> [--summary]   every string, plurals and array in the app's res folders, with the
                                               folders whose code uses it, then the screen strings the app's own
                                               folders use (none may be left in play) and the strings nothing uses
  move_strings.py --rename <Old>=<New>... [--comment <New>=<text>...] [--dry-run]
                                               adds New right after Old in every values folder that has Old, with
                                               Old's text in that language (in values/ under its own comment when
                                               --comment gives one), then drops Old if no code uses it any more
  move_strings.py --delete <name>... [--dry-run]
                                               deletes strings no code uses from every values folder
  move_strings.py --move [--dry-run]           moves every string of app/src/main/res that only the code of
                                               app/src/full and app/src/screen uses into
                                               app/src/full/res/<values folder>/strings_full.xml, in every language,
                                               in the same order and with its comments
  move_strings.py --move-screen [--dry-run]    moves every string of app/src/full/res that app/src/screen's code uses,
                                               whether or not app/src/full's does too, into
                                               app/src/screen/res/<values folder>/strings_screen.xml in the same way:
                                               Buddy MCP compiles app/src/screen without app/src/full. A new string
                                               in app/src/main/res takes both moves, --move first
  move_strings.py --full-tools                 the tools only the full Buddy's providers declare, one per line
  move_strings.py --self-test

A use counts for the folder of the file it is in: app/src/<name> is <name> (main, full, screen, play, pair, ...), mcp-app is
mcp-app and third_party/jlatexmath is jlatexmath. Every folder tools/editions.list names is read:
- Java: R.string, R.plurals and R.array (the app's R, not android.R); getIdentifier with a literal name; and a method
  of the same file that hands its first parameter to getIdentifier for this app's package (ToolsActivity.str,
  WebSettings.res) called with a literal name, or with a literal prefix ("storage_" + key), which counts for every
  name that starts with it.
- res and manifests: @string/, @plurals/ and @array/. res/xml/accessibility_config.xml counts as full's wherever it
  is: only the full Buddy's manifest names it.
- The web page: the phone sends it the words of WebDevices.LABELS (main) and FullFeatures.webLabels (full), so a word
  counts for the folder of the Java that sends it, through the Java rule. index.html has its own English only for a
  page opened without the phone, and counts for nothing.
- tool_<name> and tool_<name>_info: for the folder of the provider whose schema declares <name> (tool("<name>", ...)
  in Tools, PhoneTools, BrowserTools, SideloadTools or ScreenTools), not for the screens that look every tool's
  strings up by name (tool_ + name); with no provider, the lookups count.

A screen string, which Buddy Code's code may not use: one tools/guard.py's resource rule names (ui_a11y_*,
service_description, bubble_*, background_*, update_*, debug_lock_*, takeover_*, phone_control*), a tool_ string of
a tool only the full Buddy's providers declare, or one whose English text, as the app has it (its overlay's first),
says 'accessibility service'.

Comments: the comment on the line right above a string is its own and goes with it. When a string that stays then
comes right under that comment (the strings between it and the comment go too, and no blank line or comment of its
own is between), the comment is that string's as well: it stays, and a move takes a copy. Comments with '=====' head
a section and stay; a move writes each moved string's section header into the new file once.

Exit codes: 0 done, 1 refused or a self-test failed (nothing written), 2 bad arguments.
"""
import os
import re
import shutil
import sys
import tempfile
import xml.etree.ElementTree as ET

TOOLS = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, TOOLS)
import editions  # noqa: E402  (tools/editions.py, next to this file)
import guard  # noqa: E402  (its resource rule names the screen strings)
from strings_check import LANGUAGE_DIR, TYPES  # noqa: E402

MAIN_RES = "app/src/main/res"
FULL_RES = "app/src/full/res"
SCREEN_RES = "app/src/screen/res"
FULL_FILE = "strings_full.xml"
SCREEN_FILE = "strings_screen.xml"
PROVIDERS = ("Tools", "PhoneTools", "BrowserTools", "SideloadTools", "ScreenTools")
FULL_PROVIDERS = ("SideloadTools", "ScreenTools")
ACCESS_CONFIG = "xml/accessibility_config.xml"
TOOL_STRING = re.compile(r"tool_(.+?)(_info)?$")
SECTION = "====="
KINDS = ("string", "plurals", "string-array", "integer-array", "array", "item")
STARTS_ELEMENT = re.compile(r"[ \t]*<(?:%s)\b[^>]*\bname=" % "|".join(KINDS))


class Refused(Exception):
    pass


def folder_of(rel):
    """The folder a file of the checkout counts for."""
    parts = rel.replace(os.sep, "/").split("/")
    if len(parts) > 3 and parts[:2] == ["app", "src"]:
        return "full" if "/".join(parts[3:]) == "res/" + ACCESS_CONFIG else parts[2]
    if parts[0] == "mcp-app":
        return "mcp-app"
    if parts[0] == "third_party" and len(parts) > 1:
        return parts[1]
    return "/".join(parts[:2])


# ------------------------------------------------------------------------------------------------------------ Java

def mask(src):
    """(code, kept): the source without comments, with the same length and lines. kept has the string and char
    literals as they are; code has blanks inside them, so a brace or a name in a literal doesn't count as code."""
    code, kept, i, n = [], [], 0, len(src)
    blank = lambda s: re.sub(r"[^\n]", " ", s)
    while i < n:
        c = src[i]
        if c in "\"'":
            j = i + 1
            while j < n and src[j] != c and src[j] != "\n":
                j += 2 if src[j] == "\\" else 1
            lit = src[i:j + 1]
            kept.append(lit)
            code.append(c + blank(lit[1:-1]) + (lit[-1] if len(lit) > 1 else ""))
            i = j + 1
        elif src.startswith("//", i) or src.startswith("/*", i):
            j = src.find("\n", i) if src[i + 1] == "/" else src.find("*/", i + 2)
            j = n if j < 0 else (j if src[i + 1] == "/" else j + 2)
            kept.append(blank(src[i:j]))
            code.append(blank(src[i:j]))
            i = j
        else:
            kept.append(c)
            code.append(c)
            i += 1
    return "".join(code), "".join(kept)


R_USE = re.compile(r"(?<!android\.)(?<![\w$])R\s*\.\s*(string|plurals|array)\s*\.\s*(\w+)")
METHOD = re.compile(r"\b(\w+)\s*\(\s*(?:final\s+)?String\s+(\w+)\b[^)]*\)\s*(?:throws\s+[\w.,\s]+)?\{")


def block(code, open_at):
    """The end of the brace block that opens at open_at."""
    depth = 0
    for i in range(open_at, len(code)):
        if code[i] == "{":
            depth += 1
        elif code[i] == "}":
            depth -= 1
            if depth == 0:
                return i + 1
    return len(code)


def calls(rx, code, kept, start=0, end=None):
    """The matches of rx in kept (the source with its literals) that start in code, not inside a literal."""
    return [m for m in rx.finditer(kept, start, len(kept) if end is None else end) if code[m.start()] != " "]


def lookups(code, kept):
    """{method name: resource type} of this file's methods that hand their first parameter to getIdentifier for this
    app's package (not a literal package such as Android Settings' own)."""
    out = {}
    for m in METHOD.finditer(code):
        rx = re.compile(r"getIdentifier\(\s*" + re.escape(m.group(2)) + r"\s*,\s*\"(\w+)\"\s*,\s*(\"?)")
        for call in calls(rx, code, kept, m.end() - 1, block(code, m.end() - 1)):
            if not call.group(2) and call.group(1) in ("string", "plurals", "array"):
                out[m.group(1)] = call.group(1)
    return out


def scan_java(path, rel, uses, prefixes, providers):
    with open(path, encoding="utf-8", errors="replace") as f:
        src = f.read()
    code, kept = mask(src)
    folder = folder_of(rel)
    line = lambda pos: "%s:%d" % (rel, src.count("\n", 0, pos) + 1)
    for m in R_USE.finditer(code):
        uses.setdefault((m.group(1), m.group(2)), {}).setdefault(folder, line(m.start()))
    wrappers = lookups(code, kept)
    names = "|".join(["getIdentifier"] + sorted(re.escape(w) for w in wrappers))
    for m in calls(re.compile(r"\b(" + names + r")\(\s*\"(\w*)\"\s*(\+|,|\))"), code, kept):
        kind = wrappers.get(m.group(1))
        if m.group(1) == "getIdentifier":
            t = re.match(r"\s*\"\w*\"\s*,\s*\"(string|plurals|array)\"\s*,\s*(\"?)", kept[m.end(1) + 1:])
            if (m.group(3) != "+" and not t) or (t and t.group(2)):
                continue  # (a name for another package or of another type)
            kind = t.group(1) if t else "string"
        if m.group(3) == "+":
            prefixes.append((kind, m.group(2), folder, line(m.start())))
        elif m.group(2):
            uses.setdefault((kind, m.group(2)), {}).setdefault(folder, line(m.start()))
    simple = os.path.basename(path)[:-5]
    if simple in PROVIDERS:
        for m in calls(re.compile(r"\btool\(\s*\"(\w+)\""), code, kept):  # (tool(...) or Tools.tool(...))
            providers.setdefault(m.group(1), {}).setdefault(folder, simple)


# ------------------------------------------------------------------------------------------------------------ res

RES_USE = re.compile(r"@(?:\+)?(string|plurals|array)/(\w+)")


def scan_xml(path, rel, uses):
    with open(path, encoding="utf-8", errors="replace") as f:
        text = f.read()
    text = re.sub(r"<!--.*?-->", lambda m: re.sub(r"[^\n]", " ", m.group(0)), text, flags=re.S)
    folder = folder_of(rel)
    for m in RES_USE.finditer(text):
        uses.setdefault((m.group(1), m.group(2)), {}).setdefault(
            folder, "%s:%d" % (rel, text.count("\n", 0, m.start()) + 1))


def definitions(root, res_path):
    """{(type, name): {values folder: (text, translatable)}} for one res folder."""
    out = {}
    top = os.path.join(root, res_path)
    if not os.path.isdir(top):
        return out
    for d in sorted(os.listdir(top)):
        if not LANGUAGE_DIR.match(d) or not os.path.isdir(os.path.join(top, d)):
            continue
        for f in sorted(os.listdir(os.path.join(top, d))):
            if not f.endswith(".xml"):
                continue
            for e in ET.parse(os.path.join(top, d, f)).getroot():
                kind = TYPES.get(e.tag) or (e.get("type") if e.tag == "item" else None)
                if kind in ("string", "plurals", "array") and e.get("name"):
                    out.setdefault((kind, e.get("name")), {})[d] = (
                        " ".join("".join(e.itertext()).split()), e.get("translatable") != "false")
    return out


# ------------------------------------------------------------------------------------------------------------ the scan

class Scan(object):
    """Every use of a string in the checkout at root, by folder."""

    def __init__(self, root):
        self.root = root
        self.ids, _, self.entries = editions.parse(os.path.join(root, "tools", "editions.list"))
        self.uses, self.prefixes, self.providers = {}, [], {}
        paths = []
        for kind, p, _, _ in self.entries:
            if kind in ("java", "res", "res-overlay", "manifest", "manifest-add") and p not in paths:
                paths.append(p)
        for p in paths:
            full = os.path.join(root, p)
            if os.path.isfile(full):
                scan_xml(full, p, self.uses)
                continue
            for dirpath, dirnames, files in os.walk(full):
                dirnames.sort()
                for f in sorted(files):
                    path = os.path.join(dirpath, f)
                    rel = os.path.relpath(path, root)
                    if f.endswith(".java"):
                        scan_java(path, rel, self.uses, self.prefixes, self.providers)
                    elif f.endswith(".xml"):
                        scan_xml(path, rel, self.uses)

    def paths(self, kinds, app=None):
        return [p for k, p, apps, _ in self.entries if k in kinds and (app is None or app in apps)
                and os.path.exists(os.path.join(self.root, p))]

    def folders(self, app):
        """The folders whose files the app is built from."""
        kinds = ("java", "res", "res-overlay", "manifest", "manifest-add")
        return sorted({folder_of(p) for p in self.paths(kinds, app)})

    def full_tools(self):
        """Tools only the full Buddy's providers declare."""
        return sorted(t for t, by in self.providers.items()
                      if set(by.values()) <= set(FULL_PROVIDERS))

    def users(self, key):
        """{folder: where} of everything that uses the resource (type, name)."""
        kind, name = key
        out = dict(self.uses.get(key, {}))
        tool = TOOL_STRING.match(name) if kind == "string" else None
        provided = self.providers.get(tool.group(1)) if tool else None
        if provided:
            for folder, cls in provided.items():
                out.setdefault(folder, "%s declares %s" % (cls, tool.group(1)))
        for t, prefix, folder, where in self.prefixes:
            if t == kind and name.startswith(prefix) and not (provided and prefix == "tool_"):
                out.setdefault(folder, "%s (looked up by name: %s...)" % (where, prefix))
        return out


def screen_reasons(key, english, full_tools):
    kind, name = key
    out = []
    if guard.PLAY_STRING_NAMES.match(name):
        out.append("screen name")
    tool = TOOL_STRING.match(name) if kind == "string" else None
    if tool and tool.group(1) in full_tools:
        out.append("tool only the full Buddy has")
    if "accessibility service" in english.lower():
        out.append("says 'accessibility service'")
    return out


def report(root, app, summary=False, out=sys.stdout):
    scan = Scan(root)
    if app not in scan.ids:
        raise Refused("unknown app '%s' (apps: %s)" % (app, " ".join(scan.ids)))
    base, overlays = scan.paths(("res",), app), scan.paths(("res-overlay",), app)
    defs = {}
    for p in base + overlays:
        for key, langs in definitions(root, p).items():
            entry = defs.setdefault(key, {"in": [], "english": None})
            entry["in"].append(folder_of(p))
            if "values" in langs and (entry["english"] is None or p in overlays):
                entry["english"] = langs["values"][0]
    own = scan.folders(app)
    full_tools = set(scan.full_tools())
    screen, unused = [], []
    print("move_strings report %s: %d strings, plurals and arrays in %s; %s's code is in %s" % (
        app, len(defs), ", ".join(base + overlays), app, ", ".join(own)), file=out)
    for key in sorted(defs, key=lambda k: (k[1], k[0])):
        users = scan.users(key)
        why = screen_reasons(key, defs[key]["english"] or "", full_tools)
        mine = sorted(f for f in users if f in own)
        if why and mine:
            screen.append((key, why, mine, users))
        if not users:
            unused.append(key)
        if not summary:
            print("  %s/%s  in %s  used by %s%s" % (
                key[0], key[1], ",".join(defs[key]["in"]), ", ".join(sorted(users)) or "nothing",
                "  [%s]" % "; ".join(why) if why else ""), file=out)
    print("screen strings %s's code uses: %d" % (app, len(screen)), file=out)
    for key, why, mine, users in screen:
        print("  %s/%s [%s]: %s" % (key[0], key[1], "; ".join(why),
                                    "; ".join("%s at %s" % (f, users[f]) for f in mine)), file=out)
    print("used by nothing: %d" % len(unused), file=out)
    for key in unused:
        print("  %s/%s" % key, file=out)
    return screen, unused


# ------------------------------------------------------------------------------------------------------------ editing

class Element(object):
    def __init__(self, kind, name, start, end, comment):
        self.kind, self.name, self.start, self.end = kind, name, start, end
        self.comment = comment  # where the line of its own comment starts, or None
        self.shared = False  # that comment is also the next string's


class Values(object):
    """A values XML file read as text, so what isn't touched stays byte for byte."""

    def __init__(self, path, root, text=None):
        self.path, self.root = path, root
        if text is None:
            with open(path, encoding="utf-8") as f:
                text = f.read()
        self.text = text

    def elements(self):
        text, ends = self.text, {}

        def blank(m):
            ends[m.end()] = m.start()
            return re.sub(r"[^\n]", " ", m.group(0))

        masked = re.sub(r"<!--.*?-->", blank, text, flags=re.S)
        out = []
        for m in re.finditer(r"(?m)^[ \t]*<(" + "|".join(KINDS) + r")\b([^>]*?)(/?)>", masked):
            attrs = m.group(2)
            name = re.search(r"\bname=\"([^\"]+)\"", attrs)
            kind = TYPES.get(m.group(1))
            if m.group(1) == "item":
                t = re.search(r"\btype=\"(\w+)\"", attrs)
                kind = t.group(1) if t else None
            if not name or kind not in ("string", "plurals", "array"):
                continue
            end = m.end() if m.group(3) else masked.find("</%s>" % m.group(1), m.end())
            if end < 0:
                raise Refused("%s: <%s name=\"%s\"> has no end" % (self.path, m.group(1), name.group(1)))
            end = masked.find("\n", end)
            end = len(text) if end < 0 else end + 1
            out.append(Element(kind, name.group(1), m.start(), end, self.comment(m.start(), ends)))
        for a, b in zip(out, out[1:]):
            a.shared = a.comment is not None and b.start == a.end and b.comment is None
        return out

    def comment(self, start, ends):
        """Where the line starts of the comment on the line right above start, if that is all the line holds and
        doesn't head a section; else None. ends: {a comment's end: its start}."""
        if start == 0:
            return None
        above = self.text.rfind("\n", 0, start - 1) + 1
        end = above + len(self.text[above:start - 1].rstrip())
        begin = ends.get(end)
        if begin is None:
            return None
        line = self.text.rfind("\n", 0, begin) + 1
        if self.text[line:begin].strip() or SECTION in self.text[begin:end]:
            return None
        return line

    def find(self, key):
        for e in self.elements():
            if (e.kind, e.name) == key:
                return e
        return None

    def sections(self):
        """[(where it starts, the line)] of the section header comments."""
        return [(m.start(), m.group(0)) for m in re.finditer(
            r"(?m)^[ \t]*<!--(?:(?!-->).)*?" + SECTION + r".*?-->[ \t]*\n", self.text, re.S)]

    def cut(self, e):
        """Takes the element out, with its own comment unless the next string shares it. Returns what goes with it:
        the element, after its comment when it has one (also when the comment stays)."""
        start = e.comment if e.comment is not None and not e.shared else e.start
        taken = self.text[e.start if e.comment is None else e.comment:e.end]
        self.text = self.text[:start] + self.text[e.end:]
        return taken

    def save(self):
        if not os.path.isdir(os.path.dirname(self.path)):
            os.makedirs(os.path.dirname(self.path))
        with open(self.path, "w", encoding="utf-8") as f:
            f.write(self.text)


def values_files(root, res_paths):
    """(res folder, values folder, path) of every XML file in the values folders of these res folders."""
    for p in res_paths:
        top = os.path.join(root, p)
        if not os.path.isdir(top):
            continue
        for d in sorted(os.listdir(top)):
            if LANGUAGE_DIR.match(d) and os.path.isdir(os.path.join(top, d)):
                for f in sorted(os.listdir(os.path.join(top, d))):
                    if f.endswith(".xml"):
                        yield p, d, os.path.join(top, d, f)


def all_res(scan):
    return scan.paths(("res", "res-overlay"))


def find_key(scan, name):
    """The (type, name) of a name in the res folders."""
    kinds = set()
    for _, _, path in values_files(scan.root, all_res(scan)):
        for e in Values(path, scan.root).elements():
            if e.name == name:
                kinds.add(e.kind)
    if not kinds:
        raise Refused("%s: no string, plurals or array has that name" % name)
    if len(kinds) > 1:
        raise Refused("%s: more than one type has that name (%s)" % (name, ", ".join(sorted(kinds))))
    return kinds.pop(), name


def write(changed, dry, out):
    for v in changed:
        print("  %s %s" % ("would change" if dry else "changed", os.path.relpath(v.path, v.root)), file=out)
        if not dry:
            v.save()


def where(users):
    return "; ".join("%s at %s" % (f, w) for f, w in sorted(users.items()))


def rename(root, pairs, comments=None, dry=False, out=sys.stdout):
    """Adds each New beside its Old; returns the Olds dropped because nothing uses them."""
    comments = comments or {}
    scan = Scan(root)
    files = {}
    for old, new in pairs:
        key = find_key(scan, old)
        added = 0
        for _, d, path in values_files(root, all_res(scan)):
            v = files.get(path) or Values(path, root)
            if any(e.name == new for e in v.elements()):
                raise Refused("%s: %s is there already" % (os.path.relpath(path, root), new))
            e = v.find(key)
            if e is None:
                continue
            copy = v.text[e.start:e.end].replace('name="%s"' % old, 'name="%s"' % new, 1)
            if d == "values" and new in comments:
                copy = "%s<!-- %s -->\n%s" % (re.match(r"[ \t]*", copy).group(0), comments[new], copy)
            v.text = v.text[:e.end] + copy + v.text[e.end:]
            files[path] = v
            added += 1
        print("%s/%s: %s added beside it in %d values folders" % (key[0], old, new, added), file=out)
    write(files.values(), dry, out)
    # Old goes when no code uses it (its code may have turned to New before this ran). New in the res doesn't change
    # what uses Old, so the scan from before still holds.
    drop = []
    for old, _ in pairs:
        users = scan.users(find_key(scan, old))
        if users:
            print("%s stays, used by %s" % (old, where(users)), file=out)
        else:
            drop.append(old)
    if drop and dry:
        print("would drop %s: nothing uses it" % ", ".join(drop), file=out)
    elif drop:
        delete(root, drop, out=out, scan=scan)
    return drop


def delete(root, names, dry=False, out=sys.stdout, scan=None):
    scan = scan or Scan(root)
    keys = [find_key(scan, n) for n in names]
    for key in keys:
        users = scan.users(key)
        if users:
            raise Refused("%s/%s is still used: %s" % (key[0], key[1], where(users)))
    changed = []
    for _, _, path in values_files(root, all_res(scan)):
        v = Values(path, root)
        hit = False
        for key in keys:
            e = v.find(key)
            if e is not None:
                v.cut(e)
                hit = True
        if hit:
            changed.append(v)
    for key in keys:
        print("%s/%s deleted" % key, file=out)
    write(changed, dry, out)


def move(root, dry=False, out=sys.stdout):
    """Moves what only app/src/full and app/src/screen use from app/src/main/res to
    app/src/full/res/<dir>/strings_full.xml; returns the keys moved."""
    scan = Scan(root)
    keys = {key for key in definitions(root, MAIN_RES)
            if scan.users(key) and set(scan.users(key)) <= {"full", "screen"}}
    return transfer(root, keys, MAIN_RES, FULL_RES, FULL_FILE,
                    "The texts only the full Buddy shows (app/src/full), from %s/%%s/strings.xml." % MAIN_RES,
                    "only app/src/full and app/src/screen use", dry, out)


def move_screen(root, dry=False, out=sys.stdout):
    """Moves what app/src/screen uses from app/src/full/res to app/src/screen/res/<dir>/strings_screen.xml, also when
    app/src/full uses it too: the full Buddy has both folders and Buddy MCP only this one. Returns the keys moved."""
    scan = Scan(root)
    keys = {key for key in definitions(root, FULL_RES) if "screen" in scan.users(key)}
    return transfer(root, keys, FULL_RES, SCREEN_RES, SCREEN_FILE,
                    "The texts of the screen layer (app/src/screen), from %s/%%s/%s." % (FULL_RES, FULL_FILE),
                    "of %s that app/src/screen uses" % FULL_RES, dry, out)


def transfer(root, keys, source, target_res, target_file, about, which, dry, out):
    """Moves the keys from one res folder to <dir>/<target_file> of another in every values folder, where about, with
    the values folder's name filled in, heads a new file. Returns the keys, sorted."""
    changed = []
    targets = {}  # (a values folder may have more than one file to take from)
    for _, d, path in values_files(root, [source]):
        v = Values(path, root)
        headers = v.sections()
        pieces = []
        # from the last to the first, so the places found before the cuts still hold for what is left to cut; whether
        # the next string shares a comment is looked at anew, as the next one may have gone already
        for e in reversed([x for x in v.elements() if (x.kind, x.name) in keys]):
            e.shared = e.comment is not None and bool(STARTS_ELEMENT.match(v.text, e.end))
            under = [h for at, h in headers if at < (e.start if e.comment is None else e.comment)]
            pieces.append((under[-1] if under else None, v.cut(e)))
        if not pieces:
            continue
        moved, written = [], set()
        for header, piece in reversed(pieces):
            if header and header not in written:
                written.add(header)
                moved.append("\n" + header)
            moved.append(piece)
        target = os.path.join(root, target_res, d, target_file)
        t = targets.get(target)
        if t is None:
            t = Values(target, root) if os.path.isfile(target) else Values(
                target, root, '<?xml version="1.0" encoding="utf-8"?>\n<!-- %s -->\n<resources>\n</resources>\n'
                % (about % d))
            targets[target] = t
        at = t.text.rindex("</resources>")
        t.text = t.text[:at] + "".join(moved).lstrip("\n") + t.text[at:]
        changed.append(v)
    changed += targets.values()
    print("move: %d strings, plurals and arrays %s" % (len(keys), which), file=out)
    for key in sorted(keys, key=lambda k: (k[1], k[0])):
        print("  %s/%s" % key, file=out)
    write(changed, dry, out)
    return sorted(keys, key=lambda k: (k[1], k[0]))


# ------------------------------------------------------------------------------------------------------------ self-test

def self_test():
    failures = []

    def expect(what, got, want):
        if got != want:
            failures.append("%s: got %r, want %r" % (what, got, want))

    def put(top, rel, text):
        path = os.path.join(top, rel)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="utf-8") as f:
            f.write(text)

    def read(top, rel):
        with open(os.path.join(top, rel), encoding="utf-8") as f:
            return f.read()

    top = tempfile.mkdtemp(prefix="move-strings-test.")
    quiet = open(os.devnull, "w")
    try:
        put(top, "tools/editions.list", "\n".join([
            "id github app.buddy.assistant", "id play app.buddy.code", "id mcp app.buddy.mcp",
            "apk github build/github.apk", "apk play build/play.apk", "apk mcp build/mcp.apk",
            "java app/src/main/java github play", "java app/src/full/java github",
            "java app/src/screen/java github mcp", "java app/src/play/java play",
            "res app/src/main/res github play", "res app/src/screen/res github mcp", "res app/src/full/res github",
            "res-overlay app/src/play/res play", "manifest app/src/main/AndroidManifest.xml github play",
            "manifest-add app/src/full/AndroidManifest.xml github", ""]))
        J = "app/src/%s/java/app/buddy/assistant/%s.java"
        put(top, J % ("main", "Core"), """package app.buddy.assistant;
class Core {
    // R.string.in_comment is not a use
    String a(android.content.Context c) { return c.getString(R.string.shared_close) + "R.string.in_literal"; }
    int b() { return android.R.string.cancel; }
    String c(android.content.Context c) { return c.getString(R.string.said_access) + R.plurals.counted + R.string.stays_after; }
}
""")
        put(top, J % ("main", "ToolsScreen"), """package app.buddy.assistant;
class ToolsScreen {
    android.content.Context c;
    String row(String tool) { return str("tool_" + tool, tool) + str("tool_" + tool + "_info", "") + str("fixed_name", ""); }
    private String str(String name, String fallback) {
        int id = c.getResources().getIdentifier(name, "string", c.getPackageName());
        return id == 0 ? fallback : c.getString(id);
    }
    static String other(android.content.Context c, String name) {
        int id = c.getResources().getIdentifier(name, "string", "com.android.settings");
        return null;
    }
    String settings() { return other(c, "bubble_not_ours"); }
    String said = "str(\\"in_a_literal\\", x)";
}
""")
        put(top, J % ("main", "Tools"), """package app.buddy.assistant;
class Tools {
    void list() { tool("confirm", "Asks."); tool("wait", "Waits."); }
    static Object tool(String n, String d) { return null; }
}
""")
        put(top, J % ("full", "ScreenTools"), """package app.buddy.assistant;
class ScreenTools {
    void list() { Tools.tool("tap", "Taps."); Tools.tool("wait", "Also waits."); }
    int label() { return R.string.bubble_only_full; }
}
""")
        put(top, J % ("full", "Full"), """package app.buddy.assistant;
class Full {
    int[] a = {R.string.shared_close, R.string.moves, R.string.moves_too, R.string.moves_shared, R.string.full_access,
            R.string.group_one, R.string.group_two};
}
""")
        put(top, "app/src/main/AndroidManifest.xml",
            '<manifest xmlns:android="http://schemas.android.com/apk/res/android">\n'
            '  <application android:label="@string/app_label"/>\n</manifest>\n')
        put(top, "app/src/full/AndroidManifest.xml",
            '<manifest xmlns:android="http://schemas.android.com/apk/res/android">\n'
            '  <application><service android:label="@string/service_label"/></application>\n</manifest>\n')
        put(top, "app/src/main/res/xml/accessibility_config.xml",
            '<accessibility-service android:description="@string/service_description"/>\n')
        english = """<?xml version="1.0" encoding="utf-8"?>
<!-- Every text, in English. -->
<resources>
    <string name="app_label">Buddy</string>
    <string name="service_label">Buddy assistant</string>
    <string name="service_description">Reads the screen.</string>

    <!-- ===== The chat ===== -->

    <!-- Closes the chat panel. -->
    <string name="shared_close">Close</string>
    <string name="said_access">Buddy\\'s accessibility service is off</string>
    <plurals name="counted">
        <item quantity="one">%d thing</item>
        <item quantity="other">%d things</item>
    </plurals>
    <!-- A group's own comment. -->
    <string name="moves_shared">Moves</string>
    <string name="stays_after">Stays</string>
    <!-- Its own comment. -->
    <string name="moves">Moves too</string>
    <string name="moves_too">And this
        over two lines</string>

    <!-- Two that move together. -->
    <string name="group_one">One</string>
    <string name="group_two">Two</string>

    <string name="dead_one">Nobody uses this</string>
    <!-- The dead one's own comment. -->
    <string name="dead_two">Nor this</string>

    <!-- Stays when the string under it is deleted: the next has none of its own. -->
    <string name="dead_three">Nor this one</string>
    <string name="tool_tap">Tap</string>
    <string name="tool_tap_info">Taps the screen.</string>
    <string name="tool_wait">Wait</string>
    <string name="tool_confirm">Confirm</string>
    <string name="tool_gone">Gone</string>
    <string name="fixed_name">Fixed</string>
    <string name="bubble_only_full">Bubble</string>
    <string name="full_access">Turn on the Accessibility Service</string>
</resources>
"""
        put(top, "app/src/main/res/values/strings.xml", english)
        german = english.replace("Close", "Schließen").replace("Moves too", "Zieht auch um").replace(
            "<!-- Every text, in English. -->", "<!-- Every text, in German. -->").replace(
            "    <!-- Closes the chat panel. -->\n", "")
        put(top, "app/src/main/res/values-de/strings.xml", german)
        put(top, "app/src/play/res/values/strings.xml",
            '<resources>\n    <string name="fixed_name">Says accessibility service in play</string>\n</resources>\n')

        scan = Scan(top)
        expect("Java use", sorted(scan.users(("string", "shared_close"))), ["full", "main"])
        expect("a use in a comment or a literal", ("string", "in_comment") in scan.uses or
               ("string", "in_literal") in scan.uses, False)
        expect("android.R", ("string", "cancel") in scan.uses, False)
        expect("plurals", sorted(scan.users(("plurals", "counted"))), ["main"])
        expect("a lookup wrapper with a literal name", sorted(scan.users(("string", "fixed_name"))), ["main"])
        expect("another package's lookup", scan.users(("string", "bubble_not_ours")), {})
        expect("a lookup inside a literal", ("string", "in_a_literal") in scan.uses, False)
        expect("manifest", sorted(scan.users(("string", "app_label"))), ["main"])
        expect("full manifest", sorted(scan.users(("string", "service_label"))), ["full"])
        expect("accessibility_config.xml counts as full", sorted(scan.users(("string", "service_description"))),
               ["full"])
        expect("a full-only tool", sorted(scan.users(("string", "tool_tap_info"))), ["full"])
        expect("a tool both declare", sorted(scan.users(("string", "tool_wait"))), ["full", "main"])
        expect("a core tool", sorted(scan.users(("string", "tool_confirm"))), ["main"])
        expect("a tool string without a provider", sorted(scan.users(("string", "tool_gone"))), ["main"])
        expect("full tools", scan.full_tools(), ["tap"])

        screen, unused = report(top, "play", summary=True, out=quiet)
        expect("screen strings play uses", sorted(k[1] for k, _, _, _ in screen), ["fixed_name", "said_access"])
        expect("unused", sorted(k[1] for k in unused), ["dead_one", "dead_three", "dead_two"])
        screen, _ = report(top, "github", summary=True, out=quiet)
        expect("screen strings github uses", sorted(k[1] for k, _, _, _ in screen),
               ["bubble_only_full", "full_access", "said_access", "service_description", "tool_tap", "tool_tap_info"])

        try:
            delete(top, ["shared_close"], out=quiet)
            failures.append("delete: a used string wasn't refused")
        except Refused:
            pass
        delete(top, ["dead_one", "dead_two", "dead_three"], out=quiet)
        for f in ("values", "values-de"):
            text = read(top, "app/src/main/res/%s/strings.xml" % f)
            expect("delete in " + f, ("dead_" in text, "dead one's own" in text, "Stays when" in text),
                   (False, False, True))
            ET.fromstring(text.encode("utf-8"))

        drop = rename(top, [("shared_close", "common_close"), ("moves", "moved_name")],
                      {"common_close": "Button: closes a sheet.", "moved_name": "Its new name's comment."}, out=quiet)
        expect("rename drops nothing still used", drop, [])
        text = read(top, "app/src/main/res/values/strings.xml")
        expect("rename in values", "    <!-- Closes the chat panel. -->\n    <string name=\"shared_close\">Close</string>\n"
               "    <!-- Button: closes a sheet. -->\n    <string name=\"common_close\">Close</string>\n" in text, True)
        text = read(top, "app/src/main/res/values-de/strings.xml")
        expect("rename in values-de", '<string name="shared_close">Schließen</string>\n'
               '    <string name="common_close">Schließen</string>\n' in text, True)
        expect("rename keeps the rest", text.count("<!--"), german.count("<!--") - 1)
        try:
            rename(top, [("tool_tap", "common_close")], out=quiet)
            failures.append("rename: a name that is there already wasn't refused")
        except Refused:
            pass
        # code that used Old uses New now: Old goes
        core = read(top, J % ("main", "Core")).replace("R.string.said_access", "R.string.said_new")
        put(top, J % ("main", "Core"), core)
        expect("rename drops what nothing uses", rename(top, [("said_access", "said_new")], out=quiet),
               ["said_access"])
        expect("renamed", ('name="said_access"' in read(top, "app/src/main/res/values/strings.xml"),
                           'name="said_new"' in read(top, "app/src/main/res/values-de/strings.xml")), (False, True))

        moved = move(top, out=quiet)
        expect("move", [k[1] for k in moved], ["bubble_only_full", "full_access", "group_one", "group_two", "moves",
                                               "moves_shared", "moves_too", "service_description", "service_label",
                                               "tool_tap", "tool_tap_info"])
        main = read(top, "app/src/main/res/values/strings.xml")
        full = read(top, "app/src/full/res/values/strings_full.xml")
        expect("move leaves the rest", [n for n in ("shared_close", "common_close", "stays_after", "app_label",
                                                    "tool_wait", "tool_confirm") if 'name="%s"' % n not in main], [])
        expect("moved out", [n for n in moved if 'name="%s"' % n[1] in main], [])
        expect("a shared comment stays and goes along", (main.count("A group's own comment."),
                                                          full.count("A group's own comment.")), (1, 1))
        expect("an own comment goes along", ("Its own comment." in main, "Its own comment." in full), (False, True))
        expect("a group's comment goes once with the group", (main.count("Two that move together."),
                                                                full.count("Two that move together.")), (0, 1))
        expect("the section header", full.count("===== The chat ====="), 1)
        expect("in order", full.index('"moves_shared"') < full.index('"moves"') < full.index('"moves_too"')
               < full.index('"tool_tap"'), True)
        expect("over two lines", "over two lines</string>" in full, True)
        de = read(top, "app/src/full/res/values-de/strings_full.xml")
        expect("moved in German", ('name="moves">Zieht auch um' in de, 'name="moves"' in read(
            top, "app/src/main/res/values-de/strings.xml")), (True, False))
        for path in (full, de, main):
            ET.fromstring(path.encode("utf-8"))
        expect("a second move has nothing to do", move(top, out=quiet), [])

        # the screen layer leaves app/src/full: what it uses goes along, also what app/src/full still uses
        os.makedirs(os.path.join(top, "app/src/screen/java/app/buddy/assistant"))
        os.rename(os.path.join(top, J % ("full", "ScreenTools")), os.path.join(top, J % ("screen", "ScreenTools")))
        put(top, J % ("screen", "Marks"), """package app.buddy.assistant;
class Marks {
    int[] a = {R.string.moves_shared, R.string.group_one, R.string.shared_close};
}
""")
        before = {f: Values(os.path.join(top, FULL_RES, f, FULL_FILE), top) for f in ("values", "values-de")}
        before = {f: {e.name: v.text[e.start:e.end] for e in v.elements()} for f, v in before.items()}
        expect("a move to the screen folder, dry", (len(move_screen(top, dry=True, out=quiet)), os.path.exists(
            os.path.join(top, SCREEN_RES))), (5, False))
        gone = move_screen(top, out=quiet)
        expect("move to the screen folder", [k[1] for k in gone],
               ["bubble_only_full", "group_one", "moves_shared", "tool_tap", "tool_tap_info"])
        for f in ("values", "values-de"):
            full, screen = read(top, "%s/%s/%s" % (FULL_RES, f, FULL_FILE)), read(top, "%s/%s/%s" % (SCREEN_RES, f, SCREEN_FILE))
            left, there = ({e.name: x.text[e.start:e.end] for e in x.elements()} for x in (
                Values("", top, full), Values("", top, screen)))
            expect("the screen folder's strings in " + f, sorted(there), [k[1] for k in gone])
            expect("every text as it was in " + f, dict(left, **there), before[f])
            expect("none twice in " + f, set(left) & set(there), set())
            expect("the section header in " + f, screen.count("===== The chat ====="), 1)
            expect("a comment shared with one that stays in " + f, (full.count("Two that move together."),
                                                                   screen.count("Two that move together.")), (1, 1))
            for text in (full, screen):
                ET.fromstring(text.encode("utf-8"))
        expect("one the core has stays there", 'name="shared_close"' in read(top, "app/src/main/res/values/strings.xml"), True)
        expect("a second move to the screen folder", move_screen(top, out=quiet), [])
        # a new string only the screen layer uses starts in main: --move, then --move-screen
        main = read(top, "app/src/main/res/values/strings.xml")
        put(top, "app/src/main/res/values/strings.xml", main.replace(
            "</resources>", '    <string name="screen_new">New</string>\n</resources>'))
        put(top, J % ("screen", "Marks"), "class Marks { int a = R.string.screen_new; }\n")
        expect("a new string of the screen layer", ([k[1] for k in move(top, out=quiet)],
                                                    [k[1] for k in move_screen(top, out=quiet)]), (["screen_new"],) * 2)
        expect("it joins the file", 'name="tool_tap"' in read(top, "app/src/screen/res/values/strings_screen.xml") and
               'name="screen_new"' in read(top, "app/src/screen/res/values/strings_screen.xml"), True)
    except Refused as e:
        failures.append("refused: %s" % e)
    finally:
        quiet.close()
        shutil.rmtree(top)
    for f in failures:
        print("  " + f)
    print("move_strings self-test: %s" % ("FAIL (%d)" % len(failures) if failures else "PASS"))
    return 1 if failures else 0


# ------------------------------------------------------------------------------------------------------------ main

def main(argv):
    root = os.path.dirname(TOOLS)
    dry = "--dry-run" in argv
    argv = [a for a in argv if a != "--dry-run"]
    try:
        if argv == ["--self-test"]:
            return self_test()
        if argv == ["--full-tools"]:
            print("\n".join(Scan(root).full_tools()))
            return 0
        if len(argv) in (2, 3) and argv[0] == "--report" and argv[2:] in ([], ["--summary"]):
            report(root, argv[1], summary=bool(argv[2:]))
            return 0
        if argv == ["--move"]:
            move(root, dry=dry)
            return 0
        if argv == ["--move-screen"]:
            move_screen(root, dry=dry)
            return 0
        if len(argv) >= 2 and argv[0] == "--delete" and all(re.match(r"\w+$", a) for a in argv[1:]):
            delete(root, argv[1:], dry=dry)
            return 0
        if len(argv) >= 2 and argv[0] == "--rename":
            pairs, comments, mode = [], {}, "rename"
            for a in argv[1:]:
                if a == "--comment":
                    mode = "comment"
                elif mode == "rename" and re.match(r"\w+=\w+$", a):
                    pairs.append(tuple(a.split("=")))
                elif mode == "comment" and re.match(r"\w+=.", a):
                    k, text = a.split("=", 1)
                    comments[k] = text
                else:
                    pairs = []
                    break
            if pairs and set(comments) <= {n for _, n in pairs}:
                rename(root, pairs, comments, dry=dry)
                return 0
    except Refused as e:
        print("move_strings: %s (nothing written)" % e, file=sys.stderr)
        return 1
    print(__doc__.strip(), file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
