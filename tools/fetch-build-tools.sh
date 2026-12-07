#!/usr/bin/env bash
# Downloads the build tools that are not on Maven Central:
#  - android.jar (API 36) from the Sable/android-platforms git mirror (sparse checkout)
#  - r8lib.jar (D8/R8) from Google's official R8 release bucket
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
mkdir -p "$ROOT/third_party/android-36" "$ROOT/third_party/r8"
if [ ! -f "$ROOT/third_party/android-36/android.jar" ]; then
  TMP="$(mktemp -d)"
  git clone --depth 1 --filter=blob:none --no-checkout https://github.com/Sable/android-platforms "$TMP/ap"
  (cd "$TMP/ap" && git checkout HEAD -- android-36/android.jar)
  cp "$TMP/ap/android-36/android.jar" "$ROOT/third_party/android-36/android.jar"
  rm -rf "$TMP"
fi
if [ ! -f "$ROOT/third_party/r8/r8lib.jar" ]; then
  curl -fL -o "$ROOT/third_party/r8/r8lib.jar" https://storage.googleapis.com/r8-releases/raw/8.11.18/r8lib.jar
fi
echo "OK"
