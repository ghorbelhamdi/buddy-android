#!/usr/bin/env bash
# The helper's translation of each agent's output, tested on real recorded runs: every fixtures/<agent>/<case>_<cli
# version>.jsonl goes through buddy-run's stream_<agent>, and its events must match <case>_<cli version>.expected.jsonl
# (compared as sorted JSON). When an agent update changes its output, add the new version's recording next to the old
# one rather than replacing it, as long as Buddy supports both.
#   run.sh            run every fixture
#   run.sh --update   rewrite the expected files from the current helper (check the diff before committing)
set -u
cd "$(dirname "$0")" || exit 2
H=$(mktemp -d)
trap 'rm -rf "$H"' EXIT
# buddy-run sets its own PATH (Alpine's), which has $HOME/bin first: the tools it uses go there, wherever they are here
mkdir -p "$H/bin"
for t in jq cat sed sort paste find rm mv mkdir tail head grep; do
  p=$(command -v "$t") && ln -s "$p" "$H/bin/$t"
done
update=${1:-}
n=0 failed=0
for f in fixtures/*/*.jsonl; do
  case $f in *.expected.jsonl) continue ;; esac
  agent=$(basename "$(dirname "$f")")
  exp=${f%.jsonl}.expected.jsonl
  got=$(HOME=$H BUDDY_TEST_STREAM=$agent bash ../buddy-run test ask fixture "$agent" 0 x <"$f" | jq -S -c .)
  rm -rf "$H/.buddy" "$H/.codex"
  n=$((n + 1))
  if [ "$update" = --update ]; then
    printf '%s\n' "$got" >"$exp"
    echo "updated $exp"
  elif [ ! -f "$exp" ]; then
    echo "MISSING $exp (run.sh --update writes it)"
    failed=$((failed + 1))
  elif ! diff -u <(jq -S -c . "$exp") <(printf '%s\n' "$got") >"$H/diff"; then
    echo "FAIL $f"
    cat "$H/diff"
    failed=$((failed + 1))
  else
    echo "ok   $f"
  fi
done
echo "$n fixtures, $failed failed"

# Runs: the whole of a run, with a stand-in for Claude Code that ends badly. Whatever happens to the agent or to the
# helper, the chat must hear buddy_done (and why, when the agent said nothing), and soon.
for t in bash sleep wc pgrep tr readlink ln env date basename dirname cut awk ls touch chmod cp id; do
  p=$(command -v "$t") && ln -sf "$p" "$H/bin/$t"
done
mkdir -p "$H/.local/bin"
run() { # run <case> <seconds allowed> <what the stand-in does after its first line> → the events' types, in a line
  # (AGENT=copilot, vibe or muse: a stand-in for that agent instead, whose first line is its own)
  local name=$1 allowed=$2 ev="$H/events-$1" start=$SECONDS agent=${AGENT:-claude} first='{"type":"system","session_id":"abc"}'
  [ "$agent" = copilot ] && first='{"type":"session.start","data":{"sessionId":"abc"}}'
  [ "$agent" = vibe ] && first='{"sessionId":"abc12345","type":"message","role":"assistant","content":[{"type":"text","text":"hi"}]}'
  [ "$agent" = muse ] && first=${MUSE_FIRST:-'{"stream":{"kind":"session","id":"abc12345"},"payload_type":"run.terminal.completed","payload":{"text":"hi"}}'}
  printf '#!%s\necho '"'"'%s'"'"'\n%s\n' "$H/bin/bash" "$first" "$3" > "$H/.local/bin/$agent"
  chmod +x "$H/.local/bin/$agent"
  : > "$ev"
  HOME=$H BUDDY_TEST_EVENTS=$ev bash ../buddy-run test ask "run$name" "$agent" 0 hi >/dev/null 2>&1 &
  local pid=$!
  if [ "$name" = term ]; then sleep 2; kill -TERM "$pid"; fi
  wait "$pid" 2>/dev/null
  took=$((SECONDS - start))
  got=$(jq -r '.type + (if .quiet then ":quiet" else "" end)' "$ev" 2>/dev/null | paste -sd, -)
  n=$((n + 1))
  if [ "$got" = "$4" ] && [ "$took" -le "$allowed" ]; then echo "ok   run $name"
  else echo "FAIL run $name: got '$got' in ${took}s, expected '$4' within ${allowed}s"; failed=$((failed + 1)); fi
}
run exit3 20 'exit 3' 'system,buddy_error:quiet,buddy_done'
run killed 20 'kill -9 $$' 'system,buddy_error:quiet,buddy_done'
run said 20 'echo "no credit left" >&2; exit 1' 'system,buddy_error,buddy_done'
# what it started keeps its output open for a minute: the run ends when the agent does
run orphan 20 '(sleep 60 &) ; exit 0' 'system,buddy_done'
AGENT=copilot run copilot-orphan 20 '(sleep 60 &) ; exit 0' 'system,buddy_done'
# Mistral Vibe's output has no last line: a run that ends well gets its result from the helper, one that fails says why
# from its stderr, as it wrote it
AGENT=vibe run vibe-ok 20 'exit 0' 'system,assistant,result,buddy_done'
AGENT=vibe run vibe-said 20 'echo "Error: Invalid API key (from env var MISTRAL_API_KEY)." >&2; exit 1' \
  'system,assistant,buddy_error,buddy_done'
# Muse Code's failed run says why in its last record, and again on stderr: the chat hears it once
AGENT=muse run muse-ok 20 'exit 0' 'system,assistant,result,buddy_done'
AGENT=muse MUSE_FIRST='{"stream":{"kind":"session","id":"abc12345"},"payload_type":"run.terminal.failed","payload":{"reason":"no credit left"}}' \
  run muse-failed 20 'echo "run ended with Failed: no credit left" >&2; exit 1' 'system,result,buddy_done'
# Antigravity without the glibc it needs, which can't be put there either: the chat hears why, and nothing is run
printf '#!%s\necho "No glibc: offline"; exit 1\n' "$H/bin/bash" > "$H/bin/buddy-agy"; chmod +x "$H/bin/buddy-agy"
AGENT=agy run agy-no-glibc 20 'exit 0' 'buddy_error,buddy_done'
rm -f "$H/bin/buddy-agy"
# the helper itself is stopped from outside mid-run
run term 20 'sleep 60' 'system,buddy_done'

# A chat's project folder: its agent starts there (made when it isn't there yet); a path that leaves the workspace,
# by "..", a slash in front or a link, counts for nothing and the agent starts in the workspace.
folder_run() { # folder_run <case> <folder> <where the stand-in must start, inside the workspace ("" = the workspace)>
  local ev="$H/events-$1" got want="$H/.buddy/work${3:+/$3}"
  printf '#!%s\necho '"'"'{"type":"system","session_id":"abc"}'"'"'\npwd > "%s/cwd"\n' "$H/bin/bash" "$H" > "$H/.local/bin/claude"
  chmod +x "$H/.local/bin/claude"
  : > "$ev"; rm -f "$H/cwd"
  HOME=$H BUDDY_TEST_EVENTS=$ev bash ../buddy-run test ask "runf$1" claude 0 hi "" "" "" "" "" "$2" >/dev/null 2>&1
  got=$(cat "$H/cwd" 2>/dev/null)
  n=$((n + 1))
  if [ "$got" = "$want" ]; then echo "ok   run $1"
  else echo "FAIL run $1: started in '$got', expected '$want'"; failed=$((failed + 1)); fi
}
for t in mkdir cat rm pwd; do p=$(command -v "$t") && ln -sf "$p" "$H/bin/$t"; done
folder_run folder-none '' ''
folder_run folder-project 'proj' 'proj'
folder_run folder-nested 'games/my maze' 'games/my maze'
folder_run folder-dotdot '../out' ''
folder_run folder-dotdot-inside 'proj/../../out' ''
folder_run folder-absolute '/etc' ''
mkdir -p "$H/elsewhere" "$H/.buddy/work" && ln -sfn "$H/elsewhere" "$H/.buddy/work/link"
folder_run folder-link 'link' ''
folder_run folder-under-link 'link/deep' ''
# A chat's own folder (chats/<name>): its agent starts there. Still empty when the run ends, it is taken away again
# (most chats never write a file); with something in it, it stays
p=$(command -v rmdir) && ln -sf "$p" "$H/bin/rmdir"
folder_run folder-own 'chats/trip-3fa2c1' 'chats/trip-3fa2c1'
n=$((n + 1))
if [ ! -e "$H/.buddy/work/chats/trip-3fa2c1" ]; then echo "ok   run folder-own-empty-removed"
else echo "FAIL run folder-own-empty-removed: the empty folder is still there"; failed=$((failed + 1)); fi
mkdir -p "$H/.buddy/work/chats/kept-9b21e0" && : > "$H/.buddy/work/chats/kept-9b21e0/a.txt"
folder_run folder-own-kept 'chats/kept-9b21e0' 'chats/kept-9b21e0'
n=$((n + 1))
if [ -f "$H/.buddy/work/chats/kept-9b21e0/a.txt" ]; then echo "ok   run folder-own-kept-with-file"
else echo "FAIL run folder-own-kept-with-file: the folder with a file in it is gone"; failed=$((failed + 1)); fi

# Deleting an incognito chat (or one whose record the user deleted with it) forgets its agents' records: the id now
# and the ones before (.old), each file written without a line end. Claude Code's folder for a conversation (tool
# results, sub-agents) goes with it, for a UUID only; a project's memory/ and records of other conversations stay. A
# link in its place goes, not what it points to (the .old id here). Nothing failed: exit 0, nothing written down.
forget_run() {
  local S=$H/.buddy/sessions/forgetme C=$H/.claude/projects/p X=$H/.codex
  local cid=0f8fad5b-d9cb-469f-a165-70867728950e tid=7c9e6679-7425-40de-944b-e07fc1f90ae7
  mkdir -p "$S" "$H/.pi/agent/sessions/p" "$H/.copilot/session-state/c-now" "$H/.copilot/session-state/c-old" \
    "$C/$cid/tool-results" "$C/memory" "$X/sessions/2026/12/01" "$X/generated_images/$tid"
  printf 'p-old\n' > "$S/pi-session.old"; printf 'p-now' > "$S/pi-session"
  printf 'c-old\n' > "$S/copilot-session.old"; printf 'c-now' > "$S/copilot-session"
  local lid=1b4e28ba-2fa1-11d2-883f-0016d3cca427
  mkdir -p "$H/keepme"; touch "$H/keepme/k"; ln -s "$H/keepme" "$C/$lid"
  printf '%s' "$cid" > "$S/claude-session"; printf 'memory\n%s\n' "$lid" > "$S/claude-session.old"
  printf '%s' "$tid" > "$S/codex-thread"
  touch "$H/.pi/agent/sessions/p/1_p-now.jsonl" "$H/.pi/agent/sessions/p/2_p-old.jsonl" "$C/$cid.jsonl" \
    "$C/$cid/tool-results/x" "$C/memory/MEMORY.md" "$C/other-id.jsonl" \
    "$X/sessions/2026/12/01/rollout-2026-12-01T10-00-00-$tid.jsonl" "$X/generated_images/$tid/a.png"
  # Mistral Vibe's folders named by the session, Muse Code's under a dated one; another session's stay
  printf 'v-old-1234\n' > "$S/vibe-session.old"; printf 'v-now-1234' > "$S/vibe-session"
  printf 'm-now-1234' > "$S/muse-session"
  mkdir -p "$H/.vibe/logs/session/unified/v-now-1234/journal" "$H/.vibe/logs/session/plugins/data/v-old-1234" \
    "$H/.vibe/logs/session/unified/v-other-99" "$H/.local/share/muse/sessions/2026/12/02/m-now-1234"
  HOME=$H bash ../buddy-run test delete forgetme forget >/dev/null 2>&1
  local code=$? left gone=""
  left=$(ls "$H/.pi/agent/sessions/p" "$H/.copilot/session-state" "$H/.vibe/logs/session/unified" \
    "$H/.vibe/logs/session/plugins/data" "$H/.local/share/muse/sessions/2026/12/02" 2>/dev/null \
    | grep -c 'p-\|c-\|v-now\|v-old\|m-now')
  [ -d "$H/.vibe/logs/session/unified/v-other-99" ] || gone="$gone another-vibe-session-removed"
  [ -e "$C/$cid.jsonl" ] && gone="$gone claude-record"
  [ -e "$C/$cid" ] && gone="$gone claude-folder"
  [ -n "$(find "$X/sessions" -name '*.jsonl')" ] && gone="$gone codex-rollout"
  [ -e "$X/generated_images/$tid" ] && gone="$gone codex-images"
  local kept=""
  [ -f "$C/memory/MEMORY.md" ] || kept="$kept memory"
  [ -f "$C/other-id.jsonl" ] || kept="$kept other-record"
  [ -f "$H/keepme/k" ] || kept="$kept link-target"
  [ -L "$C/$lid" ] && gone="$gone link"
  [ -e "$H/.buddy/forget-failed-forgetme" ] && gone="$gone failed-file"
  n=$((n + 1))
  if [ "$left" = 0 ] && [ -z "$gone" ] && [ -z "$kept" ] && [ ! -d "$S" ] && [ "$code" = 0 ]; then echo "ok   run forget"
  else echo "FAIL run forget: exit $code; $left records left;$gone still there;$kept removed"; failed=$((failed + 1)); fi
  rm -rf "$H/.claude" "$X" "$H/keepme"
}
# A record that can't be removed (OpenCode's database busy) is said as it came, in forget-failed-<chat>, with exit 3;
# the next one's removals are still made, and of the chat's folder only the files with the ids stay (the next try finds
# the record by them).
forget_fails() {
  local S=$H/.buddy/sessions/forgetbad F=$H/.buddy/forget-failed-forgetbad
  mkdir -p "$S/files" "$H/.copilot/session-state/c-bad"
  echo x > "$S/files/big"
  printf 'ses_bad' > "$S/opencode-session"; printf 'c-bad' > "$S/copilot-session"
  printf '#!%s\necho "Error: database is locked" >&2\nexit 1\n' "$H/bin/bash" > "$H/.local/bin/opencode"
  chmod +x "$H/.local/bin/opencode"
  HOME=$H bash ../buddy-run test delete forgetbad forget >/dev/null 2>&1
  local code=$? said
  said=$(cat "$F" 2>/dev/null)
  n=$((n + 1))
  if [ "$code" = 3 ] && [ "$said" = "Error: database is locked" ] && [ -s "$S/opencode-session" ] && [ ! -e "$S/files" ] && [ ! -e "$H/.copilot/session-state/c-bad" ]
  then echo "ok   run forget-failed"
  else echo "FAIL run forget-failed: exit $code, said '$said'"; failed=$((failed + 1)); fi
  rm -rf "$H/.local/bin/opencode" "$F" "$H/.copilot" "$S"
}
for t in grep ls touch printf mkdir rm find timeout; do p=$(command -v "$t") && ln -sf "$p" "$H/bin/$t"; done
forget_run
forget_fails

# Pi on a service saved in Buddy: what run_pi hands it. A stand-in for Pi answers with what it was given: its --model,
# the providers in its folder's models.json, the relay's entry there and the wait for a local server. The user's own
# models.json keeps its provider and isn't touched, and a run without a service finds the user's files linked again.
mkdir -p "$H/.buddy/providers" "$H/.pi/agent"
echo '{"name":"Test","anthropic":false,"openai":"responses","local":true,"models":{"m1":{"name":"One","window":32768},"v:1":{"name":"","window":0,"image":true}}}' > "$H/.buddy/providers/test.json"
echo '{"name":"Ant","anthropic":true,"openai":"","local":false,"models":{"a1":{"name":"A","window":200000}}}' > "$H/.buddy/providers/ant.json"
echo '{"providers":{"mine":{"baseUrl":"http://127.0.0.1:1/v1"}}}' > "$H/.pi/agent/models.json"
echo '{"theme":"dark"}' > "$H/.pi/agent/settings.json"
cat > "$H/.local/bin/pi" <<EOF
#!$H/bin/bash
d=\$PI_CODING_AGENT_DIR
model=-
while [ \$# -gt 0 ]; do [ "\$1" = --model ] && model=\$2; shift; done
links=\$([ -L "\$d/models.json" ] && [ -L "\$d/settings.json" ] && echo linked || echo own)
said=\$(jq -rn --arg model "\$model" --arg links "\$links" --slurpfile m "\$d/models.json" --slurpfile s "\$d/settings.json" '
  (\$m[0].providers | to_entries | map(select(.key | startswith("buddy-")))[0].value // {}) as \$p
  | [\$model, \$links, (\$m[0].providers | keys | join(",")), (\$p.baseUrl // "-"), (\$p.api // "-"), (\$p.apiKey // "-"),
     ((\$p.models // []) | tojson), (\$s[0].httpIdleTimeoutMs // "-"), (\$s[0].theme // "-")] | join(" ")')
echo '{"type":"session","id":"abc"}'
jq -cn --arg t "\$said" '{type:"message_end", message:{role:"assistant", stopReason:"stop", content:[{type:"text", text:\$t}]}}'
echo '{"type":"agent_settled"}'
EOF
chmod +x "$H/.local/bin/pi"
pi_run() { # pi_run <case> <model> <what the stand-in must say>
  local ev="$H/events-$1" got
  : > "$ev"
  HOME=$H BUDDY_TEST_EVENTS=$ev bash ../buddy-run test ask runpi pi 0 hi "$2" >/dev/null 2>&1
  got=$(jq -r 'select(.type == "assistant") | .message.content[0].text' "$ev" 2>/dev/null)
  n=$((n + 1))
  if [ "$got" = "$3" ]; then echo "ok   run $1"
  else echo "FAIL run $1: got '$got', expected '$3'"; failed=$((failed + 1)); fi
}
before=$(cat "$H/.pi/agent/models.json" "$H/.pi/agent/settings.json")
pi_run pi-service '@test/v:1' 'buddy-test/v:1 own buddy-test,mine http://127.0.0.1:8765/llm/test/o openai-completions $BUDDY_TOKEN [{"id":"m1","name":"One","contextWindow":32768,"maxTokens":8192},{"id":"v:1","name":"v:1","input":["text","image"]}] 900000 dark'
pi_run pi-service-typed '@ant/typed' 'buddy-ant/typed own buddy-ant,mine http://127.0.0.1:8765/llm/ant/a anthropic-messages $BUDDY_TOKEN [{"id":"a1","name":"A","contextWindow":200000,"maxTokens":16384},{"id":"typed","name":"typed"}] - dark'
# the app passes its own port (Buddy Code's differs from the full Buddy's): the relay address follows it
BUDDY_PORT=8775 pi_run pi-service-port '@ant/typed' 'buddy-ant/typed own buddy-ant,mine http://127.0.0.1:8775/llm/ant/a anthropic-messages $BUDDY_TOKEN [{"id":"a1","name":"A","contextWindow":200000,"maxTokens":16384},{"id":"typed","name":"typed"}] - dark'
pi_run pi-own-model 'mine/own' 'mine/own linked mine - - - [] - dark'
n=$((n + 1))
if [ "$before" = "$(cat "$H/.pi/agent/models.json" "$H/.pi/agent/settings.json")" ]; then echo "ok   run pi-user-files"
else echo "FAIL run pi-user-files: the user's own models.json or settings.json changed"; failed=$((failed + 1)); fi

# OpenCode in lite mode (a small model): every message is a conversation of its own (no -s; the id before goes to
# .old), named by Buddy (--title, so the model writes no title first), with no compaction; a failed lite run isn't
# tried again. Not in lite, a chat goes on with its one conversation and the config has no compaction key. A stand-in
# for OpenCode 2.3 (where its npm package puts it) logs what it was given and answers with a new id, or the one in -s.
OC=$H/.local/lib/node_modules/@opencode/cli
mkdir -p "$OC/bin"
echo '{"name":"@opencode/cli","version":"2.3.0"}' > "$OC/package.json"
cat > "$OC/bin/opencode" <<EOF
#!$H/bin/bash
sid="" title=-
args=("\$@")
for ((i = 0; i < \${#args[@]}; i++)); do
  case \${args[i]} in -s) sid=\${args[i+1]} ;; --title) title=\${args[i+1]} ;; esac
done
n=\$(( \$(cat "$H/oc-calls" 2>/dev/null || echo 0) + 1 )); echo "\$n" > "$H/oc-calls"
[ -n "\$sid" ] || sid=ses_new\$n
jq -cn --arg s "\$sid" --arg t "\$title" --arg c "\$OPENCODE_CONFIG_CONTENT" \
  '{resumed:\$s, title:\$t, config:(\$c | fromjson? // "invalid")}' >> "$H/oc-log"
echo '{"type":"step_start","sessionID":"'"\$sid"'"}'
if [ -n "\${OC_FAIL:-}" ]; then echo "Error: session ended" >&2; exit 1; fi
echo '{"type":"text","sessionID":"'"\$sid"'","part":{"text":"done"}}'
echo '{"type":"step_finish","sessionID":"'"\$sid"'","part":{"reason":"stop"}}'
EOF
chmod +x "$OC/bin/opencode"
ln -sf "$OC/bin/opencode" "$H/.local/bin/opencode"
for t in sort dirname readlink; do p=$(command -v "$t") && ln -sf "$p" "$H/bin/$t"; done
oc_run() { # oc_run <chat> [lite]: one message; prints the stand-in's log line for it
  : > "$H/oc-log"
  HOME=$H BUDDY_TEST_EVENTS="$H/events-oc" bash ../buddy-run test ask "$1" opencode 0 hi "" "" "" "" "${2:-}" >/dev/null 2>&1
  cat "$H/oc-log"
}
oc_check() { # oc_check <case> <got> <want>
  n=$((n + 1))
  if [ "$2" = "$3" ]; then echo "ok   run $1"
  else echo "FAIL run $1: got '$2', expected '$3'"; failed=$((failed + 1)); fi
}
q='[.resumed, .title, (.config | if type == "object" then (.compaction | tojson) + " " + (.mcp.servers | keys | join(",")) else . end)] | join(" ")'
rm -f "$H/oc-calls"
oc_check opencode-lite-first "$(oc_run runlite lite | jq -r "$q")" 'ses_new1 Buddy {"auto":false} phone'
oc_check opencode-lite-second "$(oc_run runlite lite | jq -r "$q")" 'ses_new2 Buddy {"auto":false} phone'
oc_check opencode-lite-ids "$(cat "$H/.buddy/sessions/runlite/opencode-session") $(paste -sd, "$H/.buddy/sessions/runlite/opencode-session.old")" \
  'ses_new2 ses_new1'
oc_check opencode-full-first "$(oc_run runfull | jq -r "$q")" 'ses_new3 - null phone'
oc_check opencode-full-second "$(oc_run runfull | jq -r "$q")" 'ses_new3 - null phone'
oc_check opencode-full-ids "$(cat "$H/.buddy/sessions/runfull/opencode-session") $([ -e "$H/.buddy/sessions/runfull/opencode-session.old" ] && echo old || echo none)" \
  'ses_new3 none'
# a failed run whose error names a session: tried again as a new conversation, but never in lite (that one was new)
oc_run runlite lite >/dev/null
oc_check opencode-lite-failed-once "$(OC_FAIL=1 oc_run runlite lite | wc -l | tr -d ' ')" 1
oc_check opencode-full-failed-retried "$(OC_FAIL=1 oc_run runfull | jq -r .resumed | paste -sd, -)" "ses_new3,ses_new$(( $(cat "$H/oc-calls") ))"
rm -rf "$H/.local/bin/opencode" "$H/.local/lib" "$H/oc-log" "$H/oc-calls" "$H/.buddy/sessions/runlite" "$H/.buddy/sessions/runfull"

# OpenCode's database for backups, without its sign-ins (linux/opencode-db.js)
n=$((n + 1))
bash ./opencode-db.sh || failed=$((failed + 1))

# Claude Code's links to the shared skills, with one switched off (link_skills)
n=$((n + 1))
bash ./skills.sh || failed=$((failed + 1))

# The memory skill: what each agent is told of the user's notes while it is off, on, and in an incognito chat
n=$((n + 1))
bash ./memory.sh || failed=$((failed + 1))

# What a project folder may start with Linux tools on and off
n=$((n + 1))
bash ./project.sh || failed=$((failed + 1))

# linux/buddy-update: an npm agent's update beside the one in use, on a stand-in package (nothing downloaded)
n=$((n + 1))
bash ./update.sh || failed=$((failed + 1))

# linux/buddy-progress: what an update says of its download, from a registry on this computer
n=$((n + 1))
bash ./progress.sh || failed=$((failed + 1))

# onphone-get's downloads (Parakeet's libraries and model), with a stand-in curl
n=$((n + 1))
bash ./onphone-get.sh || failed=$((failed + 1))

# the Android build tools' setup leaves no download behind (android-app/setup-toolchain.sh), offline
n=$((n + 1))
bash ./toolchain.sh || failed=$((failed + 1))

# the background browser's weekly update (buddy-browser update), offline
n=$((n + 1))
bash ./browser.sh || failed=$((failed + 1))

# Antigravity's install, update and glibc (linux/buddy-agy), offline
n=$((n + 1))
bash ./agy.sh || failed=$((failed + 1))

# Auto's limit recogniser on these fixtures (limit_* are limits, error_* are not) and its switch against two stub
# services: Java on this computer (tools/limits-test.sh); said, not failed, where there is no JDK
# Muse Code on Default: muse-spark-1.3 while Muse lists it (not its own "-contributor" default), Muse's own default
# when it doesn't, and always the model the user picked. A stand-in for Muse answers with the --model it was given.
cat > "$H/.local/bin/muse" <<EOF
#!$H/bin/bash
model=-
while [ \$# -gt 0 ]; do [ "\$1" = --model ] && model=\$2; shift; done
jq -cn --arg m "\$model" '{stream:{kind:"session", id:"abc12345"}, payload_type:"run.terminal.completed", payload:{text:\$m}}'
EOF
chmod +x "$H/.local/bin/muse"
muse_model() { # muse_model <case> <models Muse lists, one a line> <the chat's model> <what the stand-in must get>
  local ev="$H/events-$1" got
  : > "$ev"
  printf '%s' "$2" > "$H/.buddy/muse-models"
  rm -rf "$H/.buddy/sessions/runmuse"
  HOME=$H BUDDY_TEST_EVENTS=$ev bash ../buddy-run test ask runmuse muse 0 hi "$3" >/dev/null 2>&1
  got=$(jq -r 'select(.type == "assistant") | .message.content[0].text' "$ev" 2>/dev/null)
  n=$((n + 1))
  if [ "$got" = "$4" ]; then echo "ok   run $1"
  else echo "FAIL run $1: got '$got', expected '$4'"; failed=$((failed + 1)); fi
}
muse_model muse-default $'muse-spark-1.3\nmuse-spark-1.3-contributor\n' '' muse-spark-1.3
muse_model muse-default-gone $'muse-spark-2.0\nmuse-spark-2.0-contributor\n' '' -
muse_model muse-picked $'muse-spark-1.3\nmuse-wonder-1.0\n' muse-wonder-1.0 muse-wonder-1.0
check() { # check <case> <got> <want>
  n=$((n + 1))
  if [ "$2" = "$3" ]; then echo "ok   run $1"
  else echo "FAIL run $1: got '$2', expected '$3'"; failed=$((failed + 1)); fi
}
# Where Buddy's instructions come with the first message, a line stands before the user's own words: the full Buddy's by
# default, the one the app passes otherwise. "recent" gives the user's words alone, whichever of the two a session has.
for t in stat xargs uniq; do p=$(command -v "$t") && ln -sf "$p" "$H/bin/$t"; done
recent_run() { # recent_run <the line in the session's file> → the title "recent" gives it
  local d=$H/.codex/sessions/2026/12/01
  mkdir -p "$d"
  jq -cn --arg t "RULES"$'\n\n---\n\n'"$1"$'\n'"make a page"$'\n'"for my bakery" '
    {type:"session_meta", payload:{id:"0f8fad5b", cwd:"/w"}},
    {type:"response_item", payload:{type:"message", role:"user", content:[{type:"input_text", text:$t}]}}' > "$d/rollout-1.jsonl"
  : > "$H/events-recent"
  HOME=$H BUDDY_TEST_EVENTS="$H/events-recent" bash ../buddy-run test recent >/dev/null 2>&1
  jq -r '.sessions[0].title' "$H/events-recent"
  rm -rf "$H/.codex"
}
said=$'make a page\nfor my bakery'
check recent-marker-full "$(recent_run 'User message from the Buddy bubble:')" "$said"
check recent-marker-code "$(recent_run 'User message from Buddy:')" "$said"

# Codex, Antigravity, Vibe, Muse and Hermes have Buddy's instructions from the first message only: when what they were
# told of the phone's screen came or went since, the next message says so, once. A stand-in for Muse keeps the prompt it
# was given; the app writes the prompts and, while agents can use the screen, screen-prompt.md.
cat > "$H/.local/bin/muse" <<EOF
#!$H/bin/bash
while [ \$# -gt 0 ]; do [ "\$1" = --prompt-file ] && cat "\$2" > "$H/muse-got"; shift; done
echo '{"stream":{"kind":"session","id":"abc12345"},"payload_type":"run.terminal.'"\${MUSE_END:-completed}"'","payload":{"text":"ok","reason":"no"}}'
EOF
printf 'RULES\n' > "$H/.buddy/system-prompt.md"
screen_run() { # screen_run <on|off> <the message>: what the agent is given
  if [ "$1" = on ]; then printf 'LOOK at it. [BUDDY_USER_UPDATE] marks an update.\n' > "$H/.buddy/screen-prompt.md"; else rm -f "$H/.buddy/screen-prompt.md"; fi
  : > "$H/events-screen"
  HOME=$H BUDDY_TEST_EVENTS="$H/events-screen" bash ../buddy-run test ask runscreen muse 1 "$2" >/dev/null 2>&1
  cat "$H/muse-got"
}
told() { # told <the prompt>: which of the two it was told, and that the message is there whole at its end
  case $1 in *'from now on you can see and use'*LOOK*) printf on ;; *'you have no tools for the phone'*) printf off ;; *) printf nothing ;; esac
  case $1 in *$'\n'"$2"|"$2") printf ' whole' ;; esac
}
rm -rf "$H/.buddy/sessions/runscreen"
got=$(screen_run on one)
check screen-first "$(told "$got" one) $(grep -c RULES <<<"$got")" 'nothing whole 1'
check screen-same "$(told "$(screen_run on two)" two)" 'nothing whole'
check screen-went "$(told "$(screen_run off three)" three)" 'off whole'
check screen-gone "$(told "$(screen_run off four)" four)" 'nothing whole'
# (a run that failed may not have told it: said again)
check screen-came-failed "$(told "$(MUSE_END=failed screen_run on five)" five)" 'on whole'
printf 'abc123abc123' > "$H/.buddy/sessions/runscreen/update-code.told"
got=$(screen_run on six)
check screen-came "$(told "$got" six) $(grep -c 'BUDDY_USER_UPDATE abc123abc123\]' <<<"$got")" 'on whole 1'
check screen-came-once "$(told "$(screen_run on seven)" seven)" 'nothing whole'
# a conversation from before this was kept had it: told when it is gone, not while it is there
rm -f "$H/.buddy/sessions/runscreen/screen-told-muse"
check screen-older-on "$(told "$(screen_run on eight)" eight)" 'nothing whole'
rm -f "$H/.buddy/sessions/runscreen/screen-told-muse"
check screen-older-off "$(told "$(screen_run off nine)" nine)" 'off whole'
# a new conversation has the instructions as they are, so there is nothing to tell
rm -rf "$H/.buddy/sessions/runscreen"
check screen-new-off "$(told "$(screen_run off ten)" ten) $(told "$(screen_run off eleven)" eleven)" 'nothing whole nothing whole'
# the line before the user's words, as the app passes it
rm -rf "$H/.buddy/sessions/runscreen"
check marker-full "$(screen_run off 'my words' | tail -n 4)" $'---\n\nUser message from the Buddy bubble:\nmy words'
rm -rf "$H/.buddy/sessions/runscreen"
check marker-code "$(BUDDY_MSG_MARK='User message from Buddy:' screen_run off 'my words' | tail -n 4)" $'---\n\nUser message from Buddy:\nmy words'

# The phone tools an agent is told of are those the app lists for the chat, or its last answer when it doesn't answer:
# OpenCode's instructions name them, Antigravity may call them. A stand-in for curl gives the list, one for OpenCode 1
# shows its instructions, one for agy its settings.
cat > "$H/bin/curl" <<EOF
#!$H/bin/bash
[ -s "$H/tools.json" ] && [[ "\$*" == *tools/list* ]] && cat "$H/tools.json"
EOF
printf '#!%s\ncat "$(jq -r ".instructions[0]" <<<"$OPENCODE_CONFIG_CONTENT")" > "%s/oc-got"\n' "$H/bin/bash" "$H" > "$H/.local/bin/opencode"
printf '#!%s\njq -c .permissions.allow "$HOME/.gemini/antigravity-cli/settings.json" > "%s/agy-got"\n[ "$1" = -p ] && printf "%%s" "$2" > "%s/agy-prompt"\n' \
  "$H/bin/bash" "$H" "$H" > "$H/.local/bin/agy"
chmod +x "$H/bin/curl" "$H/.local/bin/opencode" "$H/.local/bin/agy"
tools_run() { # tools_run <agent>
  rm -rf "$H/.buddy/sessions/runtools"
  HOME=$H BUDDY_TEST_EVENTS="$H/events-tools" bash ../buddy-run test ask runtools "$1" 0 hi >/dev/null 2>&1
}
# The user's servers that run as a command are asked for before the agent starts, the others are not; none in a lite chat
# or a rule's run
echo '[{"name":"files","tools":[],"sigs":"","command":true},{"name":"web","tools":[],"sigs":"","command":false}]' > "$H/.buddy/mcp-servers.json"
cp "$H/bin/curl" "$H/curl-tools"
printf '#!%s\n[[ "$*" == */mcpx/* ]] && { sleep 1; echo "${@: -1}" >> "%s/warm"; }\n' "$H/bin/bash" "$H" > "$H/bin/curl"
cp "$H/.local/bin/opencode" "$H/opencode-tools"
printf '#!%s\necho agent >> "%s/warm"\n' "$H/bin/bash" "$H" > "$H/.local/bin/opencode"
warm_run() { # warm_run <Linux tools: 0, 1, rule> <lite or nothing>
  rm -f "$H/warm"
  HOME=$H BUDDY_TEST_EVENTS="$H/events-warm" bash ../buddy-run test ask runwarm opencode "$1" hi "" "" "" "" "$2" >/dev/null 2>&1
  sed 's|.*/mcpx/||' "$H/warm" | uniq | paste -sd' ' -
}
check warm-first "$(warm_run 0 '')" 'files agent'
check warm-lite "$(warm_run 0 lite)" agent
check warm-rule "$(warm_run rule '')" agent
rm -f "$H/.buddy/mcp-servers.json"
mv -f "$H/curl-tools" "$H/bin/curl"; mv -f "$H/opencode-tools" "$H/.local/bin/opencode"
names() { tools_run opencode; grep -o 'phone_ prefix.*exact names' "$H/oc-got"; }
allowed() { tools_run agy; jq -r '[.[] | select(startswith("mcp("))] | join(" ")' "$H/agy-got"; }
rm -f "$H/.buddy/phone-tools" "$H/tools.json"
check tools-none "$(names)" 'phone_ prefix. Always call them by these exact names'
check tools-none-agy "$(allowed)$(grep -o 'its Arguments). You' "$H/agy-prompt")" 'its Arguments). You'
echo '{"jsonrpc":"2.0","id":1,"result":{"tools":[{"name":"ask","inputSchema":{"properties":{"question":{},"options":{}},"required":["question"]}},{"name":"share"},{"name":"browser_open"},{"name":"browser_read"}]}}' > "$H/tools.json"
check tools-listed "$(names)" 'phone_ prefix: phone_ask and phone_share. Always call them by these exact names'
touch "$H/.buddy/browser-on"
check tools-listed-browser "$(names)" \
  'phone_ prefix: phone_ask and phone_share, and for the background browser phone_browser_open and phone_browser_read. Always call them by these exact names'
