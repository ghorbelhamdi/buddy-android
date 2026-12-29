#!/usr/bin/env bash
# Conversation-organisation Projects layout and inclusion rules (ProjectsLayout): shortcut label vs icon-only at
# narrow widths and font scales, 48dp touch target, project chat inclusion, Add chats eligibility, ordering.
#   tools/projects-layout-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/full/java/app/buddy/assistant/ProjectsLayout.java tools/ProjectsLayoutTest.java
java -cp "$out" app.buddy.assistant.ProjectsLayoutTest
