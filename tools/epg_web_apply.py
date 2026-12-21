#!/usr/bin/env python3
"""Guide choices made on the admin site (owner, 8 Dec 2026: "change a channel's guide from the web, and it must not
fight GitHub").

The admin site only keeps the request (worker saudi1, /api/epg-ask). This writes it into the repository, the one
place the guides come from: xtream/<playlist>/web_epg.json {stream id: guide id}, a file no other job writes and
that xtream_epg.py puts before every rule. "-" means no guide; an empty choice gives the channel back to the rules.
xtream/epg_web_applied.json keeps the last request written, so a request is written once.

    python tools/epg_web_apply.py <ask.json>      (prints the playlists that changed)
"""
from __future__ import annotations

import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OK_ID = re.compile(r"^(-|([uoarle]:)?[A-Za-z0-9][A-Za-z0-9._&+'() -]{0,150})$")


def main(path):
    ask = json.load(open(path, encoding="utf-8"))
    mark = os.path.join(ROOT, "xtream", "epg_web_applied.json")
    try:
        last = int(json.load(open(mark, encoding="utf-8")).get("last") or 0)
    except Exception:  # noqa: BLE001
        last = 0
    changed, top = set(), last
    webs = {}
    for e in sorted(ask.get("edits") or [], key=lambda x: int(x.get("id") or 0)):
        n = int(e.get("id") or 0)
        if n <= last:
            continue
        top = max(top, n)
        pl, sid, epg = str(e.get("pl") or ""), str(e.get("sid") or ""), str(e.get("epg") or "").strip()
        d = os.path.join(ROOT, "xtream", pl)
        if not re.fullmatch(r"[a-z0-9]+", pl) or not os.path.isfile(os.path.join(d, "channel_map.json")) or not sid.isdigit():
            print(f"skipped request {n}: unknown playlist or channel", file=sys.stderr)
            continue
        if epg and not OK_ID.match(epg):
            print(f"skipped request {n}: not a guide id", file=sys.stderr)
            continue
        if pl not in webs:
            try:
                webs[pl] = json.load(open(os.path.join(d, "web_epg.json"), encoding="utf-8"))
            except Exception:  # noqa: BLE001
                webs[pl] = {}
        if epg:
            webs[pl][sid] = epg
        else:
            webs[pl].pop(sid, None)
        changed.add(pl)
    for pl in changed:
        p = os.path.join(ROOT, "xtream", pl, "web_epg.json")
        json.dump(dict(sorted(webs[pl].items(), key=lambda kv: int(kv[0]))), open(p, "w", encoding="utf-8"),
                  ensure_ascii=False, indent=1)
    if top != last:
        json.dump({"last": top}, open(mark, "w", encoding="utf-8"))
    print(" ".join(sorted(changed)))


if __name__ == "__main__":
    main(sys.argv[1])
