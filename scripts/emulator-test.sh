#!/usr/bin/env bash
# Runs the on-device tests. Needs a booted emulator and the APKs that emulator-test.yml builds.
set -euo pipefail
pkg=com.spazcat.gainiac
runner=$pkg.test/androidx.test.runner.AndroidJUnitRunner
files=/sdcard/Android/data/$pkg/files
mkdir -p results
adb root || true; adb wait-for-device
collect() { adb pull "$files/results/." results/ || true; adb logcat -d > results/logcat.txt || true; }
trap collect EXIT

# Size and shape of the head unit: 1280x720 landscape.
adb shell wm size 1280x720; adb shell wm density 160
adb install -r app/build/outputs/apk/release/app-release.apk
adb install -r app/build/outputs/apk/androidTest/release/app-release-androidTest.apk
for f in loud quiet; do adb install -r tonefixture/build/outputs/apk/$f/debug/tonefixture-$f-debug.apk; done
adb shell pm grant $pkg android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb shell media volume --stream 3 --set 15 || true

adb shell am instrument -w -e class $pkg.GainOnDeviceTest $runner | tee results/gain.txt
grep -q "OK (1 test)" results/gain.txt

adb shell pm grant $pkg android.permission.RECORD_AUDIO
adb shell am instrument -w -e class $pkg.CalibrationOnDeviceTest $runner | tee results/calibration.txt
grep -q "OK (1 test)" results/calibration.txt

echo "Self-update: version code 1 to 2"
adb shell appops set $pkg REQUEST_INSTALL_PACKAGES allow
adb push out/newer.apk /data/local/tmp/newer.apk
adb shell chmod 644 /data/local/tmp/newer.apk
adb shell am instrument -w -e class $pkg.SelfUpdateTest $runner > results/update.txt &
sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
version() { adb shell dumpsys package $pkg | sed -n 's/.*versionCode=\([0-9]*\).*/\1/p' | head -1; }
for i in $(seq 25); do
  sleep 2
  [[ "$(version)" == 2 ]] && break
  if (( sdk < 31 && i % 3 == 0 )); then
    # Android 10 and 11 always ask. Press the button the way a person would.
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
    adb exec-out cat /sdcard/ui.xml > results/install-screen.xml || true
    xy=$(grep -oiE 'text="(install|update)"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' results/install-screen.xml | tail -1 | grep -oE '[0-9]+' | tail -4 | xargs || true)
    [[ -n "$xy" ]] && { set -- $xy; adb shell input tap $(( ($1+$3)/2 )) $(( ($2+$4)/2 )); }
  fi
done
echo "Installed version code: $(version)" | tee results/update-result.txt
[[ "$(version)" == 2 ]]
adb shell dumpsys package $pkg | grep 'android.permission.DUMP: granted=true' | tee -a results/update-result.txt
