#!/usr/bin/env bash
# A long run of a lite chat kept inside its model's window (OldResults), on a computer: a run with the sizes of one that
# ended with "exceeds the available context size" goes on to its end, between a stand-in for the engine and one for
# OpenCode, and what may be replaced in a request, and when, is checked.
#   tools/old-results-test.sh     needs a JDK (javac and java, 11 or newer)
# It takes the org.json that tools/mcp-wire-test.sh fetches from Maven Central.
set -eu
cd "$(dirname "$0")/.."
jar=${XDG_CACHE_HOME:-$HOME/.cache}/buddy-tests/json-20240303.jar
[ -f "$jar" ] || bash tools/mcp-wire-test.sh
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -cp "$jar" -d "$out" app/src/main/java/app/buddy/assistant/OldResults.java tools/OldResultsTest.java
java -cp "$out:$jar" app.buddy.assistant.OldResultsTest
