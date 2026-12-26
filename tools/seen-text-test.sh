#!/usr/bin/env bash
# What a card shows of a text with characters that nobody sees or that turn the order round (SeenText), on a computer, and
# that text in every language stays as it was written.
#   tools/seen-text-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/SeenText.java tools/SeenTextTest.java
java -cp "$out" app.buddy.assistant.SeenTextTest
