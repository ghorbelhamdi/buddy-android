#!/usr/bin/env bash
# The order a risky screen action is decided in (ApprovalOrder) on a computer: the Smart reviewer, the approval given
# just before, the chat's run rule, then the card, and what each of them covers.
#   tools/approvals-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/ApprovalOrder.java tools/ApprovalsTest.java
java -cp "$out" app.buddy.assistant.ApprovalsTest
