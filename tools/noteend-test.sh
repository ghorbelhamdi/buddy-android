#!/usr/bin/env bash
# What becomes of messages the user added while the agent worked (NoteEnd), on a computer: after Stop, after Send now,
# after a run that ended by itself or that Auto hands on, and where Send now is offered.
#   tools/noteend-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/NoteEnd.java tools/NoteEndTest.java
java -cp "$out" app.buddy.assistant.NoteEndTest
