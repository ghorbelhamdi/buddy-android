#!/usr/bin/env bash
# The model files users add themselves (Gguf), on a computer: which are taken, why the others aren't, that a hostile one
# costs neither memory (Java gets 48 MB here) nor time, and that Cancel doesn't wait for the app one comes from (OtherApp).
#   tools/gguf-test.sh [<file.gguf>...]     needs a JDK (javac and java, 8 or newer); with files it says what it reads in them
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/{Gguf,LinuxPath,OtherApp}.java tools/GgufTest.java
java -Xmx48m -cp "$out" app.buddy.assistant.GgufTest "$@"
