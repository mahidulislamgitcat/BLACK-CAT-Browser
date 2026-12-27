# BLACK CAT Browser — Project Status

## Current architecture

| Platform | Browser engine | UI / integration |
|---|---|---|
| Desktop | Chromium bundled with Electron | Electron main process + sandboxed WebContentsView tabs |
| Android | GeckoView 152 (Mozilla Gecko) | Kotlin browser UI + engine-neutral session interface |

The Android engine adapter is intentionally not a WebView wrapper. GeckoView is the full browser engine used by Firefox for Android and Firefox Focus; it bundles the engine, which increases APK size but avoids depending on the device's independently updated WebView provider.

## Android implementation status

| Area | Implemented | Remaining work |
|---|---|---|
| Browser foundation | GeckoView navigation, tabs, omnibox, search-provider registry | Physical-device and lifecycle stress testing |
| Everyday browser | Tab titles, SAF downloads, download history, filename sanitization | Resume/retry, progress notifications, malware scanning |
| Privacy | Private sessions, tracking protection, default-deny Android/media permissions, notification prompt, website-data clearing | Per-site permission management and a full privacy audit |
| Page tools | Find-in-page, PDF export, Android print dialog | Dedicated reader mode and PDF annotation |
| Recovery/accessibility | URL/title tab snapshots, selected-tab restore, web-aware back handling, control descriptions | Full Gecko SessionState and TalkBack audit |
| Portable backup | Password-based PBKDF2-HMAC-SHA256 + AES-256-GCM export/import | Backup format migration/version compatibility tests |
| Release | APK/AAB build, optional signing and tag-based publishing | Configure signing secrets and validate on physical devices |

### Android privacy boundaries

- Private tab URLs are not written to history or persisted open-tab snapshots.
- Private tabs are not included in encrypted backups.
- Downloaded file contents are written only after the user selects a destination through Android's Storage Access Framework.
- Clearing browsing data closes open tabs and asks GeckoView to clear its website storage; it also clears browser-owned history, bookmarks, download metadata and tab snapshots. It does not delete files the user previously saved to device storage.
- Camera, microphone and geolocation requests are denied by default. Notification permission requests show a site-specific allow/block prompt.

## Desktop security and reliability

- Remote websites run in separate WebContentsView instances with sandboxing, context isolation and Node integration disabled.
- The local browser UI has a restrictive Content Security Policy and the top-level window is locked to its local renderer.
- Main-process IPC now validates that requests come from the trusted local main frame.
- Web-content permission requests are denied until the product has a per-site permission UI.
- Web-tab navigation is restricted to HTTP/HTTPS; unexpected window creation is denied and safe HTTP/HTTPS popups become tabs.
- Persistent history/bookmarks/download metadata is stored in the Electron user-data directory. The app does not currently provide encrypted desktop profile storage.

## Build and release

Android uses JDK 17, Android Gradle Plugin 8.9.1, Kotlin Gradle Plugin 2.3.21, Gradle 8.13, compile/target SDK 36 and minSdk 26.

Release APKs enable R8 and resource shrinking and are split into ARM64-v8a and armeabi-v7a builds. No universal APK is included in the release artifact. The AAB is generated for Play delivery. GeckoView's native engine remains a significant unavoidable part of the package; actual APK sizes must be measured from the completed CI artifact rather than estimated.

Android CI publishes separate black-cat-android-apks and black-cat-android-aab artifacts. This lets users download only installable APKs without the larger AAB. Unit/instrumentation reports are separate, and debug APKs are omitted.

Signed release publication requires repository secrets:
- ANDROID_KEYSTORE_BASE64
- ANDROID_KEYSTORE_PASSWORD
- ANDROID_KEY_ALIAS
- ANDROID_KEY_PASSWORD

Never commit a keystore or signing password. Unsigned artifacts are not Play Store-ready.

## Verification policy

A workflow is considered verified only after the relevant job finishes successfully. Android validation requires JVM tests, connected emulator instrumentation, release APK/AAB build and artifact upload. Desktop validation requires syntax/unit tests plus platform package builds. Emulator success does not replace physical-device testing, particularly for Android OEM behavior, real downloads, permissions, memory pressure and lifecycle events.

See [Testing workflow](docs/TESTING_WORKFLOW.md) and [Android release guide](docs/ANDROID_RELEASE.md).
