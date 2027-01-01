#!/usr/bin/env bash
# Runs the tests on the booted emulator and brings back screenshots and the export.
set -euo pipefail
gradle --no-daemon installDebug installDebugAndroidTest
mkdir -p evidence
# One hung test must not hang the run: each gets 3 minutes, and the log is kept either way.
timeout 1500 adb shell am instrument -w -r -e timeout_msec 180000 \
  dev.glasscut.app.test/androidx.test.runner.AndroidJUnitRunner | tee instrument.log || true
adb logcat -d -t 4000 > evidence/logcat.txt || true
adb pull /sdcard/Android/data/dev.glasscut.app/files evidence || true
cp instrument.log evidence/
grep -q '^OK (' instrument.log
