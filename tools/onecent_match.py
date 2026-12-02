#!/usr/bin/env python3
"""Guides and logos for the 1cent playlist (owner, 2 Dec 2026: "make all EPGs from original sources, make all logos
from original sources").

Guides: the repository's own guides come first by themselves in xtream_epg.py (official_fill); this adds, for the
channels still without one, the guide of the same channel in the owner's own EPG links (OWNER_LINKS in
xtream_epg.py, read from his TiviMate), matched by name within the channel's own country only (the skill's EPG
order: repo guides, official guides, then the owner's links). Time-shifted copies ("+2", "+4") only take a guide
listed for that same shift: never the main channel's times.

Logos: the channel's own logo as its owners publish it, from Wikidata ("logo image", P154, a Wikimedia Commons
file) for a TV channel of that name; else the tv-logo/tv-logos collection for the channel's country (its file names,
transliterated). Nothing is guessed across countries.

Run in GitHub Actions (onecent_match.yml): python tools/onecent_match.py   (rewrites xtream/1cent/channel_map.json)
"""
import ast
import collections
import gzip
import html
import json
import os
import re
import sys
import time
import urllib.parse
import urllib.request
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MAP = os.path.join(ROOT, "xtream", "1cent", "channel_map.json")
UA = {"User-Agent": "SAUDI.TV guide builder (github.com/Saudi23723/Unified-MENA-EPG)"}

# the owner's links, read from xtream_epg.py itself (one list of links, kept in one place)
_src = open(os.path.join(ROOT, "xtream_epg.py"), encoding="utf-8").read()
OWNER_LINKS = next(ast.literal_eval(n.value) for n in ast.parse(_src).body
                   if isinstance(n, ast.Assign) and getattr(n.targets[0], "id", "") == "OWNER_LINKS")

# group -> (country code, links that may serve it, tv-logos folder)
CIS = ("iptvx",)
GROUPS = {
    "RUSSIA": ("ru", CIS, "russia"), "UKRAINE": ("ua", CIS, "ukraine"), "BELARUS": ("by", CIS, None),
    "BALTIC": ("lt", CIS, "lithuania"), "MOLDOVA": ("md", CIS, None), "UZBEKISTAN": ("uz", CIS, None),
    "ARMENIA": ("am", CIS, None), "KAZAKHSTAN": ("kz", CIS, None), "POLAND": ("pl", CIS, "poland"),
    "HUNGARY": ("hu", CIS, "hungary"), "TURKEY": ("tr", ("turkey",) + CIS, "turkey"), "GEORGIA": ("ge", CIS, None),
    "ISRAEL": ("il", CIS, "israel"), "AZERBAIJAN": ("az", CIS, "azerbaijan"), "KYRGYZSTAN": ("kg", CIS, None),
    "CZECH": ("cz", CIS, "czech-republic"), "GERMANY": ("de", ("germany",) + CIS, "germany"),
    "ITALY": ("it", ("italy",) + CIS, "italy"), "BULGARIA": ("bg", CIS, "bulgaria"),
    "NETHERLANDS": ("nl", CIS, "netherlands"), "ROMANIA": ("ro", ("romania",) + CIS, "romania"),
    "TAJIKISTAN": ("tj", CIS, None), "UK": ("uk", CIS, "united-kingdom"),
}
RU_GENRE = ("ru", CIS, "russia")  # DOCUMENTARY (RU), SPORT (RU), MOVIES (RU), KIDS (RU), MUSIC (RU), VARIOUS (RU), 4K, XXX


def group_info(g):
    core = re.sub(r"^.*?\|\s*", "", g).strip().upper()
    return GROUPS.get(core, RU_GENRE)


QUAL = re.compile(r"\b(4K|UHD|FHD|HD|SD|HEVC|ORIG|ORIGINAL|50|TV|ТВ|КАНАЛ|CHANNEL)\b", re.I)
SHIFT = re.compile(r"\(?\s*\+\s*(\d{1,2})\s*\)?")


