#!/usr/bin/env bash
# The memory skill (linux/memory, linux/buddy-run), with stand-ins for the agents that write down how they were called:
# off, no agent gets a word more than without the skill; on, each gets the main note as it is now; an incognito chat is
# told to leave it alone, and a notification rule's run gets nothing of it.
#   linux/test/memory.sh     needs jq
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
  if [ "$2" = "$3" ]; then echo "ok   memory: $1"; else echo "FAIL memory: $1: got '$2', want '$3'"; failed=$((failed + 1)); fi
}
agents=(claude codex opencode agy grok copilot pi vibe muse hermes)
for a in "${agents[@]}"; do
  # (a prompt goes to some in a file; Codex names its thread, so its next message goes on with it)
  cat > "$H/.local/bin/$a" <<END
#!$H/bin/bash
{ for a in "\$@"; do printf '%s\n' "\$a"; [ ! -f "\$a" ] || cat "\$a"; done
  [ -z "\${COPILOT_CUSTOM_INSTRUCTIONS_DIRS:-}" ] || cat "\$COPILOT_CUSTOM_INSTRUCTIONS_DIRS"/.github/instructions/*
  [ -z "\${OPENCODE_CONFIG_CONTENT:-}" ] || { cat \$(jq -r '.instructions[]' <<<"\$OPENCODE_CONFIG_CONTENT"); echo "\$OPENCODE_CONFIG_CONTENT"; }
  [ $a != agy ] || cat "\$HOME/.gemini/antigravity-cli/settings.json"; } > "$H/args"
[ $a != codex ] || echo '{"type":"thread.started","thread_id":"0199aaaa-bbbb-cccc-dddd-eeeeffff0000"}'
END
  chmod +x "$H/.local/bin/$a"
done
printf '#!%s\nexit 0\n' "$H/bin/bash" > "$H/bin/buddy-agy"; chmod +x "$H/bin/buddy-agy"
K=$H/.agents/skills/memory N=$H/.buddy/work/buddy-memory
ask() { # ask <agent> <Linux tools: 0, 1 or rule> [incognito] [lite] [chat]: a new chat's first message, or the next of that chat
  rm -f "$H/args"
  [ -n "${5:-}" ] || rm -rf "$H/.buddy/sessions/m"
  HOME=$H BUDDY_TEST_EVENTS=$H/events bash ../buddy-run test ask "${5:-m}" "$1" "$2" "${SAY:-hi}" "" "" "" "" "${4:-}" "" "${3:-}" >/dev/null 2>&1
}
has() { local w o=""; for w in "$@"; do grep -qF -- "$w" "$H/args" 2>/dev/null && o="$o $w"; done; echo "${o# }"; }
# every agent's arguments and files, with and without Linux tools and in an incognito chat
all() {
  local a d i
  for a in "${agents[@]}"; do for d in 0 1; do for i in "" 1; do
    ask "$a" "$d" "$i"
    echo "== $a $d $i"
    sed -E 's/buddy-([a-z-]+)-[0-9]{9,}/buddy-\1-now/g' "$H/args" 2>/dev/null || echo "not run"
    ls "$H/.buddy/sessions/m"
  done; done; done
}

all > "$H/none"
check "each agent ran" "$(grep -c '^== ' "$H/none") $(grep -c '^not run$' "$H/none")" "40 0"
mkdir -p "$K"; cp ../memory/SKILL.md "$K/SKILL.md.off"
all > "$H/off"
check "off: not a word more to any agent" "$(diff "$H/none" "$H/off" | head -5)" ""
check "and no folder for notes" "$([ -e "$N" ] && echo made)" ""
printf -- '---\nname: memory\ndescription: My own\n---\nDo.\n' > "$K/SKILL.md"; rm "$K/SKILL.md.off"
ask claude 1
check "a skill of the user's own by that name" "$(has "main.md" "$N")" ""

cp ../memory/SKILL.md "$K/SKILL.md"
ask claude 0
check "on, nothing saved yet" "$(has "(nothing saved yet)") $(ls -d "$N")" "(nothing saved yet) $N"
check "and an empty main note, no error for the agent that reads it" "$([ -f "$N/main.md" ] && wc -c < "$N/main.md")" "0"
echo "- TEA-NOTE" > "$N/main.md"
for a in "${agents[@]}"; do for d in 0 1; do
  ask "$a" "$d"
  check "$a, Linux tools $d: the main note" "$(has TEA-NOTE "$K/SKILL.md")" "TEA-NOTE $K/SKILL.md"
  ask "$a" "$d" 1
  check "$a, Linux tools $d, incognito: only to leave it alone" "$(has TEA-NOTE "an incognito chat saves nothing")" "an incognito chat saves nothing"
done; done
for a in claude codex opencode grok copilot pi vibe muse hermes; do
  ask "$a" rule
  check "$a, a notification rule's run: nothing" "$([ -e "$H/args" ] && echo ran) $(has TEA-NOTE buddy-memory)" "ran "
done

ask claude 0
check "Claude Code may write there without Linux tools" "$(has "Edit(/$N/**)" "only there")" "Edit(/$N/**) only there"
check "and nowhere else" "$(grep -cE '^(Edit|Write|Bash)' "$H/args")" 1
ask claude 0 1
check "not in an incognito chat" "$(has "(/$N")" ""
ask agy 0
check "Antigravity may read there, and the skill" "$(has "read_file($N)" "read_file($K)")" "read_file($N) read_file($K)"
ask copilot 0
check "Copilot too" "$(grep -A1 -x -- --add-dir "$H/args" | grep -cxE "$N|$K")" 2
for d in 0 1; do
  ask opencode "$d"
  check "OpenCode, Linux tools $d: the folder is allowed" "$(grep -oF "\"external_directory\":{\"$N\":\"allow\",\"$N/*\":\"allow\",\"$K\":\"allow\",\"$K/*\":\"allow\"}" "$H/args" | wc -l | tr -d ' ') $(has '"edit":"ask"')" \
    "1$([ "$d" = 1 ] || echo ' "edit":"ask"')$([ "$d" = 0 ] || echo ' ')"
done
ask opencode 1 1
check "not in its incognito chat" "$(has external_directory)" ""
for a in "${agents[@]}"; do
  ask "$a" 0
  check "$a: not in a memory of its own, and no secrets" "$(has "not a memory of your own" "bank or card data" | wc -w | tr -d ' ')" 10
done
ask opencode 0 "" lite
check "a small model's chat: no notes, and told so" "$([ -e "$H/args" ] && echo ran) $(has TEA-NOTE external_directory "notes don't work in this chat")" "ran notes don't work in this chat"
ask opencode 1 "" lite
S=$H/.agents/skills W=$H/.buddy/work
check "with Linux tools it may open the skills and the user's projects, not the notes" "$(grep -oF "\"external_directory\":{\"$S\":\"allow\",\"$S/*\":\"allow\",\"$W\":\"allow\",\"$W/*\":\"allow\",\"$N\":\"deny\",\"$N/*\":\"deny\"}" "$H/args" | wc -l | tr -d ' ')" 1
ask opencode 0 1 lite
check "but its incognito one is told" "$(has "an incognito chat saves nothing")" "an incognito chat saves nothing"

# Codex has its instructions from the first message only: what changed since comes with the message, once
rm -f "$K/SKILL.md"; ask codex 1 "" "" c
cp ../memory/SKILL.md "$K/SKILL.md"
ask codex 1 "" "" c
check "switched on midway" "$(has "from now on" TEA-NOTE)" "from now on TEA-NOTE"
ask codex 1 "" "" c
check "told once" "$(has "from now on" TEA-NOTE)" ""
ask codex rule "" "" c
ask codex 1 "" "" c
check "a rule's run in between changes nothing" "$(has "from now on")" ""
ask codex 1 1 "" c
check "incognito midway" "$(has "from now on" TEA-NOTE "an incognito chat saves nothing")" "from now on an incognito chat saves nothing"
mv "$K/SKILL.md" "$K/SKILL.md.off"
ask codex 1 "" "" c
check "switched off midway" "$(has "switched memory off" TEA-NOTE)" "switched memory off"
mv "$K/SKILL.md.off" "$K/SKILL.md"
# the others get theirs with every message: once memory is off, a chat that had it is told, as it would go on saving.
# Copilot, Grok and Pi are told with the message too, once it got through.
told() { grep -c "Buddy: about the user's memory notes" "$H/args"; }
for a in claude opencode grok copilot pi; do
  case $a in claude|opencode) n=0 ;; *) n=1 ;; esac
  # (what makes the next message one of the same conversation)
  c=$H/.buddy/sessions/m/$a-session
  ask "$a" 1; [ -s "$c" ] || echo 0199aaaa-bbbb-cccc-dddd-eeeeffff0000 > "$c"
  mv "$K/SKILL.md" "$K/SKILL.md.off"
  cp "$H/.local/bin/$a" "$H/agent.sh"; echo 'exit 1' >> "$H/.local/bin/$a"
  ask "$a" 1 "" "" m
  cp "$H/agent.sh" "$H/.local/bin/$a"
  check "$a: switched off midway" "$(has "switched memory off" TEA-NOTE) $(told)" "switched memory off $n"
  SAY="save https://example.com" ask "$a" 1 "" "" m
  check "$a: again after a run that failed" "$(has "switched memory off") $(told)" "switched memory off $n"
  ask "$a" 1 "" "" m
  check "$a: with the message only once" "$(has "switched memory off") $(told)" "switched memory off 0"
  mv "$K/SKILL.md.off" "$K/SKILL.md"
  ask "$a" 1 "" "" m
  check "$a: on again" "$(has "switched memory off" TEA-NOTE) $(told)" "TEA-NOTE $n"
  mv "$K/SKILL.md" "$K/SKILL.md.off"
  ask "$a" 1
  check "$a: a chat that never had it isn't told" "$(has "switched memory off")" ""
  mv "$K/SKILL.md.off" "$K/SKILL.md"
done
# (Claude Code keeps a conversation's first instructions otherwise; an older one doesn't know the option)
mkdir -p "$H/claude/versions"; cp "$H/.local/bin/claude" "$H/claude.sh"
for v in 2.1.256:0 2.1.257:1 2.2.0:1 3.0.1:1; do
  cp "$H/claude.sh" "$H/claude/versions/${v%:*}"; ln -sf "$H/claude/versions/${v%:*}" "$H/.local/bin/claude"
  ask claude 1
  check "Claude Code ${v%:*}: its instructions as they are now" "$(grep -A1 -x -- --system-prompt-snapshot "$H/args" | grep -cx off)" "${v#*:}"
done
p=$H/npm/node_modules/@anthropic-ai/claude-code
mkdir -p "$p/bin"; cp "$H/claude.sh" "$p/bin/claude.exe"; ln -sf "$p/bin/claude.exe" "$H/.local/bin/claude"
for v in 2.1.256:0 2.1.358:1; do
  echo "{\"version\":\"${v%:*}\"}" > "$p/package.json"
  ask claude 1
  check "Claude Code ${v%:*} from npm: the same" "$(grep -A1 -x -- --system-prompt-snapshot "$H/args" | grep -cx off)" "${v#*:}"
done
rm "$H/.local/bin/claude"; cp "$H/claude.sh" "$H/.local/bin/claude"
# Muse refuses the whole run when a server it must have doesn't answer: only those that do are a must
printf '#!%s\ncase "$*" in */mcpx/down*) exit 22 ;; esac\nexit 0\n' "$H/bin/bash" > "$H/.local/bin/curl"; chmod +x "$H/.local/bin/curl"
echo '[{"name":"up","url":"http://a"},{"name":"down","url":"http://b"}]' > "$H/.buddy/mcp-servers.json"
ask muse 1
check "Muse: a server that is down isn't a must" "$(jq -c '.mcpServers | map_values(.required)' "$H/.buddy/sessions/m/muse-config/muse/settings.json")" \
  '{"phone":true,"up":true,"down":false}'
