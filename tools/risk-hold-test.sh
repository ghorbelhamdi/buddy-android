#!/usr/bin/env bash
# The risky steps that wait for Buddy Code's answer in Buddy MCP (RiskHold), on a computer with a fake clock: who may
# answer, once, and for how long; what ends the wait; and which changes of the button or the texts beside it (RowText)
# mean that it isn't what the user said yes to any more.
#   tools/risk-hold-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
pair=app/src/pair/java/app/buddy/assistant mcp=mcp-app/src/main/java/app/buddy/assistant
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/RunControl.java \
  app/src/screen/java/app/buddy/assistant/RowText.java "$pair"/McpProtocol.java "$pair"/McpPipe.java "$pair"/McpOutbox.java \
  "$mcp"/McpSession.java "$mcp"/RiskHold.java tools/RiskHoldTest.java
java -cp "$out" app.buddy.assistant.RiskHoldTest
