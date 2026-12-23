#!/usr/bin/env bash
# When type_text pastes a second time into a web page's field (PasteAgain), on a computer: only when nothing at all came
# of the first paste.
#   tools/pasteagain-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/screen/java/app/buddy/assistant/PasteAgain.java tools/PasteAgainTest.java
java -cp "$out" app.buddy.assistant.PasteAgainTest
