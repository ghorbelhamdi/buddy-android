#!/usr/bin/env bash
# After a release: tells the authors of the pull requests in it, labels them "Shipped" and closes them. A release is one
# squashed commit, so GitHub shows its pull requests as closed, not merged, which reads like a rejection.
#
#   tools/shipped.sh <tag> [<its commit>]        (DRY=1: only says what it would do)
#
# The pull requests are the ones on this line of the release's commit, and no others (a "#12" elsewhere in it may be an
# issue, or an idea Buddy built itself):
#
#   Shipped-PRs: #143 #145 #159
set -euo pipefail
tag=$1 commit=${2:-$1}
repo=${GITHUB_REPOSITORY:-ghorbelhamdi/buddy-android}
do_it() { if [ -n "${DRY:-}" ]; then printf 'would:'; printf ' %q' "$@"; echo; else "$@"; fi; }

numbers=$(git log -1 --format=%B "$commit^{commit}" | sed -n 's/^Shipped-PRs: *//p' | grep -oE '[0-9]+' | sort -nu || true)
[ -n "$numbers" ] || { echo "$tag: no Shipped-PRs line, nothing to do"; exit 0; }
failed=0
for n in $numbers; do
  # (an issue's number has no pull request: said, and the others go on)
  pr=$(gh api "repos/$repo/pulls/$n" 2>/dev/null) || { echo "#$n isn't a pull request"; failed=1; continue; }
  if jq -e '.merged or any(.labels[]; .name == "Shipped")' <<<"$pr" >/dev/null; then echo "#$n is done already"; continue; fi
  body="This is live in [${tag#v}](https://github.com/$repo/releases/tag/$tag), with you as co-author. Thanks a lot!

Each release goes out as a single commit, so GitHub shows this pull request as closed instead of merged. That's normal: your work is in."
  # (the label last: a run that stopped halfway is picked up by the next one)
  do_it gh pr comment "$n" -R "$repo" --body "$body" || { failed=1; continue; }
  if [ "$(jq -r .state <<<"$pr")" = open ]; then do_it gh pr close "$n" -R "$repo" || failed=1; fi
  do_it gh pr edit "$n" -R "$repo" --add-label Shipped || failed=1
done
exit $failed
