#!/usr/bin/env bash
# When "Can't reach <service>" adds that the VPN is off (VpnHint, #156).
#   tools/vpnhint-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/VpnHint.java tools/VpnHintTest.java
java -cp "$out" app.buddy.assistant.VpnHintTest
