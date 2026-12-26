# BLACK CAT Browser — Project Status

## Desktop

The existing Electron desktop application and cross-platform packaging workflow are maintained in the root project. Desktop runtime and installer validation remain separate from Android validation.

## Android roadmap

| Phase | Scope | Status |
|---|---|---|
| Framework One | Browser foundation, GeckoView adapter, tabs, omnibox and search providers | Source implemented; awaiting confirmed green Android CI |
| Framework Two | Download save flow, download history, tab titles and filename safety | Source implemented; awaiting Android CI and device validation |
| Framework Three | Private tabs, tracking protection, permission defaults and browsing-data clearing | Source implemented; awaiting Android CI and device validation |
| Framework Four | PDF, print, find-in-page, media and reader-mode integrations | Planned |
| Framework Five | Crash recovery, session restore, performance and accessibility validation | Planned |
| Framework Six | Optional account, encrypted sync and conflict handling | Planned |
| Release | Compatibility/security audits, signed build and update process | Planned |

## Framework Three boundaries

- Private tabs use GeckoSession private mode; private page visits and private download records are not written to browser history.
- Tracking protection is enabled on each Gecko session.
- Website notification permission is requested with a site-specific prompt; camera, microphone, geolocation and other Android runtime permissions are denied by default until an explicit OS permission flow is implemented.
- Clear all browsing data closes active tabs before asking GeckoView to clear its runtime data. It removes browser history, bookmarks and download-list metadata but does not delete files that the user saved to device storage.
- Per-site permission revocation UI and fine-grained runtime permission grants remain future work.

## Framework Two boundaries

- Downloads use Android's Storage Access Framework; the user chooses the target location.
- No broad shared-storage permission is requested.
- Downloads do not yet support resume, retries, notifications or malware scanning.
- Private browsing and fine-grained site permissions are not implemented yet.

## Verification policy

A phase is not marked build-verified until the relevant GitHub Actions job succeeds. A debug APK is not called installable until the workflow produces and uploads the APK artifact. Device-specific behavior still requires physical Android testing.
