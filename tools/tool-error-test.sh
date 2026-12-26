#!/usr/bin/env bash
# What an agent is told of a tool that failed (ToolError) on a computer: never just "null", and no tool's answer is put
# together from an error's own words alone, which may be missing.
#   tools/tool-error-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/ToolError.java tools/ToolErrorTest.java
java -cp "$out" app.buddy.assistant.ToolErrorTest
if grep -nE '"(Error|FAILED): " \+ e\.getMessage\(\)' app/src/*/java/app/buddy/assistant/*.java \
    mcp-app/src/main/java/app/buddy/assistant/*.java; then
  echo "FAIL an error without a message would read \"null\" there (ToolError.said)"
  exit 1
fi
