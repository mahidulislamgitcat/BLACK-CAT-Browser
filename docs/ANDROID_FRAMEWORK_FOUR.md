# BLACK CAT Browser — Framework Four (Page Tools)

## Implemented

- Find in page uses GeckoSession.getFinder().find(), with Next and Previous actions and GeckoView-managed highlighted matches.
- Closing the find dialog clears highlighted matches.
- Save page as PDF uses GeckoSession.saveAsPdf() and Android's Storage Access Framework file picker.
- Print page generates a PDF from GeckoView and opens the Android system print dialog using PrintManager and the app's own PdfStreamPrintAdapter.
- PDF documents loaded as pages continue to use GeckoView's built-in PDF viewing capability.

## Architecture boundary

The browser UI calls only the engine-neutral BrowserEngineSession methods: findInPage, clearFindMatches, saveAsPdf and printPage. GeckoSession, SessionFinder and saveAsPdf integration remain inside the Gecko adapter; PrintManager use and PdfStreamPrintAdapter are app-owned platform code.

## Data handling

- PDF export asks the user to choose a destination.
- PDF exports are not added to download history automatically.
- Generated PDF streams are closed after saving, cancellation, failure or Activity destruction.
- Printing is an explicit user action and is handed to Android's print subsystem.

## Not included

- A custom PDF renderer or annotation editor.
- Dedicated reader mode (no stable, supported public GeckoView reader-mode API is exposed by this app).
- Media playlists, audio/video downloading or casting manager.
- Background print/export jobs restored after process death.

## Validation

The implementation relies on GeckoView SessionFinder and saveAsPdf APIs and the Android PrintManager. It does not use GeckoViewPrintDocumentAdapter. Build validation and physical-device tests are required before treating this phase as complete.

## Build

```bash
gradle -p android testDebugUnitTest assembleDebug
```
