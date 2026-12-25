#!/usr/bin/env bash
# The checks before a pull request, on the computer:
#
#   .github/scripts/check.sh          what CI checks on a pull request with these changes
#   .github/scripts/check.sh --all    what CI checks on master, for a push straight to it
#
# Lint and detekt on every file cost several times what they cost on the changed ones, and CI runs
# them on master anyway. Further arguments go to Gradle.
set -euo pipefail
cd "$(dirname "$0")/../.."

if [ "${1:-}" = --all ]; then
  shift
  scope=all
else
  # Only what decides the scope on GitHub may set these.
  scope=$(env -u GITHUB_EVENT_NAME -u GITHUB_OUTPUT .github/scripts/ci-scope.sh | sed -n 's/^Scope: //p')
fi

echo "Checking: $scope"
case "$scope" in
  none) ./gradlew :checkChangelog "$@" ;;
  changed) ./gradlew :checkChangelog detekt :app:testDebugUnitTest :app:lintChanged -PchangedFiles=build/changed-files.txt --continue "$@" ;;
  all) ./gradlew :checkChangelog detekt :app:testDebugUnitTest :app:lintRelease --continue "$@" ;;
  *) echo "ci-scope.sh gave no scope" >&2; exit 1 ;;
esac