rm -f "$H/.buddy/browser-on"
check tools-listed-agy "$(allowed) $(grep -o 'one): .*browser_read()' "$H/agy-prompt")" \
  'mcp(phone/ask) mcp(phone/share) mcp(phone/browser_open) mcp(phone/browser_read) one): ask(question, options?), share(), browser_open(), browser_read()'
rm -f "$H/tools.json"
check tools-last-answer "$(names)" 'phone_ prefix: phone_ask and phone_share. Always call them by these exact names'
check tools-last-answer-agy "$(allowed)" 'mcp(phone/ask) mcp(phone/share) mcp(phone/browser_open) mcp(phone/browser_read)'
# Antigravity's sign-in file has another name since 1.6.2 (issue #254): seen under both, there for a run, kept when a run
# writes a new one, and gone from the runs after a sign-out
G=$H/.gemini/antigravity-cli; mkdir -p "$G"
seen() { HOME=$H bash -c 'eval "$(sed -n "/^AGY_TOKENS=/p; /^agy_signed()/p" ../buddy-run)"; agy_signed && echo in || echo out'; }
tok=$(cat "$G/antigravity-oauth-token" 2>/dev/null); rm -f "$G/antigravity-oauth-token"
check agy-signed-out "$(seen)" out
echo old > "$G/antigravity-oauth-token"; check agy-signed-old "$(seen)" in
rm -f "$G/antigravity-oauth-token"; echo new > "$G/antigravity-oauth-token-unified"; check agy-signed-new "$(seen)" in
mv "$H/.local/bin/agy" "$H/agy-was"
printf '#!%s\nt=$HOME/.gemini/antigravity-cli/antigravity-oauth-token-unified; cat "$t" 2>/dev/null > "%s/agy-tok"; echo "$AGY_CLI_FORCE_FILE_TOKEN_STORAGE" >> "%s/agy-tok"; [ ! -e "$t" ] || { rm -f "$t"; echo fresh > "$t"; }\n' "$H/bin/bash" "$H" "$H" > "$H/.local/bin/agy"; chmod +x "$H/.local/bin/agy"
tools_run agy >/dev/null 2>&1
check agy-new-token "$(paste -sd' ' "$H/agy-tok") $(cat "$G/antigravity-oauth-token-unified")" 'new true fresh'
rm -f "$G/antigravity-oauth-token-unified"; tools_run agy >/dev/null 2>&1
check agy-token-gone "$(paste -sd' ' "$H/agy-tok") $(ls "$G" | grep -c token)" 'true 0'
# the model a chat on Default is on: only its log says it, by name
cp "$H/.buddy/agy-models" "$H/agy-models-was" 2>/dev/null; printf 'gemini-x-high\tGemini X (High)\ngemini-x-low\tGemini X (Low)\n' > "$H/.buddy/agy-models"
printf '#!%s\nwhile [ $# -gt 0 ]; do [ "$1" = --log-file ] && l=$2; shift; done\nfor i in 1 2; do echo "I1 m.go:568] Propagating selected model override to backend: label=\\"Gemini X (Low)\\"" >> "$l"; done; sleep 2\n' "$H/bin/bash" > "$H/.local/bin/agy"; chmod +x "$H/.local/bin/agy"
rm -f "$H/events-tools"; tools_run agy >/dev/null 2>&1
check agy-model "$(jq -r 'select(.subtype == "model") | .model' "$H/events-tools" 2>/dev/null | paste -sd' ')" gemini-x-low
rm -f "$H/.buddy/agy-models"; [ ! -e "$H/agy-models-was" ] || mv "$H/agy-models-was" "$H/.buddy/agy-models"
mv "$H/agy-was" "$H/.local/bin/agy"; [ -z "$tok" ] || echo "$tok" > "$G/antigravity-oauth-token"

