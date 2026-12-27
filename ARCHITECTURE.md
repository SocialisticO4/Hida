# Architecture — Hida

How the native app is put together, how a calculator `=` becomes a vault unlock, how auto-lock and media display work, and what the APK guarantees at the Android level.

For the overview, see [README.md](./README.md). For the cryptography, see [ENCRYPTION.md](./ENCRYPTION.md). For the design system, see [DESIGN.md](./DESIGN.md).

---

## High-level picture

```
┌──────────────────────────────────────────────────────────────┐
│  MainActivity (FragmentActivity, FLAG_SECURE by default)      │
│  HidaApplication (SecureWindows, screen-off receiver)         │
│                                                              │
│  setContent { HidaRoot() }                                   │
│  ┌──────────────────────────────┐  ┌───────────────────────┐ │
│  │ ui/  (Compose)               │  │ calculator/ (Compose) │ │
│  │  HidaRoot, nav/AppState      │──│  CalculatorScreen     │ │
│  │  theme/, components/,        │  │  CalcEngine           │ │
│  │  screens/ (unlock, welcome,  │  └──────────┬────────────┘ │
│  │  gallery, viewers, settings) │             │              │
│  └──────────────┬───────────────┘             │              │
│                 │        disguise/ (aliases, recents, sleep) │
└─────────────────┼─────────────────────────────┼──────────────┘
                  ▼                             ▼
┌──────────────────────────────────────────────────────────────┐
│  core/Vault  — the single entry point                         │
│   CryptoManager · VaultKdf · VaultFile · KeystoreKeys         │
│   MediaRepository · VaultMediaProvider · MotionPhotoParser    │
│   PreferencesManager · BiometricCryptoStore · VaultBiometric  │
└──────────────────────────────────────────────────────────────┘
                  ▼
   Android Keystore (pepper, biometric key) · secure_prefs
   (EncryptedSharedPreferences) · files/secure_media/ (ciphertext)
```

One process, one activity, one Gradle module, no JavaScript and no native code. Debug builds are a separate twin app (`app.hida.vault.debug`, "Hida debug") that installs beside the real one; see Pitfalls. All key material stays inside `core/`; the UI sees results, settings and `content://` Uris, never keys or plaintext files.

---

## Packages

`hida-android/app/src/main/java/app/hida/vault/`

