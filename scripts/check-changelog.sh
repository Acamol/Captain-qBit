#!/usr/bin/env bash
# Validate the fastlane "What's New" changelog exactly the way release.yml does,
# so a too-long or missing changelog is caught before tagging (not by failing CI).
#
# Usage:
#   scripts/check-changelog.sh            # uses versionCode from app/build.gradle.kts
#   scripts/check-changelog.sh 8          # checks a specific versionCode
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$repo_root"

max_chars=500

if [ "$#" -ge 1 ]; then
  version_code="$1"
else
  # Same extraction release.yml uses.
  version_code="$(grep -oE 'versionCode[[:space:]]*=[[:space:]]*[0-9]+' app/build.gradle.kts | grep -oE '[0-9]+' | head -1)"
fi

if [ -z "${version_code:-}" ]; then
  echo "ERROR: could not determine versionCode (pass one as an argument)." >&2
  exit 1
fi

changelog="fastlane/metadata/android/en-US/changelogs/${version_code}.txt"

if [ ! -f "$changelog" ]; then
  echo "FAIL: $changelog not found for versionCode $version_code — release.yml would abort." >&2
  exit 1
fi

# wc -m counts characters (multibyte-aware) — identical to the release.yml gate.
char_count="$(wc -m < "$changelog" | tr -d '[:space:]')"

if [ "$char_count" -gt "$max_chars" ]; then
  echo "FAIL: $changelog is ${char_count} chars; F-Droid truncates at ${max_chars}. Trim it." >&2
  exit 1
fi

echo "OK: $changelog — ${char_count}/${max_chars} chars (versionCode ${version_code})."

# Informational: whether a full in-app override exists (fed to the in-app dialog).
full="whatsnew/${version_code}.txt"
if [ -f "$full" ]; then
  echo "     in-app override present: $full ($(wc -m < "$full" | tr -d '[:space:]') chars, no limit)."
else
  echo "     no whatsnew/${version_code}.txt — in-app dialog falls back to the fastlane summary above."
fi
