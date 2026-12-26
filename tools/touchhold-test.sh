#!/usr/bin/env bash
# The redraw held while a finger is on a screen (TouchHold): never under the finger, always after it, and after its tap.
#   tools/touchhold-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/TouchHold.java tools/TouchHoldTest.java
java -cp "$out" app.buddy.assistant.TouchHoldTest
