#!/usr/bin/env bash
# Decides how much CI has to check, and writes it as "scope" to $GITHUB_OUTPUT:
#
#   none     only Markdown or docs/ changed
#   changed  a pull request that only touches code, resources and tests: the checks that go through
#            the files one by one look at the changed ones, listed in build/changed-files.txt
#   all      everything else: master, a manual run, and pull requests that touch the build, the
#            manifest, the R8 rules or a check's settings, which can break files they do not touch
#
# "release" says whether to build a release too: true when the scope is all for what changed, not only
# for being master.
#
# A pull request is checked out as GitHub's merge of it, so its changes are the difference to the
# first parent. BEFORE is where master stood before a push. Outside GitHub, for check.sh, it is
# everything since the branch left origin/master, committed or not.
set -euo pipefail

event=${GITHUB_EVENT_NAME:-local}
head=HEAD
case "$event" in
  pull_request) base=HEAD^1 ;;
  local)
    base=$(git merge-base origin/master HEAD)
    # A tree of the working folder, new files included, made in a copy of the index so that what is
    # staged stays as it is. With its old date (-p): Git compares that with the files' dates to notice
    # an edit made in the same moment.
    index=$(mktemp)
    trap 'rm -f "$index"' EXIT
    cp -p "$(git rev-parse --git-path index)" "$index"
    GIT_INDEX_FILE=$index git add -A
    head=$(GIT_INDEX_FILE=$index git write-tree)
    ;;
  *) base=${BEFORE:-} ;;
esac

# What cannot break a file it does not touch, apart from what the compiler and the tests notice.
harmless='(\.md$|^docs/|^pending-changelog/|^\.github/ISSUE_TEMPLATE/'
harmless+='|^app/src/[A-Za-z]+/(java|kotlin|res|assets|resources|generated/baselineProfiles)/)'

mkdir -p build
release=false
# --no-renames, so a moved file counts under both names.
if [ -z "$base" ] || ! git diff --name-only --no-renames "$base" "$head" > build/changed-files.txt 2>/dev/null; then
  scope=all
  release=true
elif ! grep -qvE '(\.md$|^docs/)' build/changed-files.txt; then
  scope=none
elif grep -qvE "$harmless" build/changed-files.txt; then
  scope=all
  release=true
elif [[ "$event" != pull_request && "$event" != local ]]; then
  scope=all
  # So that a forgotten file, such as a log in the root, does not cost a full check unnoticed.
  if [ "$event" = local ]; then echo "Everything, because of: $(grep -vE "$harmless" build/changed-files.txt | head -3 | tr '\n' ' ')" >&2; fi
else
  scope=changed
  # lintChanged looks in here for removed uses of resources.
  git diff -U0 --no-renames "$base" "$head" -- app/src > build/changed-lines.diff
fi

echo "Scope: $scope"
printf 'scope=%s\nrelease=%s\n' "$scope" "$release" >> "${GITHUB_OUTPUT:-/dev/null}"
