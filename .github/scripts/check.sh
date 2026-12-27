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
# two worktrees they take longer than one after the other, and Gradle can run out of memory.
#
# A check puts a file named after its process into the queue folder and starts if it is still the only
# one there. Of two that come at once, at least the later one sees the other and steps back. A folder
# only one can create would be simpler, but the mkdir of Ubuntu 26.04 can let two succeed, and flock is
# missing from Git Bash and macOS.
queue=${GRADLE_USER_HOME:-$HOME/.gradle}/chatter-check
mkdir -p "$queue"
trap 'rm -f "$queue/$$"' EXIT
trap 'exit 130' INT TERM
alone() {
  for other in "$queue"/*; do
    if [ "$other" = "$queue/$$" ] || [ ! -e "$other" ]; then continue; fi
    # The age is for a killed check whose number another process has by now.
    if kill -0 "${other##*/}" 2>/dev/null && [ -z "$(find "$other" -mmin +30 2>/dev/null)" ]; then return 1; fi
    rm -f "$other"
  done
}
told=
until alone && pwd > "$queue/$$" && alone; do
  rm -f "$queue/$$"
  if [ -z "$told" ]; then
    echo "Waiting for the check in $(cat "$other" 2>/dev/null || echo 'another folder')"
    told=yes
  fi
  # Not the same time for everyone, or two that stepped back would meet again.
  sleep "1.$RANDOM"
done

echo "Checking: $scope"
case "$scope" in
  none) ./gradlew :checkChangelog "$@" ;;
  changed) ./gradlew :checkChangelog detekt :app:testDebugUnitTest :app:lintChanged -PchangedFiles=build/changed-files.txt --continue "$@" ;;
  all) ./gradlew :checkChangelog detekt :app:testDebugUnitTest :app:lintRelease --continue "$@" ;;
  *) echo "ci-scope.sh gave no scope" >&2; exit 1 ;;
esac
