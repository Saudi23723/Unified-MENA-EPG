#!/usr/bin/env python3
"""The guide monitor (owner, 8 Dec 2026: "I want to see my EPGs - updating or stopped, what each channel shows - in a
professional, simple way, linked 24/7 with GitHub and Cloudflare, so I can see a fault and fix it in seconds").

Every 30 minutes (epg_monitor.yml) this reads, without asking any provider anything:
  * every guide file of this repository (*_epg.xml and the merged / official ones): how many channels and programmes,
    how far ahead it reaches, and when it was last changed;
  * what the apps really get (branch xtream-data, written by xtream_epg.py): for each kind of source (this repo,
    the official guides, the owner's own links, AT&T...) how many channels have programmes and how far ahead;
  * every playlist: its channels the viewer sees (the owner's own shown / hidden groups for Strong and Argon), which
    guide each one has, what is on now and next, and which ones have none - the new ones first.

Writes <out>/summary.json and <out>/<playlist>.json (published to the epg-status branch, read by the admin site).
    python tools/epg_monitor.py <xtream-data dir> <previous status dir> <out dir>
"""
from __future__ import annotations

import base64
import glob
import json
import os
import re
import subprocess
import sys
import time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, ROOT)
try:
    import official_fill  # the same choice the app build makes (xtream_epg.py): override, then the map, then a fill
except Exception:  # noqa: BLE001
    official_fill = None
NOW = int(time.time())
SMALL = str.maketrans("ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡʏᴢѕ", "ABCDEFGHIJKLMNOPQRSTUVWYZS")   # small capitals in group names
KINDS = {"u": "This repository (merged guide)", "o": "Official guides", "r": "This repository (own guides)",
         "l": "Your TiviMate links", "a": "AT&T guide", "e": "Other", "f": "24/7 loops"}


def safe(cid):
    return re.sub(r"[^A-Za-z0-9._-]", "_", cid)


def b64(s):
    try:
        return base64.b64decode(s or "").decode("utf-8", "replace")
    except Exception:  # noqa: BLE001
        return s or ""


def git_time(path):
    try:
        out = subprocess.run(["git", "log", "-1", "--format=%ct", "--", path], cwd=ROOT, capture_output=True, text=True, timeout=30).stdout.strip()
        return int(out) if out else 0
    except Exception:  # noqa: BLE001
        return 0


def labels():
    """the names the build gives its guides (build_all_epg.py), read without running it"""
    try:
        s = open(os.path.join(ROOT, "build_all_epg.py"), encoding="utf-8").read()
        return {f: n for n, _, f in re.findall(r'\(\s*"([^"]+)",\s*"([^"]+\.py)",\s*"([^"]+\.xml)"\s*\)', s)}
    except Exception:  # noqa: BLE001
        return {}


STOP_RE = re.compile(r'<programme\b[^>]*\bstop="(\d{14})\s*([+-]\d{4})?"')
PROG_RE = re.compile(r'<programme\b[^>]*\bstart="(\d{14})\s*([+-]\d{4})?"[^>]*>\s*<title[^>]*>([^<]*)')
# rows that fill the time between real programmes (as build_all_epg.py counts them)
FILLER = re.compile(r"لا توجد مباراة|لا يوجد|مباراة لم تُعلن|لم يُعلن البث|No listing published|PPV — حسب المباراة|Tanıtım|24/7|Program 24/7", re.I)


# "nobody listed anything" in every hour of the day is a channel without a guide, however many rows say it. Counted as
# a guide that works, it hid OSN for two months and Alkass for ten days (owner, 24 Dec 2026).
NOTHING = re.compile(r"No listing published|لم يُعلن البث")


def epoch(st, tz):
    t = time.mktime(time.strptime(st, "%Y%m%d%H%M%S")) - time.timezone
    if tz:
        sign = 1 if tz[0] == "+" else -1
        t -= sign * (int(tz[1:3]) * 3600 + int(tz[3:5]) * 60)
    return int(t)
CH_RE = re.compile(r"<channel\b")


def xml_stats(path):
    """channels, programmes, the last programme's end, and the real programmes (not filler) starting in the next 48 h"""
    chans = progs = real = 0
    newest = 0
    try:
        s = open(path, encoding="utf-8", errors="replace").read()
        chans = len(CH_RE.findall(s))
        for st, tz in STOP_RE.findall(s):
            progs += 1
            newest = max(newest, epoch(st, tz))
        for st, tz, title in PROG_RE.findall(s):
            if not FILLER.search(title) and NOW <= epoch(st, tz) < NOW + 48 * 3600:
                real += 1
    except Exception:  # noqa: BLE001
        pass
    return chans, progs, newest, real


