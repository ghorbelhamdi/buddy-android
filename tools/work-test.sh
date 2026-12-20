#!/usr/bin/env bash
# How the chat's live window reads commands, changes and outputs (WorkText.java), on a computer.
#   tools/work-test.sh     needs a JDK (javac and java)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/WorkText.java tools/WorkTextTest.java
java -cp "$out" app.buddy.assistant.WorkTextTest
