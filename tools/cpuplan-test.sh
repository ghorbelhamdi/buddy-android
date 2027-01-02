#!/usr/bin/env bash
# Which cores a llama.cpp model on the phone's CPU works on (CpuPlan), on a computer.
#   tools/cpuplan-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/CpuPlan.java tools/CpuPlanTest.java
java -cp "$out" app.buddy.assistant.CpuPlanTest
