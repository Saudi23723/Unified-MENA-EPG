#!/usr/bin/env python3
"""Every channel of every playlist checked for a guide (owner, 11 Nov 2026: "check everything, on every playlist").

For each xtream/<playlist>/channel_map.json channel that has no guide (event slots and 24/7 loops left alone),
by its cleaned-up name and ONLY within the same country (or the Arabic world for an Arabic channel):
  1. its twins: the same channel in another quality or another playlist that already has ONE guide
  2. this repository's own guides (unified_mena_epg.xml, the official ones, every *_epg.xml here)
  3. the owner's own TiviMate links (OWNER_LINKS in xtream_epg.py), each for its own country
  4. US local stations: by their call sign (KABB, WFLD...) in a US guide
An exact match of the cleaned name only. When several guides of the same country bear the name, they must agree: the
one nearest the source (this repository's, the official, the provider's plain id, its copies) is given if another of
them begins its programmes at the same minutes, and none if they contradict each other (never a guess).

A guide with no programme in it is no guide (24 Dec 2026). The provider's file names 29,000 channels and has a
schedule for 14,000: the others are a name and a logo, and thousands of channels had been given one of those and
were never looked at again. Only a guide with programmes in the next day is given now, and a channel whose guide
has none is looked for again - and keeps what it has when nothing better is found.
Writes the maps (--write) and fill_missing_report.txt with what is still without a guide, group by group.

    python tools/fill_missing_epg.py [--write]
"""
from __future__ import annotations

import calendar, collections, glob, gzip, html, json, os, re, sys, time, unicodedata, urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
os.chdir(ROOT)
sys.path.insert(0, ROOT)
import official_fill, xtream_order  # noqa: E402

UA = {"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/126.0"}
ARAB = {"SA", "AE", "QA", "KW", "BH", "OM", "JO", "LB", "EG", "SY", "IQ", "PS", "YE", "MA", "DZ", "TN", "LY", "SD", "AR"}
SMALL = str.maketrans("ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡʏᴢѕх", "ABCDEFGHIJKLMNOPQRSTUVWYZSX")
QUAL = re.compile(r"\b(4K|8K|UHD|FHD|QHD|HD|SD|LQ|HQ|HEVC|H\.?26[45]|RAW|HDR|\d{2}\s*FPS|3840P|2160P|1080P?|720P?|BACKUP|"
                  r"VIP|MULTI|AAC|DOLBY|ATMOS|ULTRA|DIRECT|LIVE|ONLY|DEVICES|ON|NEW|OFFLINE|HD\+|PLUS HD)\b", re.I)
SRC247 = re.compile(r"24\s*/\s*7")
# names too plain to say which channel they are ("Sports 1", "One", "Action"): never matched by name
GENERIC = re.compile(r"^(SPORT|NEWS|MOVIES?|CINEMA|KIDS|ONE|TWO|ACTION|DRAMA|COMEDY|MUSIC|FILM|SERIES|DOCUMENTARY|LIVE|EVENT|"
                     r"FIRE|MAX|PLUS|PREMIUM|EXTRA|HITS|CLASSIC|FAMILY)\d{0,2}$")


def country_of_group(g: str, name: str) -> str | None:
    ri = [c for c in g if 0x1F1E6 <= ord(c) <= 0x1F1FF]
    if len(ri) >= 2:
        cc = chr(ord(ri[0]) - 0x1F1E6 + 65) + chr(ord(ri[1]) - 0x1F1E6 + 65)
        return {"UM": "US", "HM": "AU", "GB": "GB"}.get(cc, cc)
    if "\U0001F3F4" in g:
        return "GB"
    m = re.match(r"^\s*\|?([A-Z]{2,3})\s*[|:]", g) or re.match(r"^\s*\|?([A-Z]{2,3})\s*[|:]", name)
    if m:
        c = m.group(1)
        return {"UK": "GB", "USA": "US", "KSA": "SA", "LBN": "LB", "LEB": "LB", "JOR": "JO", "EGY": "EG", "ARA": "AR"}.get(c, c if len(c) == 2 else None)
    if re.search(r"[؀-ۿ]", g) or re.search(r"OSN|SHAHID|SHOOF|MBC|ROTANA|ARAB|ISLAM|QURAN|ALWAN|STC|THMANYAH|JORDAN|SAUDI|EGYPT|LEBAN", g, re.I):
        return "AR"
    return None


