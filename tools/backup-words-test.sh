#!/usr/bin/env bash
# What Buddy's settings hold of its chats, as a backup takes it (BackupWords): nothing of an incognito chat. And a
# backup's chats as a restore puts them on the phone (BackupChats), from any version.
#   tools/backup-words-test.sh     needs a JDK (javac and java, 8 or newer)
# It takes the org.json that tools/mcp-wire-test.sh fetches from Maven Central.
set -eu
cd "$(dirname "$0")/.."
jar=${XDG_CACHE_HOME:-$HOME/.cache}/buddy-tests/json-20240303.jar
[ -f "$jar" ] || bash tools/mcp-wire-test.sh
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -cp "$jar" -d "$out" app/src/main/java/app/buddy/assistant/BackupWords.java \
  app/src/main/java/app/buddy/assistant/BackupChats.java tools/BackupWordsTest.java
java -cp "$out:$jar" app.buddy.assistant.BackupWordsTest
