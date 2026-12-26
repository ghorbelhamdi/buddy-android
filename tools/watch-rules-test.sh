#!/usr/bin/env bash
# What a watch is shown and may do, how its messages go once, the words of what is said to it, what waits to be sent to it,
# and when a run's end needs a notice (WatchRules).
#   tools/watch-rules-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/watch/java/app/buddy/assistant/WatchWire.java \
  app/src/main/java/app/buddy/assistant/WatchRules.java app/src/main/java/app/buddy/assistant/MicRules.java tools/WatchRulesTest.java
java -cp "$out" app.buddy.assistant.WatchRulesTest
