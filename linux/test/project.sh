#!/usr/bin/env bash
# What a project folder may start (linux/buddy-run), with stand-ins for the agents that write down how they were
# called: with Linux tools off, and in a notification rule's run, none of the project's own hooks, MCP servers and
# plugins, but its instructions; with them on, everything as the agent does it by itself.
#   linux/test/project.sh     needs jq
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
  if [ "$2" = "$3" ]; then echo "ok   project: $1"; else echo "FAIL project: $1: got '$2', want '$3'"; failed=$((failed + 1)); fi
}
for a in claude opencode muse agy; do
  printf '#!%s\nprintf "%%s\\n" "$@" > "%s/args"\nenv > "%s/env"\n' "$H/bin/bash" "$H" "$H" > "$H/.local/bin/$a"
  chmod +x "$H/.local/bin/$a"
done
W=$H/.buddy/work P=$H/.buddy/work/app
mkdir -p "$P/.claude/skills/ship" "$P/.claude/rules" "$P/deep/er"
echo WORKSPACE-NOTE > "$W/AGENTS.md"
printf 'PROJECT-NOTE\nSee @docs/style.md and `@docs/code.md`, @../../../outside.md\n' > "$P/CLAUDE.md"
mkdir -p "$P/docs"; echo STYLE-NOTE > "$P/docs/style.md"; echo CODE-NOTE > "$P/docs/code.md"
echo OUTSIDE-NOTE > "$H/outside.md"
ln -s "$H/outside.md" "$P/CLAUDE.local.md"
echo RULE-NOTE > "$P/.claude/rules/a.md"
echo DEEP-NOTE > "$P/deep/er/AGENTS.md"
printf -- '---\nname: ship\ndescription: Ships it\n---\nDo.\n' > "$P/.claude/skills/ship/SKILL.md"
ask() { # ask <agent> <Linux tools: 0, 1 or rule> <folder>
  rm -f "$H/args" "$H/env"; : > "$H/events"
  HOME=$H BUDDY_TEST_EVENTS=$H/events bash ../buddy-run test ask "p$1" "$1" "$2" hi "" "" "" "" "" "${3:-}" >/dev/null 2>&1
}
has() { local w o=""; for w in "$@"; do grep -q -- "$w" "$H/args" 2>/dev/null && o="$o $w"; done; echo "${o# }"; }
notes=(WORKSPACE-NOTE PROJECT-NOTE STYLE-NOTE CODE-NOTE OUTSIDE-NOTE RULE-NOTE DEEP-NOTE 'Ships it')

ask claude 0 app
check "Claude Code, tools off: only the user's own settings" "$(grep -A1 -x -- --setting-sources "$H/args" | tail -1)" user
check "and the project's instructions as text" "$(has "${notes[@]}")" "PROJECT-NOTE STYLE-NOTE RULE-NOTE Ships it"
ask claude 0 app/deep/er
check "from a folder deeper down too" "$(has "${notes[@]}")" "PROJECT-NOTE STYLE-NOTE RULE-NOTE Ships it"
ask claude rule ""
check "a rule's run too, in the workspace" "$(has --setting-sources "${notes[@]}")" "--setting-sources WORKSPACE-NOTE"
ask claude 1 app
check "tools on: as Claude Code does it" "$(has --setting-sources "${notes[@]}")" ""
head -c 90000 /dev/zero | tr '\0' x > "$P/docs/style.md"
ask claude 0 app
check "a very long file is cut" "$([ "$(wc -c < "$H/args")" -lt 80000 ] && has PROJECT-NOTE)" PROJECT-NOTE

config() { sed -n 's/^OPENCODE_CONFIG_CONTENT=//p' "$H/env" | jq -r '.instructions | map(sub(".*/work/"; "") | sub(".*/sessions/.*"; "buddy")) | join(" ")'; }
ask opencode 0 app/deep/er
check "OpenCode, tools off: no project config" "$(grep -c '^OPENCODE_DISABLE_PROJECT_CONFIG=1$' "$H/env")" 1
check "its instructions, the nearest first" "$(config)" "app/deep/er/AGENTS.md app/CLAUDE.md AGENTS.md buddy"
ask opencode rule ""
check "a rule's run" "$(grep -c '^OPENCODE_DISABLE_PROJECT_CONFIG=1$' "$H/env") $(config)" "1 AGENTS.md buddy"
ask opencode 1 app
check "tools on: as OpenCode does it" "$(grep -c '^OPENCODE_DISABLE_PROJECT_CONFIG' "$H/env") $(config)" "0 buddy"

said() { jq -r 'select(.type == "buddy_error" and (.quiet | not)) | .text' "$H/events" | grep -c "own commands"; }
ran() { [ -e "$H/args" ] && echo ran || echo "not run"; }
printf '#!%s\nexit 0\n' "$H/bin/bash" > "$H/bin/buddy-agy"; chmod +x "$H/bin/buddy-agy"
for a in muse agy; do
  f=$P/.mcp.json; [ $a = agy ] && f=$P/.agents/hooks.json
  ask $a 0 app/deep
  check "$a, nothing of the project's to run" "$(ran) $(said)" "ran 0"
  mkdir -p "${f%/*}"; echo '{}' > "$f"
  ask $a 0 app/deep
  check "$a, tools off, with something: not run, and why" "$(ran) $(said)" "not run 1"
  ask $a 0 ""
  check "$a, another folder" "$(ran) $(said)" "ran 0"
  ask $a 1 app/deep
  check "$a, tools on" "$(ran) $(said)" "ran 0"
done

echo "project: $failed failed"
[ "$failed" -eq 0 ]
