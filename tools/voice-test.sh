#!/usr/bin/env bash
# Voice input's own rules on a computer: when the microphone's loudness says the user stopped talking (EndOfSpeech),
# which words Claude Code's screen holds while it takes dictation (ClaudePrompt), and the composer mic's rules
# (MicRules), the words before a pause that the phone's recognizer forgets (HeardWords), one listening over several of its
# runs (PhoneParts), and the languages offered (SpokenLanguages).
#   tools/voice-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
J=app/src/main/java/app/buddy/assistant
javac -encoding UTF-8 -d "$out" $J/EndOfSpeech.java $J/ClaudePrompt.java $J/MicRules.java $J/HeardWords.java \
  $J/PhoneParts.java $J/SpokenLanguages.java tools/VoiceTest.java
java -cp "$out" app.buddy.assistant.VoiceTest
