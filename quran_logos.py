#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""A logo of its own for every Quran channel (owner, 28 Dec 2026: "the channels of the Quran group: a nice logo for all
of them"): an open Quran with the reciter's name under it, drawn for this repository (logos/quran/, 108 of them).

table.json lists the spellings the playlists use for each reciter; the Samsung app reads the same file for the groups a
TV finds at the provider by itself. A Quran channel without a reciter's name gets "القرآن الكريم".
And "AR:" goes from the names of the provider's channels (owner, the same night: "without AR:, all of them").
"""
import json
import os
import re

import channel_logos as L

HERE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "logos", "quran")
LINK = L.REPO + "quran/"
_SC = str.maketrans("ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫꞯʀꜱᴛᴜᴠᴡʏᴢѕ", "ABCDEFGHIJKLMNOPQQRSTUVWYZS")
try:
    TABLE = [(k, re.compile(rx)) for k, rx in json.load(open(os.path.join(HERE, "table.json"), encoding="utf-8"))]
except (OSError, ValueError):
    TABLE = []
GROUP = re.compile(r"QURAN|قرآن|القران|قران")
ISLAMIC = re.compile(r"ISLAM|[إا]سلام")
WORD = re.compile(r"QURAA?N|قرآن|القران|القرأن|قران|سورة|\bSURAH\b|TILAWA|تلاوة|\bRECITATION")
OWN = re.compile(r"ALWAN|الوان|ألوان")                       # these have a Quran channel with its own mark
_AR = re.compile(r"^\s*\|?\s*AR\s*(?:[|:▎]|-(?=\s))\s*\|?\s*")


def plain(text):
    return re.sub(r"[ʰ-˿ᴬ-ᶿ⁰-₟]+", " ", str(text or "").translate(_SC).upper())


def no_ar(name):
    """"AR: QURAN ALAFASI TV" -> "QURAN ALAFASI TV", "|AR| ALJAZEERA 360" -> "ALJAZEERA 360"."""
    out = _AR.sub("", str(name or ""), count=1).strip()
    return out if len(out) > 1 else name


def pick(name, group, have):
    """The Quran logo this channel should have, or None to leave it as it is."""
    if not TABLE or "/logos/quran/" in (have or ""):
        return None
    n, g = plain(name), plain(group)
    ours = str(have or "").split("#")[0].endswith("/logos/quran.png")
    if n.lstrip().startswith("#") or OWN.search(n + " " + g) or not (ours or GROUP.search(g) or ISLAMIC.search(g)):
        return None
    for key, rx in TABLE:
        if key != "tafsir" and rx.search(n) or key == "tafsir" and rx.search(n) and (ours or GROUP.search(g)):
            return _own(key, n)
    if GROUP.search(g) or WORD.search(n) and (ours or not have):
        return _own("quran", n)
    return None


def _own(key, n):
    # the channel's name after "#": the apps take one picture on many different names for a stand-in, unless it is marked
    slug = re.sub(r"[^a-z0-9]+", "-", no_ar(n).lower()).strip("-")[:40]
    if len(slug) < 5 or re.search("[\u0600-\u06ff]", n):
        slug += format(abs(sum(ord(c) * (i + 7) for i, c in enumerate(n))) % 0xFFFFFF, "x")
    return f"{LINK}{key}.webp#{slug}"


def run(streams, group_of):
    """Every channel of a list; says how many got one."""
    n = 0
    for s in streams:
        new = pick(s.get("name"), group_of.get(s.get("category_id"), ""), s.get("stream_icon"))
        if new and new != s.get("stream_icon"):
            s["stream_icon"] = new
            n += 1
    return n
