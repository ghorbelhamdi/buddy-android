#!/usr/bin/env bash
# The header of a SKILL.md (SkillText): the skill's name and description, however the file writes them.
#   tools/skill-text-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/SkillText.java tools/SkillTextTest.java
java -cp "$out" app.buddy.assistant.SkillTextTest
