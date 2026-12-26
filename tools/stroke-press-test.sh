#!/usr/bin/env bash
# Which swipes and scrolls press what they start on, so that they are judged like a tap (StrokePress), and how long an OK
# for a screen that can't be read holds (BlindTaps), on a computer.
#   tools/stroke-press-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/screen/java/app/buddy/assistant/{StrokePress,BlindTaps}.java tools/StrokePressTest.java
java -cp "$out" app.buddy.assistant.StrokePressTest
