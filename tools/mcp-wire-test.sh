#!/usr/bin/env bash
# Buddy Code's half of the connection to Buddy MCP (McpWire) against a Buddy MCP made for the test, on a computer with a
# fake clock: what becomes of a call when the other app doesn't answer, dies, is full, has no access or was removed.
#   tools/mcp-wire-test.sh     needs a JDK (javac and java, 8 or newer), and curl the first time
# Neither Java nor android.jar's stubs have a working org.json, so it takes the one from Maven Central, checked by its
# SHA-256 and kept in ${XDG_CACHE_HOME:-~/.cache}/buddy-tests. It is only for the test, never in an app.
set -eu
cd "$(dirname "$0")/.."
sum=3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed
cache=${XDG_CACHE_HOME:-$HOME/.cache}/buddy-tests
jar=$cache/json-20240303.jar
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
right() { echo "$sum  $1" | sha256sum -c - >/dev/null 2>&1; }
if ! right "$jar"; then
  curl -fsSL -o "$out/json.jar" https://repo1.maven.org/maven2/org/json/json/20240303/json-20240303.jar
  right "$out/json.jar" || { echo "org.json from Maven Central isn't the file this test knows" >&2; exit 1; }
  mkdir -p "$cache"
  mv "$out/json.jar" "$jar"
fi
mkdir "$out/src" "$out/classes"
echo 'package app.buddy.assistant; final class BuildInfo { static final String VERSION = "1"; static final int VERSION_CODE = 1; }' \
  >"$out/src/BuildInfo.java"
main=app/src/main/java/app/buddy/assistant pair=app/src/pair/java/app/buddy/assistant
javac -encoding UTF-8 -cp "$jar" -d "$out/classes" "$out/src/BuildInfo.java" "$main"/RunControl.java "$main"/ToolMerge.java "$main"/Risk.java \
  "$pair"/McpProtocol.java "$pair"/McpPipe.java "$pair"/McpOutbox.java mcp-app/src/main/java/app/buddy/assistant/McpSession.java \
  mcp-app/src/main/java/app/buddy/assistant/RiskHold.java \
  $(find app/src/play/java -name CallTable.java) app/src/play/java/app/buddy/assistant/McpWire.java app/src/play/java/app/buddy/assistant/LentControl.java \
  tools/McpWireTest.java
java -cp "$jar:$out/classes" app.buddy.assistant.McpWireTest