rm "$H/.local/bin/curl" "$H/.buddy/mcp-servers.json"
# a run that is stopped or fails: the agent may know what it was told, so the next one tells it again
cp "$H/.local/bin/codex" "$H/codex.sh"; echo 'exit 1' >> "$H/.local/bin/codex"
ask codex 1 "" "" f
cp "$H/codex.sh" "$H/.local/bin/codex"
mv "$K/SKILL.md" "$K/SKILL.md.off"
ask codex 1 "" "" f
check "switched off after a first run that failed" "$(has "switched memory off" TEA-NOTE)" "switched memory off"
ask codex 1 "" "" f
check "told once too" "$(has "switched memory off")" ""
mv "$K/SKILL.md.off" "$K/SKILL.md"
# an OpenCode 2 before 2.3 reads the instructions from one file for every chat: not the note's text
mkdir -p "$H/@opencode/cli/bin"; mv "$H/.local/bin/opencode" "$H/@opencode/cli/bin/opencode"
ln -s "$H/@opencode/cli/bin/opencode" "$H/.local/bin/opencode"; echo '{"version":"2.2.0"}' > "$H/@opencode/cli/package.json"
ask opencode 0
check "an older OpenCode 2: no note in the file for all chats" \
  "$(grep -c -e TEA-NOTE -e '--- end of' "$H/.config/opencode/AGENTS.md") $(grep -cF -e '(not shown here' -e 'These are facts' "$H/.config/opencode/AGENTS.md")" "0 2"
check "switching keeps the notes" "$(cat "$N/main.md")" "- TEA-NOTE"

{ for i in $(seq 1 400); do echo "- line $i é"; done; echo "- LAST-LINE"; } > "$N/main.md"
ask claude 0
check "a long main note is cut at a line" "$(has LAST-LINE "the file has more") $(grep -c '^- line ' "$H/args") $(grep '^- line ' "$H/args" | tail -1)" \
  "the file has more $(head -c 4096 "$N/main.md" | sed '$d' | wc -l) $(head -c 4096 "$N/main.md" | sed '$d' | tail -1)"
echo SECRET-ELSEWHERE > "$H/other"; ln -sf "$H/other" "$N/main.md"
ask claude 0
check "a link in its place isn't followed" "$(has SECRET-ELSEWHERE)" ""

echo "memory: $failed failed"
[ "$failed" -eq 0 ]
