#!/usr/bin/env bash
# The name the user gives the assistant, as it is kept: a short plain line, or none.
#   tools/assistant-name-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/AssistantName.java tools/AssistantNameTest.java
java -cp "$out" app.buddy.assistant.AssistantNameTest
