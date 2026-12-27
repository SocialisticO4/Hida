# Encryption — Hida

This document is the reference for how Hida encrypts media on disk, how it derives and stores its keys, which attackers each measure is aimed at, and what is still not covered. It describes the native Kotlin app in `hida-android/` (version 3.6.4). The code is the truth; when this file and the code disagree, fix this file.

For the project overview and build instructions, see [README.md](./README.md). For where the crypto sits in the app, see [ARCHITECTURE.md](./ARCHITECTURE.md).

---

## Summary

- **File cipher:** ChaCha20-Poly1305, 256-bit key, 96-bit nonce, 256 KiB chunks, one 16-byte tag per chunk.
- **File key:** one random 32-byte key per vault. It exists on storage only wrapped with AES-256-GCM.
- **Wrap key (format 3):** secret → Keystore HMAC-SHA256 pepper chain (StrongBox when present) → Argon2id (at least 64 MiB) → AES-256-GCM key.
- **Secret:** 6 to 128 characters, digits-only PIN or passphrase. Never stored.
- **Biometric unlock (optional):** a second wrap of the file key under a Keystore key that only a class 3 `BiometricPrompt` `CryptoObject` can use.
- **Viewing:** decrypted bytes are served from memory through a non-exported `ContentProvider`. Nothing decrypted is written to storage, except an export the user asks for.
- **No native code:** the APK contains no `.so`. All cryptography is the platform's (Conscrypt, Android Keystore) or pure Java (Bouncy Castle's Argon2id).
- **Symmetric only:** ChaCha20-Poly1305, AES-256-GCM, HMAC-SHA256, Argon2id, PBKDF2 (format 2 only). No RSA, elliptic curves or Diffie-Hellman anywhere, so there is nothing for a quantum computer to break beyond Grover's square-root speed-up on 256-bit keys. Do not add public-key cryptography to the data path.
- **No network.** Nothing in the vault uses it. The app's `INTERNET` permission is for the calculator's currency rates alone (see ARCHITECTURE.md), and connections to any other address fail. Nothing here needs Google Play services.

---

## Threat model

Four attackers are designed against. The table says what each measure does for each one.

| | Attacker | Has | Does not have |
|---|---|---|---|
| **A1** | Offline copy | A copy of the app's data directory (backup, cloud, disk image decrypted elsewhere) | The phone's Keystore |
| **A2** | File-system extraction, after first unlock | Every file of the app, including deleted-but-recoverable flash blocks | Code execution as the app; the vault is locked |
| **A3** | Code execution as the app | Root or a kernel exploit: can read the app's files and memory and ask Keystore to use the app's keys | The secret; keys inside the TEE / StrongBox |
| **A4** | Flash forensics | Raw flash contents including blocks of deleted files | — |

| Measure | A1 | A2 | A3 | A4 |
|---|---|---|---|---|
| Keystore pepper (non-exportable HMAC key) in the KDF | Stops guessing outright: no pepper, no test | Same | Slows it: each guess needs the phone's secure hardware | — |
| Pepper rounds (HMAC chain inside the secure hardware) | — | — | Each guess costs about 300 ms of hardware time that cannot be moved to faster machines | — |
| Argon2id, ≥ 64 MiB | — (pepper already stops A1) | — | Each guess is memory-hard on whatever hardware the attacker uses | — |
| Passphrase support (6–128 characters) | — | — | The only thing that makes guessing infeasible for A3 | — |
| StrongBox for pepper / decoy / biometric keys | — | — | Key use is slower and survives a TEE compromise | — |
| `setUnlockedDeviceRequired` (Android 15+) | — | Keys unusable while the phone is locked | Keys unusable while the phone is locked, even with root | — |
| Pepper key rotation on every new wrap | — | — | An old wrap (old secret) recovered from flash is dead | Same |
| No plaintext files at all (content provider) | — | Nothing to find in the cache | — | No deleted plaintext to carve |
| Encrypted thumbnail cache | — | Thumbnails are ciphertext | — | Same |
| Wipe deletes the Keystore keys | — | — | — | Ciphertext left on flash has no key |
| No native library in the APK | — | — | No memory-unsafe code of Hida's own to exploit; hardware memory tagging applies by default on GrapheneOS | — |

