#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""The American local stations (ABC, NBC, CBS, FOX, CW, PBS, Telemundo) of every playlist, and the guide of each.

Owner, 26 December 2026: "ABC, NBC, FOX, CBS: find all the EPGs; the ones without a guide move to last in the
designated group, except for the important ones, e.g. LiveNOW from FOX. I want it for all, automatically."

A provider writes one station in many ways ("US: NBC 3 (KCRA) SACRAMENTO (D) ᴿᴬᵂ", "NBC 3 Sacramento, CA FHD",
"NBC Sacramento, CA KCRA"), and the guide a playlist's map names for it may stop carrying programmes from one week to
the next while the same station goes on under another id. So the station itself is read from the name - its call
letters, or the city and the channel number (us_local_cities.json) - and at every build the station's guide is looked
for again among the ids that carry programmes that day. Two things are never done:
  * a second channel (KALB-DT2) never gets the first one's guide: it shows something else;
  * a guide whose day is plainly another network's (an ABC day under a channel called NBC) is not used, unless the
    station itself changed network (SWITCHED).
"""
from __future__ import annotations

import collections
import glob
import json
import os
import re

import us_station_calls

NETS = ("NBC", "ABC", "CBS", "FOX", "CW", "PBS", "TELEMUNDO")
_NET = r"(ABC|NBC|CBS|FOX|CW|PBS|TELEMUNDO)"
_HERE = os.path.dirname(os.path.abspath(__file__))
try:
    # "<network>|<city>" with "|<state>" or "|<channel number>" where one city's name is not enough -> call letters;
    # "WNKY2" = that station's second channel; "" = the name does not say which station it is, and nothing is guessed
    CITIES: dict[str, str] = json.load(open(os.path.join(_HERE, "us_local_cities.json"), encoding="utf-8"))
except (OSError, ValueError):
    CITIES = {}

_SMALLCAPS = str.maketrans("ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡʏᴢѕ", "ABCDEFGHIJKLMNOPQRSTUVWYZS")
STATES = ("AL AK AZ AR CA CO CT DE FL GA HI ID IL IN IA KS KY LA ME MD MA MI MN MS MO MT NE NV NH NJ NM NY NC ND OH OK "
          "OR PA RI SC SD TN TX UT VT VA WA WV WI WY DC PR VI").split()
# words that look like call letters
_NOT_CALLS = {"WEST", "WACO", "KIDS", "WILD", "WIDE", "WITH", "WARS", "KNOX", "WAY", "WAR", "WOW", "WWE", "WEB", "KEY", "KEYS", "KIT"}
_MARK = r"(?:(?:DT|LD|CD|LP|CA|D|C|L)\d?|\d)"
_TEAMS = (r"49ERS|BEARS|BENGALS|BILLS|BRONCOS|BROWNS|BUCCANEERS|CARDINALS|CHARGERS|CHIEFS|COLTS|COWBOYS|DOLPHINS|EAGLES|FALCONS|"
          r"GIANTS|JAGUARS|JETS|LIONS|PACKERS|PANTHERS|PATRIOTS|RAIDERS|RAMS|RAVENS|REDSKINS|COMMANDERS|SAINTS|SEAHAWKS|STEELERS|"
          r"TEXANS|TITANS|VIKINGS")
# stations that changed network and that the providers still list under the old one: their own guide is right
SWITCHED = {"WSPA", "WIAT", "WJTV", "KCLO", "KXMC", "KRQE", "WANF"}
# and those that changed their letters
RENAMED = {"WGCL": "WANF"}
# a network the providers file under a station's letters although it is on that station's second channel, where the
# station's own day is another network's (NBC in Beaumont is KBMT's second channel; KBMT itself is ABC)
ON_THE_SECOND = {("ABC", "KGNS"), ("ABC", "WALB"), ("ABC", "WDAM"), ("CBS", "WWAY"), ("CW", "WKRC"), ("FOX", "WEVV"), ("FOX", "WSBT"),
                 ("FOX", "WTVC"), ("FOX", "KCBA"), ("NBC", "KAIT"), ("NBC", "KBMT"), ("NBC", "KGWN"), ("NBC", "KYMA"), ("NBC", "WGBC"),
                 ("NBC", "WPBI"), ("NBC", "WPTA"), ("NBC", "WRGX"), ("NBC", "WXXV")}

_GROUP = re.compile(r"\b(ABC|NBC|FOX|CBS|CW|PBS|TELEMUNDO|LOCALS?|REGIONAL)\b")
_SORTED = re.compile(r"\b(ABC|NBC|FOX|CBS|CW|TELEMUNDO)\b|^\W*(US\s*)?LOCAL\s*$")
_NOT_GROUP = re.compile(r"SPORT|PPV|KANAL|MBC|HOTFOX|NEWS|MOVIE|KIDS|EVENT|AUSTRALIA|CANADA|FRANCE|ITAL|SPAIN|GERMAN|TURK|BRAZIL", re.I)
_US = re.compile(r"🇺🇸|🇺🇲|\bUSA?\b")

# what the networks send to the whole country, not one town's station: these keep their place whatever their guide
# says (owner: "except for the important ones, e.g. LiveNOW from FOX")
IMPORTANT = re.compile(
    r"LIVE\s*NOW|FOX\s*(WEATHER|NEWS|BUSINESS|NATION|ONE|SOCCER|DEPORTES)|\bFS\s?[12]\b|FOX\s*SPORTS\s*([12]\b|SOCCER|DEPORTES)|"
    r"\bNBC\s*NEWS|\bABC\s*NEWS|\bCBS\s*NEWS(\s*24/7)?$|\bCBSN(\s*NEWS)?$|CBS\s*SPORTS|NBC\s*SPORTS(\s*(NOW|NETWORK))?$|\bNBCSN$|"
    r"\bCNBC\b|MS\s?NOW|MSNBC|\bGOLF\b|USA\s*NETWORK|UNIVERSO|\bBRAVO\b|\bSYFY\b|\bE!|OXYGEN|NECN|NEW ENGLAND CABLE|GOOD\s*MORNING|"
    r"^(ABC|NBC|CBS|FOX|CW)(\s*\(?EAST\)?)?$", re.I)


def plain(name: str) -> str:
    """the name in capitals, without the small raised letters, the quality and the signs the providers add"""
    n = re.sub(r"[ᴬ-ᵿʰ-˿ᵃ-ᶻ⁰-⁹⁽⁾◉▼ⓧâ§]", " ", str(name).translate(_SMALLCAPS)).replace("_", " ")
    n = re.sub(r"\s+", " ", re.sub(r"[^\x20-\x7e]", " ", n)).upper().strip()
    n = re.sub(r"^\W*(?:(?:US|USA|TV|NFL TEAMS)\s*[:;|]|USA\b(?!\s*NETWORK))\s*", "", n)
    return re.sub(r"\s+", " ", re.sub(r"\b(UHD|FHD|HD|SD|4K|8K|RAW|HEVC|OFFLINE)\b|\((?:BACKUP|A|D|H|S|PC|C|#|FL|F|G|P|T)\)", " ", n)).strip()


def is_group(group: str) -> bool:
    """a group of American local stations: "🇺🇸 | NBC ᴴᴰ/ᴿᴬᵂ ⁶⁰ᶠᵖˢ", "US ʟᴏᴄᴀʟ ABC", "US REGIONAL"..."""
    g = str(group or "").translate(_SMALLCAPS)
    return bool(_US.search(g) and _GROUP.search(g.upper()) and not _NOT_GROUP.search(g))


def is_sorted(group: str) -> bool:
    """one of the groups whose stations without a guide go last: ABC, NBC, FOX, CBS, CW..."""
    g = str(group or "").translate(_SMALLCAPS).upper()
    return is_group(group) and bool(_SORTED.search(re.sub(r"^.*?\|", "", g).strip()))


def second(mark: str) -> str:
    """'' for a station's main channel, else the number of its second, third... channel ("DT2", "L2" -> "2")"""
    return mark[-1] if mark[-1:].isdigit() and mark[-1] != "1" else ""


