#!/usr/bin/env bash
# Which apps may use the screen through Buddy MCP (PairBook), on a computer: certificates, a new install, pairing again,
# a certificate that changed, and which request the pairing dialog may show.
#   tools/pairs-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/pair/java/app/buddy/assistant/CallerRules.java \
  mcp-app/src/main/java/app/buddy/assistant/PairBook.java tools/PairsTest.java
java -cp "$out" app.buddy.assistant.PairsTest
