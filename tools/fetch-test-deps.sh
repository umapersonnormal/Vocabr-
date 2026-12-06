#!/usr/bin/env bash
# Fetches the Apache-2.0 sources of androidx.test:monitor (needed by Robolectric UI tests; Google Maven is not reachable).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
if [ ! -d "$ROOT/third_party/android-test-src/runner/monitor/java" ]; then
  git clone --depth 1 --filter=blob:none --sparse https://github.com/android/android-test "$ROOT/third_party/android-test-src"
  (cd "$ROOT/third_party/android-test-src" && git sparse-checkout set runner/monitor)
fi
echo OK