def norm(n):
    """'Первый Канал HD (orig)' -> 'первый', shift kept apart"""
    n = html.unescape(str(n)).lower().replace("ё", "е")
    sh = SHIFT.search(n)
    shift = sh.group(1) if sh else ""
    n = SHIFT.sub(" ", n)
    n = re.sub(r"\((orig|original|резерв|backup|test|тест)\)", " ", n)
    n = QUAL.sub(" ", n)
    n = re.sub(r"[^\w]+", " ", n).strip()
    return n, shift


# ---- guides --------------------------------------------------------------------------------------------------
def channels_of(url):
    """(id, [display names]) of a guide, read until its first programme (the channel list comes first)"""
    req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/126.0"})
    out = []
    with urllib.request.urlopen(req, timeout=600) as r:
        first = r.read(2)
        unzip = zlib.decompressobj(16 + zlib.MAX_WBITS) if first == b"\x1f\x8b" else None
        buf, chunk = "", first
        while chunk:
            buf += (unzip.decompress(chunk) if unzip else chunk).decode("utf-8", "replace")
            for m in re.finditer(r'<channel\b[^>]*\bid="([^"]*)"[^>]*>(.*?)</channel>', buf, re.S):
                names = [html.unescape(x).strip() for x in re.findall(r"<display-name\b[^>]*>(.*?)</display-name>", m.group(2), re.S)]
                out.append((html.unescape(m.group(1)), names))
            if "<programme" in buf:
                break
            cut = buf.rfind("</channel>")
            if cut >= 0:
                buf = buf[cut + 10:]
            chunk = r.read(1 << 20)
    return out


def guide_index():
    idx = {}
    for src in sorted({s for _, links, _ in list(GROUPS.values()) + [RU_GENRE] for s in links}):
        url = OWNER_LINKS.get(src)
        if not url:
            continue
        try:
            chans = channels_of(url)
        except Exception as exc:  # noqa: BLE001 - one link down: its channels wait for the next run
            print(f"{src}: not read ({exc})", file=sys.stderr)
            continue
        by = collections.defaultdict(set)
        for cid, names in chans:
            for nm in names + [cid]:
                k = norm(nm)
                if k[0]:
                    by[k].add(cid)
        idx[src] = by
        print(f"{src}: {len(chans)} channels in its list", flush=True)
    return idx


# ---- logos ---------------------------------------------------------------------------------------------------
CYR = dict(zip("абвгдежзийклмнопрстуфхцчшщъыьэюяіїєґ",
               ["a", "b", "v", "g", "d", "e", "zh", "z", "i", "y", "k", "l", "m", "n", "o", "p", "r", "s", "t", "u", "f",
                "kh", "ts", "ch", "sh", "shch", "", "y", "", "e", "yu", "ya", "i", "yi", "ye", "g"]))


def slug(n):
    n, _ = norm(n)
    n = "".join(CYR.get(ch, ch) for ch in n)
    return re.sub(r"[^a-z0-9]+", "-", n).strip("-")


def tvlogos_index():
    """{folder: {slug-without-country-suffix: path}} from the tv-logos repository tree (one API call)"""
    req = urllib.request.Request("https://api.github.com/repos/tv-logo/tv-logos/git/trees/main?recursive=1", headers=UA)
    tree = json.load(urllib.request.urlopen(req, timeout=120))["tree"]
    out = collections.defaultdict(dict)
    for t in tree:
        m = re.match(r"countries/([^/]+)/(.+?)-([a-z]{2,3})\.png$", t["path"])
        if m:
            out[m.group(1)][m.group(2)] = t["path"]
    return out


WD = "https://www.wikidata.org/w/api.php"
TV_DESC = re.compile(r"канал|телеканал|телевиз|channel|television|tv station|broadcaster|telewiz|televiz|kanał|stacja|телебачен|телеканал", re.I)
TV_CLASSES = {"Q15265344", "Q1616075", "Q2001305", "Q1254874", "Q11032", "Q431289", "Q17985844", "Q15416"}


