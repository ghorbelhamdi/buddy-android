#!/usr/bin/env bash
# Pause and Stop (RunControl) on a computer, with a fake clock: Stop's 60 s refusal, the browser's pause holding tool
# calls and giving PAUSED after 45 s, resume and Stop releasing them, and a pause nobody ends running out after 5 min, also when the phone slept.
#   tools/runcontrol-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/RunControl.java tools/RunControlTest.java
java -cp "$out" app.buddy.assistant.RunControlTest
