#!/usr/bin/env bash
# For whom a run works (RunKind) on a computer: a notification rule's run and Check again are told apart from the user's
# own, and stay so over a restart of Buddy. And that the tools that are off in both ask for both, not for the rule alone.
#   tools/run-kind-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/RunKind.java tools/RunKindTest.java
java -cp "$out" app.buddy.assistant.RunKindTest
if grep -nE 'if \(.*\b(ruleRun\(|call\.rule\b|c\.rule\)).*return .*(Not (available|run|saved)|isn.t available)' \
    app/src/*/java/app/buddy/assistant/*.java; then
  echo "FAIL a tool that is off in a rule's run is on in Check again (Triggers.othersRun, ScreenCall.others)"
  exit 1
fi
if ! grep -q 'c\.others ? safety\.guardLink(' app/src/screen/java/app/buddy/assistant/ScreenTools.java; then
  echo "FAIL a link that asks in a rule's run opens without asking in Check again (ScreenTools.openUrlChecked)"
  exit 1
fi
