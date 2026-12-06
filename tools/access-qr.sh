#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
# SPDX-License-Identifier: GPL-3.0-or-later
# Makes the QR code of a personal access code to a private text repository (docs/TEXT_REPOSITORY.md).
#
# Usage:
#   tools/access-qr.sh <owner>/<repository> <name> [--days <days>] [--out <image.png>]
#
# 1. Opens the GitHub page of a new fine-grained personal access token, filled in: the name, the owner
#    of the repository, the expiration (--days, 365 by default) and the permission Contents: read-only.
#    Sign in there to the account the codes are made on (the owner of a personal repository, or a
#    member of the organization that owns it: a fine-grained token cannot reach the repository of
#    another user), choose "Only select repositories" and the
#    repository, and press "Generate token". GitHub creates tokens only there, not through its API.
# 2. Asks for the token (paste it; it is not shown), checks that it can read the repository, and
#    writes the QR code (access-qr-<name>.png by default). The token is not printed, not stored and
#    not passed on a command line.
# Give the image only to that person and do not commit it.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TOOL="$ROOT/tools/content-tool/build/install/content-tool/bin/content-tool"

usage() { sed -n '5,7p' "$0" | sed 's/^# \{0,1\}//' >&2; exit 2; }

[ $# -ge 2 ] || usage
REPO="$1"; NAME="$2"; shift 2
DAYS=365; OUT=""
while [ $# -gt 0 ]; do
  case "$1" in
    --days) DAYS="${2:?}"; shift 2 ;;
    --out) OUT="${2:?}"; shift 2 ;;
    *) usage ;;
  esac
done
[[ "$REPO" =~ ^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$ ]] || { echo "Not a repository: $REPO (expected owner/repository)" >&2; exit 2; }
[[ "$DAYS" =~ ^[0-9]+$ ]] && [ "$DAYS" -ge 1 ] && [ "$DAYS" -le 366 ] || { echo "--days: 1 to 366" >&2; exit 2; }
OWNER="${REPO%%/*}"
SLUG="$(python3 -c 'import re, sys, unicodedata
s = unicodedata.normalize("NFKD", sys.argv[1].replace("ł", "l").replace("Ł", "L"))
print(re.sub(r"[^a-z0-9]+", "-", s.encode("ascii", "ignore").decode().lower()).strip("-"))' "$NAME")"
OUT="${OUT:-access-qr-${SLUG:-code}.png}"

urlencode() { python3 -c 'import sys, urllib.parse; print(urllib.parse.quote(sys.argv[1], safe=""))' "$1"; }
TOKEN_NAME="$(printf '%s' "${REPO#*/} - $NAME" | cut -c1-40)"
DESCRIPTION="Read-only access code of $NAME to the text repository $REPO (Liturgia Horarum app)."
URL="https://github.com/settings/personal-access-tokens/new?name=$(urlencode "$TOKEN_NAME")&description=$(urlencode "$DESCRIPTION")&target_name=$(urlencode "$OWNER")&expires_in=$DAYS&contents=read"

if [ ! -x "$TOOL" ]; then
  echo "Building content-tool…"
  (cd "$ROOT" && ./gradlew -q :content-tool:installDist)
fi

cat <<EOF
On the GitHub page that opens now:
  - sign in to the account the access codes are made on: the owner of $REPO, or (for a repository of
    an organization) a member of the organization with read access to it;
  - check: token name "$TOKEN_NAME", resource owner $OWNER, expiration in $DAYS days;
  - Repository access: "Only select repositories" → $REPO;
  - Permissions: Contents → Read-only (and nothing else);
  - press "Generate token" and copy the token.
If the page does not open: $URL

EOF
if command -v open >/dev/null 2>&1; then open "$URL"
elif command -v xdg-open >/dev/null 2>&1; then xdg-open "$URL" >/dev/null 2>&1 || true
fi

read -rsp "Paste the token (it is not shown) and press Enter: " TOKEN
echo
TOKEN="$(printf '%s' "$TOKEN" | tr -d '[:space:]')"
[[ "$TOKEN" =~ ^(github_pat_|ghp_)[A-Za-z0-9_]+$ ]] || { echo "That does not look like a GitHub token." >&2; exit 1; }

# The token goes to curl through the standard input, not the command line.
api() {
  printf 'Authorization: Bearer %s\n' "$TOKEN" |
    curl -sS -o /dev/null -w '%{http_code}' -H @- -H 'Accept: application/vnd.github+json' "https://api.github.com/$1"
}
STATUS="$(api "repos/$REPO")"
case "$STATUS" in
  200) ;;
  401) echo "GitHub refused the token (401): wrong or expired." >&2; exit 1 ;;
  404) echo "The token cannot see $REPO (404): choose the repository under \"Only select repositories\"." >&2; exit 1 ;;
  *) echo "Unexpected answer of GitHub: $STATUS" >&2; exit 1 ;;
esac
if [ "$(api "repos/$REPO/releases/latest")" != 200 ]; then
  echo "Note: $REPO has no release yet; the app will compile its sources on the phone."
fi

printf 'liturgiahorarum://source?repo=%s&token=%s\n' "$REPO" "$TOKEN" | "$TOOL" qr - "$OUT"
unset TOKEN
echo "QR code: $OUT"
echo "Give it only to $NAME (in the app: Settings → Text source → Scan QR code), and do not commit it."
echo "To revoke the access, delete the token \"$TOKEN_NAME\" on GitHub (Settings → Developer settings → Personal access tokens)."
