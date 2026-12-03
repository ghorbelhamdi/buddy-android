#!/usr/bin/env bash
# MathText (formulas in the chat, issue #110) on a computer: what is a formula, what stays text, what the engine gets.
#   tools/math-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/MathText.java tools/MathTextTest.java
java -cp "$out" app.buddy.assistant.MathTextTest
