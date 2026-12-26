#!/usr/bin/env bash
# What a chat's next message runs on while an agent picked at work waits (NextAgent): the model list shows and sets that.
#   tools/nextagent-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/NextAgent.java tools/NextAgentTest.java
java -cp "$out" app.buddy.assistant.NextAgentTest
