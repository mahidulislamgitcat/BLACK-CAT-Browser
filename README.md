# BLACK CAT Browser

A desktop browser starter built with Electron and Chromium.

Developer: Mahidul Islam

## Features

- Multi-tab browsing, address bar, web search, and navigation controls
- Bookmarks and browsing history
- Download manager with open/reveal actions
- Find in page, keyboard shortcuts, and developer tools
- Clear browsing history and site storage

## Requirements

Node.js 20+ and npm.

## Run

```bash
npm install
npm start
```

## Validate and package

```bash
npm test
npm run dist
```

Installers are generated in the release/ directory for Windows, macOS, and Linux. The project is an early-stage browser and has not undergone a full security audit.

## Source layout

- src/main.js — Electron main process and tab management
- src/preload.js — restricted IPC bridge
- src/renderer/index.html — browser interface markup
- src/renderer/renderer.js — interface logic
- src/renderer/styles.css — interface styles