Measures that bind an attacker at the unlock screen, whatever else they hold: the lockout on a monotonic clock (cannot be sped up by changing the date or rebooting), the optional erase after N failures, and truncation detection in the version 2 file format.

### What is not covered

State these plainly to users; do not describe the vault as unbreakable.

- **A short PIN against A3.** With code execution as the app, an attacker can run the pepper chain on the phone for every candidate and do the Argon2id part on their own hardware. A 6-digit PIN has 10⁶ candidates; at roughly 300 ms of secure-hardware time each that is three to four days of the phone working, and the Argon2id part is quick on a GPU rig at these parameters. The KDF buys time, not safety. Against A3 only a passphrase with real entropy holds. (Estimates; hardware timings vary.)
- **Argon2id is weaker than it would be in C.** Pure Java on one thread affords about one or two passes over 64 MiB within the unlock delay, where a native library would afford several times that. This was traded for an APK with no native code; the device-bound pepper rounds carry more of the load instead.
- **Android 8.0 and 8.1 (API 26-27)** have no `ChaCha20-Poly1305` in the platform (it exists from API 28), so Hida uses Bouncy Castle's pure-Java one there (`ChunkCipher.kt`). It writes the same bytes, more slowly, and has not been run on a real Android 8 phone.
- **A3 while the vault is unlocked.** The file key is in process memory. Anyone who can read the process reads the key and every file.
- **A3 can change the app's own state.** Root can reset the failed-attempt counter and lockout, delete files, or replace the app. Throttling and erase-after-N only bind an attacker who uses the unlock screen.
- **Key copies in the managed heap.** `lock()` zeroes the copy Hida owns. The crypto provider copies the key on each cipher initialisation, and Argon2id's working memory is ordinary heap (zeroed by the library before release); copies the runtime made are unreachable garbage that it frees but does not zero. A memory image taken after a lock can still contain the key until the memory is reused.
- **Phones older than Android 15** do not get `setUnlockedDeviceRequired` (see Keystore keys). There, A3 can use the keys while the phone is locked.
- **Keys created by older builds.** A biometric key enrolled by v2.x stays in the TEE without the new flags until the user turns biometric unlock off and on. `secure_prefs` itself is still encrypted by the androidx master key in the TEE, and `androidx.security:security-crypto` is deprecated upstream; it is kept because it owns the existing file's format.
- **Files written before file format version 2** (everything imported with v2.x) can be cut at a 256 KiB chunk boundary without detection. They are not rewritten.
- **Whole-file swaps.** Chunks are bound to their file's nonce and position, not to the file name. An attacker who can write to the vault folder can exchange two complete files, or two name sidecars.
- **Deleting a file does not erase it.** The ciphertext stays on flash until the controller reuses the blocks. It is unreadable without the file key, and the file key is gone only after a vault wipe.
- **Keystore key deletion is as good as the hardware.** Whether a deleted key blob can be restored from an old flash image depends on the device's rollback resistance.
- **Plaintext written by v2.x.** Older versions decrypted into `cacheDir`. The folder is emptied at first start of this version, but those blocks may be recoverable from flash until reused.
- **Other apps' copies.** A document opened in an external viewer, text copied to the clipboard, or anything exported, is outside the vault. Copied text is marked as sensitive, which hides it from the system's preview, not from an app that may read the clipboard.
- **Decoded images in memory.** The image loader keeps decoded bitmaps in RAM after a lock until the UI clears its memory cache.
- **What was outside before.** Moving a file in deletes the original, but its old blocks stay on flash until reused, unencrypted by Hida, and another app may keep its own thumbnail, backup or cloud copy.
- **Metadata.** File count, sizes, extensions and modification times are visible to anyone who can read the app's storage. The PIN length (kept for keypad auto-submit) and whether the secret is digits-only are readable with Keystore use (A3).
- **Coercion.** The decoy opens an empty gallery. It is deniability against a casual look, nothing more: A3 can brute-force a short decoy verifier and so prove a decoy exists.
- **Existence of the app.** `app.hida.vault` is visible in the package list.
- **Not verified on hardware.** See Verification status.