def letters(name: str):
    """(call letters, second-channel number) as the name writes them, or None"""
    u = plain(name)
    for part in re.findall(r"[(\[]([^)\]]*)[)\]]", u):
        m = re.fullmatch(r"\s*([KW][A-Z]{2,3})(?:[- ]?TV)?[- ]?(" + _MARK + r")?(?:\s*/\s*[KW][A-Z]{2,3})?\s*", part)
        if m and m.group(1) not in _NOT_CALLS:
            return m.group(1), second(m.group(2) or "")
    if not re.search(r"\b" + _NET + r"\b", u):
        # "WCBS 2 New York", "WPIX 11 New York"
        m = re.match(r"([KW][A-Z]{2,3})(?:-?(?:TV|DT)\b|\s+\d{1,2}\b)", u)
        if m and m.group(1) not in _NOT_CALLS:
            return m.group(1), ""
        # "RI | Providence | MY WPRI-D2"
        m = re.search(r"(?:\|\s*|\bMY\s+(?:\d+\s+)?)([KW][A-Z]{2,3})(?:-(" + _MARK + r"))?$", u)
        return (m.group(1), second(m.group(2) or "")) if m and m.group(1) not in _NOT_CALLS else None
    # the last word of the name ("NBC Sacramento, CA KCRA"), the one before the network ("BURLINGTON, VT WPTZ NBC 5"),
    # or the one after the network and its number ("ABC 27 WTXL Tallahassee")
    call = r"(?<![A-Z])(?P<c>[KW][A-Z]{2,3})(?:[- ]?TV)?-?(?P<k>" + _MARK + r")?"
    for rx in (call + r"\s*$", call + r"\s+" + _NET + r"\s*[\d/]*$", r"\b" + _NET + r"\s*[\d/]*\s+" + call.replace("{2,3}", "{3}") + r"\b"):
        m = re.search(rx, u)
        if m and m.group("c") not in _NOT_CALLS:
            return m.group("c"), second(m.group("k") or "")
    return None


