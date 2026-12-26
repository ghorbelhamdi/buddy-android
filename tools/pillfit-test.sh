#!/usr/bin/env bash
# The chat header's pills: which keep their words at which width, and that all of them always fit.
#   tools/pillfit-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/PillFit.java tools/PillFitTest.java
java -cp "$out" app.buddy.assistant.PillFitTest
