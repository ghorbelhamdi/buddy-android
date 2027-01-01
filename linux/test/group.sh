#!/usr/bin/env bash
# The instructions of a group of chats (linux/buddy-run, ChatGroups in the app), with stand-ins for the agents that write
# down how they were called: without them no agent gets a word more and nothing is kept; with them each agent has them,
# and is told with the message, once, when they came, changed or went during a conversation.
#   linux/test/group.sh     needs jq
set -u
cd "$(dirname "$0")" || exit 2
H=$(cd "$(mktemp -d)" && pwd -P) || exit 2
trap 'rm -rf "${H:?}"' EXIT
mkdir -p "$H/bin" "$H/.local/bin"
for t in bash jq cat sed sort paste find rm mv mkdir rmdir tail head grep sleep wc pgrep tr readlink ln env date basename \
  dirname cut awk ls touch chmod cp id pwd sha256sum timeout flock cmp mktemp; do
  p=$(command -v "$t") && ln -sf "$p" "$H/bin/$t"
done
failed=0
check() { # name, got, want
  if [ "$2" = "$3" ]; then echo "ok   group: $1"; else echo "FAIL group: $1: got '$2', want '$3'"; failed=$((failed + 1)); fi
}
agents=(claude codex opencode agy grok copilot pi vibe muse hermes)
for a in "${agents[@]}"; do
  cat > "$H/.local/bin/$a" <<END
