#!/usr/bin/env bash
# Turns a release name (vDD-MM-YYYY) into the version numbers the stores need.
#
# Usage: release_version.sh v23-12-2026
#   RELEASE_NAME=v23-12-2026     tags, release notes folder, Android version name
#   APPLE_VERSION=2026.12.23     CFBundleShortVersionString: numbers and dots only, and
#                                every release must be higher than the last, so year first
#   ANDROID_VERSION_CODE=1020261223
#                                1,000,000,000 + YYYYMMDD, above every code from the
#                                earlier X.Y.Z releases (1.12.0 was 1,001,012,000)
#
# Works with the bash 3.2 that ships with macOS, because Xcode Cloud runs it too.
set -euo pipefail

release_name="${1:-}"
if ! [[ "$release_name" =~ ^v([0-9]{2})-([0-9]{2})-([0-9]{4})$ ]]; then
  echo "error: Expected a release name such as v23-12-2026 (vDD-MM-YYYY), got: '$release_name'" >&2
  exit 1
fi
day=$((10#${BASH_REMATCH[1]}))
month=$((10#${BASH_REMATCH[2]}))
year=$((10#${BASH_REMATCH[3]}))

case "$month" in
  1|3|5|7|8|10|12) days_in_month=31 ;;
  4|6|9|11) days_in_month=30 ;;
  2)
    days_in_month=28
    if (( (year % 4 == 0 && year % 100 != 0) || year % 400 == 0 )); then days_in_month=29; fi
    ;;
  *) days_in_month=0 ;;
esac
if (( year < 2026 || year > 2099 || day < 1 || day > days_in_month )); then
  echo "error: '$release_name' is not a real date (vDD-MM-YYYY)" >&2
  exit 1
fi

echo "RELEASE_NAME=$release_name"
echo "APPLE_VERSION=$year.$month.$day"
echo "ANDROID_VERSION_CODE=$((1000000000 + year * 10000 + month * 100 + day))"
