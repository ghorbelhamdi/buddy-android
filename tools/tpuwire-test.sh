#!/usr/bin/env bash
# What OpenCode asks, as the Pixel's TPU engine takes it, and its answers back (TpuWire), on a computer.
#   tools/tpuwire-test.sh     needs a JDK (javac and java, 8 or newer)
# It takes the org.json that tools/mcp-wire-test.sh fetches from Maven Central.
set -eu
cd "$(dirname "$0")/.."
jar=${XDG_CACHE_HOME:-$HOME/.cache}/buddy-tests/json-20240303.jar
[ -f "$jar" ] || bash tools/mcp-wire-test.sh
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -cp "$jar" -d "$out" app/src/full/java/app/buddy/assistant/TpuWire.java \
  app/src/main/java/app/buddy/assistant/LastSpeed.java \
  app/src/main/java/app/buddy/assistant/SlotProgress.java tools/TpuWireTest.java
java -cp "$out:$jar" app.buddy.assistant.TpuWireTest
