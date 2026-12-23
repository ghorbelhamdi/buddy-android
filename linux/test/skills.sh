#!/usr/bin/env bash
# Claude Code's links to the shared skills (link_skills in linux/buddy-run), run in a home made here: a new skill gets
# a link, one that is switched off (its SKILL.md is called SKILL.md.off) loses it and gets it back once it's on again.
# What the user or Claude Code put in that folder is never touched, and nothing in the skills' own folders either.
set -u
cd "$(dirname "$0")" || exit 2
T=$(mktemp -d) || exit 2
trap 'rm -rf "${T:?}"' EXIT
failed=0
check() { # name, got, want
  if [ "$2" = "$3" ]; then echo "ok   skills: $1"; else echo "FAIL skills: $1: got '$2', want '$3'"; failed=$((failed + 1)); fi
}
eval "$(sed -n '/^link_skills() {$/,/^}$/p' ../buddy-run)"
if ! declare -F link_skills >/dev/null; then echo "FAIL skills: no link_skills in buddy-run"; exit 1; fi
export HOME=$T/home
A=$HOME/.agents/skills C=$HOME/.claude/skills
skill() { mkdir -p "$1" && printf -- '---\nname: x\ndescription: x\n---\n\nDo it.\n' > "$1/SKILL.md"; }
links() { (cd "$C" && for f in *; do [ -L "$f" ] && echo "$f"; done | paste -sd' ' -); }

link_skills
check "no skills yet" "$(ls -A "$C")" ""

skill "$A/report"
skill "$A/two words"
mkdir -p "$A/empty"
link_skills
check "new skills are linked, a folder without one isn't" "$(links)" "report two words"
check "the link leads to the skill" "$(readlink "$C/report")" "$A/report"

# Claude Code's own skills (one of them off, one with the name of a shared one), and links of the user's
skill "$C/own"
skill "$C/own-off" && mv "$C/own-off/SKILL.md" "$C/own-off/SKILL.md.off"
skill "$A/both" && mkdir -p "$C/both" && echo mine > "$C/both/SKILL.md"
skill "$T/elsewhere/tool"
mkdir -p "$T/elsewhere/notes"
ln -s "$T/elsewhere/tool" "$C/tool"
ln -s "$T/elsewhere/notes" "$C/notes"
ln -s ../../.agents/skills/report "$C/short-way"
link_skills
check "one more look changes nothing" "$(links)" "notes report short-way tool two words"

mv "$A/report/SKILL.md" "$A/report/SKILL.md.off"
link_skills
check "a skill switched off loses its links" "$(links)" "notes tool two words"
check "and keeps its files" "$(ls "$A/report")" "SKILL.md.off"
check "Claude Code's own stay" "$(ls "$C/own" "$C/own-off" | paste -sd' ' -)" "$C/own: SKILL.md  $C/own-off: SKILL.md.off"
check "one of its own wins over a shared one" "$(cat "$C/both/SKILL.md")" "mine"
check "a link to somewhere else stays, a skill in it or not" "$(readlink "$C/tool") $(readlink "$C/notes")" "$T/elsewhere/tool $T/elsewhere/notes"

mv "$A/report/SKILL.md.off" "$A/report/SKILL.md"
link_skills
check "switched on again, it's linked again" "$(links)" "notes report tool two words"

# removed, and one of Claude Code's own given to every agent (the Skills page moves its folder)
rm -r "$A/two words"
mv "$C/own" "$A/own"
link_skills
check "a removed one goes, one that moved gets a link" "$(links)" "notes own report tool"
check "and is whole" "$(ls "$A/own")" "SKILL.md"

echo "skills: $failed failed"
[ "$failed" -eq 0 ]
