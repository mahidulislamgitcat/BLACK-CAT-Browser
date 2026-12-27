# BLACK CAT Browser — Verification and Release Workflow

## Pull request checks

The unified workflow runs these tracks:

1. **Desktop validation:** Node.js syntax checks and desktop unit tests.
2. **Android runtime validation:** Android JVM unit tests, an API 35 x86_64 emulator, a fresh MainActivity launch, GeckoView attachment and Activity recreation.
3. **Android release build:** R8/resource-shrunk, ABI-split release APKs and an AAB. Test reports are uploaded separately from release binaries.
4. **Desktop packaging:** Linux AppImage, Windows installer/ZIP and macOS package builds.
5. **Source archive:** a ZIP containing all tracked source files.

## Android emulator acceleration in CI

The Linux instrumentation job enables KVM permissions before starting the x86_64 Android emulator. GitHub-hosted Linux runners support hardware-accelerated Android virtualization when the runner user can access /dev/kvm. The workflow enables the KVM udev rule, verifies /dev/kvm, and leaves emulator VM acceleration enabled. It does not force TCG software emulation: doing so previously caused repeated ADB offline responses and very slow startup.

The instrumentation script streams Logcat and Gradle test output into android-ci-diagnostics/. The diagnostics artifact is uploaded if Android validation fails.

## Local Android verification

Run unit tests and a debug APK build:

```bash
gradle -p android testDebugUnitTest assembleDebug
```

With an Android emulator or connected physical device running:

```bash
gradle -p android connectedDebugAndroidTest
```

Build optimized release outputs (unsigned unless all signing secrets are configured):

```bash
gradle -p android assembleRelease bundleRelease
```

Release APKs are split into ARM64-v8a and armeabi-v7a outputs. The AAB is generated separately. Do not distribute the debug APK as a production release.

## Android startup diagnostics

If startup or Activity recreation instrumentation fails, the workflow uploads Android Logcat as the black-cat-android-diagnostics artifact. Filter the log for FATAL EXCEPTION, BlackCatBrowser, Gecko, AndroidRuntime and native tombstone messages.

A GeckoView content-process crash or kill is handled by reopening the closed GeckoSession and loading its last URL once. A second content-process failure is surfaced to the user instead of repeatedly restarting the same tab.

## Physical-device acceptance

An emulator is a CI smoke test, not proof that every physical phone is supported. Before calling a release device-verified, test clean install and first launch, navigation, back/forward, tab creation/closing, private browsing, downloads, PDF export, backup import/export, and background/foreground behavior on the target Android phone. Capture adb logcat -v threadtime if it still closes.

## Release gate

Use the tag-triggered release step only after pull-request CI checks are green. A release is store-ready only when all four signing secrets are configured and APK/AAB signatures are verified. Never commit a keystore or signing password.
