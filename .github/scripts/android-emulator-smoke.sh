#!/usr/bin/env bash
set -euo pipefail

diagnostics_dir="android-ci-diagnostics"
apk_root="android/app/build/outputs/apk"
mkdir -p "$diagnostics_dir"

log() {
  printf '[%s] %s\n' "$(date -u +'%Y-%m-%dT%H:%M:%SZ')" "$*"
}

log "Clearing emulator Logcat and starting diagnostic capture."
timeout 30s adb logcat -c
adb logcat -v threadtime > "$diagnostics_dir/logcat.txt" &
logcat_pid=$!

cleanup() {
  local exit_code=$?
  if [[ "$exit_code" -ne 0 ]]; then
    log "Smoke test exited with code $exit_code; saving recent Logcat."
    timeout 20s adb logcat -d -t 2000 > "$diagnostics_dir/release-startup-logcat.txt" 2>/dev/null || true
  fi
  kill "$logcat_pid" 2>/dev/null || true
  wait "$logcat_pid" 2>/dev/null || true
  return "$exit_code"
}
trap cleanup EXIT

log "Running Android unit and emulator instrumentation tests."
timeout 30m gradle -p android --no-daemon testDebugUnitTest connectedDebugAndroidTest \
  2>&1 | tee "$diagnostics_dir/gradle-test.log"

log "Building ABI-split Android release APKs."
timeout 30m gradle -p android --no-daemon assembleRelease \
  2>&1 | tee "$diagnostics_dir/gradle-release-apk.log"

# Android Gradle Plugin uppercases ABI labels in split APK filenames
# (for example, app-X86_64-release.apk). Discover them case-insensitively.
release_apks=()
while IFS= read -r -d '' apk; do
  release_apks+=("$apk")
done < <(find "$apk_root" -type f -iname '*x86_64*release*.apk' -print0 | sort -z)

if [[ "${#release_apks[@]}" -eq 0 ]]; then
  log "Could not find a non-empty x86_64 release APK. APK files found:"
  find "$apk_root" -type f -name '*.apk' -print | sort >&2 || true
  exit 1
fi

release_apk=""
for candidate in "${release_apks[@]}"; do
  if [[ -s "$candidate" ]]; then
    release_apk="$candidate"
    break
  fi
done

if [[ -z "$release_apk" ]]; then
  log "x86_64 release APK matches were empty. APK files found:"
  find "$apk_root" -type f -name '*.apk' -print | sort >&2 || true
  exit 1
fi

log "Installing x86_64 release APK: $release_apk"
timeout 30s adb uninstall app.blackcat.browser >/dev/null 2>&1 || true
timeout 120s adb install "$release_apk" \
  2>&1 | tee "$diagnostics_dir/release-adb-install.log"

log "Launching app.blackcat.browser.MainActivity."
timeout 60s adb shell am start -W -n app.blackcat.browser/.MainActivity \
  2>&1 | tee "$diagnostics_dir/release-activity-start.log"

log "Waiting for the browser process to remain alive."
app_running=false
for _attempt in {1..15}; do
  if timeout 5s adb shell pidof app.blackcat.browser | tr -d '\r' | grep -Eq '[0-9]'; then
    app_running=true
    break
  fi
  sleep 1
done

if [[ "$app_running" != "true" ]]; then
  timeout 20s adb logcat -d -t 2000 > "$diagnostics_dir/release-startup-logcat.txt" 2>/dev/null || true
  log "Release APK installed but its app process did not remain running."
  exit 1
fi

log "Release APK installed and launched successfully on the x86_64 Android emulator."
