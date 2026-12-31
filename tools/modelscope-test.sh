#!/usr/bin/env bash
# Where ModelScope has the models Buddy offers (ModelScope), on a computer: each address is one version of a repository
# there, and each checksum is one of a file Buddy offers.
#   tools/modelscope-test.sh [live]      needs a JDK (javac and java, 11 or newer); live: asks the site for each file too
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/ModelScope.java tools/ModelScopeTest.java
java -Xmx128m -cp "$out" app.buddy.assistant.ModelScopeTest "$@"
