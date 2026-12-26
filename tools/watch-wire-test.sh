#!/usr/bin/env bash
# What a watch and the phone say to each other (WatchWire), both ends on a computer over two pipes: pairing and its code,
# the proof of the key, sealed frames, and what becomes of bytes that were changed, repeated, sent back or cut off.
#   tools/watch-wire-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/watch/java/app/buddy/assistant/WatchWire.java tools/WatchWireTest.java
java -cp "$out" app.buddy.assistant.WatchWireTest
