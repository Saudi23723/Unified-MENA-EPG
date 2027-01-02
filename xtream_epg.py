#!/usr/bin/env python3
"""Xtream-style data for the DreamTV relays (cloudflare/worker.js).

DreamTV shows a guide only for Xtream logins, from the server's get_simple_data_table answer.
The relay answers from files built here. Names only: no links or logins anywhere.

Input  xtream/<playlist>/channel_map.json  [{stream_id, name, group, epg}]
       epg = "<id>" or "u:<id>"  -> unified_mena_epg.xml (this repo)
             "o:<id>"            -> official_sports_epg.xml / official_tv_epg.xml (this repo: Sky, TNT,
                                    TSN, Sportsnet / BBC, Al Arabiya, MBC on Shahid)
             "a:<id>"            -> att_epg.xml.gz (this repo's guide for the same Xtream playlist,
                                    att-epg branch; the workflow copies it in with git)
             "r:<file>/<id>"     -> one of this repository's own guides (<file>.xml), e.g. Turkey's beIN,
                                    Tivibu and tabii (bein_sports_turkey_epg, tabii_spor_1_10_epg)
             "l:<src>/<id>"      -> the owner's own EPG links, as TiviMate shows them (OWNER_LINKS)
             "e:<id>"            -> reserved for an approved public source (none yet)
Output (main branch, small, change rarely)
       xtream/<playlist>/live_categories.json, live_streams.json, cat/<category_id>.json
       xtream/epg/<id>.json      guide for unified ids (kept for the first Hydra relay)
Output (_data/, published to the xtream-data branch with no history)
       epg/u|o|e/<id>.json   {"epg_listings": [...]}, 3 h back, 36 h ahead
       map/<playlist>/<n>.json            {stream_id: "u/<id>"}, n = stream_id % 256
"""
import base64, datetime, glob, gzip, html, json, os, re, shutil, subprocess, sys, time, urllib.request, zlib

import xtream_order
import official_fill  # official guides for channels the maps leave without one (27 Oct 2026)
import second_guide  # a second look for channels whose guide went empty (26 Dec 2026)
import us_locals  # the American local stations and their guides (26 Dec 2026)

SRC = "unified_mena_epg.xml"
OFFICIAL = "official_sports_epg.xml"
OFFICIAL_TV = "official_tv_epg.xml"
ATT = "att_epg.xml.gz"
# The owner's own EPG links, read off their TiviMate EPG sources (24 October 2026),
# for the countries this repository has no guide of its own for ("check from my
# tivimate app how is there guide for ... Italy, Morocco, NOW TV UK, Australia,
# Switzerland, Portugal, Turkey, Bulgaria"). Only the ones a playlist uses are read.
OWNER_LINKS = {
    "italy": "https://cdn.epg.guru/7dayiptv/Italy.xml",
    "swiss": "https://cdn.epg.guru/7dayiptv/Switzerland.xml.gz",
    "germany": "https://cdn.epg.guru/7dayiptv/Germany.xml.gz",
    "portugal": "https://iptv-epg.org/files/epg-pt.xml",
    "turkey": "https://iptv-epg.org/files/epg-tr.xml",
    "romania": "https://iptv-epg.org/files/epg-ro.xml",
    "slovenia": "https://iptv-epg.org/files/epg-si.xml",
    "combined": "https://iptv-epg.org/files/epg-rhtwyyuokk.xml",
    "iptvx": "https://iptvx.one/EPG",
}
now = datetime.datetime.now(datetime.timezone.utc)
# THE WINDOW MOVES IN SIX-HOUR STEPS, NOT WITH THE CLOCK: three to nine hours back and thirty-six to forty-two ahead, where
# it was three and thirty-six. Cut at the minute of the build, 13,160 of the 15,345 guide files were new at every build
# although nobody had changed a programme, and every publish sent them all again; that is why the build could not simply
# follow every pass (1 January 2027). Both ends move together, at 03, 09, 15 and 21 UTC; in between, a guide nobody
# changed is the same file, byte for byte.
STEP = datetime.timedelta(hours=6)
_zero = datetime.datetime(1970, 1, 1, tzinfo=datetime.timezone.utc)
lo = _zero + (now - datetime.timedelta(hours=3) - _zero) // STEP * STEP
hi = lo + datetime.timedelta(hours=45)
OUT = "_data"
REPO_RAW = "https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/main/"



def copies_before(name, streams, hstreams, cats, catid, copies):
    """xtream_order.COPIES_BEFORE: each channel goes right before its look-alike in a group people see; the place is
    worked out on the group as the app builds it (its own channels, then the copies before, in order)"""
    import unicodedata
    rules = getattr(xtream_order, "COPIES_BEFORE", {}).get(name, [])
    if not rules:
        return []
    nf = lambda t: unicodedata.normalize("NFKC", str(t)).strip()
    names = {x["stream_id"]: nf(x["name"]) for x in list(streams) + list(hstreams)}
    gid = {}
    for g in cats:
        gid[g] = str(catid[g])
    lists = {}
    def group(cid):
        if cid not in lists:
            lists[cid] = [x["stream_id"] for x in streams if str(x["category_id"]) == cid]
            for c in copies:
                if str(c["category_id"]) == cid and c["stream_id"] not in lists[cid]:
                    lists[cid].insert(max(0, min(len(lists[cid]), int(c["pos"]) - 1)), c["stream_id"])
        return lists[cid]
    out = []
    for rx, grp, before in rules:
        cid = grp if grp in gid.values() else next((gid[g] for g in cats if re.search(grp, g) or re.search(grp, nf(g))), None)
        st = next((x for x in list(hstreams) + list(streams) if re.search(rx, nf(x["name"]), re.I) and str(x["category_id"]) != cid), None)
        if not cid or not st:
            print(f"{name}: copy before: no match for {rx} in {grp}")
            continue
        ids = group(cid)
        if st["stream_id"] in ids:
            continue
        at = next((i for i, s_ in enumerate(ids) if re.search(before, names.get(s_, ""), re.I)), None)
        if at is None:
            print(f"{name}: copy before: {before} not in group {cid}")
            continue
        ids.insert(at, st["stream_id"])
        # "before": the look-alike itself, so the app keeps the two together whatever order the list ends in
        out.append({"stream_id": st["stream_id"], "category_id": cid, "pos": at + 1, "before": ids[at + 1]})
    return out

def safe(cid):
    return re.sub(r"[^A-Za-z0-9._-]", "_", cid)


def ts(s):
    m = re.match(r"(\d{14})\s*([+-]\d{4})?", s)
    t = datetime.datetime.strptime(m.group(1), "%Y%m%d%H%M%S")
    off = m.group(2) or "+0000"
    sign = 1 if off[0] == "+" else -1
    return t.replace(tzinfo=datetime.timezone(sign * datetime.timedelta(hours=int(off[1:3]), minutes=int(off[3:]))))


def b64(s):
    return base64.b64encode(s.encode("utf-8")).decode()


def fmt(t):
    return datetime.datetime.fromtimestamp(t, datetime.timezone.utc).strftime("%Y-%m-%d %H:%M:%S")


def item(cid, start, stop, title, desc, back=0):
    try:
        st, sp = ts(start), ts(stop)
    except Exception:
        return None
    if sp < lo - datetime.timedelta(minutes=back) or st > hi:
        return None
    title = " ".join(html.unescape(title or "").split())
    desc = " ".join(html.unescape(desc or "").split())
    if len(desc) > 300:
        desc = desc[:297].rsplit(" ", 1)[0] + "..."
    s, e = int(st.timestamp()), int(sp.timestamp())
    return {"id": str(s), "epg_id": cid, "title": b64(title), "lang": "", "start": fmt(s), "end": fmt(e),
            "description": b64(desc), "channel_id": cid, "start_timestamp": str(s), "stop_timestamp": str(e),
            "now_playing": 0, "has_archive": 0}


def split(epg):
    if not epg or epg == "-":   # "-": the owner chose "no guide" on the admin site
        return None
    if epg.startswith(("u:", "o:", "a:", "r:", "l:", "e:")):
        return epg[0], epg[2:]
    return "u", epg


