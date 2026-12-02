#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Hub Premier (StarHub, Singapore) — the Premier League channels' own guide (owner, 2 Dec 2026: "Hub Premier
channels EPG").

Source: StarHub TV+'s own metadata API, the one its apps read:

  GET https://waf-starhub-metadata-api-p001.sh-ifs.com/v3.1/epg/channels    (the channel list)
  GET https://waf-starhub-metadata-api-p001.sh-ifs.com/v3.1/epg/schedules   (one channel's programmes)

The Hub Premier channels are picked from StarHub's own channel list by their playback id (HubPremier1..,
"HubPremier12" is the one StarHub titles "Hub Premier 2"), so a channel StarHub adds for a busy match round
(Hub Premier 7, 8...) is picked up on the next run. Checked 2 Dec 2026: Hub Premier 1-6 listed, schedules
with every live match, replay and highlight, two days ahead.

Channel ids written: HubPremier1.sg ... HubPremier<N>.sg (by the number in StarHub's own title).
"""

from __future__ import annotations

import re
from datetime import datetime, timezone

import xml.etree.ElementTree as ET

from epg_lib import add_programme, fetch, log, new_session, resolve_overlaps, run_main, utc_now, warn, write_xml_atomic

OUTPUT = "starhub_epg.xml"
UTC = timezone.utc
API = "https://waf-starhub-metadata-api-p001.sh-ifs.com/v3.1/epg/"
DAYS_BACK = 1
DAYS_FORWARD = 3


def hub_channels(session) -> list[tuple[str, int, str, str]]:
    """(StarHub id, Hub Premier number, title, logo) from StarHub's own channel list"""
    data = fetch(session, API + "channels", params={"locale": "en_US", "locale_default": "en_US", "device": 1,
                                                     "limit": 500, "page": 1}).json()
    out, seen = [], set()
    for c in data.get("resources") or []:
        t = c.get("title")
        if isinstance(t, dict):
            t = t.get("en_US") or t.get("en") or next(iter(t.values()), "")
        elif isinstance(t, list):
            t = next((x.get("value") or x.get("title") for x in t if isinstance(x, dict)), "") if t else ""
        title = str(t or "").strip()
        pid = str(c.get("playback_id") or "")
        m = re.search(r"(?i)hub\s*premier\s*(\d{1,2})\b", title)
        if not m or "premier" not in pid.lower():
            if "premier" in (title + pid).lower():
                log(f"not taken: title={title!r} playback_id={pid!r}")
            continue
        n = int(m.group(1))
        if n in seen:
            continue
        seen.add(n)
        pics = c.get("pictures") or []
        logo = next((p.get("url") for p in pics if p.get("url")), "") if isinstance(pics, list) else ""
        out.append((c["id"], n, title, logo))
    return sorted(out, key=lambda x: x[1])


def schedule(session, cid: str, now: datetime) -> list[dict]:
    t0, t1 = int(now.timestamp()) - DAYS_BACK * 86400, int(now.timestamp()) + DAYS_FORWARD * 86400
    rows, page = [], 1
    while page <= 10:
        d = fetch(session, API + "schedules", params={"locale": "en_US", "locale_default": "en_US", "device": 1,
                                                       "in_channel_id": cid, "gt_end": t0, "lt_start": t1,
                                                       "limit": 200, "page": page}).json()
        rows += d.get("resources") or []
        pg = d.get("page") or {}
        if not pg or pg.get("current", 1) >= pg.get("total", 1):
            break
        page += 1
    events = []
    for p in rows:
        try:
            start = datetime.fromtimestamp(int(p["start"]), tz=UTC)
            stop = datetime.fromtimestamp(int(p["end"]), tz=UTC)
        except Exception:
            continue
        if stop <= start:
            continue
        serie = str(p.get("serie_title") or "").strip()
        title = str(p.get("title") or "").strip()
        # a live match is titled by its match in serie_title ("Manchester City vs Leeds United (MW13)") and by the
        # competition in title ("Premier League 2026/27"): the match is the programme's name
        main = serie or title
        if not main:
            continue
        desc = str(p.get("description") or "").strip()
        if serie and title and title != serie:
            desc = (title + (" · " + desc if desc else "")).strip()
        events.append({"start": start, "stop": stop, "title": main, "desc": desc})
    return resolve_overlaps(events)


def build() -> int:
    log("Hub Premier EPG | StarHub TV+ metadata API")
    session = new_session()
    now = utc_now()
    chans = hub_channels(session)
    log(f"StarHub Hub Premier channels: {[(n, t) for _, n, t, _ in chans]}")
    root = ET.Element("tv", {"generator-info-name": "Unified MENA EPG — Hub Premier (StarHub)"})
    prepared = []
    for cid, n, title, logo in chans:
        try:
            ev = schedule(session, cid, now)
        except Exception as exc:  # noqa: BLE001 - one channel down: the others still go out
            warn(f"Hub Premier {n}: {exc}")
            continue
        if ev:
            prepared.append((n, title, logo, ev))
    for n, title, logo, _ in prepared:
        el = ET.SubElement(root, "channel", id=f"HubPremier{n}.sg")
        ET.SubElement(el, "display-name", lang="en").text = f"Hub Premier {n}"
        if logo:
            ET.SubElement(el, "icon", src=logo)
    total = 0
    for n, _, _, ev in prepared:
        for e in ev:
            add_programme(root, f"HubPremier{n}.sg", e["start"], e["stop"], e["title"], e["desc"], category="Sport")
            total += 1
    log(f"Hub Premier: {len(prepared)} channels, {total} programmes")
    write_xml_atomic(root, OUTPUT, generator_name="Unified MENA EPG — Hub Premier (StarHub)")
    return 0


if __name__ == "__main__":
    import sys
    sys.exit(run_main(build, OUTPUT))
