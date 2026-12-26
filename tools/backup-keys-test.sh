#!/usr/bin/env bash
# Which settings a restore takes from a backup (BackupKeys), against the ones Buddy has (Prefs): a new one that is on
# neither list fails here.
#   tools/backup-keys-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
src=app/src/main/java/app/buddy/assistant
javac -encoding UTF-8 -d "$out" $src/BackupKeys.java tools/BackupKeysTest.java
java -cp "$out" app.buddy.assistant.BackupKeysTest $src/Prefs.java
