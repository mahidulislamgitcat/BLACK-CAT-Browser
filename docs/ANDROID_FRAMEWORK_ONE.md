# BLACK CAT Browser — Framework One (Android)

## Goal

Build the Android browser around a stable browser core and replaceable providers. The UI and browser features must not import Gecko-specific classes. Only the Gecko adapter is allowed to know about GeckoView APIs.

## Architecture

```text
BLACK CAT Android
├── Browser UI (MainActivity)
│   ├── Address bar / navigation controls
│   ├── Tab switcher
│   └── Browser menus / settings
├── Browser Core
│   ├── BrowserTab
│   ├── OmniboxResolver
│   ├── BrowserDataStore
│   └── BrowserEngineRegistry
├── Rendering Engine Adapter
│   └── GeckoViewEngine (default)
│       └── GeckoView -> GeckoSession -> GeckoRuntime
├── Search Provider Layer
│   ├── SearchProvider
│   ├── SearchProviderRegistry
│   └── Google / DuckDuckGo / Bing templates
└── Android Platform
    ├── Activity lifecycle
    ├── SharedPreferences
    └── Android view system
```

## Rendering engine contract

BrowserEngine creates a BrowserEngineSession. A session exposes only view, current URL, load, back, forward, reload, stop and destroy.

To add a future engine:

1. Add its Android dependency and platform requirements.
2. Implement BrowserEngine.
3. Implement BrowserEngineSession around the engine's native tab/session object.
4. Translate native callbacks into EngineCallbacks.
5. Register the adapter in BrowserEngineRegistry.
6. Add engine-specific tests and verify security, permissions, downloads, cookies, media and lifecycle behavior.

Do not expose engine-specific classes in the browser core or UI. An engine is not supported until its adapter passes those tests.

## Search provider contract

Every SearchProvider turns a text query into a URL. Providers are independent of rendering engines. Register a TemplateSearchProvider or implement SearchProvider for a provider with a more complex protocol.

## Navigation flow

```text
Address bar -> OmniboxResolver
  -> HTTP/HTTPS URL -> BrowserEngineSession.loadUrl
  -> text query -> active SearchProvider.buildSearchUrl
  -> GeckoViewEngine -> GeckoView / Gecko runtime
  -> EngineCallbacks -> Browser UI + history store
```

Only HTTP and HTTPS explicit schemes are accepted by the omnibox. Internal schemes such as file:, data: and javascript: are rejected.

## Implementation boundary

| Area | Status |
|---|---|
| Android UI and navigation shell | Initial implementation |
| GeckoView integration | Default adapter implemented |
| Engine registry / extension point | Implemented |
| Search provider registry | Google, DuckDuckGo and Bing |
| URL/search classification | Implemented |
| Tabs | Basic tab model; Framework Five adds URL/title restoration |
| History / bookmarks | Browser-owned local metadata |
| Downloads | Framework Two adds a user-selected save flow and history |
| Cookies / cache / site storage | Delegated to GeckoView; browser controls not yet implemented |
| Private tabs / default-deny permissions | Framework Three implements Gecko private sessions and deny-by-default permission handling; fine-grained per-site grants remain future work |
| Passwords / sync / extensions / devtools | Future phases |

## Build

Requires Android 8.0 (API 26) or newer, JDK 17, Android SDK 36, Android Gradle Plugin 8.9.1, Kotlin Gradle Plugin 2.0.21 and Gradle 8.11.1. GeckoView is resolved from Mozilla's Maven repository.

```bash
gradle -p android testDebugUnitTest assembleDebug
```

The APK is written to android/app/build/outputs/apk/debug/app-debug.apk.

## Future-phase rules

- Keep engine APIs behind adapters.
- Keep search providers separate from rendering engines.
- Keep browser-owned metadata separate from website-owned storage.
- Treat web content as untrusted.
- Never claim private browsing, process isolation, malware scanning or secure password storage before those features are implemented and tested.
- GeckoView is the Android engine, not a cross-platform desktop engine.