---

## File formats

Everything in `files/secure_media/` (media, `.name` and `.meta` sidecars) and in the thumbnail cache uses one of two layouts. Constants: `CHUNK_SIZE = 262 144`, `NONCE_SIZE = 12`, `AUTH_TAG_SIZE = 16`, key 32 bytes. Do not change them.

Per-chunk nonce, both layouts:

```
nonce_i[0..3]  = master[0..3]
nonce_i[4..11] = master[4..11] XOR bigEndianInt64(i)
```

### Legacy layout (read only)

```
[12-byte master nonce][chunk 0 ct + tag][chunk 1 ct + tag] ... [last chunk ct + tag]
```

No associated data. Every chunk is authenticated, so bit flips and reordering are detected, but a file cut exactly between two chunks decrypts as a shorter valid file. Every file written by v2.x has this layout and stays readable.

### Version 2 layout (written by the native app)

```
["HID" 0x02][12-byte master nonce][chunk 0 ct + tag] ... [last chunk ct + tag]
```

- Associated data of every chunk = the 4 header bytes followed by one flag byte: `0x01` for the last chunk, `0x00` otherwise.
- There is always at least one chunk. An empty file is a single final chunk with no plaintext (16 bytes of tag).
- Cut at a chunk boundary: the new last chunk was sealed with flag `0x00`, the reader expects `0x01`, authentication fails.
- Strip the header to pass the file off as legacy: the associated data changes, every chunk fails.

A reader decides the layout from the first four bytes and then proves it by authenticating chunk 0. A legacy file that happens to start with the marker (1 in 2³²) is still opened, but only if its first chunk authenticates as legacy, so a damaged version 2 file is never accepted as legacy.

Writers fill each 256 KiB buffer in a loop (`InputStream.read` may return less than asked) and look one byte ahead to know which chunk is final. Random access works on both layouts: chunk `i` starts at `header + i × 262 160`.

---

## Folders, names and file kinds

Everything a user sees about a file beyond its bytes is stored encrypted, in the same folder and under the same file key. Nothing here changed the layout of a media file, so a vault from v2.0.0 or 2.2.0 opens as it is and nothing is migrated: it simply has no folders, and every file is at the root of its section.

**What is in `files/secure_media/`**

| Name | What it is |
|---|---|
| `<uuid>.<ext>` | One media file (file format above). The name is random; `<ext>` is a short lower-case token that says what kind of file it is. |
| `<uuid>.<ext>.name` | The name shown for that file, UTF-8, encrypted. Written at import from the name the picker reported; **Rename** replaces it. Absent for a few very old files, which then show their random name. |
| `<uuid>.<ext>.meta` | Only for motion photos: `v=1;offset=<byte offset of the clip>`, encrypted. |
| `.from-<uuid>.<ext>` | Where the file was before it was moved in: the date it was last changed, its storage and its folder (`HIDA-ORIGIN 1`, then `key<tab>value` lines), encrypted. Moving it out puts it back there. Absent for files from older versions. |
| `.folders` | The folder index (below), encrypted. Absent until the first folder is made. |
| `.tmp-<uuid>` | A `.folders` or `.name` being replaced, or a file being moved in. Deleted at start-up if one is left, and so is a sidecar whose file never came. |
| `.nomedia` | Empty, keeps media scanners out. |

Names that start with a dot are never listed as files of the vault and are refused as a path by every function.

**The folder index (`.folders`).** Folders do not exist on disk: files never move, and a folder is a record in the index. The plaintext, before encryption, is UTF-8 text, one record per line, fields separated by tabs:

```
HIDA-FOLDERS 1
F <folder id> <section> <created, ms since 1970> <name>
M <file name on disk> <folder id>
```

- `<section>` is `gallery` (photos and videos), `audio` or `documents`. A folder belongs to one section and holds files of that section.
- `<folder id>` is a random UUID. Folders are not nested.
- A file with no `M` line is at the root of its section. An `M` line naming a folder that no longer exists is ignored, and so is one naming a file that is gone (both are dropped at the next write).
- Inside a field, tab, line feed, carriage return and backslash are written `\t`, `\n`, `\r` and `\\`.
- Lines of an unknown kind are skipped, and extra fields at the end of a line are ignored, so a later version can add both. If the file cannot be decrypted or parsed, the vault opens with no folders and every file at the root; no file is ever lost because of the index.

The index is replaced as a whole: the new text is encrypted to `.tmp-<uuid>`, synced, and renamed over `.folders`. A crash leaves the old index or the new one. **Rename** writes a `.name` sidecar the same way. A decrypted copy of the index is kept in memory while the vault is unlocked and dropped at `lock()`.

Deleting a folder only removes its record and its `M` lines; the UI asks whether the files in it should be deleted as well. Deleting a file removes the file, its sidecars and its cached thumbnail, and needs no key, so it also completes after an auto-lock (the UI holds a deleted file back for a few seconds for **Undo**).

**What kind of file it is.** The kind (picture, video, sound, document) is the kind of the extension in the file's random name, and that extension is chosen at import (`FileTypes.extensionFor`):

1. from the file's first 4 KiB where they identify a format (JPEG, PNG, GIF, WebP, BMP, HEIC/HEIF/AVIF and MP4/MOV/3GP/M4A by their `ftyp` brand, Matroska/WebM, Ogg with Opus/Vorbis/Theora, FLAC, MP3, AAC, AMR, WAV, AVI, MIDI, AIFF, FLV, ASF, RealMedia, MPEG-TS/PS, PDF, ZIP, TIFF, SVG). If the name's extension fits what was found (`.m4a` for an MP4 container, `.docx` for a ZIP) the name's is kept, otherwise the detected one is used;
2. else from the extension of the file's name (a media extension over plain text is stored as `txt`);
3. else from the MIME type the picker reported;
4. else `txt` if the start reads as text, `bin` if not.

The token is always 1 to 10 characters of `a-z0-9`, so a crafted file name cannot put path characters into a name inside the vault. Whatever is not a known picture, video or sound extension is a document, which is how any file at all can be kept. Files imported by older versions keep the extension they were given then.

---

## Keys and the wrap

```
secret (6–128 chars, NFC-normalised, UTF-8)
   │  HMAC-SHA256 chain with the Keystore pepper key      ← only this phone can do this
   ▼
h_r (32 bytes)
   │  Argon2id v1.3 (salt 16 B, m ≥ 64 MiB, t ≥ 1, p = 1) ← memory-hard everywhere
   ▼
wrap key (32 bytes)
   │  AES-256-GCM, AAD = "Hida-wrap-v3;" + parameter string
   ▼
file key (32 bytes, ChaCha20-Poly1305 for every file)
```

### Wrap format versions (`wrap_format_version` in `secure_prefs`)

| Version | Derivation | Status |
|---|---|---|
| 1 | PBKDF2 120k, no pepper | Not accepted. `isVaultLegacyFormat()` is true; the app asks the user to reset. |
| 2 | HMAC-SHA256(pepper, PIN) → PBKDF2-HMAC-SHA256 600k | Written by v2.x. Unlocks; a successful unlock re-wraps the same file key to format 3. |
| 3 | Pepper chain → Argon2id | Current. Written by setup, by a secret change, and by the migration. |

### Format 3 in detail

```
h_1     = HMAC-SHA256(pepperKey, "Hida-v3-pepper" || 0x00 || salt || secret)
h_i     = HMAC-SHA256(pepperKey, h_{i-1})                    i = 2 .. r
wrapKey = Argon2id(password = h_r, salt, t, m, p, 32 bytes)
blob    = iv(12) || AES-256-GCM(wrapKey, iv, fileKey, AAD)
```

