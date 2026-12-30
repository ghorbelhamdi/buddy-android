#!/usr/bin/env bash
# The memory skill that comes with Buddy (Skills): off until it is switched on, its text kept up to date as it is, on or
# off, also after a restore; a skill of the user's own by that name is left alone.
#   tools/skills-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
src=app/src/main/java/app/buddy/assistant
mkdir "$out/classes" "$out/files"
javac -encoding UTF-8 -d "$out/classes" $(find tools/test/skills -name '*.java') \
  $src/LinuxPath.java $src/SkillText.java $src/Skills.java tools/SkillsTest.java
java -cp "$out/classes" app.buddy.assistant.SkillsTest "$out/files" linux/memory/SKILL.md