def late(sp, name):
    """A channel that says it runs late carries its channel's guide that much later (owner, 24 Dec 2026: every guide
    right). "Bein Sports 3 -12H" showed what beIN 3 had on now, not what the channel plays: twenty-four channels of
    the delay group, 2 to 12 hours out; "GOLD+1" the same by one. A guide that is itself the +1 one is left alone."""
    if not sp or sp[0] not in "uoa" or "@+" in sp[1]:
        return sp
    m = re.search(r"\s-\s?(\d{1,2})\s?H\s*$", name or "", re.I)
    if m and 1 <= int(m.group(1)) <= 24:
        return sp[0], f"{sp[1]}@+{int(m.group(1)) * 60}"
    if sp[0] == "a" and re.search(r"\+\s?1\b", name or "") and not re.search(r"1\.?(?:[a-z]{2}\d?)?$", sp[1], re.I):
        return sp[0], f"{sp[1]}@+60"
    return sp


# Channel logos (owner, 27 October 2026): repo logos first, then the public tv-logos collection (channel_logos.py);
# the worker fills the rest with the provider's logo.
import channel_logos
LOGOS = channel_logos.Logos()
import quran_logos                         # a logo for every Quran channel, and no "AR:" on the provider's names (owner, 28 Dec 2026)
import official_picks                      # Dream4K and Family4K: the official logo of every channel (owner, 27 Dec 2026)
TRUE_LOGOS = official_picks.Official(LOGOS)
# logos shared between playlists: the last build's real logos of every playlist (xtream/*/live_streams.json)
for _f in glob.glob("xtream/*/live_streams.json"):
    try:
        _p = os.path.basename(os.path.dirname(_f))
        _cats = {c["category_id"]: c["category_name"] for c in json.load(open(os.path.dirname(_f) + "/live_categories.json", encoding="utf-8"))}
        LOGOS.share_from(json.load(open(_f, encoding="utf-8")), _cats, _p)
    except Exception:
        pass
# A small mark after every group name, so the owner can tell the playlists apart now that they share
# Strong's layout (owner, 27 October 2026). Display only: ids, order and guides use the plain names.
MARK = {}  # owner, 28 Oct 2026: no marks
# Up1 keeps its own (Turkish-first) order; only the shown names get the same look as the others.
FLAG = {"TR": "🇹🇷", "UK": "🇬🇧", "US": "🇺🇲"}


def shown(g: str, playlist: str) -> str:
    if playlist == "up1":
        m = re.match(r"^(TR|UK|US|PPV)\s*\|\s*(.*)$", g.strip())
        if m:
            g = ("🔥 " + m.group(2)) if m.group(1) == "PPV" else f"{FLAG[m.group(1)]} | {m.group(2)}"
    return g.rstrip() + MARK.get(playlist, "")


# 1) channel lists -> Xtream answers + what guides are needed
want = {"u": set(), "o": set(), "a": set(), "r": set(), "l": set(), "e": set(), "f": set()}
# channels that loop series / films around the clock and have no guide anywhere (Shoof Max, OSN, Netflix
# channels...): "Program 24/7" blocks instead of an empty strip (owner, 3 Nov 2026; same idea as filler_epg.py)
FILLER_247 = re.compile(r"24\s*/\s*7|SHOOF|NETFLIX|OSN|SHAHID|MOVIE|CINEMA|FILM|SERIES|DRAMA|KIDS|CARTOON|"
                        r"ISLAM|QURAN|REPLAY|ONBOARD|NOOR PLAY|DIZI|MUSIC|MUZIK|RADIO|"
                        r"مسلسل|افلام|أفلام|دراما|اطفال|أطفال|كرتون|رمضان|إسلام|اسلام|قرآن|القرآن", re.I)
# the TOD logo Strong's provider uses (the owner liked it there): one logo for every TOD group, every playlist
TOD_LOGO = "http://photo-tmdb.com/stalker_portal/misc/logos/320/13544.jpg?78268"
_SMALLCAPS = str.maketrans("ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡʏᴢѕ", "ABCDEFGHIJKLMNOPQRSTUVWYZS")


def loop_title(name):
    """the guide line of a channel that loops around the clock: its own name, tidied (owner, 11 Nov 2026:
    every channel checked; a series / Quran / replay channel shows what it is instead of "No guide")"""
    n = re.sub(r"^\s*(\|?[A-Z]{2,4}\|?\s*[:|]\s*)+", "", str(name))
    n = re.sub(r"\b(UHD|FHD|HD|SD|HEVC|4K|8K|RAW|H265|60FPS|50FPS)\b|[ᴬ-ᵛ⁰-⁹]+", " ", n, flags=re.I)
    return " ".join(n.split()) or "Program 24/7"
NO_FHD = re.compile(r"SHOOF\s*COMEDY|SHAHID\s*VIP|OSN\s*PLUS|NETFLIX\s*MOVIES|MAJESTIC|NOOR\s*PLAY", re.I)
# never on sports or news (a "24/7" label there would hide that the guide is missing)
NOT_247 = re.compile(r"SPORT|ꜱᴘᴏʀᴛ|NEWS|ɴᴇᴡꜱ|رياض|أخبار|اخبار|\bTOD\b|BEIN|ALWAN|STARZ", re.I)
hydra_compat = set()
FILLER_TITLES = {"247": "Program 24/7"}
maps = {}
# the second look (owner, 26 Dec 2026: "ABC, NBC, FOX, CBS: find all the EPGs ... for all, automatically"): what each
# channel without programmes could have instead, chosen in 3d once the guides are read
finder = second_guide.Finder(ATT)
looks, built, extra = [], {}, set()


def look(playlist, stream, name, group, sp, family=None):
    st, ids = finder.candidates(name, group)
    tries = [("a", c) for c in ids]
    f_ = split(official_fill.fill(name, group))
    if f_:
        tries.append(f_)
    tries = [t for t in dict.fromkeys(tries) if t != sp and late(t, name) == t]
    if st or tries or family:
        looks.append({"playlist": playlist, "stream": stream, "name": name, "sp": sp, "station": st, "tries": tries, "family": family, "rule": f_})
        for t in tries:
            if t[1] not in want[t[0]]:
                extra.add(t)


CATALOGS = ("strong", "dream4k")        # the playlists whose provider's whole list the live-patch job keeps


def provider_catalog(name):
    """the provider's whole list as the live-patch job last read it; None for a playlist that has none

    Two builds of 26 December 2026 could not read it and quietly took the export of October in its place: 161 of
    Strong's 429 hidden groups were missing, and with them every group a viewer had shown and put in his own order
    ("you broke the lists, and what was saved"). It is asked three times, then taken with git, which does not depend on
    the raw host; if it still cannot be had the build stops here and everything stays as it is.
    """
    if name not in CATALOGS:
        return None
    why = ""
    for wait in (0, 6, 20):
        time.sleep(wait)
        try:
            with urllib.request.urlopen(f"{REPO_RAW[:-5]}live-patch/catalog/{name}.json", timeout=60) as r:
                got = json.load(r)
            if got.get("cats") and got.get("live"):
                return got
            why = "it came empty"
        except Exception as exc:  # noqa: BLE001 - told below, and the next way is tried
            why = str(exc)
        print(f"{name}: the provider's list was not read ({why})")
    for wait in (0, 15):
        time.sleep(wait)
        try:
            subprocess.run(["git", "fetch", "-q", "--depth", "1", "origin", "live-patch"], check=True, timeout=180)
            got = json.loads(subprocess.run(["git", "show", f"FETCH_HEAD:catalog/{name}.json"], check=True, capture_output=True, timeout=60).stdout)
            if got.get("cats") and got.get("live"):
                print(f"{name}: the provider's list, read with git")
                return got
        except Exception as exc:  # noqa: BLE001
            why = str(exc)
    raise SystemExit(f"::error::{name}: the provider's list could not be read ({why}); nothing is published, the lists stay as they are")


def write_lists(name):
    """the playlist's files, as the relays and SAUDI.TV read them; written again after the second look"""
    b = built[name]
    dump(b["streams"], f"{b['play']}/live_streams.json")
    shutil.rmtree(f"{b['play']}/cat", ignore_errors=True); os.makedirs(f"{b['play']}/cat")
    by = {}
    for x in b["streams"]:
        by.setdefault(x["category_id"], []).append(x)
    for cid, items in by.items():
        dump(items, f"{b['play']}/cat/{cid}.json")
    if b.get("hidden"):
        dump(b["hidden"], f"{b['play']}/hidden_live.json")


