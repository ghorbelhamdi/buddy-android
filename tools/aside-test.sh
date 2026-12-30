#!/usr/bin/env bash
# Buddy stepping aside for an app that refuses to open beside it (Aside), on a computer: when the user has left that app
# (AsideWatch, with a made-up clock), that the helper refuses every command meanwhile but the few it must do (a new one
# in Shell.java that is on neither list fails here), that a tool call is held again after its last wait, that no text for
# chats has the app's name, Android's list of accessibility services taken apart and put together again, and the other
# decisions (AsideRules).
#   tools/aside-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
src=app/src/full/java/app/buddy/assistant
javac -encoding UTF-8 -d "$out" $src/AsideWatch.java $src/AsideRules.java tools/AsideTest.java
java -cp "$out" app.buddy.assistant.AsideTest
