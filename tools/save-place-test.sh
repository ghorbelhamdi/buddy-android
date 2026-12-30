#!/usr/bin/env bash
# Where save_to_downloads puts a file, and that it never leaves Downloads/Buddy.
#   tools/save-place-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/SavePlace.java tools/SavePlaceTest.java
java -cp "$out" app.buddy.assistant.SavePlaceTest
