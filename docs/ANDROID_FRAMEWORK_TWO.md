# BLACK CAT Browser — Framework Two (Everyday Browser)

## Goal

Build on Framework One and add an everyday-browser download workflow while keeping the rendering engine behind the BrowserEngine contract.

## Added in this phase

- GeckoView download responses are surfaced through an engine-neutral BrowserDownloadRequest.
- Android's Storage Access Framework file picker (ACTION_CREATE_DOCUMENT) is used instead of broad shared-storage permissions.
- Download streams are copied on a single background executor.
- Completed downloads are stored locally and shown in the Downloads menu.
- Saved files can be opened with an Android app that supports their MIME type.
- Gecko page titles are propagated to browser tabs and the tab switcher.
- Suggested filenames come from Content-Disposition or the response URL, with decoding and path-component stripping.

## Download data flow

```text
GeckoSession.ContentDelegate.onExternalResponse
  -> GeckoView adapter parses response metadata
  -> BrowserDownloadRequest
  -> Browser UI queue
  -> Android ACTION_CREATE_DOCUMENT
  -> background stream copy
  -> BrowserDataStore download history
  -> Downloads menu / Android ACTION_VIEW
```

## Storage and permissions

No READ_EXTERNAL_STORAGE or WRITE_EXTERNAL_STORAGE permission is added. The user chooses a destination using the system document picker. The app stores the selected URI for the Downloads list. The one-shot response body is closed after save or cancellation.

## Limitations

- Downloads are not resumable.
- In-progress downloads are not restored after process death.
- No malware scanning or automatic execution is performed.
- Downloads may fail if the response stream times out or the selected document provider becomes unavailable.
- Pause/resume, retry, transfer notifications and queue controls are future work.

## Validation

Pure Kotlin tests cover Content-Disposition parsing, UTF-8 filename decoding, path traversal stripping, URL fallback and MIME extension fallback. GitHub Actions must pass testDebugUnitTest and assembleDebug before this phase is marked build-verified.

## Build

```bash
gradle -p android testDebugUnitTest assembleDebug
```
