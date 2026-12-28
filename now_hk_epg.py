#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
NOW Sports (Hong Kong) — the channels' own guide (owner, 8 Dec 2026: "the Hong Kong group, why no guide?").

Source: NOW TV's own guide, the one its player reads:

  GET https://nowplayer.now.com/tvguide/epglist?channelIdList[]=<n>&channelIdList[]=<n>...&day=<1..>

It answers one list per channel asked, each programme with its name and its start / end as epoch milliseconds
(no clock to guess). Checked 8 Dec 2026: NOW Sports Prime 630, NOW Sports 1-7 631-637, Premier League 620 and
621-626, Golf 2 683, Golf 3 684 — every one with its matches (the Premier League's Spurs v Arsenal on 621, LaLiga
on 632, the BWF World Tour Finals live on 630 and 633).

Channel ids written: NowSports<channel number>.hk (the number NOW gives the channel, as the playlists show it:
"NOW SPORTS 1 631"). "Stay tuned for the next broadcast" is NOW's own filler between events and is kept as it is.
"""

from __future__ import annotations

from datetime import datetime, timezone

import xml.etree.ElementTree as ET

from epg_lib import add_programme, fetch, log, new_session, resolve_overlaps, run_main, utc_now, warn, write_xml_atomic

OUTPUT = "now_hk_epg.xml"
UTC = timezone.utc
API = "https://nowplayer.now.com/tvguide/epglist"
DAYS = 3
CHANNELS = {
    620: "NOW Sports Premier League", 621: "NOW Sports Premier League 1", 622: "NOW Sports Premier League 2",
    623: "NOW Sports Premier League 3", 624: "NOW Sports Premier League 4", 625: "NOW Sports Premier League 5",
    626: "NOW Sports Premier League 6", 627: "NOW Sports Premier League 7", 630: "NOW Sports Prime", 631: "NOW Sports 1", 632: "NOW Sports 2",
    633: "NOW Sports 3", 634: "NOW Sports 4", 635: "NOW Sports 5", 636: "NOW Sports 6", 637: "NOW Sports 7",
    683: "NOW Golf 2", 684: "NOW Golf 3",
}


def build() -> int:
    log("NOW Sports Hong Kong EPG | nowplayer.now.com tvguide")
    session = new_session({"Referer": "https://nowplayer.now.com/tvguide", "Accept": "application/json"})
    now = utc_now()
    ids = sorted(CHANNELS)
    events = {n: [] for n in ids}
    for day in range(1, DAYS + 1):
        try:
            data = fetch(session, API, params=[("channelIdList[]", str(n)) for n in ids] + [("day", str(day))]).json()
        except Exception as exc:  # noqa: BLE001 - one day not answered: the others still go out
            warn(f"NOW day {day}: {exc}")
            continue
        if not isinstance(data, list):
            warn(f"NOW day {day}: unexpected answer")
            continue
        for n, progs in zip(ids, data):
            for p in progs or []:
                try:
                    start = datetime.fromtimestamp(int(p["start"]) / 1000, tz=UTC)
                    stop = datetime.fromtimestamp(int(p["end"]) / 1000, tz=UTC)
                except Exception:
                    continue
                name = str(p.get("name") or "").strip()
                if name and stop > start:
                    events[n].append({"start": start, "stop": stop, "title": name, "desc": ""})
    root = ET.Element("tv", {"generator-info-name": "Unified MENA EPG — NOW Sports (Hong Kong)"})
    have = [n for n in ids if events[n]]
    for n in have:
        el = ET.SubElement(root, "channel", id=f"NowSports{n}.hk")
        ET.SubElement(el, "display-name", lang="en").text = f"{CHANNELS[n]} {n}"
    total = 0
    for n in have:
        seen = set()
        for e in resolve_overlaps(events[n]):
            k = (e["start"], e["title"])
            if k in seen:
                continue
            seen.add(k)
            add_programme(root, f"NowSports{n}.hk", e["start"], e["stop"], e["title"], e["desc"], category="Sport")
            total += 1
    log(f"NOW Sports: {len(have)} channels, {total} programmes")
    write_xml_atomic(root, OUTPUT, generator_name="Unified MENA EPG — NOW Sports (Hong Kong)")
    return 0


if __name__ == "__main__":
    import sys
    sys.exit(run_main(build, OUTPUT))
