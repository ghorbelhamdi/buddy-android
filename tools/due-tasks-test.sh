#!/usr/bin/env bash
# Scheduled tasks that wait for their start (DueTasks) on a computer: how long each reason holds one up, a task due again
# while it waits, what a restart of Buddy keeps, and a time of day that a time zone change brings a second time.
#   tools/due-tasks-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/DueTasks.java tools/DueTasksTest.java
java -cp "$out" app.buddy.assistant.DueTasksTest
