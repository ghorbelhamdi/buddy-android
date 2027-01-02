#!/usr/bin/env python3
"""Checks a built app against the rules of its edition, without a phone.

  guard.py <app> <input>... [--warn] [--warn-only <rule>,...] [--summary] [--allow <file>] [--no-sources]
  guard.py mcp|watch|watch-play <input>... --release
  guard.py --list-classes <input>...
  guard.py --self-test

<app> is an app of tools/editions.list (github, fdroid, play, mcp, watch, watch-play). Each <input> is an APK, an AAB, a .dex, a .so, a
text AndroidManifest.xml, or a folder holding any of those and .class files (javac's output). Everything given is
read as one app, so tools/check.sh passes the linked resources (base.apk), the classes folder and the native
libraries' folder together.

Rules for every app:
  components     every application, activity, service, receiver and provider class in the manifest is in the code,
                 and every activity-alias points at a declared activity
  declared       every Activity, Service or BroadcastReceiver the code loads as a class constant (X.class, as in
                 new Intent(c, X.class)) is declared in the manifest, unless tools/guard-allow.txt lists it; for mcp,
                 what the classes of app/src/main load doesn't count (see never_runs)
  native/16k     every AArch64 library (ELF e_machine 183) has LOAD segments aligned for 16 KB pages (p_align
                 0x4000 or more)
Rules for play (Buddy Code):
  manifest       no accessibility service, install, secure-settings, SMS, call-log, overlay, all-files or
                 exact/full-screen/background-location permission, and no HOME queries intent
  code/type      no type under android/accessibilityservice/ and no android/content/pm/PackageInstaller
  code/method    none of dispatchGesture, performGlobalAction, getRootInActiveWindow, getWindowsOnAllDisplays,
                 takeScreenshot
  code/class     none of the full Buddy's screen, adb and updater classes (BuddyService, Bubble, ...)
  code/string    no string with 'pm install|grant|uninstall' (not after a letter, digit, underscore or dash, so
                 'npm install' passes), 'adb connect|pair|tcpip', app_process, adb_wifi_enabled, content://sms,
                 content://call_log, 'cmd wifi status', enabled_accessibility_services or app.buddy.mcp
  named          Buddy MCP by its package (app.buddy.mcp) in the manifest, a resource's text in any language, a text
                 under assets/ or a res/ file; and by its name in a resource's text. Buddy Code finds it by what its
                 service does and shows the name it gives itself
  resources      no xml/accessibility_config, no ui_a11y_*, service_description, bubble_*, background_*, update_*,
                 debug_lock_*, takeover_* or phone_control* string, no tool_<name>(_info) string of a full-only tool
                 (tools/full-tools.txt), no default text with 'accessibility service'
  sources        play's Java folders (from this checkout) name no accessibilityservice, TYPE_ACCESSIBILITY_OVERLAY
                 (an inlined int the code can't show), dispatchGesture, takeScreenshot( or getWindowsOnAllDisplays
  assets         no assets/linux-full/, no screen_prompt, and no install_apk, wait_for_install, update_buddy,
                 Obtainium or 'Play Protect' in a .md under assets/linux/ or assets/linux-edition/
  native/hexagon no Hexagon module (e_machine 164, libbuddy_q8_skel.so)
  native/downloaded  no libbuddystt.so or libbuddyopencl.so while play's Edition.DOWNLOADED_NATIVE is false
  native/download-url  no string in the code with the address of an engine's releases (llama.cpp's, sherpa-onnx's)
                 while play's Edition.DOWNLOADED_NATIVE is false
Rules for mcp (Buddy MCP):
  mcp/lib        no native libraries at all
  mcp/permission no install permission, no WRITE_SECURE_SETTINGS and no INTERNET
  mcp/class      no Bubble, Background, Shell, Updates or Installs class
  mcp/exported   other apps reach only McpMainActivity, McpPairActivity, McpToolService and McpAccessService, and the
                 last one only Android itself (permission BIND_ACCESSIBILITY_SERVICE)
  mcp/play-cert  with --release: the certificate Google Play signs Buddy Code with is known (Edition.PLAY_CERT)
Rules for watch and watch-play (the watch app, from GitHub and from Google Play); tools/api_check.py looks for calls its oldest Android doesn't have:
  watch/permission   none but Bluetooth, the microphone, the sound settings and vibration, so no INTERNET
  watch/lib          no native libraries at all
  watch/exported     other apps reach only an activity that opens from the launcher or as the assistant
  watch/backup       allowBackup is false: the key of the phone is in the app's files
  watch/debug        nothing of watch-app/src/debug outside a debuggable build; with --release, not debuggable
  watch/id           with --release: the application id is the app's in tools/editions.list, and the version code is
                     BuildInfo's with the app's code-add. Google Play refuses another id, and never gives a code back
  watch/store        with --release, watch-play: only for watches (uses-feature android.hardware.type.watch, required),
                     and it says that it needs the phone's app (com.google.android.wearable.standalone is false)
  watch/name         no class has the name of one that only other apps have, so a name always means one class

--warn prints the problems and exits 0; --warn-only makes only the named rules (a name covers its sub-rules, so
'code' covers code/string) non-fatal. --summary prints the counts per rule, and in full only the problems that aren't
in warn mode. --no-sources skips the sources rule (it reads this checkout, not the input). Exit codes: 0 passed (or
warn mode), 1 problems, 2 bad arguments or an input that can't be read.

--list-classes prints the classes defined in the inputs, one per line, without synthetic classes (d8's lambda
classes, javac's access tags), which depend on the compiler rather than on the source.

The code is read directly: dex string_ids, type_ids, method and field ids and the instructions that load a string,
a class constant or call a method (so a problem names the class it is in), and from .class files the constant pool
and the ldc instructions that load a class constant (what javap -c shows as 'ldc ... // class X'). The manifest and
resources come from aapt2 dump (an AAB's protobuf manifest and resources through a temporary proto APK, with a raw
string search as the fallback when aapt2 can't read them).
"""
import collections
import os
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import zipfile

TOOLS = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(TOOLS)
sys.path.insert(0, TOOLS)
import editions  # noqa: E402  (tools/editions.py, next to this file)

PKG = "app.buddy.assistant"

# ------------------------------------------------------------------------------------------------------------ rules

PLAY_PERMISSIONS = (
    "BIND_ACCESSIBILITY_SERVICE", "REQUEST_INSTALL_PACKAGES", "WRITE_SECURE_SETTINGS", "POST_PROMOTED_NOTIFICATIONS",
    "READ_SMS", "READ_CALL_LOG", "QUERY_ALL_PACKAGES", "SYSTEM_ALERT_WINDOW", "MANAGE_EXTERNAL_STORAGE",
    "USE_EXACT_ALARM", "USE_FULL_SCREEN_INTENT", "ACCESS_BACKGROUND_LOCATION")
PLAY_TYPES = ("android/accessibilityservice/", "android/content/pm/PackageInstaller")
PLAY_METHODS = ("dispatchGesture", "performGlobalAction", "getRootInActiveWindow", "getWindowsOnAllDisplays",
                "takeScreenshot")
PLAY_CLASSES = ("BuddyService", "ScreenService", "Bubble", "ScreenTools", "ScreenGuard", "ScreenHost", "Marks",
                "AutoPause", "ControlIndicator", "TakeOver", "Background", "BackgroundActivity", "Shell", "DebugLock",
                "HiddenMute", "Updates", "Installs", "SideloadTools", "RoutinesActivity", "WakeActivity",
                "StepsActivity", "PhoneControl", "PhoneControlTile")
# Word-bounded, so the 'pm install' inside 'npm install' (Account, ElevenLabs) passes: not after a letter, a digit,
# an underscore or a dash.
PLAY_PATTERNS = (
    ("pm install|grant|uninstall", re.compile(r"(?<![\w-])pm\s+(?:install|grant|uninstall)\b")),
    ("adb connect|pair|tcpip", re.compile(r"(?<![\w-])adb\s+(?:connect|pair|tcpip)\b")),
    ("app_process", re.compile(re.escape("app_process"))),
    ("adb_wifi_enabled", re.compile(re.escape("adb_wifi_enabled"))),
    ("content://sms", re.compile(re.escape("content://sms"))),
    ("content://call_log", re.compile(re.escape("content://call_log"))),
    ("cmd wifi status", re.compile(r"cmd\s+wifi\s+status")),
    ("enabled_accessibility_services", re.compile(re.escape("enabled_accessibility_services"))),
    ("app.buddy.mcp", re.compile(re.escape("app.buddy.mcp"))),
)
MCP_PACKAGE, MCP_NAME = "app.buddy.mcp", re.compile(r"buddy\s+mcp", re.I)
PLAY_STRING_NAMES = re.compile(
    r"(ui_a11y_.*|service_description|bubble_.*|background_.*|update_.*|debug_lock_.*|takeover_.*|phone_control.*)$")
PLAY_SOURCE_WORDS = ("accessibilityservice", "TYPE_ACCESSIBILITY_OVERLAY", "dispatchGesture", "takeScreenshot(",
                     "getWindowsOnAllDisplays")
PLAY_ASSET_WORDS = ("install_apk", "wait_for_install", "update_buddy", "Obtainium", "Play Protect")
PLAY_DOWNLOADED_LIBS = ("libbuddystt.so", "libbuddyopencl.so")
PLAY_DOWNLOAD_URLS = ("ggml-org/llama.cpp/releases", "k2-fsa/sherpa-onnx/releases")
HEXAGON_LIB = "libbuddy_q8_skel.so"
MCP_PERMISSIONS = ("REQUEST_INSTALL_PACKAGES", "INSTALL_PACKAGES", "WRITE_SECURE_SETTINGS", "INTERNET")
MCP_CLASSES = ("Bubble", "Background", "Shell", "Updates", "Installs")
# What other apps may reach, and the permission it must ask of them.
MCP_EXPORTED = {"McpMainActivity": None, "McpPairActivity": None, "McpToolService": None,
                "McpAccessService": "android.permission.BIND_ACCESSIBILITY_SERVICE"}

WATCH_PERMISSIONS = ("BLUETOOTH", "BLUETOOTH_CONNECT", "RECORD_AUDIO", "MODIFY_AUDIO_SETTINGS", "VIBRATE")
WATCH_ACTIONS = ("android.intent.action.MAIN", "android.intent.action.ASSIST")

