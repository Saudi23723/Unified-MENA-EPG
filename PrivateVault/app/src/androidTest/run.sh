#!/bin/bash
# Installs the app and its checks on the running emulator, runs them, and brings back the screenshots.
P=com.saudi.privatevault
mkdir -p check-out
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
adb shell am instrument -w $P.test/androidx.test.runner.AndroidJUnitRunner | tee check-out/result.txt
adb logcat -d -v time '*:W' > check-out/logcat.txt
adb pull /sdcard/Android/data/$P/files/shots check-out/shots
# The screenshots (of made-up test pages) in the log too, small, for reading them there.
for f in check-out/shots/*.jpg; do base64 -w 3000 "$f" | sed "s|^|SHOT $(basename "$f") |"; done
cat check-out/shots/notes.txt
grep -q '^OK (' check-out/result.txt
