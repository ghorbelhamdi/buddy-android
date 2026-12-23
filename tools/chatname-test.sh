#!/usr/bin/env bash
# A chat's name from what the small-jobs model answered: a short plain line, or none.
#   tools/chatname-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/ChatName.java tools/ChatNameTest.java
java -cp "$out" app.buddy.assistant.ChatNameTest
