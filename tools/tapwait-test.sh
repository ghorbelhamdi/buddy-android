#!/usr/bin/env bash
# The wait for the user's tap that lets Buddy open a screen from the background (TapWait).
#   tools/tapwait-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/TapWait.java tools/TapWaitTest.java
java -cp "$out" app.buddy.assistant.TapWaitTest
