#!/usr/bin/env bash
# Report under a reply (Buddy Code): the queue of reports that still have to go out (ReportQueue), and its requests to the
# real function that takes them (report-endpoint/), which runs on this machine meanwhile.
#   tools/report-test.sh     needs a JDK (javac and java, 8 or newer) and Node.js
set -eu
cd "$(dirname "$0")/.."
node report-endpoint/test.mjs
out=$(mktemp -d)
server=
trap '[ -z "$server" ] || kill "$server"; rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/play/java/app/buddy/assistant/ReportQueue.java tools/ReportQueueTest.java
node report-endpoint/local.mjs >"$out/url" &
server=$!
for _ in $(seq 50); do [ -s "$out/url" ] && break; sleep 0.1; done
java -cp "$out" app.buddy.assistant.ReportQueueTest "$(cat "$out/url")"
