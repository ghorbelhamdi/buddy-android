#!/usr/bin/env bash
# What a backup leaves out of incognito chats (BackupPlan, PrivateSeen) and how a restore puts its chats in place
# (ChatsSwap), on a computer: chats of every kind, what becomes private meanwhile, and a restore cut off at each step, and
# what a restore keeps of the memory skill.
#   tools/backup-plan-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
src=app/src/main/java/app/buddy/assistant
mkdir "$out/classes" "$out/files"
javac -encoding UTF-8 -d "$out/classes" $src/BackupPlan.java $src/PrivateSeen.java $src/ChatsSwap.java tools/BackupPlanTest.java
java -cp "$out/classes" app.buddy.assistant.BackupPlanTest "$out/files"
