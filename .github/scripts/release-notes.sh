#!/usr/bin/env bash
# Prints the release page text for the version tag given (vX.Y.Z). "What's new"
# is the newest section of assets/whats_new.md, which the in-app updater reads
# back off the page.
set -euo pipefail

tag="$1"
history=assets/whats_new.md
heading=$(grep -m1 '^## ' "$history")
if [[ "$heading" != "## ${tag#v} ("* ]]; then
  echo "::error::The newest entry in $history is '$heading', not ${tag#v}." >&2
  exit 1
fi
# Needs the tags and the history behind them (a full checkout).
previous=$(git describe --tags --abbrev=0 --match 'v*' --exclude "$tag" HEAD)

echo "## What's new"
section=$(awk '/^## / { n++; next } n == 1' "$history")
printf '%s\n' "$section"
cat <<'END'

## Which file to download

- `arm64-v8a`: most phones.
- `armeabi-v7a`: older 32-bit phones.
- `universal`: if you are unsure.
- `x86_64`: emulators and x86 devices.
- `store`: the build without the in-app updater.

The `update` files are for the in-app updater. You don't need to download them.
END
echo
echo "[All code changes](https://github.com/$GITHUB_REPOSITORY/compare/$previous...$tag)"
