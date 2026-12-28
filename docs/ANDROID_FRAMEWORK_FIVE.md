# BLACK CAT Browser — Framework Five (Recovery and Accessibility)

## Implemented

- The browser stores a minimal snapshot of up to 20 open non-private tabs: URL, title and selected-tab state.
- At startup, the saved tabs are recreated and the previously selected non-private tab becomes active.
- Only the selected tab loads at startup. Other restored tabs stay unloaded until the user switches to them, so restoring 20 tabs does not start 20 page loads at once.
- Private tabs are omitted from saved snapshots and therefore are not reopened after app restart.
- Tab snapshots are updated on navigation, title updates, tab selection, tab creation/closing and Activity stop.
- Android back handling first asks GeckoSession to process web-content close watchers (for example, a page dialog); if unhandled, browser navigation/close behavior is applied.
- Core icon-only navigation controls and address bar expose descriptive content descriptions for accessibility services.

## Recovery boundary

This phase restores page URLs and titles only. It does not restore GeckoSession back/forward history, scroll position, zoom, open forms or form contents. No private browsing URL is persisted. A saved URL can still navigate to a page that has changed or become unavailable since it was saved.

## Accessibility boundary

Content descriptions improve basic screen-reader naming for browser controls. They do not replace a complete TalkBack, keyboard navigation, dynamic font, contrast, focus-order or touch-target audit.

## Performance boundary

Inactive Gecko sessions continue to receive setActive(false), while the selected tab is active. This allows GeckoView to apply its own lifecycle and scheduling behavior. No custom process-kill policy or benchmark-driven memory tuning is claimed.

## Build and test

```bash
gradle -p android testDebugUnitTest assembleDebug
```

The Android CI and real-device tests must pass before this phase is considered verified.
