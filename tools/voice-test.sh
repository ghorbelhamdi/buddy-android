#!/usr/bin/env bash
# Voice input's own rules on a computer: when the microphone's loudness says the user stopped talking (EndOfSpeech),
# and which words Claude Code's screen holds while it takes dictation (ClaudePrompt).
#   tools/voice-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
J=app/src/main/java/app/buddy/assistant
javac -encoding UTF-8 -d "$out" $J/EndOfSpeech.java $J/ClaudePrompt.java tools/VoiceTest.java
java -cp "$out" app.buddy.assistant.VoiceTest
