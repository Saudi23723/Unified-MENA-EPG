#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Coupang PPV — the fifteenth channel: what is on Korea's Coupang Play.

Asked for on 26 December 2026: "a Coupang PPV listing channel, where for
example Manchester United against Nottingham Forest is on it, without
saying which channel". The provider's twenty "COUPANG PLAY PPV" feeds are
only numbered, and nothing says in advance which of them a match goes to
— so the listing says the match, its hour and "Coupang PPV", and never a
number it does not know.

Nothing about the drawing, the guide or the reel is written twice: like
the Turkish PPV channel beside it, this module lends the other-sports
generator its name, mark, files and board stem for the length of one
build and hands them back after.

The rows are the broadcaster's own page on livesoccertv, the site the
football channel already reads: every match Coupang Play carries over the
coming days (the Premier League whole, the Asian Champions League...),
each with its kickoff as a true instant, so no clock is guessed.
"""
from __future__ import annotations

import os
import sys
import xml.etree.ElementTree as ET
from datetime import datetime, timedelta

import dubai_time
import live_soccer_tv
import other_sports_epg as base
from epg_lib import (add_programme, log, new_session, on_air_for, warn,
                     write_xml_atomic)

CHANNEL_ID = "CoupangPPV"
CHANNEL_AR = "🇰🇷 Coupang PPV"
SUBTITLE = "كل مباريات كوبانغ بلاي الكورية"
OUTPUT = "coupang_ppv_epg.xml"
BOARD_PREFIX = "coupang_ppv_"
LOGO = ("https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/"
        "main/logos/coupang_ppv.png")

DUBAI_OUTPUT = "dubai_coupang_ppv_epg.xml"
DUBAI_CHANNEL_ID = "CoupangPPVDubai"
DUBAI_BOARD_PREFIX = "dubai_coupang_ppv_"

# The same matches as a channel of programmes, one row for what is being
# played, for the line that stands above the twenty feeds in the playlist
# (xtream_epg.py): a guide of true instants, which every device prints in
# its own clock, where the boards print one city's.
MATCHES = "coupang_matches_epg.xml"
MATCHES_ID = "CoupangPlay.kr"
MATCHES_NAME = "COUPANG PPV LISTING"

# The broadcaster's page on the listings site.
SLUG = "coupang-play"
# What stands in the channel column of every row.
CARRIER = "Coupang PPV"

IN_ORDER = ("Football",)
RANK = {sport: place for place, sport in enumerate(IN_ORDER)}
# Eight rows a page, like every board beside it.
ON_A_PAGE = 8


def wear_this_channel(**also):
    """Put the shared generator in this channel's clothes for a block."""
    return dubai_time.the_other_clock(
        base.__dict__,
        CHANNEL_ID=CHANNEL_ID, CHANNEL_AR=CHANNEL_AR, SUBTITLE=SUBTITLE,
        OUTPUT=OUTPUT, BOARD_PREFIX=BOARD_PREFIX, LOGO=LOGO,
        IN_ORDER=IN_ORDER, RANK=RANK, BOARD_STYLE="vsport",
        MAX_ON_BOARD=ON_A_PAGE, **also)


def collect(session) -> list[dict] | None:
    """Every match of the page, in order; None if it cannot be read."""
    matches = live_soccer_tv.on_channel(session, SLUG)
    if matches is None:
        return None
    events, seen = [], set()
    for match in matches:
        key = (match["start"], match["title"].casefold())
        if key in seen:
            continue
        seen.add(key)
        events.append({"start": match["start"], "title": match["title"],
                       "competition": match["competition"],
                       "sport": "Football", "channels": [CARRIER],
                       "source": "livesoccertv"})
    return sorted(events, key=lambda e: (e["start"], e["title"]))


def said(events: list[dict]) -> str:
    """Matches in one title: the first two by name, the rest by number."""
    names = " · ".join(e["title"] for e in events[:2])
    return names + (f" · +{len(events) - 2}" if len(events) > 2 else "")


def write_matches(events: list[dict], now: datetime) -> None:
    """MATCHES: what is being played at every moment, and between matches
    what comes next. Cut at every kickoff and every end, so a match that
    starts while another is on is named the minute it starts."""
    tv = ET.Element("tv")
    channel = ET.SubElement(tv, "channel", {"id": MATCHES_ID})
    ET.SubElement(channel, "display-name").text = MATCHES_NAME
    ET.SubElement(channel, "icon", {"src": LOGO})
    ends = {id(e): e["start"] + on_air_for(e) for e in events}
    since = now - timedelta(hours=6)
    cuts = sorted({t for e in events for t in (e["start"], ends[id(e)])
                   if t > since})
    for start, stop in zip([since] + cuts, cuts):
        on = [e for e in events if e["start"] <= start < ends[id(e)]]
        if on:
            on.sort(key=lambda e: e["start"], reverse=True)
            title, listed = said(on), on
        else:
            first = next(e["start"] for e in events if e["start"] > start)
            listed = [e for e in events if e["start"] == first]
            title = f"⏰ Next: {said(listed)}"
        lines = [f"{e['title']} ({e['competition']})" if e["competition"]
                 else e["title"] for e in listed]
        add_programme(tv, MATCHES_ID, start, stop, title,
                      " | ".join(lines) + " — على واحدة من قنوات Coupang PPV",
                      category="Sports")
    write_xml_atomic(tv, MATCHES, guard_regression=False, min_programmes=1)


def build() -> int:
    now = datetime.now(base.UTC)
    with wear_this_channel():
        days = base.days_of(now)
        floor = base.start_of_day(days[0])
        ceiling = base.start_of_day(days[-1] + timedelta(days=1))

        every = collect(new_session())
        # THE PAGE DOWN IS NOT A DAY WITH NO FOOTBALL. An empty board drawn
        # over a full one would say there is no match on Coupang tonight;
        # what was published stays until the page answers again.
        if every is None and os.path.exists(OUTPUT):
            warn("Coupang Play's page did not answer — its published guide "
                 "stays as it is")
            return 0
        every = every or []
        events = [e for e in every if floor <= e["start"] < ceiling]
        log(f"  {len(every)} match(es) on the page, {len(events)} inside the "
            f"window")
        if every:
            try:
                write_matches(every, now)
            except Exception as exc:                          # noqa: BLE001
                warn(f"{MATCHES} could not be written ({exc}) — the "
                     f"published one is unchanged")

        ok = base.publish_all(events, now) == 0

        # THE SECOND CLOCK — the same rows in the Gulf's hours, on a link
        # of their own, exactly as the other channels do.
        with dubai_time.the_other_clock(
                base.__dict__,
                VIEWER=dubai_time.DUBAI, VIEWER_NAME=dubai_time.DUBAI_NAME,
                OUTPUT=DUBAI_OUTPUT, CHANNEL_ID=DUBAI_CHANNEL_ID,
                BOARD_PREFIX=DUBAI_BOARD_PREFIX):
            try:
                base.publish_all(events, now,
                                 days=dubai_time.days_the_events_span(
                                     now, events, dubai_time.DUBAI))
            except Exception as exc:                          # noqa: BLE001
                warn(f"the UAE-clock Coupang PPV guide could not be written "
                     f"({exc}) — the published one is unchanged")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(build())
