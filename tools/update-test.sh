#!/usr/bin/env bash
# An agent's update or install: the share, the bytes, the speed and "waiting" Buddy shows, from what the update printed.
#   tools/update-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/UpdateProgress.java tools/UpdateTest.java
java -cp "$out" app.buddy.assistant.UpdateTest
