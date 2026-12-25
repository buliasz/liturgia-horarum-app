#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
# SPDX-License-Identifier: GPL-3.0-or-later
# Puts a compiled text package into the app as the bundled package (Android assets; the iOS
# build copies it from there). Without it the app starts with no texts and the user adds a
# source in Settings → Text source. Official builds bundle the open texts (--open-texts).
#
# Usage:
#   tools/fetch-bundled-package.sh --open-texts                  # open texts of the official builds
#   tools/fetch-bundled-package.sh --open-texts --if-changed     # the same, only when they changed (builds)
#   tools/fetch-bundled-package.sh <package.zip>                 # a local package
#   tools/fetch-bundled-package.sh --source <directory>          # compiled from a text repository
#   tools/fetch-bundled-package.sh --unreleased-open-texts <directory>  # open texts newer than their latest release
#   tools/fetch-bundled-package.sh --release <owner/repo> [tag]  # from GitHub Releases (gh CLI)
#   tools/fetch-bundled-package.sh --remove                      # build without texts
#   tools/fetch-bundled-package.sh --breviary-1962 [--if-changed] # the second package: Breviarium Romanum 1962
#   tools/fetch-bundled-package.sh --remove-1962                 # build without it
#
# --open-texts uses a checkout of the open texts next to this repository
# (../liturgia-horarum-texts, or $OPEN_TEXTS) and otherwise their latest release on GitHub.
# With --if-changed (the Gradle task bundleOpenTexts) the package is compiled again only when the files of
# that checkout changed since the last time; a package bundled in another way is kept, and without a
# checkout an existing package is kept too.
#
# --unreleased-open-texts is for a release of the app that must come before the release of its texts (they need
# the new app). The app compares versions for equality only, so the package gets the version of the latest
# release: another one would make the app offer that older release as an update. The commit really bundled is
# kept in the package (PackInfo, package.source-revision).
#
# --breviary-1962 bundles the Breviarium Romanum 1962 as a second package (br1962.db), the same way: from a
# checkout of breviarium-romanum-1962 next to this repository ($BREVIARY_1962) or from its latest release.
# Without either, the build goes on without it.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TARGET="$ROOT/app/src/main/assets/databases"
OPEN_TEXTS_REPO="buliasz/liturgia-horarum-texts"
OPEN_TEXTS="${OPEN_TEXTS:-$(dirname "$ROOT")/liturgia-horarum-texts}"
# Fingerprint of the open texts last bundled from a checkout (outside the assets, so it is not packaged).
STAMP="$ROOT/.gradle/bundled-open-texts.stamp"
BREVIARY_1962_REPO="buliasz/breviarium-romanum-1962"
BREVIARY_1962="${BREVIARY_1962:-$(dirname "$ROOT")/breviarium-romanum-1962}"
# Name of the bundled package in the assets: lh_base_u (the texts the app starts with) or br1962.
NAME="lh_base_u"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

# Fingerprint of a text repository: its version and its files (tracked and new, not ignored), with their contents.
texts_fingerprint() {
  # The version of the package comes from the tags, so they count too.
  { git -C "$1" describe --tags --always 2>/dev/null
    (cd "$1" && git ls-files -z --cached --others --exclude-standard | sort -z | xargs -0 shasum -a 256 2>/dev/null)
  } | shasum -a 256 | cut -d' ' -f1
}

# Compiles a text repository into $TMP/package.zip, with the version $2 (default: from its tags).
build_from_source() {
  [ -f "$1/manifest.yaml" ] || { echo "Not a text repository (no manifest.yaml): $1" >&2; exit 1; }
  local tool="$ROOT/tools/content-tool/build/install/content-tool/bin/content-tool"
  # The Gradle build of the app (task bundleOpenTexts) installs the tool itself before it calls this script.
  if [ -z "${CONTENT_TOOL_INSTALLED:-}" ] || [ ! -x "$tool" ]; then
    (cd "$ROOT" && ./gradlew -q :content-tool:installDist)
  fi
  local version="${2:-}"
  [ -n "$version" ] || version="$(git -C "$1" describe --tags --always 2>/dev/null || date +%Y.%m.%d)"
  "$tool" build "$1" "$TMP/package.zip" --version "${version#v}"
}

download_release() {
  if ! command -v gh >/dev/null 2>&1; then
    # Without the gh CLI: the release of a public repository, by its address.
    local url="https://github.com/$1/releases/${2:+download/$2}"
    [ -n "${2:-}" ] || url="https://github.com/$1/releases/latest/download"
    curl -fsSL -o "$TMP/package.zip" "$url/package.zip"
    return
  fi
  if [ -n "${2:-}" ]; then
    gh release download "$2" --repo "$1" --pattern package.zip --dir "$TMP"
  else
    gh release download --repo "$1" --pattern package.zip --dir "$TMP"
  fi
}

