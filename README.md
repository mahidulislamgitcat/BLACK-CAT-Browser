# BLACK CAT Browser

BLACK CAT Browser has an Electron desktop application and an Android application with a replaceable rendering-engine adapter architecture.

## Android development phases

- Framework One — Foundation and MVP: GeckoView adapter, browser core, tabs, omnibox and search-provider registry.
  See [Framework One](docs/ANDROID_FRAMEWORK_ONE.md).
- Framework Two — Everyday Browser: tab titles, download saving through Android's system file picker, persistent download history and opening saved files.
  See [Framework Two](docs/ANDROID_FRAMEWORK_TWO.md).

The Android code lives under android/. Build and test with JDK 17, Android SDK 37, Android Gradle Plugin 9.1.1 and Gradle 9.3.1:

```bash
gradle -p android testDebugUnitTest assembleDebug
```

The debug APK is generated at android/app/build/outputs/apk/debug/app-debug.apk.

## Current Android feature boundaries

The app currently has basic navigation, in-memory tabs, bookmarks, history, configurable search provider, and user-selected download saving. Private profiles, permission management, resumable downloads, secure password storage, extensions, sync and complete privacy controls are not yet implemented.

## CI

GitHub Actions validates the desktop project, builds desktop artifacts, and runs Android unit tests before uploading the debug APK.

- Framework Three — Security and privacy: private tabs, GeckoView tracking protection, secure default-deny site permissions, notification permission prompts and website-data clearing. See [Framework Three](docs/ANDROID_FRAMEWORK_THREE.md).

- Framework Four — Page tools: GeckoView find-in-page, webpage PDF export and Android print dialog integration. PDF viewing remains delegated to GeckoView's built-in support. See [Framework Four](docs/ANDROID_FRAMEWORK_FOUR.md).

- Framework Five — Recovery and accessibility: restore non-private tab URLs after restart, maintain selected tab, and add screen-reader descriptions to browser controls. See [Framework Five](docs/ANDROID_FRAMEWORK_FIVE.md).

The Android toolchain targets compileSdk 36 because the current GeckoView dependency tree includes AndroidX Media3 libraries requiring API 36.

- Framework Six — Portable encrypted backup: AES-256-GCM encrypted export/import of normal history, bookmarks and tab URLs. This is portable offline backup, not a hosted cloud-sync service. See [Framework Six](docs/ANDROID_FRAMEWORK_SIX.md).

- Release engineering: tag-triggered Android APK/AAB release builds. Release artifacts are signed only when the four Android signing secrets are configured in GitHub; otherwise builds are explicitly unsigned and are not published as Play Store-ready releases. See [Android release guide](docs/ANDROID_RELEASE.md).

Android uses AGP built-in Kotlin support; the legacy `org.jetbrains.kotlin.android` plugin is not applied.
