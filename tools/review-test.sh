#!/usr/bin/env bash
# The manual storage review rules (ReviewPolicy: what may be offered, never sources or keys) and the order of a
# manual run (ReviewSequence: only when idle, and only after its backup succeeded), on a computer.
#   tools/review-test.sh     needs a JDK (javac and java, 11 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
java=app/src/main/java/app/buddy/assistant
javac -encoding UTF-8 -d "$out" $java/ReviewPolicy.java $java/ReviewSequence.java tools/ReviewPolicyTest.java tools/ReviewSequenceTest.java
java -cp "$out" app.buddy.assistant.ReviewPolicyTest
java -cp "$out" app.buddy.assistant.ReviewSequenceTest
