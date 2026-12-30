#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
# SPDX-License-Identifier: GPL-3.0-or-later
# Moves every branch one step on when the beta becomes the public version.
#
# Usage:
#   scripts/promote.sh [--next VERSION]         checks everything and shows what would happen
#   scripts/promote.sh [--next VERSION] --push  does it, on GitHub and in this checkout
#     VERSION  the new version of develop; default: the next Y (1.3 -> 1.4)
#
# main    <- beta     (the build that the testers checked is the public version)
# beta    <- develop  (a new beta cycle starts, only bug fixes from now on)
# develop <- the next version, build 1
# The GitHub release of the beta changes from pre-release to latest.
# Run it when the version of beta is public in the stores.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

fail() { echo "Stopped, nothing was changed: $*" >&2; exit 1; }

PUSH=false
NEXT=""
while [ $# -gt 0 ]; do
  case "$1" in
    -h|--help) sed -n '4,15p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    --push) PUSH=true; shift ;;
    --next) [ $# -ge 2 ] || fail "--next needs a version"; NEXT="$2"; shift 2 ;;
    *) fail "unknown argument $1 (see --help)" ;;
  esac
done

GRADLE_FILE="app/build.gradle"
PBXPROJ="iosApp/iosApp.xcodeproj/project.pbxproj"
name_of() { git show "$1:$GRADLE_FILE" | sed -n 's/^ *versionName "\(.*\)"/\1/p'; }
code_of() { git show "$1:$GRADLE_FILE" | sed -n 's/^ *versionCode \([0-9]*\)/\1/p'; }

git fetch --quiet --tags origin
MAIN="$(git rev-parse origin/main)"
BETA="$(git rev-parse origin/beta)"
DEVELOP="$(git rev-parse origin/develop)"

# Local branches: nothing that GitHub does not have.
for branch in main beta develop; do
  if git show-ref --verify --quiet "refs/heads/$branch"; then
    git merge-base --is-ancestor "refs/heads/$branch" "origin/$branch" ||
      fail "the local $branch has commits that are not on GitHub; push them first"
  fi
done

# Every fix was merged upward, so both promotions are fast-forwards.
git merge-base --is-ancestor "$MAIN" "$BETA" || fail "main has commits that are not in beta; merge main into beta first"
git merge-base --is-ancestor "$BETA" "$DEVELOP" || fail "beta has commits that are not in develop; merge beta into develop first"
[ "$MAIN" != "$BETA" ] || fail "main and beta are the same commit; there is no beta to make public"
[ "$(code_of "$BETA")" -gt "$(code_of "$MAIN")" ] || fail "the build number of beta is not higher than that of main"
[ $(($(code_of "$DEVELOP") / 10000)) -gt $(($(code_of "$BETA") / 10000)) ] ||
  fail "develop ($(name_of "$DEVELOP")) needs a higher X.Y than beta ($(name_of "$BETA"))"

# The public version is exactly a released beta.
TAG="$(git tag --points-at "$BETA" --list 'v20*' --sort=version:refname | tail -1)"
[ -n "$TAG" ] || fail "the last commit of beta has no release tag; the public version must be a build that the testers had"
PRERELEASE="$(gh release view "$TAG" --json isPrerelease,isDraft -q 'if .isDraft then "draft" else .isPrerelease end')" ||
  fail "there is no GitHub release $TAG"
[ "$PRERELEASE" != "draft" ] || fail "the GitHub release $TAG is a draft"

if [ -z "$NEXT" ]; then
  DEVELOP_NAME="$(name_of "$DEVELOP")"
  X="${DEVELOP_NAME%%.*}"
  REST="${DEVELOP_NAME#*.}"
  NEXT="$X.$((${REST%%.*} + 1))"
fi
[[ "$NEXT" =~ ^[1-9][0-9]*\.[0-9]+$ ]] || fail "not a version for develop: $NEXT (X.Y)"

# The version commit is made in a temporary worktree: the checkout stays untouched until GitHub has everything.
TEMP="$(mktemp -d)"
trap 'git worktree remove --force "$TEMP/develop" 2>/dev/null || true; rm -rf "$TEMP"' EXIT
git worktree add --quiet --detach "$TEMP/develop" "$DEVELOP"
"$TEMP/develop/scripts/set-version.sh" "$NEXT" >/dev/null || fail "set-version.sh refused $NEXT"
NEXT_CODE="$(sed -n 's/^ *versionCode \([0-9]*\)/\1/p' "$TEMP/develop/$GRADLE_FILE")"
[ $((NEXT_CODE / 10000)) -gt $(($(code_of "$DEVELOP") / 10000)) ] ||
  fail "$NEXT needs a higher X.Y than the new beta, $(name_of "$DEVELOP")"

TITLE="Liturgia Horarum $(name_of "$BETA") ($(code_of "$BETA"))"
echo "main     $(name_of "$MAIN") ($(code_of "$MAIN")) -> $(name_of "$BETA") ($(code_of "$BETA")), $TAG"
echo "beta     $(name_of "$BETA") ($(code_of "$BETA")) -> $(name_of "$DEVELOP") ($(code_of "$DEVELOP")), $(git rev-list --count "$BETA..$DEVELOP") new commits"
echo "develop  $(name_of "$DEVELOP") ($(code_of "$DEVELOP")) -> $NEXT ($NEXT_CODE)"
echo "release  $TAG -> latest, \"$TITLE\""

if ! $PUSH; then
  echo "Nothing was changed. To do it: scripts/promote.sh --next $NEXT --push"
  exit 0
fi

git -C "$TEMP/develop" commit --quiet -m "Version $NEXT ($NEXT_CODE)" -- "$GRADLE_FILE" "$PBXPROJ"
NEW_DEVELOP="$(git -C "$TEMP/develop" rev-parse HEAD)"
# All three or none; GitHub refuses it when a branch has moved in the meantime.
git push --quiet --atomic origin "$BETA:refs/heads/main" "$DEVELOP:refs/heads/beta" "$NEW_DEVELOP:refs/heads/develop" ||
  fail "GitHub refused the push"
echo "Pushed: main, beta, develop."

STATUS=0
gh release edit "$TAG" --prerelease=false --latest --title "$TITLE" >/dev/null || {
  echo "The release was not changed. Run: gh release edit $TAG --prerelease=false --latest --title \"$TITLE\"" >&2
  STATUS=1
}

git fetch --quiet origin
CURRENT="$(git symbolic-ref --quiet --short HEAD || true)"
for branch in main beta develop; do
  if [ "$branch" = "$CURRENT" ]; then
    git merge --quiet --ff-only "origin/$branch"
  else
    git fetch --quiet . "refs/remotes/origin/$branch:refs/heads/$branch"
  fi || {
    echo "The local $branch was not moved; run: git switch $branch && git merge --ff-only origin/$branch" >&2
    STATUS=1
  }
done
[ "$STATUS" -ne 0 ] || echo "Done."
exit "$STATUS"
