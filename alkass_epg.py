#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Alkass (الكأس) — Qatar's sports channels, from Alkass's own TV guide.

Source: https://www.alkass.net/tvguide — the broadcaster's own page.

Why this and not beIN, which this guide read before: audited channel by
channel on the same day, the two disagree almost completely. Of the slots
that even start at the same minute, beIN's title matched Alkass's on 0 of
13 for Alkass 1, 0 of 13 for Alkass 4, 1 of 15 for Alkass 2, 1 of 17 for
Alkass 3 — beIN says "Derby Tunis" where Alkass says the Qatar Stars
League match it is actually airing. beIN also repeats Alkass 1's whole
schedule on Alkass 4 (71 of 87 slots identical) and Alkass 5's on
Alkass 7 (76 of 78). Alkass is the broadcaster; its own guide is what
goes on air.

The page carries one day, in English only, so that is what this guide
publishes: no Arabic titles, no three days ahead. That is the cost of
reading the source that is actually right.

What this guide cannot fix, and what was checked before saying so.

Alkass publishes one schedule across three channels. Read straight off
the tg-content grid on 27 August, the opening rows were identical for
one, four and eight; for two, five and seven; and for three and six —
and five and seven were the same table byte for byte. The logo column
and the tables pair correctly, nine of each, so this is the broadcaster
repeating itself and not a parser losing its place.

?day=next returns the same page, to the byte, same sha1. There is no
tomorrow to fetch; the day switcher is decorative.

Nothing better exists. epgshare's UAE feed lists Alkass One HD, Two HD,
Three and Four with four days each, which looked like the answer until
it was compared against the broadcaster on the day both cover: Alkass 2,
3 and 4 matched on nought titles out of eleven-to-thirteen shared start
times, and what they actually carry is The Best Defense, Farming the
Wild and American Airgunner — an American hunting channel wearing the
name. Alkass One agreed on three titles of twelve. Reading it would
replace a repeated schedule with a wrong one.

Parsing: the page renders the same guide twice. The collapsible cg1..cg8
list near the top duplicates rows inside a table, so it is ignored. The
grid under <div class="tg-content"> is read instead: a logo column
(one.png … eight.png, then online.png for the streaming service, which
publishes no schedule) beside one <table ... margin-right:10px> per
channel, in the same order. Each programme is a
<div class='programs' id='N'> holding its title and an explicit
"HH:MM - HH:MM" range, in Doha wall-clock, in chronological order.

The page's own "now" marker is rendered server-side at the current Doha
time, so the page is live rather than cached.

