#!/usr/bin/env bash
# The power of background mode's hidden screens (issue #91) on a computer: when the helper makes one through a virtual
# device, what Buddy reads in the helper's answers, when the phone's own screen is turned on for a run, and the
# association a virtual device needs, against a stand-in for each Android version's `cmd companiondevice`.
#   tools/displaypower-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
src=app/src/full/java/app/buddy/assistant
javac -encoding UTF-8 -d "$out" $src/DisplayPower.java $src/ShellAssociation.java tools/DisplayPowerTest.java
java -cp "$out" app.buddy.assistant.DisplayPowerTest
