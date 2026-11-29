#!/usr/bin/env bash
set -e

# ==============================================================================
# mass_update.sh — Lagatron Automated Build, Release & Device Deploy Pipeline
# ==============================================================================
# Usage:
#   ./scripts/mass_update.sh [--commit-msg "message"]
# ==============================================================================

COMMIT_MSG=""
AAB_RELEASE_DIR="/Users/lappy/Github/Medusko Assets /Medusko-AAB-Releases"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --commit-msg|-m)
      COMMIT_MSG="$2"
      shift 2
      ;;
    *)
      shift
      ;;
  esac
done

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "$ROOT_DIR"

echo "=========================================================="
echo "🚀 Lagatron Mass Update Pipeline"
echo "=========================================================="

# 1. Detect Version
ANDROID_VERSION=$(grep 'versionName =' "$ROOT_DIR/app/build.gradle.kts" | head -n1 | sed -E 's/.*"([^"]+)".*/\1/')
CLEAN_VERSION="${ANDROID_VERSION%-Beta}"
echo "ℹ️  Detected Android Version: v$ANDROID_VERSION (Release label: v$CLEAN_VERSION)"

# 2. Build Signed APK & Play Store AAB Artifacts
echo ""
echo "🔨 Building Lagatron Android APK + Play Store AAB (v$ANDROID_VERSION)..."
if [[ -z "${JAVA_HOME:-}" || ! -d "$JAVA_HOME" ]]; then
  if [[ -d "/opt/homebrew/opt/openjdk@21" ]]; then
    export JAVA_HOME="/opt/homebrew/opt/openjdk@21"
  elif [[ -d "/Applications/Android Studio.app/Contents/jbr/Contents/Home" ]]; then
    export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
  fi
fi

./gradlew testDebugUnitTest assembleRelease bundleRelease

APK_SRC="app/build/outputs/apk/release/app-release.apk"
APK_DEST="Lagatron-v${CLEAN_VERSION}.apk"
if [[ -f "$APK_SRC" ]]; then
  cp "$APK_SRC" "$APK_DEST"
  echo "✅ Built $APK_DEST ($(du -h "$APK_DEST" | cut -f1))"
else
  echo "❌ Error: Could not locate $APK_SRC"
  exit 1
fi

AAB_SRC="app/build/outputs/bundle/release/app-release.aab"
AAB_DEST="$AAB_RELEASE_DIR/Lagatron-v${CLEAN_VERSION}-release.aab"
SYMBOLS_SRC="app/build/outputs/native-debug-symbols/release/native-debug-symbols.zip"
SYMBOLS_DEST="$AAB_RELEASE_DIR/Lagatron-v${CLEAN_VERSION}-native-debug-symbols.zip"
if [[ -f "$AAB_SRC" ]]; then
  mkdir -p "$AAB_RELEASE_DIR"
  cp "$AAB_SRC" "$AAB_DEST"
  echo "✅ Archived Play Store AAB to: $AAB_DEST ($(du -h "$AAB_DEST" | cut -f1))"
  if [[ -f "$SYMBOLS_SRC" ]]; then
    cp "$SYMBOLS_SRC" "$SYMBOLS_DEST"
    echo "✅ Archived Native Debug Symbols to: $SYMBOLS_DEST"
  fi
else
  echo "❌ Error: Could not locate $AAB_SRC"
  exit 1
fi

# 3. Git Commit & Push Main
echo ""
echo "📦 Syncing code to GitHub..."
git add .
if ! git diff --cached --quiet; then
  DEFAULT_MSG="Update Lagatron build: v$CLEAN_VERSION"
  MSG="${COMMIT_MSG:-$DEFAULT_MSG}"
  git commit -m "$MSG"
  echo "✅ Committed: $MSG"
fi

CURRENT_BRANCH="$(git branch --show-current)"
git push origin "$CURRENT_BRANCH"
echo "✅ Pushed $CURRENT_BRANCH to origin"

# 4. GitHub Release Tag & APK Artifact Upload
TAG="v${CLEAN_VERSION}"
echo ""
echo "🏷️  Checking Git tag $TAG..."
if ! git rev-parse "$TAG" >/dev/null 2>&1; then
  git tag "$TAG"
  git push origin "$TAG"
  echo "✅ Created and pushed tag $TAG"
fi

echo "🌐 Publishing GitHub Release for $TAG..."
if command -v gh >/dev/null 2>&1; then
  if gh release view "$TAG" >/dev/null 2>&1; then
    echo "ℹ️  Release $TAG exists, uploading latest APK asset..."
    gh release upload "$TAG" "$APK_DEST" --clobber
  else
    gh release create "$TAG" "$APK_DEST" \
      --title "Lagatron v$CLEAN_VERSION (Android & macOS)" \
      --notes "Release v$CLEAN_VERSION - see CHANGELOG.md for detailed highlights."
  fi
  echo "✅ Published GitHub Release: https://github.com/medusko/Lagatron/releases/tag/$TAG"
else
  echo "⚠️  'gh' CLI not found; skipping GitHub Release creation."
fi

# 5. Push App to Device (Wireless/USB ADB)
echo ""
echo "📱 Attempting to push app to test device via ADB..."

if ! adb devices | grep -E '\bdevice\b' >/dev/null 2>&1; then
  echo "🔍 Looking up Wireless ADB devices via mDNS..."
  WIFI_SERVICE=$(adb mdns services 2>/dev/null | grep '_adb-tls-connect._tcp' | head -n1 || true)
  if [[ -n "$WIFI_SERVICE" ]]; then
    WIFI_HOST_PORT=$(echo "$WIFI_SERVICE" | awk '{print $3}')
    echo "📡 Found Wireless Debugging service at $WIFI_HOST_PORT, attempting connection..."
    adb connect "$WIFI_HOST_PORT" || true
  fi
fi

TARGET_DEV=$(adb devices | grep -E '\bdevice\b' | grep -v '_tcp' | head -n1 | awk '{print $1}')
if [[ -z "$TARGET_DEV" ]]; then
  TARGET_DEV=$(adb devices | grep -E '\bdevice\b' | head -n1 | awk '{print $1}')
fi

if [[ -n "$TARGET_DEV" ]]; then
  echo "📲 Installing $APK_DEST to device $TARGET_DEV..."
  adb -s "$TARGET_DEV" install -r "$APK_DEST"
  echo "✅ Successfully installed on $TARGET_DEV!"
else
  echo "⚠️  No ADB device attached. Run: adb install -r $APK_DEST"
fi

echo ""
echo "=========================================================="
echo "🎉 Lagatron Mass Update Complete!"
echo "=========================================================="
