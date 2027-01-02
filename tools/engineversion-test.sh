#!/usr/bin/env bash
# Which llama.cpp the models on this phone run on (EngineVersion), on a computer: what is taken as a version, that no address
# leads elsewhere, what is made of GitHub's answers, and which errors are the version's fault.
#   tools/engineversion-test.sh [live]     needs a JDK (javac and java, 11 or newer); with live it asks GitHub too
# It takes the org.json that tools/mcp-wire-test.sh fetches from Maven Central.
set -eu
cd "$(dirname "$0")/.."
jar=${XDG_CACHE_HOME:-$HOME/.cache}/buddy-tests/json-20240303.jar
[ -f "$jar" ] || bash tools/mcp-wire-test.sh
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
mkdir "$out/src" # (the full Buddy's; in Buddy Code there is no address in it)
echo 'package app.buddy.assistant; final class Edition { static final boolean DOWNLOADED_NATIVE = true; }' >"$out/src/Edition.java"
javac -encoding UTF-8 -cp "$jar" -d "$out" app/src/main/java/app/buddy/assistant/{EngineVersion,EngineTurn}.java "$out/src/Edition.java" tools/EngineVersionTest.java
java -Xmx256m -cp "$out:$jar" app.buddy.assistant.EngineVersionTest "$@"
