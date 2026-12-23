#!/usr/bin/env bash
# The web page for other devices (app/src/main/assets/web/index.html) is one file for the full Buddy and Buddy Code; the
# phone says what the app has (T.caps, from WebDevices.page). This draws it as each of them gets it, in Node with
# stand-ins for the browser and the phone (tools/web_caps_test.js): every view, and what each button there does.
#   tools/web-caps-test.sh [<commit>|-]
# - Buddy Code, with only the words its phone sends: nothing fails, no word is read that wasn't sent, no text says
#   "undefined" or names a part Buddy Code doesn't have, and nothing asks for one.
# - The full Buddy, with phone control on and off: those parts are all there, and every view is drawn, and asks the phone,
#   exactly as the page of that commit does (without one: HEAD~1). For a change of the page that is meant to show in the
#   full Buddy, "-" leaves that comparison out.
set -uo pipefail
cd "$(dirname "$0")/.."
ref=${1:-HEAD~1}
dir=$(mktemp -d "${TMPDIR:-/tmp}/web-caps.XXXXXX") || exit 1
trap 'rm -rf "$dir"' EXIT
before=()
if [ "$ref" != - ]; then
  git show "$ref:app/src/main/assets/web/index.html" >"$dir/index.html" || exit 1
  before=("$dir/index.html")
fi
pids=()
for app in code on off; do
  node tools/web_caps_test.js "$app" ${before[@]+"${before[@]}"} >"$dir/$app.log" 2>&1 &
  pids+=($!)
done
failed=0
for pid in "${pids[@]}"; do wait "$pid" || failed=1; done
cat "$dir"/{code,on,off}.log
[ "$failed" = 0 ] && echo "Web caps passed" || echo "Web caps FAILED"
exit "$failed"
