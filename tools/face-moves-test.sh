#!/usr/bin/env bash
# How Buddy's own face moves on the bubble (FaceMoves): never off the drawing, and no more frames than it needs.
#   tools/face-moves-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/full/java/app/buddy/assistant/FaceMoves.java tools/FaceMovesTest.java
java -cp "$out" app.buddy.assistant.FaceMovesTest
