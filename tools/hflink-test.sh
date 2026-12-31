#!/usr/bin/env bash
# Links to models on Hugging Face (HfLink), on a computer: which are taken, that none leads to another site, and what is
# made of the site's answers, good ones and hostile ones.
#   tools/hflink-test.sh [<link>...]     needs a JDK (javac and java, 11 or newer); with links it asks the site and says what is there
# It takes the org.json that tools/mcp-wire-test.sh fetches from Maven Central.
set -eu
cd "$(dirname "$0")/.."
jar=${XDG_CACHE_HOME:-$HOME/.cache}/buddy-tests/json-20240303.jar
[ -f "$jar" ] || bash tools/mcp-wire-test.sh
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -cp "$jar" -d "$out" app/src/main/java/app/buddy/assistant/{Gguf,HfLink}.java tools/HfLinkTest.java
java -Xmx256m -cp "$out:$jar" app.buddy.assistant.HfLinkTest "$@"
