<div align="center">

<img src="assets/icon/icon.png" alt="OpenLock icon" width="96">

# OpenLock

Keeps your private apps private. Lock any app with a PIN or fingerprint, keep its notifications private and choose when it locks.

[![Latest release](https://img.shields.io/github/v/release/MalicKAbdullah/openlock)](https://github.com/MalicKAbdullah/openlock/releases/latest)
[![MIT licence](https://img.shields.io/github/license/MalicKAbdullah/openlock)](LICENSE)
[OpenLock on the Offlyne store](https://offlyne-store.vercel.app/openlock)

</div>

<table>
  <tr>
    <td width="33%"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/1-dark.webp"><img src="docs/screenshots/1-light.webp" alt="The OpenLock PIN keypad covering another app." width="100%"></picture></td>
    <td width="33%"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/2-dark.webp"><img src="docs/screenshots/2-light.webp" alt="The list of installed apps with switches showing which ones are locked." width="100%"></picture></td>
    <td width="33%"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/3-dark.webp"><img src="docs/screenshots/3-light.webp" alt="A schedule with its apps, weekdays and start and end times." width="100%"></picture></td>
  </tr>
  <tr>
    <td align="center">Lock screen</td>
    <td align="center">Locked apps</td>
    <td align="center">Focus schedule</td>
  </tr>
</table>

OpenLock is a free, open-source app lock for Android. When someone borrows your phone, the apps you choose stay closed without your PIN or fingerprint. It has no ads and needs no account.

## Features

- **PIN or fingerprint**: lock any installed app, picked from a searchable list.
- **New apps**: lock newly installed apps automatically.
- **Relock timing**: lock again when you leave, after 1, 5, 15 or 30 minutes, or when the screen turns off.
- **Schedules**: lock chosen apps during set hours and weekdays, including overnight.
- **Hidden notification text**: replace a locked app's notifications with its name and a count.
- **Uninstall protection**: Android refuses to uninstall OpenLock while the protection is on. An optional accessibility service also locks the system screens that can switch it off.
- **Intruder log**: take a front camera photo after repeated wrong attempts.
- **Lock screen options**: shuffle the digits, or show a fake crash dialog instead of the lock.
- **Recovery key**: set a new PIN if you forget it, using a key you created earlier.
- **Encrypted backup**: save your settings to a passphrase-protected file in OpenLock's private storage, and restore from it. Uninstalling deletes the file.

<table>
  <tr>
    <td width="33%"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/4-dark.webp"><img src="docs/screenshots/4-light.webp" alt="The notification shade showing an app name and a message count with no message text." width="100%"></picture></td>
    <td width="33%"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/5-dark.webp"><img src="docs/screenshots/5-light.webp" alt="The intruder log listing failed unlock attempts with time and app." width="100%"></picture></td>
    <td width="33%"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/6-dark.webp"><img src="docs/screenshots/6-light.webp" alt="The relock settings with the choices for when an app locks again." width="100%"></picture></td>
  </tr>
  <tr>
    <td align="center">Hidden notifications</td>
    <td align="center">Intruder log</td>
    <td align="center">Relock options</td>
  </tr>
</table>

## Install

1. On your phone, open the [latest release](https://github.com/MalicKAbdullah/openlock/releases/latest).
2. Under Assets, download the file ending in `arm64-v8a.apk`. It fits most phones made since 2017. If Android says the app is not compatible, download the one ending in `universal.apk`.
3. Open the downloaded file. Android says your browser is not allowed to install unknown apps. Tap Settings, allow it, go back and tap Install.
4. Google Play Protect may warn about an app it has not seen or ask to scan it. The source for this app is in this repository if you want to check it first.
5. Open OpenLock, create a PIN, grant usage access and display over other apps on the checklist, then tap Turn on protection.
6. If Android says "Restricted setting", open Settings, Apps, OpenLock, tap the three-dot menu, choose "Allow restricted settings", then try the switch again. Android does this to apps installed from a file.
7. OpenLock tells you when a new version is out. Tap Update now on the card to download it, then confirm the install. You can switch the check off in Settings.

## Privacy and permissions

Your locked apps, schedules and settings stay on the phone, encrypted with AES-256-GCM. The part the lock screen reads is in Android's EncryptedSharedPreferences. Your PIN is stored only as a salted PBKDF2 hash. Intruder photos are encrypted with AES-256-GCM under a key in the Android Keystore. OpenLock opts out of Android's cloud backup and device-to-device transfer, so its data is not copied off the phone.

Network requests:

- The build from GitHub Releases asks `api.github.com` for the latest version once each time the app starts. You can switch this off, or check by hand.
- It downloads an update only when you tap to update.
- The `store` file has the updater switched off and makes no requests.

A check sends nothing about you or your apps. GitHub sees your IP address, and which file you download.

There are no accounts, ads, analytics or crash reporting.

| Permission | Why | Optional |
| --- | --- | --- |
| Usage access | See which app is on screen | No |
| Display over other apps | Draw the lock screen on top of a locked app | No |
| Query all packages | List the apps you can lock | No |
| Foreground service | Keep the lock running | No |
| Notifications | Show that protection is on, and intruder alerts | Yes |
| Run at boot | Restart the lock after a reboot | No |
| Internet | Check for and download updates | The check can be switched off |
| Install packages | Hand a downloaded update to Android's installer | Used only when you update |
| Biometrics | Unlock with a fingerprint | Yes |
| Accessibility service | Guard the OpenLock uninstall screens and keep the lock above system screens | Yes |
| Notification access | Hide the notification text of locked apps | Yes |
| Device administrator | Block uninstall. It cannot wipe or lock the phone | Yes |
| Camera | Intruder photos | Yes |
| Ignore battery optimisation | Stop the phone from closing the lock | Yes |

## Limits

- The preview of a locked app in the Recents screen stays visible. Another app cannot blank it.
- Without the accessibility service, a pop-up window can show a locked app over screens that hide overlays, such as Settings.
- Uninstall protection does not stop ADB, Safe Mode or a factory reset.
- The uninstall screen guard may not recognise the Settings screens of every phone maker.
- On Android 10 and later, without the display over other apps permission and without the accessibility service, no lock can be shown. The notification says so.
- Android only. iOS does not let one app lock another.

## Questions

### Is OpenLock free?

Yes. It is free, open source under the MIT licence, and has no ads or paid tier.

### Does OpenLock work without internet?

Yes. Locking happens on the phone. The GitHub build only goes online to check for and download updates, and you can switch the check off.

### Why does it need usage access and display over other apps?

Usage access tells OpenLock which app is on screen. Display over other apps lets it draw the lock screen on top of a locked app.

### Can someone uninstall OpenLock to get past it?

With Prevent uninstall on, Android refuses the uninstall while OpenLock is a device administrator. OpenLock switches that off only after your PIN or fingerprint. Android's own settings can also switch it off; the optional accessibility service puts the lock over those screens. Someone with ADB, Safe Mode or a factory reset can still remove it.

### What if I forget my PIN?

Create a recovery key in Settings while you still know the PIN. The key lets you set a new PIN.

### How is it different from Android's private space?

Private space needs Android 15 and moves apps into a separate area, where they are stopped and send no notifications while it is locked. OpenLock leaves apps where they are and puts a lock on top, from Android 7.

### Is there an iPhone version?

No. iOS does not let one app lock another.

## Build from source

You need Flutter 3.41.3 and the Android SDK.

```sh
git clone https://github.com/MalicKAbdullah/openlock.git
cd openlock
flutter pub get
flutter test
flutter build apk --release
```

Without `android/key.properties` the release build is signed with your debug key, so it cannot update an installed copy from GitHub.

[How it works](docs/how-it-works.md) describes the design.

## More from Offlyne

- [Tessera](https://offlyne-store.vercel.app/tessera): Beautiful widgets for your home screen, from clocks and weather to battery and calendar, styled the way you like.
- [Vaultly](https://offlyne-store.vercel.app/vaultly): One safe place for your passwords, passkeys, cards and two-factor codes, ready to fill in when you sign in.
- [Aithra](https://offlyne-store.vercel.app/aithra): A private AI assistant that lives on your phone. Talk to it, ask about your photos and documents, and let it help with everyday tasks.
- [Budgetly](https://offlyne-store.vercel.app/budgetly): A complete picture of your money: spending, budgets, accounts and what you share with friends, all in one place.
- [Reflect](https://offlyne-store.vercel.app/reflect): A private journal for your thoughts, photos and moods over time.
- [Ledgerly](https://offlyne-store.vercel.app/ledgerly): Helps freelancers send invoices, follow payments and see what they earn.
- [DoseWise](https://offlyne-store.vercel.app/dosewise): Medication reminders for you and the people you care for.

## Licence

[MIT](LICENSE), copyright 2026 Abdullah Malik.