EM_AARCH64, EM_HEXAGON = 183, 164
PAGE_16K = 0x4000

# The framework classes an app component extends; anything else is resolved through android.jar.
COMPONENT_BASES = {"android.app.Activity": "activity", "android.app.Service": "service",
                   "android.content.BroadcastReceiver": "receiver"}
# Common framework subclasses of the bases above, so the declared rule still knows them when no android.jar is found.
KNOWN_FRAMEWORK = {
    "android.accessibilityservice.AccessibilityService": "android.app.Service",
    "android.service.notification.NotificationListenerService": "android.app.Service",
    "android.app.IntentService": "android.app.Service",
    "android.inputmethodservice.InputMethodService": "android.app.Service",
    "android.service.quicksettings.TileService": "android.app.Service",
    "android.speech.RecognitionService": "android.app.Service",
    "android.app.ListActivity": "android.app.Activity",
    "android.app.NativeActivity": "android.app.Activity",
    "android.preference.PreferenceActivity": "android.app.Activity",
    "android.app.admin.DeviceAdminReceiver": "android.content.BroadcastReceiver",
    "android.appwidget.AppWidgetProvider": "android.content.BroadcastReceiver",
}


class Problem(object):
    def __init__(self, rule, detail):
        self.rule, self.detail = rule, detail

    def __repr__(self):
        return "%s: %s" % (self.rule, self.detail)


class InputError(Exception):
    pass


# ------------------------------------------------------------------------------------------------------- the code

class ClassInfo(object):
    """One class of the app: its super class, whether it is abstract, the class constants it loads and every string
    it names (string constants, the types, methods and fields it uses)."""
    __slots__ = ("name", "super", "abstract", "synthetic", "consts", "strings")

    def __init__(self, name, sup, access):
        self.name, self.super = name, sup
        self.abstract, self.synthetic = bool(access & 0x0400), bool(access & 0x1000)
        self.consts, self.strings = set(), set()

    def owner(self):
        """The class a problem names: a synthetic class (d8's lambda classes, javac's access tags) counts as part of
        the class it was made for, so a dex and javac's classes give the same names."""
        if self.synthetic and "$" in self.name:
            return self.name.rsplit("$", 1)[0]
        return self.name


def uleb(data, pos):
    result = shift = 0
    while True:
        b = data[pos]
        pos += 1
        result |= (b & 0x7f) << shift
        if b < 0x80:
            return result, pos
        shift += 7


def mutf8(b):
    """Java's modified UTF-8 (dex and class files): NUL as C0 80, characters outside the BMP as two surrogates."""
    if b"\xc0\x80" in b:
        b = b.replace(b"\xc0\x80", b"\x00")
    try:
        return b.decode("utf-8")
    except UnicodeDecodeError:
        s = b.decode("utf-8", "surrogatepass")
        return s.encode("utf-16-le", "surrogatepass").decode("utf-16-le", "replace")


def descriptor_class(d):
    """'Lapp/buddy/assistant/X;' -> 'app.buddy.assistant.X'; None for primitives and arrays."""
    if d.startswith("L") and d.endswith(";"):
        return d[1:-1].replace("/", ".")
    return None


def _dex_widths():
    """Instruction widths in 16-bit code units by opcode (the Dalvik formats); payloads are handled apart."""
    w = [1] * 256
    for lo, hi, n in ((0x02, 0x02, 2), (0x03, 0x03, 3), (0x05, 0x05, 2), (0x06, 0x06, 3), (0x08, 0x08, 2),
                      (0x09, 0x09, 3), (0x13, 0x13, 2), (0x14, 0x14, 3), (0x15, 0x16, 2), (0x17, 0x17, 3),
                      (0x18, 0x18, 5), (0x19, 0x1a, 2), (0x1b, 0x1b, 3), (0x1c, 0x1c, 2), (0x1f, 0x20, 2),
                      (0x22, 0x23, 2), (0x24, 0x26, 3), (0x29, 0x29, 2), (0x2a, 0x2c, 3), (0x2d, 0x3d, 2),
                      (0x44, 0x6d, 2), (0x6e, 0x72, 3), (0x74, 0x78, 3), (0x90, 0xaf, 2), (0xd0, 0xe2, 2),
                      (0xfa, 0xfb, 4), (0xfc, 0xfd, 3), (0xfe, 0xff, 2)):
        for op in range(lo, hi + 1):
            w[op] = n
    return w


DEX_WIDTHS = _dex_widths()
DEX_INVOKES = set(range(0x6e, 0x73)) | set(range(0x74, 0x79)) | {0xfa, 0xfb}
DEX_FIELD_OPS = set(range(0x52, 0x6e))
DEX_TYPE_OPS = {0x1f, 0x20, 0x22, 0x23, 0x24, 0x25}


def read_dex(data, where):
    """Returns (classes, strings): ClassInfo by class name, and every string in string_ids."""
    if data[:4] != b"dex\n":
        raise InputError("%s: not a dex file" % where)
    (n_str, o_str, n_type, o_type, n_proto, o_proto, n_field, o_field, n_meth, o_meth, n_cls,
     o_cls) = struct.unpack_from("<12I", data, 56)
    strings = []
    for (off,) in struct.iter_unpack("<I", data[o_str:o_str + 4 * n_str]):
        _, p = uleb(data, off)
        end = data.index(b"\x00", p)
        strings.append(mutf8(data[p:end]))
    types = [strings[i] for (i,) in struct.iter_unpack("<I", data[o_type:o_type + 4 * n_type])]
    fields = [struct.unpack_from("<HHI", data, o_field + 8 * i) for i in range(n_field)]
    methods = [struct.unpack_from("<HHI", data, o_meth + 8 * i) for i in range(n_meth)]
    protos = []  # the return and parameter types of each prototype
    for i in range(n_proto):
        _shorty, ret, params = struct.unpack_from("<III", data, o_proto + 12 * i)
        ts = [ret]
        if params:
            (n_p,) = struct.unpack_from("<I", data, params)
            ts += [t for (t,) in struct.iter_unpack("<H", data[params + 4:params + 4 + 2 * n_p])]
        protos.append(ts)

    def method_strings(m, into):
        c, proto, n = methods[m]
        into.add(types[c])
        into.add(strings[n])
        into.update(types[t] for t in protos[proto])

    classes = {}
    for k in range(n_cls):
        cls_idx, access, sup_idx, ifs_off, _src, _ann, data_off, _static = struct.unpack_from("<8I", data, o_cls + 32 * k)
        name = descriptor_class(types[cls_idx])
        sup = descriptor_class(types[sup_idx]) if sup_idx != 0xffffffff else None
        info = ClassInfo(name, sup, access)
        info.strings.add(types[cls_idx])
        if sup_idx != 0xffffffff:
            info.strings.add(types[sup_idx])
        if ifs_off:
            (n_if,) = struct.unpack_from("<I", data, ifs_off)
            for (t,) in struct.iter_unpack("<H", data[ifs_off + 4:ifs_off + 4 + 2 * n_if]):
                info.strings.add(types[t])
        if data_off:
            str_ids, type_ids, meth_ids, field_ids, ref_ids = set(), set(), set(), set(), set()
            p = data_off
            n_sf, p = uleb(data, p)
            n_if_, p = uleb(data, p)
            n_dm, p = uleb(data, p)
            n_vm, p = uleb(data, p)
            for count in (n_sf, n_if_):
                f = 0
                for _ in range(count):
                    diff, p = uleb(data, p)
                    _, p = uleb(data, p)
                    f += diff
                    info.strings.add(types[fields[f][1]])
            for count in (n_dm, n_vm):
                m = 0
                for _ in range(count):
                    diff, p = uleb(data, p)
                    _, p = uleb(data, p)
                    code_off, p = uleb(data, p)
                    m += diff
                    method_strings(m, info.strings)
                    if code_off:
                        _dex_code(data, code_off, (str_ids, type_ids, meth_ids, field_ids, ref_ids), where, name)
            for i in str_ids:
                info.strings.add(strings[i])
            for t in type_ids:
                info.consts.add(descriptor_class(types[t]))
                info.strings.add(types[t])
            for t in ref_ids:
                info.strings.add(types[t])
            for m in meth_ids:
                method_strings(m, info.strings)
            for f in field_ids:
                c, t, n = fields[f]
                info.strings.add(types[c])
                info.strings.add(types[t])
                info.strings.add(strings[n])
        classes[name] = info
    return classes, strings


def _dex_code(data, off, sets, where, cls):
    """Walks one method's instructions: the strings it loads, its class constants, the methods it calls, the
    fields it uses and the types it creates, casts or checks."""
    str_ids, class_ids, meth_ids, field_ids, ref_ids = sets
    (n,) = struct.unpack_from("<I", data, off + 12)
    units = struct.unpack_from("<%dH" % n, data, off + 16)
    i = 0
    while i < n:
        u = units[i]
        op = u & 0xff
        if op == 0 and u:
            if u == 0x0100:  # packed-switch-payload
                i += 4 + units[i + 1] * 2
            elif u == 0x0200:  # sparse-switch-payload
                i += 2 + units[i + 1] * 4
            elif u == 0x0300:  # fill-array-data-payload
                size = units[i + 2] | units[i + 3] << 16
                i += 4 + (size * units[i + 1] + 1) // 2
            else:
                i += 1
            continue
        if op == 0x1a:
            str_ids.add(units[i + 1])
        elif op == 0x1b:
            str_ids.add(units[i + 1] | units[i + 2] << 16)
        elif op == 0x1c:
            class_ids.add(units[i + 1])
        elif op in DEX_INVOKES:
            meth_ids.add(units[i + 1])
        elif op in DEX_FIELD_OPS:
            field_ids.add(units[i + 1])
        elif op in DEX_TYPE_OPS:
            ref_ids.add(units[i + 1])
        i += DEX_WIDTHS[op]
    if i != n:
        raise InputError("%s: the code of %s doesn't decode (ends at %d of %d units)" % (where, cls, i, n))


