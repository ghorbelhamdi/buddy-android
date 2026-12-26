#!/usr/bin/env bash
# How a llama.cpp model slows down and pauses on a hot phone (HeatBrake), on a computer.
#   tools/heatbrake-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/HeatBrake.java tools/HeatBrakeTest.java
java -cp "$out" app.buddy.assistant.HeatBrakeTest
