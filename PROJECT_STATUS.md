# Project status

## Issues found and fixes pushed

- Popup links now open in the newly created active tab rather than a hidden tab.
- Ctrl+Shift+T now restores the last closed tab instead of being intercepted by the Ctrl+T shortcut.
- Bookmarks, browsing history, and download records are persisted in the application's user-data folder.
- Interrupted downloads are labelled as interrupted after the application restarts.
- Clear browsing data now clears both site storage and the browser cache.
- Browser content now starts directly below the 130 px browser toolbar without a blank strip.
- Added a visible Bookmarks menu entry and Ctrl+Shift+O shortcut.
- Extracted address normalization into a small testable module and added URL handling tests.

## Validation

GitHub Actions previously passed the JavaScript syntax-check workflow. The new update adds unit tests for address handling; the new CI run must complete before its result can be confirmed.

Run locally:

```bash
npm install
npm test
npm start
```

A full desktop runtime and installer build still require testing on the target operating systems.
