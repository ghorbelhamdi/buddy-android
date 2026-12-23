#!/usr/bin/env python3
"""Checks what a phone gets from Buddy Code's AAB, as Google Play makes it: bundletool splits the bundle for an arm64
phone, and the native programs must reach it as files.

  split_check.py <app.aab> --bundletool <bundletool.jar> [--aapt2 <path>] [--engine-optional]

Buddy starts proot and the Buddy Engine as programs, from the folder Android extracts an app's libraries to. Android does
that only when android:extractNativeLibs is true in the manifest of the app's base APK. bundletool writes that attribute
itself, from the bundle's own settings, so the AAB's manifest doesn't tell: this reads the one in splits/base-master.apk.
- splits/base-master.apk: extractNativeLibs is true.
- the arm64 split: has libproot.so, libproot-loader.so and libbuddyengine.so (--engine-optional: a local build without it).
- every language is in the master split, as the app has its own choice of language.

--aapt2: for a machine bundletool's own aapt2 doesn't run on, such as the phone. Exit codes: 0 passed, 1 problems, 2 bad
arguments or a bundle that can't be read.
"""
import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile

LIBS = ("libproot.so", "libproot-loader.so", "libbuddyengine.so")
ABI = "arm64-v8a"


def aapt2(given):
    if given:
        return given
    home = os.environ.get("ANDROID_HOME", "")
    tools = os.path.join(home, "build-tools")
    if home and os.path.isdir(tools):
        for v in sorted(os.listdir(tools), key=lambda v: [int(n) for n in re.findall(r"\d+", v)], reverse=True):
            path = os.path.join(tools, v, "aapt2")
            if os.path.isfile(path):
                return path
    found = shutil.which("aapt2")
    if not found:
        sys.exit("split_check: no aapt2 (give --aapt2, or set ANDROID_HOME)")
    return found


def run(cmd):
    r = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, universal_newlines=True)
    if r.returncode:
        print(r.stdout[-3000:])
        print("split_check: %s failed" % os.path.basename(cmd[0]))
        sys.exit(2)
    return r.stdout


def main():
    p = argparse.ArgumentParser(usage=__doc__.split("\n\n")[1].strip())
    p.add_argument("aab")
    p.add_argument("--bundletool", required=True)
    p.add_argument("--aapt2")
    p.add_argument("--engine-optional", action="store_true")
    a = p.parse_args()
    tool = aapt2(a.aapt2)
    problems = []
    with tempfile.TemporaryDirectory(prefix="split-check.") as work:
        spec, apks = os.path.join(work, "phone.json"), os.path.join(work, "app.apks")
        with open(spec, "w") as f:
            json.dump({"supportedAbis": [ABI], "supportedLocales": ["en-US"], "screenDensity": 420, "sdkVersion": 35}, f)
        cmd = ["java", "-jar", a.bundletool, "build-apks", "--bundle=" + a.aab, "--output=" + apks, "--device-spec=" + spec]
        if a.aapt2:
            cmd.append("--aapt2=" + a.aapt2)
        run(cmd)
        with zipfile.ZipFile(apks) as z:
            splits = [n for n in z.namelist() if n.startswith("splits/") and n.endswith(".apk")]
            z.extractall(work, splits)
        print("splits for an %s phone: %s" % (ABI, ", ".join(sorted(os.path.basename(n) for n in splits))))

        master = "splits/base-master.apk"
        if master not in splits:
            problems.append("there is no " + master)
        else:
            tree = run([tool, "dump", "xmltree", "--file", "AndroidManifest.xml", os.path.join(work, master)])
            said = re.findall(r"extractNativeLibs\(\w+\)=(\S+)", tree)
            if said != ["true"]:
                problems.append("%s: extractNativeLibs is %s, so Android leaves the libraries inside the APK and "
                                "Buddy can't start them" % (master, " and ".join(said) or "missing"))

        libs = {}
        for n in splits:
            with zipfile.ZipFile(os.path.join(work, n)) as z:
                for e in z.namelist():
                    if e.startswith("lib/"):
                        libs[e] = n
        for lib in LIBS:
            if "lib/%s/%s" % (ABI, lib) not in libs and not (a.engine_optional and lib == "libbuddyengine.so"):
                problems.append("no split has lib/%s/%s" % (ABI, lib))
        other = sorted(e for e in libs if not e.startswith("lib/%s/" % ABI))
        if other:
            problems.append("libraries for other phones: " + ", ".join(other))
        languages = [n for n in splits if re.search(r"base-[a-z]{2,3}(_\w+)?\.apk$", n) and "arm64" not in n and "dpi" not in n]
        if languages:
            problems.append("languages in splits of their own, which the app's language choice can't reach: " + ", ".join(languages))
    for x in problems:
        print("split_check: " + x)
    print("split_check: %s" % ("FAIL" if problems else "PASS"))
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
