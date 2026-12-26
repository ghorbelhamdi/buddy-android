#!/usr/bin/env python3
"""Reads tools/editions.list, the one list of what goes into each app (github, fdroid, play, mcp,
watch, watch-play).

  editions.py apps                     the apps, one per line
  editions.py id <app>                 the application id
  editions.py apk <app>                the path of the APK build.sh writes
  editions.py min-sdk <app>            the oldest API level it runs on
  editions.py code-add <app>           what is added to VERSION_CODE for its version code
  editions.py paths <kind> <app>       the paths of that kind for the app that exist, in list order
  editions.py paths --all <kind> <app> the same, including paths that don't exist yet
  editions.py stage <app> <dir>        copies the app's assets-pick files into <dir> with their relative paths and
                                       prints <dir>; prints nothing when the app picks no files

--root <dir> reads <dir>/tools/editions.list and resolves paths against <dir> (default: the checkout this script is
in). Paths are printed relative to the root, so callers run from the root.
"""
import os
import shutil
import sys

KINDS = ("java", "java-debug", "res", "res-overlay", "assets", "assets-pick", "manifest", "manifest-add", "jnilibs",
         "engine")


class ListError(Exception):
    pass


def parse(path):
    """Returns (ids, apks, entries): ids and apks map app to value, entries are (kind, path, apps, files)."""
    return read(path)[:3]


def min_sdk(path, app):
    """The app's min-sdk line. Without one there is no guess: the phone build and Gradle could guess differently."""
    levels = read(path)[3]
    if app not in levels:
        raise ListError("%s: %s has no min-sdk line" % (path, app))
    return int(levels[app])


def code_add(path, app):
    """What the app's version code has on top of BuildInfo's VERSION_CODE: 0 without a line."""
    return int(read(path)[4].get(app, 0))


def read(path):
    """parse's three, and the min-sdk and code-add lines by app."""
    ids, apks, levels, adds, rows = {}, {}, {}, {}, []
    with open(path, encoding="utf-8") as f:
        for n, raw in enumerate(f, 1):
            fields = raw.split("#", 1)[0].split()
            if not fields:
                continue
            kind = fields[0]
            if kind in ("id", "apk", "min-sdk", "code-add"):
                if len(fields) != 3:
                    raise ListError("%s:%d: '%s' takes an app and one value" % (path, n, kind))
                target = {"id": ids, "apk": apks, "min-sdk": levels, "code-add": adds}[kind]
                if fields[1] in target:
                    raise ListError("%s:%d: a second '%s' line for %s" % (path, n, kind, fields[1]))
                if kind == "min-sdk" and not fields[2].isdigit():
                    raise ListError("%s:%d: min-sdk takes an API level, not '%s'" % (path, n, fields[2]))
                if kind == "code-add" and not fields[2].isdigit():
                    raise ListError("%s:%d: code-add takes a number, not '%s'" % (path, n, fields[2]))
                target[fields[1]] = fields[2]
            elif kind in KINDS:
                if len(fields) < 3:
                    raise ListError("%s:%d: '%s' needs a path and at least one app" % (path, n, kind))
                rows.append((n, kind, fields[1], fields[2:]))
            else:
                raise ListError("%s:%d: unknown kind '%s'" % (path, n, kind))
    for kind, target in (("apk", apks), ("min-sdk", levels), ("code-add", adds)):
        for app in target:
            if app not in ids:
                raise ListError("%s: %s line for %s, which has no id line" % (path, kind, app))
    for app in ids:
        if app not in apks:
            raise ListError("%s: %s has no apk line" % (path, app))
    entries = []
    for n, kind, p, tokens in rows:
        apps = [t for t in tokens if t in ids]
        files = [t for t in tokens if t not in ids]
        if not apps:
            raise ListError("%s:%d: no app named on the line (apps: %s)" % (path, n, " ".join(ids)))
        if files and kind != "assets-pick":
            raise ListError("%s:%d: unknown app '%s'" % (path, n, files[0]))
        if kind == "assets-pick" and not files:
            raise ListError("%s:%d: assets-pick names no files" % (path, n))
        entries.append((kind, p, apps, files))
    return ids, apks, entries, levels, adds


def main(argv):
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    if len(argv) >= 2 and argv[0] == "--root":
        root, argv = argv[1], argv[2:]
    try:
        ids, apks, entries = parse(os.path.join(root, "tools", "editions.list"))
    except (OSError, ListError) as e:
        print(e, file=sys.stderr)
        return 2

    def app_arg(a):
        if a not in ids:
            raise ListError("unknown app '%s' (apps: %s)" % (a, " ".join(ids)))
        return a

    try:
        if argv == ["apps"]:
            print("\n".join(ids))
        elif len(argv) == 2 and argv[0] in ("id", "apk"):
            print((ids if argv[0] == "id" else apks)[app_arg(argv[1])])
        elif len(argv) == 2 and argv[0] == "min-sdk":
            print(min_sdk(os.path.join(root, "tools", "editions.list"), app_arg(argv[1])))
        elif len(argv) == 2 and argv[0] == "code-add":
            print(code_add(os.path.join(root, "tools", "editions.list"), app_arg(argv[1])))
        elif len(argv) in (3, 4) and argv[0] == "paths":
            every = argv[1] == "--all"
            kind, app = argv[-2], app_arg(argv[-1])
            if kind not in KINDS or len(argv) != (4 if every else 3):
                raise ListError("usage: editions.py paths [--all] <kind> <app>; kinds: " + " ".join(KINDS))
            for k, p, apps, _ in entries:
                if k == kind and app in apps and (every or os.path.exists(os.path.join(root, p))):
                    print(p)
        elif len(argv) == 3 and argv[0] == "stage":
            app, dest = app_arg(argv[1]), argv[2]
            picked = 0
            for k, p, apps, files in entries:
                if k != "assets-pick" or app not in apps or not os.path.isdir(os.path.join(root, p)):
                    continue
                for f in files:
                    src = os.path.join(root, p, f)
                    if not os.path.isfile(src):
                        # a named file that's missing would leave the app without it, unnoticed until it runs
                        raise ListError("assets-pick: %s is missing" % os.path.join(p, f))
                    out = os.path.join(dest, f)
                    os.makedirs(os.path.dirname(out), exist_ok=True)
                    shutil.copyfile(src, out)
                    picked += 1
            if picked:
                print(dest)
        else:
            print(__doc__.strip(), file=sys.stderr)
            return 2
    except ListError as e:
        print(e, file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