def read(name: str, group: str = ""):
    """(network, call letters, second-channel number, how) of a local station, how = "letters", "city" or "" (the name
    does not say which); None when it is not one town's station (FOX NEWS, NBC SPORTS BOSTON, LiveNOW from FOX...)"""
    u = re.sub(r"\b(" + _TEAMS + r")\b", " ", plain(name))
    if u.startswith("#"):
        return None
    if "TELEMUNDO" in u:                                      # "NBC (KDEN) TELEMUNDO"
        u = re.sub(r"\bNBC\b", " ", u)
    m = re.search(r"\b" + _NET + r"\s*(\d{1,2}(?:/\d{1,2})?)?\b", u)
    net, num = (m.group(1), (m.group(2) or "").split("/")[0]) if m else (None, "")
    if not net:
        g = re.search(r"\b" + _NET + r"\b", str(group or "").translate(_SMALLCAPS).upper())
        net = g.group(1) if g else None
    l = letters(name)
    if l:
        return net, RENAMED.get(l[0], l[0]), l[1], "letters"
    if not m:
        return None
    c = u[:m.start()] + " " + u[m.end():]
    sister = re.search(r"\b(PLUS|XTRA)\b", c) and num        # "FOX 5 PLUS [WASHINGTON]": the network's second station there
    c = re.sub(r"\b(NET|LOCAL|TV|PLUS|XTRA|AREA)\b", " ", c)
    c = re.sub(r"\s+", " ", re.sub(r"[\[\]()|]", " ", c).replace(".", "")).strip(" ,-/")
    st = re.search(r"[, ]\s*(" + "|".join(STATES) + r")$", c)
    state = ""
    if st and len(c) > len(st.group(0)):
        state, c = st.group(1), c[:st.start()].strip(" ,-/")
    if not c:
        return (net, "", "", "") if num else None
    key = f"{'MY' if sister else net}|{c}"
    for k in ([f"{key}|{state}"] if state else []) + ([f"{key}|{num}"] if num else []) + [key]:
        if k in CITIES:
            call = CITIES[k]
            return "MY" if sister else net, call.rstrip("0123456789"), call[-1] if call[-1:].isdigit() else "", "city" if call else ""
    call = us_station_calls.lookup(name) if num else None
    if call:
        return net, call, "", "city"
    return (net, "", "", "") if num or state else None


def sign(name: str, group: str = "") -> str:
    """the station a name says, as one word: its call letters, with the number of its second, third... channel behind
    them ("WNKY2") when that is what the name means"""
    st = read(name, group)
    if not st or not st[1]:
        return ""
    return st[1] + (st[2] or ("2" if (st[0], st[1]) in ON_THE_SECOND else ""))