dump = lambda o, p: json.dump(o, open(p, "w", encoding="utf-8"), ensure_ascii=True, separators=(",", ":"))
for f in sorted(glob.glob("xtream/*/channel_map.json")):
    play = os.path.dirname(f); name = os.path.basename(play)
    chans = xtream_order.order(json.load(open(f, encoding="utf-8")), name)
    # the guide the owner chose for a channel on the admin site (EPG page) wins over every rule here (owner, 8 Dec
    # 2026: "if I change it from the web it must not fight GitHub"): kept in xtream/<playlist>/web_epg.json, a file no
    # other job writes, so a rebuild or a new export never undoes it
    try:
        _web = {int(k): v for k, v in json.load(open(f"{play}/web_epg.json", encoding="utf-8")).items()}
    except Exception:  # noqa: BLE001 - no choices made yet
        _web = {}
    # one entry per stream id: DreamTV keeps only the LAST channel with a given id, so a channel listed in two
    # groups vanished from the first one (Strong's Fox News left the USA group, owner 28 Oct 2026)
    _swap = getattr(xtream_order, "SWAP_STREAM", {}).get(name, {})
    chans = [dict(c, stream_id=_swap[c["stream_id"]]) if c["stream_id"] in _swap else c for c in chans]
    _seen = set()
    chans = [c for c in chans if not (c["stream_id"] in _seen or _seen.add(c["stream_id"]))]
    cats = []
    for c in chans:
        if c["group"] not in cats:
            cats.append(c["group"])
    # fixed ids when the playlist has them (DreamTV remembers hidden / sorted groups by category id,
    # so ids must not move when the order changes); new groups get the next free numbers
    fixed = {}
    if os.path.exists(f"{play}/category_ids.json"):
        fixed = {g: int(i) for g, i in json.load(open(f"{play}/category_ids.json", encoding="utf-8"))["ids"].items()}
    nxt = max(fixed.values(), default=0)
    catid = {}
    for i, g in enumerate(cats):
        if fixed:
            if g not in fixed:
                nxt += 1; fixed[g] = nxt
            catid[g] = str(fixed[g])
        else:
            catid[g] = str(i + 1)
    streams, mp = [], {}
    loop_ids = set()
    for n, c in enumerate(chans, 1):
        if c["stream_id"] in _web:
            sp = split(_web[c["stream_id"]])
        else:
            sp = split(official_fill.override(c["name"]) or c.get("epg") or official_fill.fill(c["name"], c["group"]))
        sp = late(sp, c["name"])
        _g = c["group"].translate(_SMALLCAPS)
        if not sp and not xtream_order.EVENT_GROUP.search(c["group"]) and ((FILLER_247.search(_g) and not NOT_247.search(_g + " " + c["name"]))
                or re.search(r"24\s*/\s*7|LIVE\s?NOW|NEWS\s?NOW", c["name"], re.I)):
            _t = loop_title(c["name"])
            _fid = "247" if _t == "Program 24/7" else "247-%08x" % zlib.crc32(_t.encode("utf-8"))
            FILLER_TITLES[_fid] = _t
            sp = ("f", _fid)
        cid = catid[c["group"]]
        if sp and sp[0] == "f":
            loop_ids.add(c["stream_id"])
        icon = LOGOS.find(c["name"], c["group"], name, sp[0] if sp else None, sp[1] if sp else None)
        # every TOD group shows the TOD logo, like Strong's (owner, 27 Nov 2026), whatever guide it takes
        if "TOD" in _g.upper():
            icon = TOD_LOGO
        # no "FHD" on the looping channels' names (owner, 1 Dec 2026: Shoof Comedy, Shahid VIP, OSN Plus, Netflix
        # Movies, Majestic, Noor Play): "Majestic Action FHD" -> "Majestic Action"
        _shown = c["name"]
        if NO_FHD.search(_g + " " + c["name"]):
            _shown = re.sub(r"\s+FHD\b", "", _shown).strip() or c["name"]
        s = {"num": n, "name": _shown, "stream_type": "live", "stream_id": c["stream_id"], "stream_icon": icon,
             "epg_channel_id": sp[1] if sp else None, "added": "0", "category_id": cid, "custom_sid": "",
             "tv_archive": 0, "direct_source": "", "tv_archive_duration": 0}
        streams.append(s)
        if c["stream_id"] not in _web:
            look(name, s, c["name"], c["group"], sp)
        if sp:
            want[sp[0]].add(sp[1])
            mp.setdefault(str(c["stream_id"] % 256), {})[str(c["stream_id"])] = f"{sp[0]}/{safe(sp[1])}"
            if name == "hydra" and sp[0] in ("u", "o"):
                hydra_compat.add((sp[0], sp[1]))
    LOGOS.fill_playlist(streams, {catid[g]: g for g in cats}, name)
    LOGOS.share_from(streams, {catid[g]: g for g in cats}, name)
    # a looping channel (series, Quran, replays) keeps the logo found here: the provider's own logos for these are
    # other channels' ("مرايا 8" showed C8, "مرايا 10" Ten) or broken (owner, 11 Nov 2026)
    for s_ in streams:
        if s_["stream_id"] in loop_ids and str(s_.get("stream_icon", "")).endswith("#weak"):
            s_["stream_icon"] = s_["stream_icon"][:-5]
    _did = TRUE_LOGOS.run(streams, {catid[g]: g for g in cats}, name)
    if _did:
        print(f"{name}: official logos: {_did}")
    _did = quran_logos.run(streams, {catid[g]: g for g in cats})
    if _did:
        print(f"{name}: {_did} Quran channels with their reciter's logo")
    # channels shown in a second group too (xtream_order.COPIES), for SAUDI.TV
    copies = []
    for _rx, _grx, _pos in getattr(xtream_order, "COPIES", {}).get(name, []):
        _st = next((x for x in streams if re.search(_rx, x["name"], re.I)), None)
        _gg = next((g for g in cats if re.search(_grx, g)), None)
        if _st and _gg and catid[_gg] != _st["category_id"]:
            copies.append({"stream_id": _st["stream_id"], "category_id": catid[_gg], "pos": _pos})
    dump([{"category_id": catid[g], "category_name": shown(g, name), "parent_id": 0} for g in cats],
         f"{play}/live_categories.json")
    built[name] = {"play": play, "streams": streams, "names": {catid[g]: g for g in cats}}
    write_lists(name)
    maps[name] = mp

    # the provider's groups this playlist does not show (owner, 11 Nov 2026: "keep the 214 hidden, but build them the
    # same way as the others, so adding them later is easy"): the same clean names, logos and guides, in a file only
    # SAUDI.TV reads (hidden_live.json), where they come in hidden; Settings -> Arrange shows any of them. DreamTV and
    # TiviMate never see them (live_categories / live_streams above are unchanged).
    # the provider's whole list: the fresh catalog the live-patch job reads every 10 minutes (Strong, Dream4k),
    # else the export kept in the repository (xtream/<playlist>/channels.json)
    provider = None
    _cat = provider_catalog(name)
    if _cat:
        _cn = {str(a): b for a, b in _cat.get("cats", [])}
        provider = [{"stream_id": int(x[0]), "name": x[1] or "", "group": _cn.get(str(x[2]), ""), "epg": "", "icon": x[3] or ""}
                    for x in _cat.get("live", []) if str(x[0]).isdigit()]
    elif os.path.exists(f"{play}/channels.json"):
        provider = json.load(open(f"{play}/channels.json", encoding="utf-8"))
    # the catalog carries no guide ids: a channel the owner's export matched keeps that guide (owner, 26 Nov 2026:
    # "TOD SPORTS F" showed "No guide" though TOD 8 = beIN SPORTS 8 Qatar, which the export had matched)
    _ep = {}
    if provider and os.path.exists(f"{play}/channels.json"):
        try:
            _ep = {c["stream_id"]: c.get("epg") or "" for c in json.load(open(f"{play}/channels.json", encoding="utf-8"))}
            for c in provider:
                if not c.get("epg") and _ep.get(c["stream_id"]):
                    c["epg"] = _ep[c["stream_id"]]
        except Exception as exc:  # noqa: BLE001 - the guide ids are a bonus; the hidden groups are built anyway
            print(f"{name}: export guide ids not read: {exc}", file=sys.stderr)
    if provider and name in ("strong", "dream4k", "family4k"):
        shown_ids = {c["stream_id"] for c in chans}
        def hname(g, legacy=False):
            # the look of the shown groups (owner, 11 Nov 2026: "flags, and names tidied as if they were not hidden"):
            # "🇯🇴 | JORDAN ⁴ᴷ", "🇶🇦 | beIN ꜱᴘᴏʀᴛꜱ ⁸ᴷ", "🇺🇸 | NBC ᴴᴰ/ᴿᴬᵂ ⁶⁰ᶠᵖˢ"
            g = re.sub(r"\s+", " ", g).strip()
            m = re.match(r"^\s*\|?([A-Z0-9]{2,4})\s*\|\s*✪?\s*(.*)$", g)
            code, rest = (m.group(1), m.group(2).strip(" |")) if m and m.group(2) else ("", g)
            # the provider's spelling mistakes (owner, 11 Nov 2026: "DREAM 4K MOVIS")
            if not legacy:
                rest = re.sub(r"\bMOVIS\b", "MOVIES", re.sub(r"\bMOIVES\b|\bMOVIEES\b", "MOVIES", rest))
            if re.match(r"^[\U0001F1E6-\U0001F1FF]{2}\s*\|", g) or re.match(r"^\W{1,3}\s*\|", g):   # already "🇬🇧 | ..."
                flag, rest = g.split("|", 1)[0].strip(), g.split("|", 1)[1].strip()
            else:
                up = rest.upper()
                hint = [(r"JORDAN|ROYA|\bJO\b", "🇯🇴"), (r"LEBAN", "🇱🇧"), (r"EGYPT|\bEGY", "🇪🇬"), (r"SYRIA", "🇸🇾"), (r"IRAQ", "🇮🇶"),
                        (r"KUWAIT", "🇰🇼"), (r"QATAR|BEIN|ALKASS|AL KASS", "🇶🇦"), (r"UAE|EMIRAT|DUBAI|ABU DHABI|STARZ", "🇦🇪"),
                        (r"BAHRAIN", "🇧🇭"), (r"OMAN\b", "🇴🇲"), (r"YEMEN", "🇾🇪"), (r"PALESTIN|FAJER", "🇵🇸"), (r"MOROC|MAROC", "🇲🇦"),
                        (r"ALGER", "🇩🇿"), (r"TUNIS", "🇹🇳"), (r"LIBY", "🇱🇾"), (r"SUDAN", "🇸🇩"),
                        (r"SAUDI|KSA|MBC|SHAHID|\bSTC\b|\bSSC\b|THMANYAH|ROTANA", "🇸🇦"), (r"ALWAN", "🔷"),
                        (r"OSN|NETFLIX|SHOOF|DISNEY|PRIME", "🔘"), (r"NEWS|أخبار|اخبار", "📰"), (r"KIDS|CARTOON|أطفال|اطفال", "🧸"),
                        (r"QURAN|ISLAM|قرآن", "🕌"), (r"RADIO", "📻"), (r"MUSIC", "🎵"), (r"DOCUMENT|وثائق", "🌍"),
                        (r"MOVIE|CINEMA|FILM|BOX OFFICE|افلام|أفلام", "🎬"), (r"SERIES|DRAMA|مسلسل", "🎞"),
                        (r"SPORT|رياض|SOCCER|FOOTBALL|LEAGUE|\bPPV\b", "⚽")]
                country = code and code not in ("AR", "4K", "8K") and re.fullmatch(r"[A-Z]{2,3}", code)
                flag = None if country else next((f for r_, f in hint if re.search(r_, up)), None)
                # the streaming brands keep their own mark whatever the country (owner: "the logo like the ones before it")
                if not legacy and re.search(r"OSN|NETFLIX|SHOOF|DISNEY|PRIME|DREAM|HBO|APPLE TV|STARZPLAY", up):
                    flag = "🔘"
                if not legacy and re.search(r"HORSE\s*RAC", up):     # "HR| HORSE RACING": horses, not Croatia
                    flag = "🏇"
                if not flag:
                    iso = {"UK": "GB", "EN": "GB", "USA": "US"}.get(code, code)
                    if code in ("4K", "8K"):
                        flag = "💠"
                    elif len(iso) == 2 and iso.isalpha() and code != "AR":
                        flag = "".join(chr(0x1F1E6 + ord(ch) - 65) for ch in iso)
                    else:
                        flag = "🌐"
            sup = str.maketrans("0123456789KDHRAWFPSUEVCT", "⁰¹²³⁴⁵⁶⁷⁸⁹ᴷᴰᴴᴿᴬᵂᶠᴾˢᵁᴱⱽᶜᵀ")
            small = str.maketrans("ABCDEFGHIJKLMNOPQRSTUVWXYZ", "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ")
            out = []
            rest = re.sub(r"\bBEIN\b", "beIN", rest)
            for i, w in enumerate(rest.split(" ")):
                if re.fullmatch(r"(?i)(\d{1,2}K|F?HD|UHD|SD|RAW|HEVC|\d{2}FPS|\d{3,4}P)", w):
                    out.append(w.upper().replace("FPS", "fps").translate(sup) if "FPS" not in w.upper() else w[:2].translate(sup) + "ᶠᵖˢ")
                elif i > 0 and re.fullmatch(r"[A-Z]{5,}", w):
                    out.append(w.translate(small))
                else:
                    out.append(w)
            return f"{flag} | " + " ".join(out)
        def hid(g):
            return str(800000 + zlib.crc32(hname(g, legacy=True).encode("utf-8")) % 100000)
        def tod_name(n, g):
            # the TOD groups (owner, 26 Nov 2026: "take F: off the channels, keep the TOD logo, tidy the names"):
            # "F: BEIN SPORT TOD 8 ᴿᴬᵂ" -> "beIN SPORTS TOD 8 ᴿᴬᵂ"; the logo was picked from the provider's name before
            if "TOD" not in g.translate(_SMALLCAPS).upper():
                return n
            t = re.sub(r"^\s*[A-Z]{1,3}\s*:\s*", "", n)
            t = re.sub(r"\bBEIN\b", "beIN", t, flags=re.I)
            t = re.sub(r"\bSPORT\b", "SPORTS", t)
            t = t.replace("(", "").replace(")", "")
            return re.sub(r"\s+", " ", t).strip()
        # guides found for the provider's country groups by name (owner, 2 Dec 2026: "Spain, Russia, Italy, New
        # Zealand, the sports channels above all"): stream id -> guide, matched against the owner's guide links
        try:
            _extra = {int(k): v for k, v in json.load(open(f"{play}/extra_epg.json", encoding="utf-8")).items()}
        except (OSError, ValueError):
            _extra = {}
        # WHAT A VIEWER HAS SHOWN AND PUT IN ORDER STAYS (owner, 26 Dec 2026: "you broke the lists, and what was saved").
        # The app keeps a group by its number, and the number comes from the provider's name for it. So:
        #  - a group the provider renames keeps the number it had: known by its channels (hidden_same.json);
        #  - a group its list leaves out stays for three days with the channels it had (hidden_gone.json);
        #  - when the whole list came short, so does every channel, in the place it had.
        def raw_group(c):
            # every RMC channel of the provider's France groups in one group of its own (owner, 2 Dec 2026: "better to
            # put all RMC in a separate group"); RMC Sport 1-4 first in it (_rank below)
            _g0 = c.get("group") or "Other"
            return "FR| RMC" if re.match(r"^\s*FR\s*\|", _g0) and re.search(r"\bRMC\b", c["name"], re.I) else _g0
        def _read(f_, other):
            try:
                return json.load(open(f"{play}/{f_}", encoding="utf-8"))
            except (OSError, ValueError):
                return other
        _last = _read("hidden_live.json", {"cats": [], "streams": []})
        _was, _is, _now = {}, {}, int(time.time())
        for x in _last["streams"]:
            _was.setdefault(x["category_id"], set()).add(x["stream_id"])
        for c in provider:
            if c["stream_id"] not in shown_ids:
                _is.setdefault(hid(raw_group(c)), set()).add(c["stream_id"])
        _same = {n_: o_ for n_, o_ in _read("hidden_same.json", {}).items() if o_ not in _is}
        _free = set(_was) - set(_is) - set(_same.values())
        for n_, ids_ in _is.items():
            if n_ in _was or n_ in _same or not _free:
                continue
            o_ = max(sorted(_free), key=lambda k: len(_was[k] & ids_))
            if len(_was[o_] & ids_) >= max(1, 0.6 * len(_was[o_])):
                _same[n_] = o_; _free.discard(o_)
                print(f"{name}: a group the provider renamed keeps its number {o_}")
        _numbers = {_same.get(n_, n_) for n_ in _is}
        _ids = {c["stream_id"] for c in provider} | shown_ids
        _lost = [x for x in _last["streams"] if x["stream_id"] not in _ids]
        _short = len(_lost) > 0.05 * max(1, len(_last["streams"]))
        _then = _read("hidden_gone.json", {})
        _gone = {k: _then.get(k, _now) for k in [x["category_id"] for x in _last["cats"] if x["category_id"] not in _numbers] + (["short"] if _short else [])}
        _names = {x["category_id"]: x["category_name"] for x in _last["cats"]}
        _keep = {k for k in _gone if _now - _gone[k] < 3 * 86400}
        _back = [x for x in _lost if x["category_id"] in _keep or (_short and "short" in _keep)]
        if _back:
            provider = provider + [{"stream_id": x["stream_id"], "name": x["name"], "group": "",
                                    "epg": f"r:{x['epg_channel_id']}" if x.get("url") else _ep.get(x["stream_id"], ""),
                                    "icon": x.get("stream_icon") or "", "cid": x["category_id"], "gname": _names.get(x["category_id"], "Other"),
                                    **({"url": x["url"]} if x.get("url") else {})} for x in _back]
            print(f"{name}: the provider's list left out {len(_lost)} channels; {len(_back)} are kept, in {len({x['category_id'] for x in _back})} groups")
        dump(_same, f"{play}/hidden_same.json"); dump(_gone, f"{play}/hidden_gone.json")
        hcats, hstreams, hseen, _hsp = [], [], set(), {}
        for c in provider:
            if c["stream_id"] in shown_ids or c["stream_id"] in hseen:
                continue
            hseen.add(c["stream_id"])
            # the title line over the provider's twenty numbered COUPANG PLAY PPV feeds is this repository's own listing
            # (owner, 26 Dec 2026: "a Coupang PPV listing channel, the match on it without saying which channel"):
            # coupang_ppv_epg.py. Its guide names the matches; "url" is the listing's screen, which SAUDI.TV plays
            # from 1.0.294 on (older versions open the provider's own title line, as before)
            if re.fullmatch(r"#+\s*COUPANG PLAY PPV\s*#+", (c.get("name") or "").strip()):
                c = dict(c, name="COUPANG PPV LISTING", epg="r:coupang_matches_epg/CoupangPlay.kr",
                         icon=REPO_RAW + "logos/coupang_ppv.png", url=REPO_RAW + "stream/coupang_ppv.m3u8")
            c = dict(c, group=raw_group(c))
            g = c.get("gname") or hname(c["group"])
            # the group's number stays the one it had before its name was tidied (owner, 11 Nov 2026: a group he had
            # shown again, "DREAM 4K MOVIS", went hidden when its name was corrected: the app keeps shown groups by number)
            cid = c.get("cid") or hid(c["group"])
            cid = _same.get(cid, cid)
            if not hcats or all(x["category_id"] != cid for x in hcats[-3:]):
                if cid not in {x["category_id"] for x in hcats}:
                    hcats.append({"category_id": cid, "category_name": g, "parent_id": 0})
            # the guide matched by name to the country's own guide wins over the export's id (owner, 2 Dec 2026: Strong's
            # "SPORT TV 1" had the export's "SPORT.TV1.HD.pt", a guide nobody publishes: "No guide")
            if c["stream_id"] in _web:
                sp = split(_web[c["stream_id"]])
            else:
                sp = split(official_fill.override(c["name"]) or _extra.get(c["stream_id"]) or c.get("epg") or official_fill.fill(c["name"], g))
            sp = late(sp, c["name"])
            _g = g.translate(_SMALLCAPS)
            if not sp and not xtream_order.EVENT_GROUP.search(g) and (FILLER_247.search(_g) or "24/7" in c["name"]) \
                    and not NOT_247.search(_g + " " + c["name"]):
                _t = loop_title(c["name"])
                _fid = "247" if _t == "Program 24/7" else "247-%08x" % zlib.crc32(_t.encode("utf-8"))
                FILLER_TITLES[_fid] = _t
                sp = ("f", _fid)
            icon = LOGOS.find(c["name"], g, name, sp[0] if sp else None, sp[1] if sp else None) or c.get("icon") or ""
            # the TOD groups keep the TOD logo even where the guide is beIN's (owner, 26 Nov 2026)
            if "TOD" in g.translate(_SMALLCAPS).upper():
                icon = TOD_LOGO if not str(c.get("name", "")).startswith("#") else (c.get("icon") or TOD_LOGO)
            hstreams.append({"num": len(streams) + len(hstreams) + 1, "name": tod_name(c["name"], g), "stream_type": "live", "stream_id": c["stream_id"],
                             "stream_icon": c["icon"] if c.get("url") else icon, "epg_channel_id": sp[1] if sp else None, "category_id": cid})
            if c.get("url"):
                hstreams[-1]["url"] = c["url"]
            _hsp[c["stream_id"]] = sp
        # every copy of one channel (RAW, HD, HEVC, 4K, VIP:, FR:...) takes the same guide, the one most of its copies
        # found, the repository's own guides first (owner, 2 Dec 2026: "RMC SPORT 1, all of them must get the guide of 1")
        def _base(x):
            g = _catname.get(x["category_id"], "")
            n = x["name"].translate(_SMALLCAPS).upper()
            # the copy's country: its own prefix when it names one ("FR: RMC SPORT 2" in a mixed sports group is still
            # French; MEO / NOS / VO are Portugal's), else the group's flag
            _p = re.match(r"^\s*([A-Z+]{1,8})(\s+VIP)?\s*:", n)
            _pc = {"MEO": "PT", "NOS": "PT", "VO": "PT", "UK": "GB", "M+": "ES"}.get(_p.group(1), _p.group(1)) if _p else ""
            if re.fullmatch(r"[A-Z]{2}", _pc or ""):
                g = _pc
            n = re.sub(r"^\s*([A-Z+]{1,8}(\s+VIP)?)\s*:\s*", "", n)
            n = re.sub(r"[ᴴᴰᴿᴬᵂʰᵉᵛᶜᵁᴸᴼᵂ⁴⁸ᴷ³⁸⁴⁰ᴾ²¹⁰⁵⁶⁷⁹ⱽᴵᴾᴳᴮᴱˢᴺᴹ()\[\]]", " ", n)
            n = re.sub(r"\b(UHD|FHD|HD|SD|LQ|4K|8K|HEVC|H265|RAW|LOW|BACKUP|BK|VIP|PLUS|3840P|1080P|720P|50FPS|60FPS|DOLBY|AUDIO|FEED)\b|\+$", " ", n)
            _f = g.split("|")[0].strip()
            if len(_f) == 2 and all(0x1F1E6 <= ord(ch) <= 0x1F1FF for ch in _f):
                _f = "".join(chr(ord(ch) - 0x1F1E6 + 65) for ch in _f)
            return _f + "|" + re.sub(r"[^A-Z0-9А-Я]", "", n)
        _catname = {c2["category_id"]: c2["category_name"] for c2 in hcats}
        _fam = {}
        for x in hstreams:
            if not x["name"].lstrip().startswith("#"):
                _fam.setdefault(_base(x), []).append(x)
        for _xs in _fam.values():
            _got = [_hsp.get(x["stream_id"]) for x in _xs if _hsp.get(x["stream_id"])]
            if not _got:
                continue
            _cnt = {}
            for _sp in _got:
                _cnt[_sp] = _cnt.get(_sp, 0) + 1
            _best = max(_cnt, key=lambda k: (k[0] == "r", _cnt[k], k[0] == "a"))
            for x in _xs:
                _hsp[x["stream_id"]] = _best
                x["epg_channel_id"] = _best[1]
        for x in hstreams:
            sp = _hsp.get(x["stream_id"])
            if x["stream_id"] not in _web:
                look(name, x, x["name"], _catname.get(x["category_id"], ""), sp, None if x["name"].lstrip().startswith("#") else _base(x))
            if sp:
                want[sp[0]].add(sp[1])
                mp.setdefault(str(x["stream_id"] % 256), {})[str(x["stream_id"])] = f"{sp[0]}/{safe(sp[1])}"
        # in the provider's country groups the main channel and the sports come first (owner, 2 Dec 2026, Strong's
        # Russian group: "these should be the first channels in the group", "and the Russia channel first too")
        _cc = {x["category_id"] for x in hcats if re.match(r"^\W+\s*\|\s*(RUSSIAN|ITALY|SPAIN|NEW ZEALAND)|^🇷🇺|^🇮🇹|^🇪🇸|^🇳🇿|^🇫🇷|^🇩🇪", x["category_name"])}
        _sport = re.compile(r"SPORT|СПОРТ|FUTBOL|FOOTBALL|SETANTA|\bKHL\b|EUROSPORT|DAZN|CALCIO|LALIGA|LA LIGA|DEPORT|ESPN|BOX TV|ARENA|AVTO ?24|AUTO 24", re.I)
        def _rank(x):
            if x["name"].lstrip().startswith("#"):          # the provider's "#### SPORT ####" lines: out of the way
                return 4
            n = re.sub(r"^\s*[A-Z+]{1,6}\s*:\s*", "", x["name"]).upper()
            # France: RMC Sport 1 to 4 at the very top, in that order (owner, 2 Dec 2026: "only the main ones, the first 4")
            _m = re.match(r"RMC\s*SPORTS?\s*([1-4])\b", n)
            if _m:
                return -1 + int(_m.group(1)) / 10
            if re.match(r"(RUSSIA|ROSSIYA|РОССИЯ)[\s-]*(1|24)\b", n) or re.match(r"RAI\s*1\b|LA\s*1\b|TVNZ\s*1\b", n):
                return 0
            if re.search(r"^MATCH|\bMATCH\b|МАТЧ", n) and not re.search(r"MATCH4|EUROPE", n):
                return 1
            return 2 if _sport.search(n) else 3
        if _cc:
            _pos = {id(x): i for i, x in enumerate(hstreams)}
            hstreams.sort(key=lambda x: (_rank(x) if x["category_id"] in _cc else 0, _pos[id(x)]))
            for _i, x in enumerate(hstreams):
                x["num"] = len(streams) + _i + 1
        if _short and _back:        # each channel in the place it had in its group; the new ones after them
            _pos = {x["stream_id"]: i for i, x in enumerate(_last["streams"])}
            hstreams.sort(key=lambda x: _pos.get(x["stream_id"], len(_pos)))
            for x in hcats:
                x["category_name"] = _names.get(x["category_id"], x["category_name"])
        # the groups keep the places they had; a group the provider adds goes to the END of the hidden ones (owner,
        # 21 Nov 2026: "new categories to the end of Hidden", named and given a flag like the others above)
        try:
            _before = [x["category_id"] for x in json.load(open(f"{play}/hidden_live.json", encoding="utf-8")).get("cats", [])]
        except Exception:
            _before = []
        # the order never moves (owner, 2 Dec 2026: "neither you nor the server moves anything, keep the order as it is"):
        # every group ever seen keeps its place in hidden_order.json, also while the provider's list leaves it out for a
        # while, so it comes back where it was; only a group never seen before goes to the end
        try:
            _mem = json.load(open(f"{play}/hidden_order.json", encoding="utf-8"))
        except Exception:
            _mem = []
        _mem = _mem + [c_ for c_ in _before if c_ not in set(_mem)]
        _before = _mem
        if _before:
            _at = {cid: i for i, cid in enumerate(_before)}
            _new = [x for x in hcats if x["category_id"] not in _at]
            hcats = sorted((x for x in hcats if x["category_id"] in _at), key=lambda x: _at[x["category_id"]]) + _new
            if _new:
                print(f"{name}: new hidden group(s) at the end: " + ", ".join(x["category_name"] for x in _new))
        copies = copies + copies_before(name, streams, hstreams, cats, catid, copies)
        quran_logos.run(hstreams, {c2["category_id"]: c2["category_name"] for c2 in hcats})
        for x in hstreams:                     # last: the names above still say which country a copy is from
            x["name"] = quran_logos.no_ar(x["name"])
        built[name]["hidden"] = {"cats": hcats, "streams": hstreams, "copies": copies}
        built[name]["names"].update({c2["category_id"]: c2["category_name"] for c2 in hcats})
        dump(built[name]["hidden"], f"{play}/hidden_live.json")
        dump(_mem + [x["category_id"] for x in hcats if x["category_id"] not in set(_mem)], f"{play}/hidden_order.json")
        print(f"{name}: {len(hcats)} hidden groups, {len(hstreams)} channels built for SAUDI.TV")
    elif copies:
        # no provider list for this playlist (Argon): the file still carries the copies (FOX Weather 4th in USA)
        dump({"cats": [], "streams": [], "copies": copies}, f"{play}/hidden_live.json")
        print(f"{name}: {len(copies)} channel copies for SAUDI.TV")

