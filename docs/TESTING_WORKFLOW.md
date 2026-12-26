# BLACK CAT Browser — Verification and Release Workflow

## Pull request checks

The pull-request workflow runs four independent tracks:

1. **Desktop validation:** Node.js syntax checks and the desktop unit-test suite.
2. **Android runtime validation:** Android unit tests, a clean API 35 x86_64 emulator, a fresh MainActivity launch, GeckoView attachment, Activity recreation, and debug/release APK/AAB builds.
3. **Desktop packaging:** Linux AppImage, Windows installer and macOS package builds.
4. **Source archive:** a clean ZIP containing all tracked repository source files, uploaded as the `black-cat-browser-source` workflow artifact for 90 days.

## Why Android CI uses an Intel macOS runner

The previous Linux emulator job failed before the app was installed or launched. The hosted runner lacked hardware acceleration, and the Android Emulator refused software CPU emulation. That was CI infrastructure failure, not an observed BLACK CAT app crash. The Android job now uses GitHub's `macos-15-intel` runner, which provides an Intel host for the x86_64 emulator.

## Local Android verification

Run unit tests and the debug APK build:

```bash
gradle -p android testDebugUnitTest assembleDebug
```

With an Android emulator or connected physical device running:

```bash
gradle -p android connectedDebugAndroidTest
```

Build release outputs (unsigned unless all signing secrets are configured):

```bash
gradle -p android assembleRelease bundleRelease
```

## Android startup diagnostics

If startup or Activity recreation instrumentation fails, the workflow uploads Android Logcat as the `android-startup-diagnostics` artifact. Filter the log for `FATAL EXCEPTION`, `BlackCatBrowser`, `Gecko`, `AndroidRuntime`, and native tombstone messages.

A GeckoView content-process crash or kill is handled by reopening the closed GeckoSession and loading its last URL once. A second content-process failure is surfaced to the user instead of repeatedly restarting the same tab.

## Physical-device acceptance

An emulator is a CI smoke test, not proof that every physical phone is supported. Before calling a release device-verified, test clean install and first launch, navigation, back/forward, tab creation/closing, private browsing, downloads, PDF export, backup import/export, and background/foreground behavior on the target Android phone. Capture `adb logcat -v threadtime` if it still closes.

## Release gate

Use the tag-triggered Android release workflow only after the pull-request CI checks are green. A release is store-ready only when all four signing secrets are configured and the APK/AAB signatures are verified. Never commit a keystore or signing password.
