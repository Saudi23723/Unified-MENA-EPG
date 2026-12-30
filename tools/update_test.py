#!/usr/bin/env python3
"""The update by itself (Updater.fetchAlone / putIn), on an emulator that is on the internet: this version, built with an old
number, finds the one the viewers have, fetches it while it is open, and Android puts it in without a question once
the app is left - and not before.

  python3 tools/update_test.py APK NAME        # pictures and results.txt go to shots/NAME
"""
import pathlib, re, subprocess, sys, time

PKG = "com.saudi1.tv"; APK, NAME = sys.argv[1], sys.argv[2]
OUT = pathlib.Path("shots") / NAME; OUT.mkdir(parents=True, exist_ok=True); results = []


def adb(*a, t=300):
    r = subprocess.run(["adb", *a], capture_output=True, text=True, errors="replace", timeout=t); return r.stdout + r.stderr


def sh(c, t=60): return adb("shell", c, t=t)
def shot(n): (OUT / (n + ".png")).write_bytes(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout)
def version(): return int((re.search(r"versionCode=(\d+)", sh("dumpsys package " + PKG)) or [0, 0])[1])
def log(): return sh("logcat -d -s SAUDI:W")
def check(w, ok, saw): results.append((ok, w, saw)); print(("PASS  " if ok else "FAIL  ") + w + "   ->   " + saw, flush=True)


PREFS = """<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><string name="server">http://127.0.0.1:9</string><string name="user">test</string><string name="pass">test</string><boolean name="intro_done" value="true" /><boolean name="showcase" value="false" />%s</map>
"""


def fresh(extra=""):
    sh("am force-stop " + PKG); adb("uninstall", PKG); print(adb("install", APK).strip()[-40:]); f = OUT / "p.xml"; f.write_text(PREFS % extra, "utf-8"); adb("push", str(f), "/data/local/tmp/p.xml")
    d = "/data/data/" + PKG; own = sh("stat -c %U:%G " + d).strip()
    sh("mkdir -p {d}/shared_prefs; cp /data/local/tmp/p.xml {d}/shared_prefs/saudi1.xml; chown -R {o} {d}/shared_prefs; chmod 660 {d}/shared_prefs/saudi1.xml; restorecon -R {d}".format(d=d, o=own))
    sh("appops set %s REQUEST_INSTALL_PACKAGES allow; logcat -b all -c" % PKG)


def question():
    """is the question about the new version on the screen? (the welcome is tapped away when it still stands there)"""
    x = sh("rm -f /sdcard/w.xml; uiautomator dump /sdcard/w.xml >/dev/null; cat /sdcard/w.xml")
    if "Tap to start" in x or "<node" not in x:
        sh("input tap 900 500")
    return "New version" in x


def until(f, seconds):
    end = time.time() + seconds
    while time.time() < end:
        if f():
            return True
        time.sleep(2)
    return f()


sh("settings put secure immersive_mode_confirmations confirmed")
sh("settings put global hide_error_dialogs 1")      # "Pixel Launcher isn't responding" lay over the app and took the tap
adb("wait-for-device"); print(adb("root").strip()); time.sleep(6); adb("wait-for-device"); until(lambda: "1 received" in sh("ping -c 1 -W 2 8.8.8.8") or "github" in sh("ping -c 1 -W 2 github.com"), 60)
print("Android", sh("getprop ro.build.version.release").strip())
fresh(); a = version(); sh("am start -W -n %s/.HomeActivity" % PKG); time.sleep(6); shot("0_welcome"); sh("input tap 900 500; input keyevent 23"); time.sleep(3)
for _ in range(6):      # past the welcome, however slow this machine is
    if "Live TV" in sh("rm -f /sdcard/w.xml; uiautomator dump /sdcard/w.xml >/dev/null; cat /sdcard/w.xml"):
        break
    sh("input tap 900 500"); time.sleep(3)
shot("1_home")
ready = until(lambda: "is ready, put in when" in log(), 300); time.sleep(8); b = version(); shot("2_ready")
check("the new version comes down while the app is open, and nothing is asked", ready and "New version" not in sh("uiautomator dump /sdcard/w.xml >/dev/null; cat /sdcard/w.xml"), (re.findall(r"update by itself.*", log()) or ["NOTHING"])[-1])
check("  … and it is not put in while he is in the app", b == a and bool(sh("pidof " + PKG).strip()), "%d → %d" % (a, b))
sh("input keyevent 3"); time.sleep(1); shot("3_left"); done = until(lambda: version() > a, 60); c = version(); time.sleep(3); shot("4_after"); w = sh("dumpsys window | grep mCurrentFocus")
check("he leaves the app: it is put in by itself", done, "%d → %d · in front: %s · %s" % (a, c, " ".join(w.split())[-90:], (re.findall(r"update by itself.*", log()) or [""])[-1][:160]))
sh("am start -W -n %s/.HomeActivity" % PKG); time.sleep(5); shot("5_again"); check("  … and it opens", bool(sh("pidof " + PKG).strip()), "running" if sh("pidof " + PKG).strip() else "NOT RUNNING")
# switched off in Settings: the question, as always
fresh('<boolean name="auto_update" value="false" />'); sh("am start -W -n %s/.HomeActivity" % PKG); time.sleep(6); sh("input tap 900 500; input keyevent 23")
asked = until(question, 60); shot("6_asked"); check("switched off: the question on Home, as before", asked, "asked" if asked else "NOT ASKED")
# not allowed to install yet: the question too
fresh(); sh("appops set %s REQUEST_INSTALL_PACKAGES default" % PKG); sh("am start -W -n %s/.HomeActivity" % PKG); time.sleep(6); sh("input tap 900 500; input keyevent 23")
asked = until(question, 60); check("a device that has not allowed it yet: the question, as before", asked, "asked" if asked else "NOT ASKED")
(OUT / "log.txt").write_text(sh("logcat -d -t 600 SAUDI:V PackageInstaller:V PackageInstallerSession:V AndroidRuntime:E '*:S'"), "utf-8", errors="replace")
(OUT / "results.txt").write_text("\n".join(("PASS  " if o else "FAIL  ") + w + "   ->   " + s for o, w, s in results) + "\n", "utf-8")
sys.exit(0 if all(r[0] for r in results) else 1)