for _k, _c in extra:
    want[_k].add(_c)
listings = {k: {c: [] for c in v} for k, v in want.items()}
# a shifted copy ("<id>@+180", see 2a) needs its base guide read too, and as far back as it is shifted: what a
# channel twelve hours behind plays now was on twelve hours ago
back = {}
for _k in ("u", "o", "a"):
    for _c in list(listings[_k]):
        _m = re.fullmatch(r"(.+)@\+(\d{1,4})", _c)
        if _m:
            listings[_k].setdefault(_m.group(1), [])
            back[_k, _m.group(1)] = max(back.get((_k, _m.group(1)), 0), int(_m.group(2)))

# 2) this repository's own guides: the unified one, and the broadcasters' own (official_sports_epg.py)
for kind, path in (("u", SRC), ("o", OFFICIAL), ("o", OFFICIAL_TV), ("a", ATT)):
    if not os.path.exists(path):
        continue
    src = (gzip.open(path) if path.endswith(".gz") else open(path, "rb")).read().decode("utf-8", "replace")
    for m in re.finditer(r'<programme\b([^>]*)>(.*?)</programme>', src, re.S):
        a = m.group(1)
        c = re.search(r'channel="([^"]*)"', a)
        c = html.unescape(c.group(1)) if c else None
        if c not in listings[kind]:
            continue
        t = re.search(r"<title\b[^>]*>(.*?)</title>", m.group(2), re.S)
        d = re.search(r"<desc\b[^>]*>(.*?)</desc>", m.group(2), re.S)
        it = item(c, re.search(r'start="([^"]*)"', a).group(1), re.search(r'stop="([^"]*)"', a).group(1),
                  t and t.group(1), d and d.group(1), back.get((kind, c), 0))
        if it:
            listings[kind][c].append(it)
    del src

