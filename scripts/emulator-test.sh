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
adb shell am instrument -w -e class $pkg.MatchOnDeviceTest $runner | tee results/match.txt
grep -q "OK (1 test)" results/match.txt
adb shell am instrument -w -e class $pkg.PinOnDeviceTest $runner | tee results/pin.txt
grep -q "OK (1 test)" results/pin.txt

# The wizard turned the loud app down and the quiet one up. Both must measure the same whenever Gainiac works,
# and 9 dB apart when it does not. The fixture logs its level in hundredths of a dB.
rms() {
  adb shell am force-stop com.spazcat.gainiac.tone; adb shell am force-stop com.spazcat.gainiac.tone.quiet
  adb logcat -c || true
  adb shell am start -n "$1/com.spazcat.gainiac.tone.ToneActivity" >/dev/null
  sleep 7
  adb logcat -d -s ToneFixture | sed -n 's/.*rms \(-*[0-9]*\) .*/\1/p' | tail -1
}
matched() {
  local loud quiet
  loud=$(rms com.spazcat.gainiac.tone); quiet=$(rms com.spazcat.gainiac.tone.quiet)
  echo "$1: loud $loud, quiet $quiet" | tee -a results/background.txt
  (( loud - quiet < 150 && quiet - loud < 150 ))
}
# Android keeps the service on its books while it waits to restart it, so look for the process too.
serving() { adb shell pidof $pkg >/dev/null && adb shell dumpsys activity services $pkg | grep -q 'isForeground=true'; }
wait_serving() { for _ in $(seq 45); do serving && return 0; sleep 2; done; echo "$1: service did not come back" | tee -a results/background.txt; return 1; }

# Presses the button with exactly this text, whatever its case.
tap() {
  local xy
  for _ in $(seq 10); do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
    adb exec-out cat /sdcard/ui.xml > results/tap.xml || true
    xy=$(grep -oiE "text=\"$1\"[^>]*bounds=\"\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]\"" results/tap.xml | tail -1 | grep -oE '[0-9]+' | tail -4 | xargs || true)
    [[ -n "$xy" ]] && { set -- $xy; adb shell input tap $(( ($1+$3)/2 )) $(( ($2+$4)/2 )); return 0; }
    sleep 2
  done
  echo "no button: $1" | tee -a results/background.txt; return 1
}
adb shell am start -n $pkg/.MainActivity >/dev/null; sleep 3
adb exec-out screencap -p > results/8-keep-running.png || true
tap Allow; sleep 3 # ours, which opens Android's pop-up
adb exec-out screencap -p > results/8-keep-running-prompt.png || true
tap Allow; sleep 2
adb shell dumpsys deviceidle whitelist | grep "$pkg" | tee -a results/background.txt
wait_serving "opening the app"; matched "after opening the app"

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

wait_serving "self-update"; matched "after self-update, never opened"

adb shell input keyevent HOME
for n in 1 2 3; do
  adb shell "kill -9 \$(pidof $pkg)"
  sleep 1; wait_serving "kill $n"; sleep 3
done
matched "after being killed three times, never opened"

boot_id() { timeout 5 adb shell cat /proc/sys/kernel/random/boot_id 2>/dev/null | tr -d '\r' || true; }
old=$(boot_id); adb reboot
for _ in $(seq 60); do new=$(boot_id); [[ -n "$new" && "$new" != "$old" ]] && break; sleep 2; done
for _ in $(seq 90); do [[ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]] && break; sleep 2; done
adb root || true; adb wait-for-device
wait_serving "reboot"; sleep 5; matched "after a reboot, never opened"
adb shell am start -n $pkg/.MainActivity >/dev/null; sleep 4
adb exec-out screencap -p > results/9-after-reboot.png || true

# Browsers make sound in their own way, so check one. The WebView shell uses the same audio code as Chrome.
adb shell am force-stop com.spazcat.gainiac.tone; adb shell am force-stop com.spazcat.gainiac.tone.quiet
adb shell wm size 1280x720; adb shell wm density 160 # a reboot can undo this
web=$(mktemp -d)
python3 - "$web" <<'PY'
import math, struct, sys, wave
with wave.open(sys.argv[1] + "/tone.wav", "w") as w:
    w.setparams((1, 2, 48000, 0, "NONE", ""))
    w.writeframes(b"".join(struct.pack("<h", int(3000 * math.sin(i * 2 * math.pi * 440 / 48000))) for i in range(48000)) * 60) # a minute, because this server cannot loop
open(sys.argv[1] + "/index.html", "w").write(
    "<body style='margin:0'><audio id=a src=tone.wav></audio><button style='width:100vw;height:100vh' onclick='a.play()'>play</button>")
PY
python3 -m http.server 8765 -d "$web" >/dev/null 2>&1 & server=$!
adb reverse tcp:8765 tcp:8765
adb shell am start -a android.intent.action.VIEW -d http://localhost:8765/index.html org.chromium.webview_shell >/dev/null || true
sleep 8; adb shell input tap 640 400; sleep 6
adb exec-out screencap -p > results/web.png || true
for s in audio media.audio_policy media.audio_flinger; do adb shell dumpsys $s > results/web-$s.txt; done
adb shell am start -n $pkg/.MainActivity >/dev/null; sleep 4
adb exec-out screencap -p > results/web-gainiac.png || true
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
adb exec-out cat /sdcard/ui.xml | grep -o 'text="WebView Shell"[^>]*' >/dev/null && echo "browser sound: seen" | tee -a results/background.txt
kill $server

adb shell wm size 360x740
adb shell am start -n $pkg/.MainActivity >/dev/null; sleep 4
adb exec-out screencap -p > results/9-phone.png || true
tap '[?]'; sleep 2
adb exec-out screencap -p > results/9-phone-help.png || true
adb shell dumpsys activity activities | grep -iE 'resumed.*HelpActivity' | tee -a results/background.txt
