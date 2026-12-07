#!/usr/bin/env bash
# Build tools that are not on Maven Central:
#  - android.jar (API 36). Preferred source: the official Android SDK ("platforms;android-36", installed with
#    sdkmanager after accepting the Android SDK License Agreement), found through $ANDROID_HOME / $ANDROID_SDK_ROOT.
#    Fallback (development only, when the SDK host is unreachable): the Sable/android-platforms git mirror.
#    Release builds should use the official SDK (see LICENCAS_E_CREDITOS.txt, Android SDK).
#  - r8lib.jar (D8/R8, BSD-3-Clause) from Google's official R8 release bucket.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
mkdir -p "$ROOT/third_party/android-36" "$ROOT/third_party/r8"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -n "$SDK" ] && [ -f "$SDK/platforms/android-36/android.jar" ]; then
  cp "$SDK/platforms/android-36/android.jar" "$ROOT/third_party/android-36/android.jar"
  echo "android.jar: official Android SDK ($SDK/platforms/android-36)" > "$ROOT/third_party/android-36/SOURCE"
elif [ ! -f "$ROOT/third_party/android-36/android.jar" ]; then
  echo "AVISO: Android SDK oficial não encontrado; usando o espelho Sable/android-platforms (apenas desenvolvimento)." >&2
  TMP="$(mktemp -d)"
  git clone --depth 1 --filter=blob:none --no-checkout https://github.com/Sable/android-platforms "$TMP/ap"
  (cd "$TMP/ap" && git checkout HEAD -- android-36/android.jar)
  cp "$TMP/ap/android-36/android.jar" "$ROOT/third_party/android-36/android.jar"
  echo "android.jar: Sable/android-platforms mirror (development only)" > "$ROOT/third_party/android-36/SOURCE"
  rm -rf "$TMP"
fi
if [ ! -f "$ROOT/third_party/r8/r8lib.jar" ]; then
  curl -fL -o "$ROOT/third_party/r8/r8lib.jar" https://storage.googleapis.com/r8-releases/raw/8.11.18/r8lib.jar
fi
echo "OK ($(cat "$ROOT/third_party/android-36/SOURCE" 2>/dev/null || echo 'android.jar presente'))"
