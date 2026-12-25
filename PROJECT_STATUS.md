# Project status

## Issues found and fixed

- Popup links now open in the newly created active tab.
- Ctrl+Shift+T restores the last closed tab instead of triggering Ctrl+T.
- Bookmarks, browsing history, and download records persist in the app's user-data folder.
- Downloads still in progress when the browser closes are labelled as interrupted on the next launch.
- Clear browsing data clears browser history, site storage, and cache.
- Browser content starts directly below the 130 px browser toolbar.
- Added a Bookmarks menu entry and Ctrl+Shift+O shortcut.
- Fixed address parsing for domains, localhost, IP loopback, and search terms; blocked executable/local-file URL schemes.
- Migrated deprecated BrowserView usage to WebContentsView and close tab contents when they are no longer needed.

## Automated validation

- GitHub Actions: passed on the WebContentsView migration commit.
- npm install: passed.
- npm test: passed (JavaScript syntax checks and six URL normalization tests).

## Still requires desktop validation

A full interactive desktop launch, real website navigation, download testing, and installer packaging have not been exercised in this CI environment. Please run:

```bash
npm install
npm test
npm start
npm run dist
```
