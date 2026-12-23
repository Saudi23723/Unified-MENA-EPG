#!/bin/bash
# Installs the app and its checks on the running emulator, runs them (all, or the one named), and brings back the screenshots.
# A run that hangs is cut off, and what every thread was doing is written to the log.
P=com.saudi.privatevault; T=$P.PensOnDeviceTest${1:+#$1}
mkdir -p check-out
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
# A system notice ("Pixel Launcher isn't responding", while the device is still starting) covers the app and takes its touches.
adb shell settings put global hide_error_dialogs 1
# A device that has only just started is still busy with itself (its own home screen stops answering), and what is
# measured then is that, not the app: wait until the processor has been mostly free for a few seconds.
busy() { adb shell 'a=$(head -1 /proc/stat); sleep 2; b=$(head -1 /proc/stat); echo "$a"; echo "$b"' | tr -d '\r' | awk '{t=0; for(i=2;i<=9;i++) t+=$i; T[NR]=t; I[NR]=$5+$6} END {d=T[2]-T[1]; print (d>0) ? int(100-100*(I[2]-I[1])/d) : 100}'; }
calm=0; for n in $(seq 1 15); do u=$(busy); [ "${u:-100}" -lt 30 ] && calm=$((calm+1)) || calm=0; [ $calm -ge 3 ] && break; done
echo "device settled after about $((n*2)) s, processor $u% busy"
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
