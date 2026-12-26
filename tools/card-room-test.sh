#!/usr/bin/env bash
# What gives way in a chat when a card that waits doesn't fit its page (CardRoom), on a computer.
#   tools/card-room-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/CardRoom.java tools/CardRoomTest.java
java -cp "$out" app.buddy.assistant.CardRoomTest
