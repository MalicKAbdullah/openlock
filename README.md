<div align="center">

# 🔒 OpenLock: free, open-source app lock for Android

### Lock any app behind your PIN.

Pick the apps that matter and OpenLock guards them with a PIN or fingerprint — with focus schedules, uninstall protection, and an intruder log, all offline.

![License](https://img.shields.io/badge/License-MIT-D97706?style=flat-square)
![Platform](https://img.shields.io/badge/Platform-Android-D97706?style=flat-square&logo=android)
![Built with Flutter](https://img.shields.io/badge/Built%20with-Flutter-027DFD?style=flat-square&logo=flutter)
![Privacy](https://img.shields.io/badge/Data-Offline%20%26%20Encrypted-FBBF24?style=flat-square)
![Trackers](https://img.shields.io/badge/Trackers-0-FBBF24?style=flat-square)

[![Get it on Offlyne](https://img.shields.io/badge/Get_it_on-Offlyne-007E9C?style=for-the-badge)](https://offlyne-store.vercel.app/openlock)
[![Download APK](https://img.shields.io/github/v/release/MalicKAbdullah/openlock?label=Download%20APK&style=for-the-badge&color=007E9C)](https://github.com/MalicKAbdullah/openlock/releases/latest)

</div>

> ### 🔒 Private by design
> OpenLock runs **completely offline**. Your lock settings and any intruder photos are **encrypted on your device and never leave it** — no account, no cloud, no servers, no tracking.

Most app lockers ask for sign-ups, show ads, or phone home with the list of apps you hide. OpenLock doesn't have servers. Everything — which apps you lock, your schedules, your PIN verifier, intruder snapshots — stays on your phone, encrypted.

## ✨ Features

**Lock what matters**
- Pick any installed app from a searchable list with icons and lock it behind your **PIN or fingerprint**
- **Lock newly installed apps automatically**
- Choose exactly when apps relock: **the moment you leave**, after **1 / 5 / 15 / 30 min**, or **when the screen turns off**

**Focus Schedules** ⭐
- Lock a chosen set of apps during **time windows** — e.g. social apps 9-5 on weekdays, games during study time
- Weekday sets, overnight windows, and all-day rules — enforced automatically by the background guard

**Uninstall protection** 🛡️
- Turn on **Prevent uninstall** so OpenLock can't be removed on a whim — Android blocks the uninstall until you turn protection back off **with your PIN or fingerprint**
- See [How uninstall protection works](#-uninstall-protection) below — including its honest limits

**Stay in control**
- **Intruder log** — after too many wrong attempts, OpenLock silently snaps a front-camera photo and logs the time and app
- **Anti-shoulder-surfing** — optional randomized keypad and a masked PIN
- Escalating **cooldown** after repeated wrong guesses
- Optional **decoy cover** — show a fake "app has stopped" dialog; a long-press reveals the real unlock

**Yours to keep**
- **Encrypted backup & restore** (`.olbackup`) protected by a passphrase of your choosing
- Change your PIN, toggle fingerprint unlock, and manage everything from Settings

## 🧠 How it works

OpenLock uses the standard, Play-acceptable technique for cross-app locking — **Usage Access + an overlay**. Locking never needs an accessibility service; the optional one below only strengthens it:

1. A lightweight **foreground service** watches which apps are on screen using Android's `UsageStatsManager` (polling recent usage events). Every app the user can interact with counts: the full-screen app, each split-screen pane and each pop-up or freeform window.
2. While a **locked** app is on screen and isn't in an unlocked session (per your relock policy and schedules), OpenLock keeps a native **lock screen** over the whole display: an overlay window, which sits above every app window however the system arranges them, with a lock activity beneath it for the screens on which Android hides app overlays.
3. The lock screen verifies your PIN against a stored **verifier hash** (never the raw PIN) entirely on-device, or accepts your **fingerprint** (the prompt auto-appears each time the lock screen shows, with the PIN pad always there as a fallback), then lets you through, leaving a split-screen pair or pop-up window as it was.
4. A **boot receiver** restarts the guard after a reboot.

The main app (app picker, schedules, settings, onboarding) is Flutter with the shared Secure Suite design system; the on-top lock screen is native Kotlin for reliability.

The lock covers a locked app wherever it is shown live. Two things are outside its reach:

- **Recents previews.** The preview card of a locked app in the Recents screen is a snapshot Android takes of the app itself; another app cannot blank it. Opening the card brings up the lock.
- **Overlay-hiding screens next to a locked app, without the accessibility service.** While a screen that hides app overlays (Settings, a permission dialog) is visible, only the lock activity is up. It covers a full-screen app and a split-screen pair, but a system that draws a pop-up window above every activity can show a locked app over it. With the optional **OpenLock uninstall guard** accessibility service on, the lock overlay is an accessibility overlay, which those screens cannot hide, and the gap is closed.

> **Note:** Cross-app locking is **Android-only by platform design** — iOS does not allow one app to lock another. Real lock behavior requires granting the permissions below on a **physical device**; it cannot be exercised in an emulator or automated test.

## 🛡️ Uninstall protection

An app lock is only as good as its resistance to being switched off. OpenLock offers an optional **Prevent uninstall** toggle (Settings → Security) built on Android's **device administrator** API:

- **Enabling it** launches the system "activate device admin" dialog. Once OpenLock is an active device admin, **Android refuses to uninstall it** — the OS itself shows "This app is a device administrator and must be deactivated before you can uninstall."
- **Turning it back off is auth-gated.** OpenLock will **only** deactivate device admin after a successful **PIN or fingerprint** check *inside the app*. There is no silent deactivation path in the UI — flip the toggle off, prove it's you, and only then is admin removed.
- **Best-effort screen guard.** While protection is on, OpenLock also throws up the lock screen (PIN/biometric) over the OS screens about **OpenLock itself** that could be used to disable it — its **device-admin deactivation** screen, its **App info** page (however you reach it, including Settings search), and its **package-installer** uninstall dialog. Other apps' App info pages and uninstall dialogs are never guarded. The guard needs the optional **OpenLock uninstall guard** accessibility service (Settings → Security → Uninstall screen guard), which reads only Settings and package-installer windows to see which app they are about. While it is on, the same service also hosts the lock overlay window, keeping it above screens that hide app overlays; when the lock shows is still decided by Usage Access alone.

### Honest limits

The screen guard is **best-effort and Android-version / OEM dependent** — please don't treat it as unbreakable:

- It recognises OpenLock's screens by their content: the App info header and device-admin screen naming OpenLock (Settings view ids used by AOSP and Samsung One UI), and the uninstall dialog mentioning OpenLock's label or package name. OEM skins with a different App info layout may not be recognised, and the overlay can lose a race with a fast tap (the monitor polls every 300 ms).
- Without the accessibility service enabled there is no screen guard; device admin still makes Android refuse the uninstall itself.
- Device admin blocks the normal uninstall flow, but a determined user with **ADB, Safe Mode, or a factory reset** can still remove any non-system app. This is a deterrent against casual/opportunistic removal — the documented technique app lockers use — not a guarantee against a technical adversary with physical access.
- The device-admin dialog and the guard require the permissions listed below; on devices where they're unavailable the toggle simply won't take effect.

You can always remove protection yourself: toggle **Prevent uninstall** off (authenticating with your PIN), which deactivates device admin and restores normal uninstall.

## 🔒 Privacy & Security

- **Offline-only.** No network code, nothing to leak.
- **Your PIN is never stored.** OpenLock keeps only a salted **PBKDF2-HMAC-SHA256** verifier hash. The same algorithm runs in Dart and in native Kotlin so the lock screen can check your PIN offline, byte-for-byte identically.
- **Encrypted at rest.** Your full config (locked apps, schedules, settings) is encrypted with **AES-256-GCM** under a random key held in Android's hardware-backed Keystore (`flutter_secure_storage`). The subset the native guard needs lives in **EncryptedSharedPreferences**.
- **Intruder photos stay on the device**, in app-private storage, and can be deleted any time.
- **Encrypted backups.** `.olbackup` files are encrypted with a separate passphrase (Argon2id-derived key) — a backup file alone is useless to anyone else.
- **Device admin is used narrowly.** OpenLock declares only a minimal policy (to satisfy the schema) purely to block its own uninstall; it never locks, wipes, or manages your device, and deactivation is auth-gated.
- **No accounts, no telemetry, no ads.**

## 🔑 Permissions — and why

OpenLock asks only for what cross-app locking genuinely needs, and explains each in-app on a guided checklist:

| Permission | Why it's needed |
| --- | --- |
| **Usage access** (`PACKAGE_USAGE_STATS`) | To detect which app is in the foreground so a locked app can be caught. This is the standard, non-accessibility way to do app-lock. |
| **Display over other apps** (`SYSTEM_ALERT_WINDOW`) | To show the lock screen on top of a locked app, and to launch it reliably from the background on modern Android. |
| **Foreground service** (`FOREGROUND_SERVICE` / `_SPECIAL_USE`) | To keep the guard running with an ongoing notification. |
| **Notifications** (`POST_NOTIFICATIONS`) | To show the ongoing "protection active" notice (Android 13+). |
| **Accessibility** (`BIND_ACCESSIBILITY_SERVICE`) | Optional — for the **Prevent uninstall** screen guard, and to keep the lock overlay above screens that hide app overlays. Reads Settings and package-installer windows to tell whether they are about OpenLock; nothing is stored or leaves the device. |
| **Device administrator** (`BIND_DEVICE_ADMIN`) | Optional — only if you enable **Prevent uninstall**. Being an active device admin is what makes Android block the app's uninstall until you turn protection off with your PIN. |
| **Ignore battery optimization** | Optional, but keeps the guard alive in the background on aggressive OEM ROMs. |
| **Camera** | Optional — only used for silent intruder snapshots if you enable that feature. |
| **Run at boot** (`RECEIVE_BOOT_COMPLETED`) | To restart protection after the phone restarts. |
| **Query all packages** (`QUERY_ALL_PACKAGES`) | To list the launchable apps you can choose to lock. OpenLock reads labels/icons/package names **locally only**; nothing about your installed apps ever leaves the device. |

## 🚀 Getting Started

**Prerequisites:** [Flutter SDK](https://docs.flutter.dev/get-started/install) (matching this repo's channel) and Android Studio.

```sh
# 1. Clone
git clone https://github.com/MalicKAbdullah/openlock.git
cd openlock

# 2. Install dependencies
flutter pub get

# 3. Run on a connected Android device (recommended over an emulator)
flutter run
```

> Locally, the shared `core_*` packages are wired as **path dependencies** to `../../packages`. At publish time they point at the [secure-suite-core](https://github.com/MalicKAbdullah/secure-suite-core) git repository, like the other suite apps.

**Build a debug/release APK:**

```sh
flutter build apk --debug
flutter build apk --release
```

Run the checks the way CI does:

```sh
flutter analyze
flutter test
```

**App icon:** a launcher icon can be dropped into `assets/icon/` and wired up with `flutter_launcher_icons` later; the current build ships the default adaptive icon.

## 🏬 Store builds (F-Droid / IzzyOnDroid)

F-Droid and IzzyOnDroid deliver updates themselves, so their build is made with a
compile-time flag:

```sh
flutter build apk --release --dart-define=OFFLYNE_STORE=fdroid
```

With `OFFLYNE_STORE=fdroid` OpenLock removes the **Check for updates** rows in Settings,
the home **update banner**, and every automatic update request. Without the flag
(the default, and what the GitHub Release APKs use) the in-app updater is on.
Fastlane listing text and screenshots live in
[`fastlane/metadata/android/en-US`](fastlane/metadata/android/en-US).

## 🧱 Built With

- **Flutter** & **Dart** — the app UI, config, schedules, and all the pure-Dart lock logic
- **Kotlin** — the foreground monitor service, native lock activity, device-admin receiver, and boot receiver
- **Riverpod** (state) · **go_router** (navigation) · **local_auth** / AndroidX **BiometricPrompt** (fingerprint) · **UsageStatsManager** + overlay (enforcement) · **DevicePolicyManager** (uninstall protection)
- [**secure-suite-core**](https://github.com/MalicKAbdullah/secure-suite-core) — shared encryption, storage & design system

## 📄 License

[MIT](LICENSE) © 2026 Abdullah Malik — part of the [Secure Suite](https://github.com/MalicKAbdullah/secure-suite-core).
