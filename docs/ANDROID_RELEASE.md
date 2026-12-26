# BLACK CAT Browser — Android Release Guide

## Release pipeline

The workflow `.github/workflows/android-release.yml` runs when a tag matching `v*` is pushed or manually dispatched. It runs Android unit tests and builds:

- Release APK: `android/app/build/outputs/apk/release/app-release.apk`
- Android App Bundle: `android/app/build/outputs/bundle/release/app-release.aab`

The app requires Android 8.0 (API 26) or newer and targets Android 16 (API 36), the current Google Play submission requirement for new apps and updates. The workflow uses AGP 8.9.1 with Kotlin Gradle Plugin 2.0.21 and Gradle 8.11.1, and uploads the outputs as a GitHub Actions artifact. It publishes a GitHub Release from a tag only when signing is configured.

## Configure release signing

Create a release keystore on a trusted machine and protect its backup securely. Never commit the keystore or its passwords to the repository.

In GitHub, open **Settings → Secrets and variables → Actions → New repository secret** and add:

| Secret | Value |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | Base64 encoding of the release keystore file |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore password |
| `ANDROID_KEY_ALIAS` | Key alias inside the keystore |
| `ANDROID_KEY_PASSWORD` | Private-key password |

Example local encoding command:

```bash
base64 -w 0 blackcat-release.jks > blackcat-release.jks.base64
```

On macOS, use `base64 blackcat-release.jks | tr -d '\\n'` to generate a single-line value. Copy the encoded contents into the GitHub secret; do not upload the keystore file itself to GitHub.

All four secrets are required. If any is absent, the workflow deliberately emits an unsigned artifact and does not publish a GitHub Release. Unsigned APK/AAB files are for build inspection only, not production distribution.

## Make a release

1. Confirm Android CI is green and test the APK on supported physical Android devices.
2. Configure the four signing secrets.
3. Create a version tag, for example `v1.5.1`, on the commit intended for release.
4. Push the tag.
5. Review the workflow run and verify the signed APK/AAB before distribution.

The GitHub Release workflow does not upload to Google Play Console. Store enrollment, Play App Signing, privacy-policy review, content declarations and staged rollout are separate release-management steps.

## Current readiness boundary

This is release automation scaffolding. It does not certify the app as production-ready. The Android build, GeckoView API compatibility, privacy behavior, accessibility, device compatibility and signing setup must all pass their respective checks first.