def named_stations(folder: str = "xtream") -> dict:
    """{channel name: its station (sign)} of every local station in the playlists kept in this repository: what the
    playlist guide (att_epg.py) asks its sources for"""
    out: dict = {}
    for path in sorted(glob.glob(os.path.join(_HERE, folder, "*", "live_categories.json"))):
        play = os.path.dirname(path)
        lists = []
        for cats, streams in ((path, os.path.join(play, "live_streams.json")), (None, os.path.join(play, "hidden_live.json"))):
            try:
                data = json.load(open(streams, encoding="utf-8"))
                lists.append((json.load(open(cats, encoding="utf-8")), data) if cats else (data.get("cats", []), data.get("streams", [])))
            except (OSError, ValueError):
                continue
        for cats, streams in lists:
            groups = {c["category_id"]: c["category_name"] for c in cats if is_group(c["category_name"])}
            for x in streams:
                if x["category_id"] in groups:
                    word = sign(x["name"], groups[x["category_id"]])
                    if word:
                        out.setdefault(x["name"], word)
    return out


# ------------------------------------------------------------------ the stations' guides
_ID = [re.compile(r"([KW][A-Z]{2,3})(?:-?TV)?(DT\d?|LD\d?|CD\d?|LP)?\.us"),
       re.compile(r"telemundo([kw][a-z]{3})()\.us"),
       re.compile(r"Playlist\.[a-z][a-z0-9]*?(?i:ABC|CBS|NBC|FOX|CW|PBS|MNT|MY|ION|TMD|UNI)?([KW][A-Z]{2,3})(?:TV)?(DT\d?|LD\d?|CD\d?|LP|D\d)?us"),
       re.compile(r"Playlist\.USLOCALS1([KW][A-Z]{2,3})(?:TV)?(DT\d?|LD\d?|CD\d?|LP|D\d)?uslocals1"),
       re.compile(r"Playlist\.[a-z]+?([kw][a-z]{2,3})(?:tv)?(dt\d?|ld\d?|cd\d?|lp|d\d)?us")]


def station_of(cid: str):
    """(call letters, second-channel number) a guide id is about, or None"""
    for rx in _ID:
        m = rx.fullmatch(cid or "")
        if m:
            return m.group(1).upper(), second((m.group(2) or "").upper())
    return None


def station_by_names(names):
    """the station every one of a guide's names that writes call letters agrees on ("US: ABC 7 (WABC) NEW YORK",
    "ABC (WABC)"), or None"""
    said = {s for s in (letters(n) for n in names if re.search(r"[(\[ ][KW][A-Z]{2,3}\b", n)) if s}
    return said.pop() if len(said) == 1 else None


def _title(t: str) -> str:
    t = re.sub(r"[ᴬ-ᵿʰ-˿ᵃ-ᶻ]+", " ", t or "")
    return re.sub(r"[^a-z0-9]", "", t.split(" - ")[0].lower())


class Networks:
    """Which network a day of programmes belongs to, learnt from the days themselves: the titles many stations of one
    network carry and hardly any station of another (TODAY, Good Morning America, NFL on FOX...)."""

    def __init__(self, days: dict, station=station_of):
        """days: guide id -> the titles in it; station: what tells whose guide an id is"""
        net_of: dict = {}
        for k, call in CITIES.items():
            n = k.split("|", 1)[0]
            if call and n in NETS:
                net_of.setdefault(call, set()).add(n)
        count = {n: collections.Counter() for n in NETS}
        total: collections.Counter = collections.Counter()
        for cid, titles in days.items():
            s = station(cid)
            n = net_of.get(s[0]) if s and not s[1] else None
            if not n or len(n) != 1 or not titles:
                continue
            n = next(iter(n))
            total[n] += 1
            count[n].update({_title(t) for t in titles})
        self.marks: dict = {n: set() for n in NETS}
        for n in NETS:
            if total[n] < 8:
                continue
            for t, c in count[n].items():
                other = max((count[m][t] / total[m] for m in NETS if m != n and total[m] >= 8), default=0)
                if len(t) > 3 and c / total[n] >= 0.35 and other <= 0.08:
                    self.marks[n].add(t)

    def of(self, titles):
        ks = {_title(t) for t in titles}
        score = sorted(((len(self.marks[n] & ks), n) for n in NETS), reverse=True)
        if score[0][0] < 2 or score[1][0] * 2 > score[0][0]:
            return None
        return score[0][1]
