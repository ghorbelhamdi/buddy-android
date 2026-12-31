#!/usr/bin/env bash
# What counts as a yes or a no said to an approval card, in every language of the app.
#   tools/spoken-answer-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/SpokenAnswer.java tools/SpokenAnswerTest.java
java -cp "$out" app.buddy.assistant.SpokenAnswerTest
