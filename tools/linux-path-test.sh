#!/usr/bin/env bash
# Links in Buddy's Linux and the app's own reading and writing there (LinuxPath), in a folder made here.
#   tools/linux-path-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
J=app/src/main/java/app/buddy/assistant
javac -encoding UTF-8 -d "$out/classes" $J/LinuxPath.java tools/LinuxPathTest.java
mkdir "$out/files"
java -cp "$out/classes" app.buddy.assistant.LinuxPathTest "$out/files"
# every other place of the app that opens a file of Buddy's Linux does it through LinuxPath (or, for the folders the
# user looks at, FilePlaces): no stream straight on a path below Linux.root
bad=$(grep -rnE '(FileOutputStream|FileInputStream|FileWriter|RandomAccessFile|readAllBytes|createNewFile)\(.*Linux\.root\(' app/src --include=*.java || true)
[ -z "$bad" ] || { echo "FAIL opened without LinuxPath:"; echo "$bad"; exit 1; }
