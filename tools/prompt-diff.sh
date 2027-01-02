#!/data/data/com.termux/files/usr/bin/bash
# Shows that agents of the full Buddy that can use the phone's screen are still told exactly what they were at another
# commit, and that Buddy Code's are told of nothing Buddy Code doesn't have:
#   tools/prompt-diff.sh [<ref>]        (HEAD~1 without one; give a stage's base when it has several commits)
#
# 1. Texts. Compiles the github app at <ref> (in a scratch git worktree) and here, and has a program put out what its
#    agents get (tools/prompt-diff/AgentTexts.java, with stand-ins for Android): the system, lite, small and browser
#    prompts put together from their parts, the Android app skill with its install part, the guide, AGENTS.md, the server's
#    instructions, the live voice's prompt, and the lists of tools, for a chat as for the small models' lite chats.
# 2. Runs. Runs both commits' linux/buddy-run with stand-ins for every agent (tools/prompt-diff/runs.py) on those texts,
#    and compares the arguments, environment and files each agent gets.
# 3. Buddy Code. Puts out the texts of the play app, and of the full one with phone control off, and looks in them for
#    what those agents don't have.
#    Their texts stay in <dir> with KEEP=<dir>, to read.
#
# Every difference to <ref> is printed and fails, but for those declared below (DECLARED), which are only counted. When a
# change to these texts is wanted, declare it there in the same commit; what a later commit no longer needs goes.
# Needs a JDK, jq and Python 3; no phone. Writes nothing into the checkout.
set -uo pipefail
cd "$(dirname "$0")/.."
REF=${1:-HEAD~1}
git rev-parse -q --verify "$REF^{commit}" >/dev/null || { echo "usage: tools/prompt-diff.sh [<ref>]" >&2; exit 2; }
source tools/build-steps.sh
P=app/src/main/java/app/buddy/assistant

WORK=$(mktemp -d "${TMPDIR:-/tmp}/prompt-diff.XXXXXX")
trap 'rm -rf "$WORK"' EXIT

# Declared: OpenCode's instructions name the tools the app lists for the chat (22 fixed names before), grok's example is a
# tool every chat has, AGENTS.md no longer calls Buddy the phone's chat bubble, and the guide's step for Obtainium says
# that a release has Buddy MCP's APK too. An app's mode Hard is called Ask first, the approvals
# choice Ask is App by app, and a countdown is stopped with Wait for me.
# The guide tells of the memory skill (what agents are told while it is off stays the same: runs.py puts it there, off).
# The chats with the Pixel's model for its AI chip (the last ones runs.py has) are new, and the guide tells of it and of
# Keep screen on for every model on the phone.
# The guide follows the pages for agents and models: the plan question, Get, what is set up last, Install another.
DECLARED='s/(phone tools are named with a phone_ prefix: ).*\. Always call them/\1<names>. Always call them/
s/(tool_name "phone__<tool>", e\.g\. phone__)[a-z_]+,/\1<tool>,/
s/(where Buddy)( \(the phone.s chat bubble\)|, an app on this phone,)( builds things)/\1<...>\3/
s/\b(Hard|Ask first)\b/<asks first>/g
s/(chats on |\*\*|other than )(Ask|App by app)(, with|\*\* \(every| shows)/\1<by app>\3/g
s/unless you tap (to stop it|\*\*Wait for me\*\* on it)/unless you <stop it>/
s/^\| (Choose your agent \| |Which plan do you have\? \| Claude Code, Codex and OpenCode first, the others under \*\*More agents\*\*: )/| <pick the agent> | /
s/(With no model on the phone the page starts with .*; later with how they run\. )?(One download on the phone runs at a time: )(Download|\*\*Get\*\*) is/\2<get> is/
s/(with what you send, and one button)( \(the ones already set up come last, [^)]*\))?:/\1:/
s/tap one to (install, sign in, update or remove it|update it, sign in or remove it)(; [^)]*\))(, \*\*Install another\*\* has the rest)?/tap one to <manage it>\2/
/^- \*\*Memory \(Settings/d
s/ With the \*\*memory\*\* skill on, [^.]*\.//
/^#### small-/,$d
/^  - \*\*(Pixel 10 \(Tensor G5\):|Keep screen on)\*\*/d
s/ Gemma 4 E2B \(Pixel\) on a Pixel 10 \(see below\),//
s/^3\. (Each release has two identical APKs|In the app.s settings in Obtainium, set).*/3. <the APK to pick>/'

failed=0
say() { # say <what> <same|a file with the difference>
  if [[ $2 == same ]]; then echo "  same      $1"; else echo "  DIFFERENT $1"; head -c 6000 "$2" | cut -c1-600 | sed 's/^/    /'; failed=1; fi
}

echo "prompt-diff $REF: compiling both sides"
for app in github play; do
  if ! tools/same-classes.sh "$REF" "$app" --classes-to "$WORK/$app" >"$WORK/$app.log" 2>&1; then
    tail -n 30 "$WORK/$app.log" >&2
    exit 2
  fi &
done
wait
[[ -d $WORK/github/ref && -d $WORK/github/here && -d $WORK/play/here ]] || exit 2
mkdir -p "$WORK/files/ref" "$WORK/parts"
git archive "$REF" linux docs app/src | tar -x -C "$WORK/files/ref" || exit 2
# (a commit from before the prompts had parts has no PromptParts: this one's finds no mark in them)
javac --release 8 -Xlint:-options -encoding UTF-8 -d "$WORK/parts" $P/PromptParts.java || exit 2

# texts <app> <ref|here> <on|off>: what that side's agents are told, into $WORK/texts/<app>-<side>-<on|off>
texts() {
  local classes=$WORK/$1/$2 made=$WORK/program/$1-$2 files=.
  [[ $2 == ref ]] && files=$WORK/files/ref
  if [[ ! -d $made ]]; then
    mkdir -p "$made"
    javac -XDignore.symbol.file -Xlint:none -nowarn -encoding UTF-8 -cp "$classes:$WORK/parts:$SDK_JAR" -d "$made" \
      $(find tools/prompt-diff -name '*.java') 2>&1 | grep -v '^Note: ' >&2
  fi
  java -cp "$made:$classes:$WORK/parts:$SDK_JAR" app.buddy.assistant.AgentTexts "$files" "$1" "$3" "$WORK/texts/$1-$2-$3" || exit 2
}
mkdir -p "$WORK/texts"
texts github ref on
texts github here on

echo "What the full Buddy's agents are told while they can use the screen:"
for f in "$WORK/texts/github-ref-on"/*; do
  n=${f##*/}
  here=$WORK/texts/github-here-on/$n
  if cmp -s "$f" "$here"; then say "$n" same
  elif diff <(sed -E "$DECLARED" "$f") <(sed -E "$DECLARED" "$here") >"$WORK/diff" 2>&1; then echo "  declared  $n"
  else say "$n" "$WORK/diff"; fi
