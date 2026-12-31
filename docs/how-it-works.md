# How OpenLock works

OpenLock is a Flutter app with a native Kotlin lock service and lock screen. It is built on [secure-suite-core](https://github.com/MalicKAbdullah/secure-suite-core).

## Locking

OpenLock uses the standard technique for cross-app locking: Usage Access plus an overlay. Locking never needs an accessibility service; the optional one below only strengthens it:

1. A lightweight foreground service watches which apps are on screen using Android's `UsageStatsManager` (polling recent usage events). Every app the user can interact with counts: the full-screen app, each split-screen pane and each pop-up or freeform window.
2. While a locked app is on screen and isn't in an unlocked session (per your relock policy and schedules), OpenLock keeps a native lock screen over the whole display: an overlay window, which sits above every app window however the system arranges them, with a lock activity beneath it for the screens on which Android hides app overlays.
3. The lock screen verifies your PIN against a stored verifier hash (never the raw PIN) entirely on-device, or accepts your fingerprint (the prompt auto-appears each time the lock screen shows, with the PIN pad always there as a fallback), then lets you through, leaving a split-screen pair or pop-up window as it was.
4. A boot receiver restarts the guard after a reboot.

The main app (app picker, schedules, settings, onboarding) is Flutter with the shared Secure Suite design system; the on-top lock screen is native Kotlin for reliability.

The lock covers a locked app wherever it is shown live. Two things are outside its reach:

- Recents previews. The preview card of a locked app in the Recents screen is a snapshot Android takes of the app itself; another app cannot blank it. Opening the card brings up the lock.
- Overlay-hiding screens next to a locked app, without the accessibility service. While a screen that hides app overlays (Settings, a permission dialog) is visible, only the lock activity is up. It covers a full-screen app and a split-screen pair, but a system that draws a pop-up window above every activity can show a locked app over it. With the optional OpenLock uninstall guard accessibility service on, the lock overlay is an accessibility overlay, which those screens cannot hide, and the gap is closed.

Cross-app locking is Android only. iOS does not allow one app to lock another.

Relocking measures time since boot, which no clock or time zone setting moves. Schedules follow the phone's clock and time zone, so changing either can step into or out of a schedule's hours. Lock an app outright if it must not depend on the clock.

## Newly installed apps

With "Lock newly installed apps" on, OpenLock compares the installed apps with those it saw last: when an app is installed or removed while the lock service runs, when the service starts, and when OpenLock opens. An app that is new, or was installed again, is locked at once. An update is not a new install. A quiet notification says which app was locked, if notifications are allowed.

- Only apps you can open are locked. System apps, home screens, the phone app and Settings are left alone.
- Turning the option on covers apps installed from then on.
- Work profile apps are not covered: OpenLock sees only the profile it is installed in.

## Lend mode

While the phone is lent, only the apps you chose open. Every other app asks for the PIN or fingerprint, and locks again when it is left. Notifications of apps you did not choose are hidden, if notification access is granted.

- What a phone cannot be used without stays open, as Android reports it: the home screen, the system's own screens, the keyboard, permission prompts, and the screens for calls and emergencies. Settings, app stores, the installer and file and photo pickers are locked.
- You end it by unlocking OpenLock and tapping End lending.
- The quick settings button starts it with the apps you chose last, also from the phone's lock screen.
- It stays on through a restart and an app update, and is not part of a backup.

## Uninstall protection

An app lock is only as good as its resistance to being switched off. OpenLock offers an optional Prevent uninstall toggle (Settings → Security) built on Android's device administrator API:

- Enabling it launches the system "activate device admin" dialog. Once OpenLock is an active device admin, Android refuses to uninstall it. The OS itself shows "This app is a device administrator and must be deactivated before you can uninstall."
- Turning it back off is auth-gated. OpenLock will only deactivate device admin after a successful PIN or fingerprint check inside the app. There is no silent deactivation path in the UI. Flip the toggle off, prove it's you, and only then is admin removed.
- Best-effort screen guard. While protection is on, OpenLock asks for your PIN or fingerprint over the Android screens about OpenLock that could weaken or remove it: its App info page and sub-pages, its usage access, display over other apps, notification access and accessibility pages, its device-admin screen, and its uninstall dialog. Other apps' pages are never guarded. A page OpenLock itself sends you to is open to you until you leave Settings. The guard needs the optional OpenLock uninstall guard accessibility service (Settings → Security → Uninstall screen guard), which reads only Settings and package-installer windows to see which app they are about. While it is on, the same service also hosts the lock overlay window, keeping it above screens that hide app overlays; when the lock shows is still decided by Usage Access alone.

### Limits

The screen guard is best-effort and Android-version / OEM dependent, do not treat it as unbreakable:

- It recognises OpenLock's screens by their content: in Settings, a page titled with the name of OpenLock or one of its services (not a row in a list), and an uninstall dialog mentioning it. No translated wording is matched. A phone maker's Settings can lay a page out so that it is not recognised, and the overlay can lose a race with a fast tap (the monitor polls every 300 ms).
- If OpenLock can no longer display over other apps and the accessibility service is off, Android 10 and later let it put nothing over a locked app. Locked apps then open, and the notification says so. Android 8 and 9 still allow the lock activity.
- Without the accessibility service enabled there is no screen guard; device admin still makes Android refuse the uninstall itself.
- Device admin blocks the normal uninstall flow, but a determined user with ADB, Safe Mode, or a factory reset can still remove any non-system app. This is a deterrent against casual/opportunistic removal. It is not a guarantee against a technical adversary with physical access.
- The device-admin dialog and the guard require the permissions listed in the README; on devices where they're unavailable the toggle simply won't take effect.

You can always remove protection yourself: toggle Prevent uninstall off (authenticating with your PIN), which deactivates device admin and restores normal uninstall.

## Storage and network

- Network use.
  - The GitHub build (the APKs on GitHub Releases) uses the network only to check GitHub for a new version and to download it.
  - The store build (`-store.apk`) has the updater turned off and makes no network requests. It still declares the internet permission.
- When the GitHub build checks. It asks GitHub for the latest release once each time the app starts, when the home screen first opens. You can turn this off in Settings, or check by hand with Check now.
- What it sends. A check is a plain request for this project's latest release. It carries the usual web request headers (the client is named as Dart) and a cache tag from GitHub's last answer. It sends nothing about you, your apps or your settings. GitHub sees your IP address, as with any web request.
- Downloading an update. This happens only when you tap to update. GitHub sees which file you fetch, which shows the version, the processor type and that it is an update.
- Your PIN is never stored. OpenLock keeps only a salted PBKDF2-HMAC-SHA256 verifier hash. The same algorithm runs in Dart and in native Kotlin so the lock screen can check your PIN offline, byte-for-byte identically.
- Encrypted at rest. Your full config (locked apps, schedules, settings) is encrypted with AES-256-GCM under a random key held in Android's hardware-backed Keystore (`flutter_secure_storage`). The subset the native guard needs lives in EncryptedSharedPreferences.
- Unreadable settings. If the config file exists but cannot be read (its key is gone, or the file is damaged), OpenLock leaves the file as it is and sends nothing to the lock service, which keeps enforcing what it last received. The home screen offers restoring a backup or starting over.
- Unreadable secure storage. If Android cannot open one of the encrypted stores, OpenLock writes nothing to it and never offers first-time setup in its place. The app shows only a notice: try again, restore a backup or start over, the last two after the phone's screen lock. If the lock service cannot read its own store it cannot lock anything, and its notification says so.
- No Android backup. OpenLock opts out of cloud backup and device-to-device transfer.
- Intruder photos stay on the device, encrypted with AES-256-GCM under a key in the Android Keystore, and can be deleted any time.
- Encrypted backups. `.olbackup` files are encrypted with a separate passphrase (Argon2id-derived key). The file is written to OpenLock's private storage, so uninstalling deletes it. A backup file alone is useless to anyone else.
- Device admin is used narrowly. OpenLock declares only a minimal policy (to satisfy the schema) purely to block its own uninstall; it never locks, wipes, or manages your device, and deactivation is auth-gated.
- No accounts, no telemetry, no ads.

## Store builds

F-Droid and IzzyOnDroid deliver updates themselves, so their build is made with a
compile-time flag:

```sh
flutter build apk --release --dart-define=OFFLYNE_STORE=fdroid
```

With `OFFLYNE_STORE=fdroid` OpenLock removes the Check for updates rows in Settings,
the home update banner, and every automatic update request. Without the flag
(the default, and what the GitHub Release APKs use) the in-app updater is on.

## Checks

```sh
flutter analyze
flutter test
```

The Kotlin unit tests run with `cd android && ./gradlew :app:testDebugUnitTest`.
Locking has to be tried on a phone or emulator with the permissions granted.
