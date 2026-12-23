#!/usr/bin/env bash
# Which phone commands are refused (ShellGuard) and which apps count as Buddy's own (Ids), with the full Buddy's real list
# of its apps. And that no screen, rule, notification or picture check goes back to knowing only the app it runs in.
#   tools/shell-guard-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
list=$(grep -E '^ *static final String\[\] OWN_APPS = ' app/src/full/java/app/buddy/assistant/Edition.java)
mkdir "$out/src"
printf 'package app.buddy.assistant;\nfinal class Edition {\n%s\n}\n' "$list" > "$out/src/Edition.java"
javac -encoding UTF-8 -d "$out" "$out/src/Edition.java" app/src/main/java/app/buddy/assistant/Ids.java \
  app/src/full/java/app/buddy/assistant/ShellGuard.java tools/ShellGuardTest.java
java -cp "$out" app.buddy.assistant.ShellGuardTest
main=app/src/main/java/app/buddy/assistant screen=app/src/screen/java/app/buddy/assistant
for f in "$main"/{Tools,WebPlaces,StepLog,PhoneTools,NotificationWatcher,RulesActivity,WebSettings}.java; do
  grep -q 'Ids\.ours(' "$f" || { echo "FAIL $f doesn't ask Ids.ours"; exit 1; }
  if grep -nE 'equals\(([a-z]+\.)?getPackageName\(\)\)' "$f" | grep -v '!pkg\.equals(s\.getPackageName())'; then
    echo "FAIL $f compares with one app only: use Ids.ours"; exit 1
  fi
done
grep -q 'Ids\.ours(best) && !Prefs\.agentsTapBuddy' "$screen/ScreenTools.java" &&
  grep -q 'Ids\.ours(to\.activityInfo\.packageName)' "$screen/ScreenTools.java" || { echo "FAIL open_app or open_url"; exit 1; }
echo "own-app checks: OK"
