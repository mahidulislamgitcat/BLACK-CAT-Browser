# BLACK CAT Browser — Project Status

## Desktop

The existing Electron desktop application and cross-platform packaging workflow are maintained in the root project. Desktop runtime and installer validation remain separate from Android validation.

## Android roadmap

| Phase | Scope | Status |
|---|---|---|
| Framework One | Browser foundation, GeckoView adapter, tabs, omnibox and search providers | Source implemented; awaiting confirmed green Android CI |
| Framework Two | Download save flow, download history, tab titles and filename safety | Source implemented; awaiting Android CI and device validation |
| Framework Three | Permission manager, private profiles, tracking protection and browsing-data controls | Planned |
| Framework Four | PDF, print, find-in-page, media and reader-mode integrations | Planned |
| Framework Five | Crash recovery, session restore, performance and accessibility validation | Planned |
| Framework Six | Optional account, encrypted sync and conflict handling | Planned |
| Release | Compatibility/security audits, signed build and update process | Planned |

## Framework Two boundaries

- Downloads use Android's Storage Access Framework; the user chooses the target location.
- No broad shared-storage permission is requested.
- Downloads do not yet support resume, retries, notifications or malware scanning.
- Private browsing and fine-grained site permissions are not implemented yet.

## Verification policy

A phase is not marked build-verified until the relevant GitHub Actions job succeeds. A debug APK is not called installable until the workflow produces and uploads the APK artifact. Device-specific behavior still requires physical Android testing.
