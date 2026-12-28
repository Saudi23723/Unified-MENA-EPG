#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Egypt's channels and their neighbours, off elcinema's TV guide.

The owner, 24 December 2026: "make sure the guides — all of them — work and
are right". Al Hayat, Al Nahar, Sada El Balad, Thikrayat, Al Dhafra, Dubai
Zaman and a dozen more stood empty on every playlist: they pointed at names
in a provider's file that have a logo and not one programme. CBC, DMC, Ten,
Cima, Maspero Zaman and their like had programmes from an aggregated file
that names them in a translator's English — "Dad And Mum Gang" for عصابة
بابا وماما — and that filed one channel's day under another's name ten times
over (att_epg.not_a_neighbours).

elcinema.com keeps a page for each of these channels: three days, in Arabic,
every programme with its hour and its length. Its clock is the visitor's, so
it is read as elcinema_jo reads it, off TV Jordan's own news bulletins.

A page is asked for only when what is already published runs short: this
runs every half hour and the pages change once a day. One page takes a fifth
of a second, measured on 25 December, so all of them fit one pass.

This is a reader, not a guide of its own: roya_jordan_epg.py calls it.
"""
from __future__ import annotations

import os
import xml.etree.ElementTree as ET
from datetime import datetime, timedelta, timezone

import elcinema_jo
import uae_epg
from epg_lib import log, norm, utc_now, warn

UTC = timezone.utc
XMLTV_TIME = "%Y%m%d%H%M%S %z"
LOGO_BASE = ("https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/"
             "main/logos/arab")
LOGO_DIR = os.path.join("logos", "arab")
KEEP_BEHIND = timedelta(hours=12)
ENOUGH_AHEAD = timedelta(hours=36)
PAGES_A_PASS = 40
A_STANDIN = ("No listing published", "لم يُعلن البث")

# (xmltv id, logo stem, [every name a playlist uses — the first is the one
#  shown], elcinema's number for the channel)
CHANNELS = [
    ("AlHayat.eg", "al_hayat",
     ["Al Hayat", "Al Hayat TV", "Alhayat TV", "AL HAYAH", "الحياة"], 1137),
    ("AlNahar.eg", "al_nahar",
     ["Al Nahar", "Al Nahar TV", "Al Nahar One", "ALNAHAR", "النهار"], 1193),
    ("AlNaharDrama.eg", "al_nahar_drama",
     ["Al Nahar Drama", "ALNAHAR DRAMA", "النهار دراما"], 1223),
    ("SadaElBalad.eg", "sada_el_balad",
     ["Sada El Balad", "Sada ElBalad", "Sada Al Balad", "صدى البلد"], 1226),
    ("SadaElBaladDrama.eg", "sada_el_balad_drama",
     ["Sada El Balad Drama", "Sada ElBalad Drama", "صدى البلد دراما"], 1227),
    ("CBC.eg", "cbc", ["CBC", "CBC TV", "CBC Egypt", "سي بي سي"], 1198),
    ("CBCDrama.eg", "cbc_drama",
     ["CBC Drama", "سي بي سي دراما"], 1199),
    ("DMC.eg", "dmc", ["DMC", "DMC TV", "دي ام سي"], 1290),
    ("DMCDrama.eg", "dmc_drama", ["DMC Drama", "دي ام سي دراما"], 1292),
    ("ONDrama.eg", "on_drama", ["ON Drama", "اون دراما"], 1134),
    ("TeN.eg", "ten", ["TeN TV", "Ten", "Ten TV Egypt", "تن"], 1280),
    ("AlMehwar.eg", "al_mehwar",
     ["Al Mehwar", "Al Mehwar TV", "El Mehwar", "المحور"], 1145),
    ("AlKaheraWalNas.eg", "al_kahera_wal_nas",
     ["Al Kahera Wal Nas", "Al Qahera Wal Nas", "القاهرة والناس"], 1174),
    ("AlKaheraWalNas2.eg", "al_kahera_wal_nas_2",
     ["Al Kahera Wal Nas 2", "Al Qahera Wal Nas 2", "القاهرة والناس 2"], 1252),
    ("Cima.eg", "cima", ["Cima", "Cima TV", "سيما"], 1176),
    ("MasperoZaman.eg", "maspero_zaman",
     ["Maspero Zaman", "ماسبيرو زمان"], 1336),
    ("NileDrama.eg", "nile_drama", ["Nile Drama", "النيل للدراما"], 1156),
    ("AlMasriya.eg", "al_masriya",
     ["Al Masriya", "Al Masreya", "Al Masria", "المصرية"], 1119),
    ("MixOne.eg", "mix_one", ["Mix One", "ميكس وان"], 1373),
    ("Mix.eg", "mix", ["Mix", "Mix TV", "ميكس"], 1355),
    ("MixBelAraby.eg", "mix_bel_araby",
     ["Mix Bel Araby", "Mix Bil Araby", "ميكس بالعربي"], 1371),
    ("OneMovies.eg", "one_movies", ["One Movies", "وان موفيز"], 1404),
    ("OneDrama.eg", "one_drama", ["One Drama", "وان دراما"], 1405),
    ("Thikrayat.sa", "thikrayat",
     ["Thikrayat", "Thikrayat TV", "Thakarayat", "ذكريات"], 1366),
    ("SBC.sa", "sbc", ["SBC", "SBC TV", "SBC Saudi", "اس بي سي"], 1297),
    ("DubaiZaman.ae", "dubai_zaman", ["Dubai Zaman", "دبي زمان"], 1283),
    ("AlDhafra.ae", "al_dhafra",
     ["Al Dhafra", "Al Dhafra TV", "Al Dafra", "الظفرة"], 1264),
    ("FujairahTV.ae", "fujairah",
     ["Fujairah TV", "Al Fujairah", "Fujairah", "الفجيرة"], 1302),
    ("OmanTV.om", "oman_tv", ["Oman TV", "Oman", "تلفزيون عمان"], 1317),
    ("AlAraby2.qa", "al_araby_2",
     ["Al Araby 2", "Alaraby TV 2", "Al Araby TV 2", "العربي 2"], 1382),
    ("AlSaeedah.ye", "al_saeedah",
     ["Al Saeedah", "Al Saeeda", "AlSaeedah TV", "السعيدة"], 1339),
]


def carry_forward(path: str) -> dict[str, list[dict]]:
    """What the guide already holds for each of these channels."""
    ours = {xmltv_id for xmltv_id, *_ in CHANNELS}
    out: dict[str, list[dict]] = {}
    if not path or not os.path.exists(path):
        return out
    try:
        root = ET.parse(path).getroot()
    except Exception as exc:                                      # noqa: BLE001
        warn(f"Arab: previous {path} unreadable, nothing to carry: {exc}")
        return out
    for programme in root.iter("programme"):
        cid = programme.get("channel")
        title = norm(programme.findtext("title") or "")
        if cid not in ours or any(words in title for words in A_STANDIN):
            continue
        try:
            start = datetime.strptime(programme.get("start"), XMLTV_TIME)
            stop = datetime.strptime(programme.get("stop"), XMLTV_TIME)
        except (TypeError, ValueError):
            continue
        out.setdefault(cid, []).append({"start": start.astimezone(UTC),
                                        "stop": stop.astimezone(UTC),
                                        "title": title, "desc": ""})
    return out


def collect(session, previous_path: str = "") -> dict[str, list[dict]]:
    """Every channel's programmes: published already, or read now."""
    now = utc_now()
    floor = now - KEEP_BEHIND
    carried = carry_forward(previous_path)
    out: dict[str, list[dict]] = {}
    reach = {}
    for xmltv_id, *_ in CHANNELS:
        rows = [r for r in carried.get(xmltv_id, []) if r["stop"] >= floor]
        if rows:
            out[xmltv_id] = rows
        reach[xmltv_id] = max((r["stop"] for r in rows), default=floor)
    # the ones that run out first are read first
    short = sorted((c for c in CHANNELS if reach[c[0]] < now + ENOUGH_AHEAD),
                   key=lambda c: reach[c[0]])
    failed = 0
    for xmltv_id, _logo, names, number in short[:PAGES_A_PASS]:
        try:
            rows = elcinema_jo.any_channel(session, number)
        except Exception as exc:                                  # noqa: BLE001
            warn(f"Arab: elcinema's page of {names[0]} failed ({exc})")
            failed += 1
            if failed >= 3:
                warn("Arab: elcinema is not answering, the rest waits for "
                     "the next pass")
                break
            continue
        fresh = [{"start": row["start"], "stop": row["stop"],
                  "title": row["name"] or names[0], "desc": ""}
                 for row in rows if row["stop"] >= floor]
        if not fresh:
            warn(f"Arab: {names[0]} has nothing on elcinema this run")
            continue
        begins = min(r["start"] for r in fresh)
        out[xmltv_id] = [r for r in out.get(xmltv_id, [])
                         if r["stop"] <= begins] + fresh
        log(f"  {names[0]:22} {len(fresh):4} programmes from elcinema, until "
            f"{max(r['stop'] for r in fresh):%d-%m %H:%M} UTC")
    if len(short) > PAGES_A_PASS:
        log(f"  Arab: {len(short) - PAGES_A_PASS} more page(s) wait for the "
            f"next pass")
    return out


def emit(root: ET.Element, per_channel: dict[str, list[dict]]) -> int:
    """Declare the channels that have programmes and write them."""
    return uae_epg.write_channels(root, per_channel, CHANNELS, LOGO_DIR,
                                  LOGO_BASE, "Arab")