done

echo "What buddy-run hands every agent:"
for side in ref here; do
  script=linux/buddy-run
  [[ $side == ref ]] && script=$WORK/files/ref/linux/buddy-run
  python3 tools/prompt-diff/runs.py "$script" "$WORK/texts/github-$side-on" linux/test/fixtures "$WORK/home-$side" "$WORK/runs-$side" &
done
wait
[[ -s $WORK/runs-ref && -s $WORK/runs-here ]] || exit 2
for side in ref here; do sed -E "$DECLARED" "$WORK/runs-$side" >"$WORK/runs-$side.declared"; done
runs="$(grep -c '^== ' "$WORK/runs-here") runs of $(grep '^== ' "$WORK/runs-here" | sort -u | wc -l | tr -d ' ') agents"
if cmp -s "$WORK/runs-ref.declared" "$WORK/runs-here.declared"; then say "$runs" same
else diff "$WORK/runs-ref.declared" "$WORK/runs-here.declared" >"$WORK/diff"; say "$runs" "$WORK/diff"; fi
echo "  declared: $(diff "$WORK/runs-ref" "$WORK/runs-here" | grep -c '^>') lines (OpenCode's tool names, grok's example)"

# Without the screen no text may name what those agents don't have. Buddy Code's may not name what only the full Buddy
# has either; the guide of the full Buddy tells of all of it, on or off, and AGENTS.md is the same file for both.
echo "What agents without the phone's screen are told:"
SCREEN_WORDS='read_screen|open_app|open_url|point_out|long_press|type_text|do_steps|wait_for|install_apk|update_buddy|(^|[^_])highlight|the phone instead|elements? id'
FULL_WORDS='[Bb]ubble|Obtainium|Play Protect|[Bb]ackground mode|[Pp]hone control|hidden screen|[Rr]outine|[Aa]ccessibility|docs/GUIDE\.md'
texts play here off
texts github here off
for app in play github; do
  words=$SCREEN_WORDS
  if [[ $app == play ]]; then words="$words|$FULL_WORDS"; fi
  for f in "$WORK/texts/$app-here-off"/*; do
    n=${f##*/}
    if [[ $app == github && $n == GUIDE.md ]]; then continue; fi
    if grep -oE ".{0,60}($words).{0,60}" "$f" >"$WORK/diff"; then echo "  NAMES what it lacks: $app $n"; sed 's/^/    /' "$WORK/diff" | head -n 20; failed=1; fi
  done
  echo "  $app: $(ls "$WORK/texts/$app-here-off" | wc -l | tr -d ' ') texts read"
done

if [[ -n ${KEEP:-} ]]; then mkdir -p "$KEEP" && cp -R "$WORK/texts/." "$KEEP/"; fi

if (( failed )); then echo "prompt-diff: DIFFERENT"; else echo "prompt-diff: the same, but for what is declared"; fi
exit $failed
