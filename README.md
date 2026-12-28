# BLACK CAT Browser

BLACK CAT Browser contains two separate applications:

- **Desktop:** Electron + Chromium, using WebContentsView for isolated web-content tabs.
- **Android:** Kotlin + GeckoView (Mozilla's Firefox web engine), with a browser-engine adapter boundary.

## Android toolchain

- JDK 17
- Android Gradle Plugin 8.9.1
- Kotlin Gradle Plugin 2.3.21
- Gradle 8.13
- Android SDK / target API 36
- Minimum Android API 26 (Android 8.0), required by the pinned GeckoView 152 dependency.

Build locally:

```bash
gradle -p android testDebugUnitTest assembleDebug
```

The debug APK is generated at android/app/build/outputs/apk/debug/app-debug.apk.

## Android features and boundaries

The Android application currently includes GeckoView navigation, multiple tabs, URL/title tab restoration, bookmarks, history, Google/DuckDuckGo/Bing search, Storage Access Framework downloads, private tabs, tracking protection, default-deny camera/microphone/location permissions, notification prompts, browsing-data clearing, find-in-page, PDF export/printing and password-encrypted portable backup.

Important limits:
- Restoration stores URL/title snapshots, not full Gecko session state (back/forward list, scroll, form values or zoom).
- Downloads do not yet support resume/retry or malware scanning.
- Per-site permission management, password vault, extensions and hosted cloud sync are not implemented.
- Private tabs are excluded from history, bookmarks and persisted tab snapshots. Private downloads are not added to download history.
- Encrypted backup includes normal history, bookmarks and open-tab URLs/titles only; it excludes private tabs, cookies, passwords, download contents and local file URIs.

## Android APK size strategy

The release build enables R8 code shrinking and resource shrinking. Release APKs are split into ARM64-v8a and armeabi-v7a variants; there is no universal APK in the release artifact. The AAB is also generated for Play delivery, where Google Play can serve device-specific splits. GeckoView is a self-contained browser engine, so its native runtime remains a major part of the install size; shrinking must not remove required engine code.

The CI publishes black-cat-android-apks (installable ARM APKs with stable lowercase filenames plus signing-status text) and black-cat-android-aab (the AAB) as separate artifacts, so users can download only the APKs without also downloading the larger bundle. Test reports are uploaded separately; the debug APK is omitted.

## Desktop security model

- Remote pages run in sandboxed WebContentsView instances with Node integration disabled and context isolation enabled.
- The local browser UI has a restrictive Content Security Policy.
- Main-window navigation is locked to the local UI; web tabs accept only HTTP/HTTPS navigation.
- Site permission requests and permission checks are denied until per-site permission controls exist.
- Privileged IPC calls validate the sender frame and only accept the local main renderer.
- New-window requests from web pages are converted into safe HTTP/HTTPS tabs; unexpected windows are denied.

## CI workflow

GitHub Actions runs:
1. Desktop JavaScript syntax checks and unit tests.
2. Android JVM unit tests and hardware-accelerated emulator startup/instrumentation tests.
3. Optimized Android release APK/AAB builds and artifact uploads.
4. Linux AppImage, Windows installer/ZIP and macOS package builds.
5. A complete source ZIP.

Cross-platform package jobs are not cancelled merely because a newer commit is pushed while a matrix is running. Android release builds use the persistent signing key only when all four repository secrets ANDROID_KEYSTORE_BASE64, ANDROID_KEYSTORE_PASSWORD, ANDROID_KEY_ALIAS and ANDROID_KEY_PASSWORD are configured. Otherwise CI signs installable test APKs with the Android debug key, which is restored from the Actions cache so test builds can be installed over each other. Those APKs are not suitable for Play Store publishing or long-term distribution.

To install a CI build on a phone, see [Install BLACK CAT on an Android phone](docs/ANDROID_INSTALL.md).

See [Android release guide](docs/ANDROID_RELEASE.md), [Testing workflow](docs/TESTING_WORKFLOW.md) and [Project status](PROJECT_STATUS.md).
