#!/usr/bin/env bash
# Build, install and run AndroidNotes on the tablet, with short filtered output for agents.
# Usage: bash scripts/device.sh <check|install [release]|run [release]|log|crash|connect <ip:port>>
#   check    list devices; fail if none or several (set ANDROID_SERIAL to pick one)
#   install  build the debug APK and install it; "install release" takes the signed one (docs/signing.md)
#   run      install, clear the logs, launch the app, then print its warnings and errors
#   log      warnings and errors of the running app (last 60 lines)
#   crash    the crash buffer (last 40 lines)
#   connect  adb connect for wireless debugging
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
  local output filtered apk task variant="${1:-debug}"
  case "$variant" in
    debug) task=assembleDebug ;;
    release) task=assembleRelease ;;
    *) echo "Unknown build: $variant (debug or release)"; exit 1 ;;
  esac
  apk="app/build/outputs/apk/$variant/app-$variant.apk"
  check
  # Trust Gradle's exit code: an APK left by an older build may still be there.
  if ! output=$(./gradlew "$task" -q 2>&1); then
    filtered=$(awk '/What went wrong/ {n=5} n-- > 0 || /^e:|error:|FAILED/' <<<"$output" | head -40 || true)
    # No match means Gradle never ran (Java, wrapper download): show the start of the output.
    [ -n "$filtered" ] || filtered=$(head -20 <<<"$output")
    printf '%s\n' "$filtered"
    echo "Build failed: nothing installed"
    exit 1
  fi
  [ -f "$apk" ] || { echo "Build failed: no APK"; exit 1; }
  if ! output=$("$ADB" install -r "$apk" 2>&1); then
    tail -3 <<<"$output"
    if grep -q INSTALL_FAILED_UPDATE_INCOMPATIBLE <<<"$output"; then
      echo "The installed app has another signing key. Do NOT uninstall it: that deletes the notes."
      echo "Follow docs/signing.md, \"Change the key of an installed app\"."
    fi
    exit 1
  fi
  tail -1 <<<"$output"
}

log() {
  local pid
  pid=$("$ADB" shell pidof -s "$(app_id)" | tr -d '\r' || true)
  if [ -z "$pid" ]; then echo "App not running."; crash; return; fi
  "$ADB" logcat -d --pid="$pid" '*:W' | tail -60
}

crash() { "$ADB" logcat -d -b crash | tail -40; }

case "${1:-}" in
  check) check ;;
  install) install "${2:-}" ;;
  run)
    install "${2:-}"
    "$ADB" logcat -c
    "$ADB" shell monkey -p "$(app_id)" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
    sleep 3
    log ;;
  log) log ;;
  crash) crash ;;
  connect) "$ADB" connect "${2:?ip:port}" ;;
  *) sed -n '2,9p' "$0"; exit 1 ;;
esac
