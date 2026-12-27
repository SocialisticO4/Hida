# Hida

**A private vault for your photos, videos, audio and documents, hidden behind a calculator that really works.**

[Download the latest version](https://github.com/SocialisticO4/Hida/releases/latest) · Android 8.0 or newer · [Privacy policy](./PRIVACY.md) · [Apache License 2.0](./LICENSE)

---

**Note from the developer**

I have worked on this app for the past year with the help of different AI models and tools, Claude Code and Cursor among them, and many more. I don't plan to keep publishing new versions. There will be security updates, and bug fixes where there is a real need for them.

I also want to bring the same app to the Play Store, F-Droid and other platforms, wherever most people can get it. If you are interested, pull requests are welcome: features that make Hida work better on particular devices, better support for different file systems, and anything that makes it more secure.

Security today needs to be as strong as it can be. As far as I can tell, I have built Hida so that even well-equipped attackers, agencies included, cannot get in, as long as you use a strong passphrase (the limits are [below](#security-and-its-limits)). A lot of effort went into its features, they were tested with many problems in mind, and a lot of time and energy went into designing it so that no other app on the market is quite like it.

I feel the need for apps like this is growing faster than they are being made. So yes, this one cares about privacy.

---

## What Hida is

Hida opens as a calculator, and it is a real one: it adds and multiplies, does scientific maths, converts units and currencies, and keeps a history, so it holds up when someone else picks up your phone. Type your PIN and press `=`, and your vault opens instead. Type the decoy PIN and an empty vault opens, while yours stays locked.

Inside the vault every file is encrypted on the phone. Files are moved in, not copied: the original is deleted once its encrypted copy has been checked. On your home screen, Hida can wear the name and icon of one of 28 other apps. It has no accounts, no ads and no tracking, and it goes online for one thing only, the calculator's currency rates, which you can switch off.

Hida is written in Kotlin with Jetpack Compose, and its APK contains no native code.

## Contents

- [Install](#install)
- [Features](#features)
- [Security and its limits](#security-and-its-limits)
- [Building](#building)
- [Contributing](#contributing)
- [Licence](#licence)

## Install

1. Download `Hida-v….apk` from the [releases page](https://github.com/SocialisticO4/Hida/releases/latest).
2. Open it. Android asks once to allow your browser or file manager to install apps: allow it, go back and tap **Install**.
3. Open Hida and choose a PIN of at least 6 digits, or a passphrase of 6 to 128 characters. **It cannot be reset: if you forget it, the files in the vault are lost.**
4. To change Hida's name and icon on the home screen, open the vault and go to Settings → App icon.

### Opening the vault

- Type your PIN on the calculator and press `=`. Sums work as usual: only a plain number of 4 or more digits followed by `=` is checked as a PIN.
- With a passphrase, Hida opens on its own passphrase screen instead of the calculator. With a PIN, Settings → Unlock screen also offers Hida's own number pad.
- With Settings → Biometric unlock on, touch and hold `=` to use your fingerprint.
- After three wrong tries in a row, Hida waits before it checks the next one: 5 seconds at first, doubling up to 5 minutes. The calculator does not show the wait, so until it is over even the right PIN does nothing.

### Updating

Install the new APK over the old one. **Never uninstall Hida: that deletes the vault and everything in it.**

If you are coming from 2.0.0 or 1.0, read the [notes for 3.4.8](https://github.com/SocialisticO4/Hida/releases/tag/v3.4.8) first, and keep a copy of your files before you update.

### Checking the download

This is optional. Each release lists the SHA-256 of its APK. Every release since 2.0.0 is signed with the same key, whose certificate has this SHA-256:

```
28d5d7ce69f08b28759fe5c7e15db29fb58b97d847c185a7551cdd2edf10aa8d
```

To compare, run `apksigner verify --print-certs` on the APK (`apksigner` comes with the Android SDK build tools).

## Features

### Hidden in plain sight

- **A calculator that really works**, modelled on Google's: basic and scientific keys, a converter for 15 kinds of units including currencies, history and memory. History and memory are kept in memory only, never written to storage.
- **Decoy PIN** (at least 4 digits): it opens an empty vault, for when someone makes you unlock Hida. Your vault stays locked.
- **28 app icons.** 26 copy the name and icon of a well-known app, such as Google's Calculator, Clock or Photos, or Gmail, Chrome, WhatsApp or YouTube. Two calculators are Hida's own. They follow themed icons on Android 13 and later, and a calculator icon, once chosen, also answers other apps' "open calculator" buttons. [See them all](#app-icons).
- **Nothing in Recents.** The recent apps screen never shows what is in the vault, and the name and icon it shows follow the one you chose. Settings → Hide from recent apps takes Hida off that screen altogether.
- **The fingerprint prompt** shows the name of the app Hida poses as, never "Hida".

### Protection

- **Encryption:** ChaCha20-Poly1305 in 256 KiB chunks, under one random 256-bit key for the vault. That key is stored only in wrapped form: under your PIN or passphrase, stretched with Argon2id and a key held in the phone's secure hardware, and, if you turn it on, under a key that only your fingerprint, or another strong biometric, can unlock. The details are in [ENCRYPTION.md](./ENCRYPTION.md).
- **Nothing decrypted on storage.** Photos, videos, audio, PDFs and text are decrypted in memory as you view them, and thumbnails are encrypted too.
- **Waits after wrong tries** that restarting the phone or changing its clock cannot skip.
- **Erase after wrong tries** (off unless you turn it on): after 5, 10 or 20 wrong tries in a row, every file in the vault is deleted. On the calculator, a plain number of 4 or more digits followed by `=` counts as a try, so anyone who does that often enough erases the vault.
- **Auto-lock** after 30 seconds to 10 minutes without use (1 minute to begin with; watching or listening counts as use), or as soon as the screen goes off.
- **Block screenshots** (on unless you turn it off): screenshots, screen recordings and casting show black.
- **No overlays:** other apps cannot draw over Hida while it is open (Android 12 and later).
- **No backups:** Android's cloud backup and phone-to-phone transfer leave Hida's data out.
- **No Google Play services needed**, no native code, and hardware memory tagging on phones that offer it.

### Your files

- **Moved, not copied.** A file you add is deleted from the phone's storage once Hida has read back its encrypted copy and found it identical. A file that is already in the vault is not added twice. Moving a file out puts it back in its folder, where Android allows that, with its name, date and location. If Android does not let Hida delete an original, for example a file from a cloud drive, Hida tells you, and the original stays where it was.
- **From any gallery app.** On Android 11 and later you can choose photos and videos in the gallery apps on your phone, such as Google Photos or Samsung Gallery, or in its folders. Android then asks whether Hida may change what you chose. A photo that is only online is copied, and the online one stays.
- **No storage permission.** Hida sees only the files you pick, in Android's file picker or in a gallery app.
- **Gallery, Audio and Document** sections, with folders and search.
- **Viewers** for photos and SVG images (motion photos play while you hold them), video, audio, PDF and text. Searching inside a PDF and opening password-protected PDFs need Android 15 or later. Any other file opens in an app you choose.
- **Large files:** moving 4.3 GB in and out has been tested.

### Look

Material 3 Expressive, with the colours of your wallpaper (Android 12 and later) or a colour you pick; light, dark or following the system; pure black, which is on to begin with; and a glass bottom bar.

### Privacy

No accounts, ads, analytics or crash reporting. The only thing Hida downloads is a public list of currency rates, the same for everyone, when you open Currency in the calculator. Settings → Internet turns that off, and Currency then uses the last list saved, or the one built into the app. The details are in the [privacy policy](./PRIVACY.md).

"Privacy Policy" and "Help" in the calculator's menu open Google's pages, so that the calculator looks like Google's own. They are not Hida's policy.

### App icons

<details>
<summary>All 28, by the name they show on the home screen</summary>

- **Hida's own:** Calculator (in Material You colours) and Calc.
- **Copies of Google apps:** Calculator, Calendar, Camera, Chrome, Clock, Contacts, Drive, Files, Gmail, Google Fit, Google News, Google Pay, Google Translate, Keep Notes, Maps, Messages, Phone, Photos, Play Store, Settings, Weather, YouTube and YT Music.
- **Copies of other apps:** Amazon, PayPal and WhatsApp.

Hida's own padlock icon is the default.

</details>

## Security and its limits

Hida protects the files on your phone's storage from someone who has the phone but not your PIN or passphrase. Here is what it cannot do:

- **An open vault is open.** While Hida is unlocked, anyone holding the phone can look through it. Keep auto-lock short.
- **A short PIN can be guessed by a determined attacker.** Someone who can run code on your phone as Hida, with root access or an exploit as forensic tools do, can try every 6-digit PIN in a few days. Against that, only a long passphrase holds.
- **Hida's presence is not hidden.** The icon can say "Weather", but the package name `app.hida.vault` is visible to anyone who looks at the installed apps.
- **Copies outside the vault are outside Hida's control:** a file opened in another app, text you copy, a file you move out. When you move a file in, its old data can stay recoverable on the phone's storage until it is overwritten, and other apps may have kept their own copies or thumbnails.
- **The decoy fools a casual look, not an expert.** Someone with full access to the phone can find out that a decoy PIN exists.

The full threat model is in [ENCRYPTION.md](./ENCRYPTION.md#threat-model).

## Building

You need a JDK (17 or newer) to start Gradle, and the Android SDK with the Android 17 platform (API 37.2). Gradle fetches everything else, including the JDK the build runs on.

```sh
cd hida-android
chmod +x gradlew                        # once, on macOS and Linux
./gradlew :app:compileReleaseKotlin     # quick check
./gradlew :app:testDebugUnitTest        # unit tests on the JVM, no phone needed
./gradlew :app:installDebug             # "Hida debug" on a connected phone
./gradlew :app:assembleRelease          # release APK
```

On Windows, use `gradlew.bat` in place of `./gradlew`.

**Debug builds** are a separate app, "Hida debug" (`app.hida.vault.debug`), with storage of its own, so they can never replace or read a real vault. Block screenshots starts off there. To launch it from a computer: `adb shell am start -n app.hida.vault.debug/app.hida.vault.HidaDefaultAlias`.

**Release builds** are signed with the key that `hida-android/key.properties` names (see `key.properties.example`); without that file, Gradle warns and signs with the debug key. Official releases are signed with the developer's own key, so an APK you build cannot update an installed official Hida, and uninstalling to switch would delete the vault. The build fails if the release APK would contain a native library.

**Built with** Kotlin 2.5, Jetpack Compose (BOM 2026.12) with Material 3, Media3 ExoPlayer, Coil 3, AndroidSVG, MaterialKolor, AndroidX Biometric and Security Crypto, and Bouncy Castle (pure Java: Argon2id everywhere, ChaCha20-Poly1305 on Android 8). Gradle 9.9, Android Gradle Plugin 9.5, minimum SDK 26, target SDK 37.

### Project layout

```
Hida/
├── README.md, PRIVACY.md, ARCHITECTURE.md, ENCRYPTION.md, DESIGN.md, LICENSE
└── hida-android/                       the app
    ├── gradle/libs.versions.toml       every dependency (pure Kotlin or Java only)
    ├── key.properties.example          release signing template
    ├── BRAND-ICON-SOURCES.md           where each real-app icon comes from
    ├── tools/                          scripts that draw the launcher and app icons
    └── app/
        ├── build.gradle.kts            signing, R8, the no-native-code check
        └── src/
            ├── main/
            │   ├── AndroidManifest.xml     the 29 launcher entries, hardening flags
            │   ├── assets/                 licences, the built-in currency rates
            │   ├── java/app/hida/vault/
            │   │   ├── calculator/         the calculator and the converter
            │   │   ├── core/               the vault: encryption, keys, storage, settings
            │   │   ├── disguise/           app icon switching, Recents, lock when the screen goes off
            │   │   └── ui/                 screens, navigation and auto-lock, theme
            │   └── res/
            ├── debug/                      the "Hida debug" name
            └── test/                       unit tests on the JVM (Robolectric)
```

## Contributing

Pull requests are welcome under the Apache License 2.0. The project is small and opinionated, so changes that fit its existing patterns are the easiest to take.

**Before you start**, read [ARCHITECTURE.md](./ARCHITECTURE.md) if you touch the unlock flow, auto-lock or the manifest, and [ENCRYPTION.md](./ENCRYPTION.md) if you touch anything that is stored: the on-disk format must keep opening existing vaults. [DESIGN.md](./DESIGN.md) describes the look.

**Bug reports:** open an issue with the phone model, the Android version and the steps that lead to the problem. For a crash, an `adb logcat` excerpt helps. Issues are public, so never post anything from your vault, your PIN or other private details. If you have found a security problem, open an issue that says so without the details, and wait for a private way to share them.

**Areas that would help:** support for particular phones, more file types in the viewers (without the network or native code), translations (the app is in English only for now), and speed with very large vaults, which has not been measured.

**Pull requests should:**

- keep to one concern each;
- pass `:app:compileReleaseKotlin` and `:app:testDebugUnitTest`;
- keep existing vaults opening: any change to the stored format needs a migration;
- add no native code, no network use beyond the currency rates, and no analytics, telemetry, ads, accounts or cloud features.

**Adding an app icon:** an `activity-alias` in `AndroidManifest.xml`; an adaptive icon `res/mipmap-anydpi-v26/ic_disguise_<name>.xml`, with its tile colour in `res/values/disguise_icon_colors.xml` and a one-colour glyph `res/drawable/ic_<name>_launcher_adaptive_fg.xml` for the foreground and the themed layer; and the alias in `LAUNCHER_ALIASES` in [`IconAliasSwitcher.kt`](./hida-android/app/src/main/java/app/hida/vault/disguise/IconAliasSwitcher.kt) and in [`LauncherDisguiseBranding.kt`](./hida-android/app/src/main/java/app/hida/vault/disguise/LauncherDisguiseBranding.kt).

## Licence

Hida is under the [Apache License 2.0](./LICENSE). The licences of everything built into it are in [open_source_licenses.txt](./hida-android/app/src/main/assets/open_source_licenses.txt), and in the app under Settings → About → Licences.

The names and icons of the real apps among Hida's app icons are trademarks and artwork of their owners. They are not covered by Hida's licence. [BRAND-ICON-SOURCES.md](./hida-android/BRAND-ICON-SOURCES.md) lists where each one comes from and how to build Hida without them. Hida is not affiliated with, sponsored by or endorsed by any of these companies. Because of these icons, app stores and F-Droid may refuse Hida or ask for changes, so for now it is published only here.
