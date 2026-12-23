#!/usr/bin/env bash
# How the agents' prompts are put together from a base and the parts an app has (PromptParts), on a computer.
#   tools/promptparts-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/PromptParts.java tools/PromptPartsTest.java
java -cp "$out" app.buddy.assistant.PromptPartsTest
