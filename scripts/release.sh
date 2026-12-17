#!/usr/bin/env bash
# Build the debug APK and publish it as a GitHub release of ishay320/summery.
# The app updates itself from the latest release: tag `build-<versionCode>`, one .apk asset.
# Usage: GITHUB_TOKEN=... scripts/release.sh "release notes"
# Needs: JAVA_HOME (JDK 17); a fine-grained token with Contents: read and write on the repo.
set -euo pipefail
cd "$(dirname "$0")/.."
REPO=ishay320/summery
: "${GITHUB_TOKEN:?set GITHUB_TOKEN (Contents: read and write on $REPO)}"

code=$(sed -nE 's/^[[:space:]]*versionCode[[:space:]]*=[[:space:]]*([0-9]+).*/\1/p' app/build.gradle.kts | head -1)
name=$(sed -nE 's/^[[:space:]]*versionName[[:space:]]*=[[:space:]]*"([^"]+)".*/\1/p' app/build.gradle.kts | head -1)
[ -n "$code" ] && [ -n "$name" ] || { echo "cannot read versionCode/versionName" >&2; exit 1; }
[[ "$name" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "versionName must be num.num.num, got '$name'" >&2; exit 1; }
tag="build-$code"
api=https://api.github.com/repos/$REPO
auth=(-H "Authorization: Bearer $GITHUB_TOKEN" -H "Accept: application/vnd.github+json")

if curl -fsS "${auth[@]}" "$api/releases/tags/$tag" >/dev/null 2>&1; then
  echo "release $tag already exists: bump versionCode in app/build.gradle.kts" >&2; exit 1
fi

./gradlew :app:assembleDebug
apk=app/build/outputs/apk/debug/app-debug.apk

body=$(jq -n --arg t "$tag" --arg n "$name" --arg b "${1:-}" \
  '{tag_name:$t, name:$n, body:$b, target_commitish:"master"}')
rel=$(curl -fsS -X POST "${auth[@]}" "$api/releases" -d "$body")
upload=$(jq -r '.upload_url' <<<"$rel" | sed 's/{.*//')
curl -fsS -X POST "${auth[@]}" -H "Content-Type: application/vnd.android.package-archive" \
  --data-binary @"$apk" "$upload?name=summery-$code.apk" | jq -r '.browser_download_url'
echo "published $tag"
