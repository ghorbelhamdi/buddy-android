#!/usr/bin/env bash
# When an answer from an approval card's notice counts (NoticeAnswer), and which notices get a Reply and where what is
# written there goes (NoticeReply).
#   tools/notice-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/Notice{Answer,Reply}.java \
  tools/NoticeTest.java tools/NoticeReplyTest.java
java -cp "$out" app.buddy.assistant.NoticeTest
java -cp "$out" app.buddy.assistant.NoticeReplyTest