# 2a) West-coast feeds whose own guide is stale: "<id>@+180" = that guide 180 minutes later
#     (TNT / TBS / truTV / USA Network West air the East schedule three hours later; owner, 28 Oct 2026)
for kind in ("u", "o", "a"):
    for c in list(listings[kind]):
        m = re.fullmatch(r"(.+)@\+(\d{1,4})", c)
        if not m:
            continue
        base, mins = m.group(1), int(m.group(2))
        shift = mins * 60
        for it in listings[kind].get(base, []):
            s, e = int(it["start_timestamp"]) + shift, int(it["stop_timestamp"]) + shift
            if e >= int(lo.timestamp()) and s <= int(hi.timestamp()):
                listings[kind][c].append(dict(it, id=str(s), epg_id=c, channel_id=c, start=fmt(s), end=fmt(e),
                                              start_timestamp=str(s), stop_timestamp=str(e)))
for (kind, c) in back:   # the base itself keeps the usual window
    listings[kind][c] = [it for it in listings[kind][c] if int(it["stop_timestamp"]) >= int(lo.timestamp())]

# 2b) the repository's other own guides ("r:<file>/<id>")
by_file = {}
for full in want["r"]:
    f, cid = full.split("/", 1)
    by_file.setdefault(f, set()).add(cid)