Stored together, in one `commit()` (`PreferencesManager.saveVaultMaterialV3Atomic`):

| Key | Content |
|---|---|
| `pin_salt_v2` | 16-byte salt, base64 |
| `wrapped_chacha_key_v2` | `blob`, base64 |
| `kdf_params_v3` | `argon2id-v13;m=<KiB>;t=<passes>;p=<lanes>;hmac-sha256;r=<rounds>` |
| `pepper_alias_v3` | Keystore alias of the pepper key for this wrap |
| `secret_kind` | `digits` or `text` |
| `wrap_format_version` | `3` |

The two `_v2` key names are the ones v2.x used for the salt and the wrap; format 3 reuses them so one read path serves both.

**Argon2id implementation.** `org.bouncycastle:bcprov-jdk18on` (`Argon2BytesGenerator`). Chosen because the APK must carry no native library, and Bouncy Castle is the most widely reviewed pure-Java implementation. R8 keeps 27 of its classes: Argon2, BLAKE2b, small utilities, and the library's service registrar, whose static set-up drags in inert DH/DSA parameter holders. No public-key operation is reachable, and no keep rule is needed. It is checked in unit tests against the RFC 9106 vector and a reference-implementation vector at 64 MiB. Two consequences of pure Java:

- It computes lanes one after another, so **p is fixed at 1**. A higher p would not make the phone faster and would let an attacker with a threaded implementation finish each guess sooner.
- It is several times slower than C, so the pass count starts at 1. RFC 9106 and OWASP both accept single-pass Argon2id when memory is high enough (OWASP's floor is 46 MiB at t = 1); Hida's floor is 64 MiB at t = 1.

The output depends only on the parameters, so a wrap made by one implementation opens with any other.

**Calibration.** Each new wrap measures the phone (after a small warm-up run, so the measurement is of compiled code):

- Keystore HMAC rounds are set for about 300 ms (1 to 512 rounds; a TEE gives 100–300, StrongBox a handful).
- Argon2id is set for about 600 ms: memory first (64 → 128 → 256 MiB), limited to a third of the normal Java heap limit because the memory is ordinary heap; then passes (1 to 12).
- Floors are 64 MiB, one pass, one round. A slow or busy phone gets a slower unlock, never weaker parameters. Stored parameters outside the allowed ranges are rejected on read, and they are bound into the wrap's AAD.

On a typical 256 MiB heap limit this lands at 64 MiB with one to three passes.

**Vaults from 2.2.0.** That build also wrote format 3, but ran Argon2id in native memory and could pick up to 256 MiB, at least three passes and up to four lanes (256 MiB only on a fast phone with more than 6 GB of memory). Those parameters are inside the ranges read here, so the wrap opens as it is and is not rewritten; changing the secret calibrates it anew. Opening 256 MiB takes about 265 MiB of Java heap, which is more than a normal heap, so the manifest sets `android:largeHeap="true"`. Calibration ignores the larger limit: new wraps stay as small as before. Android does not promise a size for the large heap; if it is still too small, the unlock fails as "could not be checked", which is not counted and erases nothing. If the lack of memory ends the whole process first, that attempt stays counted, like any attempt cut off by a kill.

**Migration from format 2.** `Vault.unlock` opens the format 2 wrap as v2.x did. On success, under a lock, a new pepper key is generated, the same file key is wrapped in format 3, everything is committed in one write, and only then is the old pepper key (`HidaVaultPepperKey`) deleted. If any step fails (key generation, calibration, the write) the vault stays format 2, any half-made key is removed, and the next unlock tries again. No media file is read or written. The first unlock after the update takes a few seconds longer.

**Changing the secret** repeats the same steps with a fresh salt, fresh calibration and a fresh pepper key, then deletes the previous pepper key. It also removes the biometric wrap; the user re-enrols.

### Keystore keys

| Alias | Type | Use |
|---|---|---|
| `HidaVaultPepper3-<random>` | HMAC-SHA256 | Pepper for the current format 3 wrap. One per wrap. |
| `HidaVaultPepperKey` | HMAC-SHA256 | Format 2 pepper. Deleted by the migration. |
| `HidaVaultDecoyKey` | HMAC-SHA256 | Decoy verifier. |
| `HidaVaultBiometricKey` | AES-256-GCM, user authentication required | Biometric wrap of the file key. |
| `HidaVaultPepperDummy` | HMAC-SHA256 | Timing-equal dummy derivation when no vault exists. |

- Every new key is requested in **StrongBox** first and falls back to the TEE when the phone has none or it refuses the parameters. A new HMAC key must complete one HMAC before anything depends on it.
- **`setUnlockedDeviceRequired(true)`** is set on Android 15 (API 35) and later only. On Android 12–14 the platform deleted such keys when the user removed their screen lock and refused them without one; for the pepper key that would destroy the vault. On 15+ nothing in Hida breaks: every key use happens with the phone unlocked and the app in front.
- Keys cannot be changed in place. Pepper keys are replaced at the next wrap (migration or secret change). The biometric key is replaced when the user re-enrols.

### Settings storage and data continuity

Settings and wrapped keys live in `secure_prefs` (`EncryptedSharedPreferences`: AES-256-SIV key names, AES-256-GCM values, master key in the Keystore), with the file name, schemes and key strings v2.0.0 used. `androidx.security:security-crypto` 1.1.0 replaces the 1.1.0-alpha06 that wrote the file: the two versions' `EncryptedSharedPreferences`, `MasterKey` and `MasterKeys` sources are identical apart from annotations, comments and formatting, and both resolve Tink 1.8.0, so the same code reads the file. Base64 values are written with `java.util.Base64`, byte-for-byte the output of the `android.util.Base64.NO_WRAP` v2.x used.

---

## Biometric unlock

Optional, off by default.

- Enrolment and unlock both go through `BiometricPrompt` with a `CryptoObject` and `BIOMETRIC_STRONG` (class 3) only. The cipher works only after the system has verified the fingerprint or face; a plain "user passed" prompt cannot use the key.
- The key has `setUserAuthenticationRequired(true)` and `setInvalidatedByBiometricEnrollment(true)`: adding a fingerprint invalidates it, and the user falls back to the secret.
- The biometric wrap protects the same file key. It does not go through the pepper or Argon2id; its strength is the Keystore's enforcement of user authentication.

---

## Decoy secret

The decoy opens an empty gallery. It is not a second vault.

- Stored as `decoy_verifier_v1 = HMAC-SHA256(decoy Keystore key, "Hida-decoy-v1" || 0x00 || salt || secret)`. A verifier is always present once a vault exists; when no decoy is set it is random bytes.
- Whether a decoy is set is stored as `decoy_flag_v1`, one byte encrypted under the file key, so only an unlocked real vault can read it.
- The comparison is constant-time and works while locked.
- A decoy match never changes the failed-attempt counter and never leaves the file key in memory.
- v2.x kept the decoy as plaintext (`APP_FAKE_PIN`). It keeps working, and the first real unlock converts it to a verifier and removes the plaintext in the same write.

---

## Throttling and erase

Consecutive wrong secrets, counted in `secure_prefs`:

| Wrong attempts | Lockout |
|---|---|
| 1–2 | none |
| 3 | 5 s |
| 4 | 10 s |
| 5 | 20 s |
| 6 | 40 s |
| 7 | 80 s |
| 8 | 160 s |
| 9 and more | 300 s each |

- The lockout is measured on `SystemClock.elapsedRealtime()`, which does not follow the wall clock. A reboot (boot count changed, or the monotonic clock ran backwards) restarts the full window, so changing the date or rebooting can lengthen a lockout but not skip it. A lockout left by v2.x (wall clock) is restarted at its full length.
- The attempt counter is written with `commit()` before the key derivation starts and cleared only on success, so killing the app during an attempt does not save a guess.
- **Erase after N failures** (`setWipeAfterFailedAttempts`, 0 = off, default off; Settings offers 5, 10 or 20, the store accepts 3–100): when a wrong attempt brings the counter to N the vault is wiped inside the same call.
- The session timeout uses the same monotonic clock; a pause recorded in an earlier boot counts as expired.

All of this binds an attacker at the unlock screen. See "What is not covered" for A3.

---

## Viewing media without plaintext on disk

`VaultMediaProvider` (authority `<package>.vaultmedia`, not exported) serves `content://` URIs whose path is a random token held in memory. `openFile` returns a seekable descriptor from `StorageManager.openProxyFileDescriptor`; each read decrypts the one chunk that holds the requested bytes. Coil and Media3 ExoPlayer read these URIs through the `ContentResolver`; the UI passes them the `Uri` and nothing else (`Vault.kt` documents the contract).

- At most one decrypted chunk per open descriptor is in memory; it is zeroed on eviction and close.
- `lock()` forgets every token and closes every open descriptor's reader. A player still holding a URI gets an I/O error.
- **Grid thumbnails** are small JPEGs produced in memory (pictures from the decrypting stream, video frames and the cover inside a song through a `MediaDataSource`, the first page of a PDF through the platform `PdfRenderer` on a provider descriptor, an SVG through AndroidSVG) and cached in `cacheDir/vault_thumbs/` in the version 2 file format under the file key. A file with no picture leaves an empty `<name>.none` marker there so it is not tried again.
- **Photos** are decoded by the platform `ImageDecoder` (and, zoomed far into a large photo, `BitmapRegionDecoder`) straight from a provider URI. SVG is parsed by AndroidSVG (pure Java): scripts are not run and nothing an SVG links to is loaded.
- **PDFs** are drawn by the platform `PdfRenderer` from a provider descriptor (it needs a seekable one, which the proxy descriptor is). The PDF never exists as a file; a PDF's own password is passed to the renderer and not stored.
- **Text** is read from a provider URI as a stream, a stretch at a time. `openDocumentExternally` gives the app the user picks a read-only grant on one provider URI, which dies when the vault locks; what that app keeps is outside Hida's control.
- There is no function that decrypts to a file. The only plaintext Hida writes is an export to shared storage, which then removes the item from the vault, once the file outside was synced, read back and compared.

Every function that takes a path refuses anything that is not a media file directly inside `files/secure_media/` (canonical path, sidecars excluded).

---

## Session

- The file key is in memory only between a successful unlock and `lock()`. Chunk operations and `lock()` exclude each other, so an import interrupted by a lock fails instead of writing under a zeroed key.
- The auto-lock timeout is a positive number of milliseconds or `-1` (lock when the screen turns off); a stored `0` from older builds is read as `-1`. The app calls `lock()` when the session expires.
- Backups and device transfer are disabled in the manifest; every window is `FLAG_SECURE` unless the user turns Block screenshots off.

---

## Vault wipe

`Vault.wipeVault()`, and the erase after N failures, call `CryptoManager.wipeEverything()`:

1. Zero the file key in memory and revoke media URIs.
2. Remove the wrap, salt, KDF parameters, decoy state, biometric wrap, failure counter, lockout and erase threshold from `secure_prefs` with `commit()`.
3. Delete every vault Keystore key (pepper, decoy, biometric, dummy).
4. Delete every file in `files/secure_media/` and `cacheDir/vault_thumbs/`.

Step 3 is what makes leftover ciphertext unreadable. Steps 2 and 4 remove references; the blocks stay on flash until reused.

---

## Why no native code, and why not Rust

The data path calls the platform's own primitives (Conscrypt's ChaCha20-Poly1305 and AES-GCM, Android Keystore) from Kotlin, plus Bouncy Castle's pure-Java Argon2id (and, on Android 8 only, its ChaCha20-Poly1305, because the platform has none there). The APK therefore contains no memory-unsafe code of Hida's own and no native library at all, which is what GrapheneOS's hardened allocator and default memory tagging protect best. Rust would not make these primitives stronger: it would replace audited platform code with crates Hida has to ship, update and build for each ABI, it would put a `.so` back into the APK, and it still could not reach Keystore or `BiometricPrompt` without JNI. The one place native code would buy something is Argon2id speed; that was weighed against the above and given up, with the device-bound pepper rounds compensating.