def state(ahead_h, updated):
    """ok / warn / down, and why (in Arabic, for the owner)"""
    age_h = (NOW - updated) / 3600 if updated else 999
    if ahead_h is None or ahead_h < 1:
        return "down", "واقف: ما فيه برامج لقدّام"
    if ahead_h < 12:
        return "warn", f"قرّب يخلص: باقي {ahead_h:.0f} ساعة برامج"
    if age_h > 30:
        return "warn", f"ما تحدّث من {age_h / 24:.0f} يوم"
    return "ok", "شغّال"


def sources():
    names = labels()
    out = []
    files = sorted(set(glob.glob(os.path.join(ROOT, "*_epg.xml")) + glob.glob(os.path.join(ROOT, "unified_mena_epg.xml"))
                       + glob.glob(os.path.join(ROOT, "official_*.xml"))))
    for f in files:
        base = os.path.basename(f)
        if os.path.getsize(f) < 200:
            continue
        chans, progs, newest, real = xml_stats(f)
        ahead = (newest - NOW) / 3600 if newest else None
        upd = git_time(base)
        st, why = state(ahead, upd)
        # a sports guide full of "no match" rows reaches far ahead and is still empty (Alwan, 5 and 6 Dec 2026)
        if st == "ok" and base in names and real == 0:
            st, why = "warn", "ما فيه برامج حقيقية بالـ 48 ساعة الجاية (بس تعبئة)"
        out.append({"name": names.get(base, base.replace("_epg.xml", "").replace(".xml", "").replace("_", " ").title()),
                    "file": base, "channels": chans, "programmes": progs, "next48": real, "ahead_h": None if ahead is None else round(ahead, 1),
                    "updated": upd, "state": st, "why": why, "built": base in names})
    order = {"down": 0, "warn": 1, "ok": 2}
    out.sort(key=lambda x: (order[x["state"]], not x["built"], x["name"].lower()))
    return out


def kind_updated(xd_time):
    """when each kind of guide was last rebuilt: the repository's own files by their last commit, the rest by the
    time the app's guide data was made (xtream-data)"""
    off = max([git_time(os.path.basename(f)) for f in glob.glob(os.path.join(ROOT, "official_*.xml"))] or [0])
    own = max([git_time(os.path.basename(f)) for f in glob.glob(os.path.join(ROOT, "*_epg.xml"))] or [0])
    return {"u": git_time("unified_mena_epg.xml") or xd_time, "o": off or xd_time, "r": own or xd_time,
            "l": xd_time, "a": xd_time, "e": xd_time, "f": xd_time}


def effective(c, web):
    """the guide the apps get for a channel: the owner's choice on the admin site first (web_epg.json), then the
    same order as xtream_epg.py"""
    sid = str(c.get("stream_id"))
    if sid in web:
        return ("" if web[sid] == "-" else web[sid]), "web"
    nm, grp = c.get("name", ""), c.get("group", "")
    if official_fill:
        try:
            o = official_fill.override(nm)
            if o:
                return o, "rule"
        except Exception:  # noqa: BLE001
            pass
    if c.get("epg"):
        return c["epg"], "map"
    if official_fill:
        try:
            f = official_fill.fill(nm, grp)
            if f:
                return f, "auto"
        except Exception:  # noqa: BLE001
            pass
    return "", ""


def split_id(epg):
    return epg.split(":", 1) if epg[:2] in ("u:", "o:", "a:", "r:", "l:", "e:", "f:") else ("u", epg)


def listing(xd, epg):
    """the programmes the apps get for a guide id ("u:AlJadeed.lb"), or None when there is no file"""
    if not epg:
        return None
    # a bare id is one of the merged guide's (xtream_epg.split)
    kind, cid = split_id(epg)
    p = os.path.join(xd, "epg", kind, safe(cid) + ".json")
    try:
        return json.load(open(p, encoding="utf-8")).get("epg_listings") or []
    except Exception:  # noqa: BLE001
        return None


IDS = {}   # every guide id the apps can be given, with how far it reaches (for the admin site's "change guide")


_R_FILES = None


def real_id(kind, name):
    """the guide id as a channel is given it, from its file's name (where "/" became "_"): "combined_X.uk" is the
    owner's link "combined/X.uk", "now_hk_epg_NowSports630.hk" is the repository's file now_hk_epg + "/" + its id"""
    global _R_FILES
    if kind == "l" and "_" in name:
        return name.replace("_", "/", 1)
    if kind == "r":
        if _R_FILES is None:
            _R_FILES = sorted((os.path.basename(x)[:-4] for x in glob.glob(os.path.join(ROOT, "*.xml"))), key=len, reverse=True)
        for stem in _R_FILES:
            if name.startswith(stem + "_"):
                return stem + "/" + name[len(stem) + 1:]
    return name


