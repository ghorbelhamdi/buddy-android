#!/usr/bin/env bash
# The automatic cleanup of the download caches (CachePolicy: what it removes, in which order, when it stops) and the
# readings of Buddy's size (StoragePlan), on a computer.
#   tools/maintenance-test.sh     needs a JDK (javac and java, 11 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
java=app/src/main/java/app/buddy/assistant
javac -encoding UTF-8 -d "$out" $java/CachePolicy.java $java/StoragePlan.java tools/PolicyTest.java tools/PlanTest.java
java -cp "$out" app.buddy.assistant.PlanTest
java -cp "$out" app.buddy.assistant.PolicyTest "$out/files"
