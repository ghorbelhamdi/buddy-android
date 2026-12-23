#!/usr/bin/env bash
# When a preload of the model on this phone makes room for another model (EngineTurn), on a computer: a chat's own load
# is never given up, and a model that answers a chat never stopped.
#   tools/engineturn-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/EngineTurn.java tools/EngineTurnTest.java
java -cp "$out" app.buddy.assistant.EngineTurnTest