def kinds(xd):
    out = []
    for k, name in KINDS.items():
        files = glob.glob(os.path.join(xd, "epg", k, "*.json"))
        full = 0; newest = 0; progs = 0
        groups = {}
        for f in files:
            try:
                l = json.load(open(f, encoding="utf-8")).get("epg_listings") or []
            except Exception:  # noqa: BLE001
                continue
            if l:
                full += 1; progs += len(l)
                last = max(int(x.get("stop_timestamp") or 0) for x in l)
                newest = max(newest, last)
                if k != "f" and last > NOW:
                    IDS.setdefault(k, []).append([real_id(k, os.path.basename(f)[:-5]), round((last - NOW) / 3600)])
                if k == "l":  # the owner's links one by one
                    src = os.path.basename(f).split("_", 1)[0]
                    g = groups.setdefault(src, [0, 0]); g[0] += 1; g[1] = max(g[1], last)
        ahead = (newest - NOW) / 3600 if newest else None
        st, why = state(ahead, NOW)
        out.append({"kind": k, "name": name, "channels": len(files), "with": full, "programmes": progs,
                    "ahead_h": None if ahead is None else round(ahead, 1), "state": st if files else "ok", "why": why if files else "",
                    "links": [{"name": s, "with": g[0], "ahead_h": round((g[1] - NOW) / 3600, 1)} for s, g in sorted(groups.items())]})
    return out


def visible_groups(pl):
    d = os.path.join(ROOT, "xtream", pl)
    try:
        cats = {str(c["category_id"]): c["category_name"] for c in json.load(open(os.path.join(d, "live_categories.json"), encoding="utf-8"))}
    except Exception:  # noqa: BLE001
        return {}
    try:
        hid = {str(c["category_id"]): c["category_name"] for c in json.load(open(os.path.join(d, "hidden_live.json"), encoding="utf-8")).get("cats", [])}
    except Exception:  # noqa: BLE001
        hid = {}
    try:
        own = json.load(open(os.path.join(d, "owner_arrange.json"), encoding="utf-8"))
    except Exception:  # noqa: BLE001
        own = {}
    names = own.get("names") or {}
    vis = {k: v for k, v in cats.items() if k not in set(own.get("hidden") or [])}
    for k in own.get("shown") or []:
        if k in hid:
            vis[k] = hid[k]
    return {k: names.get(k, v) for k, v in vis.items()}


def ts(x, key):
    try:
        return int(x.get(key) or 0)
    except Exception:  # noqa: BLE001
        return 0


