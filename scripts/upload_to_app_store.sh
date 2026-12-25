#!/bin/bash
# SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
# SPDX-License-Identifier: GPL-3.0-or-later
set -e

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$DIR"

if [ "$1" = "-h" ] || [ "$1" = "--help" ]; then
    echo "Usage: ./scripts/upload_to_app_store.sh [MARKETING_VERSION] [BUILD_NUMBER]"
    echo "Examples:"
    echo "  ./scripts/upload_to_app_store.sh           # Auto-bumps version (e.g. 1.0 -> 1.1) and build (e.g. 1 -> 2)"
    echo "  ./scripts/upload_to_app_store.sh 1.2       # Sets version to 1.2 and auto-bumps build number"
    echo "  ./scripts/upload_to_app_store.sh 1.2 5     # Sets version to 1.2 and build number to 5"
    echo "UNRELEASED_OPEN_TEXTS=<checkout> bundles open texts that wait for this version of the app"
    echo "(see tools/fetch-bundled-package.sh)."
    exit 0
fi

PBXPROJ="iosApp/iosApp.xcodeproj/project.pbxproj"
ARG_VERSION="$1"
ARG_BUILD="$2"

echo "==> Bumping iOS version in project.pbxproj..."
python3 -c '
import sys, re

pbxproj_path = sys.argv[1]
arg_version = sys.argv[2] if len(sys.argv) > 2 and sys.argv[2] else None
arg_build = sys.argv[3] if len(sys.argv) > 3 and sys.argv[3] else None

with open(pbxproj_path, "r", encoding="utf-8") as f:
    content = f.read()

m_ver = re.search(r"MARKETING_VERSION\s*=\s*([^;]+);", content)
curr_version = m_ver.group(1).strip() if m_ver else "1.0"

m_build = re.search(r"CURRENT_PROJECT_VERSION\s*=\s*([^;]+);", content)
curr_build_str = m_build.group(1).strip() if m_build else "1"

if arg_version:
    new_version = arg_version
else:
    parts = curr_version.split(".")
    try:
        parts[-1] = str(int(parts[-1]) + 1)
        new_version = ".".join(parts)
    except ValueError:
        new_version = curr_version + ".1"

if arg_build:
    new_build = arg_build
else:
    try:
        new_build = str(int(curr_build_str) + 1)
    except ValueError:
        new_build = "1"

new_content = re.sub(r"MARKETING_VERSION\s*=\s*[^;]+;", f"MARKETING_VERSION = {new_version};", content)
new_content = re.sub(r"CURRENT_PROJECT_VERSION\s*=\s*[^;]+;", f"CURRENT_PROJECT_VERSION = {new_build};", new_content)

with open(pbxproj_path, "w", encoding="utf-8") as f:
    f.write(new_content)

print(f"==> Bumped iOS version: {curr_version} (Build {curr_build_str}) -> {new_version} (Build {new_build})")
' "$PBXPROJ" "$ARG_VERSION" "$ARG_BUILD"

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
	<true/>
</dict>
</plist>
EOF

xcodebuild -exportArchive \
  -archivePath build/iosApp.xcarchive \
  -exportPath build/export_upload \
  -exportOptionsPlist build/ExportOptionsUpload.plist \
  -allowProvisioningUpdates

echo "==> Successfully uploaded Liturgia Horarum to App Store Connect!"