for f, ids in sorted(by_file.items()):
    if not re.fullmatch(r"[a-z0-9_]+", f) or not os.path.exists(f + ".xml"):
        continue
    for m in re.finditer(r'<programme\b([^>]*)>(.*?)</programme>', open(f + ".xml", encoding="utf-8").read(), re.S):
        a = m.group(1)
        c = re.search(r'channel="([^"]*)"', a)
        c = html.unescape(c.group(1)) if c else None
        if c not in ids:
            continue
        t = re.search(r"<title\b[^>]*>(.*?)</title>", m.group(2), re.S)
        d = re.search(r"<desc\b[^>]*>(.*?)</desc>", m.group(2), re.S)
        it = item(c, re.search(r'start="([^"]*)"', a).group(1), re.search(r'stop="([^"]*)"', a).group(1),
                  t and t.group(1), d and d.group(1))
        if it:
            listings["r"][f"{f}/{c}"].append(it)

# 3) the owner's own links ("l:<src>/<id>"), streamed, never kept whole
#    EACH LINK IS READ EVERY THREE HOURS, NOT AT EVERY BUILD: the build follows every pass now, two an hour, and nine files
#    on other people's servers are not asked for that often. In between its guides stay as they were last published (the
#    workflow brings that branch to _published), and so they do when a link does not answer or comes back with less than
#    half of what it had: before, one link down for one build left all its channels empty until the next.
PUBLISHED, LINKS_EVERY = "_published", 3 * 3600 - 900
by_src = {}
for full in want["l"]:
    src_name, cid = full.split("/", 1)
    by_src.setdefault(src_name, set()).add(cid)
