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
#
# In it lies one file, named after the process that holds the lock. Whoever clears the lock deletes
# that file first, which fails when another check has taken the lock in the meantime.
lock=${GRADLE_USER_HOME:-$HOME/.gradle}/chatter-check.lock
mkdir -p "$(dirname "$lock")"
release() { if rm "$lock/$1" 2>/dev/null; then rmdir "$lock" 2>/dev/null || true; fi; }
told=
until mkdir "$lock" 2>/dev/null; do
  holder=$(ls "$lock" 2>/dev/null || true)
  # For a killed check whose number another process has by now, or that never wrote its own.
  expired=$(find "$lock" -maxdepth 0 -mmin +30 2>/dev/null || true)
  if [ -z "$holder" ]; then
    if [ -n "$expired" ]; then rmdir "$lock" 2>/dev/null || true; fi
  elif [ -n "$expired" ] || ! kill -0 "$holder" 2>/dev/null; then
    release "$holder"
    continue
  elif [ -z "$told" ]; then
    echo "Waiting for the check in $(cat "$lock/$holder" 2>/dev/null || echo 'another folder')"
    told=yes
  fi
  sleep 2
done
trap 'release $$' EXIT
trap 'exit 130' INT TERM
pwd > "$lock/$$"

echo "Checking: $scope"
case "$scope" in
  none) ./gradlew :checkChangelog "$@" ;;
  changed) ./gradlew :checkChangelog detekt :app:testDebugUnitTest :app:lintChanged -PchangedFiles=build/changed-files.txt --continue "$@" ;;
  all) ./gradlew :checkChangelog detekt :app:testDebugUnitTest :app:lintRelease --continue "$@" ;;
  *) echo "ci-scope.sh gave no scope" >&2; exit 1 ;;
esac