| Package / file | Role |
|---|---|
| `MainActivity.kt` | The single `FragmentActivity` (BiometricPrompt needs one). Applies Settings → Block screenshots (`FLAG_SECURE`), sets the system's per-app night mode from the stored theme (Android 12+, so the splash matches), re-applies the launcher alias (self-heal), sets the Recents label, icon and card colour from the disguise, applies the stored "hide from recent apps", goes edge to edge, `setContent { HidaRoot() }`. Calls `super.onCreate(null)`: nothing is restored after process death, so the app always starts at the lock screen. |
| `HidaApplication.kt` | Registers `SecureWindows` before any activity exists; installs the `ACTION_SCREEN_OFF` receiver. |
| `calculator/` | `CalculatorScreen(theme, onPickTheme, onUnlock, modifier)` — the Google-style calculator (engine ported from AOSP's crcalc / ExactCalculator into `creals/` and `engine/`), the unlock attempt on `=`, biometric unlock on a long press of `=`, the lockout dialog. |
| `disguise/` | `IconAliasSwitcher` — exactly one enabled launcher alias, never disables MainActivity. `LauncherDisguiseBranding` — recents label/icon, alias display names and icons. `ScreenOffLockInstaller` — marks a pending lock when the screen turns off. `RecentsVisibility` — the optional "Hide from recent apps" (see Launcher disguise). |
| `core/` | `Vault` facade over key wrap and KDF, decoy, lockout, biometrics, settings, session bookkeeping and media. See its class comment and [ENCRYPTION.md](./ENCRYPTION.md). |
| `ui/` | `HidaRoot` (theme + navigation + lock state machine), `nav/AppState` (routes, auto-lock, sounds), `theme/`, `components/` (shared components, secure dialogs, in-window toasts, icons), `screens/` (unlock, welcome, gallery, viewers, settings). |

---

## Calculator → vault flow

The most security-sensitive flow. Read this before changing `calculator/`, `ui/screens/unlock/` or `core/Vault.unlock`.

```
 Unlock screen ── style "calculator" ──► CalculatorScreen
      │                                     │  user types digits, presses =
      │                                     ▼
      │                      4..128 digits? ── no ──► evaluate as maths
      │                                     │ yes
      │                                     ▼
      │                 Vault.unlock(entry)   (off the main thread)
      │                   lockout check → count attempt → real / decoy / wrong
      │                   (equal time for all three) → erase threshold
      │                                     │
      │        Success ─► vault.clearSession(); onUnlock(REAL)  ─► gallery
      │        Decoy   ─► onUnlock(DECOY)   (vault stays locked) ─► empty decoy gallery
      │        Wrong   ─► nothing changes on screen (as "=" after a bare number);
      │                   lockout dialog if one started
      │        LockedOut ─► lockout dialog
      │
      └── secret is a passphrase, or style "keypad" ──► Hida's own secret screen (ui/)
```

- Only an all-digit entry can be an attempt, so plain calculations never count as failures and keep working during a lockout.
- The decoy never clears the failure counter and leaves the vault locked before the decoy gallery opens.
- The biometric path (a long press on `=`, `Vault.unlockWithBiometric`) shows the disguise's launcher label on the system sheet, never the vault's name.

---

## Lock state machine (auto-lock)

`ui/nav/AppState.kt` decides when to lock; `core/Vault` only records state:

- **Background timeout:** leaving the app with a vault screen in front calls `markAppPaused`; coming back calls `isSessionExpired` and locks if the timeout passed.
- **Foreground idle timeout:** every touch (dialogs included) restarts the idle countdown; it locks when the countdown runs out.
- **Lock when the phone locks:** `ScreenOffLockInstaller` (installed in `HidaApplication`) marks a pending lock on `ACTION_SCREEN_OFF` while `Vault.setVaultUnlockedRouteActive(true)` says a vault screen is in front; the next foreground check sees it through `isSessionExpired`.
- **Every lock** calls `Vault.lock()` (drops the file key, kills every media Uri), clears what the UI decoded, and returns to the unlock screen. `clearSession()` only resets the bookkeeping; successful unlocks call it, never `lock()`.

---

## Moving files in and out

A file is in one place: outside or in the vault. `Vault.moveIn` and `Vault.exportMedia` both move, and both delete the source last.

- **Picking files:** the system's file picker (`ACTION_OPEN_DOCUMENT`). Its grant covers reading and deleting the picked file, so there is no storage permission and no prompt. It opens on the phone's storage, then in the folder last picked from: left to itself it opens on Recent, which hides everything older than 45 days.
- **Picking photos and videos** (`PickFrom.kt`): a sheet with the phone's gallery apps, which are those that answer `ACTION_PICK` for images (the manifest's `<queries>` shows Hida these only), and the file picker. A gallery app's grant is read-only, so `Vault.phoneItem` turns the answer into the media library's own item, `MediaStore.createWriteRequest` asks the user once for all of them, and that item is then read and deleted. What isn't in the media library (a photo that is only online, a gallery with addresses of its own) is copied and its original stays, which the message says. Below Android 11 that request does not exist, so there only the file picker is offered. Android's photo picker is not used: it gives read-only copies without their names. AOSP's and GrapheneOS's Gallery hands over one item at a time.
- **In:** the file is encrypted under a hidden name, read back and compared by SHA-256, its sidecars are written, it is renamed into place and synced. Only then is the original deleted, and only if it is on the phone and still the file that was read (same size and date). A failure anywhere leaves the original alone.
- **Speed:** whole-file passes work on up to four 256 KiB chunks at once (`ChunkQueue` in `VaultFile.kt`); reading, hashing and writing stay on one thread and in order. The cipher is Android's own native code. A Rust cipher was measured in December 2026 on a recent Samsung Galaxy: 739 MB/s against Android's 1020 to 1096, but 309 against 215 on the two slowest cores.
- **The same file twice:** when the vault already holds the same bytes, that entry stays, no copy is added, and the original goes. An entry inside its Undo window does not count (`Vault.markLeaving`).
- **Location:** Android zeroes the place a photo or video was taken for apps without `ACCESS_MEDIA_LOCATION`, from Android 17 also through the file picker. `HiddenLocation` recognises the zeros. Such a file is not moved: the gallery explains, asks for the permission and tries again. With the permission, a blank location is the file's own and it is moved like any other. Files picked under Downloads are opened in the name of the Downloads app, so there Hida can't tell: one with a blank location stays outside and the gallery says where to pick it instead. A copy that lost its location in an older version is replaced when the original is moved in, and no such copy is added beside the whole file.
- **Out:** the file goes to the folder it came from, on the storage it came from, with its name and date (Android 11+ for the date). Where Android does not let an app write to that folder (another app's, or a picture among the music) it goes to `Restored`. Android 8 and 9 ask for a folder.

---

## Showing media

Nothing decrypted is written to storage, not even to the cache:

- `Vault.mediaUri`, `thumbnailUri` and `motionVideoUri` return `content://app.hida.vault.vaultmedia/<random token>` Uris. `VaultMediaProvider` (not exported) decrypts the requested byte ranges on demand through a seekable file descriptor.
- **Images:** Coil 3 loads the Uri directly; Coil does not disk-cache `content://`. After a lock the UI clears Coil's memory cache.
- **Video and audio:** Media3 ExoPlayer plays the Uri with the default data source; seeking works. No `CacheDataSource`, no `setWakeMode`.
- **"Open with" another app:** `Vault.openDocumentExternally` grants one read-only Uri to the app the user picks; it dies when the vault locks.

---

## Theme system

The app has the Google look: Material 3 with dynamic colour (colours taken from the wallpaper on Android 12+); the earlier cream-and-ink neobrutalist look is gone. `ui/theme/` implements it and [DESIGN.md](./DESIGN.md) describes it. The mode (Light / Dark / System) is stored through `Vault.getThemeMode()` / `setThemeMode()`; the calculator receives the resolved mode. The window theme in `res/values*/themes.xml` only paints the first frame, the Android 12+ splash and the Recents card; see "Splash and Recents" below.

For the calculator, the developer's working copy keeps reference material that is not published: AOSP's open-source ExactCalculator and crcalc (Apache 2.0), and measured sizes, proportions and timings of Google Calculator 9.3 (nothing from its APK is copied).

---

## Launcher disguise

The manifest declares one always-default alias (`HidaDefaultAlias`, the lock icon) and 28 disabled aliases that look like other apps (Calculator in three styles, Weather, Notes, Clock, Music, Calendar, Mail, Browser, Camera, Maps, Phone, Contacts, Messages, Play Store, Drive, Files, Wallet, Banking, Shopping, Videos, Chat, Photos, Settings, News, Fitness, Translate). The list is `IconAliasSwitcher.LAUNCHER_ALIASES`.

`IconAliasSwitcher.applyIconAlias(context, alias)` resets MainActivity to its default state, enables the target, then disables the others: one atomic `PackageManager.setComponentEnabledSettings` call on API 33+, enable-first ordering below. The app can therefore never be left without a launcher entry. `LauncherDisguiseBranding.apply` sets the Recents label, icon and card colour to the disguise (see below). What the system reads from the installed manifest itself stays "Hida" with the lock icon: Settings → Apps / App info, and the app icon (on Android 15+ also the name) on the system biometric sheet, above the disguise title. **MainActivity must never be disabled**: every alias targets it, and a disabled MainActivity broke `ActivityInfo` lookups (blank calculator, broken biometrics) in an old build.

**Icons.** Disguises with generic names (the three calculators, Weather, Clock, Calendar, Camera, Maps, Phone, Contacts, Messages, Files, Photos, Settings) look like system apps: a solid colour tile with a white glyph from Google's open-source Material Symbols (Rounded, filled; Apache 2.0), placed in a 48 dp box inside the adaptive icon's 66 dp safe zone. The glyph is one colour, so it also serves as the `<monochrome>` layer: with Android 13+ themed icons on, these disguises are tinted like the phone's other icons. Hida's own icon has a monochrome layer too. Disguises named after real products keep generic line art on a cream tile, without a monochrome layer; no company's logo is drawn or shipped.

**Calculator category.** The three calculator aliases declare `android.intent.category.APP_CALCULATOR` next to MAIN and LAUNCHER, as AOSP's calculator does, so another app's "open the calculator" button (`Intent.makeMainSelectorActivity(ACTION_MAIN, CATEGORY_APP_CALCULATOR)`) can open the disguise. It opens exactly what the launcher icon opens: MainActivity stays unexported, nothing reads the launch intent, and the lock screen and auto-lock apply. A disabled alias answers nothing, and the default Hida alias never has the category.

**Splash and Recents.** These details make the disguise hold, with no flash between system and app:
- *Splash (Android 12+):* the theme sets no splash icon, so the system shows the icon of the alias that was tapped (the disguise). Its background, the window background and the theme's `android:colorBackground` are all `@color/window_background`, the page colour the lock screen opens on.
- *Hida's theme differs from the phone's:* the system draws the splash before any Hida code runs, in the mode it knows for the app. `MainActivity` sets the system's per-app night mode (`UiModeManager.setApplicationNightMode`) from the stored Light / Dark / System setting at every start, and the theme picker on every real change, so a dark Hida on a light phone opens on a dark splash. It is never set from the decoy.
- *Recents:* the task's label, icon and card colour follow the disguise on every resume and right after a switch. The icon goes in as a resource (Android 9+), so the launcher masks it like the home-screen icon instead of showing a drawn bitmap shrunk onto a white disc. The card colour is the page colour, which also fills the card that FLAG_SECURE leaves without a screenshot.

**Hide from Recents (optional, off by default).** `RecentsVisibility.apply(activity, hidden)` sets `ActivityManager.AppTask.setExcludeFromRecents` on Hida's task, so not even its blank, disguised card stays in Recents. The choice is stored through `Vault.isHideFromRecents()` / `setHideFromRecents()`. The flag belongs to the task and a new task starts visible, so MainActivity applies the stored choice when it is created and the Settings switch applies a change at once (never from the decoy).

---

## Android platform hardening

What the APK itself guarantees, independent of the screens (reasons in the manifest comments):

- **Windows:** while Settings → Block screenshots is on (`ScreenCapture`; on until turned off, but off to start with in the debug twin) `MainActivity` and every other activity and DialogFragment window are `FLAG_SECURE` (`SecureWindows`), and a change reaches open windows at once; other apps' overlays are hidden while Hida is visible (API 31+, `HIDE_OVERLAY_WINDOWS`); no recents snapshot is taken whatever the switch says (API 33+; below, the window is secure while it is left). Compose dialogs, sheets and menus use `SecurePolicy`; toasts are drawn inside the activity (`Toaster`).
- **Manifest:** permissions are biometric, fingerprint, vibrate, hide-overlay, media location (see "Moving files in and out") and `INTERNET` only; `ACCESS_NETWORK_STATE` and `WAKE_LOCK` are removed even when a library adds them. `INTERNET` serves the calculator's currency rates (`calculator/convert/Rates.kt`) and nothing else: `res/xml/network_security_config.xml` trusts certificates for the two addresses of the rate list and for no other, and Settings → Internet stops the fetching. Only the 29 launcher aliases are exported (the three calculator aliases with `APP_CALCULATOR`); MainActivity has no intent filters (no deep links); the profileinstaller receiver is removed; no `<queries>`.
- **Backup:** `allowBackup="false"`; backup and data-extraction rules exclude every data domain from cloud backup and device-to-device transfer.
- **Memory safety:** `memtagMode="sync"` (hardware memory tagging on Pixel 8+, the default on GrapheneOS for an app without native code); `allowNativeHeapPointerTagging` stays on.
- **No native code:** besides AndroidX, Kotlin, Coil and Media3, the only libraries are pure Java or Kotlin (BouncyCastle for Argon2id, AndroidSVG for SVG documents, MaterialKolor material-color-utilities for the colour scheme). Compose's one native library (graphics-path) is excluded, R8 proves nothing reaches it (`-checkdiscard`), and `verifyApkHasNoNativeLibsRelease` checks the finished APK.
- **No Google Play services:** nothing in the release classpath depends on it, and the EmojiCompat initializer (which would look up Play services' font provider) is removed.
- **R8 + resource shrinking:** on for release; Hida's classes need no keep rules (`proguard-rules.pro` says why); resources looked up by name are kept by `res/raw/keep.xml`.

---

## Pitfalls

1. **`FLAG_SECURE` and `adb screencap`.** While Block screenshots is on, screenshots return solid black. That is not a blank UI; turn it off, look at the debug twin, which starts with it off, or use a phone photo.
2. **Separate windows.** A new Compose `Dialog`, `Popup`, `DropdownMenu` or `ModalBottomSheet` is its own window: give it `SecureFlagPolicy.SecureOn` or use `NeoModal`. Never use a system `Toast` for anything vault-related.
3. **Graphics-path APIs.** `Path.iterator()`, `PathHitTester`, `PathEasing`, `Path.divide()` / `computeDirection()` and `Path.toSvg()` need the excluded native library: R8 fails the release build if one is used.
4. **Saved state.** `MainActivity` passes `null` to `super.onCreate`, so no screen state survives process death. Do not rely on `rememberSaveable` across a process kill.
5. **The debug twin.** Debug builds have the application ID `app.hida.vault.debug` and the label "Hida debug": they install beside the release with their own empty storage and can never replace or read the real vault. Their activity and alias classes keep the namespace `app.hida.vault`, so `ComponentName`s are built from the namespace, never from `context.packageName`; resource lookups by name use `packageName`, because each variant's resource table carries its own application ID.

---

## History: the React Native app

Hida 2.x (v2.0.0, and 2.2.0) was React Native with one Expo native module holding the crypto and a Compose calculator embedded through Fabric. This native app replaces it on the same package and signing key, so it updates in place and keeps the vault. What went away with React Native: the JS bridge, Hermes and every other native library, the `CalculatorView` lifecycle workaround for Fabric re-mounts, the FileProvider and the plaintext temp files under `cacheDir/decrypted/` (replaced by `VaultMediaProvider`), and Metro for debug builds. Its source is no longer in this tree; the git history has it.

---

## Where to start reading

1. [`core/Vault.kt`](./hida-android/app/src/main/java/app/hida/vault/core/Vault.kt) — the API every screen uses, and the media contract in its class comment.
2. [`ui/HidaRoot.kt`](./hida-android/app/src/main/java/app/hida/vault/ui/HidaRoot.kt) and [`ui/nav/AppState.kt`](./hida-android/app/src/main/java/app/hida/vault/ui/nav/AppState.kt) — navigation and the lock state machine.
3. [`calculator/CalculatorScreen.kt`](./hida-android/app/src/main/java/app/hida/vault/calculator/CalculatorScreen.kt) — the unlock entry.
4. [`AndroidManifest.xml`](./hida-android/app/src/main/AndroidManifest.xml) and [`HidaApplication.kt`](./hida-android/app/src/main/java/app/hida/vault/HidaApplication.kt) — platform hardening.
5. [`core/CryptoManager.kt`](./hida-android/app/src/main/java/app/hida/vault/core/CryptoManager.kt) — key wrap and the unlock decision.

---

[← Back to README](./README.md) · [Encryption →](./ENCRYPTION.md) · [Design System →](./DESIGN.md)
