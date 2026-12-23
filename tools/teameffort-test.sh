#!/usr/bin/env bash
# The effort of each member of a chat's team (TeamEffort): kept through save and load, dropped where a new model lacks
# the level, and what a member never picked for works on.
#   tools/teameffort-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" tools/test/json/org/json/*.java app/src/main/java/app/buddy/assistant/TeamEffort.java \
  tools/TeamEffortTest.java
java -cp "$out" app.buddy.assistant.TeamEffortTest
