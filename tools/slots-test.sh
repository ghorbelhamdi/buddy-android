#!/usr/bin/env bash
# A model on this phone on llama.cpp: what its server's /slots answer and log say it is doing (SlotProgress), and #194's
# clock that began again every few seconds.
#   tools/slots-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/SlotProgress.java tools/SlotsTest.java
java -cp "$out" app.buddy.assistant.SlotsTest
