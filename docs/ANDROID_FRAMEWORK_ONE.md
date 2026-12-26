# BLACK CAT Browser — Framework One (Android)

## 1. Goal

Build the Android browser around a stable browser core and replaceable providers. The UI and browser features must not import Gecko-specific classes. Only the Gecko adapter is allowed to know about GeckoView APIs.

## 2. Architecture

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

## 3. Rendering engine contract

`BrowserEngine` creates a `BrowserEngineSession`. A session exposes only the operations the browser core needs: view, current URL, load, back, forward, reload, stop and destroy.

To add a future engine:

1. Add its Android dependency and platform requirements.
2. Implement `BrowserEngine`.
3. Implement `BrowserEngineSession` by wrapping the engine's native tab/session object.
4. Translate native callbacks into `EngineCallbacks`.
5. Register the adapter in `MainActivity`'s `BrowserEngineRegistry` initialization.
6. Add engine-specific tests and verify security, permissions, downloads, cookies, media and lifecycle behavior.

Do not expose engine-specific classes in the browser core or UI. A new engine is not considered supported until its adapter passes those tests.

## 4. Search provider contract

Every search provider implements `SearchProvider` and turns a text query into a URL. The registry owns the active provider. To add another provider, register a new `TemplateSearchProvider` or implement `SearchProvider` for a provider with a more complex query protocol.

Search providers are independent of rendering engines: any registered engine can load any provider's search URL.

## 5. Navigation flow

```text
Address bar input
  -> OmniboxResolver
      -> HTTP/HTTPS URL -> BrowserEngineSession.loadUrl
      -> plain text      -> active SearchProvider.buildSearchUrl
  -> GeckoViewEngine session
  -> GeckoView / Gecko runtime
  -> EngineCallbacks
  -> Browser UI + history store
```

Only HTTP and HTTPS explicit schemes are accepted by the omnibox. Internal schemes such as file:, data: and javascript: are rejected.

## 6. Current implementation boundary

| Area | Framework One status |
|---|---|
| Android UI and navigation shell | Initial implementation |
| GeckoView integration | Default adapter implemented |
| Engine registry / extension point | Implemented |
| Search provider registry | Implemented (Google, DuckDuckGo, Bing) |
| URL/search classification | Implemented |
| Tabs | Basic in-memory tabs |
| History / bookmarks | Browser-owned local metadata |
| Cookies / cache / site storage | Delegated to GeckoView; full controls not yet implemented |
| Download manager | Not yet implemented in GeckoView adapter |
| Permission prompts / private profiles | Not yet implemented |
| Passwords / sync / extensions / devtools | Future phases |

## 7. Build

Requires JDK 17, Android SDK 35 and Gradle 8.9-compatible Android Gradle Plugin. GeckoView is resolved from Mozilla's Maven repository.

```bash
gradle -p android assembleDebug
```

The APK is written to `android/app/build/outputs/apk/debug/app-debug.apk`.

## 8. Rules for future phases

- Keep engine APIs behind adapters.
- Keep search providers separate from rendering engines.
- Keep browser-owned metadata separate from website-owned storage.
- Treat web content as untrusted.
- Do not claim private browsing, process isolation, download scanning or secure password storage until those features are implemented and tested.
- Document per-platform capabilities; GeckoView is the Android engine, not a cross-platform desktop engine.