# The build note of a model on the phone ends with how this app installs an app (~/.buddy/lite-install.md), and for one
# that loads its tools, with the group those are in; a lite chat on another service has none. The command tool goes by the
# name OpenCode has for it (2: shell, 1: bash). The skill is a file to read: OpenCode 2.6.7 has no skill tool in these
# chats. A rule's run hears of no browser
echo '{"name":"This phone","openai":"x","local":true,"models":{"qwen4-35b-a3b":{"name":"Q","window":49152},"minicpm5-15b":{"name":"M","window":32768},"gemma":{"name":"G","window":49152}}}' > "$H/.buddy/providers/onphone.json"
sed 's/This phone/My PC/' "$H/.buddy/providers/onphone.json" > "$H/.buddy/providers/mypc.json"
printf 'PHONE\n- phone_more_tools has more.\n- Web: phone_browser_open.\n' > "$H/.buddy/lite-prompt.md"
echo 'Then hand it over.' > "$H/.buddy/lite-install.md"
lite_run() { # lite_run <dev> [service/model]
  rm -rf "$H/.buddy/sessions/runlite"
  HOME=$H BUDDY_TEST_EVENTS="$H/events-tools" bash ../buddy-run test ask runlite opencode "$1" hi "@${2:-onphone/qwen4-35b-a3b}" "" "" "" lite >/dev/null 2>&1
  cat "$H/oc-got"
}
got=$(lite_run 1)
check lite-install "$(grep -o 'inside the folder you start in\. .*' <<<"$got") $(grep -c more_tools <<<"$got") $(grep -c browser <<<"$got")" \
  'inside the folder you start in. Then hand it over. 0 1'
