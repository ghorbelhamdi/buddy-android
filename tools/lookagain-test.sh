#!/usr/bin/env bash
# When Buddy MCP looks at the screen once more before it refuses a touch (LookAgain), on a computer: once, not after a
# question or a touch, and not when the app in front is busy.
#   tools/lookagain-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/screen/java/app/buddy/assistant/LookAgain.java tools/LookAgainTest.java
java -cp "$out" app.buddy.assistant.LookAgainTest