def playlist(pl, xd, prev, upd):
    d = os.path.join(ROOT, "xtream", pl)
    try:
        web = {str(k): v for k, v in json.load(open(os.path.join(d, "web_epg.json"), encoding="utf-8")).items()}
    except Exception:  # noqa: BLE001
        web = {}
    try:
        cmap = json.load(open(os.path.join(d, "channel_map.json"), encoding="utf-8"))
    except Exception:  # noqa: BLE001
        return None
    groups = visible_groups(pl)
    gname = set(groups.values())
    try:
        streams = json.load(open(os.path.join(d, "live_streams.json"), encoding="utf-8"))
        hidden_streams = json.load(open(os.path.join(d, "hidden_live.json"), encoding="utf-8")).get("streams", [])
    except Exception:  # noqa: BLE001
        streams, hidden_streams = [], []
    cat_of = {int(s["stream_id"]): str(s.get("category_id")) for s in list(streams) + list(hidden_streams) if isinstance(s, dict) and "stream_id" in s}
    hidden_ch = {str(x) for x in (json.load(open(os.path.join(d, "owner_arrange.json"), encoding="utf-8")).get("hidden_channels") or [])} if os.path.exists(os.path.join(d, "owner_arrange.json")) else set()
    first = (prev or {}).get("first_seen", {})
    # the time the list of channels was first written: every channel seen then was already there, not new
    # (owner, 9 Dec 2026: every channel showed "new" after the list was written again on 8 Dec)
    base = int((prev or {}).get("base") or (min(first.values()) if first else NOW))
    seen = {}
    rows = []
    for c in cmap:
        sid = int(c.get("stream_id") or 0)
        cat = cat_of.get(sid)
        grp = groups.get(cat) if cat else (c.get("group") if c.get("group") in gname else None)
        if grp is None or str(sid) in hidden_ch:
            continue
        seen[str(sid)] = first.get(str(sid), NOW)
        nm = c.get("name", "")
        epg, how = effective(c, web)
        # headers ("##### UK #####") and event slots carry no guide of their own: not counted as missing
        if nm.strip().startswith("#") or re.search(r"\b(PPV|EVENTS?|EVENT \d+|REPLAY|24/7)\b", (nm + " " + (grp or "")).translate(SMALL), re.I):
            continue
        l = listing(xd, epg) if epg else None
        now_t = nxt_t = desc = ndesc = ""
        ahead = None
        times = [0, 0, 0, 0]
        if l:
            cur = next((x for x in l if ts(x, "start_timestamp") <= NOW < ts(x, "stop_timestamp")), None)
            nx = next((x for x in l if ts(x, "start_timestamp") >= (ts(cur, "stop_timestamp") if cur else NOW)), None)
            now_t = b64(cur["title"]) if cur else ""
            desc = b64(cur.get("description", ""))[:900] if cur else ""
            nxt_t = b64(nx["title"]) if nx else ""
            ndesc = b64(nx.get("description", ""))[:400] if nx else ""
            times = [ts(cur, "start_timestamp") if cur else 0, ts(cur, "stop_timestamp") if cur else 0,
                     ts(nx, "start_timestamp") if nx else 0, ts(nx, "stop_timestamp") if nx else 0]
            ahead = round((max(ts(x, "stop_timestamp") for x in l) - NOW) / 3600, 1)
        st = "none" if not epg else "missing" if l is None else "empty" if not l or (ahead is not None and ahead < 0) else "ok"
        if st == "ok":
            day = [b64(x.get("title")) for x in l if ts(x, "stop_timestamp") > NOW and ts(x, "start_timestamp") < NOW + 86400]
            if day and all(NOTHING.search(t) for t in day):
                st = "empty"
        kind = split_id(epg)[0] if epg else ""
        rows.append([sid, c.get("name", ""), grp, epg, st, now_t, nxt_t, desc, ahead, seen[str(sid)] if seen[str(sid)] > base else 0,
                     kind, upd.get(kind, 0) if kind else 0, how, *times, ndesc])
    week = NOW - 7 * 86400
    without = [r for r in rows if r[4] != "ok"]
    return ({"playlist": pl, "channels": len(rows), "with": len(rows) - len(without), "without": len(without),
             "new_without": sum(1 for r in without if r[9] >= week), "first_seen": seen, "base": base,
             "cols": ["id", "name", "group", "guide", "state", "now", "next", "desc", "ahead_h", "first_seen",
                      "kind", "kind_updated", "how", "now_start", "now_stop", "next_start", "next_stop", "next_desc"],
             "web": web, "rows": rows})


def main(xd, prevdir, out):
    os.makedirs(out, exist_ok=True)
    try:
        xd_time = int(os.environ.get("XD_TIME") or 0) or NOW
    except ValueError:
        xd_time = NOW
    upd = kind_updated(xd_time)
    pls = sorted(os.path.basename(p) for p in glob.glob(os.path.join(ROOT, "xtream", "*")) if os.path.isfile(os.path.join(p, "channel_map.json")))
    summary = {"t": NOW, "sources": sources(), "kinds": kinds(xd), "playlists": []}
    for pl in pls:
        try:
            prev = json.load(open(os.path.join(prevdir, pl + ".json"), encoding="utf-8"))
        except Exception:  # noqa: BLE001
            prev = None
        r = playlist(pl, xd, prev, upd)
        if r is None:
            continue
        json.dump(r, open(os.path.join(out, pl + ".json"), "w", encoding="utf-8"), ensure_ascii=False, separators=(",", ":"))
        summary["playlists"].append({k: r[k] for k in ("playlist", "channels", "with", "without", "new_without")})
    summary["kind_updated"] = upd
    json.dump(summary, open(os.path.join(out, "summary.json"), "w", encoding="utf-8"), ensure_ascii=False, separators=(",", ":"))
    # every guide id with programmes ahead, for choosing a channel's guide on the admin site
    json.dump({"t": NOW, "names": KINDS, "ids": {k: sorted(v) for k, v in IDS.items()}},
              open(os.path.join(out, "ids.json"), "w", encoding="utf-8"), ensure_ascii=False, separators=(",", ":"))
    bad = [s["name"] for s in summary["sources"] if s["state"] != "ok"]
    print(f"{len(summary['sources'])} guide files, not ok: {', '.join(bad) or 'none'}")
    for p in summary["playlists"]:
        print(f"{p['playlist']}: {p['channels']} channels shown, {p['without']} without a guide ({p['new_without']} new)")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2], sys.argv[3])