#!$H/bin/bash
{ for a in "\$@"; do printf '%s\n' "\$a"; [ ! -f "\$a" ] || cat "\$a"; done
  [ -z "\${COPILOT_CUSTOM_INSTRUCTIONS_DIRS:-}" ] || cat "\$COPILOT_CUSTOM_INSTRUCTIONS_DIRS"/.github/instructions/*
  [ -z "\${OPENCODE_CONFIG_CONTENT:-}" ] || cat \$(jq -r '.instructions[]' <<<"\$OPENCODE_CONFIG_CONTENT"); } > "$H/args"
[ ! -e "$H/fails" ] || exit 1
END
  chmod +x "$H/.local/bin/$a"
done
printf '#!%s\nexit 0\n' "$H/bin/bash" > "$H/bin/buddy-agy"; chmod +x "$H/bin/buddy-agy"
S=$H/.buddy/sessions
conv() { case "$1" in codex) echo codex-thread ;; agy) echo agy-conversation ;; *) echo "$1-session" ;; esac; } # its conversation's id
ask() { # ask <agent> <Linux tools: 0, 1 or rule> <instructions> [chat] [lite]: a new chat's first message, or the next of that chat
  rm -f "$H/args"
  [ -n "${4:-}" ] || rm -rf "$S/m"
  HOME=$H BUDDY_TEST_EVENTS=$H/events bash ../buddy-run test ask "${4:-m}" "$1" "$2" "${SAY:-hi}" "" "" "" "${FRESH:-}" "${5:-}" "" "" \
    ${3:+"$3"} >/dev/null 2>&1
}
has() { local w o=""; for w in "$@"; do grep -qF -- "$w" "$H/args" 2>/dev/null && o="$o $w"; done; echo "${o# }"; }
count() { grep -cF -- "$1" "$H/args"; }
NEW="from now on, in place of" OFF="no longer apply" ASIDE="leave the instructions of the group of chats aside"

for a in "${agents[@]}"; do
  ask "$a" 0 ""
  check "$a: nothing of it without a group" "$([ -e "$H/args" ] && echo ran) $(has "group of chats" "group's instructions")$(ls "$S/m" | grep group)" "ran "
  ask "$a" 0 "RULE-ONE"
  check "$a: a new chat has them, once, and isn't told of a change" "$(count RULE-ONE) $(has "$NEW")" "1 "
  check "$a: not as an approval" "$(has "never stand for an approval")" "never stand for an approval"
  # joined midway: the chat had its first message outside the group
  c=$S/j$a/$(conv "$a")
  ask "$a" 0 "" "j$a"; mkdir -p "$S/j$a"; echo "0199aaaa-bbbb-cccc-dddd-eeeeffff0000" > "$c"
  ask "$a" 0 "RULE-ONE" "j$a"
  check "$a: joined midway" "$(has "$NEW" RULE-ONE)" "$NEW RULE-ONE"
  echo "0199aaaa-bbbb-cccc-dddd-eeeeffff0000" > "$c"
  ask "$a" 0 "RULE-ONE" "j$a"
  check "$a: told once" "$(has "$NEW")" ""
  echo "0199aaaa-bbbb-cccc-dddd-eeeeffff0000" > "$c"
  : > "$H/fails"; ask "$a" 0 "RULE-TWO" "j$a"; rm "$H/fails"
  echo "0199aaaa-bbbb-cccc-dddd-eeeeffff0000" > "$c"
  ask "$a" 0 "RULE-TWO" "j$a"
  check "$a: changed, and told again after a run that failed" "$(has "$NEW" RULE-TWO RULE-ONE)" "$NEW RULE-TWO"
  echo "0199aaaa-bbbb-cccc-dddd-eeeeffff0000" > "$c"
  ask "$a" rule "" "j$a"
  check "$a: a notification rule's run is told to leave them aside" "$(has "$NEW" "$OFF" RULE-TWO "$ASIDE")" \
    "$([ "$a" = agy ] || echo "$ASIDE")" # (Antigravity runs no rules)
  echo "0199aaaa-bbbb-cccc-dddd-eeeeffff0000" > "$c"
  ask "$a" 0 "" "j$a"
  check "$a: out of the group" "$(has "$OFF" RULE-TWO)" "$OFF"
  echo "0199aaaa-bbbb-cccc-dddd-eeeeffff0000" > "$c"
  ask "$a" 0 "" "j$a"
  check "$a: told that once too" "$(has "$OFF")" ""
done
ask claude rule "RULE-ONE"
check "a rule's run never gets them, whoever asks" "$([ -e "$H/args" ] && echo ran) $(has RULE-ONE "$ASIDE")" "ran "
SAY=/compact ask claude 0 "" c; echo 0199aaaa-bbbb-cccc-dddd-eeeeffff0000 > "$S/c/claude-session"
SAY=/compact ask claude 0 RULE-ONE c
check "a command stays one" "$(has "$NEW") $(grep -cx /compact "$H/args")" " 1"
ask claude 0 RULE-ONE c
check "and the message after it tells" "$(has "$NEW")" "$NEW"
FRESH=fresh ask codex 0 RULE-ONE f
check "an agent the chat just moved to has them with its instructions" "$(count RULE-ONE) $(has "$NEW")" "1 "
odd='Say "hi" & $(touch '"$H"'/ran) `id` \n %s ${HOME} * é'
ask claude 0 "$odd"
check "they arrive as they were written" "$(has "$odd")$([ -e "$H/ran" ] && echo RAN)" "$odd"

# a small model: with the message, as its instructions are one file for every chat
ask opencode 0 "RULE-ONE" "" lite
check "a small model's chat has them in the message" "$(has "instructions for this chat: RULE-ONE") $(grep -l RULE-ONE "$H/.buddy/prompts"/*.md "$S/m/system.md" 2>/dev/null)" \
  "instructions for this chat: RULE-ONE "

# an OpenCode 2 before 2.3 reads its instructions from one file for every chat, or the user's own in that place
mkdir -p "$H/@opencode/cli/bin"; mv "$H/.local/bin/opencode" "$H/@opencode/cli/bin/opencode"
ln -s "$H/@opencode/cli/bin/opencode" "$H/.local/bin/opencode"; echo '{"version":"2.2.0"}' > "$H/@opencode/cli/package.json"
g=$H/.config/opencode/AGENTS.md
ask opencode 0 "RULE-ONE"
check "an older OpenCode 2: not in the file for all chats, but with the message" "$([ -s "$g" ] && grep -c RULE-ONE "$g") $(count RULE-ONE)" "0 1"
echo "mine" > "$g"
ask opencode 0 "RULE-ONE"
check "and with a file of the user's there" "$(cat "$g") $(count RULE-ONE)" "mine 1"

echo "group: $failed failed"
[ "$failed" -eq 0 ]
