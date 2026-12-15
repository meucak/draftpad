#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
GRADLE_FILE="$ROOT_DIR/app/build.gradle.kts"
APK_OUT="$ROOT_DIR/app/build/outputs/apk/release/app-release.apk"
APK_LOCAL="/home/toshi/apps/apk/draftpad.apk"
DRIVE_DIR="gdrive:apps/draftpad"
APK_URL="https://drive.usercontent.google.com/download?id=1uBDBxfbaTZWiBx9fa7rls13ggIA7kK2Z&export=download&confirm=t"

cd "$ROOT_DIR"

VERSION_CODE="$(grep -E '^\s*versionCode\s*=' "$GRADLE_FILE" | head -n1 | sed -E 's/[^0-9]*([0-9]+).*/\1/')"
VERSION_NAME="$(grep -E '^\s*versionName\s*=' "$GRADLE_FILE" | head -n1 | sed -E 's/.*"([^"]+)".*/\1/')"
NOTES="${1:-DraftPad v${VERSION_NAME} (${VERSION_CODE})}"

echo "Building DraftPad v${VERSION_NAME} (versionCode=${VERSION_CODE})..."
./gradlew testDebugUnitTest assembleRelease

mkdir -p "$(dirname "$APK_LOCAL")"
cp -f "$APK_OUT" "$APK_LOCAL"

MANIFEST_TMP="$(mktemp /tmp/draftpad_version.XXXXXX.json)"
trap 'rm -f "$MANIFEST_TMP"' EXIT

cat > "$MANIFEST_TMP" <<EOF
{
  "versionCode": ${VERSION_CODE},
  "versionName": "${VERSION_NAME}",
  "apkUrl": "${APK_URL}",
  "notes": "${NOTES}"
}
EOF

echo "Uploading draftpad.apk, version.json, and README.md to ${DRIVE_DIR}..."
rclone copyto "$APK_LOCAL" "${DRIVE_DIR}/draftpad.apk"
rclone copyto "$MANIFEST_TMP" "${DRIVE_DIR}/version.json"
rclone copyto "$ROOT_DIR/README.md" "${DRIVE_DIR}/README.md"

echo "Published DraftPad v${VERSION_NAME} (${VERSION_CODE}) to Google Drive."
