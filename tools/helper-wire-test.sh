#!/usr/bin/env bash
# What Buddy and background mode's helper say to each other (HelperWire), both ends on a computer: neither does anything
# for, or believes, somebody who doesn't know the key, and the key is never sent.
#   tools/helper-wire-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/full/java/app/buddy/assistant/HelperWire.java tools/HelperWireTest.java
java -Dfile.encoding=UTF-8 -cp "$out" app.buddy.assistant.HelperWireTest
