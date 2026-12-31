#!/usr/bin/env bash
# What a chat's line says while Claude Code waits to try a failed request again, and until when.
#   tools/apiretry-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/ApiRetry.java tools/ApiRetryTest.java
java -cp "$out" app.buddy.assistant.ApiRetryTest