check lite-skill "$(grep -oF "read the file $H/.agents/skills/android-app/SKILL.md with the read tool" <<<"$got" | wc -l | tr -d ' ') $(grep -c 'skill tool' <<<"$got")" '1 0'
check lite-rule "$(lite_run rule | grep -c browser)" 0
lite_note() { # lite_note <dev> [service/model]: the command tool's name, the skill line's end, and if more_tools is named
  local t; t=$(lite_run "$@")
  echo "$(sed -n "s/^- \([a-z]*\) runs a command.*/\1/p" <<<"$t")|$(grep -o 'inside the folder you start in\. .*' <<<"$t")|$(grep -c '^- phone_more_tools' <<<"$t")"
}
more="inside the folder you start in. Then hand it over. If you don't have a phone tool named here, first call phone_more_tools with the group advanced."
check lite-note-qwen4 "$(lite_note 1)" 'bash|inside the folder you start in. Then hand it over.|0'
check lite-note-minicpm5 "$(lite_note 1 onphone/minicpm5-15b)" 'bash|inside the folder you start in. Then hand it over.|0'
check lite-note-gemma "$(lite_note 1 onphone/gemma)" "bash|$more|1"
check lite-note-gemma-no-tools "$(lite_note 0 onphone/gemma)" '||1'
check lite-note-pc "$(lite_note 1 mypc/gemma)" 'bash||1'
# the same with OpenCode 2, known by where its package is
mkdir -p "$H/.local/lib/node_modules/@opencode/cli/bin"
mv "$H/.local/bin/opencode" "$H/.local/lib/node_modules/@opencode/cli/bin/opencode"
echo '{"name":"@opencode/cli","version":"2.6.6"}' > "$H/.local/lib/node_modules/@opencode/cli/package.json"
ln -s "$H/.local/lib/node_modules/@opencode/cli/bin/opencode" "$H/.local/bin/opencode"
check lite-note-gemma-2 "$(lite_note 1 onphone/gemma)" "shell|$more|1"
check lite-note-pc-2 "$(lite_note 1 mypc/gemma)" 'shell||1'
check lite-note-qwen4-2 "$(lite_note 1)" 'shell|inside the folder you start in. Then hand it over.|0'
# the model on a Pixel's AI chip: its own short prompt, no word of files or commands also with Linux tools on, and a config
# that takes the command and file tools out of its list
jq -c '.models["gemma-4-e2b-tpu"] = {"name":"P","window":4096}' "$H/.buddy/providers/onphone.json" > "$H/onphone-small" && mv "$H/onphone-small" "$H/.buddy/providers/onphone.json"
printf 'SMALL\n' > "$H/.buddy/small-prompt.md"
printf '#!%s\ncat "$(jq -r ".instructions[0]" <<<"$OPENCODE_CONFIG_CONTENT")" > "%s/oc-got"\nprintf %%s "$OPENCODE_CONFIG_CONTENT" > "%s/oc-config"\necho "${OPENCODE_DISABLE_PROJECT_CONFIG:-0}" > "%s/oc-own"\nprintf %%s "${@: -1}" > "%s/oc-msg"\n' "$H/bin/bash" "$H" "$H" "$H" "$H" > "$H/.local/lib/node_modules/@opencode/cli/bin/opencode"
small() { # small [service/model]: its prompt, whether the note on commands is there, and what it may do
  local t; t=$(lite_run 1 "$@")
  echo "$(grep -oE 'SMALL|PHONE' <<<"$t" | head -1) $(grep -c 'runs a command' <<<"$t") $(jq -r '[.permission.bash, .permission.edit | if type == "string" then . else "-" end] | join(" ")' "$H/oc-config")"
}
check lite-small "$(small onphone/gemma-4-e2b-tpu)" 'SMALL 0 deny deny'
check lite-small-last "$(tail -n 1 "$H/oc-msg")" '(Use a tool only for something on this phone. Answer everything else from what you know, right away.)'
check lite-not-small "$(small onphone/gemma | cut -d' ' -f1,2)" 'PHONE 1'
check lite-not-small-last "$(grep -c '^(Use a tool only' "$H/oc-msg")" 0
# a project's own config and plugins stay out of its chats whatever Linux tools are set to, and its AGENTS.md is in none
echo 'PROJECT' > "$H/.buddy/work/AGENTS.md"
small_own() { # small_own <dev> [service/model]: whether the project's config stays out, and how many of its notes go in
  lite_run "$@" >/dev/null
  echo "$(cat "$H/oc-own") $(jq '[.instructions[] | select(endswith("AGENTS.md"))] | length' "$H/oc-config")"
}
check lite-small-own "$(small_own 0 onphone/gemma-4-e2b-tpu)/$(small_own 1 onphone/gemma-4-e2b-tpu)/$(small_own rule onphone/gemma-4-e2b-tpu)" '1 0/1 0/1 0'
check lite-not-small-own "$(small_own 0 onphone/gemma)/$(small_own 1 onphone/gemma)" '1 1/0 0'
rm -f "$H/.buddy/small-prompt.md" "$H/oc-config" "$H/oc-own" "$H/oc-msg" "$H/.buddy/work/AGENTS.md"
rm -rf "$H/.local/lib" "$H/.buddy/providers/mypc.json"
rm -rf "$H/bin/curl" "$H/.local/bin/opencode" "$H/.local/bin/agy" "$H/.buddy/providers/onphone.json" "$H/.buddy/screen-prompt.md" "$H/.buddy/system-prompt.md"
# Stop, Delete and what an earlier run left, before and beside a run's pid file. The stand-in for Claude Code leaves a
# line in agent-ran each time it is started, and works for as long as the file "work" is there.
rm -f "$H/bin/curl"
for t in find flock sha256sum; do p=$(command -v "$t") && ln -sf "$p" "$H/bin/$t"; done
printf '#!%s\necho x >> "%s/agent-ran"\necho '"'"'{"type":"system","session_id":"abc"}'"'"'\nfor i in {1..60}; do [ -e "%s/work" ] || break; sleep 1; done\n' \
  "$H/bin/bash" "$H" "$H" > "$H/.local/bin/claude"
