#!/usr/bin/env bash
# On which Wi-Fi access points Wireless debugging is switched on again (DebugRetry).
#   tools/retry-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/full/java/app/buddy/assistant/DebugRetry.java tools/RetryTest.java
java -cp "$out" app.buddy.assistant.RetryTest
