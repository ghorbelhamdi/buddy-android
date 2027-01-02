#!/usr/bin/env bash
# What a web step gave (WebFound: Claude Code's list, the background browser's page, the helper's form) and a turn's
# search as the chat shows it (WebRun), on a computer.
#   tools/web-found-test.sh     needs a JDK (javac and java, 11 or newer)
# It takes the org.json that tools/mcp-wire-test.sh fetches from Maven Central.
set -eu
cd "$(dirname "$0")/.."
jar=${XDG_CACHE_HOME:-$HOME/.cache}/buddy-tests/json-20240303.jar
[ -f "$jar" ] || bash tools/mcp-wire-test.sh
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -cp "$jar" -d "$out" app/src/main/java/app/buddy/assistant/WebFound.java \
  app/src/main/java/app/buddy/assistant/WebRun.java tools/WebFoundTest.java
java -cp "$out:$jar" app.buddy.assistant.WebFoundTest
