#!/usr/bin/env bash
# "Mute apps on hidden screens" (issue #121) on a computer: what Buddy makes of each `cmd appops` answer, that an app it
# muted is put back to "allow" (never to an explicit "default"), and the one-time repair's reading of query-op.
#   tools/mute-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/HiddenMuteOps.java tools/HiddenMuteTest.java
java -cp "$out" app.buddy.assistant.HiddenMuteTest