try:
    links_at = {k: int(v) for k, v in json.load(open(f"{PUBLISHED}/links.json", encoding="utf-8")).items()}
except (OSError, ValueError, AttributeError, TypeError):
    links_at = {}


def published(full, kind="l"):
    """guide <full> as it was last published, cut to this build's window; None when it was not published"""
    try:
        with open(f"{PUBLISHED}/epg/{kind}/{safe(full)}.json", encoding="utf-8") as fh:
            rows = json.load(fh)["epg_listings"]
        return [r for r in rows if int(r["stop_timestamp"]) >= int(lo.timestamp()) and int(r["start_timestamp"]) <= int(hi.timestamp())]
    except (OSError, ValueError, KeyError, TypeError):
        return None


def programmes_from(url):
    req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/126.0"})
    with urllib.request.urlopen(req, timeout=600) as r:
        first = r.read(2)
        unzip = zlib.decompressobj(16 + zlib.MAX_WBITS) if first == b"\x1f\x8b" else None
        buf = ""
        chunk = first
        while chunk:
            data = unzip.decompress(chunk) if unzip else chunk
            buf += data.decode("utf-8", "replace")
            last = buf.rfind("</programme>")
            if last >= 0:
                part, buf = buf[:last + 12], buf[last + 12:]
                yield from re.finditer(r'<programme\b([^>]*)>(.*?)</programme>', part, re.S)
            chunk = r.read(1 << 20)


for src_name, ids in sorted(by_src.items()):
    url = OWNER_LINKS.get(src_name)
    if not url:
        continue
    kept = {c: published(f"{src_name}/{c}") for c in ids}
    had = sum(len(v) for v in kept.values() if v)
    age = int(now.timestamp()) - links_at.get(src_name, 0)
    # (a spare guide of the second look that no channel took is not published: it is no reason to read the link again)
    if 0 <= age < LINKS_EVERY and all(v is not None or ("l", f"{src_name}/{c}") in extra for c, v in kept.items()):
        for c, v in kept.items():
            listings["l"][f"{src_name}/{c}"] = v or []
        print(f"owner link {src_name}: read {age // 60} minutes ago, {had} programmes as published")
        continue
    got, why = 0, ""
    try:
        for m in programmes_from(url):
            a = m.group(1)
            c = re.search(r'channel="([^"]*)"', a)
            c = html.unescape(c.group(1)) if c else None
            if c not in ids:
                continue
            st = re.search(r'start="([^"]*)"', a); sp = re.search(r'stop="([^"]*)"', a)
            t = re.search(r"<title\b[^>]*>(.*?)</title>", m.group(2), re.S)
            d = re.search(r"<desc\b[^>]*>(.*?)</desc>", m.group(2), re.S)
            if st and sp:
                it = item(c, st.group(1), sp.group(1), t and t.group(1), d and d.group(1))
                if it:
                    listings["l"][f"{src_name}/{c}"].append(it); got += 1
    except Exception as exc:  # noqa: BLE001 - one link down: its channels keep what they have
        why = str(exc) or type(exc).__name__
        print(f"owner link {src_name} not read this run: {exc}", file=sys.stderr)
    if had and (why or got < had / 2):
        for c, v in kept.items():
            if v:
                listings["l"][f"{src_name}/{c}"] = v
        print(f"owner link {src_name}: {why or f'only {got} programmes'}, so its {had} programmes stay as published; asked again at the next build")
        continue
    if not why:
        links_at[src_name] = int(now.timestamp())
    print(f"owner link {src_name}: {got} programmes for {len(ids)} channel(s)")

# 3a) A SOURCE THAT DROPS A CHANNEL FOR AN HOUR DOES NOT EMPTY IT. The collected guide ("a") is read from public files that
#     come and go: between 17:45 and 00:11 UTC on 1 January 2027 194 channels left it and 300 came, and FanDuel TV and NBC
#     News NOW went blank with rows published for eighteen hours more. What was published for a channel stays until it
#     runs out; a guide that has anything ahead of its own is never touched.
_ahead = lambda rows: any(int(r["stop_timestamp"]) > now.timestamp() for r in rows or ())
_kept = 0
for c in list(listings["a"]):
    if not _ahead(listings["a"][c]):
        _rows = published(c, "a")
        if _ahead(_rows):
            listings["a"][c] = _rows; _kept += 1
print(f"collected guide: {_kept} channel(s) keep what was published, their source has nothing ahead for them now")

# 3b) "e:" ids (non-Arabic channels such as TSN) wait for an approved public source: this repository's
#    gate (channel_gate_selftest.py) allows no aggregated dump that is not on its named list.

# 3c) "Program 24/7": three-hour blocks on the hour over the whole guide window; a looping channel's own name
#     as the title when it has one ("مسلسل الهيبة", "Quran - Al Afasy", "NBA Replay 3")
for _fid in sorted(want["f"]):
    _t = int(lo.timestamp()) // 10800 * 10800
    _title = FILLER_TITLES.get(_fid, "Program 24/7")
    while _t < int(hi.timestamp()):
        listings["f"].setdefault(_fid, []).append({"id": str(_t), "epg_id": _fid, "title": b64(_title), "lang": "", "start": fmt(_t),
                                     "end": fmt(_t + 10800), "description": b64("24/7"), "channel_id": _fid,
                                     "start_timestamp": str(_t), "stop_timestamp": str(_t + 10800), "now_playing": 0, "has_archive": 0})
        _t += 10800

# 3d) the second look: a channel without programmes takes the first of its candidates that has some, and an American
#     local station never keeps another station's guide
_t0 = int(now.timestamp())
_hours, _titles = {}, {}


def hours(sp):
    """how many of the next 36 hours guide <sp> covers; 0 when it has nothing in the next 24"""
    if sp not in _hours:
        n, soon = 0, False
        for i in listings[sp[0]].get(sp[1], ()):
            a, b = max(int(i["start_timestamp"]), _t0), int(i["stop_timestamp"])
            n += max(0, b - a)
            soon = soon or (b > _t0 and a < _t0 + 86400)
        _hours[sp] = n / 3600 if soon else 0
    return _hours[sp]


def titles(sp):
    if sp not in _titles:
        # (from three hours back to thirty-six ahead, whatever the files' own window is: what decides whose guide it is)
        _titles[sp] = {base64.b64decode(i["title"]).decode("utf-8", "replace") for i in listings[sp[0]].get(sp[1], ())
                       if int(i["stop_timestamp"]) >= _t0 - 3 * 3600 and int(i["start_timestamp"]) <= _t0 + 36 * 3600}
    return _titles[sp]


