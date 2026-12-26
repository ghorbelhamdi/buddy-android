#!/usr/bin/env bash
# What still comes of a chat's run that is over (RunEnds), on a computer: it doesn't stop or end the next one.
#   tools/runends-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/RunEnds.java tools/RunEndsTest.java
java -cp "$out" app.buddy.assistant.RunEndsTest