Alkass 9, 10, 11 and the two SHOOF channels are not on this page and are
not in this guide.
"""

from __future__ import annotations

import html
import re
from datetime import datetime, timedelta, timezone

import xml.etree.ElementTree as ET

from epg_lib import (
    add_programme, fetch, log, new_session, resolve_overlaps, run_main,
    utc_now, warn, with_live_badge, write_xml_atomic,
)

OUTPUT = "alkass_epg.xml"
DOHA = timezone(timedelta(hours=3))

BASE = "https://www.alkass.net/tvguide"
# The page's own day switcher: اليوم is the bare URL, غداً adds day=next.
# Alkass often serves the same page for both; a day that repeats the one
# before it is dropped rather than published twice.
DAYS = [("", 0), ("?day=next", 1)]

LOGO_BASE = "https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/main/logos"

CHANNELS = [
    (1, "AlkassOne.qa", "Alkass 1", "الكأس 1", "alkass1"),
    (2, "AlkassTwo.qa", "Alkass 2", "الكأس 2", "alkass2"),
    (3, "AlkassThree.qa", "Alkass 3", "الكأس 3", "alkass3"),
    (4, "AlkassFour.qa", "Alkass 4", "الكأس 4", "alkass4"),
    (5, "AlkassFive.qa", "Alkass 5", "الكأس 5", "alkass5"),
    (6, "AlkassSix.qa", "Alkass 6", "الكأس 6", "alkass6"),
    (7, "AlkassSeven.qa", "Alkass 7", "الكأس 7", "alkass7"),
    (8, "AlkassEight.qa", "Alkass 8", "الكأس 8", "alkass8"),
]

GRID_START = 'class="tg-content"'
# The logo column, which names the channels the tables belong to. Reading
# it instead of assuming "first table is channel 1" is what stops a single
# missing row from renaming every channel below it.
COLUMN_RE = re.compile(
    r"assets/images/(one|two|three|four|five|six|seven|eight|online)\.png")
COLUMN_NUMBER = {"one": 1, "two": 2, "three": 3, "four": 4, "five": 5,
                 "six": 6, "seven": 7, "eight": 8,
                 # the streaming service, which publishes no schedule
                 "online": 0}
# One table per channel. The timeline strip above them is a table too, but
# it carries no margin-right, which is what keeps it out.
CHANNEL_TABLE_RE = re.compile(
    r"<table style=\"width: ?\d+px; margin-right:10px\">(.*?)</table>", re.S)
PROGRAMME_RE = re.compile(
    r"<div class='programs[^']*' id='\d+'[^>]*>(?P<title>.*?)<br>\s*"
    r"<span[^>]*>(?P<start>\d{2}:\d{2}) - (?P<stop>\d{2}:\d{2})</span>", re.S)


def clean(value: str) -> str:
    return re.sub(r"\s+", " ", re.sub(r"<[^>]+>", "", html.unescape(value or ""))).strip()


def parse_page(text: str) -> dict[int, list[tuple[str, str, str]]]:
    """{alkass number: [(start "HH:MM", stop "HH:MM", title)]}, in order."""
    cut = (text or "").find(GRID_START)
    if cut < 0:
        return {}
    grid = text[cut:]

    column = COLUMN_RE.findall(grid)
    tables = CHANNEL_TABLE_RE.findall(grid)
    if len(column) != len(tables):
        # The two run in parallel, one table per logo. If they ever stop
        # matching, every channel below the gap would be renamed, so read
        # nothing rather than publish someone else's schedule.
        warn(f"alkass.net: {len(column)} channel logos but {len(tables)} "
             f"schedule tables — layout changed, not parsing")
        return {}

    out: dict[int, list[tuple[str, str, str]]] = {}
    for name, body in zip(column, tables):
        number = COLUMN_NUMBER.get(name, 0)
        if not number:
            continue
        rows = [(m.group("start"), m.group("stop"), clean(m.group("title")))
                for m in PROGRAMME_RE.finditer(body)]
        if rows:
            out[number] = rows
    return out


def to_datetimes(rows: list[tuple[str, str, str]], day: datetime) -> list[dict]:
    """Turn one channel's "HH:MM - HH:MM" rows into absolute Doha times.

    The rows run in broadcast order from midnight, so a stop that is not
    after its start has run past midnight, and so has a start that goes
    backwards against the row before it.
    """
    events: list[dict] = []
    offset = 0
    previous: datetime | None = None

    for start_hm, stop_hm, title in rows:
        if not title:
            continue
        try:
            start = datetime.combine(
                day.date(), datetime.strptime(start_hm, "%H:%M").time(), DOHA)
            stop = datetime.combine(
                day.date(), datetime.strptime(stop_hm, "%H:%M").time(), DOHA)
        except ValueError:
            continue

        start += timedelta(days=offset)
        if previous is not None and start < previous:
            offset += 1
            start += timedelta(days=1)
        stop += timedelta(days=offset)
        if stop <= start:
            stop += timedelta(days=1)

        previous = start
        events.append({"start": start, "stop": stop, "title": title})
    return events


def fetch_day(session, suffix: str) -> dict[int, list[tuple[str, str, str]]]:
    """One page. Never raises: a page that fails costs that day only."""
    try:
        page = fetch(session, BASE + suffix).text
    except Exception as exc:
        warn(f"alkass.net{suffix or ' (today)'} failed: {exc}")
        return {}
    return parse_page(page)


# WHILE ALKASS.NET CANNOT BE READ. The site was rebuilt in the middle of
# December 2026 as a page that is empty until a browser runs its scripts, and
# the grid this reader lives on is gone from it: from 15 December every hour of
# the eight channels said "لم يُعلن البث", and nobody was told. yallakora's
# match centre names the channel of every match, "الكاس 1" among them, so the
# matches at least are here until the broadcaster's own day can be read again.
NAMED = re.compile(r"(?:الك[اأ]س|al\s?kass?)\s*(?:HD\s*)?([1-8٠-٩])", re.I)
MATCH_LASTS = timedelta(hours=2)


def kass_numbers(label: str) -> list[int]:
    """"الكاس 1" -> [1]; "الكأس HD 2 - الكأس ٣" -> [2, 3]."""
    return [n for n in dict.fromkeys(int(d) for d in NAMED.findall(label or ""))
            if 1 <= n <= 8]


def matches_elsewhere(session) -> dict[int, list[dict]]:
    """{alkass number: [match rows]} from yallakora, or {}."""
    import yallakora
    floor = utc_now() - timedelta(hours=6)
    out: dict[int, list[dict]] = {}
    for one in yallakora.fetch_events(session, floor, floor + timedelta(days=4)):
        for label in one["channels"]:
            for number in kass_numbers(label):
                out.setdefault(number, []).append({
                    "start": one["start"], "stop": one["start"] + MATCH_LASTS,
                    "title": with_live_badge(one["title"])})
                log(f"  Alkass {number}: {one['start']:%d-%m %H:%M} UTC "
                    f"{one['title']} (yallakora)")
    return out


def build() -> int:
    log("ALKASS (الكأس) EPG | alkass.net official guide")
    session = new_session()
    today = utc_now().astimezone(DOHA)

    per_channel: dict[int, list[dict]] = {}
    seen: list[dict[int, list[tuple[str, str, str]]]] = []

    for suffix, day_offset in DAYS:
        parsed = fetch_day(session, suffix)
        label = f"day+{day_offset}"
        if not parsed:
            log(f"  {label}: nothing published")
            continue
        if parsed in seen:
            # Alkass serves the same page for اليوم and غداً when tomorrow
            # is not ready; publishing it twice would invent a schedule.
            log(f"  {label}: same page as the day before it — skipped")
            continue
        seen.append(parsed)

        day = today + timedelta(days=day_offset)
        log(f"  {label} ({day:%Y-%m-%d}): "
            f"{sum(len(v) for v in parsed.values())} rows across "
            f"{len(parsed)} channels")
        for number, rows in parsed.items():
            per_channel.setdefault(number, []).extend(to_datetimes(rows, day))

    borrowed = False
    if not per_channel:
        warn("alkass.net gave no schedule: the matches come from yallakora")
        try:
            per_channel = matches_elsewhere(session)
        except Exception as exc:                            # noqa: BLE001
            warn(f"yallakora failed too: {exc}")
        borrowed = bool(per_channel)

    if not per_channel:
        # write_xml_atomic keeps the previous file rather than publishing an
        # empty one, so a bad fetch costs nothing.
        write_xml_atomic(ET.Element("tv"), OUTPUT,
                         generator_name="Unified MENA EPG — Alkass")
        return 0

    root = ET.Element("tv", {"generator-info-name": "Unified MENA EPG — Alkass"})
    # with matches alone, a channel without one today is declared all the same
    with_data = [c for c in CHANNELS if borrowed or per_channel.get(c[0])]
    missing = [c[3] for c in CHANNELS if not per_channel.get(c[0])]
    if missing:
        log(f"No schedule published for: {', '.join(missing)}")

    for _number, xid, en_name, ar_name, key in with_data:
        ch = ET.SubElement(root, "channel", id=xid)
        # English first: a player shows the first display-name it can use.
        ET.SubElement(ch, "display-name", lang="en").text = en_name
        ET.SubElement(ch, "display-name", lang="ar").text = ar_name
        ET.SubElement(ch, "icon", src=f"{LOGO_BASE}/{key}.png")

    total = 0
    for number, xid, _en_name, _ar_name, _key in with_data:
        for ev in resolve_overlaps(sorted(per_channel.get(number, []),
                                          key=lambda e: e["start"])):
            add_programme(root, xid, ev["start"], ev["stop"], ev["title"],
                          category="الرياضة")
            total += 1

    log(f"Alkass: {len(with_data)}/{len(CHANNELS)} channels, {total} programmes")

    # The owner's second playlist (Family4k) rides this link — the one its
    # player has on for it (alwan_channels_epg.add_playlist_guide_to). A
    # failure there publishes the Alkass guide exactly as it was.
    try:
        import alwan_channels_epg
        alwan_channels_epg.add_playlist_guide_to(root, OUTPUT)
    except Exception as exc:                                # noqa: BLE001
        warn(f"playlist channels skipped: {exc}")

    # Al Mamlaka here too, for the owner to assign by hand: SAIF Jo carries
    # it, and this link, the one the player reads for Family4k, lists it as
    # well ("خليها تبين على ال list"). The Playlist.Guide. id keeps it off
    # the merged link, which has it from the Roya file already.
    try:
        import mamlaka_epg
        mamlaka_epg.emit(root, mamlaka_epg.collect(),
                         channel_id="Playlist.Guide.AlMamlaka")
    except Exception as exc:                                # noqa: BLE001
        warn(f"Al Mamlaka skipped: {exc}")
    # The owner's hand-assign channels (Hydra, NEWS 24/7, ...) here too (see
    # alwan_channels_epg.add_hand_channel_to).
    try:
        import alwan_channels_epg
        alwan_channels_epg.add_hand_channels_to(root)
    except Exception as exc:                                # noqa: BLE001
        warn(f"hand-assign channels skipped: {exc}")

    # This guide moved from beIN's four-day guide to Alkass's own one-day
    # one, so it is a third of the size it used to be by design and the
    # previous file is no longer a fair yardstick — the collapse guard
    # would refuse every run forever. An absolute floor protects it
    # instead: eight channels of a real day never comes to under 60.
    # HARD SIZE CEILING. alkass_epg.xml rides to GitHub, which rejects any
    # file over 100 MB, and the carried playlist guide balloons to ~500k rows
    # (~100 MB) whenever the coverage list that trims it to ~1,100 channels is
    # unreachable. When that happens the whole "Build every EPG" push is rejected
    # and every guide goes stale (owner, 11 & 15 Dec 2026). So guarantee the file
    # fits, whatever filled it: if it is over the ceiling, drop the carried
    # Playlist.Guide.* rows that start furthest out (a now/next guide needs the
    # soonest ones) until it is safely under, then drop channels left with none.
    CEILING = 80_000_000
    blob = ET.tostring(root, encoding="utf-8")
    if len(blob) > CEILING:
        kids = list(root)
        carried = [c for c in kids if c.tag == "programme"
                   and (c.get("channel") or "").startswith("Playlist.Guide.")]
        sample = carried[:3000]
        avg = max(1.0, sum(len(ET.tostring(c, encoding="utf-8"))
                           for c in sample) / max(1, len(sample)))
        need = min(len(carried), int((len(blob) - CEILING) / avg) + 15000)
        if need > 0:
            latest = sorted(carried, key=lambda c: c.get("start") or "",
                            reverse=True)[:need]
            drop = {id(c) for c in latest}
            root[:] = [c for c in kids if id(c) not in drop]
            # channels whose every row was dropped are empty now — leave none behind
            alive = {p.get("channel") for p in root.findall("programme")}
            kids = [c for c in root if not (c.tag == "channel"
                    and (c.get("id") or "").startswith("Playlist.Guide.")
                    and c.get("id") not in alive)]
            root[:] = kids
            after = len(ET.tostring(root, encoding="utf-8"))
            log(f"alkass size guard: file was {len(blob)//1_000_000} MB, dropped "
                f"{need} carried row(s) -> {after//1_000_000} MB (ceiling "
                f"{CEILING//1_000_000} MB)")

    write_xml_atomic(root, OUTPUT, guard_regression=False, min_programmes=60,
                     generator_name="Unified MENA EPG — Alkass")
    return 0


if __name__ == "__main__":
    import sys
    sys.exit(run_main(build, OUTPUT))
