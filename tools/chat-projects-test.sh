#!/usr/bin/env bash
# Conversation-organisation Projects store (ChatProjects): CRUD, UUID stability, one-project membership, restart
# persistence, pruning, corrupt recovery, rollback, upgrade safety and backup/restore filtering.
#   tools/chat-projects-test.sh     needs a JDK (javac and java, 8 or newer) and curl the first time
set -eu
cd "$(dirname "$0")/.."
sum=3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed
cache=${XDG_CACHE_HOME:-$HOME/.cache}/buddy-tests
jar=$cache/json-20240303.jar
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
right() { echo "$sum  $1" | sha256sum -c - >/dev/null 2>&1; }
if ! right "$jar"; then
  curl -fsSL -o "$out/json.jar" https://repo1.maven.org/maven2/org/json/json/20240303/json-20240303.jar
  right "$out/json.jar" || { echo "org.json from Maven Central isn't the file this test knows" >&2; exit 1; }
  mkdir -p "$cache"
  mv "$out/json.jar" "$jar"
fi
main=app/src/main/java/app/buddy/assistant
javac -encoding UTF-8 -cp "$jar" -d "$out" "$main/ChatProjects.java" tools/ChatProjectsTest.java
java -cp "$out:$jar" app.buddy.assistant.ChatProjectsTest
