#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""A second look for a channel whose guide has no programmes (owner, 26 December 2026: "find all the EPGs ... for all,
automatically").

The guide a playlist's map names for a channel can go empty from one week to the next, while this repository's playlist
guide still carries the same channel under another id. So every build looks again, for every channel without programmes:
  1. an American local station: the ids about that very station (us_locals.py);
  2. the guide that bears the channel's own name, letter for letter, from the channel's own country (the playlist guide is
     written with the providers' names, "US: NBC 41 (KSHB) KANSAS CITY (A) ᴿᴬᵂ");
  3. what official_fill.py knows for the name.
The first of them that has programmes is used. A guide the owner chose on the admin site is never touched, and a channel
that has programmes keeps the guide it has, unless it is a local station's and the guide is another station's.
"""
from __future__ import annotations

import collections
import gzip
import html
import os
import re

import us_locals

ARAB = {"ae", "sa", "qa", "eg", "lb", "jo", "kw", "iq", "sy", "bh", "om", "ps", "ye", "ly", "tn", "dz", "ma", "sd"}
# the country a provider writes before a name ("PRIME:", "RK:" (Roku) and "TUBI:" are American lists)
_BEFORE = {"US": "us", "USA": "us", "TV": "us", "AT&T": "us", "RK": "us", "PRIME": "us", "TUBI": "us", "UK": "uk", "NOW": "uk",
           "IRL": "ie", "IE": "ie", "CA": "ca", "CA EN": "ca", "FR": "fr", "DE": "de", "IT": "it", "ES": "es", "M+": "es", "PT": "pt",
           "MEO": "pt", "NOS": "pt", "TR": "tr", "AU": "au", "NZ": "nz", "NL": "nl", "SE": "se", "NO": "no", "DK": "dk", "FI": "fi",
           "PL": "pl", "RO": "ro", "BG": "bg", "GR": "gr", "CH": "ch", "AT": "at", "RU": "ru", "IN": "in"}


def id_country(cid: str) -> str:
    if re.search(r"(plex|uslocals1|us2?)$", cid):
        return "us"
    m = re.search(r"([a-z]{2})\d?$", cid)
    return m.group(1) if m else ""


def flag(group: str) -> str:
    """the country of a group's flag: "🇫🇷 | FRANCE" -> fr"""
    cps = [ord(ch) - 0x1F1E6 for ch in str(group or "") if 0x1F1E6 <= ord(ch) <= 0x1F1FF]
    if len(cps) >= 2:
        cc = chr(97 + cps[0]) + chr(97 + cps[1])
        return {"gb": "uk", "um": "us", "hm": "au"}.get(cc, cc)
    return "uk" if "\U0001F3F4" in str(group or "") else ""


def before(name: str) -> str:
    m = re.match(r"^\s*\|?([A-Z&+]{1,6}(?: EN)?)\|?\s*[:|]", str(name or ""))
    return _BEFORE.get(m.group(1).strip(), "") if m else ""


def same_country(name: str, group: str, cid: str) -> bool:
    """the guide is of the channel's own country: the one its name says, else its group's flag. A name with neither
    could be any country's ("MTV HD" under "SPORTS"), so it gets nothing here."""
    c, g, p = id_country(cid), flag(group), before(name)
    if p:
        return c == p
    return bool(g) and (c == g or (g in ARAB and c in ARAB))


class Finder:
    def __init__(self, path: str):
        """path: the playlist guide (att_epg.xml.gz); only its list of channels is read here"""
        self.by_name: dict = collections.defaultdict(list)
        self.whose: dict = {}
        if os.path.exists(path):
            text, more = "", True
            with gzip.open(path, "rt", encoding="utf-8", errors="replace") as f:
                while more:
                    part = f.read(1 << 22)
                    more = bool(part) and "<programme" not in part
                    text += part
            for m in re.finditer(r'<channel\b[^>]*?\bid="([^"]*)"[^>]*>(.*?)</channel>', text, re.S):
                cid = html.unescape(m.group(1))
                names = [html.unescape(n).strip() for n in re.findall(r"<display-name\b[^>]*>(.*?)</display-name>", m.group(2), re.S)]
                for n in names:
                    self.by_name[n.casefold()].append(cid)
                # whose guide an American id is: a source's own id says it ("...kshbus"); a provider's may lie
                # ("abcwjla.us" stands for WABC in New York), so there the names say it
                if re.search(r"(us2?|uslocals1)$", cid):
                    of_id, of_names = us_locals.station_of(cid), us_locals.station_by_names(names)
                    s = (of_id or of_names) if cid.startswith("Playlist.") else (of_names or of_id)
                    if s:
                        self.whose[cid] = s
        self.stations: dict = collections.defaultdict(list)
        self.seconds: dict = collections.defaultdict(list)          # call letters -> its second channels' guides
        for cid, s in self.whose.items():
            self.stations[s].append(cid)
            if s[1]:
                self.seconds[s[0]].append(cid)

    def station(self, cid: str):
        """(call letters, second-channel number) guide <cid> is about, or None"""
        return self.whose.get(cid) or us_locals.station_of(cid)

    def candidates(self, name: str, group: str):
        """(station or None, guide ids to try, the best kind first)"""
        st = us_locals.read(name, group) if us_locals.is_group(group) else None
        out = []
        if st and st[1]:
            out += self.stations.get((st[1], st[2]), [])
            if not st[2]:                 # "NBC 12 (KBMT)": the network may be on the station's second channel
                out += self.seconds.get(st[1], [])
        out += [c for c in self.by_name.get(str(name).strip().casefold(), []) if same_country(name, group, c)]
        return st, list(dict.fromkeys(out))


def fits(st, s, titles, nets) -> bool:
    """whether a guide that is station <s>'s (None: no one station's), with these titles in its day, can be local
    station <st>'s"""
    net, call, sub, how = st
    of = nets.of(titles) if titles else None
    if not how:                         # the name does not say which station it is: only a day that is this network's
        return bool(net) and of == net
    if s and s != (call, sub):
        return bool(s[0] == call and s[1] and not sub and net and of == net)
    if (net, call) in us_locals.ON_THE_SECOND and not sub:
        return False
    if sub and not s:
        return False
    return of is None or net in (None, "MY") or of == net or call in us_locals.SWITCHED
