#!/usr/bin/env bash
# Runs the tests on the booted emulator and brings back screenshots and the export.
set -euo pipefail
mkdir -p evidence
gradle --no-daemon installDebug installDebugAndroidTest 2>&1 | tee evidence/gradle.log
# One hung test must not hang the run: each gets 3 minutes, and the log is kept either way.
adb logcat -G 16M || true
timeout 1500 adb shell am instrument -w -r -e timeout_msec 180000 \
  -e class dev.glasscut.app.EditorTest#voiceAndSpeedCurve,dev.glasscut.app.EditorTest#photoLayerMaskChromaOpacityAndTime,dev.glasscut.app.EditorTest#videoLayerStickerAndKeyframes \
  dev.glasscut.app.test/androidx.test.runner.AndroidJUnitRunner | tee instrument.log || true
adb logcat -d -t 40000 > evidence/logcat.txt || true
adb pull /sdcard/Android/data/dev.glasscut.app/files evidence || true
cp instrument.log evidence/
grep -q '^OK (' instrument.log
