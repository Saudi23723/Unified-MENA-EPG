# The real Argon episodes through our server into ios/mkv.js in a browser (Chromium), owner 2 Dec 2026: "make sure of
# everything". Needs d.json (newest iPhone devices) from the workflow. Nothing secret is printed.
import json, time, urllib.request, urllib.parse
from playwright.sync_api import sync_playwright
SITE = "https://saudi1.1saifsaudi.workers.dev"
def get(u, hdr=None):
    r = urllib.request.urlopen(urllib.request.Request(u, headers=hdr or {"User-Agent": "Mozilla/5.0 (iPhone) Safari/604.1"}), timeout=40)
    return r, r.read()
dev = None
for d in json.load(open("d.json")):
    _, b = get(SITE + "/api/device?code=" + d["code"] + "&model=" + d["model"]); o = json.loads(b)
    if o.get("status") == "active" and any(p.get("name") == "argon" for p in o.get("playlists", [])): dev = (d, o); break
d, o = dev; p = [p for p in o["playlists"] if p["name"] == "argon"][0]
for s in (p["user"], p["pass"]): print("::add-mask::" + s)
api = lambda a, x="": p["server"] + "/player_api.php?username=" + urllib.parse.quote(p["user"]) + "&password=" + urllib.parse.quote(p["pass"]) + "&action=" + a + x
_, b = get(api("get_series")); ser = json.loads(b)
hit = [s for s in ser if "عنبر الموت" in (s.get("name") or "")][0]
_, b = get(api("get_series_info", "&series_id=%s" % hit["series_id"])); info = json.loads(b)
eps = [e for k in sorted(info["episodes"], key=lambda x: int(x)) for e in info["episodes"][k]]
links = []
for e in eps[:5]:
    link = p["server"] + "/series/" + urllib.parse.quote(p["user"]) + "/" + urllib.parse.quote(p["pass"]) + "/" + str(e["id"]) + "." + e["container_extension"]
    links.append((e["episode_num"], SITE + "/api/px?code=" + d["code"] + "&u=" + urllib.parse.quote(link, safe="")))
import sys
ENGINE = sys.argv[1] if len(sys.argv) > 1 else "chromium"
DIAG_DONE = ENGINE != "chromium"
with sync_playwright() as pw:
    br = (pw.chromium.launch(args=["--autoplay-policy=no-user-gesture-required"]) if ENGINE == "chromium" else pw.webkit.launch()); pg = br.new_page()
    print("ENGINE", ENGINE, pg.evaluate("""()=>({mms: typeof window.ManagedMediaSource, ms: typeof window.MediaSource, avc: !!(window.ManagedMediaSource||window.MediaSource) && (window.ManagedMediaSource||window.MediaSource).isTypeSupported('video/mp4; codecs="avc1.64001f"'), aac: !!(window.ManagedMediaSource||window.MediaSource) && (window.ManagedMediaSource||window.MediaSource).isTypeSupported('audio/mp4; codecs="mp4a.40.2"')})"""))
    errs = []; pg.on("pageerror", lambda e: errs.append(str(e)[:200]))
    pg.goto(SITE + "/api/ok?code=00000000")           # any page of the site: the same origin as /api/px
    pg.evaluate("""()=>{document.body.innerHTML='<video id="v" muted playsinline controls></video>'; window.LOG=[]; window.FAIL=null;}""")
    pg.add_script_tag(path="ios/mkv.js")
    for num, u in links:
        try:
            head = urllib.request.urlopen(urllib.request.Request(u, headers={"Range": "bytes=0-63", "User-Agent": "Mozilla/5.0 (iPhone) Safari/604.1"}), timeout=40).read(64)
        except urllib.error.HTTPError as ex:
            print(f"episode {num}: our server answered {ex.code}: {ex.read()[:200]!r} {dict(ex.headers).get('x-px-hops', '')}"); time.sleep(3); continue
        time.sleep(2)
        kind = "MKV" if head[:4] == b"\x1a\x45\xdf\xa3" else "MP4/other"
        print(f"episode {num}: the file is {kind}")
        if kind != "MKV": continue
        # the file's first 12 MB, looked at by mkv.js offline (tools/e2e/mkv_diag.cjs); the bytes stay on the runner
        if not DIAG_DONE:
            try:
                hb = b"".join(urllib.request.urlopen(urllib.request.Request(u, headers={"Range": "bytes=%d-%d" % (k, k + 1048575), "User-Agent": "Mozilla/5.0 (iPhone) Safari/604.1"}), timeout=60).read() for k in range(0, 8 << 20, 1 << 20))
                open("/tmp/head.mkv", "wb").write(hb)
                import subprocess; print(subprocess.run(["node", "tools/e2e/mkv_diag.cjs", "/tmp/head.mkv"], capture_output=True, text=True).stdout[:3000]); DIAG_DONE = True
            except Exception as ex: print("  (diag read failed:", str(ex)[:80], ")")
        pg.evaluate("(u)=>{window.FAIL=null; window.LOG=[]; window.P=MKV.play(document.getElementById('v'), u, 0, w=>{window.FAIL=w}, m=>LOG.push(m));}", u)
        st = lambda: pg.evaluate("""()=>{const v=document.getElementById('v');const b=[];for(let i=0;i<v.buffered.length;i++)b.push([+v.buffered.start(i).toFixed(1),+v.buffered.end(i).toFixed(1)]);
            return {t:+v.currentTime.toFixed(1), paused:v.paused, rs:v.readyState, dur:+(v.duration||0).toFixed(1), w:v.videoWidth, h:v.videoHeight, buf:b, fail:window.FAIL, err:v.error&&v.error.code, log:LOG}}""")
        time.sleep(12); a = st(); time.sleep(40); b2 = st()
        print("  after 12 s:", a); print("  40 s later t =", b2["t"], "→", "PLAYING ON" if b2["t"] > a["t"] + 36 else "STOPPED", "| buffered", b2["buf"], "| fail", b2["fail"])
        if b2["dur"] > 120:
            pg.evaluate("document.getElementById('v').currentTime = document.getElementById('v').duration/2"); time.sleep(10); c = st(); time.sleep(30); c2 = st()
            print("  jump to the middle:", c["t"], "→ 30 s later t =", c2["t"], "→", "PLAYING ON" if c2["t"] > c["t"] + 27 else "STOPPED", "| buffered", c2["buf"])
            pg.evaluate("document.getElementById('v').currentTime = 300"); time.sleep(10); c = st(); time.sleep(20); c2 = st()
            print("  jump back to 5:00:", c["t"], "→ 20 s later t =", c2["t"], "→", "PLAYING ON" if c2["t"] > c["t"] + 17 else "STOPPED")
        pg.evaluate("P && P.stop()")
    # the codecs the file says (for Safari: H.264/HEVC + AAC/AC-3/E-AC-3/MP3)
    print("page errors:", errs)
    br.close()