def wd(params):
    url = WD + "?" + urllib.parse.urlencode({**params, "format": "json"})
    for i in range(3):
        try:
            return json.load(urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=60))
        except Exception:  # noqa: BLE001 - Wikidata busy: try again a little later
            time.sleep(2 + 3 * i)
    return {}


def commons(file):
    f = file.replace(" ", "_")
    return "https://commons.wikimedia.org/wiki/Special:FilePath/" + urllib.parse.quote(f) + "?width=400"


def wikidata_logo(name, lang):
    """the P154 logo of a TV channel whose label or alias is exactly this name"""
    want, _ = norm(name)
    for lg in dict.fromkeys([lang, "ru", "en"]):
        hits = wd({"action": "wbsearchentities", "search": name, "language": lg, "type": "item", "limit": 7}).get("search", [])
        ids = [h["id"] for h in hits if norm(h.get("label", ""))[0] == want
               or norm(h.get("match", {}).get("text", ""))[0] == want]
        tvish = {h["id"] for h in hits if TV_DESC.search(h.get("description", ""))}
        if not ids:
            continue
        ents = wd({"action": "wbgetentities", "ids": "|".join(ids), "props": "claims"}).get("entities", {})
        for i in ids:
            cl = ents.get(i, {}).get("claims", {})
            kinds = {c["mainsnak"].get("datavalue", {}).get("value", {}).get("id") for c in cl.get("P31", [])}
            logo = [c["mainsnak"].get("datavalue", {}).get("value") for c in cl.get("P154", [])]
            if logo and logo[0] and (kinds & TV_CLASSES or i in tvish):
                return commons(logo[0])
    return ""


def main():
    chans = json.load(open(MAP, encoding="utf-8"))
    gi = guide_index()
    tl = tvlogos_index()
    print("tv-logos folders:", {k: len(v) for k, v in tl.items() if k in {g[2] for g in GROUPS.values()}})
    got_g = got_l = 0
    # the logo lookups, 8 at a time (one by one took over an hour for 3,858 channels)
    from concurrent.futures import ThreadPoolExecutor
    want = {}
    for c in chans:
        if not c.get("logo") and norm(c["name"])[0]:
            cc, _, folder = group_info(c["group"])
            want.setdefault((norm(c["name"])[0], cc), (c["name"], cc, folder))

    def look(v):
        name, cc, folder = v
        lg = wikidata_logo(re.sub(r"\s*\((orig|original)\)\s*", " ", SHIFT.sub(" ", name)).strip(), cc)
        if not lg and folder:
            p = tl.get(folder, {}).get(slug(name))
            lg = ("https://raw.githubusercontent.com/tv-logo/tv-logos/main/" + p) if p else ""
        return lg
    cache = {}
    with ThreadPoolExecutor(8) as ex:
        for n, (k, lg) in enumerate(zip(want, ex.map(look, want.values())), 1):
            cache[k] = lg
            if n % 200 == 0:
                print(f"logos: {n}/{len(want)} names looked up", flush=True)
    for c in chans:
        cc, links, folder = group_info(c["group"])
        k = norm(c["name"])
        if not c.get("epg") and k[0]:
            for src in links:
                ids = gi.get(src, {}).get(k, set())
                if len(ids) == 1:  # one channel of that name and shift, else no guess
                    c["epg"] = f"l:{src}/{next(iter(ids))}"
                    got_g += 1
                    break
        if not c.get("logo") and k[0]:
            key = (k[0], cc)
            if cache.get(key):
                c["logo"] = cache[key]
                got_l += 1
    json.dump(chans, open(MAP, "w", encoding="utf-8"), ensure_ascii=False, indent=0)
    per = collections.Counter(c["group"] for c in chans)
    gg = collections.Counter(c["group"] for c in chans if c.get("epg"))
    ll = collections.Counter(c["group"] for c in chans if c.get("logo"))
    for g in per:
        print(f"{g}: {per[g]} channels, guide {gg[g]}, logo {ll[g]}")
    print(f"total {len(chans)}: new guides {got_g}, new logos {got_l}; with guide {sum(gg.values())}, with logo {sum(ll.values())}")


if __name__ == "__main__":
    main()
