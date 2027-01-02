#!/usr/bin/env bash
# What the user calls the assistant (linux/buddy-run; the app writes it into ~/.buddy/called), with stand-ins for the
# agents that write down how they were called: the ones that have Buddy's instructions from a conversation's first
# message only are told with the message when it changed, once; without a name nothing is said, and no file is kept.
#   linux/test/name.sh     needs jq
set -u
cd "$(dirname "$0")" || exit 2
H=$(cd "$(mktemp -d)" && pwd -P) || exit 2
trap 'rm -rf "${H:?}"' EXIT
mkdir -p "$H/bin" "$H/.local/bin" "$H/.buddy"
for t in bash jq cat sed sort paste find rm mv mkdir rmdir tail head grep sleep wc pgrep tr readlink ln env date basename \
  dirname cut awk ls touch chmod cp id pwd sha256sum timeout flock cmp mktemp; do
  p=$(command -v "$t") && ln -sf "$p" "$H/bin/$t"
done
failed=0
check() { # name, got, want
  if [ "$2" = "$3" ]; then echo "ok   name: $1"; else echo "FAIL name: $1: got '$2', want '$3'"; failed=$((failed + 1)); fi
}
for a in claude codex agy vibe muse hermes; do
  # (a prompt goes to some in a file)
  cat > "$H/.local/bin/$a" <<END
#!$H/bin/bash
for a in "\$@"; do printf '%s\n' "\$a"; [ ! -f "\$a" ] || cat "\$a"; done > "$H/args"
[ $a != codex ] || echo '{"type":"thread.started","thread_id":"0199aaaa-bbbb-cccc-dddd-eeeeffff0000"}'
[ ! -e "$H/fail" ] || exit 1
END
  chmod +x "$H/.local/bin/$a"
done
printf '#!%s\nexit 0\n' "$H/bin/bash" > "$H/bin/buddy-agy"; chmod +x "$H/bin/buddy-agy"
ask() { # ask <agent> <the name, or ""> [new]: the chat's next message, or the first of a new one; prints what was said of the name
  rm -f "$H/args"
  [ -z "${3:-}" ] || rm -rf "$H/.buddy/sessions/n"
  if [ -n "$2" ]; then printf '%s' "$2" > "$H/.buddy/called"; else rm -f "$H/.buddy/called"; fi
  HOME=$H BUDDY_TEST_EVENTS=$H/events bash ../buddy-run test ask n "$1" 1 hi >/dev/null 2>&1
  if [ -n "${3:-}" ]; then # (what makes the next message one of the same conversation)
    case $1 in codex) ;; agy) echo 0199aaaa > "$H/.buddy/sessions/n/agy-conversation" ;; *) echo 0199aaaa > "$H/.buddy/sessions/n/$1-session" ;; esac
  fi
  [ -e "$H/args" ] || echo "not run"
  grep -oE 'the user calls you [^:]*|the user no longer calls you' "$H/args"
}
told() { cat "$H/.buddy/sessions/n/name-told-$1" 2>/dev/null || echo none; }

for a in codex agy vibe muse hermes; do
  check "$a: no name, nothing said or kept" "$(ask $a "" new)$(ask $a "") $(told $a)" " none"
  check "$a: a name given midway" "$(ask $a Jarvis) $(told $a)" "the user calls you Jarvis Jarvis"
  check "$a: told once" "$(ask $a Jarvis)" ""
  check "$a: another" "$(ask $a "Miss Moneypenny")" "the user calls you Miss Moneypenny"
  check "$a: taken back" "$(ask $a "")" "the user no longer calls you"
  check "$a: that once too" "$(ask $a "")" ""
  # a new conversation has the name in its instructions
  check "$a: a new chat" "$(ask $a Jarvis new)$(ask $a Jarvis) $(told $a)" " Jarvis"
done
# a run that failed may have told it or not: said again, or taken back
ask codex "" new >/dev/null
fails() { : > "$H/fail"; ask "$@" >/dev/null; rm "$H/fail"; }
fails codex Jarvis
check "not kept after a run that failed" "$(told codex)" "?"
check "said again after it" "$(ask codex Jarvis)" "the user calls you Jarvis"
fails codex Ada
check "back to the one before a run that failed" "$(ask codex Jarvis) $(told codex)" "the user calls you Jarvis Jarvis"
fails codex Jarvis new
check "taken back after a first run that failed" "$(ask codex "")$(ask codex "")" "the user no longer calls you"
# the others get their instructions with every message
check "Claude Code: nothing with the message" "$(ask claude "" new)$(ask claude Jarvis) $(told claude)" " none"

echo "name: $failed failed"
[ "$failed" -eq 0 ]
