# Install BLACK CAT on an Android phone

## 1. Pick the right APK

The CI artifact contains two phone builds:

| File | Use it for |
|---|---|
| `app-arm64-v8a-release.apk` | Almost every phone made since about 2018 (64-bit ARM). Try this first. |
| `app-armeabi-v7a-release.apk` | Older 32-bit ARM phones. Use it only if the arm64 file is refused. |

The app needs **Android 8.0 (API 26) or newer**.

## 2. Get the file onto the phone

GitHub Actions artifacts are always downloaded as a **ZIP file**. Android cannot install a ZIP.

1. Open the workflow run in GitHub, then download **black-cat-android-apks**.
2. Extract the ZIP. On a phone, use the Files app; on a computer, unzip it.
3. Copy the `.apk` file that matches your phone to the phone (USB, cloud drive, or the same download folder).
4. Open the APK in the Files app. If Android asks, allow installs from that app (Settings → Apps → Special access → Install unknown apps).

## 3. Upgrading from an older build

Each CI build has a higher version code than the one before it, and the signing key stays the same across runs, so installing a newer build over an older one should simply update the app. Your history, bookmarks and open tabs are kept.

If Android reports that the package conflicts with an existing package, the installed copy was signed with a different key. This happens when the build was made before the signing key was cached, or when the cache has expired. To fix it:

1. Open BLACK CAT → menu (⋮) → **Export encrypted backup** and save the file (optional, but keeps your data).
2. Uninstall BLACK CAT.
3. Install the new APK, then use **Import encrypted backup** if you saved one.

## 4. Error messages

| Message on the phone | Cause | What to do |
|---|---|---|
| App not installed, package appears to be invalid | You tried to install the ZIP, or the download was incomplete. | Extract the ZIP and install the `.apk` inside. Download again if the file is damaged. |
| App not installed, package conflicts with an existing package | The installed copy has a different signing key. | Follow section 3. |
| App can't be installed on this device / requires a newer version of Android | The phone runs Android 7 or older. | The app cannot run on that phone. |
| Blocked by Play Protect / unsafe app | The APK is a CI test build, not a store release, so Play Protect has no reputation for it. | Choose "Install anyway" only if you downloaded it from this repository's own workflow run. |
| App installs but closes immediately | A release-only crash. | Collect the log: download **black-cat-android-diagnostics** from the same run, and look for `FATAL EXCEPTION` and `BlackCatBrowser`. Report it with the log. |
| App is slow to open the first time | The GeckoView browser engine is large and is started on launch. | Wait for the first launch to finish and close other apps. Very old phones with 2 GB of RAM or less may remain slow. |

## 5. What CI can and cannot prove

The CI emulator test installs the release APK and checks that it launches and stays alive for 20 seconds. It does not test a real phone's GPU, memory, OEM battery rules or the phone's storage. If the app behaves differently on your phone, the logcat from the diagnostics artifact is the first thing to check.
