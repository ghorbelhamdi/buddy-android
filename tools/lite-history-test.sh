#!/usr/bin/env bash
# Lite chats' history in words only (LiteHistory) on a computer: a made-up on-phone chat goes in, and what the model
# would get comes out, checked for the words and the order, and for no step, narration or element id.
#   tools/lite-history-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
src=app/src/main/java/app/buddy/assistant
javac -encoding UTF-8 -d "$out" "$src/LiteHistory.java" tools/LiteHistoryTest.java
java -cp "$out" app.buddy.assistant.LiteHistoryTest
