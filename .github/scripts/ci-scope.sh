#!/usr/bin/env bash
# Decides how much CI has to check, and writes it as "scope" to $GITHUB_OUTPUT:
#
#   none     only Markdown or docs/ changed
#   changed  a pull request that only touches code, resources and tests: the checks that go through
#            the files one by one look at the changed ones, listed in build/changed-files.txt
#   all      everything else: master, a manual run, and pull requests that touch the build, the
#            manifest, the R8 rules or a check's settings, which can break files they do not touch
#
# A pull request is checked out as GitHub's merge of it, so its changes are the difference to the
# first parent. BEFORE is where master stood before a push.
set -euo pipefail

if [ "$GITHUB_EVENT_NAME" = pull_request ]; then base=HEAD^1; else base=${BEFORE:-}; fi

# What cannot break a file it does not touch, apart from what the compiler and the tests notice.
harmless='(\.md$|^docs/|^pending-changelog/|^\.github/ISSUE_TEMPLATE/'
harmless+='|^app/src/[A-Za-z]+/(java|kotlin|res|assets|resources|generated/baselineProfiles)/)'

mkdir -p build
# --no-renames, so a moved file counts under both names.
if [ -z "$base" ] || ! git diff --name-only --no-renames "$base" HEAD > build/changed-files.txt 2>/dev/null; then
  scope=all
elif ! grep -qvE '(\.md$|^docs/)' build/changed-files.txt; then
  scope=none
elif [ "$GITHUB_EVENT_NAME" != pull_request ] ||
  grep -qvE "$harmless" build/changed-files.txt; then
  scope=all
else
  scope=changed
  # lintChanged looks in here for removed uses of resources.
  git diff -U0 --no-renames "$base" HEAD -- app/src > build/changed-lines.diff
fi

echo "Scope: $scope"
echo "scope=$scope" >> "$GITHUB_OUTPUT"
