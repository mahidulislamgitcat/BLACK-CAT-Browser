#!/usr/bin/env bash
set -euo pipefail

diagnostics_dir="android-ci-diagnostics"
apk_root="android/app/build/outputs/apk"
package_name="app.blackcat.browser"
activity="${package_name}/.MainActivity"
# A crash in GeckoView or app startup often happens a few seconds after the
# first process appears, so the process must survive this window.
stability_seconds=20
mkdir -p "$diagnostics_dir"

log() {
  printf '[%s] %s\n' "$(date -u +'%Y-%m-%dT%H:%M:%SZ')" "$*"
}

# Logcat is written to a file and searched there. Piping it into `grep -q`
# under `pipefail` can report a false failure when grep exits early.
save_recent_logcat() {
  timeout 20s adb logcat -d -t 2000 > "$diagnostics_dir/release-startup-logcat.txt" 2>/dev/null || true
}

# Prints the app's PIDs as one space-separated line; empty when not running.
app_pids() {
  timeout 5s adb shell pidof "$package_name" 2>/dev/null | tr -d '\r' | tr -s ' \n' ' ' || true
}

log "Clearing emulator Logcat and starting diagnostic capture."
timeout 30s adb logcat -c
adb logcat -v threadtime > "$diagnostics_dir/logcat.txt" &
logcat_pid=$!

cleanup() {
  local exit_code=$?
  if [[ "$exit_code" -ne 0 ]]; then
    log "Smoke test exited with code $exit_code; saving recent Logcat."
    save_recent_logcat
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

# The instrumentation run above installed the debug build under the same
# package name. Remove it, then clear Logcat so the release check below only
# sees output from the release process.
log "Installing x86_64 release APK: $release_apk"
timeout 30s adb uninstall "$package_name" >/dev/null 2>&1 || true
timeout 30s adb logcat -c
install_log="$diagnostics_dir/release-adb-install.log"
timeout 120s adb install "$release_apk" 2>&1 | tee "$install_log"
# Some adb versions exit 0 even when the install was rejected, so check the text too.
if ! grep -q '^Success' "$install_log"; then
  log "adb install did not report Success."
  exit 1
fi

log "Launching $activity."
start_log="$diagnostics_dir/release-activity-start.log"
timeout 60s adb shell am start -W -n "$activity" 2>&1 | tee "$start_log"
# `am start` can exit 0 while reporting that the activity was not started.
if ! grep -q 'Status: ok' "$start_log"; then
  log "Activity manager did not report a successful launch."
  save_recent_logcat
  exit 1
fi

log "Waiting for the browser process to start."
first_pid=""
for _attempt in $(seq 1 15); do
  first_pid="$(app_pids | cut -d' ' -f1)"
  if [[ "$first_pid" =~ ^[0-9]+$ ]]; then
    break
  fi
  sleep 1
done

if ! [[ "$first_pid" =~ ^[0-9]+$ ]]; then
  log "Release APK installed but its app process did not start."
  save_recent_logcat
  exit 1
fi

log "Checking that process $first_pid stays alive for ${stability_seconds}s."
sleep "$stability_seconds"
later_pids=" $(app_pids) "
if [[ "$later_pids" != *" $first_pid "* ]]; then
  log "Release app process $first_pid did not stay running."
  save_recent_logcat
  exit 1
fi

save_recent_logcat
crash_log="$diagnostics_dir/release-startup-logcat.txt"
if grep -Fq 'FATAL EXCEPTION' "$crash_log" && grep -Fq "Process: ${package_name}," "$crash_log"; then
  log "Release app logged a fatal exception during startup."
  exit 1
fi

log "Release APK installed and launched successfully on the x86_64 Android emulator."