def give(k, sp):
    """channel <k> of the second look gets guide <sp> (None = none)"""
    x, sid = k["stream"], k["stream"]["stream_id"]
    x["epg_channel_id"] = sp[1] if sp else None
    shard = maps[k["playlist"]].setdefault(str(sid % 256), {})
    if sp:
        shard[str(sid)] = f"{sp[0]}/{safe(sp[1])}"
        if k["playlist"] == "hydra" and sp[0] in ("u", "o"):
            hydra_compat.add(sp)
    else:
        shard.pop(str(sid), None)
    k["sp"] = sp


nets = us_locals.Networks({c: titles(("a", c)) for c in list(listings["a"]) if finder.station(c) and hours(("a", c))}, finder.station)
_found, _dropped = {}, {}
for k in looks:
    st, cur = k["station"], k["sp"]
    if st is None:
        if cur and hours(cur):
            continue                                          # it has programmes: nothing to look for
        fit = lambda t: True
    else:
        fit = lambda t: t[0] != "a" or second_guide.fits(st, finder.station(t[1]), titles(t), nets)
        own = lambda t: t[0] != "a" or not st[1] or finder.station(t[1]) == (st[1], st[2])
        if cur and hours(cur) and fit(cur) and (own(cur) or not any(own(t) and hours(t) and fit(t) for t in k["tries"])):
            continue
    # the station's own guide or the one official_fill.py names, then the guide that bears the channel's name; of
    # two alike, the one that reaches further
    sure = lambda t: t == k["rule"] or (st and finder.station(t[1]) == (st[1], st[2]))
    ok = sorted((t for t in k["tries"] if hours(t) and fit(t)), key=lambda t: (not sure(t), -round(hours(t) / 3)))
    if ok:
        give(k, ok[0]); _found[k["playlist"]] = _found.get(k["playlist"], 0) + 1
    elif cur and hours(cur):
        give(k, None); _dropped[k["playlist"]] = _dropped.get(k["playlist"], 0) + 1
# every copy of one channel shares the guide found for one of them, as above
_fam = {}
for k in looks:
    # ("BALLY SPORTS DETROIT PLUS" is the overflow channel, not a copy of BALLY SPORTS DETROIT)
    if k["family"] and not k["station"] and len(k["family"].split("|", 1)[-1]) >= 3 and not re.search(r"\bPLUS\b", k["name"], re.I):
        _fam.setdefault((k["playlist"], k["family"]), []).append(k)
for ks in _fam.values():
    _cnt = {}
    for k in ks:
        if k["sp"] and hours(k["sp"]):
            _cnt[k["sp"]] = _cnt.get(k["sp"], 0) + 1
    if _cnt:
        _best = max(_cnt, key=lambda t: (_cnt[t], hours(t)))
        for k in ks:
            if not (k["sp"] and hours(k["sp"])):
                give(k, _best); _found[k["playlist"]] = _found.get(k["playlist"], 0) + 1
for name in maps:
    print(f"{name}: second look: {_found.get(name, 0)} channel(s) given a guide, {_dropped.get(name, 0)} freed from another station's")
_used = {v for mp in maps.values() for d in mp.values() for v in d.values()}
for t in extra:
    if f"{t[0]}/{safe(t[1])}" not in _used:
        listings[t[0]].pop(t[1], None)


# 3e) the American networks' groups (ABC, NBC, FOX, CBS...): the stations without a guide go to the end of their own
#     group, by themselves at every build (owner, 26 Dec 2026); what the networks send to the whole country keeps its
#     place ("except for the important ones, e.g. LiveNOW from FOX"). A station goes down only after 36 hours without a
#     guide and comes back as soon as it has one, so a source that is out for a night moves nobody's numbers; the first
#     time, the ones that have none today go down at once. Remembered in xtream/<playlist>/no_guide.json.
def guides_first(name):
    b = built[name]
    groups = {cid for cid, g in b["names"].items() if us_locals.is_sorted(g)}
    if not groups:
        return
    lists = [b["streams"]] + ([b["hidden"]["streams"]] if b.get("hidden") else [])
    moving = [x for l in lists for x in l if x["category_id"] in groups and not x["name"].lstrip().startswith("#")
              and not us_locals.IMPORTANT.search(us_locals.plain(x["name"]))]
    mp, path = maps[name], f"{b['play']}/no_guide.json"
    guide = {}
    for k in looks:
        if k["playlist"] == name:
            guide[k["stream"]["stream_id"]] = k["sp"]
    def has(x):
        sid = x["stream_id"]
        if sid in guide:
            return bool(guide[sid]) and hours(guide[sid]) > 0
        v = mp.get(str(sid % 256), {}).get(str(sid))
        return bool(v) and bool(_by_file.get(v))
    try:
        mem = json.load(open(path, encoding="utf-8"))
    except (OSError, ValueError):
        mem = None
    since, last = dict((mem or {}).get("since", {})), set((mem or {}).get("last", []))
    have = {str(x["stream_id"]) for x in moving if has(x)}
    if mem and len(have) < 0.7 * mem.get("have", 0):
        print(f"{name}: only {len(have)} of the {mem['have']} stations with a guide have one now: a source is out, the order stays")
    else:
        stamp = now.strftime("%Y-%m-%dT%H")
        ids = {str(x["stream_id"]) for x in moving}
        since = {i: since.get(i, stamp) for i in ids - have}
        old = lambda i: (now - datetime.datetime.strptime(since[i], "%Y-%m-%dT%H").replace(tzinfo=datetime.timezone.utc)).total_seconds() >= 36 * 3600
        last = {i for i in since if mem is None or i in last or old(i)}
        dump({"have": len(have) if not mem or abs(len(have) - mem.get("have", 0)) > 20 else mem["have"],
              "last": sorted(last, key=int), "since": dict(sorted(since.items(), key=lambda kv: int(kv[0])))}, path)
    for l in lists:
        at = {}
        for i, x in enumerate(l):
            if x["category_id"] in groups:
                at.setdefault(x["category_id"], []).append(i)
        for places in at.values():
            items, nums = [l[i] for i in places], [l[i]["num"] for i in places]
            items.sort(key=lambda x: str(x["stream_id"]) in last)
            for i, x, n in zip(places, items, nums):
                x["num"] = n
                l[i] = x
    print(f"{name}: {len(moving)} American stations, {len(have)} with a guide, {len(last & {str(x['stream_id']) for x in moving})} at the end of their groups")


_by_file = {f"{kind}/{safe(c)}": any(int(i["stop_timestamp"]) > _t0 and int(i["start_timestamp"]) < _t0 + 86400 for i in items)
            for kind in listings for c, items in listings[kind].items()}
for name in maps:
    guides_first(name)
    write_lists(name)

# 4) write
shutil.rmtree(OUT, ignore_errors=True)
for kind in ("u", "o", "a", "r", "l", "e", "f"):
    os.makedirs(f"{OUT}/epg/{kind}", exist_ok=True)
    for c, items in listings[kind].items():
        items.sort(key=lambda x: int(x["start_timestamp"]))
        json.dump({"epg_listings": items}, open(f"{OUT}/epg/{kind}/{safe(c)}.json", "w", encoding="utf-8"),
                  ensure_ascii=True, separators=(",", ":"))
for name, mp in maps.items():
    os.makedirs(f"{OUT}/map/{name}", exist_ok=True)
    for shard, d in mp.items():
        json.dump(d, open(f"{OUT}/map/{name}/{shard}.json", "w"), separators=(",", ":"))
json.dump(dict(sorted(links_at.items())), open(f"{OUT}/links.json", "w"))
os.makedirs("xtream/epg", exist_ok=True)
for old in glob.glob("xtream/epg/*.json"):
    os.remove(old)
for kind, c in hydra_compat:
    json.dump({"epg_listings": listings[kind][c]}, open(f"xtream/epg/{safe(c)}.json", "w", encoding="utf-8"),
              ensure_ascii=True)
for kind in ("u", "o", "a", "r", "l", "e", "f"):
    full = sum(1 for v in listings[kind].values() if v)
    print(f"xtream {kind}: {full}/{len(listings[kind])} guide channels with programmes, "
          f"{sum(map(len, listings[kind].values()))} programmes")
