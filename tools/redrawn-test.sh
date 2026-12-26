#!/usr/bin/env bash
# Which new element may stand in for one an app drew again since read_screen (Redrawn.java), on a computer.
#   tools/redrawn-test.sh     needs a JDK (javac and java)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/screen/java/app/buddy/assistant/Redrawn.java tools/RedrawnTest.java
java -cp "$out" app.buddy.assistant.RedrawnTest
