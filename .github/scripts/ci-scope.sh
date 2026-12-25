#!/usr/bin/env bash
# Decides how much the CI job that runs it has to check, and writes it as "scope" to $GITHUB_OUTPUT:
#
#   none     only Markdown or docs/ changed, or in a pull request also files on GitHub CI never reads
#   changed  a pull request that only touches code, resources and tests: the checks that go through
#            the files one by one look at the changed ones, listed in build/changed-files.txt
#   all      everything else: master, a manual run, and pull requests that touch the build, the
#            manifest, the R8 rules or a check's settings, which can break files they do not touch
#
# A check's settings only matter to the job that runs that check, so the others go by the rest.
#
# A pull request is checked out as GitHub's merge of it, so its changes are the difference to the
# first parent. BEFORE is where master stood before a push.
set -euo pipefail

if [ "$GITHUB_EVENT_NAME" = pull_request ]; then base=HEAD^1; else base=${BEFORE:-}; fi

# What cannot break a file it does not touch, apart from what the compiler and the tests notice.
harmless='(\.md$|^docs/|^pending-changelog/|^\.github/ISSUE_TEMPLATE/'
harmless+='|^app/src/[A-Za-z]+/(java|kotlin|res|assets|resources|generated/baselineProfiles)/)'

# Pull requests only. For master, Nightly and the release take a green run as proof that the code was
# checked, and they know just the exceptions for docs.
unread='^\.github/(dependabot\.yml|labeler\.yml|labels\.yml|PULL_REQUEST_TEMPLATE\.md|ISSUE_TEMPLATE/'
unread+='|workflows/(codeql|dependabot-checksums|labeler|labels|nightly|pages|pr-title|release)\.yml$)'

# The settings of the checks that run in another job than this one.
case "${GITHUB_JOB:-}" in
  tests) foreign='^app/lint-changed\.gradle\.kts$' ;;
  lint) foreign='^config/detekt/' ;;
  scope | release-build) foreign='^(config/detekt/|app/lint-changed\.gradle\.kts$)' ;;
  *) foreign='^$' ;;
esac

mkdir -p build
# --no-renames, so a moved file counts under both names.
if [ -z "$base" ] || ! git diff --name-only --no-renames "$base" HEAD > build/changed-files.txt 2>/dev/null; then
  scope=all
elif ! grep -qvE '(\.md$|^docs/)' build/changed-files.txt; then
  scope=none
elif [ "$GITHUB_EVENT_NAME" != pull_request ]; then
  scope=all
elif ! grep -qvE "(\.md$|^docs/)|$unread" build/changed-files.txt; then
  scope=none
elif grep -qvE "$harmless|$unread|$foreign" build/changed-files.txt; then
  scope=all
else
  scope=changed
  # lintChanged looks in here for removed uses of resources.
  git diff -U0 --no-renames "$base" HEAD -- app/src > build/changed-lines.diff
fi

echo "Scope: $scope"
echo "scope=$scope" >> "$GITHUB_OUTPUT"