def country_of_id(cid: str, default: str | None) -> str | None:
    m = re.search(r"\.([a-z]{2})$", cid)
    if m:
        c = m.group(1).upper()
        return {"UK": "GB"}.get(c, c)
    return default


def ref_country(ref: str) -> str | None:
    """the country a guide id is for: "...Sports1.qa", "Playlist.US2BravoHDus2", "Playlist.fertequekxasus" """
    cid = ref.split("/", 1)[-1].split(":", 1)[-1]
    m = re.search(r"\.([a-z]{2})$", cid) or (re.search(r"([a-z]{2})\d?$", cid) if cid.startswith("Playlist.") else None)
    if not m:
        return None
    c = m.group(1).upper()
    return {"UK": "GB"}.get(c, c)


def same_country(ref: str, cc: str | None) -> bool:
    rc = ref_country(ref)
    return rc is None or cc is None or fam(rc) == fam(cc)


def fam(c: str | None) -> str | None:
    return "AR" if c in ARAB else c


def key(name: str) -> str:
    n = unicodedata.normalize("NFKC", str(name).translate(SMALL))
    n = re.sub(r"^\s*(\|?[A-Z]{2,4}\|?\s*[:|]\s*)+", "", n.upper())
    # brackets keep a city or a call sign ("NBC 2 [BANGOR]", "FOX (KABB)") but not a one-letter or sound tag ("(D)", "(AAC)")
    n = re.sub(r"[\(\[]\s*([A-Z]{1,2}|AAC|AC3|DOLBY ATMOS|MULTI|BACKUP|\d{1,2})\s*[\)\]]", " ", n)
    n = n.replace("&", " AND ").replace("+", " PLUS ")
    n = re.sub(r"\bMTV\s+LIVE\b", "MTVLIVE", n)              # a channel of its own, not MTV "live"
    n = QUAL.sub(" ", n)
    n = re.sub(r"\bSPORTS\b", "SPORT", n)
    n = re.sub(r"\b(TV|CHANNEL|CHANEL|القناة|قناة)\b", " ", n)
    n = re.sub(r"\bAL[\s-]+", "AL", n)
    return re.sub(r"[^A-Z0-9؀-ۿ]+", "", n)


def callsign(name: str) -> str | None:
    m = re.search(r"\b([KW][A-Z]{2,3})\b", str(name).upper())
    return m.group(1) if m and m.group(1) not in ("KIDS", "WEST", "WWE", "KING", "WORK", "WILD", "WOW", "KTV") else None


def xml_channels(raw: bytes):
    if raw[:2] == b"\x1f\x8b":
        raw = gzip.decompress(raw)
    t = raw.decode("utf-8", "replace")
    for m in re.finditer(r'<channel\b[^>]*\bid="([^"]*)"[^>]*>(.*?)</channel>', t, re.S):
        cid = html.unescape(m.group(1))
        names = [html.unescape(x) for x in re.findall(r"<display-name\b[^>]*>(.*?)</display-name>", m.group(2), re.S)]
        yield cid, names


NOTHING = re.compile(r"No listing published|لم يُعلن البث")
ROW = re.compile(r'<programme\b([^>]*)>\s*<title[^>]*>([^<]*)')
WHEN = re.compile(r'\b(start|stop|channel)="([^"]*)"')


# Ids the provider's file also files under another channel's name: only the names that fit are read.
NAMES_LIE = {"a:showtimewest.us": r"showtime", "a:Playlist.fertequeESPN2us": r"^(?!.*\+).*espn",
             "a:AlJazeeraDocumentary.qa": r"english"}
