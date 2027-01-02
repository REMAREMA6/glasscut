#!/usr/bin/env bash
# Runs the tests on the booted emulator and brings back screenshots and the export.
set -euo pipefail
mkdir -p evidence
gradle --no-daemon installDebug installDebugAndroidTest 2>&1 | tee evidence/gradle.log
# One hung test must not hang the run: each gets 3 minutes, and the log is kept either way.
adb logcat -G 16M || true
timeout 2700 adb shell am instrument -w -r -e timeout_msec 180000 -e numShards 2 -e shardIndex "${SHARD:-0}" $([ -f scripts/only.txt ] && echo "-e class $(cat scripts/only.txt)") \
  dev.glasscut.app.test/androidx.test.runner.AndroidJUnitRunner | tee instrument.log || true
adb logcat -d -t 40000 > evidence/logcat.txt || true
adb pull /sdcard/Android/data/dev.glasscut.app/files evidence || true
cp instrument.log evidence/
if ! grep -q '^OK (' instrument.log; then
  # The failures as one annotation, readable without downloading the log.
  python3 - <<'PY'
import re
log = open("instrument.log", errors="replace").read()
seen, out = set(), []
test = ""
for line in log.splitlines():
    if line.startswith("INSTRUMENTATION_STATUS: test="):
        test = line.split("=", 1)[1]
    if line.startswith("INSTRUMENTATION_STATUS: stack="):
        if test not in seen:
            seen.add(test)
            out.append(test + ": " + line.split("=", 1)[1][:260])
tail = [l for l in log.splitlines() if l.startswith(("Tests run", "OK", "FAILURES", "INSTRUMENTATION_RESULT"))]
print("::error::" + "%0A".join(out[:40] + tail[-4:]))
PY
  exit 1
fi
