#!/usr/bin/env bash
# How the licences sheet reads third_party/README.md (ThirdParty), on a computer: its table and the text around it.
#   tools/third-party-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/ThirdParty.java tools/ThirdPartyTest.java
java -cp "$out" app.buddy.assistant.ThirdPartyTest
