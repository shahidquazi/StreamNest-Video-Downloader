#!/usr/bin/env bash
set -euo pipefail
mkdir -p ci/device-qa/screenshots
collect() {
  # Always attempt to collect screenshots, even if an assertion failed.
  adb pull /sdcard/Android/data/app.streamnest/files/qa-screenshots/     ci/device-qa/screenshots/ >/dev/null 2>&1 || true
  adb logcat -d -t 3000 > ci/device-qa/last-logcat.txt 2>/dev/null || true
}
trap collect EXIT
./gradlew --no-daemon :app:connectedDebugAndroidTest
