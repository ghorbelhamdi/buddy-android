#!/usr/bin/env bash
# What an agent is told of a chat it takes over or of its team (ChatWords), and what the reviewer of its steps is asked
# (ReviewWords): no text in there passes for another speaker's or for the user's own.
#   tools/chat-words-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
src=app/src/main/java/app/buddy/assistant
javac -encoding UTF-8 -d "$out" tools/test/untrusted/android/content/Context.java tools/test/untrusted/app/buddy/assistant/BuddyApp.java \
  $src/Untrusted.java $src/LinuxPath.java $src/ChatWords.java $src/ReviewWords.java tools/ChatWordsTest.java
java -cp "$out" app.buddy.assistant.ChatWordsTest
