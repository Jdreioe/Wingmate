#!/usr/bin/env bash
set -euo pipefail

SCRIPTS="$(cd "$(dirname "$0")" && pwd)"
TMP_REPO="$(mktemp -d)"
trap 'rm -rf "$TMP_REPO"' EXIT

fail() { echo "FAIL: $1" >&2; exit 1; }

expect() {
  local actual
  actual="$("$SCRIPTS/release_version.sh" "$1" | tr '\n' ' ')"
  [ "$actual" = "RELEASE_NAME=$1 APPLE_VERSION=$2 ANDROID_VERSION_CODE=$3 " ] || fail "$1 gave: $actual"
}

echo "Test 1: Dates become store versions"
expect v23-12-2026 2026.12.23 1020261223
expect v08-09-2027 2027.9.8 1020270908
expect v29-02-2028 2028.2.29 1020280229

echo "Test 2: Invalid names are rejected"
for bad in "" 23-12-2026 v1.12.0 v2026-12-23 v3-1-2027 v31-04-2027 v29-02-2027 v00-01-2027 v01-13-2027 v23-12-2026-1; do
  if "$SCRIPTS/release_version.sh" "$bad" >/dev/null 2>&1; then fail "'$bad' was accepted"; fi
done

echo "Test 3: The newest tag is chosen by date, not by day"
git -C "$TMP_REPO" init -q
git -C "$TMP_REPO" -c user.name=test -c user.email=test@example.invalid -c commit.gpgsign=false \
  commit -q --allow-empty -m test
for tag in v1.12.0 v28-12-2026 v15-01-2027 v31-08-2026 production-v28-02-2027 staging/v01-03-2027; do
  git -C "$TMP_REPO" -c tag.gpgsign=false tag "$tag"
done
latest="$(cd "$TMP_REPO" && "$SCRIPTS/latest_release_tag.sh")"
[ "$latest" = "v15-01-2027" ] || fail "latest tag was '$latest'"

echo "All release version tests passed."