chmod +x "$H/.local/bin/claude"
tag_of() { printf '%s' "$1" | sha256sum | cut -c1-16; }
helper() { HOME=$H BUDDY_TEST_UNTRACED=${UNTRACED-1} BUDDY_TEST_EVENTS="$H/events-stop" bash ../buddy-run "$@" >/dev/null 2>&1; }
ran() { wc -l 2>/dev/null < "$H/agent-ran" | tr -d ' '; }
said() { jq -r .type "$H/events-stop" 2>/dev/null | paste -sd, -; }
until_there() { for _ in {1..100}; do [ -s "$1" ] && return 0; sleep 0.1; done; return 1; }
afresh() { rm -f "$H/agent-ran" "$H/work"; : > "$H/events-stop"; }

afresh
helper test stop runstop "$(tag_of run-a)"
helper run-a ask runstop claude 0 hi
check stop-before-start "$(ran) $(said)" ' buddy_stopped,buddy_done'
check stop-mark-used "$(ls "$H/.buddy/sessions/runstop" | grep -c cancel-)" 0
afresh
helper run-a ask runstop claude 0 hi
check stop-once-only "$(ran) $(said)" '1 system,buddy_done'
afresh
helper test stop runstop "$(tag_of run-a)"
helper run-b ask runstop claude 0 hi
check stop-other-run "$(ran) $(said)" '1 system,buddy_done'
helper test stop runstop
helper test stop runstop2
check stop-no-tag "$(ls "$H/.buddy/sessions/runstop" | grep -c cancel-) $(ls -d "$H/.buddy/sessions/runstop2" 2>/dev/null)" '1 '
helper test stop runstop "../../../oops"
check stop-bad-tag "$(ls "$H/.buddy/sessions/runstop" | grep -c cancel-)" 1
# marks nobody used go a day later
touch -d '2 days ago' "$H/.buddy/sessions/runstop/cancel-$(tag_of run-a)"
: > "$H/.buddy/sessions/runstop/cancel-new"
helper test prune 0123456789ab
check stop-marks-pruned "$(ls "$H/.buddy/sessions/runstop" | grep cancel-)" 'cancel-new'

