#!/usr/bin/env bash
# Who may send Buddy MCP a message (CallerRules), on a computer: the known app with a known certificate, and nobody else.
#   tools/caller-rules-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/pair/java/app/buddy/assistant/CallerRules.java tools/CallerRulesTest.java
java -cp "$out" app.buddy.assistant.CallerRulesTest
