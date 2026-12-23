#!/usr/bin/env bash
# Checks tools/strings_check.py itself: in a scratch copy, one text less in a language must make it fail.
#   tools/strings-check-test.sh
# A text missing in app/src/main/res once went unnoticed: people who use that language would have read it in English.
set -uo pipefail
cd "$(dirname "$0")/.."
root=$PWD
dir=$(mktemp -d "${TMPDIR:-/tmp}/strings-check.XXXXXX") || exit 1
trap 'rm -rf "$dir"' EXIT

# scratch <values folder>: this checkout as links, but for the folder of texts to change, which is a copy
scratch() {
  local at= part rest=$1 f
  work=$(mktemp -d "$dir/copy.XXXXXX")
  while :; do
    part=${rest%%/*}
    for f in "$root/$at"*; do
      if [[ ${f##*/} != "$part" ]]; then ln -s "$f" "$work/$at${f##*/}"; fi
    done
    at+=$part/
    if [[ $part == "$rest" ]]; then cp -r "$root/$at" "$work/${at%/}"; break; fi
    mkdir "$work/$at"
    rest=${rest#*/}
  done
  rm "$work/tools"
  cp -r "$root/tools" "$work/tools" # (the check reads the checkout it is in)
}

bad=0
# lacks <app> <texts file> <name>: the check passes on the copy, then without that text it fails and names it
lacks() {
  local said
  scratch "$(dirname "$2")"
  if ! said=$(python3 "$work/tools/strings_check.py" "$1"); then
    echo "FAIL $1 as it is: $said"; bad=1; return
  fi
  sed -i "/ name=\"$3\"/d" "$work/$2"
  if said=$(python3 "$work/tools/strings_check.py" "$1"); then
    echo "FAIL $1 passes without $3 in $2"; bad=1
  elif [[ $said != *"string/$3 is missing in $(basename "$(dirname "$2")")"* ]]; then
    echo "FAIL $1 without $3 in $2 says: $said"; bad=1
  else
    echo "ok $1 without $3 in $2"
  fi
}

lacks github app/src/main/res/values-cs/strings.xml common_close
lacks mcp app/src/main/res/values-de/strings.xml ui_nav_settings
lacks fdroid app/src/full/res/values-cs/strings_full.xml phone_control
lacks play app/src/play/res/values-cs/strings_code.xml report_title
if (( bad )); then echo FAIL; else echo PASS; fi
exit $bad
