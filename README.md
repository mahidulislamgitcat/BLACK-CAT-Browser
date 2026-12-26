# BLACK CAT Browser

A desktop browser built with Electron and Chromium.

- **Product:** BLACK CAT Browser
- **Developer:** Mahidul Islam
- **Platforms:** Windows, macOS, Linux
- **Runtime:** Electron + Chromium
- **Version:** 1.0.3

## Features

- Multi-tab browsing, including popup links opening in a new active tab
- Address bar with URL detection and web-search fallback
- Back, forward, reload, stop, and home navigation
- Bookmarks, browsing history, and download records saved between sessions
- Download manager with open and reveal actions
- Find in page and keyboard shortcuts
- Clear browsing history, site storage, and cache
- Developer tools
- WebContentsView-based tab rendering

## Requirements

Node.js 20+ and npm.

## Run

```bash
npm install
npm start
```

## Test and package

```bash
npm test
npm run dist
```

Packaged installers are generated in the release/ directory.

## Source layout

- src/main.js — Electron main process, window and tab management
- src/preload.js — restricted IPC bridge
- src/url.js — URL normalization and safe navigation target selection
- src/renderer/index.html — browser interface markup
- src/renderer/renderer.js — browser UI logic and IPC client
- src/renderer/styles.css — browser interface styling
- test/url.test.js — URL handling tests

## Security note

The renderer uses context isolation, sandboxing, disabled Node integration, and a limited preload API. This early-stage project has not undergone a complete security audit.


## Android — Framework One

The Android application is built around an engine-independent browser core.

- **Default rendering engine:** Mozilla GeckoView (Gecko).
- **Rendering abstraction:** `BrowserEngine` and `BrowserEngineSession`.
- **Engine registration:** `BrowserEngineRegistry`; future Blink/WebKit adapters can be registered without rewriting tabs or the omnibox.
- **Search abstraction:** `SearchProvider` and `SearchProviderRegistry`; Google, DuckDuckGo and Bing are selectable providers.
- **Core modules:** tab model, omnibox URL/search classification, browser-owned history and bookmarks.
- **Android UI:** `MainActivity` is the composition root and talks to the engine through the adapter contract.

Build the Android debug APK:

```bash
gradle -p android assembleDebug
```

APK output: `android/app/build/outputs/apk/debug/app-debug.apk`.

Framework One is an initial Android foundation, not a claim that every item in the complete browser blueprint is implemented. GeckoView supplies the rendering/runtime layer; additional engine adapters must be implemented and tested before they can be selected.
