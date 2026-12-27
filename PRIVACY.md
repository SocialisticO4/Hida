# Hida privacy policy

Last updated: 27 December 2026. This policy covers the Android app Hida (package `app.hida.vault`), version 3.4.8 and later.

**Hida collects nothing about you.** It has no accounts, no ads, no analytics and no crash reporting, and no data from it ever reaches its developer.

## Your files

Files you move into the vault are encrypted and kept in Hida's own storage on your phone. Hida never uploads them, and they are left out of Android's cloud backup and of phone-to-phone transfer.

Hida has no storage permission: it sees only the files you pick, in Android's file picker or, from version 3.6.4, in a gallery app. To offer your gallery apps, Hida looks up which ones are on your phone; that list stays on the phone and is not kept.

Moving a photo into the vault removes it from your phone, not from the internet: if Google Photos or another service has backed it up, that copy stays in your account until you delete it there.

Something from the vault leaves Hida only when you do one of these:

- **Move a file out.** It goes back to your phone's storage, decrypted.
- **Open a file in another app.** That app can read that one file until the vault locks, and what it does with it is up to that app.
- **Copy text from a document.** It goes on your phone's clipboard, where other apps can read it.

Your PIN or passphrase is never stored, and nobody can recover it. If you forget it, or uninstall Hida, the files in the vault are lost.

## Your calculations

Sums, amounts, history and memory stay on your phone, and only in its memory: they are never written to storage, and they are gone when you clear them or when Android closes the app.

## The one use of the internet

When you open Currency in the calculator's converter, Hida downloads a public list of exchange rates, at most once an hour unless you tap "Refresh exchange rate". It is the same list for everyone, published by the open source [exchange-api](https://github.com/fawazahmed0/exchange-api) project, and Hida fetches it from one of two addresses:

- `cdn.jsdelivr.net` (the jsDelivr network)
- `latest.currency-api.pages.dev` (Cloudflare Pages)

The request carries nothing about you, your phone, your files or what you type: no account, no identifier, no amounts. As with any website, the server that answers sees your internet address and the time of the request, and handles them under its own privacy policy. Hida's network settings make a connection to any other address fail.

You can switch this off in the vault under Settings → Internet. Currency then uses the last list saved, or the one that came with the app.

## Links in the calculator's menu

"Privacy Policy" and "Help" in the calculator's menu open Google's privacy policy and a Google help page in your browser, so that the calculator looks like Google's own. Hida adds nothing to these links. They are Google's texts about Google's products, and Google's privacy policy is not the policy of this app: this page is. A short version of it is in the vault under Settings → About → Privacy.

## Permissions

| Permission | What Hida uses it for |
| --- | --- |
| Biometric and fingerprint (`USE_BIOMETRIC`, `USE_FINGERPRINT`) | Biometric unlock, if you turn it on. Android checks your fingerprint; Hida never sees it. |
| Internet (`INTERNET`) | The currency rates, as above. |
| Media location (`ACCESS_MEDIA_LOCATION`) | Asked for only when you move in a photo or video whose location Android would otherwise remove, so that it keeps the place where it was taken. The location stays inside the encrypted file. |
| Vibration (`VIBRATE`) | Touch feedback. |
| Hide overlays (`HIDE_OVERLAY_WINDOWS`) | Keeps other apps from drawing over Hida while it is open (Android 12 and later). |

The app's list of permissions also contains `app.hida.vault.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`. An Android library that Hida uses adds it so that only Hida itself can talk to its own internal parts. It gives Hida access to nothing.

## Your control over your data

Everything Hida keeps is on your phone, so there is nothing to ask its developer for and nothing they could delete. Settings → Erase vault deletes every file in the vault together with the keys that open it, and uninstalling Hida deletes everything it keeps.

## Children

Hida is not directed at children, and it collects no data from anyone.

## Changes

Any change to this policy will be published on this page with a new date. GitHub keeps every earlier version in this file's history.

## Contact

Open an issue at <https://github.com/SocialisticO4/Hida/issues>. Issues are public, so never post anything from your vault, your PIN or other private details.
