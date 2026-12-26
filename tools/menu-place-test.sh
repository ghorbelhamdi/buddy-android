#!/usr/bin/env bash
# Where the bubble's menu goes (MenuPlace): on the screen whatever the actions and the bubble's place, on a computer.
#   tools/menu-place-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/full/java/app/buddy/assistant/MenuPlace.java tools/MenuPlaceTest.java
java -cp "$out" app.buddy.assistant.MenuPlaceTest
