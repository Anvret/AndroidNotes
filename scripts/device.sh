#!/usr/bin/env bash
# Build, install and run AndroidNotes on the tablet, with short filtered output for agents.
# Usage: bash scripts/device.sh <command>
#   check    list devices; fail if none or several (set ANDROID_SERIAL to pick one)
#   install  build the debug APK and install it
#   run      install, clear the logs, launch the app, then print its warnings and errors
#   log      warnings and errors of the running app (last 60 lines)
#   log-tag <tag>  the last 300 lines of one tag of the app
#   crash    the crash buffer (last 40 lines)
#   connect  adb connect for wireless debugging
#   ui       texts and descriptions on screen, with the center of each
#   shot <file.png>  screenshot
#   start | home | back  launch the app, or press a key
#   input <args>     adb shell input, e.g. input stylus swipe 300 400 600 400 200
#   perf-reset, perf  clear, then print the frame statistics of the app
#   install-apk <file.apk>  install an APK that is already built
#   stylus <x y> <x y> ...  one stylus stroke through these points
#   pull-pdf <file.pdf>  copy the newest PDF of the Downloads folder
#   record <file.mp4> <seconds> <input args>  film the screen during one input
#   kill     kill the process of the app at once (SIGKILL, debug build only)
set -euo pipefail
cd "$(dirname "$0")/.."

SDK="${LOCALAPPDATA:-$HOME/AppData/Local}/Android/Sdk"
ADB="$SDK/platform-tools/adb.exe"
[ -x "$ADB" ] || ADB="$(command -v adb || true)"
[ -n "$ADB" ] || { echo "adb not found in $SDK/platform-tools"; exit 1; }

app_id() {
  local id
  id=$(grep -hoE 'applicationId *= *"[^"]+"' app/build.gradle.kts 2>/dev/null | head -1 | sed -E 's/.*"(.+)"/\1/')
  [ -n "$id" ] || { echo "No applicationId in app/build.gradle.kts: is the project created?" >&2; exit 1; }
  echo "$id"
}

check() {
  local devices count
  devices=$("$ADB" devices | awk 'NR>1 && $2=="device" {print $1}')
  count=$(printf '%s' "$devices" | grep -c . || true)
  if [ -n "${ANDROID_SERIAL:-}" ]; then echo "device: $ANDROID_SERIAL"; return; fi
  case "$count" in
    0) echo "No device. Plug the tablet in (USB debugging on) or: bash scripts/device.sh connect <ip:port>"; exit 1 ;;
    1) echo "device: $devices" ;;
    *) echo "Several devices, set ANDROID_SERIAL to one of:"; echo "$devices"; exit 1 ;;
  esac
}

install() {
  check
  local output filtered apk=app/build/outputs/apk/debug/app-debug.apk
  # Trust Gradle's exit code: an APK left by an older build may still be there.
  if ! output=$(./gradlew assembleDebug -q 2>&1); then
    filtered=$(awk '/What went wrong/ {n=5} n-- > 0 || /^e:|error:|FAILED/' <<<"$output" | head -40 || true)
    # No match means Gradle never ran (Java, wrapper download): show the start of the output.
    [ -n "$filtered" ] || filtered=$(head -20 <<<"$output")
    printf '%s\n' "$filtered"
    echo "Build failed: nothing installed"
    exit 1
  fi
  [ -f "$apk" ] || { echo "Build failed: no APK"; exit 1; }
  "$ADB" install -r "$apk" | tail -1
}

log() {
  local pid
  pid=$("$ADB" shell pidof -s "$(app_id)" | tr -d '\r' || true)
  if [ -z "$pid" ]; then echo "App not running."; crash; return; fi
  "$ADB" logcat -d --pid="$pid" '*:W' | tail -60
}

crash() { "$ADB" logcat -d -b crash | tail -40; }

ui() {
  "$ADB" exec-out uiautomator dump /dev/tty | tr '>' '\n' |
    sed -nE 's/.* text="([^"]*)".* content-desc="([^"]*)".* bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1|\2|\3|\4|\5|\6/p' |
    awk -F'|' '$1 != "" || $2 != "" {printf "%d %d  %s %s\n", ($3+$5)/2, ($4+$6)/2, $1, $2}'
}

case "${1:-}" in
  check) check ;;
  install) install ;;
  run)
    install
    "$ADB" logcat -c
    "$ADB" shell monkey -p "$(app_id)" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
    sleep 3
    log ;;
  log) log ;;
  crash) crash ;;
  log-tag) "$ADB" logcat -d -s "${2:?tag}" | tail -300 ;;
  connect) "$ADB" connect "${2:?ip:port}" ;;
  ui) ui ;;
  shot) "$ADB" exec-out screencap -p > "${2:?file.png}" ;;
  start) "$ADB" shell monkey -p "$(app_id)" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 ;;
  home) "$ADB" shell input keyevent HOME ;;
  back) "$ADB" shell input keyevent BACK ;;
  input) shift; "$ADB" shell input "$@" ;;
  perf-reset) "$ADB" shell dumpsys gfxinfo "$(app_id)" reset >/dev/null ;;
  perf) "$ADB" shell dumpsys gfxinfo "$(app_id)" | grep -E '^(Stats since|Uptime|Total frames|Janky frames|[0-9]+th percentile|Number )' ;;
  install-apk) "$ADB" install -r "${2:?file.apk}" | tail -1 ;;
  stylus)
    shift; path="input stylus motionevent DOWN $1 $2"; shift 2
    while [ $# -ge 2 ]; do path="$path; input stylus motionevent MOVE $1 $2"; x=$1; y=$2; shift 2; done
    "$ADB" shell "$path; input stylus motionevent UP $x $y" ;;
  pull-pdf)
    newest=$("$ADB" shell 'ls -t /sdcard/Download/*.pdf | head -1' | tr -d '\r')
    echo "$newest"; MSYS_NO_PATHCONV=1 "$ADB" exec-out "cat '$newest'" > "${2:?file.pdf}" ;;
  record)
    file="${2:?file.mp4}"; seconds="${3:?seconds}"; shift 3
    MSYS_NO_PATHCONV=1 "$ADB" shell "screenrecord --time-limit $seconds --bit-rate 20000000 /data/local/tmp/an.mp4 & sleep 1.5; input $*; wait"
    MSYS_NO_PATHCONV=1 "$ADB" exec-out cat /data/local/tmp/an.mp4 > "$file"
    MSYS_NO_PATHCONV=1 "$ADB" shell rm /data/local/tmp/an.mp4 ;;
  kill) "$ADB" shell "run-as $(app_id) kill -9 \$(pidof -s $(app_id))" ;;
  *) sed -n '2,21p' "$0"; exit 1 ;;
esac
