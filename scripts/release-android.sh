#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds a signed Android release: the AAB for Google Play and the APK for GitHub Releases.
#
# Usage:
#   scripts/release-android.sh [VERSION] [VERSION_CODE]
#     VERSION       versionName, shared with iOS (MARKETING_VERSION), e.g. 1.0.1; default: unchanged
#     VERSION_CODE  default: the current versionCode + 1 (the first release keeps 1 when VERSION is 1.0)
#
# It bundles the latest releases of the open texts and of the Breviarium Romanum 1962 (never a
# working checkout, so the bundled versions are released ones), runs the tests and builds
#   app/build/outputs/bundle/playRelease/app-play-release.aab
#   build/release/liturgia-horarum-<VERSION>.apk
# UNRELEASED_OPEN_TEXTS=<checkout> bundles open texts that wait for this version of the app (see
# tools/fetch-bundled-package.sh).
# The upload key: ~/keys/liturgia-horarum-upload.jks, alias "upload", password in the macOS keychain
# (item "liturgia-horarum-upload"), or the lhRelease* properties in ~/.gradle/gradle.properties;
# see README, "Releases".
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

if [ "${1:-}" = "-h" ] || [ "${1:-}" = "--help" ]; then
  sed -n '4,18p' "$0" | sed 's/^# \{0,1\}//'
  exit 0
fi

GRADLE_FILE="app/build.gradle"
PBXPROJ="iosApp/iosApp.xcodeproj/project.pbxproj"
CURRENT_NAME="$(sed -n 's/^ *versionName "\(.*\)"/\1/p' "$GRADLE_FILE")"
CURRENT_CODE="$(sed -n 's/^ *versionCode \([0-9]*\)/\1/p' "$GRADLE_FILE")"
VERSION="${1:-$CURRENT_NAME}"
if [ -n "${2:-}" ]; then
  CODE="$2"
elif [ "$VERSION" = "1.0" ] && [ "$CURRENT_CODE" = "1" ]; then
  CODE=1
else
  CODE=$((CURRENT_CODE + 1))
fi

# Upload key: settings in ~/.gradle/gradle.properties win; otherwise the defaults below, with the password
# from the macOS keychain (item "liturgia-horarum-upload"). Passed to Gradle only for this run.
KEYCHAIN_ITEM="liturgia-horarum-upload"
GRADLE_PROPS="${GRADLE_USER_HOME:-$HOME/.gradle}/gradle.properties"
has_prop() { [ -f "$GRADLE_PROPS" ] && grep -q "^$1=" "$GRADLE_PROPS"; }
has_prop lhReleaseStoreFile || export ORG_GRADLE_PROJECT_lhReleaseStoreFile="${ORG_GRADLE_PROJECT_lhReleaseStoreFile:-$HOME/keys/liturgia-horarum-upload.jks}"
has_prop lhReleaseKeyAlias || export ORG_GRADLE_PROJECT_lhReleaseKeyAlias="${ORG_GRADLE_PROJECT_lhReleaseKeyAlias:-upload}"
if ! has_prop lhReleaseStorePassword && [ -z "${ORG_GRADLE_PROJECT_lhReleaseStorePassword:-}" ]; then
  if ! PASSWORD="$(security find-generic-password -a "$USER" -s "$KEYCHAIN_ITEM" -w 2>/dev/null)"; then
    echo "No upload key password: add it to the keychain (see README, \"Releases\")." >&2
    exit 1
  fi
  export ORG_GRADLE_PROJECT_lhReleaseStorePassword="$PASSWORD"
  # PKCS12 keystores have one password for the store and the key.
  has_prop lhReleaseKeyPassword || export ORG_GRADLE_PROJECT_lhReleaseKeyPassword="$PASSWORD"
  unset PASSWORD
fi

echo "==> Version $VERSION ($CODE), was $CURRENT_NAME ($CURRENT_CODE)"
sed -i.bak -e "s/^\( *versionName \)\".*\"/\1\"$VERSION\"/" -e "s/^\( *versionCode \)[0-9]*/\1$CODE/" "$GRADLE_FILE"
sed -i.bak -e "s/MARKETING_VERSION = [^;]*;/MARKETING_VERSION = $VERSION;/" "$PBXPROJ"
rm -f "$GRADLE_FILE.bak" "$PBXPROJ.bak"

echo "==> Bundling the released text packages..."
# Point the checkouts at nothing, so the script and the Gradle tasks use the latest GitHub releases.
export OPEN_TEXTS=/nonexistent BREVIARY_1962=/nonexistent
if [ -n "${UNRELEASED_OPEN_TEXTS:-}" ]; then
  tools/fetch-bundled-package.sh --unreleased-open-texts "$UNRELEASED_OPEN_TEXTS"
else
  tools/fetch-bundled-package.sh --open-texts
fi
tools/fetch-bundled-package.sh --breviary-1962

echo "==> Tests and release builds..."
./gradlew :shared:testAndroidHostTest :content-tool:test :app:bundlePlayRelease :app:assemblePlayRelease

mkdir -p build/release
cp app/build/outputs/apk/play/release/app-play-release.apk "build/release/liturgia-horarum-$VERSION.apk"
echo "==> Done:"
echo "    app/build/outputs/bundle/playRelease/app-play-release.aab  (Google Play)"
echo "    build/release/liturgia-horarum-$VERSION.apk                (GitHub Releases)"
