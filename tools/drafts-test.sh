#!/usr/bin/env bash
# Whose words are in the bubble's message box when another chat's card takes the panel over (Drafts), on a computer:
# words, a quote or a half-typed answer wait with their chat and come back with it.
#   tools/drafts-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/Drafts.java tools/DraftsTest.java
java -cp "$out" app.buddy.assistant.DraftsTest
