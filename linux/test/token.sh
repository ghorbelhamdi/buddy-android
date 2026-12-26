#!/usr/bin/env bash
# The run's token: it comes to buddy-run on its input, reaches the agent and Buddy's server, and is on no command line on
# the way. The agents and curl are stand-ins; every other program is the real one, behind one that writes down how it was
# called.
#   linux/test/token.sh       (RUN=<file>: another buddy-run)
set -u
cd "$(dirname "$0")" || exit 2
H=$(mktemp -d)
trap 'rm -rf "$H"' EXIT
TOKEN=run-0123456789abcdef FAILED=0 N=0
check() { N=$((N + 1)); [ "$2" = "$3" ] || { FAILED=$((FAILED + 1)); printf 'FAIL %s\n  want: %s\n  got:  %s\n' "$1" "$3" "$2"; }; }
mkdir -p "$H/bin" "$H/.local/bin" "$H/.buddy/providers"
sh=$(command -v bash)
wrap() { printf '#!%s\nprintf "%%s\\n" "${0##*/} $*" >> "%s/calls"\n%s\n' "$sh" "$H" "$2" > "$1"; chmod +x "$1"; }
for t in jq cat sed sort paste find rm mv mkdir tail head grep sha256sum cut tr ps pgrep readlink timeout flock date ln ls awk \
  basename dirname env cp chmod touch wc sleep mktemp stat uniq tee; do
  p=$(command -v "$t") && wrap "$H/bin/$t" "exec -a $t '$p' \"\$@\""
done
# curl: writes down the settings it is given and the event it is sent
wrap "$H/bin/curl" "while [ \$# -gt 0 ]; do case \$1 in -K) cat \"\$2\" >> '$H/curl' ;; esac; shift; done; echo '{}'"
sed -i 's|cat "\$2"|if [ "$2" = - ]; then cat; else cat "$2"; fi|' "$H/bin/curl"
said='echo "${ANTHROPIC_AUTH_TOKEN:-} ${BUDDY_NOTES_TOKEN:-} ${BUDDY_TOKEN:-}" > "'$H'/env"; printf "%s" "${OPENCODE_CONFIG_CONTENT:-}" > "'$H'/config"'
for a in claude opencode codex; do wrap "$H/.local/bin/$a" "$said"; done
echo '{"name":"Mine","anthropic":"x","openai":"x","models":{"m":{"name":"M","window":1000}}}' > "$H/.buddy/providers/mine.json"

run() { # run <first argument> <agent> [model]
  : > "$H/calls"; : > "$H/curl"; : > "$H/env"; : > "$H/config"
  printf '%s\n' "$TOKEN" | HOME=$H BUDDY_TEST_UNTRACED=1 timeout 100 "$sh" "${RUN:-../buddy-run}" "$1" ask "s$2" "$2" 1 hello "${3:-}" >/dev/null 2>&1
}
on_lines() { grep -c "$TOKEN" "$H/calls"; }
for a in claude opencode codex; do
  run - "$a"
  check "$a: on no command line" "$(on_lines)" 0
  check "$a: Buddy's server gets it" "$(sort -u "$H/curl")" "header = \"Authorization: Bearer $TOKEN\""
done
run - claude @mine/m
check "Claude Code on a service: on no command line" "$(on_lines)" 0
check "Claude Code gets it" "$(jq -r '.mcpServers.phone.headers.Authorization' "$H/.buddy/sessions/sclaude/claude-mcp.json") $(cut -d' ' -f1,2 "$H/env")" "Bearer $TOKEN $TOKEN $TOKEN"
check "in a file of its own" "$(stat -c %a "$H/.buddy/sessions/sclaude/claude-mcp.json")" 600
run - opencode @mine/m
check "OpenCode gets it" "$(jq -r '(.mcp.phone // .mcp.servers.phone).headers.Authorization, .provider["buddy-mine"].options.apiKey' "$H/config" | paste -sd' ')" "Bearer $TOKEN $TOKEN"
check "OpenCode on a service: on no command line" "$(on_lines)" 0

: > "$H/calls"; : > "$H/curl"
echo '{}' | HOME=$H PATH=$H/bin:$PATH BUDDY_NOTES_URL=http://127.0.0.1:1/notes BUDDY_NOTES_TOKEN=$TOKEN sh ../buddy-claude-notes >/dev/null 2>&1
check "the notes' hook: on no command line" "$(on_lines)" 0
check "and Buddy's server gets it" "$(sort -u "$H/curl")" "header = \"Authorization: Bearer $TOKEN\""
echo "token: $N checks, $FAILED failed"
[ "$FAILED" = 0 ]
