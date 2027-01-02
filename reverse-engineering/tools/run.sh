set -x
mkdir -p apks evidence
adb shell settings put global hide_error_dialogs 1
adb shell settings put secure immersive_mode_confirmations confirmed
sleep 45
get() { curl -sSL -o "apks/$1.apk" "$2"; ls -l "apks/$1.apk"; }
# get librecuts https://github.com/tharunbirla/LibreCuts/releases/download/v1.0-beta7/LibreCuts-x86_64.apk
# get open-video-editor https://github.com/devhyper/open-video-editor/releases/download/v1.1.3/app-release.apk
get clearcut https://github.com/SysAdminDoc/ClearCut/releases/download/v3.82.0/ClearCut-v3.82.0-x86_64.apk
ffmpeg -loglevel error -f lavfi -i testsrc2=size=720x1280:rate=30:duration=8 -f lavfi -i sine=frequency=440:duration=8 -shortest -pix_fmt yuv420p sample.mp4
adb shell mkdir -p /sdcard/Movies
adb push sample.mp4 /sdcard/Movies/sample.mp4
adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Movies/sample.mp4
for a in apks/*.apk; do
  name=$(basename $a .apk)
  before=$(adb shell pm list packages -3 | sort)
  adb install -r -g "$a" || { echo "install failed $name" >> evidence/failed.txt; continue; }
  pkg=$(comm -13 <(echo "$before") <(adb shell pm list packages -3 | sort) | head -1 | sed 's/package://' | tr -d '\r')
  adb logcat -c
  timeout 900 python3 reverse-engineering/tools/effects.py "$pkg" "evidence/$name" || echo "explore failed $name" >> evidence/failed.txt
  adb uninstall "$pkg"
done