# One cleaned name, two channels: Bulgaria's Travel TV is not the Travel Channel; "beIN Sports 4K HDR" is an event slot;
# beIN VIP 5 is not Turkey's beIN Sports 5; FOX 29 is a station in four cities.
NOT_ONE = {("BG", "TRAVEL"), ("AR", "BEINSPORT"), (None, "BEINSPORT"), ("TR", "BEINSPORT5"), ("US", "FOX29"),
           ("AR", "الشرقية")}                                            # Iraq's Al Sharqiya and Kalba's in the Emirates
PROVIDER = re.compile(r"^Playlist\.(?:([A-Z]{2})\d|(?:iptvepg|ferteque).*?(uk|us|fr|de|it|es|pt|tr|au|ca|nl|pl|ro|bg)$)")


def with_programmes(raw: bytes) -> dict[str, tuple[set, int]]:
    """the channels of a guide with a programme in the next day that says something: {id: (the minutes its programmes
    begin at, how many seconds of the day they cover)}"""
    if raw[:2] == b"\x1f\x8b":
        raw = gzip.decompress(raw)
    now = time.time()
    out: dict[str, tuple[set, int]] = {}

    def epoch(stamp):
        t = calendar.timegm(time.strptime(stamp[:14], "%Y%m%d%H%M%S"))
        zone = re.search(r"([+-])(\d\d)(\d\d)$", stamp)
        return t - (int(zone[1] + "1") * (int(zone[2]) * 3600 + int(zone[3]) * 60) if zone else 0)

    for m in ROW.finditer(raw.decode("utf-8", "replace")):
        a = dict(WHEN.findall(m.group(1)))
        cid = html.unescape(a.get("channel", ""))
        if not m.group(2).strip() or NOTHING.search(m.group(2)):
            continue
        try:
            start, stop = epoch(a["start"]), epoch(a["stop"])
        except (KeyError, ValueError):
            continue
        if stop > now and start < now + 86400:
            starts, covered = out.get(cid, (set(), 0))
            starts.add(int(start) // 60)
            out[cid] = (starts, covered + int(min(stop, now + 86400) - max(start, now)))
    return out


def main():
    write = "--write" in sys.argv
    maps = {f: json.load(open(f, encoding="utf-8")) for f in sorted(glob.glob("xtream/*/channel_map.json"))}

    def has(c):
        return official_fill.override(c["name"]) or c.get("epg") or official_fill.fill(c["name"], c.get("group", ""))

    # the looping channels xtream_epg.py gives their own "24/7" line (series, Quran, replays...): not missing
    src = open("xtream_epg.py", encoding="utf-8").read()
    loop = {"re": re}
    exec(src[src.index("FILLER_247 = "):src.index("hydra_compat = set()")], loop)  # noqa: S102 - this repository's own code

    def skip(c):
        g = c.get("group", ""); gs = g.translate(loop["_SMALLCAPS"])
        if xtream_order.EVENT_GROUP.search(g) or SRC247.search(g + " " + c["name"]):
            return True
        return bool(loop["FILLER_247"].search(gs) and not loop["NOT_247"].search(gs + " " + c["name"]))

    # 2) + 3) sources: (country family, key) -> set of epg refs ; callsigns for US
    index = collections.defaultdict(set)
    calls = collections.defaultdict(set)
    known, alive = set(), {}          # every guide read, and those with programmes: {ref: (starts, seconds covered)}
    was_read = {"u:", "o:", "r:"}     # the families read this time; an id gone from a file that was read is dead too

    def dead(e):
        e = e.split("@", 1)[0]
        e = e if e[:2] in ("u:", "o:", "a:", "r:", "l:", "e:", "f:") else "u:" + e
        family = e.split("/", 1)[0] if e.startswith("l:") else e[:2]
        return e.startswith("e:") or (family in was_read and e not in alive)

    def add(ref, cid, names, default_cc, live):
        known.add(ref)
        if live:
            alive[ref] = live
        elif ref[:2] in ("a:", "l:"):
            return
        if "/Playlist.Guide." in ref:            # a copy made for one playlist's player, not a guide of its own
            return
        if ref in NAMES_LIE:
            names = [n for n in names if re.search(NAMES_LIE[ref], n, re.I)]
        m = PROVIDER.match(cid)                  # the provider writes its country in front, or with no dot before it
        cc = fam({"UK": "GB"}.get((m.group(1) or m.group(2)).upper(), (m.group(1) or m.group(2)).upper())) if m \
            else fam(country_of_id(cid, default_cc))
        for n in names + ([] if ref in NAMES_LIE else [re.sub(r"\.[a-z]{2}$", "", cid)]):
            k = key(n)
            if len(k) >= 2:
                index[(cc, k)].add(ref)
            if cc == "US":
                cs = callsign(n)
                if cs:
                    calls[cs].add(ref)

    for f in sorted(set(glob.glob("*_epg.xml")) | {"unified_mena_epg.xml"}):
        if not os.path.isfile(f) or f in ("argon_epg.xml", "hydra_epg.xml"):
            continue
        kind = "u:" if f == "unified_mena_epg.xml" else ("o:" if f.startswith("official_") else "r:" + f[:-4] + "/")
        raw = open(f, "rb").read(); live = with_programmes(raw)
        for cid, names in xml_channels(raw):
            add(kind + cid, cid, names, None, live.get(cid))
    # this repository's US guide (AT&T / Pluto / Samsung, branch att-epg; the workflow puts it here)
    att = next((f for f in ("att_epg.xml.gz", os.environ.get("ATT_EPG", "")) if f and os.path.isfile(f)), None)
    if att:
        raw = open(att, "rb").read(); live = with_programmes(raw)
        for cid, names in xml_channels(raw):
            add("a:" + cid, cid, names, None, live.get(cid))
        was_read.add("a:")
        print(f"att_epg read: {len(live)} channels with programmes")
    links = dict(re.findall(r'^\s*"(\w+)":\s*"(https?://[^"]+)"', open("xtream_epg.py", encoding="utf-8").read().split("OWNER_LINKS = {", 1)[1].split("}", 1)[0], re.M))
    link_cc = {"italy": "IT", "swiss": "CH", "germany": "DE", "portugal": "PT", "turkey": "TR", "romania": "RO", "slovenia": "SI"}
    for src, url in links.items():
        try:
            raw = urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=300).read()
            n0 = len(index); live = with_programmes(raw)
            for cid, names in xml_channels(raw):
                add(f"l:{src}/{cid}", cid, names, link_cc.get(src), live.get(cid))
            was_read.add(f"l:{src}")
            print(f"owner link {src}: read ({len(index) - n0} new names)")
        except Exception as exc:  # noqa: BLE001
            print(f"owner link {src}: not read ({exc})")

    by_key = collections.defaultdict(set)
    for (_, k2), v in index.items():
        by_key[k2] |= v

    # 1) twins: (country family, key) -> guides
    twins = collections.defaultdict(collections.Counter)
    for m in maps.values():
        for c in m:
            e = has(c)
            if e and not skip(c) and not dead(e):
                twins[(fam(country_of_group(c.get("group", ""), c["name"])), key(c["name"]))][e] += 1

    def pick(refs):
        refs = {r for r in refs if r in alive} or set(refs)
        # one guide in its own file and in the merged one is one guide: every Arab channel of this repository stood
        # in both, was a name "with two different guides", and was never given (25 Dec 2026)
        refs = {r for r in refs if not (r.startswith("r:") and "u:" + r.split("/", 1)[1] in refs)}
        if len(refs) == 1:
            return next(iter(refs))
        # several ids that are one channel in several qualities ("Alwan1_sport", "Alwan1_sport_hd", "Alwan1_sports"):
        # the plainest one; two different channels stay a "don't know"
        base = {re.sub(r"(_?(hd|sd|fhd|uhd|4k|raw|hevc)|s)$", "", r, flags=re.I) for r in refs}
        if 1 < len(refs) <= 6 and len(base) == 1:
            return min(refs, key=len)
        # one channel's own guide and the copies made for playlists ("Playlist.ferteque…"): the channel's own
        own = [r for r in refs if "Playlist." not in r]
        if len(own) == 1 and len(refs) <= 6:
            return own[0]
        # several guides of one name: the nearest to the source, if another of them says the same day
        full = [r for r in refs if r in alive and alive[r][1] >= 0.7 * max(alive[x][1] for x in refs if x in alive)]
        if not 1 < len(full) <= 12:
            return None
        rank = {"u": 0, "r": 1, "o": 2, "l": 3, "a": 4}
        best = min(full, key=lambda r: (rank.get(r[0], 5), "Playlist." in r, len(r), r))
        mine = alive[best][0]
        if any(len(mine & alive[r][0]) >= 0.6 * min(len(mine), len(alive[r][0])) for r in full if r != best):
            return best
        return None

    report, total = [], 0
    for f, m in maps.items():
        pl = f.split("/")[1]
        got = left = again = 0
        missing = collections.defaultdict(list)
        for c in m:
            old = has(c)
            if skip(c) or (old and not dead(old)) or (old and official_fill.override(c["name"])):
                continue
            g = c.get("group", ""); cc = fam(country_of_group(g, c["name"])); k = key(c["name"])
            hit = None
            if (len(k) >= 5 or (len(k) >= 3 and cc)) and not GENERIC.match(k) and (cc, k) not in NOT_ONE:
                tw = twins.get((cc, k))
                if tw and len(tw) == 1:
                    hit = next(iter(tw))
                if not hit:
                    hit = pick(index.get((cc, k), ()))
                if not hit and cc is None:       # a group with no country: one Arab guide only, never a stranger's
                    hit = pick(r for r in by_key.get(k, ()) if fam(ref_country(r)) in ("AR", None))
            if not hit and cc == "US":
                cs = callsign(c["name"])
                # a call sign is in brackets or beside its network. "Bulls vs. Nets - Week 9" and "Gardening With Monty
                # Don" are not the stations WEEK of Peoria and WITH of Ithaca, whose guides they had (25 Dec 2026)
                if cs and not re.search(r"[(\[#]\s*" + cs + r"|\b(ABC|CBS|NBC|FOX|CW|PBS|MNT|MYNETWORK|TELEMUNDO|UNIVISION|ION)\b",
                                        c["name"].upper()):
                    cs = None
                if cs:
                    refs = calls.get(cs, set())
                    # a station's main channel, not one of its sub-channels (Decades, MeTV, Comet...): the network
                    # in the channel's name must be in the guide's id
                    net = re.search(r"\b(ABC|CBS|NBC|FOX|CW|PBS|MNT|MYNETWORK|TELEMUNDO|UNIVISION|ION)\b", c["name"].upper())
                    if net:
                        refs = {r for r in refs if net.group(1) in r.upper()}
                    hit = pick(refs)
            if hit and (not same_country(hit, cc) or hit == old or (old and dead(hit))
                        or (cc is None and fam(ref_country(hit)) not in ("AR", None))):
                hit = None
            if hit and old:
                again += 1
            if hit:
                c["epg"] = hit; got += 1
            else:
                left += 1; missing[g].append(c["name"])
        total += got
        report.append(f"== {pl}: {got} channels got a guide now ({again} had one with nothing in it), {left} still without "
                      f"(events and 24/7 loops not counted)")
        for g, v in sorted(missing.items(), key=lambda x: -len(x[1])):
            report.append(f"  {len(v):4d}  {g}  ·  " + " · ".join(v[:6]))
        print(report[-1 - len(missing)] if missing else report[-1])
        if write and got:
            compact = open(f, encoding="utf-8").read(2) == "[{"       # each map keeps its own layout
            with open(f, "w", encoding="utf-8") as out:
                json.dump(m, out, ensure_ascii=False, **({"separators": (",", ":")} if compact else {"indent": 1}))
    open("fill_missing_report.txt", "w", encoding="utf-8").write("\n".join(report) + "\n")
    print(f"total {total} new guides")


if __name__ == "__main__":
    main()
