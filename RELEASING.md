# Releasing

This app ships **signed APKs** to GitHub Releases automatically via the
[`Release`](.github/workflows/release.yml) workflow.

## Cut a release

1. Bump the version in `pubspec.yaml` (e.g. `version: 1.3.0+6`) and commit it
   (via a PR, since `main` is protected).
2. Create and push a matching tag:

   ```sh
   git tag v1.3.0
   git push origin v1.3.0
   ```

3. The workflow builds signed APKs, checks their permissions and publishes a
   **GitHub Release** for the tag with auto-generated notes.

You can also run it manually: **Actions → Release → Run workflow** (with an
optional version label).

## Release files

| File | Who downloads it |
| --- | --- |
| `openlock-<tag>-arm64-v8a.apk` | Most phones |
| `openlock-<tag>-armeabi-v7a.apk` | Older 32-bit phones |
| `openlock-<tag>-universal.apk` | Anyone unsure which one |
| `openlock-<tag>-x86_64.apk` | Emulators and x86 devices |
| `openlock-<tag>-store.apk` | Anyone who wants no in-app updater; IzzyOnDroid |
| `openlock-<tag>-update-arm64.apk`, `-update-arm32.apk` | The in-app updater only |

The `update` files are byte-identical copies of the two arm APKs. GitHub counts
downloads per file, so they separate updates from new installs without any
tracking in the app. Their names leave out `arm64-v8a` and `armeabi-v7a`, so
nothing that picks a download by processor name offers them.

[`verify-apk-permissions.sh`](.github/scripts/verify-apk-permissions.sh) fails
CI and the release if an APK asks to read shared storage.

## Signing

Release builds are signed with the shared Secure Suite keystore, stored as
**encrypted repository secrets** (never in the repo, never printed in logs):

| Secret | Purpose |
| --- | --- |
| `KEYSTORE_BASE64` | The base64-encoded release keystore |
| `KEYSTORE_PASSWORD` | Keystore password |
| `KEY_PASSWORD` | Key password |
| `KEY_ALIAS` | Key alias |

At build time the workflow decodes the keystore, writes `android/key.properties`,
builds, and then deletes both. Locally, `flutter build apk --release` falls back
to debug signing unless you create your own `android/key.properties`.

> ⚠️ Keep the keystore and its password backed up somewhere safe. Losing them
> means you can never ship an update that installs over an existing release build.

## Versioning

Tags are `vMAJOR.MINOR.PATCH` and should match the `version:` in `pubspec.yaml`.

## Store builds (F-Droid / IzzyOnDroid)

Store builds pass `--dart-define=OFFLYNE_STORE=fdroid`. That removes the
**Check for updates** Settings rows, the home update banner and all automatic
update requests (see `lib/src/core/store_build.dart`); the stores handle
updates. A build without the flag is the GitHub build and keeps the in-app updater.

- The [`Release`](.github/workflows/release.yml) workflow also builds a universal
  store APK and attaches it to the GitHub Release as `openlock-<tag>-store.apk`. That is the
  asset IzzyOnDroid picks up.
- F-Droid builds from source at the release tag with the same flag; its metadata
  draft is kept outside the repo (submitted to `fdroiddata`).
- Listing text, icon, feature graphic, screenshots and per-release changelogs are
  in `fastlane/metadata/android/en-US/`. Each release needs a
  `changelogs/<versionCode>.txt` (the `+N` in `pubspec.yaml`), at most 500 bytes.
