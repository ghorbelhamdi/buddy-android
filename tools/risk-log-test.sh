#!/usr/bin/env bash
# Buddy MCP's list of the risky steps that were done after a yes (RiskLog), on a computer: the last 50, without what was
# typed, the private parts of a link, or anything of an incognito chat.
#   tools/risk-log-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
mcp=mcp-app/src/main/java/app/buddy/assistant
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/RunControl.java "$mcp"/RiskHold.java \
  "$mcp"/RiskLog.java tools/RiskLogTest.java
java -cp "$out" app.buddy.assistant.RiskLogTest