def _jvm_widths():
    w = [1] * 256
    for op in (0x10, 0x12, 0x15, 0x16, 0x17, 0x18, 0x19, 0x36, 0x37, 0x38, 0x39, 0x3a, 0xa9, 0xbc):
        w[op] = 2
    for op in [0x11, 0x13, 0x14, 0x84, 0xbb, 0xbd, 0xc0, 0xc1, 0xc6, 0xc7] + list(range(0x99, 0xa9)) + list(
            range(0xb2, 0xb9)):
        w[op] = 3
    w[0xc5] = 4
    for op in (0xb9, 0xba, 0xc8, 0xc9):
        w[op] = 5
    return w


JVM_WIDTHS = _jvm_widths()


def read_class(data, where, code=True):
    """Parses a .class file into a ClassInfo: every Utf8 constant is one of its strings, and with code, every
    ldc/ldc_w of a class constant is one of its consts."""
    if data[:4] != b"\xca\xfe\xba\xbe":
        raise InputError("%s: not a class file" % where)
    (count,) = struct.unpack_from(">H", data, 8)
    tags, vals = [0] * count, [None] * count
    pos, i = 10, 1
    while i < count:
        tag = data[pos]
        tags[i] = tag
        if tag == 1:
            (ln,) = struct.unpack_from(">H", data, pos + 1)
            vals[i] = mutf8(data[pos + 3:pos + 3 + ln])
            pos += 3 + ln
        elif tag in (3, 4):
            pos += 5
        elif tag in (5, 6):
            pos += 9
            i += 1
        elif tag in (7, 8, 16, 19, 20):
            (vals[i],) = struct.unpack_from(">H", data, pos + 1)
            pos += 3
        elif tag in (9, 10, 11, 12, 17, 18):
            pos += 5
        elif tag == 15:
            pos += 4
        else:
            raise InputError("%s: unknown constant pool tag %d" % (where, tag))
        i += 1
    access, this, sup = struct.unpack_from(">HHH", data, pos)
    pos += 6
    name = vals[vals[this]].replace("/", ".")
    info = ClassInfo(name, vals[vals[sup]].replace("/", ".") if sup else None, access)
    info.strings.update(v for t, v in zip(tags, vals) if t == 1)
    if not code:
        return info
    (n_if,) = struct.unpack_from(">H", data, pos)
    pos += 2 + 2 * n_if
    for member in ("fields", "methods"):
        (n,) = struct.unpack_from(">H", data, pos)
        pos += 2
        for _ in range(n):
            (n_attr,) = struct.unpack_from(">H", data, pos + 6)
            pos += 8
            for _ in range(n_attr):
                a_name, a_len = struct.unpack_from(">HI", data, pos)
                if member == "methods" and vals[a_name] == "Code":
                    (code_len,) = struct.unpack_from(">I", data, pos + 10)
                    _jvm_code(data, pos + 14, code_len, tags, vals, info, where)
                pos += 6 + a_len
    return info


def _jvm_code(data, start, length, tags, vals, info, where):
    i = 0
    while i < length:
        op = data[start + i]
        if op in (0x12, 0x13):  # ldc, ldc_w
            idx = data[start + i + 1] if op == 0x12 else struct.unpack_from(">H", data, start + i + 1)[0]
            if tags[idx] == 7:
                info.consts.add(vals[vals[idx]].replace("/", "."))
            i += JVM_WIDTHS[op]
        elif op in (0xaa, 0xab):  # tableswitch, lookupswitch: padded to 4 bytes from the code's start
            j = i + 1 + (-(i + 1)) % 4
            if op == 0xaa:
                low, high = struct.unpack_from(">ii", data, start + j + 4)
                i = j + 12 + (high - low + 1) * 4
            else:
                (pairs,) = struct.unpack_from(">i", data, start + j + 4)
                i = j + 8 + pairs * 8
        elif op == 0xc4:  # wide
            i += 6 if data[start + i + 1] == 0x84 else 4
        else:
            i += JVM_WIDTHS[op]
    if i != length:
        raise InputError("%s: the code of %s doesn't decode" % (where, info.name))


class Framework(object):
    """The super classes of framework classes, from android.jar when there is one."""

    def __init__(self):
        self.jar, self.cache = None, dict(KNOWN_FRAMEWORK)
        for path in self._candidates():
            if os.path.isfile(path):
                try:
                    self.jar = zipfile.ZipFile(path)
                    self.path = path
                    break
                except (OSError, zipfile.BadZipFile):
                    pass

    @staticmethod
    def _candidates():
        if os.environ.get("SDK_JAR"):
            yield os.environ["SDK_JAR"]
        yield os.path.expanduser("~/android-sdk/android-36/android.jar")
        for env in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
            base = os.environ.get(env)
            if base and os.path.isdir(os.path.join(base, "platforms")):
                for p in sorted(os.listdir(os.path.join(base, "platforms")), reverse=True):
                    yield os.path.join(base, "platforms", p, "android.jar")

    def super_of(self, name):
        if name in self.cache:
            return self.cache[name]
        sup = None
        if self.jar is not None:
            try:
                sup = read_class(self.jar.read(name.replace(".", "/") + ".class"), name, code=False).super
            except (KeyError, InputError):
                sup = None
        self.cache[name] = sup
        return sup


# ---------------------------------------------------------------------------------------------------- the manifest

class Element(object):
    def __init__(self, tag, parent):
        self.tag, self.parent, self.attrs, self.children = tag, parent, {}, []
        if parent is not None:
            parent.children.append(self)

    def iter(self):
        yield self
        for c in self.children:
            for e in c.iter():
                yield e

    def get(self, name):
        return self.attrs.get(name)

    def ancestors(self):
        e = self.parent
        while e is not None:
            yield e
            e = e.parent


def parse_xmltree(text):
    """The element tree from `aapt2 dump xmltree`; attributes are keyed by local name ('name', 'permission')."""
    root, stack = None, []
    for line in text.splitlines():
        m = re.match(r"( *)([EA]): (.*)$", line)
        if not m:
            continue
        depth, kind, rest = len(m.group(1)), m.group(2), m.group(3)
        if kind == "E":
            while stack and stack[-1][0] >= depth:
                stack.pop()
            tag = re.match(r"(\S+)", rest).group(1)
            e = Element(tag, stack[-1][1] if stack else None)
            if root is None:
                root = e
            stack.append((depth, e))
        elif stack:
            a = re.match(r"(?:[^=(]*:)?([\w-]+)(?:\(0x[0-9a-f]+\))?=(.*)$", rest)
            if not a:
                continue
            value = a.group(2)
            q = re.match(r'"(.*)" \(Raw: "(.*)"\)$', value) or re.match(r'"(.*)"$', value)
            # (an AAB's manifest keeps what was written beside every value: false (Raw: "false"))
            stack[-1][1].attrs[a.group(1)] = q.group(1) if q else re.sub(r' \(Raw: ".*"\)$', "", value)
    return root


def parse_text_manifest(data):
    import xml.etree.ElementTree as ET
    tree = ET.fromstring(data)

    def build(x, parent):
        e = Element(x.tag, parent)
        for k, v in x.attrib.items():
            e.attrs[k.split("}")[-1]] = v
        for c in x:
            build(c, e)
        return e

    return build(tree, None)


class Manifest(object):
    COMPONENTS = ("activity", "service", "receiver", "provider")

    def __init__(self, root, where):
        self.root, self.where = root, where
        self.package = root.get("package") or ""

    def qualify(self, name):
        if name.startswith("."):
            return self.package + name
        return name if "." in name else self.package + "." + name

    def components(self):
        """(tag, class name) of every declared component."""
        app = [e for e in self.root.children if e.tag == "application"]
        out = []
        for a in app:
            for e in a.children:
                if e.tag in self.COMPONENTS and e.get("name"):
                    out.append((e.tag, self.qualify(e.get("name"))))
        return out

    def exported(self):
        """(tag, class name, permission) of every component and alias that other apps can reach. Without the attribute it
        is one when it has an intent filter, as in Android before 12."""
        out = []
        for a in (e for e in self.root.children if e.tag == "application"):
            for e in a.children:
                if e.tag not in self.COMPONENTS + ("activity-alias",):
                    continue
                said = e.get("exported")
                if said is None:
                    reach = any(c.tag == "intent-filter" for c in e.children)
                else:
                    reach = said != "false"
                if reach:
                    out.append((e.tag, self.qualify(e.get("name") or "?"), e.get("permission") or a.get("permission")))
        return out

    def application(self):
        for e in self.root.children:
            if e.tag == "application" and e.get("name"):
                return self.qualify(e.get("name"))
        return None

    def aliases(self):
        out = []
        for a in (e for e in self.root.children if e.tag == "application"):
            for e in a.children:
                if e.tag == "activity-alias":
                    out.append((self.qualify(e.get("name") or "?"), self.qualify(e.get("targetActivity") or "")))
        return out


def describe(e, attr):
    """Where a manifest attribute is, for a problem: 'uses-permission android.permission.X', or
    'service app.buddy.assistant.BuddyService: action name=android.accessibilityservice.AccessibilityService'."""
    if e.tag.startswith("uses-permission") and attr == "name":
        return "%s %s" % (e.tag, e.get("name"))
    for x in [e] + list(e.ancestors()):
        if x.tag in Manifest.COMPONENTS + ("activity-alias", "application", "queries", "permission"):
            n = x.get("name") if x.tag != "queries" else None
            where = "%s %s" % (x.tag, n) if n else x.tag
            own = "" if x is e else e.tag + " "
            return "%s: %s%s=%s" % (where, own, attr, e.get(attr))
    return "%s %s=%s" % (e.tag, attr, e.get(attr))


# ------------------------------------------------------------------------------------------------- native libraries

def elf_info(data):
    """(e_machine, [p_align of each LOAD segment]) of an ELF file, or None for anything else."""
    try:
        return _elf_info(data)
    except struct.error:
        return None


def _elf_info(data):
    if len(data) < 52 or data[:4] != b"\x7fELF":
        return None
    is64, endian = data[4] == 2, "<" if data[5] == 1 else ">"
    (machine,) = struct.unpack_from(endian + "H", data, 18)
    if is64:
        phoff, = struct.unpack_from(endian + "Q", data, 32)
        phentsize, phnum = struct.unpack_from(endian + "HH", data, 54)
    else:
        phoff, = struct.unpack_from(endian + "I", data, 28)
        phentsize, phnum = struct.unpack_from(endian + "HH", data, 42)
    aligns = []
    for k in range(phnum):
        p = phoff + k * phentsize
        if p + phentsize > len(data):
            break
        (ptype,) = struct.unpack_from(endian + "I", data, p)
        if ptype == 1:  # PT_LOAD
            aligns.append(struct.unpack_from(endian + "Q", data, p + 48)[0] if is64
                          else struct.unpack_from(endian + "I", data, p + 28)[0])
    return machine, aligns


