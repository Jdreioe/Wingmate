#!/usr/bin/env bash
# Prints the newest vDD-MM-YYYY tag. Git's version sort would compare the day first.
set -euo pipefail

git tag --list 'v[0-9][0-9]-[0-9][0-9]-[0-9][0-9][0-9][0-9]' \
  | awk -F- '{ print $3 $2 substr($1, 2) " " $0 }' \
  | sort \
  | tail -n 1 \
  | cut -d' ' -f2
