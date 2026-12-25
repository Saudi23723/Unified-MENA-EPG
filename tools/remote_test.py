#!/usr/bin/env python3
"""The film player on an Android TV (emulator), driven with the remote's own keys.

Owner, 24 Dec 2026 (Dunkirk): ▶ / ◀ showed their box, the film did not move, the box stayed on the picture, and 38
minutes later ◀ counted from that first press ("−37:58   0:21 / 1:46:32"). Every check below is a press on the remote
and where the film really is afterwards (the app's own media session), so this cannot come back unseen.

  python3 tools/remote_test.py APK NAME        # film.mp4 beside it; screenshots and results.txt go to shots/NAME
"""
import pathlib, re, subprocess, sys, threading, time

PKG = "com.saudi1.tv"
APK, NAME = sys.argv[1], sys.argv[2]
OUT = pathlib.Path("shots") / NAME
OUT.mkdir(parents=True, exist_ok=True)
FILM = "/data/data/%s/files/film.mp4" % PKG
LONG = 6392            # the test film, in seconds (1:46:32)
LEFT, RIGHT, UP, DOWN = 105, 106, 103, 108
OK = 28                # Enter; a device with a remote's own middle key gets that one (keyboard())
results = []


def adb(*a, t=120):
    r = subprocess.run(["adb", *a], capture_output=True, text=True, errors="replace", timeout=t)
    return r.stdout if r.stdout.strip() else r.stdout + r.stderr


def sh(cmd, t=60):
    return adb("shell", cmd, t=t)


def keyboard():
    """the emulator's key device: real presses go through the TV's own key repeat, as a remote's do"""
    global OK
    for part in re.split(r"(?m)^add device \d+: ", sh("getevent -p"))[1:]:
        has = lambda c: re.search(r"\b%04x\b" % c, part)
        ok = [c for c in (232, 28) if has(c)]
        if ok and all(has(c) for c in (LEFT, RIGHT, UP, DOWN)):
            OK = ok[0]
            return part.split()[0]


def press(code, held=0.09, wait=0.0):
    ev = "sendevent %s" % KB
    sh("%s 1 %d 1; %s 0 0 0; sleep %.2f; %s 1 %d 0; %s 0 0 0" % (ev, code, ev, held, ev, code, ev))
    time.sleep(wait)


def film():
    """(playing, where the film is in seconds, the TV's own clock at that moment; paused: when it was paused)"""
    out = sh("cat /proc/uptime; dumpsys media_session")
    up = float(out.split()[0])
    for m in re.finditer(r"package=%s\b.*?state=PlaybackState \{state=(\w+)(?:\(\d+\))?, position=(-?\d+),.*?speed=([\d.]+), updated=(\d+)" % re.escape(PKG), out, re.S):
        st, pos, sp, at = m.group(1), int(m.group(2)) / 1000, float(m.group(3)), int(m.group(4)) / 1000
        playing = st in ("3", "PLAYING")
        return playing, pos + ((up - at) * sp if playing else 0), up if playing else at
    return False, -1.0, up


def screen():
    """the lines of the player's own screen (the app's class names are shrunk in a release: ids tell what is what)"""
    dump = sh("dumpsys activity top")
    part = [p for p in re.split(r"(?m)^\s*ACTIVITY ", dump) if p.startswith(PKG + "/.PlayerActivity")]
    return part[-1].splitlines() if part else []


def box():
    """is the box of ◀ ▶ on the picture? (the one text that lies beside the player's view); None = not there"""
    deep = lambda l: len(l) - len(l.lstrip())
    lines = screen()
    at = [deep(l) - 2 for l in lines if "id/exo_content_frame}" in l]      # one step up: the player's view
    tv = [l for l in lines if at and deep(l) == at[0] and re.search(r"\bandroid\.widget\.TextView\{", l)]
    return bool(re.search(r"TextView\{\w+ V", tv[0])) if tv else None


def bar_gone():
    bar = [l for l in screen() if "id/exo_controller}" in l]
    return not re.search(r"\{\w+ V", bar[0]) if bar else None


def shot(n):
    data = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout
    (OUT / (n + ".png")).write_bytes(data)


