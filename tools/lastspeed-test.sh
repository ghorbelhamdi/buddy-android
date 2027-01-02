#!/usr/bin/env bash
# How fast a model on this phone last wrote and read, from its server's log (LastSpeed).
#   tools/lastspeed-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/LastSpeed.java tools/LastSpeedTest.java
java -cp "$out" app.buddy.assistant.LastSpeedTest
