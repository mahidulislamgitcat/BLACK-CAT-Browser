# BLACK CAT Browser — Framework Three (Security and Privacy)

## Scope

Framework Three adds privacy controls using GeckoView's browser-session APIs. It deliberately keeps Mozilla-specific types inside the Gecko adapter and exposes only engine-neutral capabilities to the browser UI.

## Implemented

- Private tabs are opened with GeckoSessionSettings.usePrivateMode(true).
- Tracking protection is enabled on each GeckoSession through useTrackingProtection(true).
- Private page URLs do not enter the app's history store or persistent last-opened URL preference.
- Private tabs cannot create persistent bookmarks.
- Downloads started in private tabs can be saved, but their download metadata is not added to the persistent Downloads list.
- Website notification permission requests show an origin-specific Allow/Block prompt.
- Camera, microphone, location and other Android runtime permission requests are denied by default; media capture is denied until a complete system permission flow is added.
- Clear all browsing data closes all tabs before asking GeckoView StorageController to clear runtime data. Browser-owned history, bookmarks and download-list metadata are also cleared.
- Android Auto Backup is disabled so browser metadata is not silently copied to an account backup.

## Data-clearing behavior

The clear-data command removes GeckoView's runtime data with StorageController.ClearFlags.ALL. It also clears BLACK CAT Browser's local history, bookmark and download-list metadata. It does not delete files the user previously saved using Android's document picker.

## Security boundaries

- A private tab is a Gecko private-mode session, not a VPN or anonymity network.
- Tracking protection is GeckoView's built-in feature; it does not prevent all tracking or identify every tracker.
- Camera, microphone and location are blocked rather than granted. A later permissions phase must implement Android runtime grants and revocation safely before enabling these APIs.
- Notification permission choices are delegated to GeckoView's site-permission store. A dedicated per-site revoke screen is not yet included.
- Private downloads may still be visible in the destination chosen by the user or in Android's system file manager; the browser only avoids recording them in its persistent download list.

## Validation

The source is written against GeckoView APIs documented for session private mode, tracking protection, permission delegates and StorageController. The Android CI build and device tests must pass before this phase is marked verified.

## Future work

- Full Android runtime permission grant/revoke lifecycle.
- Per-site permission settings and revocation.
- Private tab indicator polish and close-all-private-tabs action.
- Third-party cookie controls and enhanced tracking protection levels.
- Automated permission, private-session and data-clearing instrumentation tests.
