#!/usr/bin/env python3
"""The app's lists on an Android TV (emulator), with the remote's DOWN kept pressed, as the viewers do.

Owner, 25 Dec 2026: "they complained: in the channels list, when you keep moving down... check, and I do not want such
faults again". (And the same evening: "so you surely did not break anything?") Beside the lists, what these screens are for is tried
too: a channel opens and its picture comes, changing channels, the search, the guide's OK, an order saved in Arrange,
a movie and back, a finger's taps, a window that hears the remote however short the press. The real app runs with Strong's own list (every group, channel, name and logo) from a pretend provider
on this machine; the emulator is off the internet, so nothing here reaches a viewer or a provider. Which row is lit is
read from Android itself (the event it sends for every row that takes the focus), so any version can be tested, the one
the viewers have included.

  python3 tools/list_test.py APK NAME        # pictures and results.txt go to shots/NAME
"""
import base64, calendar, html, http.server, json, pathlib, re, shutil, struct, subprocess, sys, threading, time, urllib.parse, zlib

PKG = "com.saudi1.tv"
APK, NAME = sys.argv[1], sys.argv[2]
ONLY = set(sys.argv[3].split(",")) if len(sys.argv) > 3 and sys.argv[3] not in ("", "all") else None
AGAIN = "--again" in sys.argv       # before a version goes out
OUT = pathlib.Path("shots") / NAME
OUT.mkdir(parents=True, exist_ok=True)
REPO = pathlib.Path(__file__).resolve().parent.parent
PORT = 8099
LEFT, RIGHT, UP, DOWN = 105, 106, 103, 108
BACK = 158
OK = 28
results = []
NOW = ""                # the list being tried
MOVIE_GROUPS, MOVIES, EPISODES = 130, 300, 150


# ------------------------------------------------------------------ the pretend provider
class Provider:
    """Strong's lists as its relay gives them; what the app asks for is kept in [asked]"""
    grid = 0        # the second of the half hour at which the guide's programmes begin
    gave = {}       # how many minutes of a programme's copy were there when it was asked for last
    def __init__(self):
        self.cats = json.loads((REPO / "xtream/strong/live_categories.json").read_text("utf-8"))
        self.streams = json.loads((REPO / "xtream/strong/live_streams.json").read_text("utf-8"))
        for s in self.streams:      # the logos come from here too (the emulator is off the internet)
            s["stream_icon"] = "http://127.0.0.1:%d/logo/%d.png" % (PORT, s["stream_id"] % 40) if s.get("stream_icon") else ""
        self.groups = {}
        for s in self.streams:
            self.groups.setdefault(str(s["category_id"]), []).append(s)
        self.cats = [c for c in self.cats if self.groups.get(str(c["category_id"]))]       # an empty group is not shown
        seen = {}
        for c in self.cats:         # two groups of one name could not be told apart here
            k = c["category_name"].strip(); seen[k] = seen.get(k, 0) + 1
            if seen[k] > 1:
                c["category_name"] = "%s (%d)" % (k, seen[k])
        self.by_num = {str(s["num"]): s for s in self.streams}
        self.asked = []
        self.wait = 0.0             # seconds before the channel list is answered
        self.drop = 0               # groups taken off the end of the list (a new day's list is shorter)
        self.logos = {}
        self.sick = {}              # what the provider does with a video: {"live": 502}, {"movie": 404}, {"live": "shut"} (no answer)
        self.account = {}           # the login as the provider has it: {"status": "Expired"}, {"active_cons": "1", "max_connections": "1"}
        self.boards = {}            # the matches of the listing screens (sports_boards.json)
        self.kids = False           # two of the groups of films are for children

    def logo(self, n):
        """a real picture of its own (512 x 320, see-through round it), so the app reads and draws one for every row"""
        if n not in self.logos:
            w, h, c = 512, 320, ((n * 53) % 200 + 40, (n * 97) % 200 + 30, (n * 151) % 200 + 30, 255)
            rows = []
            for y in range(h):
                in_box = 20 <= y < h - 20; half = int(max(0, 80 ** 2 - (y - h // 2) ** 2) ** 0.5)
                line = b"\0\0\0\0" * w if not in_box else b"\0\0\0\0" * 20 + bytes(c) * (w // 2 - 20 - half) + b"\xff" * 4 * (2 * half) + bytes(c) * (w // 2 - 20 - half) + b"\0\0\0\0" * 20
                rows.append(b"\0" + line)
            part = lambda k, d: struct.pack(">I", len(d)) + k + d + struct.pack(">I", zlib.crc32(k + d))
            self.logos[n] = b"\x89PNG\r\n\x1a\n" + part(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)) + part(b"IDAT", zlib.compress(b"".join(rows), 6)) + part(b"IEND", b"")
        return self.logos[n]

    def lists(self):
        cats = self.cats[:len(self.cats) - self.drop] if self.drop else self.cats
        keep = {str(c["category_id"]) for c in cats}
        return cats, [s for s in self.streams if str(s["category_id"]) in keep]

    def guide(self, sid):
        """a program every half hour, its title says whose it is: "C<number> <n>" """
        num = next((s["num"] for s in self.streams if s["stream_id"] == sid), 0)
        t0 = (int(time.time()) - self.grid) // 1800 * 1800 + self.grid - 3600
        e = lambda x: base64.b64encode(x.encode()).decode()
        return {"epg_listings": [{"start_timestamp": str(t0 + i * 1800), "stop_timestamp": str(t0 + (i + 1) * 1800),
                                  "title": e("C%s program %d" % (num, i) if i >= 0 else "C%s old %d" % (num, -i)), "description": e("Test program")} for i in range(-94 if self.keeps else 0, 40)]}


provider = Provider(); provider.keeps = set(); provider.told = 0; provider.typing = False; provider.typed = {}; provider.kv = None; provider.tmdb = False; provider.behind = None; provider.ranges = True; provider.lines = 0      # lines: channels being sent right now


def live_picture():
    """three minutes of a small moving picture with sound, sent to the app as a channel (None: no ffmpeg on this machine)"""
    if not shutil.which("ffmpeg"):
        return None
    f = OUT / "live.ts"
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc=size=640x360:rate=25", "-f", "lavfi", "-i", "sine=frequency=440", "-t", str(LIVE_SECONDS),
                    "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-g", "25", "-b:v", "400k", "-c:a", "aac", "-b:a", "64k", "-f", "mpegts", str(f)], check=False)
    b = f.read_bytes() if f.exists() else b""; f.unlink(missing_ok=True)
    return b or None


LIVE_SECONDS = 180
LIVE = live_picture()
FILM_SECONDS = 75


def short_film():
    """an episode of 75 seconds that shows its own time: its last minute begins after a quarter of it"""
    if not shutil.which("ffmpeg"):
        return None
    f = OUT / "film.mp4"
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc=size=640x360:rate=10", "-f", "lavfi", "-i", "sine=frequency=330", "-t", str(FILM_SECONDS),
                    "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-g", "20", "-b:v", "200k", "-c:a", "aac", "-b:a", "64k", "-movflags", "+faststart", str(f)], check=False)
    b = f.read_bytes() if f.exists() else b""; f.unlink(missing_ok=True)
    return b or None


FILM = short_film() if ONLY is None or ONLY & {"next", "reason", "multi", "home", "people", "arabic", "start"} else None


def kept_minutes(n=40):
    """a channel as a provider keeps it: a small file for each minute, their own clock going on from one to the next"""
    if not shutil.which("ffmpeg"):
        return None
    d = OUT / "copy"; d.mkdir(exist_ok=True)
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc=size=320x180:rate=10", "-f", "lavfi", "-i", "sine=frequency=550", "-t", str(n * 60), "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
                    "-crf", "36", "-g", "20", "-force_key_frames", "expr:gte(t,n_forced*60)", "-c:a", "aac", "-b:a", "32k", "-f", "segment", "-segment_time", "60", "-segment_format", "mpegts", str(d / "m%03d.ts")], check=False)
    l = [f.read_bytes() for f in sorted(d.glob("m*.ts"))]; shutil.rmtree(d, ignore_errors=True)
    return l[:n] or None


COPY = kept_minutes() if ONLY is None or "whole" in ONLY else None


