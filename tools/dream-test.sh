#!/usr/bin/env bash
# Dream's words: which messages it asks about, the model's answer, and Buddy's memory notes (DreamWork), on a computer.
#   tools/dream-test.sh     needs a JDK (javac and java, 8 or newer)
# It takes the org.json that tools/mcp-wire-test.sh fetches from Maven Central.
set -eu
cd "$(dirname "$0")/.."
jar=${XDG_CACHE_HOME:-$HOME/.cache}/buddy-tests/json-20240303.jar
[ -f "$jar" ] || bash tools/mcp-wire-test.sh
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -cp "$jar" -d "$out" app/src/main/java/app/buddy/assistant/HindsightWire.java app/src/main/java/app/buddy/assistant/DreamWork.java tools/DreamTest.java
java -cp "$out:$jar" app.buddy.assistant.DreamTest
