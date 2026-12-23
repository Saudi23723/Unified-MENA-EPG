#!/bin/bash
# Installs the app and its checks on the running emulator, runs them (all, or the one named), and brings back the screenshots.
# A run that hangs is cut off, and what every thread was doing is written to the log.
P=com.saudi.privatevault; T=$P.PensOnDeviceTest${1:+#$1}
mkdir -p check-out
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
timeout 480 adb shell am instrument -w -e class "$T" $P.test/androidx.test.runner.AndroidJUnitRunner | tee check-out/result.txt
if [ "${PIPESTATUS[0]}" = 124 ]; then
  echo "HUNG: $T"
  timeout 20 adb exec-out screencap -p > check-out/hung.png
  timeout 20 adb root; sleep 3; timeout 20 adb shell "kill -3 \$(pidof $P)"; sleep 5
  timeout 20 adb shell 'cat $(ls -t /data/anr/* | head -1)' > check-out/threads.txt
  grep -A45 -E '^"(main|Instr[^"]*|RenderThread)"' check-out/threads.txt | cut -c1-200 | sed 's/^/HUNG /'
fi
timeout 60 adb logcat -d -v time '*:W' > check-out/logcat.txt
grep -E "AndroidRuntime|chromium.*(CONSOLE|ERROR)|ANR in|Skipped [0-9]{3,}" check-out/logcat.txt | tail -40 | cut -c1-300 | sed 's/^/LOGCAT /'
timeout 60 adb pull /sdcard/Android/data/$P/files/shots check-out/shots
# The screenshots (of made-up test pages) in the log too, small, for reading them there.
for f in check-out/shots/*.jpg; do [ -f "$f" ] && base64 -w 3000 "$f" | sed "s|^|SHOT $(basename "$f") |"; done
cat check-out/shots/notes.txt
grep -q '^OK (' check-out/result.txt
