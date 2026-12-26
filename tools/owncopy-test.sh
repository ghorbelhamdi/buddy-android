#!/usr/bin/env bash
# When the agent may read the clipboard without a card (OwnCopy), on a computer: only what its own last tap copied in
# an app the user trusts. And when it may tap an app's Paste without one (PasteOk).
#   tools/owncopy-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/{OwnCopy,PasteOk}.java tools/OwnCopyTest.java
java -cp "$out" app.buddy.assistant.OwnCopyTest
