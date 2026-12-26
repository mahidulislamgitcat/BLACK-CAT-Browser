# BLACK CAT Browser

BLACK CAT Browser has an Electron desktop application and an Android application with a replaceable rendering-engine adapter architecture.

## Android development phases

- Framework One — Foundation and MVP: GeckoView adapter, browser core, tabs, omnibox and search-provider registry.
  See [Framework One](docs/ANDROID_FRAMEWORK_ONE.md).
- Framework Two — Everyday Browser: tab titles, download saving through Android's system file picker, persistent download history and opening saved files.
  See [Framework Two](docs/ANDROID_FRAMEWORK_TWO.md).

The Android code lives under android/. Minimum supported OS is Android 8.0 (API 26), required by GeckoView 152. Build and test with JDK 17, Android SDK 36, Android Gradle Plugin 8.9.1 and Gradle 8.11.1. The app targets Android 16 (API 36), required for new Google Play submissions since August 31, 2026:

```bash
gradle -p android testDebugUnitTest assembleDebug
```

The debug APK is generated at android/app/build/outputs/apk/debug/app-debug.apk.

## Current Android feature boundaries

The app currently has GeckoView navigation, multiple tabs with URL/title restoration, bookmarks, history, Google/DuckDuckGo/Bing search, user-selected downloads, private tabs, tracking protection, default-deny camera/microphone/location permissions, notification prompts, browsing-data clearing, find-in-page, PDF export/printing and password-encrypted portable backup. Full Gecko session-state restoration, per-site permission management, resumable downloads, password vault, extensions and hosted cloud sync remain future work.

## CI

GitHub Actions validates the desktop project, builds desktop artifacts, and runs Android unit tests before uploading the debug APK.

- Framework Three — Security and privacy: private tabs, GeckoView tracking protection, secure default-deny site permissions, notification permission prompts and website-data clearing. See [Framework Three](docs/ANDROID_FRAMEWORK_THREE.md).

- Framework Four — Page tools: GeckoView find-in-page, webpage PDF export and Android print dialog integration. PDF viewing remains delegated to GeckoView's built-in support. See [Framework Four](docs/ANDROID_FRAMEWORK_FOUR.md).

- Framework Five — Recovery and accessibility: restore non-private tab URLs after restart, maintain selected tab, and add screen-reader descriptions to browser controls. See [Framework Five](docs/ANDROID_FRAMEWORK_FIVE.md).

The Android app uses minSdk 26 (Android 8.0) because GeckoView 152 requires API 26, and compileSdk 36 because its AndroidX Media3 dependency tree requires API 36.

- Framework Six — Portable encrypted backup: AES-256-GCM encrypted export/import of normal history, bookmarks and tab URLs. This is portable offline backup, not a hosted cloud-sync service. See [Framework Six](docs/ANDROID_FRAMEWORK_SIX.md).

- Release engineering: tag-triggered Android APK/AAB release builds. Release artifacts are signed only when the four Android signing secrets are configured in GitHub; otherwise builds are explicitly unsigned and are not published as Play Store-ready releases. See [Android release guide](docs/ANDROID_RELEASE.md).

Android uses Kotlin Gradle Plugin 2.3.21 with JVM target 17.


Latest verified CI (run 51904877704): Android unit tests and debug APK build passed, and the `black-cat-android-apk` artifact was uploaded. Physical-device testing and signed release configuration remain outstanding. See [Project Status](PROJECT_STATUS.md) and [GitHub Actions](https://github.com/mahidulislamgitcat/BLACK-CAT-Browser/actions/runs/51904877704).
