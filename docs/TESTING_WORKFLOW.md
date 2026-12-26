# BLACK CAT Browser — Verification Workflow

## Pull request gate

The main CI workflow uses separate checks so a green desktop build cannot hide an Android failure:

1. **Desktop validation:** Node.js syntax checks and the existing desktop unit-test suite.
2. **Android emulator smoke:** Android unit tests, instrumentation tests on a clean API 35 emulator, and a debug APK build.
3. **Desktop packaging:** Linux AppImage, Windows installer and macOS packages after desktop validation passes.

The Android instrumentation suite launches MainActivity on a fresh emulator install and verifies that GeckoView is attached to the browser UI. It then recreates the Activity and verifies the browser view attaches again. This catches native startup or Activity-recreation crashes that a compile-only APK build cannot catch.

The workflow also:
- uses read-only repository permissions;
- cancels superseded runs for the same branch or pull request;
- preserves the APK as a downloadable artifact;
- uploads emulator logcat as a failure artifact to help diagnose startup crashes.

## Local Android verification

Run the same build and unit checks locally:

```bash
gradle -p android testDebugUnitTest assembleDebug
```

With an Android emulator or connected device running:

```bash
gradle -p android connectedDebugAndroidTest
```

## Physical-device acceptance

An emulator is a CI smoke test, not a replacement for device validation. Before calling a release device-verified, test a clean install and first launch, browser navigation, back/forward, tab creation/closing, private browsing, downloads, PDF export, backup import/export, and app background/foreground behavior on a real Android device.

## Release gate

Use the tag-triggered Android release workflow only after the pull-request CI checks are green. Production distribution still requires all four signing secrets and a separately verified signed APK/AAB. Never put a keystore or signing password in the repository.
