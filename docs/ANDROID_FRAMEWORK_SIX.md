# BLACK CAT Browser — Framework Six (Encrypted Backup)

## Implemented

- Portable backup envelope with a fixed magic identifier, version, KDF work factor, random salt and random AES-GCM nonce.
- Passphrase-derived 256-bit key using PBKDF2-HMAC-SHA256 (310,000 iterations).
- AES-256-GCM authenticated encryption with the envelope header supplied as additional authenticated data.
- Export and import through Android's system document picker.
- Import validates format version, payload size, number of items and every URL before replacing local browser metadata.
- Wrong passphrases, tampered files and unsupported envelope versions fail closed.
- Unit tests cover round-trip encryption, wrong passphrase, malformed envelope and too-short passphrases.

## Included data

- Normal (non-private) browsing history.
- Normal bookmarks.
- Saved normal tab URLs/titles and selected-tab marker.
- Selected search provider identifier.

## Excluded data

- Private tabs and private URLs.
- Website cookies, local storage, permissions and active website login sessions.
- Passwords (the browser does not currently implement a password vault).
- Downloaded file contents and document-provider URIs.
- App signing keys and device-specific secrets.

## Security model

The passphrase is never saved in browser preferences. Key derivation and file encryption/decryption run on a background executor. Temporary passphrase and byte arrays are cleared where practical. AES-GCM detects modification and wrong passphrases. Users must keep their passphrase safe; a forgotten passphrase cannot be recovered.

## Cloud-sync boundary

This phase provides an encrypted file that users can manually move between devices. It does not create an online account, hosted server, automatic synchronization, device pairing or conflict resolution. A live cloud service requires a selected backend/host and account lifecycle design before it can be enabled. This archive format can be reused as the client-side encrypted payload for a future sync provider.

## Build and validation

```bash
gradle -p android testDebugUnitTest assembleDebug
```

Android CI and real-device export/import testing are required before this phase is considered verified.
