#!/usr/bin/env bash
# When the screen is kept on and dimmed while Qwen4 works (EngineScreen), on a computer.
#   tools/enginescreen-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/EngineScreen.java tools/EngineScreenTest.java
java -cp "$out" app.buddy.assistant.EngineScreenTest
