# BLACK CAT Browser — Verification and Release Workflow

## Pull request checks

The unified workflow runs these tracks:

1. **Desktop validation:** Node.js syntax checks and desktop unit tests.
2. **Android runtime validation:** Android JVM unit tests, API 35 x86_64 emulator instrumentation, GeckoView attachment and Activity recreation.
3. **Android release install test:** Build the optimized x86_64 release split, install it through Android Package Manager, launch MainActivity and verify the app process remains alive.
4. **Android release outputs:** Build ARM64-v8a and armeabi-v7a release APKs, verify their signatures with apksigner, and build an AAB in a separate Gradle invocation.
5. **Desktop packaging:** Linux AppImage, Windows installer/ZIP and macOS package builds.
6. **Source archive:** a ZIP containing all tracked source files.

## Android emulator acceleration in CI

The Linux instrumentation job enables KVM permissions before starting the x86_64 Android emulator. GitHub-hosted Linux runners support hardware-accelerated Android virtualization when the runner user can access /dev/kvm. The workflow enables the KVM udev rule, verifies /dev/kvm, and leaves emulator VM acceleration enabled. It does not force TCG software emulation: doing so previously caused repeated ADB offline responses and very slow startup.

The instrumentation and release-startup script streams Logcat and Gradle output into android-ci-diagnostics/. The diagnostics artifact is uploaded if Android validation fails.

The release-install check in the script requires four things: `adb install` reports Success, `am start` reports Status: ok, the app process is still running 20 seconds after it first appears, and Logcat contains no fatal exception for the package. Each failure is recorded in android-ci-diagnostics/.

## Local Android verification

Run unit tests and a debug APK build:

```bash
gradle -p android testDebugUnitTest assembleDebug
```

With an Android emulator or connected physical device running:

```bash
gradle -p android connectedDebugAndroidTest
```

Build release APKs and install one on a connected ARM64 phone:

```bash
gradle -p android assembleRelease
arm64_apk="$(find android/app/build/outputs/apk -type f -iname '*arm64-v8a*release*.apk' -print -quit)"
test -n "$arm64_apk" && test -s "$arm64_apk"
adb install -r "$arm64_apk"
```

Build the AAB separately:

```bash
gradle -p android bundleRelease
```

Release APKs are split by ABI. Gradle's ABI split filenames can vary in letter case between Android Gradle Plugin versions. CI discovers the APKs case-insensitively, verifies them, and copies the phone APKs to stable lowercase names in the artifact. The x86_64 APK is built for CI emulator smoke testing and is not part of the published phone APK artifact. When production signing secrets are absent, release APKs are signed with the Android debug key. CI restores that key from the Actions cache so test builds can be installed over each other; a changed or evicted key means an older test build must be uninstalled first. Configure the persistent release keystore before distributing updates or publishing a store release.

## Android startup diagnostics

If instrumentation, installation or startup fails, the workflow uploads Android Logcat as the black-cat-android-diagnostics artifact. Filter the log for FATAL EXCEPTION, BlackCatBrowser, Gecko, AndroidRuntime and native tombstone messages.

A GeckoView content-process crash or kill is handled by reopening the closed GeckoSession and loading its last URL once. A second content-process failure is surfaced to the user instead of repeatedly restarting the same tab.

## Physical-device acceptance

An emulator is a CI smoke test, not proof that every physical phone is supported. Before calling a release device-verified, test clean install and first launch, navigation, back/forward, tab creation/closing, private browsing, downloads, PDF export, backup import/export, and background/foreground behavior on the target Android phone. Capture adb logcat -v threadtime if it still closes.

For manual installation, download the APK artifact ZIP, extract it, and install the ABI-specific APK (ARM64-v8a on most recent Android phones). Do not try to install the ZIP or the AAB file directly.

## Release gate

Use the tag-triggered release step only after pull-request CI checks are green. A release is store-ready only when all four persistent signing secrets are configured and APK/AAB signatures are verified. Never commit a keystore or signing password.
