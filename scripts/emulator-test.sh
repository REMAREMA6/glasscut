#!/usr/bin/env bash
# Runs the tests on the booted emulator and brings back screenshots and the export.
set -euo pipefail
gradle --no-daemon installDebug installDebugAndroidTest
adb shell am instrument -w dev.glasscut.app.test/androidx.test.runner.AndroidJUnitRunner | tee instrument.log
mkdir -p evidence
adb pull /sdcard/Android/data/dev.glasscut.app/files evidence || true
cp instrument.log evidence/
adb logcat -d -s Drag > evidence/drag.log || true
grep -q '^OK (' instrument.log