# --------------------------------------------------------------------------------------------------------- the app

def find_tool(name):
    path = shutil.which(name)
    if path:
        return path
    for env in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        base = os.environ.get(env)
        bt = base and os.path.join(base, "build-tools")
        if bt and os.path.isdir(bt):
            for v in sorted(os.listdir(bt), reverse=True):
                if os.path.isfile(os.path.join(bt, v, name)):
                    return os.path.join(bt, v, name)
    return None


def aapt2(*args):
    """aapt2's standard output, or None when it fails (its log lines on stderr are dropped)."""
    tool = find_tool("aapt2")
    if not tool:
        return None
    r = subprocess.run([tool] + list(args), stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    return r.stdout.decode("utf-8", "replace") if r.returncode == 0 else None


class App(object):
    """Everything read from the inputs."""

    def __init__(self):
        self.manifest = None
        self.manifest_raw = []  # raw manifest bytes, for the string search when aapt2 can't read a manifest
        self.classes = {}
        self.all_strings = set()
        self.resources = None  # (type, name) -> default text ('' when there is none)
        self.res_texts = []  # ('string/app_name', a line of its value), of every language
        self.res_files = {}  # 'res/...' -> a function that returns the bytes
        self.assets = {}  # 'assets/...' -> a function that returns the bytes
        self.libs = []  # (path, bytes)
        self.notes = []
        self.dex_count = self.class_files = 0

    # -- reading

    def add(self, path):
        if os.path.isdir(path):
            self._add_dir(path)
        elif not os.path.isfile(path):
            raise InputError("%s: no such file or folder" % path)
        elif zipfile.is_zipfile(path):
            self._add_zip(path)
        else:
            with open(path, "rb") as f:
                data = f.read()
            self._add_file(path, os.path.basename(path), data)

    def _add_file(self, where, name, data):
        if data[:4] == b"dex\n":
            self._add_dex(data, where)
        elif data[:4] == b"\xca\xfe\xba\xbe":
            self._add_class(read_class(data, where))
            self.class_files += 1
        elif data[:4] == b"\x7fELF":
            self.libs.append((where, data))
        elif name == "AndroidManifest.xml":
            self._set_manifest(Manifest(parse_text_manifest(data), where))
        else:
            raise InputError("%s: not an APK, AAB, dex, class, ELF or AndroidManifest.xml file" % where)

    def _add_dir(self, top):
        for dirpath, dirs, files in os.walk(top):
            dirs.sort()
            for f in sorted(files):
                p = os.path.join(dirpath, f)
                if f.endswith(".class") or f.endswith(".dex") or f.endswith(".so") or f == "AndroidManifest.xml":
                    with open(p, "rb") as fh:
                        self._add_file(p, f, fh.read())

    def _add_dex(self, data, where):
        classes, strings = read_dex(data, where)
        self.dex_count += 1
        self.all_strings.update(strings)
        for c in classes.values():
            self._add_class(c)

    def _add_class(self, info):
        self.classes[info.name] = info
        self.all_strings.update(info.strings)

    def _set_manifest(self, m):
        if self.manifest is not None:
            raise InputError("two manifests: %s and %s" % (self.manifest.where, m.where))
        self.manifest = m

    def _add_zip(self, path):
        with zipfile.ZipFile(path) as z:
            names = z.namelist()
            if "AndroidManifest.xml" in names:
                kind = "apk"
            elif "base/manifest/AndroidManifest.xml" in names:
                kind = "aab"
            else:
                raise InputError("%s: a zip without AndroidManifest.xml or base/manifest/AndroidManifest.xml" % path)
            for n in names:
                if n.endswith("/"):
                    continue
                rel = n
                if kind == "aab":
                    # every module's files (<module>/dex, lib, assets, res, root), as one app
                    rel = n.partition("/")[2]
                    if rel.startswith("dex/"):
                        rel = rel[4:]
                    elif rel.startswith("root/"):
                        rel = rel[5:]
                if re.match(r"classes\d*\.dex$", rel):
                    self._add_dex(z.read(n), "%s!%s" % (path, n))
                elif rel.startswith("lib/") and rel.endswith(".so"):
                    self.libs.append(("%s!%s" % (path, n), z.read(n)))
                elif rel.startswith("assets/"):
                    self.assets[rel] = (lambda zz=path, nn=n: _zip_read(zz, nn))
                elif rel.startswith("res/"):
                    self.res_files[rel] = (lambda zz=path, nn=n: _zip_read(zz, nn))
            if kind == "apk":
                self.manifest_raw.append(z.read("AndroidManifest.xml"))
                self._read_resources(path, path, "resources.arsc" in names)
            else:
                self.manifest_raw.append(z.read("base/manifest/AndroidManifest.xml"))
                # aapt2 reads a proto APK: the base module's manifest and resources.pb at the top of a zip
                tmp = tempfile.mkdtemp(prefix="guard-")
                try:
                    proto = os.path.join(tmp, "base.apk")
                    with zipfile.ZipFile(proto, "w") as out:
                        out.writestr("AndroidManifest.xml", z.read("base/manifest/AndroidManifest.xml"))
                        if "base/resources.pb" in names:
                            out.writestr("resources.pb", z.read("base/resources.pb"))
                    self._read_resources(proto, path, "base/resources.pb" in names)
                finally:
                    shutil.rmtree(tmp, ignore_errors=True)

    def _read_resources(self, apk, where, has_table):
        text = aapt2("dump", "xmltree", "--file", "AndroidManifest.xml", apk)
        root = parse_xmltree(text) if text else None
        if root is not None:
            self._set_manifest(Manifest(root, where))
        else:
            self.notes.append("%s: aapt2 couldn't read the manifest; only its strings were searched" % where)
        if has_table:
            text = aapt2("dump", "resources", apk)
            if text is None:
                self.notes.append("%s: aapt2 couldn't read the resources; the resource rules were skipped" % where)
            else:
                if self.resources is None:
                    self.resources = {}
                self.resources.update(parse_resources(text))
                self.res_texts += resource_lines(text)

    # -- questions

    def defined(self, simple):
        """The app's classes named app.buddy.assistant.<simple> or one of its inner classes (not counting synthetic
        ones, whose number depends on the compiler)."""
        full = PKG + "." + simple
        return sorted(c for c, i in self.classes.items() if c == full or c.startswith(full + "$") and not i.synthetic)

    def users(self, pred):
        """Classes that name a string matching pred, by string."""
        out = collections.defaultdict(set)
        for c in self.classes.values():
            for s in c.strings:
                if pred(s):
                    out[s].add(c.owner())
        return out


def _zip_read(path, name):
    with zipfile.ZipFile(path) as z:
        return z.read(name)


def parse_resources(text):
    """(type, name) -> the default configuration's text (all its lines, for plurals and arrays) from aapt2 dump."""
    res, cur, in_default = {}, None, False
    for line in text.splitlines():
        m = re.match(r"\s+resource 0x[0-9a-f]+ ([\w-]+)/(\S+)", line)
        if m:
            cur, in_default = (m.group(1), m.group(2)), False
            res[cur] = ""
            continue
        m = re.match(r"\s+\(([^)]*)\)(?: \(featureFlag=[^)]*\))?(?: (.*))?$", line)
        if m and cur:
            in_default = m.group(1) == ""
            if in_default:
                res[cur] += (m.group(2) or "") + "\n"
            continue
        if in_default and cur:
            res[cur] += line.strip() + "\n"
    return res


def resource_lines(text):
    """('type/name', line) for every line of every value, whatever its configuration, from aapt2 dump."""
    out, cur = [], None
    for line in text.splitlines():
        m = re.match(r"\s+resource 0x[0-9a-f]+ ([\w-]+/\S+)", line)
        if m:
            cur = m.group(1)
        elif cur:
            out.append((cur, line.strip()))
    return out


# ---------------------------------------------------------------------------------------------------- the checks

def short(name):
    return name[len(PKG) + 1:] if name.startswith(PKG + ".") else name


def listing(names, most=6):
    names = sorted(short(n) for n in names)
    more = len(names) - most
    return ", ".join(names[:most]) + (" and %d more" % more if more > 0 else "")


def excerpt(s, m, width=90):
    """The part of a long string around a match, on one line."""
    a, b = max(0, m.start() - width // 3), min(len(s), m.end() + width // 2)
    text = ("..." if a else "") + s[a:b] + ("..." if b < len(s) else "")
    return text.replace("\n", "\\n")


def read_allow(path):
    """tools/guard-allow.txt: '<class> [<app>...]' per line; no app means every app."""
    allow = []
    if path and os.path.isfile(path):
        with open(path, encoding="utf-8") as f:
            for line in f:
                fields = line.split("#", 1)[0].split()
                if fields:
                    c = fields[0] if "." in fields[0] else PKG + "." + fields[0]
                    allow.append((c, set(fields[1:])))
    return allow


def is_component(app, fw, name):
    """'activity', 'service' or 'receiver' when the class extends one, else None."""
    seen = set()
    while name and name not in seen:
        seen.add(name)
        if name in COMPONENT_BASES:
            return COMPONENT_BASES[name]
        info = app.classes.get(name)
        name = info.super if info is not None else fw.super_of(name)
    return None


def never_runs(name):
    """The classes whose code never runs in the app, by the files of this checkout: for mcp those of app/src/main. Buddy
    MCP compiles the core because the screen code needs some of its classes, but starts none of it, so the core's screens
    and services aren't in its manifest. The classes of app/src/screen, app/src/pair and mcp-app do run there."""
    if name != "mcp":
        return set()
    top = os.path.join(ROOT, "app/src/main/java")
    return {os.path.relpath(os.path.join(dirpath, f), top)[:-5].replace(os.sep, ".")
            for dirpath, _, files in os.walk(top) for f in files if f.endswith(".java")}


def check_every(app, name, fw, allow, info, idle):
    problems = []
    m = app.manifest
    if m is not None and app.classes:
        declared = {c for _, c in m.components()}
        activities = {c for t, c in m.components() if t == "activity"}
        wanted = m.components() + ([("application", m.application())] if m.application() else [])
        for tag, c in wanted:
            if c not in app.classes:
                problems.append(Problem("components", "%s %s is not in the code" % (tag, c)))
        for alias, target in m.aliases():
            if target not in activities:
                problems.append(Problem("components", "activity-alias %s points at %s, which is not a declared "
                                                      "activity" % (alias, target or "nothing")))
        info.append("components: %d manifest classes looked up among %d classes" % (len(wanted), len(app.classes)))
        allowed = {c for c, apps in allow if not apps or name in apps}
        loaded = collections.defaultdict(set)
        for c in app.classes.values():
            if c.name.split("$", 1)[0] in idle:
                continue
            for k in c.consts:
                if k and k in app.classes and not app.classes[k].abstract:
                    kind = is_component(app, fw, k)
                    if kind:
                        loaded[k].add(c.owner())
        for k in sorted(loaded):
            if k not in declared and k not in allowed:
                problems.append(Problem("declared", "%s (%s) is loaded as a class constant in %s but not declared in "
                                                    "the manifest" % (k, is_component(app, fw, k),
                                                                      listing(loaded[k]))))
        info.append("declared: %d components loaded as class constants (%s)" % (
            len(loaded), "android.jar " + fw.path if fw.jar else "no android.jar: known framework classes only"))
    elif m is None:
        info.append("components, declared: skipped (no manifest)")
    else:
        info.append("components, declared: skipped (no code)")
    checked = []
    for where, data in app.libs:
        e = elf_info(data)
        if e and e[0] == EM_AARCH64:
            checked.append(os.path.basename(where))
            low = [a for a in e[1] if a < PAGE_16K]
            if low or not e[1]:
                problems.append(Problem("native/16k", "%s: LOAD p_align %s, needs 0x4000 or more for 16 KB pages" % (
                    where, ", ".join("0x%x" % a for a in low) or "(no LOAD segment)")))
    info.append("native/16k: %d AArch64 libraries checked%s" % (
        len(checked), (": " + ", ".join(sorted(checked))) if checked else ""))
    return problems


def manifest_permissions(m, names):
    """Elements whose attribute values name one of the permissions."""
    out = []
    for e in m.root.iter():
        for k, v in e.attrs.items():
            if isinstance(v, str) and v.startswith("android.permission.") and v[19:] in names:
                out.append(describe(e, k))
    return out


def downloaded_native():
    """play's Edition.DOWNLOADED_NATIVE; false until the field exists (Buddy Code downloads no native code)."""
    path = os.path.join(ROOT, "app/src/play/java/app/buddy/assistant/Edition.java")
    try:
        with open(path, encoding="utf-8") as f:
            m = re.search(r"\bDOWNLOADED_NATIVE\s*=\s*(true|false)\b", f.read())
    except OSError:
        return False
    return bool(m and m.group(1) == "true")


def names_mcp(app):
    """Where the app names Buddy MCP outside its code (the code is PLAY_PATTERNS' part)."""
    out = []
    if app.manifest is not None:
        out += [describe(e, k) for e in app.manifest.root.iter() for k, v in e.attrs.items()
                if isinstance(v, str) and MCP_PACKAGE in v]
    else:
        out += ["the manifest (raw search)" for raw in app.manifest_raw
                if MCP_PACKAGE.encode() in raw or MCP_PACKAGE.encode("utf-16-le") in raw]
    said = {}
    for name, line in app.res_texts:
        for word in ([MCP_PACKAGE] if MCP_PACKAGE in line else []) + (["Buddy MCP"] if MCP_NAME.search(line) else []):
            said.setdefault((name, word), line)
    out += ["%s says '%s': %s" % (name, word, said[name, word][:120]) for name, word in sorted(said)]
    for files in (app.assets, app.res_files):
        for p in sorted(files):
            data = files[p]()
            # (a compiled XML file holds its strings as UTF-8 or as UTF-16)
            if MCP_PACKAGE.encode() in data or MCP_PACKAGE.encode("utf-16-le") in data:
                out.append("%s names %s" % (p, MCP_PACKAGE))
    return out


def check_play(app, info, sources=True, downloaded=None):
    problems = []
    m = app.manifest
    if m is not None:
        for p in manifest_permissions(m, PLAY_PERMISSIONS):
            problems.append(Problem("manifest", p))
        for e in m.root.iter():
            for k, v in e.attrs.items():
                if isinstance(v, str) and "android.accessibilityservice" in v:
                    problems.append(Problem("manifest", describe(e, k)))
            if (e.tag == "category" and e.get("name") == "android.intent.category.HOME"
                    and any(a.tag == "queries" for a in e.ancestors())):
                problems.append(Problem("manifest", "queries: an intent with category HOME"))
    elif app.manifest_raw:
        for raw in app.manifest_raw:
            for word in ["android.permission." + p for p in PLAY_PERMISSIONS] + ["android.accessibilityservice"]:
                if word.encode() in raw or word.encode("utf-16-le") in raw:
                    problems.append(Problem("manifest", "names %s (raw search)" % word))

    for p in names_mcp(app):
        problems.append(Problem("named", p))
    info.append("named: %d lines of resources, %d files searched" % (len(app.res_texts), len(app.assets) + len(app.res_files)))

    if app.classes or app.all_strings:
        for prefix in PLAY_TYPES:
            found = {}
            for s in app.all_strings:
                if prefix in s:
                    for t in re.findall(re.escape(prefix) + r"[\w/$]*", s):
                        found.setdefault(t, set())
            for s, users in app.users(lambda x: prefix in x).items():
                for t in re.findall(re.escape(prefix) + r"[\w/$]*", s):
                    found[t].update(users)
            for t in sorted(found):
                problems.append(Problem("code/type", "%s%s" % (t, (" in " + listing(found[t])) if found[t] else "")))
        names = set(PLAY_METHODS)
        users = app.users(lambda x: x in names)
        for meth in sorted(names & app.all_strings):
            problems.append(Problem("code/method", "%s%s" % (meth, (" in " + listing(users[meth])) if users[meth]
                                                             else "")))
        for simple in PLAY_CLASSES:
            got = app.defined(simple)
            if got:
                problems.append(Problem("code/class", "%s.%s%s" % (PKG, simple, " (and %d inner classes)" % (
                    len(got) - 1) if len(got) > 1 else "")))
        hits = string_hits(app.all_strings)
        users = app.users(lambda x: x in hits)
        for s in sorted(hits, key=lambda x: (hits[x][0][0], x)):
            for label, match in hits[s]:
                problems.append(Problem("code/string", "'%s' in \"%s\"%s" % (
                    label, excerpt(s, match), (" in " + listing(users[s])) if users.get(s) else "")))
        info.append("code: %d classes, %d strings searched" % (len(app.classes), len(app.all_strings)))
    else:
        info.append("code: skipped (no code)")

    if app.resources is not None:
        if ("xml", "accessibility_config") in app.resources or "res/xml/accessibility_config.xml" in app.res_files:
            problems.append(Problem("resources", "xml/accessibility_config"))
        full_tools = read_full_tools()
        for (t, n), text in sorted(app.resources.items()):
            if t not in ("string", "plurals", "array"):
                continue
            tool = re.match(r"tool_(.*?)(_info)?$", n)
            if PLAY_STRING_NAMES.match(n):
                problems.append(Problem("resources", "%s/%s" % (t, n)))
            elif full_tools and tool and tool.group(1) in full_tools:
                problems.append(Problem("resources", "%s/%s (a tool only the full Buddy has)" % (t, n)))
            if "accessibility service" in text.lower():
                problems.append(Problem("resources", "%s/%s: its text says 'accessibility service'" % (t, n)))
        info.append("resources: %d checked%s" % (len(app.resources), "" if full_tools is not None
                                                  else " (no tools/full-tools.txt yet)"))
    else:
        info.append("resources: skipped (no resource table)")

    if sources:
        for p in source_hits(play_java_dirs()):
            problems.append(Problem("sources", p))
        info.append("sources: play's Java folders searched")

    paths = sorted(app.assets) + sorted(app.res_files)
    full = [p for p in app.assets if p.startswith("assets/linux-full/")]
    if full:
        problems.append(Problem("assets", "assets/linux-full/ (%d files)" % len(full)))
    for p in paths:
        if "screen_prompt" in p:
            problems.append(Problem("assets", p))
    if app.resources and any(n == "screen_prompt" for (_, n) in app.resources):
        problems.append(Problem("assets", "raw/screen_prompt (a resource)"))
    for p in sorted(app.assets):
        if p.endswith(".md") and (p.startswith("assets/linux/") or p.startswith("assets/linux-edition/")):
            text = app.assets[p]().decode("utf-8", "replace")
            words = [w for w in PLAY_ASSET_WORDS if w in text]
            if words:
                problems.append(Problem("assets", "%s names %s" % (p, ", ".join(words))))
    info.append("assets: %d checked" % len(app.assets))

    downloaded = downloaded_native() if downloaded is None else downloaded
    if not downloaded:
        urls = {s for s in app.all_strings if any(u in s for u in PLAY_DOWNLOAD_URLS)}
        users = app.users(lambda x: x in urls)
        for s in sorted(urls):
            problems.append(Problem("native/download-url", "\"%s\"%s, while Edition.DOWNLOADED_NATIVE is false" % (
                s[:120], (" in " + listing(users[s])) if users.get(s) else "")))
    for where, data in app.libs:
        e = elf_info(data)
        base = os.path.basename(where)
        if (e and e[0] == EM_HEXAGON) or base == HEXAGON_LIB:
            problems.append(Problem("native/hexagon", "%s: a Hexagon (DSP) module" % where))
        if base in PLAY_DOWNLOADED_LIBS and not downloaded:
            problems.append(Problem("native/downloaded", "%s, while Edition.DOWNLOADED_NATIVE is false" % where))
    return problems


def check_mcp(app, info):
    problems = []
    for where, _ in app.libs:
        problems.append(Problem("mcp/lib", where))
    if app.manifest is not None:
        for p in manifest_permissions(app.manifest, MCP_PERMISSIONS):
            problems.append(Problem("mcp/permission", p))
        for tag, c, permission in app.manifest.exported():
            simple = c[len(PKG) + 1:] if c.startswith(PKG + ".") else None
            if simple not in MCP_EXPORTED:
                problems.append(Problem("mcp/exported", "%s %s is exported" % (tag, c)))
            elif MCP_EXPORTED[simple] and permission != MCP_EXPORTED[simple]:
                problems.append(Problem("mcp/exported", "%s %s needs the permission %s" % (tag, c, MCP_EXPORTED[simple])))
    for simple in MCP_CLASSES:
        if app.defined(simple):
            problems.append(Problem("mcp/class", "%s.%s" % (PKG, simple)))
    return problems


def java_names(kind, wanted):
    """The class names of the files in this checkout's folders of that kind whose apps pass wanted."""
    _, _, entries = editions.parse(os.path.join(TOOLS, "editions.list"))
    return {f[:-5] for k, p, apps, _ in entries if k == kind and wanted(apps)
            for _, _, files in os.walk(os.path.join(ROOT, p)) for f in files if f.endswith(".java")}


def check_watch(app, info, release=False, for_debug=None):
    """for_debug: the classes that only a build for testing has, by default those of watch-app/src/debug."""
    problems = [Problem("watch/lib", where) for where, _ in app.libs]
    debuggable = False
    if app.manifest is not None:
        for e in app.manifest.root.iter():
            if e.tag.startswith("uses-permission") and e.get("name") not in [
                    "android.permission." + p for p in WATCH_PERMISSIONS]:
                problems.append(Problem("watch/permission", describe(e, "name")))
        parts = {app.manifest.qualify(e.get("name") or "?"): e for a in app.manifest.root.children if a.tag == "application"
                 for e in a.children if e.tag in Manifest.COMPONENTS + ("activity-alias",)}
        for tag, c, _ in app.manifest.exported():
            actions = [e.get("name") for e in parts[c].iter() if e.tag == "action"]
            if tag not in ("activity", "activity-alias") or not actions or set(actions) - set(WATCH_ACTIONS):
                problems.append(Problem("watch/exported", "%s %s is exported%s" % (
                    tag, c, " for " + ", ".join(sorted(set(actions) - set(WATCH_ACTIONS))) if actions else "")))
        for a in (e for e in app.manifest.root.children if e.tag == "application"):
            if a.get("allowBackup") != "false":
                problems.append(Problem("watch/backup", "allowBackup isn't false"))
            debuggable = a.get("debuggable") == "true"
    names = {c[len(PKG) + 1:].split("$", 1)[0] for c in app.classes if c.startswith(PKG + ".")}
    if for_debug is None:
        for_debug = java_names("java-debug", lambda apps: "watch" in apps)
    if release and debuggable:
        problems.append(Problem("watch/debug", "the app is debuggable"))
    if not debuggable:
        problems += [Problem("watch/debug", "%s.%s is only for a build for testing" % (PKG, c)) for c in sorted(names & for_debug)]
    others = java_names("java", lambda apps: "watch" not in apps)
    problems += [Problem("watch/name", "%s.%s is also a class of another app" % (PKG, c)) for c in sorted(names & others)]
    info.append("watch: %d classes, %s" % (len(names), "debuggable" if debuggable else "not debuggable"))
    return problems


def check_watch_release(app, name, listed=os.path.join(TOOLS, "editions.list")):
    """What Google Play, or an update over the app from GitHub, goes by."""
    if app.manifest is None:
        return [Problem("watch/id", "no manifest")]
    root = app.manifest.root
    with open(os.path.join(ROOT, "app/src/main/java/app/buddy/assistant/BuildInfo.java"), encoding="utf-8") as f:
        code = int(re.search(r"VERSION_CODE = (\d+)", f.read()).group(1)) + editions.code_add(listed, name)
    want = editions.parse(listed)[0][name]
    problems = []
    if root.get("package") != want:
        problems.append(Problem("watch/id", "the id is %s, not %s" % (root.get("package"), want)))
    if root.get("versionCode") != str(code):
        problems.append(Problem("watch/id", "the version code is %s, not %d" % (root.get("versionCode"), code)))
    if name == "watch-play":
        if not any(e.tag == "uses-feature" and e.get("name") == "android.hardware.type.watch" and e.get("required") != "false"
                   for e in root.iter()):
            problems.append(Problem("watch/store", "no required uses-feature android.hardware.type.watch"))
        if not any(e.tag == "meta-data" and e.get("name") == "com.google.android.wearable.standalone" and e.get("value") == "false"
                   for e in root.iter()):
            problems.append(Problem("watch/store", "com.google.android.wearable.standalone isn't false"))
    return problems


def string_hits(strings):
    """string -> [(label, match)] for the play patterns."""
    hits = {}
    for s in strings:
        for label, rx in PLAY_PATTERNS:
            m = rx.search(s)
            if m:
                hits.setdefault(s, []).append((label, m))
    return hits


def play_cert():
    """mcp's Edition.PLAY_CERT, the certificate Google Play signs Buddy Code with; "" until the user has it."""
    with open(os.path.join(ROOT, "mcp-app/src/main/java/app/buddy/assistant/Edition.java"), encoding="utf-8") as f:
        m = re.search(r'\bPLAY_CERT\s*=\s*"([^"]*)"', f.read())
    return m.group(1) if m else ""


def check_mcp_release(app, cert):
    if not re.fullmatch(r"[0-9a-fA-F]{64}", cert):
        return [Problem("mcp/play-cert", "Edition.PLAY_CERT isn't the 64 hex digits of the certificate Google Play signs "
                                         "Buddy Code with: this app wouldn't know the Buddy Code from Google Play")]
    if cert not in app.all_strings:
        return [Problem("mcp/play-cert", "the app doesn't have Edition.PLAY_CERT in its code: it was built before that was set")]
    return []


def read_full_tools():
    path = os.path.join(TOOLS, "full-tools.txt")
    if not os.path.isfile(path):
        return None
    with open(path, encoding="utf-8") as f:
        return {line.split("#", 1)[0].strip() for line in f if line.split("#", 1)[0].strip()}


def play_java_dirs():
    _, _, entries = editions.parse(os.path.join(TOOLS, "editions.list"))
    return [os.path.join(ROOT, p) for k, p, apps, _ in entries
            if k == "java" and "play" in apps and os.path.isdir(os.path.join(ROOT, p))]


def source_line_hits(line):
    return [w for w in PLAY_SOURCE_WORDS if w in line]


def source_hits(dirs):
    out = []
    for d in dirs:
        for dirpath, dirnames, files in os.walk(d):
            dirnames.sort()
            for f in sorted(files):
                if not f.endswith(".java"):
                    continue
                p = os.path.join(dirpath, f)
                with open(p, encoding="utf-8", errors="replace") as fh:
                    for n, line in enumerate(fh, 1):
                        words = source_line_hits(line)
                        if words:
                            out.append("%s:%d: %s" % (os.path.relpath(p, ROOT), n, ", ".join(words)))
    return out


_FRAMEWORK = []


def framework():
    if not _FRAMEWORK:
        _FRAMEWORK.append(Framework())
    return _FRAMEWORK[0]


def run_checks(name, app, allow, sources=True, downloaded=None, idle=None, release=False):
    fw = framework()
    info = []
    problems = check_every(app, name, fw, allow, info, never_runs(name) if idle is None else idle)
    if name == "play":
        problems += check_play(app, info, sources=sources, downloaded=downloaded)
    elif name == "mcp":
        problems += check_mcp(app, info)
    elif name in ("watch", "watch-play"):
        problems += check_watch(app, info, release=release)
    return problems, info


# ----------------------------------------------------------------------------------------------------- the command

def load(inputs):
    app = App()
    for p in inputs:
        app.add(p)
    return app


def list_classes(app):
    """The classes written in the source: synthetic ones (d8's lambda classes, named Outer$N by some d8 versions and
    Outer$$ExternalSyntheticLambdaN by others, and javac's access tags) depend on the compiler."""
    return sorted(c for c, i in app.classes.items() if not i.synthetic and "$$ExternalSynthetic" not in c)


def main(argv):
    opts = {"warn": False, "warn_only": [], "summary": False, "allow": os.path.join(TOOLS, "guard-allow.txt"),
            "sources": True, "list": False, "release": False}
    pos = []
    it = iter(argv)
    for a in it:
        if a == "--warn":
            opts["warn"] = True
        elif a == "--warn-only":
            opts["warn_only"] += [r for r in next(it, "").split(",") if r]
        elif a == "--summary":
            opts["summary"] = True
        elif a == "--allow":
            opts["allow"] = next(it, None)
        elif a == "--no-sources":
            opts["sources"] = False
        elif a == "--release":
            opts["release"] = True
        elif a == "--list-classes":
            opts["list"] = True
        elif a == "--self-test":
            return self_test()
        elif a.startswith("-"):
            print(__doc__.strip(), file=sys.stderr)
            return 2
        else:
            pos.append(a)
    try:
        ids, _, _ = editions.parse(os.path.join(TOOLS, "editions.list"))
    except (OSError, editions.ListError) as e:
        print(e, file=sys.stderr)
        return 2
    name = None
    # (the checkout has a folder play/, the store's texts: only --list-classes takes no app, so there it is an input)
    if pos and pos[0] in ids and not (opts["list"] and os.path.exists(pos[0])):
        name = pos.pop(0)
    if not pos or (name is None and not opts["list"]) or (
            opts["release"] and (name not in ("mcp", "watch", "watch-play") or opts["list"])):
        print(__doc__.strip(), file=sys.stderr)
        return 2
    try:
        app = load(pos)
    except (InputError, OSError, zipfile.BadZipFile, struct.error, IndexError) as e:
        print("guard: %s" % e, file=sys.stderr)
        return 2
    if opts["list"]:
        print("\n".join(list_classes(app)))
        return 0

    problems, info = run_checks(name, app, read_allow(opts["allow"]), sources=opts["sources"], release=opts["release"])
    if opts["release"] and name == "mcp":
        problems += check_mcp_release(app, play_cert())
    elif opts["release"]:
        problems += check_watch_release(app, name)

    def soft(p):
        return opts["warn"] or any(p.rule == r or p.rule.startswith(r + "/") for r in opts["warn_only"])

    fatal = [p for p in problems if not soft(p)]
    print("guard %s: %s" % (name, " ".join(pos)))
    for n in app.notes:
        print("  note: %s" % n)
    if not opts["summary"]:
        print("  read: %s, %d classes (%d dex files, %d class files), %d native libraries, %d assets, %s" % (
            "a manifest" if app.manifest else "no manifest", len(app.classes), app.dex_count, app.class_files,
            len(app.libs), len(app.assets),
            "%d resources" % len(app.resources) if app.resources is not None else "no resource table"))
    if opts["summary"]:
        counts = collections.Counter(p.rule for p in problems)
        if counts:
            print("  " + ", ".join("%s %d" % (r, counts[r]) for r in sorted(counts)))
        for p in sorted(fatal, key=lambda p: p.rule):
            print("  %s: %s" % (p.rule, p.detail))
    else:
        for p in sorted(problems, key=lambda p: p.rule):
            print("  %s%s: %s" % ("" if p in fatal else "(warn) ", p.rule, p.detail))
        for line in info:
            print("  checked %s" % line)
    if not problems:
        print("guard %s: PASS" % name)
        return 0
    if not fatal:
        print("guard %s: %d problems (warn mode, not fatal)" % (name, len(problems)))
        return 0
    print("guard %s: FAIL (%d problems%s)" % (name, len(fatal), ", %d more in warn mode" % (
        len(problems) - len(fatal)) if len(problems) > len(fatal) else ""))
    return 1


# --------------------------------------------------------------------------------------------------- the self-test

FIXTURES = os.path.join(TOOLS, "test", "guard")


def elf(machine, align, is64=True):
    """A minimal ELF shared object with one LOAD segment, for the native rules."""
    if is64:
        head = b"\x7fELF" + bytes([2, 1, 1]) + bytes(9) + struct.pack("<HHIQQQIHHHHHH", 3, machine, 1, 0, 64, 0, 0,
                                                                       64, 56, 1, 64, 0, 0)
        return head + struct.pack("<IIQQQQQQ", 1, 5, 0, 0, 0, 120, 120, align)
    head = b"\x7fELF" + bytes([1, 1, 1]) + bytes(9) + struct.pack("<HHIIIIIHHHHHH", 3, machine, 1, 0, 52, 0, 0, 52,
                                                                   32, 1, 40, 0, 0)
    return head + struct.pack("<IIIIIIII", 1, 0, 0, 0, 84, 84, 5, align)


def self_test():
    """Builds small apps from tools/test/guard and checks that each rule passes or fails as it should, on an APK, on
    an AAB and on a classes folder with the linked resources (as tools/check.sh passes them)."""
    failures = []

    def expect(what, got, want):
        if got != want:
            failures.append("%s: got %s, want %s" % (what, sorted(got) or "{}", sorted(want) or "{}"))

    # strings and source lines
    with open(os.path.join(FIXTURES, "strings.txt"), encoding="utf-8") as f:
        for n, line in enumerate(f, 1):
            line = line.rstrip("\n")
            if not line or line.startswith("#"):
                continue
            kind, _, text = line.partition("\t")
            if kind in ("pass", "fail"):
                hit = bool(string_hits({text})) or any(t in text for t in PLAY_TYPES) or text in PLAY_METHODS
            elif kind in ("source-pass", "source-fail"):
                hit = bool(source_line_hits(text))
            else:
                failures.append("strings.txt:%d: unknown kind %s" % (n, kind))
                continue
            if hit != kind.endswith("fail"):
                failures.append("strings.txt:%d: %r should %s" % (n, text, "fail" if kind.endswith("fail") else "pass"))

    tools = {t: find_tool(t) for t in ("aapt2", "javac", "d8")}
    missing = [t for t, p in tools.items() if not p]
    fw = framework()
    if missing or fw.jar is None:
        print("guard self-test: needs %s" % ", ".join(missing + ([] if fw.jar else ["android.jar (SDK_JAR)"])))
        return 1
    # the fixtures stand for every app, so they are built for the oldest Android any of them runs on
    listed = os.path.join(TOOLS, "editions.list")
    oldest = str(min(editions.min_sdk(listed, a) for a in editions.parse(listed)[0]))
    work = tempfile.mkdtemp(prefix="guard-test-")
    try:
        classes = os.path.join(work, "classes")
        srcs = []
        for dirpath, _, files in os.walk(os.path.join(FIXTURES, "java")):
            srcs += [os.path.join(dirpath, f) for f in files if f.endswith(".java")]
        r = subprocess.run([tools["javac"], "--release", "8", "-nowarn", "-Xlint:none", "-classpath", fw.path, "-d",
                            classes] + sorted(srcs), capture_output=True, text=True)
        if r.returncode:
            print(r.stderr)
            return 1

        def class_set(*names):
            """A folder with the named fixture classes (and their inner classes)."""
            d = os.path.join(work, "set-" + "-".join(n.split(".")[-1] for n in names))
            if os.path.isdir(d):
                return d
            for n in names:
                rel = n.replace(".", "/")
                src = os.path.join(classes, os.path.dirname(rel))
                for f in os.listdir(src):
                    if f == os.path.basename(rel) + ".class" or f.startswith(os.path.basename(rel) + "$"):
                        os.makedirs(os.path.join(d, os.path.dirname(rel)), exist_ok=True)
                        shutil.copy(os.path.join(src, f), os.path.join(d, os.path.dirname(rel), f))
            dex = d + ".dex.d"
            os.makedirs(dex)
            r = subprocess.run([tools["d8"], "--min-api", oldest, "--lib", fw.path, "--output", dex] + [
                os.path.join(dp, f) for dp, _, fs in os.walk(d) for f in fs], capture_output=True, text=True)
            if r.returncode:
                raise InputError("d8: " + r.stderr)
            return d

        base_classes = ("app.buddy.fixture.Home", "app.buddy.fixture.Worker", "app.buddy.fixture.Ping")

        def build(tag, manifest, cls, libs=(), res=None, assets=None):
            """One fixture app in three forms: {"apk": [an APK], "aab": [an AAB], "dir": [the linked resources,
            the classes folder, the native libraries' folder]}."""
            d = os.path.join(work, tag)
            os.makedirs(d)
            link = [tools["aapt2"], "link", "-I", fw.path, "--manifest", os.path.join(FIXTURES, manifest),
                    "--min-sdk-version", oldest, "--target-sdk-version", "36", "-o", os.path.join(d, "base.apk")]
            if res:
                subprocess.run([tools["aapt2"], "compile", "--dir", os.path.join(FIXTURES, res), "-o",
                                os.path.join(d, "res.zip")], check=True, capture_output=True)
                link.append(os.path.join(d, "res.zip"))
            if assets:
                link += ["-A", os.path.join(FIXTURES, assets)]
            subprocess.run(link, check=True, capture_output=True)
            libdir = os.path.join(d, "jniLibs", "arm64-v8a")
            os.makedirs(libdir)
            for lib_name, data in libs:
                with open(os.path.join(libdir, lib_name), "wb") as f:
                    f.write(data)
            dex = os.path.join(class_set(*cls) + ".dex.d", "classes.dex")
            apk = os.path.join(d, "app.apk")
            shutil.copy(os.path.join(d, "base.apk"), apk)
            with zipfile.ZipFile(apk, "a") as z:
                z.write(dex, "classes.dex")
                for lib_name, data in libs:
                    z.writestr("lib/arm64-v8a/" + lib_name, data)
            proto = os.path.join(d, "proto.apk")
            subprocess.run([tools["aapt2"], "convert", "--output-format", "proto", "-o", proto,
                            os.path.join(d, "base.apk")], check=True, capture_output=True)
            aab = os.path.join(d, "app.aab")
            with zipfile.ZipFile(proto) as p, zipfile.ZipFile(aab, "w") as z:
                for n in p.namelist():
                    target = "base/manifest/" + n if n == "AndroidManifest.xml" else "base/" + n
                    z.writestr(target, p.read(n))
                z.write(dex, "base/dex/classes.dex")
                for lib_name, data in libs:
                    z.writestr("base/lib/arm64-v8a/" + lib_name, data)
            return {"apk": [apk], "aab": [aab], "dir": [os.path.join(d, "base.apk"), class_set(*cls),
                                                         os.path.join(d, "jniLibs")]}

        allow_hidden = [("app.buddy.fixture.Hidden", set())]
        stt = ("libbuddystt.so", elf(EM_AARCH64, 0x4000))
        cases = [
            # (name, inputs, allowed classes, {app: the rules it breaks}, what play's problems must say)
            ("clean", build("clean", "ok.xml", base_classes), [], {"play": set(), "github": set(), "mcp": {"mcp/exported"}},
             []),
            ("pm install", build("pm", "ok.xml", base_classes + ("app.buddy.assistant.Shell",)), [],
             {"play": {"code/string", "code/class"}, "github": set(), "mcp": {"mcp/class", "mcp/exported"}},
             ["'pm install|grant|uninstall' in \"pm install -r \" in Shell", "app.buddy.assistant.Shell"]),
            ("accessibility manifest", build("a11y", "a11y.xml", base_classes), [],
             {"play": {"manifest"}, "github": set(), "mcp": {"mcp/exported"}},
             ["permission=android.permission.BIND_ACCESSIBILITY_SERVICE",
              "name=android.accessibilityservice.AccessibilityService", "queries: an intent with category HOME"]),
            ("missing component", build("missing", "missing.xml", base_classes), [],
             {"play": {"components"}, "github": {"components"}, "mcp": {"components", "mcp/exported"}},
             ["activity app.buddy.fixture.Gone is not in the code"]),
            ("undeclared activity", build("undeclared", "ok.xml", base_classes + (
                "app.buddy.fixture.Hidden", "app.buddy.fixture.Opener")), [],
             {"play": {"declared"}, "github": {"declared"}, "mcp": {"declared", "mcp/exported"}},
             ["app.buddy.fixture.Hidden (activity) is loaded as a class constant in app.buddy.fixture.Opener"]),
            ("undeclared activity, allowed", build("allowed", "ok.xml", base_classes + (
                "app.buddy.fixture.Hidden", "app.buddy.fixture.Opener")), allow_hidden,
             {"play": set(), "github": set(), "mcp": {"mcp/exported"}}, []),
            ("internet permission", build("internet", "internet.xml", base_classes), [],
             {"play": set(), "github": set(), "mcp": {"mcp/permission", "mcp/exported"}}, []),
            ("Buddy MCP named", build("named", "named.xml", base_classes, res="named-res", assets="named-assets"), [],
             {"play": {"named"}, "github": set(), "mcp": {"mcp/exported"}},
             ["queries: package name=app.buddy.mcp", "string/connect says 'Buddy MCP'", "string/translated says 'Buddy MCP'",
              "string/open says 'app.buddy.mcp'", "assets/linux/notes.txt names app.buddy.mcp",
              "res/xml/where.xml names app.buddy.mcp"]),
            ("a tool provider's action", build("action", "action.xml", base_classes), [],
             {"play": set(), "github": set(), "mcp": {"mcp/exported"}}, []),
            ("Hexagon module", build("hexagon", "ok.xml", base_classes, libs=[
                ("libdsp_skel.so", elf(EM_HEXAGON, 0x1000, is64=False))]), [],
             {"play": {"native/hexagon"}, "github": set(), "mcp": {"mcp/lib", "mcp/exported"}}, ["libdsp_skel.so: a Hexagon"]),
            ("AArch64 with 4 KB pages", build("aarch64-4k", "ok.xml", base_classes, libs=[
                ("libfour.so", elf(EM_AARCH64, 0x1000))]), [],
             {"play": {"native/16k"}, "github": {"native/16k"}, "mcp": {"native/16k", "mcp/lib", "mcp/exported"}},
             ["libfour.so: LOAD p_align 0x1000"]),
            ("AArch64 with 16 KB pages", build("aarch64-16k", "ok.xml", base_classes, libs=[
                ("libsixteen.so", elf(EM_AARCH64, 0x4000))]), [],
             {"play": set(), "github": set(), "mcp": {"mcp/lib", "mcp/exported"}}, []),
            ("downloaded native", build("stt", "ok.xml", base_classes, libs=[stt]), [],
             {"play": {"native/downloaded"}, "github": set(), "mcp": {"mcp/lib", "mcp/exported"}}, ["libbuddystt.so"]),
            ("downloaded engine's address", build("engine-url", "ok.xml", base_classes + (
                "app.buddy.fixture.Fetcher",)), [],
             {"play": {"native/download-url"}, "github": set(), "mcp": {"mcp/exported"}},
             ["ggml-org/llama.cpp/releases/download/b1/x.tar.gz\" in app.buddy.fixture.Fetcher",
              "k2-fsa/sherpa-onnx/releases/download/v1/x.tar.bz2\" in app.buddy.fixture.Fetcher"]),
            ("screen resources and agent text", build("res", "ok.xml", base_classes, res="res", assets="assets"), [],
             {"play": {"resources", "assets"}, "github": set(), "mcp": {"mcp/exported"}},
             ["string/bubble_close", "xml/accessibility_config", "string/hint: its text says 'accessibility service'",
              "assets/linux/android-app/SKILL.md names install_apk"]),
        ]
        for title, forms, allow, want, says in cases:
            for form, inputs in sorted(forms.items()):
                app = load(inputs)
                for name, rules in sorted(want.items()):
                    problems, _ = run_checks(name, app, allow, sources=False, downloaded=False)
                    expect("%s (%s, %s)" % (title, name, form), {p.rule for p in problems}, rules)
                    if name == "play":
                        text = "\n".join(p.detail for p in problems)
                        for s in says:
                            if s not in text:
                                failures.append("%s (play, %s): no problem says %r in:\n%s" % (title, form, s, text))
        # a class that never runs in the app may load what isn't declared, but no other class may
        app = load(build("idle", "ok.xml", base_classes + ("app.buddy.fixture.Hidden", "app.buddy.fixture.Opener"))["apk"])
        for idle, want in (({"app.buddy.fixture.Opener"}, {"mcp/exported"}),
                           ({"app.buddy.fixture.Home"}, {"declared", "mcp/exported"})):
            problems, _ = run_checks("mcp", app, [], idle=idle)
            expect("undeclared activity, never run: %s (mcp, apk)" % sorted(idle), {p.rule for p in problems}, want)
        # what other apps may reach of Buddy MCP: its four parts by their names, and nothing else
        parts = tuple(PKG + "." + c for c in MCP_EXPORTED) + ("app.buddy.fixture.Ping",)
        for tag, manifest, want in (("mcp-four", "mcp.xml", []),
                                    ("mcp-fifth", "mcp-fifth.xml", ["receiver app.buddy.fixture.Ping is exported"]),
                                    ("mcp-open", "mcp-open.xml", ["service %s.McpAccessService needs the permission "
                                                                  "android.permission.BIND_ACCESSIBILITY_SERVICE" % PKG])):
            for form, inputs in sorted(build(tag, manifest, parts).items()):
                problems, _ = run_checks("mcp", load(inputs), [], idle=set())
                expect("exported parts: %s (%s)" % (manifest, form), {(p.rule, p.detail) for p in problems},
                       {("mcp/exported", d) for d in want})
        # a release needs Google Play's certificate, and in the app itself
        app = load(build("release", "mcp.xml", parts)["apk"])
        for cert, want in (("", {"mcp/play-cert"}), ("5d9a", {"mcp/play-cert"}), ("0g" * 32, {"mcp/play-cert"}),
                           ("ab" * 32, {"mcp/play-cert"})):
            expect("release with PLAY_CERT %r" % cert, {p.rule for p in check_mcp_release(app, cert)}, want)
        app.all_strings = set(app.all_strings) | {"ab" * 32}
        expect("release with PLAY_CERT in the code", {p.rule for p in check_mcp_release(app, "ab" * 32)}, set())
        # the watch app: its permissions, what others may reach of it, and what only a build for testing has
        for tag, manifest, want in (("watch-ok", "watch.xml", set()),
                                    ("watch-bad", "watch-bad.xml", {"watch/permission", "watch/exported", "watch/backup"})):
            for form, inputs in sorted(build(tag, manifest, base_classes).items()):
                problems, _ = run_checks("watch", load(inputs), [])
                expect("the watch app: %s (%s)" % (manifest, form), {p.rule for p in problems}, want)
                said = sorted(p.detail for p in problems if p.rule == "watch/exported")
                if want and said != ["activity app.buddy.fixture.Home is exported for android.intent.action.VIEW",
                                     "receiver app.buddy.fixture.Ping is exported"]:
                    failures.append("the watch app: what is exported (%s): %s" % (form, said))
        app = load(build("watch-shell", "watch.xml", base_classes + ("app.buddy.assistant.Shell",), libs=[stt])["apk"])
        expect("the watch app with a class of another", {p.rule for p in check_watch(app, [])}, {"watch/lib", "watch/name"})
        expect("the watch app with a class for testing", {p.rule for p in check_watch(app, [], for_debug={"Shell"})},
               {"watch/lib", "watch/name", "watch/debug"})
        app = load(build("watch-debug", "watch-debug.xml", base_classes)["apk"])
        for release, want in ((False, set()), (True, {"watch/debug"})):
            expect("a debuggable watch app, release %s" % release,
                   {p.rule for p in check_watch(app, [], release=release, for_debug={"Shell"})}, want)
        # what only counts once it goes out: the id, the version code, and for Google Play that it's a watch's
        with open(os.path.join(ROOT, "app/src/main/java/app/buddy/assistant/BuildInfo.java"), encoding="utf-8") as f:
            code = int(re.search(r"VERSION_CODE = (\d+)", f.read()).group(1))
        for tag, name, package, plus, feature, alone, want in (
                ("good", "watch-play", "app.buddy.code", 1000000, "", "false", set()),
                ("github", "watch", "app.buddy.watch", 0, "", "false", set()),
                ("swapped", "watch-play", "app.buddy.watch", 0, "", "false", {"watch/id"}),
                ("phone-code", "watch-play", "app.buddy.code", 0, "", "false", {"watch/id"}),
                ("optional", "watch-play", "app.buddy.code", 1000000, ' android:required="false"', "false", {"watch/store"}),
                ("alone", "watch-play", "app.buddy.code", 1000000, "", "true", {"watch/store"})):
            made = os.path.join(work, "watch-%s.xml" % tag)
            with open(made, "w", encoding="utf-8") as f:
                f.write("""<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="%s" android:versionCode="%d">
                    <uses-feature android:name="android.hardware.type.watch"%s />
                    <application android:allowBackup="false" android:hasCode="false"><meta-data
                        android:name="com.google.android.wearable.standalone" android:value="%s" /></application>
                    </manifest>""" % (package, code + plus, feature, alone))
            for form, inputs in sorted(build("watch-release-" + tag, made, base_classes).items()):
                expect("a watch app to release: %s (%s)" % (tag, form),
                       {p.rule for p in check_watch_release(load(inputs), name)}, want)
        if never_runs("github") or PKG + ".BuddyCore" not in never_runs("mcp") or never_runs("mcp") & {
                PKG + ".ScreenService", PKG + ".Edition"}:
            failures.append("never_runs: app/src/main's classes, for mcp only")
        # where the app may download native code, the same libraries and addresses are allowed
        app = load(build("allowed-native", "ok.xml", base_classes + ("app.buddy.fixture.Fetcher",), libs=[stt])["apk"])
        problems, _ = run_checks("play", app, [], sources=False, downloaded=True)
        expect("downloaded native code allowed (play, apk)", {p.rule for p in problems}, set())
        # what the problems say: the class a string is in, and nothing about 'npm install'
        app = load(build("detail", "ok.xml", base_classes + ("app.buddy.assistant.Shell",))["apk"])
        problems, _ = run_checks("play", app, [], sources=False, downloaded=False)
        text = "\n".join(p.detail for p in problems)
        if "'pm install|grant|uninstall'" not in text or " in Shell" not in text or "npm install" in text:
            failures.append("pm install: the problem should name Shell and not npm install:\n" + text)
        if list_classes(load(forms["apk"])) != list_classes(load([forms["dir"][1]])):
            failures.append("--list-classes: the APK and the classes folder list different classes")
    except (subprocess.CalledProcessError, InputError) as e:
        failures.append("building the fixtures: %s %s" % (e, getattr(e, "stderr", b"") or ""))
    finally:
        shutil.rmtree(work, ignore_errors=True)
    for f in failures:
        print("FAIL " + f)
    print("guard self-test: %s" % ("PASS" if not failures else "FAIL (%d)" % len(failures)))
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