---

## Verification status

Verified by building and by unit tests on a desktop JVM (`.\gradlew.bat :app:compileReleaseKotlin`, `.\gradlew.bat :app:testDebugUnitTest`; the tests in `app/src/test/java/app/hida/vault/core/`):

- Argon2id against the RFC 9106 vector and a reference vector at 64 MiB; parameter limits; calibration choices.
- Vaults with the 128 and 256 MiB parameters of 2.2.0, wrapped outside Hida with the reference C Argon2, open in a process whose heap is limited as on a phone.
- A vault written in format 2 (built in the test from the format description, not by production code) unlocks, is re-wrapped to format 3 with the same file key, loses its old pepper key, and opens again from format 3 alone; a failing calibration or a failing write leaves format 2 intact and the next unlock migrates.
- Secret change, pepper rotation, passphrase normalisation, rejected parameter tampering.
- Lockout schedule on the monotonic clock, across a simulated reboot and a clock running backwards; attempt counted before derivation; erase after N failures; decoy storage and behaviour; session expiry.
- Both file layouts at every chunk edge, random access, short-reading sources, and refusal of truncated, header-stripped, swapped, flipped and appended files.

The tests replace the Android Keystore with software HMAC keys and `secure_prefs` with an in-memory map. On a real phone (Android 17), the builds before 3.4.8, up to 3.4.6, which has the same code apart from the version number, have been used to unlock with a PIN and with a fingerprint, and to move files in and out and show them. Not verified on a phone yet:

- Opening a real v2.0.0 `secure_prefs` and vault after updating in place. It works on emulators, with vaults written by 2.0.0's storage code, but no real 2.0.0 install has been updated yet.
- Argon2id timing and the parameters calibration picks; behaviour near the heap limit.
- StrongBox key generation and the fallback on a phone without StrongBox.
- `setUnlockedDeviceRequired` on Android 15+ with and without a screen lock.
- Seeking in videos with the index at the end of the file; `openDocumentExternally`.
- Lockout across a real reboot.

---

## Where the code is

All under [`hida-android/app/src/main/java/app/hida/vault/core/`](./hida-android/app/src/main/java/app/hida/vault/core/):

- `Vault.kt` — the facade the rest of the app uses; the display contract.
- `CryptoManager.kt` — wrap formats, unlock decision, decoy verifier, session key, wipe.
- `VaultKdf.kt` — pepper chain, Argon2id, calibration.
- `KeystoreKeys.kt` — StrongBox-first key generation, unlocked-device-required rule.
- `VaultFile.kt` — both file layouts, random-access reader, stream writer.
- `VaultMediaProvider.kt` — content URIs over proxy file descriptors.
- `MediaRepository.kt` — import, export, rename, thumbnails, path validation.
- `Originals.kt`, `HiddenLocation.kt` — the file outside: where it was, deleting it, and whether Android blanked its location.
- `FileTypes.kt` — what kind of file something is: signatures, extensions, MIME types.
- `VaultFolders.kt` — the folder index: its text format (`FolderIndex`) and its encrypted file (`VaultFolderStore`).
- `PreferencesManager.kt` — `secure_prefs`, throttling, session bookkeeping.
- `BiometricCryptoStore.kt`, `VaultBiometric.kt` — biometric wrap and prompts.

The React Native app, now only in the git history, held the earlier implementation of the same design (with a native Argon2 library and legacy temp-file functions).

---

[← Back to README](./README.md) · [Architecture →](./ARCHITECTURE.md) · [Design System →](./DESIGN.md)
