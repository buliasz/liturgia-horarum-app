#!/bin/bash
# SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
# SPDX-License-Identifier: GPL-3.0-or-later
set -e

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$DIR"

if [ "$1" = "-h" ] || [ "$1" = "--help" ]; then
    echo "Usage: ./scripts/upload_to_app_store.sh"
    echo "It uploads the version set in the project: set it first with scripts/set-version.sh and commit it."
    echo "UNRELEASED_OPEN_TEXTS=<checkout> bundles open texts that wait for this version of the app"
    echo "(see tools/fetch-bundled-package.sh)."
    exit 0
fi

if [ $# -gt 0 ]; then
    echo "No arguments: set the version with scripts/set-version.sh first." >&2
    exit 1
fi

PBXPROJ="iosApp/iosApp.xcodeproj/project.pbxproj"
VERSION="$(sed -n 's/.*MARKETING_VERSION = \([^;]*\);/\1/p' "$PBXPROJ" | head -1)"
BUILD="$(sed -n 's/.*CURRENT_PROJECT_VERSION = \([^;]*\);/\1/p' "$PBXPROJ" | head -1)"
echo "==> Version $VERSION ($BUILD)"

echo "==> Bundling the released open texts and Breviarium Romanum 1962..."
# Latest GitHub releases, never a working checkout (the bundled versions are released ones).
export OPEN_TEXTS=/nonexistent BREVIARY_1962=/nonexistent
if [ -n "${UNRELEASED_OPEN_TEXTS:-}" ]; then
  ./tools/fetch-bundled-package.sh --unreleased-open-texts "$UNRELEASED_OPEN_TEXTS"
else
  ./tools/fetch-bundled-package.sh --open-texts
fi
./tools/fetch-bundled-package.sh --breviary-1962

echo "==> Building shared release framework for iOS..."
./gradlew :shared:linkReleaseFrameworkIosArm64

echo "==> Archiving iosApp with xcodebuild..."
xcodebuild -project iosApp/iosApp.xcodeproj \
  -scheme iosApp \
  -destination "generic/platform=iOS" \
  -archivePath build/iosApp.xcarchive \
  -allowProvisioningUpdates \
  archive

echo "==> Uploading archive to App Store Connect..."
mkdir -p build
cat << 'EOF' > build/ExportOptionsUpload.plist
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
	<key>method</key>
	<string>app-store-connect</string>
	<key>destination</key>
	<string>upload</string>
	<key>signingStyle</key>
	<string>automatic</string>
	<key>teamID</key>
	<string>8HRBY99R96</string>
	<key>uploadSymbols</key>
	<true/>
	<key>manageAppVersionAndBuildNumber</key>
	<false/>
</dict>
</plist>
EOF

xcodebuild -exportArchive \
  -archivePath build/iosApp.xcarchive \
  -exportPath build/export_upload \
  -exportOptionsPlist build/ExportOptionsUpload.plist \
  -allowProvisioningUpdates

echo "==> Successfully uploaded Liturgia Horarum to App Store Connect!"
