#!/usr/bin/env python3
"""Checks every channel logo of every playlist the way the app loads it (owner, 1 Dec 2026: "make sure you include
all logos"): each distinct logo address is fetched twice, with the app's User-Agent (Lavf) and with a browser's,
and the answer is read as a picture. Prints a summary per playlist and per host, and writes logo_audit.json."""
import json, glob, os, io, sys, concurrent.futures as cf, urllib.request, collections
from PIL import Image

UA_APP = "Lavf/60.3.100"
UA_WEB = "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/120 Safari/537.36"

def fetch(url, ua):
    try:
        r = urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": ua}), timeout=12)
        b = r.read(3_000_000)
        try:
            im = Image.open(io.BytesIO(b)); im.load()
            rgba = im.convert("RGBA"); px = list(rgba.getdata())
            vis = [p for p in px if p[3] > 30]
            light = sum(1 for p in vis if p[0] > 200 and p[1] > 200 and p[2] > 200)
            return {"ok": True, "code": r.status, "size": im.size, "visible": round(len(vis) / max(1, len(px)), 3),
                    "white": round(light / max(1, len(vis)), 3)}
        except Exception as e:
            return {"ok": False, "code": r.status, "err": "not a picture: " + str(e)[:60]}
    except Exception as e:
        return {"ok": False, "code": getattr(e, "code", None), "err": str(e)[:80]}

out = {}
urls = collections.defaultdict(list)
for f in sorted(glob.glob("xtream/*/live_streams.json")):
    pl = f.split("/")[1]
    try: a = json.load(open(f, encoding="utf-8"))
    except Exception: continue
    for x in a:
        u = (x.get("stream_icon") or "").strip()
        out.setdefault(pl, {"total": 0, "none": 0, "names_none": []})
        out[pl]["total"] += 1
        if not u: out[pl]["none"] += 1; out[pl]["names_none"].append(x["name"]); continue
        urls[u].append((pl, x["name"]))

print("distinct logo addresses:", len(urls))
res = {}
def both(u): return u, fetch(u, UA_APP), (None)
with cf.ThreadPoolExecutor(32) as ex:
    for u, app, _ in ex.map(both, list(urls)):
        res[u] = {"app": app}
bad_app = [u for u in res if not res[u]["app"]["ok"]]
print("fail with the app's User-Agent:", len(bad_app))
with cf.ThreadPoolExecutor(32) as ex:
    for u, web in zip(bad_app, ex.map(lambda u: fetch(u, UA_WEB), bad_app)):
        res[u]["web"] = web

hosts = collections.Counter(); hosts_web_ok = collections.Counter()
for u in bad_app:
    h = u.split("/")[2] if "://" in u else u[:30]
    hosts[h] += 1
    if res[u].get("web", {}).get("ok"): hosts_web_ok[h] += 1
print("\nfailing hosts (app UA) — of which OK with a browser UA:")
for h, n in hosts.most_common(30): print(f"  {h}: {n}  (browser ok {hosts_web_ok[h]})")
print("\nper playlist: channels · no logo · logo that fails in the app")
for pl, o in out.items():
    fails = sum(1 for u, l in urls.items() for p, _ in l if p == pl and u in bad_app)
    print(f"  {pl}: {o['total']} · none {o['none']} · failing {fails}")
    o["failing"] = [n for u, l in urls.items() if u in bad_app for p, n in l if p == pl][:400]
inv = [(u, res[u]["app"]) for u in res if res[u]["app"].get("ok") and res[u]["app"].get("visible", 1) < 0.01]
print("\nalmost empty pictures:", len(inv))
json.dump({"playlists": out, "results": res}, open("logo_audit.json", "w"), ensure_ascii=False)
for u in bad_app[:15]: print("  e.g.", u[:110], res[u]["app"].get("code"), res[u]["app"].get("err"), "| web:", res[u].get("web", {}).get("ok"))