afresh
helper test delete rungone
helper run-a ask rungone claude 0 hi
check delete-before-start "$(ran) $(said) $(ls -d "$H/.buddy/sessions/rungone" 2>/dev/null)" '  '
rm -f "$H/.buddy/gone/rungone" # (Buddy, when a backup brought the chat back)
helper run-a ask rungone claude 0 hi
check delete-chat-back "$(ran)" 1

# A pid file with some other process's number (the phone was started again): no run, and that process is left alone
foreign() { # foreign <case> <command…>: with a sleeping stranger's number in the chat's pid file
  sleep 60 & local other=$!
  printf '%s %s\n' "$other" 0123456789abcdef > "$H/.buddy/sessions/runstop/pid"
  afresh
  helper "${@:2}"
  sleep 1
  check "$1" "$(ran) $(kill -0 "$other" 2>/dev/null && echo alive)" "$want alive"
  kill "$other" 2>/dev/null; wait "$other" 2>/dev/null
}
want=1 foreign foreign-ask run-c ask runstop claude 0 hi
want='' foreign foreign-stop test stop runstop
want='' foreign foreign-reap test reap runstop
want='' foreign foreign-reap-orphan test reap-orphan runstop

# A run without a tracer has lost its proot (here none has one): the next message ends it and is answered. One with a
# tracer works on, and the message is refused. trace.py is the tracer, as proot is on the phone.
cat > "$H/trace.py" <<'EOF'
import ctypes, os, signal, sys
libc = ctypes.CDLL(None, use_errno=True)
libc.ptrace.argtypes = [ctypes.c_long, ctypes.c_long, ctypes.c_void_p, ctypes.c_void_p]
pid = os.fork()
if pid == 0:
    os.kill(os.getpid(), signal.SIGSTOP)
    os.execvp(sys.argv[1], sys.argv[1:])
