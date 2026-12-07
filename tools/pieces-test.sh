#!/usr/bin/env bash
# SpeechPieces (Parakeet's pieces of a long dictation) on a computer: where a dictation is cut, and that nothing is lost.
#   tools/pieces-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/SpeechPieces.java tools/SpeechPiecesTest.java
java -cp "$out" app.buddy.assistant.SpeechPiecesTest
