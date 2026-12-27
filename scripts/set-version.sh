#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
# SPDX-License-Identifier: GPL-3.0-or-later
# Sets the version and the build number of the app, the same for Android and iOS.
#
# Usage:
#   scripts/set-version.sh VERSION [N]
#     VERSION  X.Y or X.Y.Z, e.g. 1.2 or 1.1.1
#     N        build of this version, 1-99; default: the next one
#
# The build number is made from the version: X*1000000 + Y*10000 + Z*100 + N (1.2, first build:
# 1020001). So a beta (1.2) always has a higher number than a fix of the public version (1.1.x),
# also one released later. The number may only grow: see README, "Releases".
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

if [ "${1:-}" = "-h" ] || [ "${1:-}" = "--help" ]; then
  sed -n '4,13p' "$0" | sed 's/^# \{0,1\}//'
  exit 0
fi
if [ $# -lt 1 ] || [ $# -gt 2 ]; then
  echo "Usage: scripts/set-version.sh VERSION [N]" >&2
  exit 1
fi

VERSION="$1"
if ! [[ "$VERSION" =~ ^([1-9][0-9]{0,2})\.(0|[1-9][0-9]?)(\.([1-9][0-9]?))?$ ]]; then
  echo "Not a version: $VERSION (X.Y or X.Y.Z, without a final .0; Y and Z up to 99)" >&2
  exit 1
fi
BASE=$((BASH_REMATCH[1] * 1000000 + BASH_REMATCH[2] * 10000 + ${BASH_REMATCH[4]:-0} * 100))

GRADLE_FILE="app/build.gradle"
PBXPROJ="iosApp/iosApp.xcodeproj/project.pbxproj"
CURRENT_NAME="$(sed -n 's/^ *versionName "\(.*\)"/\1/p' "$GRADLE_FILE")"
CURRENT_CODE="$(sed -n 's/^ *versionCode \([0-9]*\)/\1/p' "$GRADLE_FILE")"

if [ -n "${2:-}" ]; then
  N="$2"
elif [ "$CURRENT_CODE" -gt "$BASE" ] && [ "$CURRENT_CODE" -lt $((BASE + 100)) ]; then
  N=$((CURRENT_CODE - BASE + 1))
else
  N=1
fi
if ! [[ "$N" =~ ^[1-9][0-9]?$ ]]; then
  echo "Not a build of a version: $N (1-99)" >&2
  exit 1
fi
CODE=$((BASE + N))
if [ "$CODE" -le "$CURRENT_CODE" ]; then
  echo "Build number $CODE is not higher than the current one, $CURRENT_CODE ($CURRENT_NAME)." >&2
  exit 1
fi

sed -i.bak -e "s/^\( *versionName \)\".*\"/\1\"$VERSION\"/" -e "s/^\( *versionCode \)[0-9]*/\1$CODE/" "$GRADLE_FILE"
sed -i.bak -e "s/MARKETING_VERSION = [^;]*;/MARKETING_VERSION = $VERSION;/" \
  -e "s/CURRENT_PROJECT_VERSION = [^;]*;/CURRENT_PROJECT_VERSION = $CODE;/" "$PBXPROJ"
rm -f "$GRADLE_FILE.bak" "$PBXPROJ.bak"
echo "Version $VERSION ($CODE), was $CURRENT_NAME ($CURRENT_CODE)"
