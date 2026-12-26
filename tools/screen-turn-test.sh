#!/usr/bin/env bash
# Who may use the phone's own screen while a scheduled task works beside another chat (ScreenTurn), on a computer.
#   tools/screen-turn-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/ScreenTurn.java tools/ScreenTurnTest.java
java -cp "$out" app.buddy.assistant.ScreenTurnTest
