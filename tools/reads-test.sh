#!/usr/bin/env bash
# What each chat last read of its screen (Reads.java), on a computer.
#   tools/reads-test.sh     needs a JDK (javac and java)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/screen/java/app/buddy/assistant/Reads.java tools/ReadsTest.java
java -cp "$out" app.buddy.assistant.ReadsTest
