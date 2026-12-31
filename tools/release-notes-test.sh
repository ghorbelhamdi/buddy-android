#!/usr/bin/env bash
# How the update sheet cuts a release's notes into rows (ReleaseNotes), on a computer.
#   tools/release-notes-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/full/java/app/buddy/assistant/ReleaseNotes.java tools/ReleaseNotesTest.java
java -cp "$out" app.buddy.assistant.ReleaseNotesTest