os.waitpid(pid, os.WUNTRACED)
if libc.ptrace(0x4206, pid, None, 0x0E) != 0: # PTRACE_SEIZE, and all it starts too (TRACEFORK, VFORK, CLONE)
    os.kill(pid, signal.SIGKILL)
    sys.exit(9)
os.kill(pid, signal.SIGCONT)
while True:
    at, st = os.waitpid(-1, 0x40000000) # __WALL
    if not os.WIFSTOPPED(st):
        if at == pid:
            sys.exit(0)
        continue
    sig = os.WSTOPSIG(st)
    libc.ptrace(7, at, None, None if st >> 16 or sig == signal.SIGTRAP else sig) # PTRACE_CONT, with its signal
EOF
start_run() { # start_run <token> [traced]: a run that works until "work" goes, in the background; its pid in RUNNING
  rm -f "$H/.buddy/sessions/runstop/pid"; afresh; : > "$H/work"
  ${2:+python3 "$H/trace.py"} env HOME="$H" BUDDY_TEST_EVENTS="$H/events-stop" bash ../buddy-run "$1" ask runstop claude 0 hi >/dev/null 2>&1 &
  until_there "$H/agent-ran"
  read -r RUNNING _ < "$H/.buddy/sessions/runstop/pid"
}
alive() { kill -0 "$RUNNING" 2>/dev/null && echo alive || echo ended; }
start_run run-d
rm -f "$H/work.next"
helper run-e ask runstop claude 0 again & asked=$!
for _ in {1..150}; do [ "$(ran)" = 2 ] && break; sleep 0.1; done
check orphan-ended "$(alive) $(ran)" 'ended 2'
rm -f "$H/work"; wait "$asked"
check orphan-answered "$(jq -r 'select(.type == "buddy_error" and (.quiet | not)) | .text' "$H/events-stop" | grep -c 'still working')" 0
# where the kernel says "no tracer" of everything (of the helper too), that says nothing: the run is left alone
start_run run-d
UNTRACED='' helper test reap-orphan runstop
check no-tracers-shown "$(alive)" alive
UNTRACED='' helper run-e ask runstop claude 0 again; code=$?
check no-tracers-shown-ask "$code $(alive) $(ran)" '75 alive 1'
helper test stop runstop "$(tag_of run-d)"
check no-tracers-shown-stop "$(alive) $(jq -r 'select(.type == "buddy_stopped") | .buddy_run' "$H/events-stop")" "ended $(tag_of run-d)"
rm -f "$H/work"
start_run run-d
helper test reap-orphan runstop
check orphan-reaped "$(alive) $(ls "$H/.buddy/sessions/runstop/pid" 2>/dev/null)" 'ended '
rm -f "$H/work"
start_run run-d
helper test delete runstop
sleep 1
check delete-while-running "$(alive) $(ls -d "$H/.buddy/sessions/runstop" 2>/dev/null)" 'ended '
rm -f "$H/work" "$H/.buddy/gone/runstop"
mkdir -p "$H/.buddy/sessions/runstop"
if command -v python3 >/dev/null && python3 "$H/trace.py" true 2>/dev/null; then
  start_run run-f traced
  helper test reap-orphan runstop
  check traced-goes-on "$(alive)" alive
  helper run-g ask runstop claude 0 again; code=$?
  check traced-refuses "$code $(alive) $(ran)" '75 alive 1'
  # stopped by its own tag, the other's Stop (that of the message it refused) leaving it alone
  helper test stop runstop "$(tag_of run-g)"
  check traced-other-stop "$(alive)" alive
  helper test stop runstop "$(tag_of run-f)"
  check traced-stopped "$(alive)" ended
  rm -f "$H/work"
else echo "skip the runs with a tracer (no python3 that may trace)"; fi
wait
n=$((n + 1))
if command -v javac >/dev/null && command -v java >/dev/null; then bash ../../tools/limits-test.sh || failed=$((failed + 1))
else echo "skip limits-test (no JDK)"; fi
echo "$n fixtures and runs, $failed failed"
[ "$n" -gt 0 ] && [ "$failed" -eq 0 ]