def fmt(s):
    s = int(round(s)); return "%d:%02d:%02d" % (s // 3600, s // 60 % 60, s % 60)


def check(what, good, saw):
    results.append((bool(good), what, saw))
    print(("PASS  " if good else "FAIL  ") + what + "   ->   " + saw, flush=True)


def moved(what, act, want, slack=2.5, name=None, after=3.5):
    """do [act]; the film must have moved by [want] seconds (a number, or a (from, to) range), and no box may stay"""
    _, a, ta = film()
    act()
    time.sleep(after)
    ok, b, tb = film()
    if name:
        shot(name)
    jump = (b - a) - (tb - ta)
    lo, hi = want if isinstance(want, tuple) else (want - slack, want + slack)
    asked = "%+d" % want if not isinstance(want, tuple) else "%+d to %+d" % want
    check(what, ok and lo <= jump <= hi, "%s → %s: the press moved it %+.1f s (wanted %s)%s" % (fmt(a), fmt(b), jump, asked, "" if ok else ", NOT PLAYING"))
    stuck = box()
    check(what + " · the box is gone", stuck is False, "ON THE PICTURE" if stuck else "gone" if stuck is False else "the player's screen was not found")


def until(playing):
    """OK until the film plays / stands still, as he would (the first OK may only bring the bar up)"""
    for _ in range(3):
        press(OK, wait=1.2)
        if film()[0] == playing:
            return True
    return False


def nothing_stays(what, name):
    """the film plays, its bar has gone by itself, and no box is left on the picture"""
    time.sleep(4.5); ok, at, _t = film(); up = box(); bar = bar_gone(); shot(name)
    check(what, ok and up is False and bar, "%s at %s, the bar %s, %s" % ("playing" if ok else "PAUSED", fmt(at), "gone" if bar else "STILL THERE" if bar is False else "not found", "THE BOX ON THE PICTURE" if up else "no box" if up is False else "the player's screen was not found"))
    return at


def start(key, extra=""):
    sh("am force-stop " + PKG); time.sleep(1.5)
    print(sh("am start -W -n %s/.PlayerActivity --es url %s --es title 'Test film (2017)' --es key %s --ez noSave true %s" % (PKG, FILM, key, extra)).strip().replace("\n", " · ")[-300:])
    for _ in range(40):
        ok, at, _t = film()
        if ok and at > 1:
            return True
        time.sleep(1)
    shot("did_not_start_" + key); print(sh("logcat -d -t 300 AndroidRuntime:E ExoPlayerImplInternal:E ActivityManager:W '*:S'")[-3000:])
    return False


adb("wait-for-device"); print("root:", adb("root").strip()); time.sleep(6); adb("wait-for-device")
if "uid=0" not in sh("id"):
    sys.exit("no root on this emulator image: the player's screen cannot be opened directly")
# off the internet before the app is there: nothing of this test reaches the viewers' server
sh("svc wifi disable; svc data disable; settings put global stay_on_while_plugged_in 7; input keyevent 224"); time.sleep(4)
if "bytes from" in sh("ping -c 1 -W 2 1.1.1.1") or "bytes from" in sh("ping -c 1 -W 2 8.8.8.8"):
    sh("ip link set wlan0 down; ip link set eth0 down; ip link set radio0 down"); time.sleep(2)
    if "bytes from" in sh("ping -c 1 -W 2 1.1.1.1"):
        sys.exit("the emulator is still on the internet")
adb("uninstall", PKG)
print("install:", adb("install", "-r", APK, t=300).strip()[-60:], "·", (re.search(r"versionName=\S+", sh("dumpsys package " + PKG)) or ["?"])[0], "· Android", sh("getprop ro.build.version.release").strip())
sh("logcat -b all -c; mkdir -p /data/data/%s/files" % PKG)
adb("push", "film.mp4", "/data/local/tmp/film.mp4", t=300)
own = sh("stat -c %U:%G /data/data/" + PKG).strip()
sh("cp /data/local/tmp/film.mp4 %s; chown -R %s /data/data/%s/files; restorecon -R /data/data/%s" % (FILM, own, PKG, PKG))
KB = keyboard(); print("keys through", KB, "· OK is key", OK)
if not KB:
    print(sh("getevent -p")[:3000]); sys.exit("no key device found")
press(DOWN, wait=0.5); press(DOWN, wait=0.5)   # a phone's Android takes the first arrow key only to leave touch mode

# --- the owner's evening, press by press ---
if not start("mtest1"):
    check("the film plays", False, "it did not start"); sys.exit(1)
check("the film plays", True, fmt(film()[1])); time.sleep(8); shot("0_playing")
moved("▶ once at the start: 10 s on", lambda: press(RIGHT), 10, name="1_right_at_the_start")


def along_the_line():
    press(UP, wait=0.6); press(RIGHT, held=3.2, wait=1.6); press(UP, wait=0.3)   # ▲ the line, ▶ held, ▲ off it


moved("▲ and ▶ held on the line: far into the film", along_the_line, (1000, 4500), after=4, name="2_after_the_line")
time.sleep(3)
moved("◀ once, deep in the film: 10 s back", lambda: press(LEFT), -10, name="3_left_deep_in_the_film")

# --- the other ways of pressing ---
time.sleep(1.5)
moved("▶ ▶ ▶ quickly: 30 s on", lambda: [press(RIGHT, wait=0.18) for _ in range(3)], 30, name="4_three_times")
time.sleep(1.5)


def hold():
    t = threading.Thread(target=press, args=(RIGHT, 2.0)); t.start(); time.sleep(1.0); shot("5_while_held"); t.join()


moved("▶ held 2 s: a long jump, made when it is let go", hold, (700, 3700), name="6_after_held")
time.sleep(1.5)
moved("◀ then ▶ quickly: back where it was", lambda: (press(LEFT, wait=0.3), press(RIGHT)), 0)

# --- the bar and its buttons stay as the owner asked (16 Dec 2026) ---
if start("mtest2"):
    time.sleep(6)
    ok0, a, _t = film(); press(OK, wait=1.0); ok1, b, _t = film(); shot("7_ok_once")
    check("OK once: the bar only, the film plays on", ok0 and ok1, "playing" if ok1 else "paused")
    press(OK, wait=1.2); ok2, c, _t = film(); shot("8_ok_twice")
    check("OK again: pause", not ok2, "playing" if ok2 else "paused at " + fmt(c))
    press(RIGHT, wait=0.6); press(RIGHT, wait=0.6); up = box(); shot("9_along_the_buttons")
    check("paused, bar up: ▶ ▶ go along the buttons (no box)", up is False, "a box is up" if up else "no box" if up is False else "the player's screen was not found")
    press(LEFT, wait=0.5); press(LEFT, wait=0.5); press(OK, wait=1.5); ok4, e, _t = film()
    check("◀ ◀ back to Play, OK: it plays on from the same second", ok4 and -0.5 <= e - c < 4, ("playing at " if ok4 else "paused at ") + "%s, was paused at %s" % (fmt(e), fmt(c)))
    time.sleep(5)
    moved("after all that, ▶ once: 10 s on", lambda: press(RIGHT), 10, name="10_right_again")
    # his words the same night: "play after pause: the bar goes and it stays like the picture I sent"
    time.sleep(2); _ok, a, ta = film(); press(RIGHT, wait=1.0); until(False); _ok, p, tp = film()
    check("▶ once, then pause: the film is 10 s on", abs((p - a) - (tp - ta) - 10) <= 2.5, "%s → paused at %s: the press moved it %+.1f s" % (fmt(a), fmt(p), (p - a) - (tp - ta)))
    until(True); nothing_stays("then play: the bar goes and no box stays", "11_play_after_pause")
    # paused, along the line (▲) with ▶ ▶, OK to jump, OK to play
    until(False); _ok, p, _t = film(); press(UP, wait=0.6); press(RIGHT, wait=0.3); press(RIGHT, wait=0.4); press(OK, wait=1.6); until(True)
    q = nothing_stays("paused, ▲ the line, ▶ ▶, OK, play: the bar goes and no box stays", "12_line_while_paused")
    check("  … and the film is 20 s on", 18 <= q - p <= 36, "paused at %s, now at %s" % (fmt(p), fmt(q)))
    # paused, the bar sent away with Back (once off the buttons, once the bar): ◀ moves the paused film, OK plays
    until(False); _ok, p, _t = film(); sh("input keyevent 4"); time.sleep(0.5); sh("input keyevent 4"); time.sleep(0.8)
    press(LEFT, wait=2.8); up = box(); shot("13_left_while_paused"); until(True); okq, q, _t = film()
    check("paused, no bar: ◀ goes 10 s back, OK plays on from there", okq and up is False and -11.5 <= q - p <= -4, "paused at %s, plays on at %s%s" % (fmt(p), fmt(q), ", THE BOX STAYED" if up else ""))
    nothing_stays("  … the bar goes and no box stays", "14_after_that")
else:
    check("the film plays a second time", False, "it did not start")

# --- an episode in its last two minutes, the next one offered in the corner ---
if start("e7001_1_1", "--ei sid 7001 --el from %d --esal nextUrls %s --esal nextTitles 'Test S1 E2' --esal nextKeys e7001_1_2" % ((LONG - 112) * 1000, FILM)):
    time.sleep(5); shot("15_next_episode_offered")
    moved("'Next episode' on screen: ◀ once, 10 s back", lambda: press(LEFT), -10, name="16_left_with_next_episode")
else:
    check("an episode plays", False, "it did not start")

(OUT / "screen.txt").write_text("\n".join(screen()))
crash = sh("logcat -d -b crash").strip()
check("no crash", PKG not in crash, "none" if PKG not in crash else crash[-600:])
bad = [r for r in results if not r[0]]
(OUT / "results.txt").write_text("\n".join(("PASS  " if g else "FAIL  ") + w + "   ->   " + s for g, w, s in results) + "\n")
print("\n%s: %d of %d good" % (NAME, len(results) - len(bad), len(results)))
sys.exit(1 if bad else 0)
