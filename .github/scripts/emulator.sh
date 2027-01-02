#!/usr/bin/env bash
# An emulator of Chatter's own that is ready in seconds, without a window:
#
#   .github/scripts/emulator.sh start   starts it, or finds the running one, and prints its serial
#   .github/scripts/emulator.sh save    keeps what is on it now, such as a login, for the next starts
#   .github/scripts/emulator.sh stop    shuts it down; what was not saved is gone
#
# The first start creates it from the newest system image installed, boots it the slow way and saves
# that. Every later one continues from there.
set -euo pipefail

name=${CHATTER_AVD:-Chatter}
# Away from the ports emulators get by themselves, from 5554 up.
port=${CHATTER_AVD_PORT:-5640}
serial=emulator-$port
snapshot=chatter

sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
if [ -z "$sdk" ]; then
  adb=$(command -v adb) || { echo "Set ANDROID_HOME to the Android SDK." >&2; exit 1; }
  sdk=$(dirname "$(dirname "$adb")")
fi
sdk=${sdk//\\//}
avds=${ANDROID_AVD_HOME:-$HOME/.android/avd}
avds=${avds//\\//}
exe=; bat=
case "$(uname -s)" in MINGW* | MSYS*) exe=.exe; bat=.bat ;; esac
adb="$sdk/platform-tools/adb$exe"

on_port() { "$adb" devices | tr -d '\r' | grep -q "^$serial[[:space:]]"; }

# Fails when the port has an emulator that is not ours or does not say so, as while it starts, so that
# nobody works on someone else's or shuts it down.
running() {
  on_port || return 1
  local found
  found=$("$adb" -s "$serial" emu avd name 2>/dev/null | tr -d '\r' | head -1) || true
  if [ "$found" != "$name" ]; then
    echo "Port $port has ${found:-an emulator that does not answer}, not $name. Try again, or set CHATTER_AVD_PORT to another even number." >&2
    exit 1
  fi
}
booted() { [ "$("$adb" -s "$serial" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; }

create() {
  local image
  image=$(cd "$sdk/system-images" 2>/dev/null && ls -d android-*/google_apis*/* | sort -V | tail -1) ||
    { echo "Install a system image first, with Android Studio or sdkmanager." >&2; exit 1; }
  echo "Creating the emulator $name from $image" >&2
  echo no | "$sdk/cmdline-tools/latest/bin/avdmanager$bat" create avd -n "$name" -d pixel_7 \
    -k "system-images;${image//\//;}" > /dev/null
}

saved() { [ -s "$avds/$name.avd/snapshots/$snapshot/ram.bin" ]; }

start() {
  local log="$avds/$name.log" limit=180 since=$SECONDS
  if ! running; then
    [ -d "$avds/$name.avd" ] || create
    # A saved state only loads with the graphics and hardware it was saved with, and otherwise the
    # emulator boots from the beginning without failing, so these stay the same. Without a window
    # "-gpu auto" draws on the processor, even with a graphics card there, which is far slower.
    # Never saving on exit keeps the state intact when the emulator is killed.
    nohup "$sdk/emulator/emulator$exe" -avd "$name" -port "$port" -gpu host -no-window -no-audio \
      -no-boot-anim -no-metrics -snapshot "$snapshot" -no-snapshot-save > "$log" 2>&1 &
  fi
  if ! saved; then
    echo "First start, which takes minutes. The next ones take seconds." >&2
    limit=900
  fi
  until booted; do
    if [ $((SECONDS - since)) -gt $limit ]; then
      echo "Not ready after $limit s; $log says why." >&2
      exit 1
    fi
    sleep 0.5
  done
  if ! saved; then
    save
  elif grep -q "Failed to load snapshot" "$log"; then
    echo "The saved state no longer fits, for example after an update of the emulator. Saving a new one." >&2
    save
  fi
  echo "$serial"
}

save() {
  running || { echo "Not running." >&2; exit 1; }
  "$adb" -s "$serial" emu avd snapshot save "$snapshot" >&2
}

stop() {
  running || return 0
  "$adb" -s "$serial" emu kill > /dev/null 2>&1 || true
  while on_port; do sleep 0.5; done
}

case "${1:-}" in
  start | save | stop) "$1" ;;
  *) sed -n '2,9s/^# \{0,1\}//p' "$0" >&2; exit 1 ;;
esac
