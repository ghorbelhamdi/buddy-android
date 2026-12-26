#!/usr/bin/env bash
# The names a paired computer's sessions give their hidden screens (OutsideSlot, #213): the key, the limit, a freed place,
# and the minute after a Stop.
#   tools/outsideslot-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/OutsideSlot.java tools/OutsideSlotTest.java
java -cp "$out" app.buddy.assistant.OutsideSlotTest
