#!/usr/bin/env bash
# The file or the command a model writes, out of its answer as it passes through Buddy (LiveCalls.java), on a computer.
#   tools/live-calls-test.sh     needs a JDK (javac and java, 11 or newer)
# It takes the org.json that tools/mcp-wire-test.sh fetches from Maven Central.
set -eu
cd "$(dirname "$0")/.."
jar=${XDG_CACHE_HOME:-$HOME/.cache}/buddy-tests/json-20240303.jar
[ -f "$jar" ] || bash tools/mcp-wire-test.sh
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -cp "$jar" -d "$out" app/src/main/java/app/buddy/assistant/LiveCalls.java tools/LiveCallsTest.java
java -cp "$out:$jar" app.buddy.assistant.LiveCallsTest