case "${1:-}" in
  --remove)
    rm -f "$TARGET/lh_base_u.db" "$TARGET/lh_base_u.version" "$STAMP"
    echo "Removed the bundled package."
    exit 0
    ;;
  --remove-1962)
    rm -f "$TARGET/br1962.db" "$TARGET/br1962.version" "$ROOT/.gradle/bundled-1962.stamp"
    echo "Removed the bundled Breviarium Romanum 1962."
    exit 0
    ;;
  --breviary-1962)
    NAME="br1962"
    STAMP="$ROOT/.gradle/bundled-1962.stamp"
    if [ "${2:-}" = "--if-changed" ] && [ -f "$TARGET/br1962.db" ]; then
      if [ ! -f "$BREVIARY_1962/manifest.yaml" ] || [ ! -f "$STAMP" ]; then
        echo "Bundled Breviarium Romanum 1962 kept."
        exit 0
      fi
      if [ "$(cat "$STAMP")" = "$(texts_fingerprint "$BREVIARY_1962")" ]; then
        echo "Bundled Breviarium Romanum 1962 is up to date."
        exit 0
      fi
    fi
    if [ -f "$BREVIARY_1962/manifest.yaml" ]; then
      echo "Breviarium Romanum 1962 from $BREVIARY_1962"
      build_from_source "$BREVIARY_1962"
      OPEN_TEXTS_STAMP="$(texts_fingerprint "$BREVIARY_1962")"
    else
      echo "Breviarium Romanum 1962 from the latest release of $BREVIARY_1962_REPO"
      if ! download_release "$BREVIARY_1962_REPO"; then
        echo "No release of $BREVIARY_1962_REPO: the app is built without the Breviarium Romanum 1962." >&2
        exit 0
      fi
    fi
    ZIP="$TMP/package.zip"
    ;;
  --open-texts)
    if [ "${2:-}" = "--if-changed" ] && [ -f "$TARGET/lh_base_u.db" ]; then
      if [ ! -f "$OPEN_TEXTS/manifest.yaml" ]; then
        echo "Bundled package kept (no checkout of the open texts at $OPEN_TEXTS)."
        exit 0
      fi
      if [ ! -f "$STAMP" ]; then
        echo "Bundled package kept: it was not bundled from the open texts (refresh: $0 --open-texts)."
        exit 0
      fi
      if [ "$(cat "$STAMP")" = "$(texts_fingerprint "$OPEN_TEXTS")" ]; then
        echo "Bundled open texts are up to date."
        exit 0
      fi
    fi
    if [ -f "$OPEN_TEXTS/manifest.yaml" ]; then
      echo "Open texts from $OPEN_TEXTS"
      build_from_source "$OPEN_TEXTS"
      OPEN_TEXTS_STAMP="$(texts_fingerprint "$OPEN_TEXTS")"
    else
      echo "Open texts from the latest release of $OPEN_TEXTS_REPO"
      download_release "$OPEN_TEXTS_REPO"
    fi
    ZIP="$TMP/package.zip"
    ;;
  --source)
    build_from_source "${2:?directory required}"
    ZIP="$TMP/package.zip"
    ;;
  --unreleased-open-texts)
    TEXTS="${2:?directory required}"
    [ -z "$(git -C "$TEXTS" status --porcelain)" ] || { echo "Uncommitted changes in $TEXTS" >&2; exit 1; }
    RELEASED="$(gh release view --repo "$OPEN_TEXTS_REPO" --json tagName --jq .tagName)"
    REVISION="$(git -C "$TEXTS" describe --tags --always --long)"
    echo "Open texts from $TEXTS: revision $REVISION, bundled under the version of the latest release, $RELEASED"
    build_from_source "$TEXTS" "$RELEASED"
    ZIP="$TMP/package.zip"
    ;;
  --release)
    download_release "${2:?owner/repo required}" "${3:-}"
    ZIP="$TMP/package.zip"
    ;;
  ""|-h|--help)
    sed -n '4,21p' "$0" | sed 's/^# \{0,1\}//'
    exit 0
    ;;
  *)
    ZIP="$1"
    ;;
esac

[ -f "$ZIP" ] || { echo "No such file: $ZIP" >&2; exit 1; }
unzip -l "$ZIP" content.db manifest.json >/dev/null 2>&1 || { echo "Not a compiled text package: $ZIP" >&2; exit 1; }

mkdir -p "$TARGET"
unzip -p "$ZIP" content.db > "$TARGET/$NAME.db"
if [ -n "${REVISION:-}" ]; then
  sqlite3 "$TARGET/$NAME.db" "INSERT OR REPLACE INTO PackInfo(key, value) VALUES ('package.source-revision', '$REVISION')"
fi
# The version token makes installed apps replace their copy when the bundled package changes.
shasum -a 256 "$TARGET/$NAME.db" | cut -d' ' -f1 > "$TARGET/$NAME.version"
# Only a package compiled from a checkout is refreshed by --if-changed.
mkdir -p "$(dirname "$STAMP")"
if [ -n "${OPEN_TEXTS_STAMP:-}" ]; then echo "$OPEN_TEXTS_STAMP" > "$STAMP"; else rm -f "$STAMP"; fi
echo "Bundled package: $(unzip -p "$ZIP" manifest.json)"