class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def piece(self, body):
        """a file in parts, as far as the app wants it; without [provider.ranges] as some providers send their copy: no size, no parts"""
        if not provider.ranges:
            self.close_connection = True; self.send_response(200); self.send_header("Content-Type", "video/mp2t"); self.send_header("Connection", "close"); self.end_headers(); a, b = 0, len(body) - 1
        else:
            a, b = 0, len(body) - 1; m = re.match(r"bytes=(\d+)-(\d*)", self.headers.get("Range") or "")
            if m:
                a = int(m.group(1)); b = min(b, int(m.group(2) or b))
            if a > b:
                return self.send(b"", "text/plain", 416)
            self.send_response(206 if m else 200); self.send_header("Content-Type", "video/mp2t"); self.send_header("Accept-Ranges", "bytes"); self.send_header("Content-Length", str(b - a + 1))
            if m:
                self.send_header("Content-Range", "bytes %d-%d/%d" % (a, b, len(body)))
            self.end_headers()
        try:
            self.wfile.write(body[a:b + 1])
        except OSError:
            pass

    def log_message(self, *a):
        pass

    def send(self, body, kind="application/json", code=200):
        self.send_response(code); self.send_header("Content-Type", kind); self.send_header("Content-Length", str(len(body))); self.end_headers()
        try:
            self.wfile.write(body)
        except OSError:
            pass

    def do_GET(self):
        u = urllib.parse.urlparse(self.path); q = dict(urllib.parse.parse_qsl(u.query))
        provider.asked.append((time.time(), u.path + ("?" + q["action"] if "action" in q else "")))
        if u.path.startswith("/logo/"):
            return self.send(provider.logo(int(re.sub(r"\D", "", u.path) or 0)), "image/png")
        if u.path == "/player_api.php":
            a = q.get("action", "")
            if a == "get_live_categories":
                return self.send(json.dumps(provider.lists()[0]).encode())
            if a == "get_live_streams":
                l = provider.lists()[1]
                if provider.keeps:      # as in life: our relay's list says nothing of it, the provider's own (asked after it) does
                    provider.told += 1
                    if provider.told > 1:
                        l = [dict(x, tv_archive=1, tv_archive_duration="2") if x["stream_id"] in provider.keeps else x for x in l]
                body = json.dumps(l).encode(); time.sleep(provider.wait)
                return self.send(body)
            if a == "get_simple_data_table":
                time.sleep(0.08)
                return self.send(json.dumps(provider.guide(int(q.get("stream_id", 0)))).encode())
            if a in ("get_vod_categories", "get_series_categories"):
                kids = {4: "KIDS MOVIES", 9: "أفلام أطفال"} if provider.kids else {}
                return self.send(json.dumps([{"category_id": str(9000 + i), "category_name": kids.get(i, "Shelf %03d" % i), "parent_id": 0} for i in range(MOVIE_GROUPS)]).encode())
            if a in ("get_vod_streams", "get_series"):
                g = [int(q["category_id"]) - 9000] if q.get("category_id") else range(MOVIE_GROUPS)
                k = "series_id" if a == "get_series" else "stream_id"; pic = "cover" if a == "get_series" else "stream_icon"
                return self.send(json.dumps([{k: 100000 + i * 1000 + n, "num": n, "name": "Film %03d-%04d" % (i, n), pic: "http://127.0.0.1:%d/t/p/w600_and_h900_bestv2/%d.jpg" % (PORT, n) if provider.tmdb else "http://127.0.0.1:%d/logo/%d.png" % (PORT, n % 40),
                                              "rating": "7.1", "added": str(1700000000 - n), "container_extension": "mp4", "category_id": str(9000 + i)} for i in g for n in range(MOVIES)]).encode())
            if a == "get_series_info":
                return self.send(json.dumps({"seasons": [], "info": {"name": "Test series", "cover": "", "plot": "", "last_modified": "1700000000"},
                    "episodes": {"1": [{"id": str(500000 + n), "episode_num": n, "title": "Episode %03d" % n, "container_extension": "mp4", "info": {}} for n in range(1, EPISODES + 1)]}}).encode())
            if a:
                return self.send(b"[]")
            return self.send(json.dumps({"user_info": dict({"auth": 1, "status": "Active", "exp_date": None}, **provider.account), "server_info": dict({"timezone": "UTC"}, **({"timezone": "Asia/Amman", "timestamp_now": int(time.time()), "time_now": time.strftime("%Y-%m-%d %H:%M:%S", time.gmtime(time.time() + 10800))} if provider.keeps else {}))}).encode())
        if u.path == "/api/sync2" and provider.kv is not None:       # the site's exchange between a customer's devices
            b = json.loads(self.rfile.read(int(self.headers.get("Content-Length") or 0)) or b"{}"); now = int(time.time() * 1000)
            for it in b.get("items") or []:
                o = provider.kv.get(it["k"])
                if not o or it["t"] > o["t"]:
                    provider.kv[it["k"]] = {"k": it["k"], "t": it["t"], "v": it.get("v"), "at": now}
            return self.send(json.dumps({"now": now, "rows": [{"k": o["k"], "t": o["t"], "v": o["v"]} for o in provider.kv.values() if o["at"] >= (b.get("since") or 0)]}).encode())
        if u.path == "/api/type" and provider.typing:
            if self.command == "POST":
                provider.typed = {"v": "", "n": 0, "e": 0}
                return self.send(json.dumps({"k": "abc234", "s": "secret", "u": "https://saudi1tv.uk/t/abc234", "qr": [format(int(x, 16), "029b") for x in QR]}).encode())
            return self.send(json.dumps(provider.typed).encode())
        if u.path.startswith("/t/p/"):       # posters as TMDB has them; the smaller one of every fifth film is missing
            n = int(re.sub(r"\D", "", u.path.rsplit("/", 1)[1]) or 0)
            return self.send(b"", "text/plain", 404) if n % 5 == 0 and "w600" not in u.path else self.send(provider.logo(n), "image/png")
        if u.path == "/boards.json":
            return self.send(json.dumps(provider.boards, ensure_ascii=False).encode())
        kind = u.path.split("/")[1]; ill = provider.sick.get(kind)
        if u.path.startswith("/copy/") and COPY:
            return self.send(COPY[int(re.sub(r"\D", "", u.path))], "video/mp2t")
        if kind == "timeshift" and COPY and provider.behind is not None:       # as much of the programme as there is by now, less [behind] minutes
            p = u.path.split("/"); t0 = calendar.timegm(time.strptime(p[5], "%Y-%m-%d:%H-%M")) - 10800; n = max(0, min(int(p[4]), (int(time.time()) - t0) // 60 - provider.behind, len(COPY))); provider.gave[u.path] = n
            if u.path.endswith(".m3u8"):
                return self.send(("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:61\n#EXT-X-MEDIA-SEQUENCE:0\n" + "".join("#EXTINF:60.0,\n/copy/%d.ts\n" % i for i in range(n)) + "#EXT-X-ENDLIST\n").encode(), "application/vnd.apple.mpegurl")
            if not ill:
                return self.piece(b"".join(COPY[:n]))
        if kind == "timeshift":
            if u.path.endswith(".m3u8") and LIVE:
                return self.send(("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:%d\n#EXT-X-MEDIA-SEQUENCE:0\n#EXTINF:%d,\n/live/a/b/1.ts\n#EXT-X-ENDLIST\n" % (LIVE_SECONDS, LIVE_SECONDS)).encode(), "application/vnd.apple.mpegurl")
            kind = "movie" if not ill else kind
        if ill == "shut":
            self.close_connection = True; self.connection.close(); return
        if ill:
            return self.send(b"", "text/plain", ill)
        if kind in ("movie", "series") and FILM:
            a, b = 0, len(FILM) - 1; m = re.match(r"bytes=(\d+)-(\d*)", self.headers.get("Range") or "")
            if m:
                a = int(m.group(1)); b = min(b, int(m.group(2) or b))
            self.send_response(206 if m else 200); self.send_header("Content-Type", "video/mp4"); self.send_header("Accept-Ranges", "bytes"); self.send_header("Content-Length", str(b - a + 1))
            if m:
                self.send_header("Content-Range", "bytes %d-%d/%d" % (a, b, len(FILM)))
            self.end_headers()
            try:
                self.wfile.write(FILM[a:b + 1])
            except OSError:
                pass
            return
        if u.path.startswith("/stream/"):       # the repo's own listing screens, as they are on the air right now
            try:
                body = on_the_air(u.path)
            except OSError as e:
                return self.send(str(e).encode(), "text/plain", 502)
            return self.send(body, "application/vnd.apple.mpegurl" if u.path.endswith(".m3u8") else "video/mp2t")
        if u.path.startswith("/live/") and u.path.endswith(".ts") and LIVE:
            # as a provider sends a channel: no size, a few seconds at once, then at the channel's own pace
            self.close_connection = True
            self.send_response(200); self.send_header("Content-Type", "video/mp2t"); self.send_header("Connection", "close"); self.end_headers()
            t0, sent, rate = time.time(), 0, len(LIVE) / LIVE_SECONDS; provider.lines += 1
            try:
                while sent < len(LIVE):
                    due = min(len(LIVE), int((time.time() - t0 + 6) * rate))
                    if due > sent:
                        self.wfile.write(LIVE[sent:min(due, sent + 65536)]); sent = min(due, sent + 65536)
                    else:
                        time.sleep(0.05)
            except OSError:
                pass
            finally:
                provider.lines -= 1
            return
        self.send(b"not here", "text/plain", 404)

    do_POST = do_GET


QR = "1fc6e77f 104ff541 175da35d 17526a5d 1756365d 105e0c41 1fd5557f 135500 17ce197c 161ae7f1 97ffdd0 71ba33a 1bd26e8c 1dac3271 194b0dbc 12b15632 1a5d1e2c 13aae375 10f9fd34 1692a192 12c96df7 12331f 1fc5035c 10585712 175715f5 17596d0c 17533b7e 10406d2a 1fd120dc".split()      # https://saudi1tv.uk/t/abc234
AIR = {}


def on_the_air(path):
    """one of the listing screens' files from GitHub (the emulator has no internet, this machine has)"""
    import urllib.request
    if path not in AIR:
        raw = "https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/"
        with urllib.request.urlopen(raw + ("main" if path.endswith(".m3u8") else "hls-segments") + path, timeout=40) as r:
            AIR[path] = r.read().replace((raw + "hls-segments").encode(), b"http://127.0.0.1:%d" % PORT) if path.endswith(".m3u8") else r.read()
    return AIR[path]


# ------------------------------------------------------------------ the device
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


def press(code, held=0.06, wait=0.0, times=1, gap=0.0):
    ev = "sendevent %s" % KB
    one = "%s 1 %d 1; %s 0 0 0; sleep %.2f; %s 1 %d 0; %s 0 0 0" % (ev, code, ev, held, ev, code, ev)
    sh("for i in $(seq 1 %d); do %s; sleep %.2f; done" % (times, one, gap) if times > 1 else one, t=90 + held * times)
    time.sleep(wait)


def shot(n):
    data = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout
    (OUT / (n + ".png")).write_bytes(data)


class Lit:
    """every row that took the focus while the block runs, from Android's own events: (milliseconds, its words)"""
    def __enter__(self):
        self.f = open(OUT / "events.tmp", "w+", errors="replace")
        for _ in range(3):
            self.p = subprocess.Popen(["adb", "shell", "uiautomator events"], stdout=self.f, stderr=subprocess.STDOUT); heard = False
            for _ in range(12):     # Android takes a moment to let it listen
                time.sleep(1.0); heard = bool(re.search(r"(?i)ui ?automation\W.*eventTypes", sh("dumpsys accessibility")))
                if heard or self.p.poll() is not None:
                    break
            if heard and self.p.poll() is None:
                break
            print("      (the recorder did not start: once more)", flush=True); sh("pkill -f commands.uiautomator; pkill -f 'uiautomator events'"); self.p.kill(); time.sleep(1.0)
        time.sleep(1.5)
        self.t0 = float(sh("cat /proc/uptime").split()[0]) * 1000
        return self

    def __exit__(self, *a):
        time.sleep(0.8)
        sh("pkill -f commands.uiautomator; pkill -f 'uiautomator events'")
        try:
            self.p.wait(8)
        except subprocess.TimeoutExpired:
            self.p.kill()
        self.f.seek(0); self.raw = self.f.read(); self.f.close()
        self.rows = []
        for l in self.raw.splitlines():
            m = re.search(r"EventType: TYPE_VIEW_FOCUSED; EventTime: (\d+);.*?ClassName: ([\w.$]+); Text: \[(.*?)\]; ContentDescription", l)
            if m and "PackageName: " + PKG in l and int(m.group(1)) >= self.t0 - 50 and "RecyclerView" not in m.group(2):
                self.rows.append((int(m.group(1)), m.group(3), m.group(2)))
        with open(OUT / "lit.txt", "a", encoding="utf-8") as f:
            f.write("--- %s\n" % NOW + "".join("%d  %s  [%s]\n" % r for r in self.rows))


def number(words):
    """a channel's row: its words end with the channel's number"""
    m = re.search(r"(\d+)$", words)
    return m.group(1) if m else None


def lit_now():
    """the row lit on the screen now: (its words, its place on the screen), None = nothing is lit (asked twice)"""
    return look() or (time.sleep(0.6), look())[1]


def look():
    x = ""
    for _ in range(6):      # a dump Android could not make (something was moving) is asked for again
        sh("rm -f /sdcard/w.xml; uiautomator dump /sdcard/w.xml"); x = sh("cat /sdcard/w.xml")
        if "<node" in x:
            break
        time.sleep(0.7)
    else:
        print("      (no picture of the screen's rows: %s)" % " ".join(x.split())[:120], flush=True)
    for m in re.finditer(r"<node [^>]*focused=\"true\"[^>]*?bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"[^>]*?(/?)>", x):
        rest = x[m.end():]; box = tuple(map(int, m.group(1, 2, 3, 4)))
        own = re.search(r"text=\"([^\"]*)\"", m.group(0)).group(1)
        inside = []
        if not m.group(5):
            depth = 1
            for n in re.finditer(r"<node [^>]*?(/?)>|</node>", rest):
                if n.group(0).startswith("</"):
                    depth -= 1
                    if depth == 0:
                        break
                else:
                    t = re.search(r"text=\"([^\"]*)\"", n.group(0)).group(1)
                    if t:
                        inside.append(t)
                    if not n.group(1):
                        depth += 1
        cls = re.search(r"class=\"([^\"]*)\"", m.group(0)).group(1)
        if "RecyclerView" in cls:
            return None
        return html.unescape(", ".join([own] * bool(own) + inside)), box, cls
    return None


def visible(res):
    """is the view with this id shown? (V), hidden (I / G) or not there"""
    m = re.search(r"\{\w+ (\w)[^}]*app:id/%s\}" % res, sh("dumpsys activity top"))
    return m.group(1) if m else None


def pid():
    return sh("pidof " + PKG).strip()


def check(what, good, saw):
    results.append((bool(good), what, saw))
    print(("PASS  " if good else "FAIL  ") + what + "   ->   " + saw, flush=True)


def crashed():
    out = sh("logcat -d -b crash")
    return out[out.rfind("FATAL EXCEPTION") - 60:][:900] if PKG in out else ""


def steps(rows, order):
    """the rows that were lit, as places in [order]; every move that was not to the next place"""
    at = [(t, order[k]) for t, k in rows if k in order]
    odd = [(a[1], b[1]) for a, b in zip(at, at[1:]) if b[1] - a[1] not in (0, 1)]
    gaps = [b[0] - a[0] for a, b in zip(at, at[1:]) if b[1] != a[1]]
    return at, odd, gaps


def pace(gaps):
    if not gaps:
        return "no moves"
    g = sorted(gaps)
    return "%d moves, one every %d ms (the middle one), slowest %d ms" % (len(g), g[len(g) // 2], g[-1])


def wants(k):
    return ONLY is None or k in ONLY


PREFS = """<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="server">http://127.0.0.1:%d</string>
    <string name="user">test</string>
    <string name="pass">test</string>
    <boolean name="intro_done" value="true" />
    <boolean name="showcase" value="false" />
    <string name="tz_mode">device</string>
    %s
</map>
"""


def fresh(extra=""):
    """the app as on the first evening: only the pretend login, and [extra] settings"""
    sh("am force-stop " + PKG); sh("pm clear " + PKG); time.sleep(0.5)
    f = OUT / "saudi1.xml"; f.write_text(PREFS % (PORT, extra), "utf-8")
    adb("push", str(f), "/data/local/tmp/saudi1.xml")
    d = "/data/data/" + PKG
    own = sh("stat -c %U:%G " + d).strip()
    sh("mkdir -p {d}/shared_prefs {d}/files; cp /data/local/tmp/saudi1.xml {d}/shared_prefs/saudi1.xml; chown -R {o} {d}/shared_prefs {d}/files; chmod 660 {d}/shared_prefs/saudi1.xml; restorecon -R {d}".format(d=d, o=own))
    sh("logcat -b all -c")


def screen(cls, extra="", wait=6.0):
    r = sh("am start -W -n %s/.%s %s" % (PKG, cls, extra)); time.sleep(wait)
    return r


LONG, SHORT = "NBC", "JORDAN"
EVENT = re.compile("PPV|ᴘᴘᴠ|EVENT|ᴇᴠᴇɴᴛ|ᴱᵛᵉⁿᵗ|PACKAGE|\\+|PEACOCK|PARAMOUNT|PASS|DAZN|STAN|SOCCER|NBA|NFL|NHL|MLB|NCAA|FLO", re.I)


def chosen(name):
    """a long and a short group of Strong's list, by name; when the list no longer has them, others like them"""
    size = lambda c: len(provider.groups[str(c["category_id"])])
    plain = [c for c in provider.cats if not EVENT.search(c["category_name"])]
    return next((c for c in provider.cats if name in c["category_name"]), None) or (
        max(plain, key=size) if name == LONG else next(c for c in plain if 8 <= size(c) <= 30))


def group(name):
    g = chosen(name)
    l = provider.groups[str(g["category_id"])]
    return str(g["category_id"]), l, {str(s["num"]): i for i, s in enumerate(l)}


def smooth(tag, act):
    """how smooth the screen was while [act] ran, by Android's own count of the frames"""
    sh("dumpsys gfxinfo %s reset" % PKG); act(); out = sh("dumpsys gfxinfo " + PKG)
    g = lambda k: (re.search(k + r": (\d+)", out) or [0, "0"])[1]
    ui = []
    for block in re.findall(r"---PROFILEDATA---\n(.*?)---PROFILEDATA---", sh("dumpsys gfxinfo %s framestats" % PKG), re.S):
        lines = block.strip().splitlines(); head = lines[0].split(",")
        try:
            a, b = head.index("HandleInputStart"), head.index("SyncQueued")
        except ValueError:
            continue
        for l in lines[1:]:
            v = l.split(",")
            if v[0] == "0" and len(v) > b and int(v[b]) > int(v[a]) > 0:
                ui.append((int(v[b]) - int(v[a])) / 1e6)
    ui.sort()
    line = "%s frames, half of them under %s ms, 9 of 10 under %s ms" % (g("Total frames rendered"), g("50th percentile"), g("90th percentile"))
    if ui:
        line += "; the app's own work per frame: middle %.1f ms, 9 of 10 under %.1f ms" % (ui[len(ui) // 2], ui[len(ui) * 9 // 10])
    print("INFO  " + tag + "   ->   " + line, flush=True)
    results.append((None, tag, line))


def tap_key(code, wait=0.0):
    """one short press of an Android key: a press through the emulator's keyboard can last long enough to repeat when the
    machine is busy with a picture, and a held ▲ changes channel again and again"""
    sh("input keyevent %d" % code); time.sleep(wait)


def asked_for(kind="live"):
    """what the app asked the provider to play since provider.asked was emptied: the streams' numbers, in order"""
    return [m.group(1) for _, p in list(provider.asked) if p.startswith("/%s/" % kind) for m in [re.search(r"/(\d+)\.", p)] if m]


def picture():
    """the last channel whose picture came, and in how long: the app's own note"""
    m = re.findall(r"zap: (.*) picture in (\d+)ms", sh("logcat -d -s SAUDI:W"))
    return m[-1] if m else None


def top():
    """the app's screen in front"""
    now = re.search(r"mCurrentFocus=.*?" + re.escape(PKG) + r"/\S*?\.?(\w+)\}", sh("dumpsys window"))
    if now:
        return now.group(1)
    m = re.findall(r"ACTIVITY \S+/\S*?\.?(\w+) ", sh("dumpsys activity top"))
    return m[-1] if m else ""


def name_of(sid):
    return next((s["name"] for s in provider.streams if str(s["stream_id"]) == str(sid)), sid)


def light_up():
    """the first key a finger's screen gets only wakes the remote's light"""
    if lit_now() is None:
        press(DOWN, wait=0.6)


def lit_order(order, held):
    """the numbers of a group's channels in the order the list has them, walked through from the top"""
    with Lit() as e:
        press(DOWN, held=held, wait=0.6)
    out = []
    for _, w, _c in e.rows:
        n = number(w)
        if n in order and n not in out:
            out.append(n)
    return out


# ------------------------------------------------------------------ the evening, list by list
def cost(act):
    """milliseconds of the app's main thread (and of its drawing thread) while [act] runs"""
    def used():
        p = pid(); out = sh("for t in /proc/%s/task/*; do echo $(cat $t/comm) '|' $(cat $t/stat); done" % p)
        g = lambda name: sum(sum(map(int, l.split("|", 1)[1].rsplit(")", 1)[1].split()[11:13])) for l in out.splitlines() if l.startswith(name))
        main = next((l for l in out.splitlines() if "| %s (" % p in l), "")
        return (sum(map(int, main.rsplit(")", 1)[1].split()[11:13])) if main else 0) * 10, g("RenderThread") * 10
    a = used(); act(); b = used()
    return b[0] - a[0], b[1] - a[1]


def full_screen():
    """OK on the lit channel until the picture fills the screen"""
    for _ in range(5):
        if visible("browse") != "V":
            return True
        press(OK, wait=1.6)
    return visible("browse") != "V"


def live_list():
    """the channel list of a long group: DOWN kept pressed, then pressed quickly, then UP"""
    gid, l, order = group(LONG)
    fresh(); screen("LiveActivity", "--es group " + gid, 9)
    if lit_now() is None:
        press(DOWN, wait=0.6)
    shot("live_0_open")
    with Lit() as e:
        press(DOWN, held=10, wait=0.6)
    at, odd, gaps = steps([(t, number(w)) for t, w, c in e.rows], order)
    check("channels, DOWN held 10 s: always the next channel, never back", len(at) > 40 and not odd,
          "%s · from place %s to %s%s" % (pace(gaps), at[0][1] + 1 if at else "-", at[-1][1] + 1 if at else "-", " · JUMPS " + ", ".join("%d→%d" % (a + 1, b + 1) for a, b in odd[:8]) if odd else ""))
    now = lit_now(); shot("live_1_after_held")
    check("  … and the lit channel is on the screen, whole", now is not None and number(now[0]) in order and now[1][3] <= 1068,
          "%s, at %s" % (now[0], now[1]) if now else "NOTHING IS LIT")
    check("  … and nothing moves after the button is let go", now is not None and at and order.get(number(now[0])) == at[-1][1], now[0] if now else "NOTHING IS LIT")
    first = order.get(number(now[0]), 0) if now else 0
    with Lit() as e:
        press(DOWN, times=30, held=0.03, gap=0.05, wait=0.8)
    now = lit_now(); there = order.get(number(now[0])) if now else None
    check("channels, DOWN pressed 30 times quickly: 30 channels further", there == first + 30, "from place %d to %s" % (first + 1, there + 1 if there is not None else "NOTHING IS LIT"))
    with Lit() as e:
        press(UP, held=4, wait=0.6)
    at, odd, gaps = steps([(t, number(w)) for t, w, c in reversed(e.rows)], order)
    check("channels, UP held 4 s: always the one before", len(at) > 15 and not odd, "%s%s" % (pace([-g for g in gaps]), " · JUMPS " + str(odd[:6]) if odd else ""))
    now = lit_now(); a = order.get(number(now[0]), 0) if now else 0; spent = []
    smooth("channels, DOWN held 8 s, the frames", lambda: spent.append(cost(lambda: press(DOWN, held=8, wait=0.3))))
    now = lit_now(); b = order.get(number(now[0]), 0) if now else 0; m, r = spent[0]
    line = "%d rows, %.1f ms of the app's main thread for each, %.1f ms of drawing" % (b - a, m / max(1, b - a), r / max(1, b - a))
    results.append((None, "channels, the work of one step", line)); print("INFO  channels, the work of one step   ->   " + line, flush=True)


def live_end():
    """the end of a group: held DOWN stops on the last channel; pressed again it goes round to the first"""
    gid, l, order = group(SHORT)
    fresh(); screen("LiveActivity", "--es group " + gid, 9)
    if lit_now() is None:
        press(DOWN, wait=0.6)
    with Lit() as e:
        press(DOWN, held=1.5 + len(l) * 0.09, wait=0.6)
    now = lit_now(); shot("live_2_the_end")
    at, odd, gaps = steps([(t, number(w)) for t, w, c in e.rows], order)
    check("a group of %d, DOWN held to its end: stops on the last channel" % len(l), now is not None and order.get(number(now[0])) == len(l) - 1 and not odd, now[0] if now else "NOTHING IS LIT")
    press(DOWN, wait=1.0); now = lit_now()
    check("  … DOWN pressed once more: round to the first", now is not None and order.get(number(now[0])) == 0, now[0] if now else "NOTHING IS LIT")


def nodes():
    """(its words, the middle of it) of everything on the screen, from top to bottom"""
    for _ in range(6):
        sh("rm -f /sdcard/w.xml; uiautomator dump /sdcard/w.xml"); x = sh("cat /sdcard/w.xml")
        if "<node" in x:
            break
        time.sleep(0.7)
    out = []
    for m in re.finditer(r"<node [^>]*?text=\"([^\"]+)\"[^>]*?bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", x):
        a, b, c, d = map(int, m.group(2, 3, 4, 5)); out.append((html.unescape(m.group(1)), ((a + c) // 2, (b + d) // 2)))
    return sorted(out, key=lambda n: n[1][1])


def tap(words):
    """a finger on the row with these words, the list pushed up until it is there"""
    for _ in range(25):
        n = next((n for n in nodes() if re.search(words, n[0]) and 150 < n[1][1] < 1000), None)
        if n:
            sh("input tap %d %d" % n[1]); return True
        sh("input touchscreen swipe 500 850 500 450 400"); time.sleep(0.4)
    return False


def changed_by_finger():
    """a phone or a tablet: the list pushed up by hand, a channel of this group hidden in Arrange, and back"""
    gid, l, order = group(LONG)
    if not TOUCH:
        return
    fresh(); screen("LiveActivity", "--es group " + gid, 9)
    for _ in range(12):
        sh("input touchscreen swipe 300 900 300 300 300")
    time.sleep(1.5); here = [n[0] for n in nodes() if n[0] in order and n[1][0] < 820]; shot("finger_0_pushed_up")
    screen("ArrangeActivity", wait=4); a = tap(re.escape(chosen(LONG)["category_name"].strip())); time.sleep(1.5); b = tap(r"^✓\s+1\."); time.sleep(0.8)
    sh("input keyevent 4"); time.sleep(6); there = [n[0] for n in nodes() if n[0] in order and n[1][0] < 820]; shot("finger_1_back")
    far = abs(order.get(there[0], -99) - order.get(here[0], 99)) if here and there else 999
    check("moved by hand, a channel hidden in Arrange, back: the list is where the finger left it", a and b and here and order[here[0]] > 15 and far <= 2,
          "%s → %s%s" % (here[:3], there[:3], "" if a and b else " (Arrange was not reached)"))


def changed_behind():
    """the lists are built again while this screen is open (a new day's names, Arrange): the lit channel stays"""
    gid, l, order = group(LONG)
    fresh(); screen("LiveActivity", "--es group " + gid, 9)
    if lit_now() is None:
        press(DOWN, wait=0.6)
    press(DOWN, held=3, wait=0.8); before = lit_now()
    # Arrange over it: the first channel of this very group hidden (every one after it moves up), and back
    screen("ArrangeActivity", wait=4); press(DOWN, wait=0.8)
    i = provider.cats.index(chosen(LONG))
    press(DOWN, times=i, held=0.04, gap=0.12, wait=0.6); press(OK, wait=1.6); one = lit_now(); press(OK, wait=1.0); two = lit_now(); shot("live_3_in_arrange")
    check("Arrange: OK on a channel hides it, and it stays lit", one and two and "✓" in one[0] and "✕" in two[0] and one[0].split()[-3:] == two[0].split()[-3:], "%s → %s" % (one[0] if one else "NOTHING", two[0] if two else "NOTHING"))
    sh("input keyevent 4"); time.sleep(6)
    after = lit_now(); shot("live_3_after_arrange")
    check("back from Arrange: the same channel is still lit", before and after and number(before[0]) == number(after[0]), "%s → %s" % (before[0] if before else "-", after[0] if after else "NOTHING IS LIT"))
    with Lit() as e:
        press(DOWN, held=2.5, wait=0.6)
    at, odd, gaps = steps([(t, number(w)) for t, w, c in e.rows], order)
    start = order.get(number(before[0]), 0) if before else 0
    check("  … and DOWN goes on from there", at and at[0][1] in (start, start + 1) and not odd, "from place %d: %s" % (start + 1, " ".join(str(p + 1) for _, p in at[:12])))


def groups_list():
    """the list of groups: the same way of moving"""
    gid, l, order = group(LONG)
    names = {}
    fresh(); screen("LiveActivity", "--es group " + str(provider.cats[0]["category_id"]), 9)
    if lit_now() is None:
        press(DOWN, wait=0.6)
    press(LEFT, wait=1.2); shot("groups_0_open")
    words = lambda w: re.sub(r"^🔒 ", "", w.rsplit(", Total : ", 1)[0])
    for i, c in enumerate(provider.cats):
        names.setdefault(c["category_name"].strip(), i)
    with Lit() as e:
        press(DOWN, held=3.5, wait=0.6)
    at, odd, gaps = steps([(t, words(w)) for t, w, c in e.rows], names)
    check("groups, DOWN held 3.5 s: always the next group, never back", len(at) > 12 and not odd, "%s%s" % (pace(gaps), " · JUMPS " + ", ".join("%d→%d" % (a + 1, b + 1) for a, b in odd[:8]) if odd else ""))
    with Lit() as e:
        press(DOWN, held=9, wait=0.6)
    at, odd, gaps = steps([(t, words(w)) for t, w, c in e.rows], names)
    now = lit_now(); shot("groups_1_the_end")
    check("groups, DOWN held to the end: stops on the last one, as in the channels", now is not None and names.get(words(now[0])) == len(provider.cats) - 1 and not odd,
          "%s%s" % (now[0] if now else "NOTHING IS LIT", " · JUMPS " + ", ".join("%d→%d" % (a + 1, b + 1) for a, b in odd[:8]) if odd else ""))
    press(DOWN, wait=1.0); now = lit_now()
    check("  … DOWN pressed once more: round to the first", now is not None and "Favorites" in now[0], now[0] if now else "NOTHING IS LIT")


def groups_swapped():
    """the app opened, Live TV at once, the groups: the day's fresh list (shorter) arrives while he moves down"""
    fresh(); screen("LiveActivity", "--es group " + str(provider.cats[0]["category_id"]), 9)     # the copy on the TV
    sh("am force-stop " + PKG); time.sleep(1)
    provider.wait, provider.drop = 14.0, 12
    try:
        screen("HomeActivity", wait=3.5); p0 = pid()
        screen("LiveActivity", "--es group " + str(provider.cats[0]["category_id"]), 3)
        if lit_now() is None:
            press(DOWN, wait=0.4)
        press(LEFT, wait=0.8)
        for _ in range(4):
            press(DOWN, held=4.5, wait=0.3)
        time.sleep(1); now = lit_now() if pid() == p0 else None; shot("groups_2_swapped"); c = crashed()
        check("the lists change while he is in the groups: the app stays open", bool(p0) and pid() == p0 and not c, "still open, lit: %s" % (now[0] if now else "NOTHING") if pid() == p0 and not c else "THE APP CLOSED: " + " ".join(c.split())[:420])
    finally:
        provider.wait, provider.drop = 0.0, 0


def favorites():
    """Favorites: one taken off with a held OK, then on down the list"""
    gid, l, order = group(LONG)
    favs = [s for s in l[:40]]
    fresh('<set name="favorites">%s</set>' % "".join("<string>%d</string>" % s["stream_id"] for s in favs))
    screen("LiveActivity", "--es group __fav", 9)
    if lit_now() is None:
        press(DOWN, wait=0.6)
    place = {str(s["num"]): i for i, s in enumerate(favs)}
    press(DOWN, wait=0.3); press(DOWN, wait=0.6); now = lit_now(); p0 = pid()
    gone = number(now[0]) if now else None
    press(OK, held=1.1, wait=1.5); menu = [n[0] for n in nodes()]; press(DOWN, times=3, gap=0.3, wait=0.5); press(OK, wait=2.0); shot("favorites_0_one_off")
    after = lit_now()
    check("a favorite, OK held: its menu", sum(any(w in x for x in menu) for w in ("Move  (", "Move to the top", "Move to the end", "Remove from Favorites")) == 4, " | ".join(x[:34] for x in menu[:6]))
    check("  … Remove from Favorites: its row goes", after is not None and gone and number(after[0]) != gone, "%s → %s" % (now[0] if now else "-", after[0] if after else "NOTHING IS LIT"))
    press(DOWN, wait=0.8); now = lit_now(); provider.asked.clear(); press(OK, wait=3.0)
    want = provider.by_num.get(number(now[0]) or "") if now else None
    asked = [p for _, p in provider.asked if p.startswith("/live/")]
    got = re.search(r"/(\d+)\.", asked[0]).group(1) if asked else None
    byid = {str(s["stream_id"]): s for s in provider.streams}
    check("  … then DOWN and OK: the channel that is lit opens", want is not None and got == str(want["stream_id"]), "lit: %s · opened: %s" % (now[0] if now else "-", (byid.get(got) or {}).get("name", got)))
    press(DOWN, held=6, wait=1.0); now = lit_now() if pid() == p0 else None; c = crashed()
    check("  … and DOWN held to the end: the app stays open, on the last one", pid() == p0 and not c and now is not None and place.get(number(now[0])) == len(favs) - 1,
          (now[0] if now else "NOTHING IS LIT") if pid() == p0 and not c else "THE APP CLOSED: " + " ".join(c.split())[:420])


def bounds(res):
    """where the view with this id stands on the screen (left, top, right, bottom), or None"""
    m = re.search(r"\{\w+ V\S* \S+ (-?\d+),(-?\d+)-(-?\d+),(-?\d+)[^}]*app:id/%s\}" % res, sh("dumpsys activity top"))
    return tuple(map(int, m.groups())) if m else None


class Raw:
    """the screen as it is now, to be asked for its colours"""
    def __init__(self):
        b = subprocess.run(["adb", "exec-out", "screencap"], capture_output=True, timeout=60).stdout
        self.w, self.h = struct.unpack("<II", b[:8]); self.b = b[len(b) - self.w * self.h * 4:]

    def at(self, x, y):
        i = (int(y) * self.w + int(x)) * 4; return tuple(self.b[i:i + 3])

    def part(self, l, t, r, b):
        return [self.at(l + (r - l) * i / 40, t + (b - t) * j / 24) for j in range(24) for i in range(40)]


def moving(l=0, t=0, r=None, b=None, wait=1.3):
    """is the picture in this part of the screen moving? (the part of it that changed)"""
    a = Raw(); r = r or a.w; b = b or a.h; time.sleep(wait); z = Raw()
    x, y = a.part(l, t, r - 1, b - 1), z.part(l, t, r - 1, b - 1)
    return sum(sum(abs(p - q) for p, q in zip(m, n)) > 40 for m, n in zip(x, y)) / len(x)


def words():
    """every text on the screen, in one line"""
    return "  |  ".join(" ".join(n[0].split()) for n in nodes())


def wait_words(pattern, seconds):
    """until a text is there; the texts of that moment"""
    end = time.time() + seconds; w = ""
    while time.time() < end:
        w = words()
        if re.search(pattern, w):
            return w
        time.sleep(0.5)
    return None if not re.search(pattern, w) else w


# ------------------------------------------------------------------ what came on 29 December 2026 (as on the Samsung)
def order_of_favorites():
    """Favorites: the viewer's own order"""
    gid, l, order = group(LONG); favs = l[:7]; ids = [str(s["num"]) for s in favs]; place = {n: i for i, n in enumerate(ids)}
    fresh('<set name="favorites">%s</set>' % "".join("<string>%d</string>" % s["stream_id"] for s in favs))
    screen("LiveActivity", "--es group __fav", 9)
    if TOUCH:
        W = Raw().w; plain = lambda t: " ".join(t.split()); mine = {plain(x["name"]) for x in favs}      # (the name beside the list is the picture's)
        rows = lambda: [n for n in nodes() if plain(n[0]) in mine and n[1][0] < W * 0.42]
        names = lambda: [plain(n[0]) for n in rows()]
        for _ in range(8):
            if len(rows()) >= 5:
                break
            time.sleep(1.5)
        first = names(); r = rows(); sh("input swipe %d %d %d %d 900" % (r[0][1] + r[0][1])); time.sleep(1.5); menu = words(); shot("order_0_menu"); tap("Move  \\("); time.sleep(1.2); shot("order_1_pull"); r = rows()
        sh("input draganddrop %d %d %d %d 2500" % (r[0][1] + (r[3][1][0], r[3][1][1] + 30))); time.sleep(1.5); shot("order_2_pulled"); tap_key(4, 1.2); got = names()
        want = first[1:4] + first[:1] + first[4:]
        check("a finger: a favorite held, Move, pulled three places down", "Move to the top" in menu and got == want, "%s → %s" % (first, got))
        sh("am force-stop " + PKG); time.sleep(1); screen("LiveActivity", "--es group __fav", 9); got = names()
        check("  … and it stays so after the app is closed", got == want, str(got)); return
    light_up(); press(OK, held=1.1, wait=1.5); press(OK, wait=1.0); press(DOWN, times=3, gap=0.4, wait=0.8); shot("order_0_carried"); press(OK, wait=1.2); now = lit_now()
    want = ids[1:4] + ids[:1] + ids[4:]; provider.asked.clear()
    def read():
        press(UP, held=2.0, wait=0.8); a = lit_now(); out = [number(a[0])] if a else []; out += [n for n in lit_order(place, 2.0) if n not in out]; return out
    got = read(); check("a favorite held, Move, ▼ ▼ ▼, OK: it is the fourth", now and number(now[0]) == ids[0] and got == want, " ".join(map(str, got)) + "   (was " + " ".join(ids) + ")")
    check("  … and nothing was opened by those keys", not asked_for(), ", ".join(asked_for()) or "nothing")
    # the last one to the top
    press(UP, held=2.0, wait=0.8); press(DOWN, times=6, gap=0.3, wait=0.6); last = lit_now(); press(OK, held=1.1, wait=1.5); press(DOWN, wait=0.4); press(OK, wait=1.5); want = want[-1:] + want[:-1]; got = read()
    check("  … the last one, Move to the top", last and number(last[0]) == ids[-1] and got == want, " ".join(map(str, got)))
    sh("am force-stop " + PKG); time.sleep(1); screen("LiveActivity", "--es group __fav", 9); light_up(); got = read()
    check("  … and it stays so after the app is closed", got == want, " ".join(map(str, got)))
    press(UP, held=2.0, wait=0.8); press(OK, wait=4.0); press(OK, wait=2.0); provider.asked.clear(); tap_key(19, 4.0); a = asked_for(); second = provider.by_num[want[1]]
    check("  … ▲ in full screen goes on in that order", a and a[-1] == str(second["stream_id"]), "%s (wanted %s)" % (name_of(a[-1]) if a else "NOTHING", second["name"]))


def place_of_the_clock():
    """the clock over the picture, in each corner"""
    gid, l, order = group(LONG); size = None
    for at, side, up in (("br", 1, 0), ("bl", 0, 0), ("tr", 1, 1), ("tl", 0, 1)):
        fresh('<string name="clock_at">%s</string><int name="last_channel" value="%d" /><string name="last_group">%s</string>' % (at, l[2]["stream_id"], gid))
        screen("LiveActivity", wait=8); light_up(); full = full_screen(); early = bounds("fullClock"); time.sleep(6.5); b = bounds("fullClock"); size = size or bounds("root"); shot("clock_" + at)
        ok = b and size and (b[0] > size[2] / 2) == bool(side) and (b[3] < size[3] / 2) == bool(up)
        check("the clock %s" % {"br": "bottom right", "bl": "bottom left", "tr": "top right", "tl": "top left"}[at], full and ok and (at != "bl" or early is None), "%s of %s%s" % (b, size, ", away while the channel's name is there" if at == "bl" and early is None else ""))


def reason():
    """a channel or a film that does not start: the reason on the picture, and again by itself"""
    gid, l, order = group(LONG); tell = r"Trying again in|= try again"
    def opened(sick, account=None):
        provider.sick = sick; provider.account = account or {}
        provider.asked.clear(); fresh(); screen("LiveActivity", "--es group " + gid, 9); light_up(); press(OK, wait=2.0)
        if not asked_for():
            press(OK, wait=1.0)
        return wait_words(tell, 25)
    try:
        w = opened({"live": 502}); shot("reason_0_down")
        check("a channel, the video server says 502: the reason and a count", w and "video server is down (502)" in w and "Trying again in" in w, (w or "NOTHING: " + words())[-260:])
        provider.sick = {}; t = time.time(); got = None
        while time.time() - t < 16 and not got:
            got = picture(); time.sleep(0.5)
        shot("reason_0b_back")
        check("  … the server is back: the channel comes by itself, and the words go", got and not re.search(tell, words()), "picture after %.0f s" % (time.time() - t) if got else "NO PICTURE")
        w = opened({"live": 404}); check("  … 404: off at the provider", w and "This channel is off at the provider right now" in w, (w or "NOTHING")[-200:])
        press(OK, wait=1.0); w = wait_words(tell, 25); shot("reason_1_full"); full = visible("browse") != "V"; provider.sick = {}; press(OK, wait=6.0); got = picture()
        check("  … in full screen, OK: at once", full and w and got and not re.search(tell, words()), "%s, %s" % ("full screen" if full else "THE LIST", "picture in %s ms" % got[1] if got else "NO PICTURE"))
        w = opened({"live": 403}, {"active_cons": "1", "max_connections": "1"}); shot("reason_2_in_use")
        check("  … the login is used elsewhere", w and "This login is in use on another device (1 of 1)" in w, (w or "NOTHING")[-200:])
        w = opened({"live": 403}, {"status": "Expired"}); check("  … the login has ended: said, and not asked again and again", w and "The provider says: this login is expired" in w and "= try again" in w, (w or "NOTHING")[-200:])
        w = opened({"live": "shut"}); check("  … nothing answers, and no internet either", w and "No internet on this" in w, (w or "NOTHING")[-200:])
        press(DOWN, wait=0.6); provider.sick = {}; press(OK, wait=6.0); got = picture(); check("  … another channel: its picture, no words", got and not re.search(tell, words()), "picture in %s ms" % got[1] if got else "NO PICTURE")
        film = "-n %s/.PlayerActivity --es url http://127.0.0.1:%d/movie/test/test/100001.mp4 --es title 'Test film (2017)' --es key m100001 --ez noSave true" % (PKG, PORT)
        provider.sick = {"movie": 404}; provider.account = {}; sh("logcat -b all -c; am start -W " + film); w = wait_words(tell, 25); shot("reason_3_film")
        check("a film the provider has no more: said", w and "The provider does not have this video any more" in w and "OK = try again" in w.replace("Tap", "OK"), (w or "NOTHING")[-200:])
        provider.sick = {"movie": 503}; provider.asked.clear(); sh("am force-stop " + PKG); time.sleep(1); sh("am start -W " + film); w = wait_words("Trying again in", 25); n = len(asked_for("movie")); provider.sick = {}
        if TOUCH:
            tap("video server is down")
        else:
            press(OK)
        time.sleep(4); shot("reason_4_film_on"); on = not re.search(tell, words()) and (not FILM or moving() > 0.005)
        check("  … its server is down: said once, not asked for again and again; %s: it plays" % ("a tap" if TOUCH else "OK"), w and "video server is down (503)" in w and n <= 4 and on, "%s · asked %d times · %s" % ((w or "NOTHING")[-120:], n, "it plays" if on else "IT DOES NOT PLAY"))
    finally:
        provider.sick = {}; provider.account = {}


def dash_files():
    """the listing screens' list in the app, their addresses on this machine"""
    f = OUT / "dash.m3u"; t = (REPO / "ai_sports_dashboard.m3u").read_text("utf-8"); f.write_text(t.replace("https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/main", "http://127.0.0.1:%d" % PORT), "utf-8")
    adb("push", str(f), "/data/local/tmp/dash.m3u"); d = "/data/data/" + PKG; own = sh("stat -c %U:%G " + d).strip()
    sh("cp /data/local/tmp/dash.m3u {d}/files/dash.m3u; chown {o} {d}/files/dash.m3u; restorecon {d}/files/dash.m3u".format(d=d, o=own))


def own_time():
    """a listing screen drawn in this device's own time"""
    zone = sh("getprop persist.sys.timezone").strip(); now = int(time.time())
    provider.boards = json.loads((REPO / "sports_boards.json").read_text("utf-8")); provider.boards["screen"] = [[now - 1800, 115, "الدوري الإنجليزي الممتاز", "Liverpool - Arsenal", "beIN 1 · beIN EN 1"], [now - 9000, 115, "الدوري الأردني للمحترفين - CFI", "الوحدات - الفيصلي", "الأردن الرياضية"]] + [
        [now + 3600 * k, 115, "الدوري الإسباني" if k % 2 else "كأس الاتحاد الإنجليزي", "Team %d - Other Team %d" % (k, k), "beIN %d" % k] for k in range(1, 30)]
    try:
        sh("setprop persist.sys.timezone America/Chicago"); time.sleep(1)
        fresh('<string name="boards_src">http://127.0.0.1:%d/boards.json</string>' % PORT); dash_files()
        screen("LiveActivity", "--es group __dash", 10); light_up(); press(OK, wait=4.0); shot("board_0_list"); press(OK, wait=1.8); r = Raw(); shot("board_1_full"); k = min(r.w / 1280, r.h / 720); x0, y0 = (r.w - 1280 * k) / 2, (r.h - 720 * k) / 2
        chip, row, bar = r.at(x0 + 52 * k, y0 + 60 * k), r.at(x0 + 60 * k, y0 + 90 * k), r.at(x0 + 4 * k, y0 + 692 * k); near = lambda a, b: sum(abs(p - q) for p, q in zip(a, b)) < 40
        check("Football Guide: drawn here, over its own screen", near(chip, (126, 232, 122)) and near(row, (74, 18, 24)), "the day's chip %s, the first match (on now) %s" % (chip, row))
        clock = bounds("fullClock"); check("  … the clock is not there twice", clock is None, str(clock))
        time.sleep(11); shot("board_2_next"); s = Raw(); check("  … the next page after 12 seconds", s.at(x0 + 60 * k, y0 + 90 * k) != row, "changed" if s.at(x0 + 60 * k, y0 + 90 * k) != row else "THE SAME"); bar = s.at(x0 + 4 * k, y0 + 692 * k); check("  … with its line under them", near(bar, (126, 232, 122)), str(bar))
        tap_key(19, 5.0); tap_key(19, 9.0); shot("board_3_other"); t = Raw(); check("  … a screen without matches (news) is not drawn", not near(t.at(x0 + 4 * k, y0 + 692 * k), (126, 232, 122)), "its own picture (board_3_other)")
        gid, l, order = group(LONG); fresh('<set name="favorites"><string>-1</string><string>%d</string></set>' % l[2]["stream_id"]); dash_files(); screen("LiveActivity", "--es group __fav", 10); w = words(); shot("board_4_fav")
        check("a listing screen put in Favorites is still there when the app opens again", "Football Guide" in w and l[2]["name"].strip()[:14] in w, w[:200])
    finally:
        sh("setprop persist.sys.timezone '%s'" % zone)


LISTS2 = [dict(name="strong", server="http://127.0.0.1:%d" % PORT, user="test", **{"pass": "test"}), dict(name="aroma", server="http://127.0.0.1:%d" % PORT, user="two", **{"pass": "two"})]


def two_at_once():
    """Multiview: the channel that is on goes in and out without being asked for again"""
    gid, l, order = group(LONG)
    two = '<string name="playlists">%s</string><string name="active_pl">strong</string>' % html.escape(json.dumps(LISTS2))
    half = lambda k: (lambda z: (int(z.w * (0.02 + 0.5 * k)), int(z.h * 0.25), int(z.w * (0.48 + 0.5 * k)), int(z.h * 0.75)))(Raw())
    def finger(x, y, held=None):
        z = Raw(); x, y = int(z.w * x), int(z.h * y); sh("input swipe %d %d %d %d %d" % (x, y, x, y, held) if held else "input tap %d %d" % (x, y))
    on = []         # the channel that plays when Multiview opens
    def inside(extra=""):
        fresh(two + extra); screen("LiveActivity", "--es group " + gid, 9); light_up(); tap_key(20, 0.5); tap_key(20, 0.8); press(OK, wait=6.0); full = full_screen(); time.sleep(1.5)
        on[:] = asked_for()[-1:]; provider.asked.clear(); tap_key(82, 1.5); multiview(); time.sleep(3.0); return full
    def choose():
        """a channel for the other screen, out of the list that opened"""
        if TOUCH:
            tap("USA"); time.sleep(1.5); n = next((x for x in nodes() if re.match(r"\d+\s{2,}\S", x[0]) and x[1][1] > 150), None); sh("input tap %d %d" % n[1]) if n else None; time.sleep(7)
        else:
            tap_key(20, 0.6); tap_key(23, 2.0); tap_key(23, 7.0)
    def second():
        """OK, or a tap, on the other screen"""
        finger(0.9, 0.6) if TOUCH else tap_key(23)
        time.sleep(1.5)
    def multiview():
        """Multiview in the options of the channel"""
        n = next((x for x in nodes() if x[0].strip() == "Multiview"), None)
        for _ in range(12):
            w = lit_now()
            if w and "Multiview" in w[0]:
                break
            tap_key(22, 0.4)
        if TOUCH and n:
            sh("input tap %d %d" % n[1])
        else:
            tap_key(23)
    full = inside(); a = top(); got = asked_for(); m = moving(*half(0)); w = words(); shot("multi_0_in"); mine = next((s for s in l if on and str(s["stream_id"]) == on[0]), l[2]); after = l[(l.index(mine) + 1) % len(l)]
    check("Multiview from a channel: it goes on, the provider is not asked for it again", full and a == "MultiviewActivity" and str(mine["stream_id"]) not in got and m > 0.002, "%s · asked for %s · the picture %s" % (a, ", ".join(got) or "nothing", "moves" if m > 0.002 else "STANDS (%.4f)" % m))
    check("  … the other screen: its playlist's groups are open", "aroma" in w and "group" in w, w[:160])
    provider.asked.clear(); choose(); got = [p for _, p in provider.asked if p.startswith("/live/two/")]; left, right = moving(*half(0)), moving(*half(1)); shot("multi_1_two")
    check("  … a channel for it: both pictures move", got and left > 0.002 and right > 0.002 and not [p for _, p in provider.asked if p.startswith("/live/test/")], "%s · left %.3f · right %.3f" % (", ".join(got) or "NOTHING ASKED", left, right))
    second(); shot("multi_2_big"); finger(0.3, 0.4) if TOUCH else tap_key(23); time.sleep(1.5); again = words()
    provider.asked.clear(); tap_key(4, 3.0); a = top(); got = asked_for(); m = moving(); shot("multi_3_back"); w = words()
    check("  … Back: the first channel is the whole picture, not asked for again", a == "LiveActivity" and visible("browse") != "V" and not got and m > 0.002, "%s · asked for %s · the picture %s%s" % (a, ", ".join(got) or "nothing", "moves" if m > 0.002 else "STANDS (%.4f)" % m, "" if a == "LiveActivity" else " · before Back: " + again[:120]))
    provider.asked.clear(); tap_key(19, 6.0); got = asked_for(); m = moving(); shot("multi_3b_next"); check("  … ▲: the next channel, as always", got and got[-1] == str(after["stream_id"]) and m > 0.002, "%s · %.4f" % (", ".join(name_of(g) for g in got) or "NOTHING", m))
    time.sleep(16); got = asked_for(); m = moving(); check("  … and it stays on", m > 0.002 and len(got) == 1, "asked %d times · %.4f" % (len(got), m))
    # straight in and out again, twice: nothing is asked for
    provider.asked.clear(); tap_key(82, 1.5); multiview(); time.sleep(3); tap_key(4, 1.0); a = top()
    if a == "MultiviewActivity":
        tap_key(4, 3.0)         # the first Back closed the list of the other screen
    got = [p for _, p in provider.asked if p.startswith("/live/")]; m = moving(); check("  … in again and out at once: the channel never stops", top() == "LiveActivity" and not got and m > 0.002, "%s · asked for %s · %.4f" % (top(), ", ".join(got) or "nothing", m))
    # the second one as the whole picture
    inside(); choose(); provider.asked.clear(); w = ""
    if TOUCH:       # a finger that stays on it: the whole picture at once
        finger(0.75, 0.5, held=900); time.sleep(3.5)
    else:
        sh("input keyevent --longpress 23"); time.sleep(1.5); w = words(); shot("multi_4_menu")
    if "Full screen" in w:
        tap_key(20, 0.5); tap_key(20, 0.5); tap_key(23, 3.5)
    a = top(); got = [p for _, p in provider.asked if p.startswith("/live/")]; m = moving(); shot("multi_4_second_full")
    check("  … Full screen on the second: it goes on too", a == "LiveActivity" and not got and m > 0.002, "%s · asked for %s · %.4f%s" % (a, ", ".join(got) or "nothing", m, "" if a == "LiveActivity" else " · the menu: " + w[:160]))
    provider.asked.clear(); tap_key(19, 6.0); got = [p for _, p in provider.asked if p.startswith("/live/")]; m = moving(); check("  … ▲ from there: a channel of the own list", got and got[-1].startswith("/live/test/") and m > 0.002, "%s · %.4f" % (", ".join(got) or "NOTHING", m))
    # a chip that does not take its picture along: black is seen, the channel is started there, and from then on as before
    inside('<boolean name="mv_dark" value="true" />'); time.sleep(5); mine = dict(stream_id=on[0] if on else 0); a = top(); got = asked_for(); kept = sh("cat /data/data/%s/shared_prefs/saudi1.xml" % PKG)
    check("  … a picture that stays black: the channel is started there after all", a == "MultiviewActivity" and str(mine["stream_id"]) in got and "mv_in_bad" in kept and moving(*half(0)) > 0.002, "%s · asked for %s%s" % (a, ", ".join(got) or "nothing", "" if "mv_in_bad" in kept else " · NOT KEPT"))
    # switched off: as it always was
    inside('<boolean name="mv_smooth" value="false" />'); mine = dict(stream_id=on[0] if on else 0); a = top(); got = asked_for(); shot("multi_5_off")
    check("  … Smooth Multiview off: the channel starts there, as before", a == "MultiviewActivity" and str(mine["stream_id"]) in got, "%s · asked for %s" % (a, ", ".join(got) or "nothing"))


def next_line():
    """the last minute of an episode: the next one on a small line; the card of before when it is chosen"""
    def start(extra=""):
        fresh(extra); base = "http://127.0.0.1:%d/series/test/test/" % PORT; provider.asked.clear()
        sh("am start -W -n {p}/.PlayerActivity --es url {b}500001.mp4 --es title 'Test series · S1 E1' --es key e500001 --ei sid 100001 --ez noSave true --esal nextUrls {b}500002.mp4,{b}500003.mp4 --esal nextTitles 'Test series · S1 E2,Test series · S1 E3' --esal nextKeys e500002,e500003".format(p=PKG, b=base)); time.sleep(8)
    if not FILM:
        return
    start(); early = words(); w = wait_words("Next episode", 20); n = next((x for x in nodes() if x[0].strip() == "Next episode"), None); shot("next_0_line"); size = bounds("exo_content_frame") or (0, 0, 1920, 1080)
    check("an episode's last minute: one small line, in the top corner", "Next episode" not in early and w and "E2" in w and "Play now" not in w and n and n[1][0] > 1000 and n[1][1] < 200, "%s at %s" % ((w or "NOTHING")[:80], n[1] if n else "-"))
    tap_key(20, 1.0); shot("next_1_with_bar"); time.sleep(4); tap_key(4, 1.2); gone = "Next episode" not in words(); on = moving() > 0.003 and top() == "PlayerActivity"
    check("  … Back takes it away, the episode goes on", gone and on, "%s, %s" % ("gone" if gone else "STILL THERE", "plays" if on else "DOES NOT PLAY"))
    start(); w = wait_words("Next episode", 20); provider.asked.clear()
    if TOUCH:
        sh("input tap %d %d" % next((x[1] for x in nodes() if x[0].strip() == "Next episode"), (10, 10)))
    else:
        press(OK)
    time.sleep(4); got = asked_for("series"); check("  … %s: the next episode" % ("a tap" if TOUCH else "OK"), got and got[-1] == "500002", ", ".join(got) or "NOTHING")
    start('<string name="next_style">card</string>'); w = words(); shot("next_2_card"); check("the card of before, chosen in Settings", "NEXT EPISODE" in w and "Play now" in w, w[:120])


def the_welcome():
    """the welcome: the film, the button, any key; the drawn one when it is chosen"""
    key = "Tap to start" if TOUCH else "Press OK to start"
    fresh('<string name="customer">Hasan</string>'); sh("am start -W -n %s/.HomeActivity" % PKG); t = time.time(); shot("welcome_0"); time.sleep(max(0, 3.4 - (time.time() - t))); shot("welcome_1"); w = wait_words(key, 12); time.sleep(1.5); shot("welcome_2")
    check("the app opens: the film, then the name and the button", w and key in w and "Welcome" in w, (w or "NOTHING: " + words())[:160])
    if TOUCH:
        sh("input tap 900 500")
    else:
        press(OK)
    time.sleep(2.0); w = words(); shot("welcome_3_home"); now = lit_now() if not TOUCH else True
    check("  … %s: Home" % ("a tap" if TOUCH else "OK"), key not in w and "Live TV" in w and now, "%s · lit: %s" % (w[:80], now if TOUCH else now[0] if now else "NOTHING"))
    fresh('<string name="welcome_kind">drawn</string><string name="customer">Hasan</string>'); sh("am start -W -n %s/.HomeActivity" % PKG); time.sleep(7); shot("welcome_4_drawn"); film = "TextureView" in sh("dumpsys activity top")
    if TOUCH:
        sh("input tap 900 500")
    else:
        press(OK)
    time.sleep(2.5); w = words(); shot("welcome_5_home"); check("the drawn welcome, chosen in Settings, and Home after it", not film and "Live TV" in w, "%s · %s" % ("THE FILM" if film else "no film", w[:80]))


def the_switches():
    """Settings: every new line is there, and changes"""
    fresh(); screen("SettingsActivity", wait=5); light_up(); found = {}
    for k, sec in enumerate(("Live TV", "Movies and Series", "Picture", "General", "App")):
        w = settings_words(sec); found.update({x: 1 for x in ("Where the clock stands", "Smooth Multiview", "Next episode", "Welcome", "Sound of the welcome") if x in w}); shot("settings_%d" % k)
    check("Settings: the new lines are there", len(found) == 5, ", ".join(found))


# ------------------------------------------------------------------ what came on 30 December 2026 (as on the Samsung)
def java_hash(t):
    h = 0
    for c in t:
        h = (31 * h + ord(c)) & 0xFFFFFFFF
    return "%x" % h


PL = java_hash("http://127.0.0.1:%d" % PORT)       # the name this pretend playlist's things are kept under


def kept(name, value):
    return '<string name="%s">%s</string>' % (name, html.escape(value if isinstance(value, str) else json.dumps(value, ensure_ascii=False)))


def left_off(who=""):
    """a film and an episode left in the middle"""
    now = int(time.time() * 1000); u = "http://127.0.0.1:%d/" % PORT
    l = [{"k": "m100005", "t": "The Long Road", "p": "", "u": u + "movie/test/test/100005.mp4", "pos": 61000, "dur": 5400000, "s": 0, "at": now},
         {"k": "e500003", "t": "Lost Village · S1 E3", "p": "", "u": u + "series/test/test/500003.mp4", "pos": 62000, "dur": 2700000, "s": 100001, "at": now - 5000}]
    return kept(who + "resume_" + PL, l) + '<long name="%spos_%s_m100005" value="61000" /><long name="%spos_%s_e500003" value="62000" />' % (who, PL, who, PL)


WELCOME = "Tap to start|Press OK to start|المس للبدء|اضغط OK للبدء"


def home(extra="", then="Live TV"):
    """the app opens as the viewer opens it, past the welcome; the texts of what comes after it"""
    fresh(extra); screen("HomeActivity", wait=5); w = wait_words(WELCOME, 14)
    if w:
        time.sleep(1.0); sh("input tap 900 500") if TOUCH else press(OK)
    time.sleep(3.0); w = wait_words(then, 12); time.sleep(0.8); light_up()
    return w or ""


def at(pattern):
    """the middle of a text on the screen"""
    return next((n[1] for n in nodes() if re.search(pattern, n[0])), None)


def go_to(pattern, keys, hold=False):
    """OK on a tile of Home: the finger on it, or the remote's keys from Live TV"""
    if TOUCH:
        p = at(pattern)
        if not p:
            return False
        sh("input touchscreen swipe %d %d %d %d %d" % (*p, *p, 900 if hold else 60))
    else:
        for k in keys:
            press(k, wait=0.25)
        press(OK, held=1.1 if hold else 0.06)
    return True


def tap_on(pattern):
    p = at(pattern)
    if p:
        sh("input tap %d %d" % p); time.sleep(0.8)
    return bool(p)


def home_lines():
    """Home: what waits behind each tile, and OK kept pressed goes on at once"""
    gid, l, order = group(LONG); a, b = l[3], l[8]
    more = left_off() + '<string name="history">%d,%d</string><int name="last_channel" value="%d" />' % (a["stream_id"], b["stream_id"], a["stream_id"])
    w = home(more); time.sleep(4); w = words(); shot("home_lines_0")
    check("the tiles say what waits: the film, the episode, the channel", "The Long Road" in w and "1h 28m left" in w and "S1 E3" in w and "43 min left" in w and (TOUCH or "Hold OK" in w), w[:420])
    go_to("^Movies$", [RIGHT], hold=True); time.sleep(6); t = top(); w = words(); shot("home_lines_1_film")
    check("OK kept pressed on Movies: the film goes on, nothing is asked", t == "PlayerActivity" and "Start over" not in w and provider.asked[-1][1].startswith("/movie/") or t == "PlayerActivity" and any(x[1].startswith("/movie/") for x in provider.asked[-40:]), "%s · %s" % (t, w[:120]))
    sh("input keyevent 4"); time.sleep(1.2)
    if top() == "PlayerActivity":
        sh("input keyevent 4"); time.sleep(1.2)
    light_up(); check("Back: Home again", top() == "HomeActivity", top())
    screen("HomeActivity", wait=2); light_up()
    if not TOUCH:
        press(LEFT, wait=0.2, times=3, gap=0.2)
    go_to("^Live TV$", [], hold=True); time.sleep(1.8); w = words(); shot("home_lines_2_last")
    check("OK kept pressed on Live TV: the last channels", "Last channels" in w, w[:200]); sh("input keyevent 4"); time.sleep(0.8)


PEOPLE = [{"id": "o1", "n": "Omar", "c": 1, "kid": 0, "t": 1}, {"id": "k1", "n": "Layla", "c": 2, "kid": 1, "t": 2}]


def pin(v):
    time.sleep(1.0); sh("input text " + v); time.sleep(0.6); tap_on("^OK$"); time.sleep(1.5)


def who_is_watching():
    """who is watching: each with his own things, and children"""
    gid, l, order = group(LONG); fav = "".join("<string>%d</string>" % s["stream_id"] for s in l[:3]); provider.kids = True
    try:
        more = kept("profiles", PEOPLE) + kept("pin", "1234") + left_off() + '<set name="favorites">%s</set><set name="uo1.favorites"><string>%d</string></set>' % (fav, l[5]["stream_id"])
        w = home(more, "Who is watching"); shot("people_0_who")
        check("the app asks who is watching", all(x in w for x in ("Who is watching?", "Family", "Omar", "Layla", "Add")) and top() == "WhoActivity", w[:200])
        if TOUCH:
            tap_on("^Omar$")
        else:
            press(RIGHT, wait=0.3); press(OK)
        time.sleep(3.0); w = words(); shot("people_1_omar")
        check("Omar's Home: his name, and nothing of the others", top() == "HomeActivity" and ("Omar" in w or TOUCH and "O" in w.split("  |  ")) and "The Long Road" not in w, w[:200])
        screen("LiveActivity", "--es group __fav", 8); w = words(); shot("people_2_fav")
        check("his own favorites", l[5]["name"].strip() in w or str(l[5]["num"]) in w.split("  |  "), w[:200])
        sh("am start -W -n %s/.WhoActivity" % PKG); time.sleep(2.5); light_up()
        if TOUCH:
            tap_on("^Layla$")
        else:
            press(RIGHT, wait=0.3); press(OK)
        time.sleep(1.0); screen("HomeActivity", wait=3); w = words(); shot("people_3_child")
        check("a child's Home", ("Layla" in w or TOUCH) and "Who is watching?" in w and "Sports today" not in w and "Playlists" not in w and "Search" in w, w[:240])
        screen("LiveActivity", wait=9); w = words(); shot("people_4_child_live"); names = [x for x in w.split("  |  ") if re.search("KIDS|MBC 3|SPACETOON|CARTOON|DISNEY|NICK|BOOMERANG|BLIPPI|MAJID", x, re.I)]
        check("a child's channels", len(names) >= 4, w[:300])
        if TOUCH:
            tap_on("KIDS")
        else:
            press(LEFT, wait=1.0)
        time.sleep(1.2); w = words(); shot("people_5_child_groups"); check("and no other group", "Favorites" in w and "KIDS" in w and chosen(LONG)["category_name"].strip() not in w, w[:300])
        screen("VodActivity", wait=8); w = words(); shot("people_6_child_films"); check("films: only what is for children", "KIDS MOVIES" in w.upper() and "أفلام أطفال" in w and "Shelf 0" not in w and "Downloads" not in w, w[:300])
        screen("HomeActivity", wait=3); light_up()
        if TOUCH:
            tap_on("^Settings$")
        else:
            press(DOWN, wait=0.3, times=3, gap=0.3); press(RIGHT, wait=0.3, times=4, gap=0.3); press(OK)
        time.sleep(1.5); w = words(); shot("people_7_pin"); check("Settings ask a child for the PIN", "enter the PIN" in w, w[:200])
        pin("9999"); a = top(); w1 = words()
        if "enter the PIN" not in w1:
            screen("HomeActivity", wait=2); light_up()
            if TOUCH:
                tap_on("^Settings$")
            else:
                press(DOWN, wait=0.3, times=3, gap=0.3); press(RIGHT, wait=0.3, times=4, gap=0.3); press(OK)
            time.sleep(1.2)
        pin("1234"); b = top(); shot("people_8_settings"); check("a wrong one does not open them, the right one does", a == "HomeActivity" and b == "SettingsActivity", "%s → %s" % (a, b))
        w = settings_words("Profiles"); shot("people_9_profiles"); check("Settings: the people", all(x in w for x in ("Omar", "Layla", "Add a profile", "Change who is watching", "What children may see")), w[:400])
    finally:
        provider.kids = False


def settings_words(section, rows=12):
    """the rows of one section of Settings, scrolled to the end"""
    if top() != "SettingsActivity":
        screen("SettingsActivity", wait=4)
    light_up(); seen = []
    if TOUCH:
        for _ in range(4):
            n = next((x for x in nodes() if x[0].strip().endswith(section) and x[1][0] < 700), None)
            if n:
                sh("input tap %d %d" % n[1]); break
            sh("input touchscreen swipe 200 850 200 350 300"); time.sleep(0.5)
        time.sleep(1.0)
        for _ in range(4):
            seen += [n[0] for n in nodes()]; sh("input touchscreen swipe 1300 850 1300 350 300"); time.sleep(0.7)
        for _ in range(4):      # and back to its top
            sh("input touchscreen swipe 1300 350 1300 900 200"); time.sleep(0.3)
    else:
        for _ in range(14):
            now = lit_now()
            if now and section in now[0]:
                break
            press(DOWN, wait=0.35)
        press(RIGHT, wait=0.5)
        for k in range(rows):
            if k % 4 == 0:
                seen += [n[0] for n in nodes()]
            press(DOWN, wait=0.2)
        seen += [n[0] for n in nodes()]; press(LEFT, wait=0.4)
    return "  |  ".join(dict.fromkeys(" ".join(x.split()) for x in seen))


def the_extras():
    """the settings of 30 December: they are there, and they do what they say"""
    want = {"Live TV": ("The app opens on", "Loaded before it starts"), "Movies and Series": ("Play the next episode by itself", "Ask before resuming"), "Picture": ("Subtitle size", "Subtitle color", "Subtitle background", "Motion"), "General": ("Test the connection", "Language", "Clock"), "Profiles": ("Family", "Add a profile")}
    fresh(); screen("SettingsActivity", wait=5)
    for sec, rows in want.items():
        w = settings_words(sec); shot("extras_" + sec.split()[0].lower()); check("Settings, %s: the new lines" % sec, all(x in w for x in rows), ", ".join(x for x in rows if x not in w) + " missing in: " + w[:260] if any(x not in w for x in rows) else "all there")
    gid, l, order = group(LONG); one = '<int name="last_channel" value="%d" />' % l[3]["stream_id"]
    w = home(one + kept("start_on", "live"), "."); time.sleep(4); shot("extras_opens_live"); check("the app opens on Live TV", top() == "LiveActivity", top())
    fresh(one + kept("start_on", "last")); screen("HomeActivity", wait=9); shot("extras_opens_last"); check("the app opens on the last channel, without the welcome", top() == "LiveActivity", top())
    w = home('<boolean name="h24" value="true" />' + kept("motion", "light")); shot("extras_h24"); check("the clock in 24 hours", re.search(r"(^|\|  )\d\d:\d\d(  \||$)", w) and not re.search(r"\d:\d\d [AP]M", w), w[:160])
    fresh(kept("sub_size", "l") + kept("sub_color", "yellow")); screen("SettingsActivity", wait=4); w = settings_words("Picture"); check("the subtitles as chosen", "Large" in w and "Yellow" in w, w[:300])
    w = settings_words("General"); t = tap_on("^Test the connection$"); w = wait_words("Check the internet|Good for|provider does not|provider is slow", 40); shot("extras_test"); check("the test of the connection says something", w, (w or "NOTHING: " + words())[:200])


def typed_on_the_phone():
    """typing from the phone: a code beside the search box, and what is written there stands in the box"""
    provider.typing = True; more = kept("test_site", "http://127.0.0.1:%d" % PORT)
    asked = lambda since: [x[1] for x in provider.asked if x[0] >= since and x[1].startswith("/api/type")]
    try:
        fresh(more); screen("LiveActivity", wait=14)
        if not TOUCH:
            press(DOWN, wait=0.6)       # a finger of the test before: a TV's remote knows no finger, and nothing is lit under one
        t0 = time.time(); screen("SearchActivity", wait=6); w = words(); shot("type_0")
        if TOUCH:
            check("a phone or a tablet has its own keyboard: no code", "Or type on your phone" not in w and not asked(t0), w[:160]); return
        check("a code to scan stands beside the search box", "Or type on your phone" in w and "saudi1tv.uk/t/abc234" in w, w[:200])
        provider.typed = {"v": "jordan", "n": 1, "e": 0}; time.sleep(3.0); w = words(); shot("type_1"); check("what is written on the phone stands in the box", "jordan" in w and "Or type on your phone" in w, w[:200])
        provider.typed = {"v": "nbc", "n": 2, "e": 0}; time.sleep(3.0); provider.typed = {"v": "nbc", "n": 3, "e": 1}; w = wait_words(r"[1-9]\d* channels", 25) or words(); time.sleep(1.0); w = words(); shot("type_2"); n = len(asked(0)); time.sleep(3.0); x = lit_now()
        check("Done on the phone: the light is on the first result, and the code has gone", "NBC" in w and "Or type on your phone" not in w and x and "NBC" in x[0] and "EditText" not in x[2] and len(asked(0)) == n, "%s · %s" % (x, w[:200]))
        # written and Done in one go: never to the results of the words before
        sh("input keyevent 4"); time.sleep(1.0); screen("LiveActivity", wait=2.0); press(DOWN, wait=0.6); screen("SearchActivity", wait=6); provider.typed = {"v": "jordan", "n": 1, "e": 0}; time.sleep(4.0); provider.typed = {"v": "nbc", "n": 2, "e": 1}; seen = []
        for _ in range(12):
            x = look(); seen.append(x[0] if x else "-"); time.sleep(0.3)
        shot("type_2b"); check("written and Done in one go: straight to the new results", "NBC" in seen[-1] and not any("Jordan" in y for y in seen), " · ".join(dict.fromkeys(seen))[:200])
        screen("LiveActivity", wait=8); light_up(); press(LEFT, wait=1.0); go = next((x for x in nodes() if "Search channels" in x[0]), None)
        if go:
            sh("input tap %d %d" % go[1]); time.sleep(3.0); w = words(); shot("type_3"); seen = "Or type on your phone" in w; provider.typed = {"v": "cnbc", "n": 1, "e": 1}; time.sleep(4.0); w = words(); shot("type_4")
            check("the search inside Live TV too", seen and "CNBC" in w and "Or type on your phone" not in w, w[:260])
        provider.typing = False; t0 = time.time(); fresh(more); screen("SearchActivity", wait=6); w = words(); shot("type_5"); check("the site does not answer: no code, and the box as it always was", "Or type on your phone" not in w and "Search channels" in w and asked(t0), w[:160])
    finally:
        provider.typing = False


def two_at_once():
    """Search opened while Live TV is still loading for the first time: the lists are asked for once, and what is written is found"""
    lists = lambda since: [x[0] for x in provider.asked if x[0] >= since and x[1] == "/player_api.php?get_live_streams"]
    provider.wait = 20.0
    try:
        t0 = time.time(); fresh(); screen("LiveActivity", wait=1.5); screen("SearchActivity", wait=3.0); sh("input text nbc"); w = wait_words(r"[1-9]\d* channels", 70); shot("twice"); q = lists(t0); n = sum(x < q[0] + 19 for x in q) if q else 0
        check("Search beside a Live TV that is still loading: found, and the lists were asked for once", w and n == 1, "asked %d times · %s" % (n, (w or words())[:160]))
        left = sh("ls /data/data/%s/files | grep -c '^live_streams.*tmp$'" % PKG).strip(); check("  … and nothing half loaded is left behind", left == "0", left)
    finally:
        provider.wait = 0.0


def start_bar():
    """the options over the picture (OK, then down), the light on "From the start" when it is there"""
    if visible("browse") == "V":
        light_up()
    full_screen(); press(OK, wait=1.4); press(DOWN, wait=1.2); w = words()
    if "From the start" not in w:
        return w
    for _ in range(14):
        x = lit_now(); x = x[0] if x else ""
        if "From the start" in x:
            return "From the start"
        press(RIGHT if "Search" in x or not x else LEFT, wait=0.6)
    return "NOT REACHED: " + w[:160]


def the_whole_programme():
    """a programme opened late from its start: where its copy ends the rest goes on, until the channel itself is caught up with"""
    gid, l, order = group(LONG); a = l[4]; sid = a["stream_id"]; provider.keeps = {sid}; provider.told = 0
    if not COPY:
        check("no ffmpeg here: nothing to play", True); return
    shifts = lambda since: [x[1] for x in provider.asked if x[0] >= since and x[1].startswith("/timeshift")]
    began = lambda p: calendar.timegm(time.strptime(p.split("/")[5], "%Y-%m-%d:%H-%M")) - 10800
    def late(mins):
        """the player as "From the start" opens it, on a programme that began [mins] minutes ago and goes on for an hour"""
        s0 = int(time.time()) // 60 * 60 - mins * 60; u = "http://127.0.0.1:%d/timeshift/test/test/%d/%s/%d" % (PORT, mins + 5, time.strftime("%Y-%m-%d:%H-%M", time.gmtime(s0 + 10800)), sid); t0 = time.time()
        screen("PlayerActivity", "--es url %s.ts --es url2 %s.m3u8 --es key a%d --es title Match --ez noSave true --ei oldc %d --el olds %d --el olde %d" % (u, u, sid, sid, s0, s0 + (mins + 60) * 60), wait=7); return s0, t0
    def to_end(mins):
        """to the last seconds of a piece of [mins] minutes: a minute at a time, then ten seconds at a time"""
        for _ in range(mins - 1):
            sh("input keyevent 90"); time.sleep(0.9)
        for _ in range(4):
            sh("input keyevent 22"); time.sleep(0.9)
    def next_one(t0, old, secs=75):
        """the first address asked for after [t0] that is not one of [old]"""
        end = time.time() + secs
        while time.time() < end:
            q = [x for x in shifts(t0) if x not in old]
            if q or top() != "PlayerActivity":
                return q[0] if q else ""
            time.sleep(1.0)
        return ""
    def right(old):
        """▶ once, and the address asked for because of it (a phone's own Android keeps the first key for itself)"""
        for _ in range(3):
            t = time.time(); sh("input keyevent 22"); x = next_one(t, old, 5)
            if x:
                return x
        return ""
    try:
        provider.behind = 5; now = int(time.time()) // 60 * 60; provider.grid = (now - 720) % 1800
        fresh('<int name="last_channel" value="%d" /><string name="last_group">%s</string>' % (sid, gid)); screen("LiveActivity", wait=16)
        if TOUCH:
            s0, t0 = late(12)
        else:           # through the button itself
            o = start_bar(); t0 = time.time(); press(OK); time.sleep(8); s0 = now - 720; check("From the start is there", o == "From the start", o[:160])
        q = shifts(t0); mv = moving(); shot("whole_0"); check("12 minutes late: the copy plays from the programme's start", top() == "PlayerActivity" and q and began(q[0]) == s0 and mv > 0.002, "%s · %s · %.4f" % (top(), q[:2], mv))
        to_end(provider.gave.get(q[0], 7) if q else 7); n = provider.gave.get(q[0], 0) if q else 0; provider.behind = 0; t1 = time.time(); shot("whole_1_end"); x = next_one(t1, q); time.sleep(6); mv = moving(); shot("whole_2_next")
        check("  … where it ends the rest is asked for, from the minute it had reached", x and began(x) == s0 + n * 60, "%s · %d minutes on, wanted %d" % (x, (began(x) - s0) // 60 if x else -1, n))
        check("  … and it goes on by itself", top() == "PlayerActivity" and mv > 0.002, "%s · %.4f" % (top(), mv))
        t2 = time.time(); to_end(provider.gave.get(x, 5))
        for _ in range(70):
            if top() != "PlayerActivity":
                break
            time.sleep(1.0)
        q = [y for y in shifts(t2) if y != x]; shot("whole_3_live"); check("caught up with the channel: the channel itself, live", top() == "LiveActivity" and not q, "%s · %s" % (top(), q[:2]))
        # only as a list: asked for longer, and on at the same second
        provider.sick["timeshift"] = 404; provider.behind = 5; s0, t0 = late(12); q = shifts(t0); n = provider.gave.get(q[-1], 0) if q else 0; mv = moving(); check("refused as a file: as a list, and it plays", len(q) >= 2 and q[-1].endswith(".m3u8") and mv > 0.002, "%s · %.4f" % ([y[-30:] for y in q[:3]], mv))
        to_end(n); provider.behind = 0; t1 = time.time(); x = next_one(t1, q); time.sleep(6); mv = moving(); shot("whole_4_list"); g = [y[1] for y in provider.asked if y[0] >= t1 and y[1].startswith("/copy/")]
        check("  … the longer list, on at the same second", x.endswith(".m3u8") and began(x) == s0 and "/copy/0.ts" not in g and "/copy/%d.ts" % n in g and mv > 0.002 and top() == "PlayerActivity", "%s · %s · %.4f" % (x, g[:4], mv))
        sh("input keyevent 4"); time.sleep(1.0)
        if top() == "PlayerActivity":
            sh("input keyevent 4"); time.sleep(1.5)
        # a copy that cannot be jumped in: asked for from there, never from the beginning again
        provider.sick.pop("timeshift"); provider.ranges = False; s0, t0 = late(12); q = shifts(t0); x = right(q); time.sleep(6); mv = moving(); shot("whole_5_jump")
        check("a copy without parts: a jump asks for it from the next minute", x and began(x) == s0 + 60 and mv > 0.002 and top() == "PlayerActivity", "%s · %.4f · %s" % (x, mv, top()))
        screen("LiveActivity", wait=3); s0, t0 = late(12); q = shifts(t0); x = right(q); time.sleep(3); t2 = time.time(); sh("input keyevent 21"); time.sleep(7); q = shifts(t2); mv = moving(); shot("whole_6_back")
        check("  … and back over the edge of that piece: the minute before it", x and began(x) == s0 + 60 and q and began(q[-1]) == s0 and mv > 0.002, "%s · %s · %.4f" % (x, q[:2], mv))
    finally:
        provider.keeps = set(); provider.sick.pop("timeshift", None); provider.behind = None; provider.ranges = True; provider.grid = 0


def from_the_start():
    """a programme from its start, only on a channel the provider keeps"""
    gid, l, order = group(LONG); a, b = l[4], l[6]; provider.keeps = {a["stream_id"]}; provider.told = 0
    shifts = lambda since: [x[1] for x in provider.asked if x[0] >= since and x[1].startswith("/timeshift")]
    def start_of(sid, back=0):
        now = time.time(); e = [x for x in provider.guide(sid)["epg_listings"] if int(x["start_timestamp"]) <= now][-1 - back]
        return time.strftime("%Y-%m-%d:%H-%M", time.gmtime(int(e["start_timestamp"]) + 10800))
    bar = start_bar
    try:
        t0 = time.time(); fresh('<int name="last_channel" value="%d" /><string name="last_group">%s</string>' % (a["stream_id"], gid)); screen("LiveActivity", wait=16)
        check("the provider's own list was asked which channels it keeps", provider.told >= 2, "%d lists" % provider.told)
        if TOUCH:
            screen("GuideActivity", wait=8); shot("start_guide"); check("nothing played by itself", not shifts(t0), "nothing asked for"); return
        o = bar(); shot("start_0_bar"); check("a channel it keeps: From the start stands after Search", o == "From the start", o[:200])
        t0 = time.time(); want = start_of(a["stream_id"]); press(OK); time.sleep(7); t = top(); q = shifts(t0); shot("start_1_plays"); p = q[0].split("/") if q else [""] * 7
        check("it plays from the programme's start, in the provider's own clock (three hours ahead)", t == "PlayerActivity" and p[5:7] == [want, "%d.ts" % a["stream_id"]], "%s · %s · wanted %s" % (t, q[:2], want))
        check("  … and the channel has let go of its own connection (one is all many accounts have)", provider.lines == 0, "%d still open" % provider.lines)
        sh("input keyevent 4"); time.sleep(1.0)
        if top() == "PlayerActivity":
            sh("input keyevent 4"); time.sleep(1.5)
        check("Back: the channel", top() == "LiveActivity", top())
        # the days before: the channel's own guide (the right arrow), above what is on
        if visible("browse") == "V":
            light_up()
        full_screen(); press(RIGHT, wait=4.0); x0 = lit_now(); shot("start_6_guide"); press(UP, wait=1.0, times=16, gap=0.4); x = lit_now(); shot("start_7_days"); m = re.search(r"C%d old (\d+)" % a["num"], x[0] if x else "")
        want = time.strftime("%Y-%m-%d:%H-%M", time.gmtime(int(time.time()) // 1800 * 1800 - 3600 - 1800 * int(m.group(1)) + 10800)) if m else "?"; t0 = time.time(); press(OK); time.sleep(7); q = shifts(t0); p = q[0].split("/") if q else [""] * 7
        check("the days before stand above what is on, and OK plays one from its start to its end", x0 and "program" in x0[0] and m and int(m.group(1)) > 12 and top() == "PlayerActivity" and p[4:6] == ["40", want], "%s · %s · %s · wanted %s" % (x0[0] if x0 else "", x[0] if x else "", q[:2], want))
        sh("input keyevent 4"); time.sleep(1.0)
        if top() == "PlayerActivity":
            sh("input keyevent 4"); time.sleep(1.5)
        # the provider gives its copy only as HLS
        provider.sick["timeshift"] = 404; time.sleep(6); o = bar(); t0 = time.time(); press(OK); time.sleep(8); q = shifts(t0); shot("start_2_hls"); check("refused as TS: asked for as HLS, and it plays", len(q) >= 2 and q[0].endswith(".ts") and q[1].endswith(".m3u8") and any(x[0] >= t0 and x[1] == "/live/a/b/1.ts" for x in provider.asked), str([x[-24:] for x in q[:4]]))
        provider.sick.pop("timeshift")
        # a programme that has ended, in the TV Guide
        provider.told = 0; fresh('<int name="last_channel" value="%d" /><string name="last_group">%s</string>' % (a["stream_id"], gid)); screen("LiveActivity", wait=16); screen("GuideActivity", wait=8); light_up(); press(LEFT, wait=1.2); x = lit_now(); shot("start_3_guide"); want = start_of(a["stream_id"], 1); press(OK, wait=1.5); w = words(); shot("start_4_asks")
        check("an ended programme asks: from the start, or the channel", "Watch it from the start" in w and "Watch the channel now" in w, "%s · %s" % (x[0] if x else "", w[-200:]))
        t0 = time.time(); press(OK); time.sleep(7); q = shifts(t0); p = q[0].split("/") if q else [""] * 7; check("and plays from its start", top() == "PlayerActivity" and p[5] == want, "%s · %s · wanted %s" % (top(), q[:2], want))
        # a channel it does not keep
        sh("am force-stop " + PKG); fresh('<int name="last_channel" value="%d" /><string name="last_group">%s</string>' % (b["stream_id"], gid)); provider.told = 0; screen("LiveActivity", wait=16); o = bar(); shot("start_5_other"); check("a channel it does not keep: nothing new", o != "From the start" and "Search" in o and "Multiview" in o, o[:300])
    finally:
        provider.keeps = set(); provider.sick.pop("timeshift", None)


def shared_with_others():
    """the people and their things go between the customer's devices, each to its own person"""
    gid, l, order = group(LONG); ids = [s["stream_id"] for s in l]; now = int(time.time() * 1000)
    def put(k, v, t=0):
        provider.kv[k] = {"k": k, "t": now - 60000 + t if v is not None else int(time.time() * 1000), "v": v, "at": int(time.time() * 1000)}
    def held():
        x = sh("cat /data/data/%s/shared_prefs/saudi1.xml" % PKG); one = lambda k: re.search(r'<set name="%s">(.*?)</set>' % re.escape(k), x, re.S); txt = re.search(r'<string name="profiles">(.*?)</string>', x, re.S)
        return {"favorites": set(re.findall(r"<string>(-?\d+)</string>", (one("favorites") or [0, ""])[1])), "omar": set(re.findall(r"<string>(-?\d+)</string>", (one("ua1b2c3.favorites") or [0, ""])[1])),
                "profiles": html.unescape(txt.group(1)) if txt else "", "resume": 'name="ua1b2c3.resume_' in x}
    try:
        provider.kv = {}
        # as the Samsung writes them (its own exchange, tried on its bench)
        put("profiles#a1b2c3", '{"id":"a1b2c3","n":"Omar","c":1,"kid":0,"t":%d}' % (now - 90000)); put("profiles#d4e5f6", '{"id":"d4e5f6","n":"\u0644\u064a\u0644\u0649","c":2,"kid":1,"t":%d}' % (now - 80000), 5)
        put("ua1b2c3.favorites#%d" % ids[5], "1"); put("favorites#%d" % ids[2], "1")
        put("ua1b2c3.resume_%s#m100005" % PL, '{"k":"m100005","t":"The Long Road","p":"","u":"http:\\/\\/127.0.0.1:%d\\/movie\\/test\\/test\\/100005.mp4","pos":61000,"dur":5400000,"s":0,"at":%d}' % (PORT, now - 60000)); put("ua1b2c3.pos_%s_m100005" % PL, '{"t":"l","v":61000}')
        site = kept("test_site", "http://127.0.0.1:%d" % PORT); home(site + "<set name=\"favorites\"><string>%d</string></set>" % ids[0]); time.sleep(12); h = held()
        check("the people came from the other device", "Omar" in h["profiles"] and "\u0644\u064a\u0644\u0649" in h["profiles"] and h["resume"], h["profiles"][:260])
        check("each one's favorites in their own place", h["favorites"] == {str(ids[0]), str(ids[2])} and h["omar"] == {str(ids[5])}, "%s · Omar %s" % (h["favorites"], h["omar"]))
        check("this device's favorite went to the others", (provider.kv.get("favorites#%d" % ids[0]) or {}).get("v") == "1" and not any(k.startswith("ua1b2c3.favorites#%d" % ids[0]) for k in provider.kv), ", ".join(k for k in provider.kv if "favorites" in k))
        sh("am force-stop " + PKG); screen("HomeActivity", wait=5); w = wait_words(WELCOME, 14)
        if w:
            time.sleep(1.0); sh("input tap 900 500") if TOUCH else press(OK)
        w = wait_words("Who is watching", 14) or words(); shot("sync_0_who"); check("the app opened again asks who is watching", "Omar" in w and "\u0644\u064a\u0644\u0649" in w, w[:200])
        if TOUCH:
            tap_on("^Omar$")
        else:
            press(RIGHT, wait=0.3); press(OK)
        time.sleep(3.0); w = words(); shot("sync_1_omar"); check("Omar goes on with his film here", "The Long Road" in w, w[:300])
        # a favorite of Omar's, put here: it goes out under his name only
        screen("LiveActivity", "--es group %s" % gid, 9); light_up(); press(DOWN, wait=0.5, times=3, gap=0.4) if not TOUCH else None; x = lit_now()
        if TOUCH:
            p = at(re.escape(l[3]["name"].strip()[:12])); sh("input swipe %d %d %d %d 900" % (p + p)) if p else None
        else:
            press(OK, held=1.0)
        time.sleep(9.0); h = held(); shot("sync_2_fav"); new = h["omar"] - {str(ids[5])}
        check("a favorite put here goes out under his name, and to nobody else", len(new) == 1 and (provider.kv.get("ua1b2c3.favorites#" + "".join(new)) or {}).get("v") == "1" and "favorites#" + "".join(new) not in provider.kv and h["favorites"] == {str(ids[0]), str(ids[2])}, "%s · %s · %s" % (x[0] if x else "", new, h))
        (OUT / "sync_kv.json").write_text(json.dumps(provider.kv, ensure_ascii=False, indent=0), "utf-8")
        # taken away on the other device: here it is the first one again, and his things are not given to anybody
        put("profiles#a1b2c3", None); screen("HomeActivity", wait=12); screen("HomeActivity", wait=4); w = words(); h = held(); shot("sync_3_gone")
        check("Omar taken away on the other device: here it is the first one again", "Omar" not in h["profiles"] and h["favorites"] == {str(ids[0]), str(ids[2])} and "Omar" not in w, "%s · %s" % (h, w[:160]))
    finally:
        provider.kv = None


def smaller_posters():
    """a shelf's posters come in the size they are drawn in, the list's own when there is none"""
    provider.tmdb = True
    try:
        fresh(); sh("rm -rf /data/data/%s/cache/img" % PKG); t0 = time.time(); screen("VodActivity", wait=9); shot("posters"); got = [x[1] for x in provider.asked if x[0] >= t0 and x[1].startswith("/t/p/")]
        big = [x for x in got if "w600" in x]; small = [x for x in got if "w600" not in x]; miss = {x.rsplit("/", 1)[1] for x in small if int(re.sub(r"\D", "", x.rsplit("/", 1)[1])) % 5 == 0}
        check("the posters come in the size they are drawn in", len(small) >= 6 and all("/w185/" in x or "/w342/" in x or "/w500/" in x for x in small), ", ".join(sorted(set(x.split("/")[3] for x in got))) + " · %d small, %d as listed" % (len(small), len(big)))
        own = {x.rsplit("/", 1)[1] for x in big}       # (the row under the screen's edge may still be on its way)
        check("  … where that one is missing, the list's own", {"0.jpg", "5.jpg"} <= own <= miss, "%s / %s" % (sorted(miss)[:5], sorted(own)[:5]))
    finally:
        provider.tmdb = False


def in_arabic():
    """the whole app in Arabic: every screen, and what is still in English on it"""
    gid, l, order = group(LONG); a, b = l[3], l[8]; provider.kids = True
    try:
        more = kept("ui_lang", "ar") + '<boolean name="ar_miss" value="true" />' + left_off() + '<string name="history">%d,%d</string><int name="last_channel" value="%d" /><set name="favorites"><string>%d</string></set>' % (a["stream_id"], b["stream_id"], a["stream_id"], b["stream_id"])
        w = home(more, "البث المباشر"); time.sleep(3); w = words(); shot("ar_0_home")
        check("Home in Arabic", all(x in w for x in ("البث المباشر", "أفلام", "مسلسلات", "دليل البرامج", "الإعدادات")) and "Live TV" not in w and "The Long Road" in w, w[:420])
        for name, cls, extra, wait, must in (("live", "LiveActivity", "", 9, "تشغيل"), ("films", "VodActivity", "", 8, "متابعة المشاهدة"), ("series", "VodActivity", "--ez series true", 7, "مسلسلات"), ("guide", "GuideActivity", "", 7, None), ("matches", "SportsActivity", "", 6, "مباريات اليوم"), ("search", "SearchActivity", "", 5, "3 أحرف"), ("arrange", "ArrangeActivity", "", 5, "الترتيب"), ("who", "WhoActivity", "", 3, "من يشاهد؟")):
            screen(cls, extra, wait); w = words(); shot("ar_" + name)
            if must:
                check("in Arabic: " + name, must in w, w[:260])
        screen("LiveActivity", wait=8)
        if not TOUCH:
            light_up(); press(OK); time.sleep(1.5); press(OK); time.sleep(1.2); shot("ar_live_now"); press(DOWN); time.sleep(1.2); shot("ar_live_options"); w = words(); check("in Arabic: the options over the picture", "الوضع الليلي" in w, w[:260])
        screen("SettingsActivity", wait=4)
        for sec in ("الحساب", "البث المباشر", "الأفلام والمسلسلات", "الصورة", "عام", "الملفات الشخصية", "التطبيق"):
            w = settings_words(sec); shot("ar_set_%d" % len(w))
        out = sh("logcat -d SAUDI:W '*:S'"); miss = sorted(set(re.findall(r"ar miss: (.*)", out))); results.append((None, "still in English (names stay as they are)", " ¦ ".join(miss)[:6000]))
        print("      still in English: " + " ¦ ".join(miss)[:6000], flush=True)
        fresh(kept("ui_lang", "ar")); screen("SettingsActivity", wait=4); settings_words("عام"); t = tap_on("العربية"); time.sleep(3); w = words(); shot("ar_back"); check("and back to English, at the same place in Settings", top() == "SettingsActivity" and "Settings" in w and "Time zone" in w, "%s · %s" % (top(), w[:200]))
    finally:
        provider.kids = False


def over_the_picture():
    """the list over the picture (full screen, ◀): it stays as long as he moves in it"""
    gid, l, order = group(LONG)
    fresh('<int name="last_channel" value="%d" /><string name="last_group">%s</string>' % (l[0]["stream_id"], gid))
    screen("LiveActivity", wait=8); touch = TOUCH
    if lit_now() is None:
        press(DOWN, wait=0.6)
    whole = full_screen()
    press(LEFT, wait=1.2); seen = visible("browse") if whole else "no full screen"; shot("over_0_open")
    with Lit() as e:
        press(DOWN, held=15, wait=0.4)
    at, odd, gaps = steps([(t, number(w)) for t, w, c in e.rows], order); still = visible("browse"); shot("over_1_after_15s")
    check("the list over the picture, DOWN held 15 s: it stays, always the next channel", seen == "V" and still == "V" and len(at) > 60 and not odd,
          "%s · the list %s%s%s" % (pace(gaps), "is there" if still == "V" else "HAS GONE", " · JUMPS " + str([(a + 1, b + 1) for a, b in odd[:6]]) if odd else "",
                                    "" if at and seen == "V" else " · opened: %s, rows lit: %s" % (seen, [w[:30] for t, w, c in e.rows[:4]])))
    if not touch:
        return
    time.sleep(14)      # gone by itself, as it should
    away = visible("browse") != "V"; press(LEFT, wait=1.0); t0 = time.time(); gone_at = None if away and visible("browse") == "V" else -1
    while time.time() - t0 < 20 and gone_at is None:
        sh("input touchscreen swipe 300 900 300 420 350")
        if visible("browse") != "V":
            gone_at = time.time() - t0; break
    shot("over_2_finger")
    check("the list over the picture, moved with the finger for 20 s: it stays", gone_at is None, "it stayed" if gone_at is None else "IT WENT AWAY after %d s" % gone_at)


def tv_guide():
    """the TV guide (channels down, time across)"""
    gid, l, order = group(LONG)
    fresh('<string name="last_group">%s</string>' % gid)
    screen("LiveActivity", "--es group " + gid, 8); screen("GuideActivity", wait=6); shot("guide_0_open")
    whose = lambda w: (re.match(r"C(\d+) ", w) or [0, None])[1]
    with Lit() as e:
        press(DOWN, held=8, wait=0.8)
    at, odd, gaps = steps([(t, whose(w)) for t, w, c in e.rows], order)
    other = [w for t, w, c in e.rows if whose(w) is None]
    now = lit_now(); shot("guide_1_after_held")
    check("TV guide, DOWN held 8 s: always the next channel, never away", len(at) > 15 and not odd and now is not None and whose(now[0]) in order,
          "%s · now lit: %s%s%s" % (pace(gaps), now[0][:50] if now else "NOTHING", " · JUMPS " + ", ".join("%d→%d" % (a + 1, b + 1) for a, b in odd[:8]) if odd else "", " · WENT TO: " + " | ".join(other[:4]) if other else ""))


def guide_hours():
    """the TV guide, along the hours: ▶ past the edge of the screen and ◀ back, on the same channel"""
    gid, l, order = group(LONG)
    fresh('<string name="last_group">%s</string>' % gid)
    screen("LiveActivity", "--es group " + gid, 8); screen("GuideActivity", wait=6)
    what = lambda w: re.match(r"C(\d+) program (\d+)", w)
    press(DOWN, times=3, gap=0.25, wait=0.8); a = lit_now(); m = what(a[0]) if a else None
    press(RIGHT, times=12, gap=0.35, wait=1.0); b = lit_now(); n = what(b[0]) if b else None; shot("guide_2_hours_on")
    check("TV guide, ▶ 12 times: 12 programs on, the same channel", m and n and n.group(1) == m.group(1) and int(n.group(2)) == int(m.group(2)) + 12, "%s → %s" % (a[0] if a else "-", b[0] if b else "NOTHING IS LIT"))
    press(DOWN, times=2, gap=0.3, wait=0.8); c = lit_now(); o = what(c[0]) if c else None
    check("  … ▼ ▼: two channels down, in the same hour", n and o and int(o.group(1)) == int(n.group(1)) + 2 and o.group(2) == n.group(2), c[0] if c else "NOTHING IS LIT")
    press(LEFT, times=5, gap=0.35, wait=1.0); e = lit_now(); q = what(e[0]) if e else None
    check("  … ◀ 5 times: 5 programs back", o and q and q.group(1) == o.group(1) and int(q.group(2)) == int(o.group(2)) - 5, e[0] if e else "NOTHING IS LIT")
    press(UP, times=5, gap=0.3, wait=0.8); f = lit_now(); r = what(f[0]) if f else None
    press(UP, wait=0.8); g = lit_now()
    check("  … ▲ to the first channel, ▲ again: the group's name", r and r.group(1) == str(l[0]["num"]) and g and "▾" in g[0], "%s, then %s" % (f[0] if f else "NOTHING", g[0] if g else "NOTHING"))


def arrange():
    """Arrange: the groups on the left, the channels of one on the right"""
    fresh(); screen("LiveActivity", "--es group " + str(provider.cats[0]["category_id"]), 8); screen("ArrangeActivity", wait=4); press(DOWN, wait=0.8)
    names = {c["category_name"].strip(): i for i, c in enumerate(provider.cats)}
    clean = lambda w: re.sub(r"^\S+\s{3}", "", w).split("   ")[0].strip()
    with Lit() as e:
        press(DOWN, held=6, wait=0.6)
    at, odd, gaps = steps([(t, clean(w)) for t, w, c in e.rows], names); shot("arrange_0_groups")
    check("Arrange, the groups, DOWN held 6 s: always the next one", len(at) > 20 and not odd, "%s%s" % (pace(gaps), " · JUMPS " + ", ".join("%d→%d" % (a + 1, b + 1) for a, b in odd[:8]) if odd else ""))
    i = provider.cats.index(chosen(LONG))
    press(LEFT, wait=1.0)
    now = lit_now(); here = names.get(clean(now[0])) if now else None
    if here is None:
        check("Arrange, the channels, DOWN held 8 s: always the next one", False, "NOTHING IS LIT"); return
    if i != here:
        press(DOWN if i > here else UP, times=abs(i - here), held=0.04, gap=0.12, wait=0.8)
    press(OK, wait=1.8)
    place = lambda w: (re.search(r"(\d+)\.  ", w) or [0, None])[1]
    with Lit() as e:
        press(DOWN, held=8, wait=0.6)
    at, odd, gaps = steps([(t, place(w)) for t, w, c in e.rows], {str(k): k for k in range(1, 2000)}); shot("arrange_1_channels")
    check("Arrange, the channels, DOWN held 8 s: always the next one", len(at) > 25 and not odd, "%s%s" % (pace(gaps), " · JUMPS " + ", ".join("%d→%d" % (a, b) for a, b in odd[:8]) if odd else ""))


def one_channel():
    """full screen, ▶: the channel's own guide, a list of its programs"""
    gid, l, order = group(LONG)
    fresh('<int name="last_channel" value="%d" /><string name="last_group">%s</string>' % (l[0]["stream_id"], gid))
    screen("LiveActivity", wait=8)
    if lit_now() is None:
        press(DOWN, wait=0.6)
    full_screen(); press(RIGHT, wait=2.0); shot("one_0_open")
    n = lambda w: (re.search(r"program (\d+)", w) or [0, None])[1]
    with Lit() as e:
        press(DOWN, held=3, wait=0.6)
    at, odd, gaps = steps([(t, n(w)) for t, w, c in e.rows], {str(i): i for i in range(60)}); now = lit_now(); shot("one_1_after_held")
    check("a channel's own guide, DOWN held 3 s: always the next program", len(at) > 15 and not odd and now is not None and n(now[0]), "%s · now lit: %s%s" % (pace(gaps), now[0][:60] if now else "NOTHING", " · JUMPS " + str(odd[:6]) if odd else ""))


def movies():
    """Movies: the groups on the left, then the posters"""
    fresh(); screen("LiveActivity", "--es group " + str(provider.cats[0]["category_id"]), 8); screen("VodActivity", wait=8); shot("movies_0_open")
    n = lambda w: (re.search(r"Shelf (\d+)", w) or [0, None])[1]
    if lit_now() is None:
        press(DOWN, wait=0.6)
    with Lit() as e:
        press(DOWN, held=6, wait=0.6)
    at, odd, gaps = steps([(t, n(w)) for t, w, c in e.rows], {"%03d" % i: i for i in range(MOVIE_GROUPS)}); now = lit_now()
    check("Movies, the groups, DOWN held 6 s: always the next one", len(at) > 20 and not odd and now is not None, "%s · now lit: %s%s" % (pace(gaps), now[0][:40] if now else "NOTHING", " · JUMPS " + ", ".join("%d→%d" % (a, b) for a, b in odd[:8]) if odd else ""))
    press(OK, wait=3.0); press(RIGHT, wait=1.2); shot("movies_1_posters")
    f = lambda w: (re.search(r"Film \d+-(\d+)", w) or [0, None])[1]
    with Lit() as e:
        press(DOWN, held=6, wait=0.6)
    at = [(t, int(f(w))) for t, w, c in e.rows if f(w)]; hops = [b[1] - a[1] for a, b in zip(at, at[1:]) if b[1] != a[1]]; now = lit_now(); shot("movies_2_after_held")
    row = max(set(hops), key=hops.count) if hops else 0; gaps = [b[0] - a[0] for a, b in zip(at, at[1:]) if b[1] != a[1]]
    check("Movies, the posters, DOWN held 6 s: always the row below", len(hops) > 15 and row > 1 and all(h == row for h in hops) and now is not None,
          "%s, %d a row · now lit: %s%s" % (pace(gaps), row, now[0][:40] if now else "NOTHING", "" if all(h == row for h in hops) else " · ODD MOVES " + str([h for h in hops if h != row][:8])))
    last = f(now[0]) if now else None
    press(DOWN, wait=1.5); now = lit_now(); first = f(now[0]) if now else None; shot("movies_3_round")
    check("  … held to the end it stops on the last row; pressed again, round to the first", last and int(last) >= MOVIES - row and first and int(first) < max(row, 1), "%s, then %s" % (last, first if now else "NOTHING IS LIT"))


def watching():
    """Live TV: a channel opens, full screen, changing channels, back to the list, another group"""
    gid, l, order = group(LONG)
    fresh(); screen("LiveActivity", "--es group " + gid, 9); light_up()
    press(DOWN, times=3, gap=0.2, wait=0.8); now = lit_now(); i = order.get(number(now[0]), -1) if now else -1
    provider.asked.clear(); press(OK, wait=6.0); got = asked_for(); pic = picture(); shot("watch_0_list")
    check("Live TV, OK: the lit channel opens" + (" and its picture comes" if LIVE else ""), i >= 0 and got and got[0] == str(l[i]["stream_id"]) and (not LIVE or (pic and pic[0].strip() == l[i]["name"].strip())),
          "lit: %s · opened: %s · %s" % (now[0] if now else "NOTHING", name_of(got[0]) if got else "NOTHING", "picture in %s ms" % pic[1] if pic else "no picture"))
    press(OK, wait=2.0); full = visible("browse") != "V"; shot("watch_1_full")
    check("  … OK again: full screen", full, "full screen" if full else "THE LIST IS STILL THERE")
    provider.asked.clear(); tap_key(19, 5.0); a = asked_for(); provider.asked.clear(); tap_key(20, 3.5); tap_key(20, 5.0); b = asked_for()
    check("  … ▲ the next channel, ▼ ▼ the two before it", a and b and a[-1] == str(l[i + 1]["stream_id"]) and b[-1] == str(l[i - 1]["stream_id"]), "%s, then %s" % (name_of(a[-1]) if a else "NOTHING", name_of(b[-1]) if b else "NOTHING"))
    sh("input keyevent 4"); time.sleep(2.0); now = lit_now(); shot("watch_2_back")
    check("  … Back: the list, on the channel that plays", visible("browse") == "V" and now is not None and order.get(number(now[0])) == i - 1, now[0] if now else "NOTHING IS LIT")
    press(LEFT, wait=1.2); g0 = lit_now(); open_ = visible("groupsPanel"); press(RIGHT, wait=1.5); now = lit_now()
    check("  … ◀ the groups, on this one; ▶ back on the same channel", open_ == "V" and g0 and "Total : %d" % len(l) in g0[0] and now and order.get(number(now[0])) == i - 1, "%s, then %s" % (g0[0] if g0 else "NOTHING", now[0] if now else "NOTHING IS LIT"))
    nx = provider.cats[(provider.cats.index(chosen(LONG)) + 1) % len(provider.cats)]; nl = {str(s["num"]) for s in provider.groups[str(nx["category_id"])]}
    press(LEFT, wait=1.2); press(DOWN, wait=0.6); press(OK, wait=2.0); now = lit_now(); shot("watch_3_next_group")
    check("  … ◀ ▼ OK: the next group opens, on a channel of its own", now is not None and number(now[0]) in nl and visible("groupsPanel") != "V", "%s: %s" % (nx["category_name"], now[0] if now else "NOTHING IS LIT"))
    f = now[0] if now else ""; press(OK, held=1.1, wait=2.0); now = lit_now()
    check("  … OK held: the star of a favorite", now is not None and number(now[0]) == number(f) and "♥" in now[0], now[0] if now else "NOTHING IS LIT")
    press(LEFT, wait=1.0); press(LEFT, wait=1.0); g0 = lit_now(); press(OK, wait=1.8); now = lit_now()
    check("  … and it is in Favorites", g0 and "Favorites" in g0[0] and now is not None and number(now[0]) == number(f), "%s: %s" % (g0[0] if g0 else "NOTHING", now[0] if now else "NOTHING IS LIT"))


def back_to_it():
    """on a channel, another one looked for in other groups, Back held: Back again is on the channel that plays"""
    # owner, 26 Dec 2026: "on Fox Soccer I start looking for another channel, stop, hold Back and stay on Fox Soccer; when
    # I press Back again the selection must be on Fox Soccer, not where I stopped looking"
    gid, l, order = group(LONG); k = 6; mine, after = l[k], l[k + 1]
    fresh('<int name="last_channel" value="%d" /><string name="last_group">%s</string>' % (mine["stream_id"], gid))
    screen("LiveActivity", wait=8); light_up(); whole = full_screen()

    def on_it():
        now = lit_now(); return now is not None and number(now[0]) == str(mine["num"]), now[0] if now else "NOTHING IS LIT"

    def look_elsewhere():
        """the groups, three further down, OK, and five channels down in that one"""
        press(LEFT, wait=1.2); press(DOWN, times=3, gap=0.25, wait=0.6); press(OK, wait=1.8); press(DOWN, times=5, gap=0.2, wait=0.7)
        return (lit_now() or ["NOTHING IS LIT"])[0]

    sh("input keyevent 4"); time.sleep(2.0); there = look_elsewhere(); shot("back_0_elsewhere")
    provider.asked.clear(); press(BACK, held=0.8, wait=1.8); full = visible("browse") != "V"; new = asked_for(); shot("back_1_held")
    check("Another channel looked for in another group, Back held: full screen, the channel goes on", whole and full and not new,
          "he had stopped at %s%s%s" % (there, "" if full else " · THE LIST IS STILL THERE", " · opened " + name_of(new[0]) if new else ""))
    sh("input keyevent 4"); time.sleep(2.0); ok, saw = on_it(); shot("back_2_on_it")
    check("  … Back again: the light is on the channel that plays", ok, saw)
    look_elsewhere(); press(BACK, held=0.8, wait=1.8); provider.asked.clear(); tap_key(19, 4.0); a = asked_for()
    check("  … ▲ after a held Back: the one after it in its own group", a and a[-1] == str(after["stream_id"]), name_of(a[-1]) if a else "NOTHING")
    tap_key(20, 4.0); press(LEFT, wait=1.4); there = look_elsewhere(); sh("input keyevent 4"); time.sleep(1.6); away = visible("browse") != "V"
    press(LEFT, wait=1.6); ok, saw = on_it(); shot("back_3_over")
    check("  … the list over the picture, another group, Back, ◀: on the channel that plays", away and ok, "from %s to %s" % (there, saw))
    sh("input keyevent 4"); time.sleep(1.5); sh("input keyevent 4"); time.sleep(2.0)       # the list
    press(LEFT, wait=1.0); press(LEFT, wait=1.0)
    for _ in range(4):
        now = lit_now()
        if now and "Search" in now[0]:
            break
        press(DOWN, wait=0.6)
    press(OK, wait=2.0); sh("input text CNBC"); time.sleep(3.0); hits = {str(s["num"]) for s in provider.streams if "cnbc" in s["name"].lower()}; now = None
    for _ in range(4):
        press(DOWN, wait=1.0); now = lit_now()
        if now and number(now[0]) in hits:
            break
        if visible("liveSearch") == "V" and (now is None or "CNBC" == now[0].strip()):
            sh("input keyevent 111"); time.sleep(0.8)
    found = now[0] if now else "NOTHING IS LIT"; press(BACK, held=0.8, wait=1.8); full = visible("browse") != "V"
    sh("input keyevent 4"); time.sleep(2.0); ok, saw = on_it(); shot("back_4_search")
    check("  … looked for with Search, Back held, Back: on the channel that plays", full and ok and visible("liveSearch") != "V", "from %s%s to %s" % (found, "" if full else " (THE LIST STAYED)", saw))


def listing_channel():
    """one of the repo's own listing screens as a channel of the provider's group (COUPANG PPV LISTING)"""
    # owner, 26 Dec 2026: "make a channel, coupang ppv listing: which match is on it, without saying which channel"
    h = json.loads((REPO / "xtream/strong/hidden_live.json").read_text("utf-8")); row = next((s for s in h["streams"] if s.get("url")), None)
    if row is None:
        return check("a listing screen in a provider's group", False, "NONE IN THE LISTS")
    cat = str(row["category_id"]); here = "http://127.0.0.1:%d" % PORT; code = 0
    for c in here:
        code = (31 * code + ord(c)) & 0xffffffff
    mine = {"cats": [c for c in h["cats"] if str(c["category_id"]) == cat], "streams": [dict(s, stream_icon="") for s in h["streams"] if str(s["category_id"]) == cat]}
    for s in mine["streams"]:
        if s.get("url"):
            s["url"] = here + "/stream/" + s["url"].rsplit("/", 1)[1]
    fresh('<set name="gs_%x"><string>%s</string></set>' % (code, cat))
    f = OUT / "group.json"; f.write_text(json.dumps(mine), "utf-8"); adb("push", str(f), "/data/local/tmp/group.json"); d = "/data/data/" + PKG
    own = sh("stat -c %U:%G " + d).strip(); to = "%s/files/new_groups_%x.json" % (d, code)
    sh("cp /data/local/tmp/group.json {t}; chown {o} {t}; chmod 660 {t}; restorecon {t}".format(t=to, o=own))
    screen("LiveActivity", "--es group " + cat, 12); light_up(); shot("listing_0_group"); now = lit_now()
    for _ in range(4):
        if now and row["name"] in now[0]:
            break
        press(UP, wait=0.8); now = lit_now()
    check("The group's first line is the listing", now is not None and row["name"] in now[0], now[0] if now else "NOTHING IS LIT")
    nums = [number(now[0]) if now else None]
    for _ in range(3):
        press(DOWN, wait=0.7); n = lit_now(); nums.append(number(n[0]) if n else None)
    check("  … each channel of the group has a number of its own", None not in nums and len(set(nums)) == 4, ", ".join(map(str, nums)))
    press(UP, times=3, gap=0.4, wait=0.8)
    provider.asked.clear(); press(OK, wait=14.0); pic = picture(); shot("listing_1_opened"); got = asked_for()
    files = [p for _, p in provider.asked if p.startswith("/stream/")]
    check("  … OK: its own screen plays, the provider is not asked", pic and pic[0].strip() == row["name"] and not got and len(files) > 1,
          "%s · asked for %s%s" % ("picture in %s ms" % pic[1] if pic else "NO PICTURE", ", ".join(files[:2]) or "NOTHING", " · AND THE PROVIDER FOR " + got[0] if got else ""))
    press(OK, wait=3.0); full = visible("browse") != "V"; shot("listing_2_full")
    check("  … OK again: full screen", full, "full screen" if full else "THE LIST IS STILL THERE")
    provider.asked.clear(); tap_key(20, 4.0); tap_key(19, 4.0); a = asked_for(); shot("listing_3_after")
    check("  … ▲ ▼ go on to the channels beside it", bool(a), ", ".join(a) or "NOTHING")


def search_in_live():
    """Live TV's own search: typed, ▼, OK, and out of it again"""
    gid, l, order = group(LONG)
    fresh(); screen("LiveActivity", "--es group " + gid, 9); light_up()
    press(DOWN, times=2, gap=0.2, wait=0.5); was = lit_now(); press(LEFT, wait=1.0); press(LEFT, wait=1.0)
    for _ in range(4):
        now = lit_now()
        if now and "Search" in now[0]:
            break
        press(DOWN, wait=0.6)
    press(OK, wait=2.0); sh("input text CNBC"); time.sleep(3.0)
    hits = {str(s["num"]) for s in provider.streams if "cnbc" in s["name"].lower()}; now = None
    for _ in range(4):          # the TV's keyboard may be over the results
        press(DOWN, wait=1.0); now = lit_now()
        if now and number(now[0]) in hits:
            break
        if visible("liveSearch") == "V" and (now is None or "CNBC" == now[0].strip()):
            sh("input keyevent 111"); time.sleep(0.8)
    shot("inside_0_found")
    provider.asked.clear(); press(OK, wait=4.0); got = asked_for(); want = provider.by_num.get(number(now[0]) or "") if now else None
    check("Live TV's search: CNBC is found, ▼ OK opens the lit one", want is not None and number(now[0]) in hits and got and got[0] == str(want["stream_id"]), "lit: %s · opened: %s" % (now[0] if now else "NOTHING", name_of(got[0]) if got else "NOTHING"))
    sh("input keyevent 4"); time.sleep(2.0); now = lit_now(); shot("inside_1_out")
    check("  … Back: the group again, with a channel of it lit", visible("liveSearch") != "V" and now is not None and number(now[0]) in order, "%s (before the search: %s)" % (now[0] if now else "NOTHING IS LIT", was[0] if was else "-"))


def guide_ok():
    """the TV guide's own keys: OK on what is on now, OK on a later program, a day on, another group"""
    gid, l, order = group(LONG)
    fresh('<string name="last_group">%s</string>' % gid)
    screen("LiveActivity", "--es group " + gid, 8); screen("GuideActivity", wait=6); light_up()
    what = lambda w: re.match(r"C(\d+) program (\d+)", w)
    press(DOWN, times=2, gap=0.3, wait=1.0); press(RIGHT, times=2, gap=0.3, wait=0.8); a = lit_now(); press(OK, wait=1.8); on = [n[0] for n in nodes()]; shot("guide_3_later")
    check("TV guide, OK on a later program: remind me / record", a and any("Remind me" in x for x in on) and any("Record it" in x for x in on), "%s: %s" % (a[0] if a else "NOTHING", " | ".join(x[:40] for x in on[:4])))
    press(OK, wait=1.8); now = lit_now()
    check("  … chosen: its mark, and the light is still on it", now and a and "⏰" in now[0] and a[0] in now[0], now[0] if now else "NOTHING IS LIT")
    day = lambda: next((n[0] for n in nodes() if re.match(r"(Mon|Tue|Wed|Thu|Fri|Sat|Sun) \d", n[0])), "")
    d0 = day(); sh("input keyevent 90"); time.sleep(1.2); d1 = day(); one = lit_now(); sh("input keyevent 89"); time.sleep(1.2); d2 = day(); two = lit_now()
    check("  … ⏩ a day on, ⏪ back", d0 and d1 and d0.split("  ")[0] != d1.split("  ")[0] and d2 == d0 and one and two and what(two[0].replace("⏰ ", "")), "%s → %s → %s, lit: %s" % (d0, d1, d2, two[0] if two else "NOTHING"))
    press(LEFT, times=2, gap=0.35, wait=0.8); now = lit_now(); m = what(now[0]) if now else None
    provider.asked.clear(); press(OK, wait=7.0); got = asked_for(); shot("guide_4_opened")
    check("  … OK on what is on now: its channel opens", m and got and got[-1] == str(provider.by_num[m.group(1)]["stream_id"]) and top() == "LiveActivity", "%s · opened: %s (%s)" % (now[0] if now else "NOTHING", name_of(got[-1]) if got else "NOTHING", top()))
    screen("GuideActivity", wait=5); light_up(); tap_key(82, 1.5); on = []
    for _ in range(6):
        on = [n[0] for n in nodes()]
        if "Group" in on:
            break
        time.sleep(1.0)
    for _ in range(4):
        tap_key(20, 0.3)
    shot("guide_5_choose"); tap_key(23, 3.0)
    title = next((n[0] for n in nodes() if n[0].startswith("▾")), ""); now = lit_now(); m = what(now[0].replace("⏰ ", "")) if now else None; shot("guide_5_group")
    g = next((c for c in provider.cats if c["category_name"].strip() in title), None); nums = {str(s["num"]) for s in provider.groups[str(g["category_id"])]} if g else set()
    check("  … MENU, another group: its channels", "Group" in on and m and (m.group(1) in nums or not g), "%s: %s" % (title, now[0] if now else "NOTHING IS LIT"))


def arrange_saves():
    """Arrange: a channel carried to another place, a group to the top; Live TV shows it so, and after a restart too"""
    gid, l, order = group(SHORT); name = chosen(SHORT)["category_name"].strip(); i = provider.cats.index(chosen(SHORT))
    fresh(); screen("LiveActivity", "--es group " + gid, 9); light_up()
    first = [str(s["num"]) for s in l]
    screen("ArrangeActivity", wait=4); press(DOWN, wait=0.8); press(DOWN, times=i, held=0.04, gap=0.12, wait=0.6); g = lit_now()
    press(OK, wait=1.6); one = lit_now(); press(OK, held=1.1, wait=1.5); menu = [n[0] for n in nodes()]
    press(OK, wait=1.0); press(DOWN, times=3, gap=0.4, wait=0.8); shot("saves_0_carried"); press(OK, wait=1.2); four = lit_now()
    check("Arrange, a channel held, Move, ▼ ▼ ▼, OK: it is the fourth", g and name in g[0] and one and any("Move to the top" in x for x in menu) and four and re.search(r"\b4\.  ", four[0]) and four[0].split("  ")[-1] == one[0].split("  ")[-1],
          "%s: %s → %s" % (g[0] if g else "NOTHING", one[0] if one else "NOTHING", four[0] if four else "NOTHING IS LIT"))
    press(LEFT, wait=1.0); press(OK, held=1.1, wait=1.5); press(DOWN, wait=0.4); press(OK, wait=1.5); g = lit_now(); shot("saves_1_group_up")
    sh("input keyevent 4"); time.sleep(6); light_up()
    want = first[1:4] + first[:1] + first[4:]
    press(LEFT, wait=1.2); press(LEFT, wait=0.8); seen = []
    for _ in range(4):
        press(DOWN, wait=0.6); w = lit_now(); seen.append(w[0].rsplit(", Total", 1)[0] if w else "NOTHING")
        if w and name in w[0]:
            break
    check("  … its group moved to the top: first of the groups in Live TV", g and name in g[0] and seen and name in seen[-1] and len(seen) <= 3, " · ".join(seen))
    press(OK, wait=1.8); top_ = lit_now(); got = [number(top_[0])] if top_ else []; got += [n for n in lit_order(order, 1.4 + len(l) * 0.08) if n not in got]; shot("saves_2_in_live")
    check("  … and the channels are in the new order in Live TV", got == want, " ".join(got) + ("" if got == want else "   WANTED " + " ".join(want)))
    sh("am force-stop " + PKG); time.sleep(1.5); screen("LiveActivity", "--es group " + gid, 9); light_up()
    top_ = lit_now(); got = [number(top_[0])] if top_ else []; got += [n for n in lit_order(order, 1.4 + len(l) * 0.08) if n not in got]
    check("  … and after the app is closed and opened again", got == want, " ".join(got) + ("" if got == want else "   WANTED " + " ".join(want)))


def saved_order():
    """what a viewer saved: his own order, the groups that came after it, and a list that comes short for a while"""
    # owner, 26 Dec 2026: "you broke the lists, and what was saved" - for nine minutes 161 of Strong's groups were missing,
    # and whoever moved a group in that time saved an order without them
    global PREFS
    host = "strong.1saifsaudi.workers.dev"; d = "/data/data/" + PKG; was = PREFS        # Strong under its own name
    sh("umount /system/etc/hosts; cp /system/etc/hosts /data/local/tmp/hosts; echo '127.0.0.1 %s' >> /data/local/tmp/hosts; chmod 644 /data/local/tmp/hosts; "
       "chcon u:object_r:system_file:s0 /data/local/tmp/hosts; mount -o bind /data/local/tmp/hosts /system/etc/hosts" % host)
    arr = json.loads((REPO / "xtream/strong/owner_arrange.json").read_text("utf-8")); full = json.loads((REPO / "xtream/strong/hidden_live.json").read_text("utf-8"))
    for s in full["streams"]:
        s["stream_icon"] = ""
    # three channels a group are enough here (not the title lines he hides: a group with nothing else is not shown)
    seen, off = {}, set(map(str, arr["hidden_channels"])); full["streams"] = [s for s in full["streams"] if str(s["stream_id"]) not in off]
    full["streams"] = [s for s in full["streams"] if seen.setdefault(str(s["category_id"]), []).append(1) or len(seen[str(s["category_id"])]) <= 3]; full["copies"] = []
    names = {str(c["category_id"]): c["category_name"].strip() for c in provider.cats + full["cats"]}; names.update({k: v.strip() for k, v in arr["names"].items()})
    main = [str(c["category_id"]) for c in provider.cats]; tail = [str(c["category_id"]) for c in full["cats"]]; every = arr.get("everyone", [])
    pos = {g: i for i, g in enumerate(arr["order"])}
    in_order = iter(sorted([g for g in main + tail if g in pos], key=pos.get)); all_ = [next(in_order) if g in pos else g for g in main + tail]
    # a group he hid every channel of is not shown either (SPORT HD VIP)
    left = lambda g: g in seen if g in tail else any(str(c["stream_id"]) not in off for c in provider.groups[g])
    want = [names[g] for g in all_ if g not in arr["hidden"] and (g in main or g in arr["shown"]) and left(g)]

    def put(name, o):
        f = OUT / "put.json"; f.write_text(json.dumps(o), "utf-8"); adb("push", str(f), "/data/local/tmp/put.json"); own = sh("stat -c %U:%G " + d).strip(); to = "%s/files/%s" % (d, name)
        sh("cp /data/local/tmp/put.json {t}; chown {o} {t}; chmod 660 {t}; restorecon {t}".format(t=to, o=own))

    def walk(tag):
        """the names of the groups from the top to the end, as they take the light"""
        screen("LiveActivity", "--es group " + main[0], 12); light_up(); press(LEFT, wait=1.4); press(UP, held=2.5, wait=0.8); shot(tag + "_top")
        with Lit() as e:
            press(DOWN, held=3 + len(want) * 0.09, wait=0.6)
        shot(tag + "_end"); out = []; known = set(names.values())
        for _, w, _c in e.rows:
            n = re.sub(r"^🔒 ", "", w.rsplit(", Total : ", 1)[0]).strip()
            if n in known and n not in out:
                out.append(n)
        return out

    def differs(got, wanted):
        i = next((i for i, (a, b) in enumerate(zip(got + [""] * len(wanted), wanted)) if a != b), len(wanted))
        return "%d groups, the last: %s" % (len(got), got[-1] if got else "NOTHING") + ("" if got == wanted else "   AT %d: %s, WANTED %s (%d)" % (i + 1, (got + ["-"] * 999)[i], (wanted + ["-"] * 999)[i], len(wanted)))

    try:
        PREFS = PREFS.replace("127.0.0.1", host)
        fresh(); put("owner_arrange_strong.json", arr); put("hidden_live_strong.json", full); got = walk("saved_0_everyone")
        check("Strong's groups for a viewer who arranged nothing: the owner's order" + (", %s last" % names[every[0]] if every else ""), got == want, differs(got, want))
        # his own order, from before the backup groups and the group for everyone came
        late = {g for g in arr["order"] if g in every or (g in main and re.search("BACKUP|ʙᴀᴄᴋᴜᴘ", names.get(g, "")))}
        mine = ('<string name="go_strong">%s</string>' % html.escape(json.dumps([g for g in arr["order"] if g not in late]))
                + "".join('<set name="%s">%s</set>' % (k, "".join("<string>%s</string>" % g for g in v)) for k, v in
                          (("gs_strong", [g for g in arr["shown"] if g not in every]), ("gh_strong", arr["hidden"]))))
        fresh(mine); put("owner_arrange_strong.json", arr); put("hidden_live_strong.json", full); got = walk("saved_1_his")
        check("  … with an order of his own, saved before %d of the groups came: they stand beside their own ones" % len(late), len(late) > 3 and got == want, differs(got, want))
        # the list comes short, and he moves a group
        away = {g for i, g in enumerate(tail) if g in arr["shown"] or i % 3 == 0}
        fresh(mine); put("owner_arrange_strong.json", arr)
        put("hidden_live_strong.json", {"cats": [c for c in full["cats"] if str(c["category_id"]) not in away], "streams": [s for s in full["streams"] if str(s["category_id"]) not in away], "copies": []})
        screen("LiveActivity", "--es group " + main[0], 12); screen("ArrangeActivity", wait=5); press(DOWN, wait=0.8); press(DOWN, times=5, gap=0.25, wait=0.8); g = lit_now()
        moved = next((n for n in want if g and n in g[0]), None); press(OK, held=1.1, wait=1.5); press(DOWN, wait=0.4); press(OK, wait=1.5); shot("saved_2_moved"); sh("input keyevent 4"); time.sleep(2)
        sh("am force-stop " + PKG); put("hidden_live_strong.json", full); got = walk("saved_3_back"); then = [moved] + [n for n in want if n != moved]
        check("  … %d groups away for a while, one moved to the top meanwhile: all of them come back to their places" % len(away), moved is not None and got == then, "moved %s · %s" % (moved, differs(got, then)))
    finally:
        PREFS = was; sh("umount /system/etc/hosts")


def a_movie():
    """Movies: a poster, its page, Play, and back on the same poster"""
    fresh(); screen("LiveActivity", "--es group " + str(provider.cats[0]["category_id"]), 8); screen("VodActivity", wait=9); light_up()
    press(DOWN, times=3, gap=0.25, wait=0.6); press(OK, wait=3.0); press(RIGHT, wait=1.0); press(DOWN, times=2, gap=0.4, wait=0.8); press(RIGHT, wait=0.8); a = lit_now()
    f = lambda w: (re.search(r"Film (\d+)-(\d+)", w or "") or [None])[0]
    film = f(a[0]) if a else None; press(OK, wait=5.0); on = [n[0] for n in nodes()]; shot("movie_0_page")
    check("Movies, OK on a poster: its page", film and top() == "VodDetailActivity" and any(film in x for x in on) and any("Play" in x for x in on), "%s: %s" % (film, " | ".join(x[:24] for x in on[:5])))
    provider.asked.clear(); press(OK, wait=6.0); got = asked_for("movie"); m = re.search(r"(\d+)-(\d+)", film or ""); want = str(100000 + int(m.group(1)) * 1000 + int(m.group(2))) if m else None
    check("  … Play: this film is asked for", got and got[0] == want, "%s (wanted %s), %s" % (got[:1], want, top()))
    for _ in range(4):
        if top() == "VodActivity":
            break
        sh("input keyevent 4"); time.sleep(2.0)
    now = lit_now(); shot("movie_1_back")
    check("  … Back, Back: the same poster is lit", top() == "VodActivity" and now is not None and f(now[0]) == film, "%s · %s" % (top(), now[0] if now else "NOTHING IS LIT"))


def by_finger():
    """a phone or a tablet: a tap opens a channel, the group's name opens the groups"""
    if not TOUCH:
        return
    gid, l, order = group(LONG)
    fresh(); screen("LiveActivity", "--es group " + gid, 9)
    sh("input touchscreen swipe 300 900 300 500 400"); time.sleep(1.2)
    n = [x for x in nodes() if x[0] in order and x[1][0] < 820 and 250 < x[1][1] < 950]; pick = n[2] if len(n) > 2 else None
    provider.asked.clear()
    if pick:
        sh("input tap 400 %d" % pick[1][1]); time.sleep(5)
    got = asked_for(); shot("tap_0_channel")
    check("a finger: a tap on a channel opens it", pick and got and got[0] == str(l[order[pick[0]]]["stream_id"]), "tapped %s · opened %s" % (l[order[pick[0]]]["name"] if pick else "-", name_of(got[0]) if got else "NOTHING"))
    here = [x[0] for x in nodes() if x[0] in order and x[1][0] < 820]
    check("  … and the list stays where it was", pick and pick[0] in here, " ".join(here[:8]))
    nx = provider.cats[provider.cats.index(chosen(LONG)) + 1]; nl = {str(s["num"]) for s in provider.groups[str(nx["category_id"])]}
    h = next((x for x in nodes() if x[0].strip() == chosen(LONG)["category_name"].strip() and x[1][1] < 200), None)
    if h:
        sh("input tap %d %d" % h[1]); time.sleep(1.5)
    open_ = visible("groupsPanel"); ok = tap("^" + re.escape(nx["category_name"].strip()) + "$"); time.sleep(2.0)
    there = [x[0] for x in nodes() if x[0] in nl and x[1][0] < 820]; shot("tap_1_group")
    check("  … a tap on the group's name, then on another group: its channels", h and open_ == "V" and ok and len(there) > 2, "%s: %s" % (nx["category_name"], " ".join(there[:6])))


def the_rest():
    """Home and its Live TV, Sports, a phone's menus: they open"""
    fresh(); screen("HomeActivity", wait=9); shot("home_0")
    if re.search("Tap to start|Press OK to start", words()):        # the welcome waits for a key
        sh("input tap 900 500") if TOUCH else tap_key(23)
        time.sleep(2.0)
    light_up(); a = top()
    n = next((x for x in nodes() if x[0].strip() == "Live TV"), None); now = lit_now()
    if TOUCH and n:
        sh("input tap %d %d" % n[1])
    else:
        press(OK)
    time.sleep(8); b = top(); w = lit_now() if not TOUCH else True; shot("home_1_live")
    check("Home opens, and Live TV from it", a == "HomeActivity" and b == "LiveActivity" and w, "%s (lit: %s) → %s" % (a, now[0] if now else "-", b))
    screen("SportsActivity", wait=6); c = top(); shot("sports_0")
    check("Sports opens", c == "SportsActivity" and pid(), c)


def search():
    """Search: the channels found, a row that goes to the right (more results come in behind it while he moves)"""
    fresh(); screen("LiveActivity", "--es group " + str(provider.cats[0]["category_id"]), 8); screen("SearchActivity", wait=4)
    first = lambda w: (re.match(r"(\d+), ", w) or [0, None])[1]
    order = {str(s["num"]): i for i, s in enumerate([s for s in provider.streams if "nbc" in s["name"].lower()][:200])}
    if len(order) < 60:
        print("      (Strong has no long run of NBC channels any more: not tried)"); return
    sh("input text NBC"); time.sleep(3); now = None
    for _ in range(4):          # the TV's keyboard may be over the results
        press(DOWN, wait=1.0); now = lit_now()
        if now and first(now[0]) in order:
            break
        sh("input keyevent 4"); time.sleep(0.8)
    shot("search_0_found")
    with Lit() as e:
        press(RIGHT, held=6, wait=0.6)
    at, odd, gaps = steps([(t, first(w)) for t, w, c in e.rows], order); time.sleep(3); now = lit_now(); shot("search_1_after_held")
    check("Search, the channels found, ▶ held 6 s: always the next one, and it stays there", len(at) > 20 and not odd and now is not None and at and order.get(first(now[0])) == at[-1][1],
          "%s · now lit: %s%s" % (pace(gaps), now[0][:50] if now else "NOTHING", " · JUMPS " + ", ".join("%d→%d" % (a + 1, b + 1) for a, b in odd[:8]) if odd else ""))


def episodes():
    """a series with a long season, its episodes"""
    fresh(); screen("LiveActivity", "--es group " + str(provider.cats[0]["category_id"]), 8)
    screen("VodDetailActivity", "--ez series true --ei id 100001 --es name 'Test series'", 8)
    n = lambda w: (re.search(r"E(\d+)\. ", w) or [0, None])[1]
    now = None
    for _ in range(4):
        press(DOWN, wait=1.2); now = lit_now()
        if now and n(now[0]):
            break
    shot("episodes_0_open")
    with Lit() as e:
        press(RIGHT, held=5, wait=0.6)
    at, odd, gaps = steps([(t, n(w)) for t, w, c in e.rows], {str(i): i for i in range(1, EPISODES + 1)}); now = lit_now(); shot("episodes_1_after_held")
    check("a series' episodes, ▶ held 5 s: always the next one", len(at) > 15 and not odd and now is not None and n(now[0]),
          "%s · now lit: %s%s" % (pace(gaps), now[0][:50] if now else "NOTHING", " · JUMPS " + str(odd[:6]) if odd else ""))


# ------------------------------------------------------------------
adb("wait-for-device"); print("root:", adb("root").strip()); time.sleep(6); adb("wait-for-device")
if "uid=0" not in sh("id"):
    sys.exit("no root on this emulator image")
sh("settings put global stay_on_while_plugged_in 7; settings put global hide_error_dialogs 1; settings put secure immersive_mode_confirmations confirmed; input keyevent 224")
online = lambda: any("bytes from" in sh("ping -c 1 -W 2 " + ip) for ip in ("1.1.1.1", "8.8.8.8"))
# nothing leaves the emulator except to this machine (adb reverse, on its own loopback); Android still says there is a
# network, so the app reads its pictures as it does at a viewer's
sh("for t in iptables ip6tables; do $t -I OUTPUT ! -o lo -j REJECT; done"); time.sleep(1)
if online():
    sh("svc wifi disable; svc data disable; ip link set wlan0 down; ip link set eth0 down; ip link set radio0 down"); time.sleep(4)
    if online():
        sys.exit("the emulator is still on the internet")
http.server.ThreadingHTTPServer.daemon_threads = True
server = http.server.ThreadingHTTPServer(("127.0.0.1", PORT), Handler)
threading.Thread(target=server.serve_forever, daemon=True).start()
print("reverse:", adb("reverse", "tcp:%d" % PORT, "tcp:%d" % PORT).strip())
adb("uninstall", PKG)
print("install:", adb("install", "-r", APK, t=300).strip()[-60:], "·", (re.search(r"versionName=\S+", sh("dumpsys package " + PKG)) or ["?"])[0], "· Android", sh("getprop ro.build.version.release").strip())
FEAT = sh("pm list features")
TOUCH = "android.software.leanback" not in FEAT and "android.hardware.touchscreen" in FEAT
print("a phone / tablet to the app" if TOUCH else "a TV to the app")
KB = keyboard(); print("keys through", KB, "· OK is key", OK)
if not KB:
    print(sh("getevent -p")[:3000]); sys.exit("no key device found")
press(DOWN, wait=0.5)

def deaf():
    """a press now, and a second one if it was lost: does Android throw them away, because the window in front was never told that it is in front?"""
    tags = " ".join("'ViewRootImpl[%s]:W'" % a for a in ("GuideActivity", "LiveActivity", "ArrangeActivity", "VodActivity", "VodDetailActivity", "HomeActivity", "SettingsActivity"))
    for _ in range(2):
        t0 = float(sh("cat /proc/uptime").split()[0]) * 1000; press(DOWN, wait=0.6)
        # (the release of the key that opened the window may be thrown away: that one is nobody's)
        if not any(int(t) >= t0 - 50 for t in re.findall(r"Dropping event due to no window focus: KeyEvent \{ action=ACTION_DOWN, keyCode=KEYCODE_DPAD_DOWN\b.*?eventTime=(\d+)", sh("logcat -d -v brief -s " + tags))):
            return False
        time.sleep(1.0)
    return True


def hears():
    """a window or a screen that opens hears the remote, whenever the key was let go of, whatever was pressed while it opened"""
    # Android 9 (Fire TV sticks, many TVs): a key that reaches a window before its first drawing leaves it deaf, Back too
    gid, l, order = group(SHORT); i = provider.cats.index(chosen(SHORT))
    def closed():
        sh("am force-stop " + PKG); time.sleep(0.6)
    def tell(what, bad, n):
        check(what, not bad, "every time, %d of %d" % (n, n) if not bad else "DEAF %d of %d times: %s" % (len(bad), n, ", ".join(bad[:12])))
    fresh('<string name="last_group">%s</string>' % gid)
    def guide():
        screen("LiveActivity", "--es group " + gid, 5); screen("GuideActivity", wait=3.5); light_up()
    guide(); bad = []
    for k in range(4):
        sh("input keyevent 82"); time.sleep(1.5)            # the shortest press there is
        if deaf():
            bad.append("no. %d" % (k + 1)); shot("hears_guide"); closed(); guide()
        else:
            sh("input keyevent 4"); time.sleep(0.8)
    tell("The guide's groups, by a very short press of MENU: the window hears the remote", bad, 4)
    # OK held: the window opens while the key is down; let go of at every moment around that
    def channel():
        screen("LiveActivity", "--es group " + gid, 5); screen("ArrangeActivity", wait=3); press(DOWN, wait=0.6); press(DOWN, times=i, held=0.04, gap=0.12, wait=0.6); press(OK, wait=1.4)
    closed(); channel(); bad = []; holds = [0.44 + 0.02 * k for k in range(14)]; opened = 0
    for h in holds:
        press(OK, held=h, wait=1.5); w = sh("dumpsys window windows").count("DIM_BEHIND"); opened += w > 0
        if deaf():
            bad.append("%.2f s" % h); shot("hears_held"); closed(); channel()
        elif w:
            sh("input keyevent 4"); time.sleep(0.8)
        else:       # too short: it was a plain OK, which hid the channel; once more shows it again
            press(UP, wait=0.4); press(OK, wait=0.8)
    tell("Arrange, OK held and let go of after 0.44 - 0.70 s: the window (it opened %d times) hears the remote" % opened, bad, len(holds))
    # a screen that opens while keys are pressed
    bad = []; closed(); steps = [("LiveActivity", "--es group " + gid), ("GuideActivity", ""), ("VodActivity", ""), ("ArrangeActivity", "")] * 3
    for k, (s, extra) in enumerate(steps):
        if k % 4 == 0:
            closed()
        ev = "sendevent %s" % KB; one = "%s 1 108 1; %s 0 0 0; sleep 0.05; %s 1 108 0; %s 0 0 0; sleep 0.04" % (ev, ev, ev, ev)
        sh("(for i in $(seq 1 28); do %s; done) & am start -W -n %s/.%s %s >/dev/null; wait" % (one, PKG, s, extra), t=60); time.sleep(2.0)
        if top() == s and deaf():
            bad.append(s); shot("hears_screen"); closed()
    tell("A screen that opens while ▼ is pressed again and again hears the remote", bad, len(steps))


LISTS = (("live", live_list), ("end", live_end), ("changed", changed_behind), ("finger", changed_by_finger), ("groups", groups_list), ("swapped", groups_swapped),
         ("favorites", favorites), ("over", over_the_picture), ("one", one_channel), ("guide", tv_guide), ("hours", guide_hours),
         ("arrange", arrange), ("movies", movies), ("episodes", episodes), ("search", search),
         # what the screens are for
         ("watch", watching), ("back", back_to_it), ("listing", listing_channel), ("inside", search_in_live), ("program", guide_ok), ("saves", arrange_saves), ("saved", saved_order), ("movie", a_movie),
         ("tap", by_finger), ("rest", the_rest), ("hears", hears),
         # what came on 29 December 2026
         ("order", order_of_favorites), ("clock", place_of_the_clock), ("reason", reason), ("board", own_time), ("multi", two_at_once), ("next", next_line), ("welcome", the_welcome), ("settings", the_switches),
         # what came on 30 December 2026
         ("home", home_lines), ("people", who_is_watching), ("extras", the_extras), ("arabic", in_arabic), ("type", typed_on_the_phone), ("start", from_the_start), ("sync", shared_with_others), ("posters", smaller_posters), ("whole", the_whole_programme), ("twice", two_at_once))


def run(key, f):
    """one list; what it found is returned, not yet added to the results"""
    global NOW
    NOW = key; before = len(results)
    print("\n--- " + (f.__doc__ or key).strip(), flush=True)
    try:
        f()
    except Exception as x:
        import traceback; traceback.print_exc()
        check(key + ": the test itself ran", False, "%s: %s" % (type(x).__name__, x)); shot("broke_" + key)
    c = crashed()
    if c and key not in ("swapped", "favorites"):
        check(key + ": no crash", False, " ".join(c.split())[:500])
    (OUT / ("log_%s.txt" % key)).write_text(sh("logcat -d SAUDI:V AndroidRuntime:E '*:S' | tail -400"), "utf-8", errors="replace")
    mine = results[before:]; del results[before:]
    return mine


for key, f in LISTS:
    if not wants(key):
        continue
    mine = run(key, f)
    if AGAIN and any(r[0] is False for r in mine):
        # a slow machine can lose a press: a list that failed is tried once more, and both answers are told
        print("      again", flush=True); second = run(key, f)
        mine = second if any(r[0] is False for r in second) else second + [(None, key + ", the first try failed", "; ".join(r[1] + ": " + r[2][:160] for r in mine if r[0] is False))]
    results.extend(mine)

(OUT / "events.tmp").unlink(missing_ok=True)
bad = [r for r in results if r[0] is False]; real = [r for r in results if r[0] is not None]
(OUT / "results.txt").write_text("\n".join(({True: "PASS  ", False: "FAIL  ", None: "INFO  "}[g]) + w + "   ->   " + s for g, w, s in results) + "\n", "utf-8")
print("\n%s: %d of %d good" % (NAME, len(real) - len(bad), len(real)))
sys.exit(1 if bad else 0)
