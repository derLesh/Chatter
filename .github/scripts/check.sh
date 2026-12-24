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

# One check at a time on a computer. Each takes most of the cores and several GB, so side by side in
# two worktrees they take longer than one after the other, and Gradle can run out of memory. The lock
# is a folder because creating one is atomic everywhere; flock is missing from Git Bash and macOS.
lock=${GRADLE_USER_HOME:-$HOME/.gradle}/chatter-check.lock
mkdir -p "$(dirname "$lock")"
told=
until mkdir "$lock" 2>/dev/null; do
  holder=$(cat "$lock/pid" 2>/dev/null || true)
  # Left behind by a check that was killed. The age is for one killed before it wrote its number.
  if { [ -n "$holder" ] && ! kill -0 "$holder" 2>/dev/null; } || [ -n "$(find "$lock" -maxdepth 0 -mmin +30 2>/dev/null)" ]; then
    rm -rf "$lock"
    continue
  fi
  if [ -z "$told" ]; then
    echo "Waiting for the check in $(cat "$lock/folder" 2>/dev/null || echo 'another folder')"
    told=yes
  fi
  sleep 2
done
trap 'rm -rf "$lock"' EXIT
trap 'exit 130' INT TERM
pwd > "$lock/folder"
echo $$ > "$lock/pid"

echo "Checking: $scope"
case "$scope" in
  none) ./gradlew :checkChangelog "$@" ;;
  changed) ./gradlew :checkChangelog detekt :app:testDebugUnitTest :app:lintChanged -PchangedFiles=build/changed-files.txt --continue "$@" ;;
  all) ./gradlew :checkChangelog detekt :app:testDebugUnitTest :app:lintRelease --continue "$@" ;;
  *) echo "ci-scope.sh gave no scope" >&2; exit 1 ;;
esac
