#!/usr/bin/env bash
# What goes from the top of the bubble's list in a long chat, and where "Show earlier messages" goes on (OldRows), on a
# computer.
#   tools/old-rows-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/full/java/app/buddy/assistant/OldRows.java tools/OldRowsTest.java
java -cp "$out" app.buddy.assistant.OldRowsTest
