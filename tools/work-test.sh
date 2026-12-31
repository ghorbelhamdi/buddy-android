#!/usr/bin/env bash
# How the chat's live window reads commands, changes and outputs (WorkText.java), and what a web step says, finds and
# keeps (Work.java, with the few classes of Android's and Buddy's it needs made here), on a computer.
#   tools/work-test.sh     needs a JDK (javac and java, 11 or newer) and python3
# It takes the org.json that tools/mcp-wire-test.sh fetches from Maven Central.
set -eu
cd "$(dirname "$0")/.."
jar=${XDG_CACHE_HOME:-$HOME/.cache}/buddy-tests/json-20240303.jar
[ -f "$jar" ] || bash tools/mcp-wire-test.sh
main=app/src/main/java/app/buddy/assistant
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
mkdir "$out/src" "$out/classes"
python3 - "$main" "$out/src" <<'EOF'
import re, sys
import xml.etree.ElementTree as ET

main, out = sys.argv[1:]
hub = open(main + "/ChatHub.java", encoding="utf-8").read()
work = open(main + "/Work.java", encoding="utf-8").read()
# (ChatHub's own describeTool, with what comes after it to the file's end)
say = hub[hub.index("    static String describeTool(String name, JSONObject in) {"):]
texts = {}
for e in ET.parse("app/src/main/res/values/strings.xml").getroot():
    t = "".join((e.find("item") if e.tag == "plurals" else e).itertext()) if e.tag in ("string", "plurals") else ""
    texts[e.tag, e.get("name")] = re.sub(r"\\(.)", r"\1", t)
r, words, n = {"string": "", "plurals": ""}, "", 0
for kind, name in sorted(set(re.findall(r"R\.(string|plurals)\.(\w+)", work + say))):
    n += 1
    r[kind] += "static final int %s = %d; " % (name, n)
    words += 'T.put(%d, "%s");\n' % (n, texts[kind, name].replace("\\", "\\\\").replace('"', '\\"').replace("\n", " "))


def write(name, text, package="app.buddy.assistant"):
    open(out + "/" + name + ".java", "w", encoding="utf-8").write("package " + package + ";\n" + text)


write("R", "final class R { static final class string { %s } static final class plurals { %s } }" % (r["string"], r["plurals"]))
write("BuddyApp", """final class BuddyApp {
    static final java.util.Map<Integer, String> T = new java.util.HashMap<>();
    static { %s }
    static String str(int id, Object... a) { return a.length == 0 ? T.get(id) : String.format(T.get(id), a); }
    static android.content.Context context() { return new android.content.Context(); }
}""" % words)
write("ChatHub", """import org.json.JSONArray;
import org.json.JSONObject;
final class ChatHub {
    static final String TOOL_PREFIX = "mcp__phone__";
""" + say)
write("Triggers", "final class Triggers { static String appName(android.content.Context c, String s) { return s; } }")
write("Team", 'final class Team { static final String UNTOLD = "?"; }')
write("BuddyCore", 'final class BuddyCore { static final String NOT_STARTED = "NOT STARTED: "; }')
write("Tools", "final class Tools { static String providerStep(String n, org.json.JSONObject in, boolean full) { return null; } }")
write("SystemClock", "public final class SystemClock { public static long elapsedRealtime() { return 1000; } }", "android.os")
write("Context", """public class Context {
    public java.io.File getFilesDir() { return new java.io.File("/nonexistent"); }
    public android.content.res.Resources getResources() { return new android.content.res.Resources(); }
    public String getString(int id, Object... a) { return ""; }
}""", "android.content")
write("Resources", "public class Resources { public String getQuantityString(int id, int n, Object... a) { return String.valueOf(n); } }",
      "android.content.res")
EOF
javac -encoding UTF-8 -cp "$jar" -d "$out/classes" "$out"/src/*.java "$main"/Work.java "$main"/WorkText.java "$main"/WebFound.java \
  tools/WorkTextTest.java tools/WorkStepTest.java
java -cp "$out/classes" app.buddy.assistant.WorkTextTest
java -cp "$out/classes:$jar" app.buddy.assistant.WorkStepTest
