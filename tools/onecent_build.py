"""Builds xtream/1cent/ for the 1cent relay (cloudflare/worker_1cent.js) from a token-free copy of the 1cent /
only4.tv playlist (owner, 2 Dec 2026).

The copy is made on the owner's laptop by Documents\\CleanYourTV\\1cent-export.bat, which replaces the token with
[T]; this script refuses a file that still has one. Usage:
    python tools/onecent_build.py path/to/1cent_clean.m3u

Writes channel_map.json and category_ids.json (xtream_epg.py builds the lists, guides and logos from them, like
every playlist), a first live_categories.json / live_streams.json / cat/<id>.json so the relay answers before that
build, and owner_arrange.json (every group hidden for everyone until the owner shows them: "add all categories but
keep hidden for all users"). Guides and logos are matched later by tools/onecent_match.py (the "epg" / "logo"
fields of channel_map.json are kept when this is run again).
"""
import json
import os
import re
import sys
from datetime import datetime, timezone

OUT = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "xtream", "1cent")
OFFSET = 1000000  # the same channel in a second group: only4 id + OFFSET * n (worker_1cent.js takes id % OFFSET)

# the panel's own group names, shown in English with a flag like the other playlists
NAMES = {
    "Русские": "🇷🇺 | RUSSIA", "Українські": "🇺🇦 | UKRAINE", "Белорусские": "🇧🇾 | BELARUS", "Baltic": "🇱🇹 | BALTIC",
    "Молдова": "🇲🇩 | MOLDOVA", "Uzbekistan": "🇺🇿 | UZBEKISTAN", "Հայկական": "🇦🇲 | ARMENIA", "Казахские": "🇰🇿 | KAZAKHSTAN",
    "Polska": "🇵🇱 | POLAND", "Hungary": "🇭🇺 | HUNGARY", "Turkish": "🇹🇷 | TURKEY", "Georgia": "🇬🇪 | GEORGIA",
    "Israel": "🇮🇱 | ISRAEL", "Azerbaijan": "🇦🇿 | AZERBAIJAN", "Кыргызстан": "🇰🇬 | KYRGYZSTAN", "Czech": "🇨🇿 | CZECH",
    "Deutsch": "🇩🇪 | GERMANY", "Italy": "🇮🇹 | ITALY", "Bulgaria": "🇧🇬 | BULGARIA", "Netherlands": "🇳🇱 | NETHERLANDS",
    "Познавательные": "🌍 | DOCUMENTARY (RU)", "Romania": "🇷🇴 | ROMANIA", "Tajikistan": "🇹🇯 | TAJIKISTAN", "UK": "🇬🇧 | UK",
    "Спорт": "⚽ | SPORT (RU)", "Кино": "🎬 | MOVIES (RU)", "КиноПлюс": "🎬 | MOVIES PLUS (RU)", "Разное": "📺 | VARIOUS (RU)",
    "Детские": "🧸 | KIDS (RU)", "Музыка": "🎵 | MUSIC (RU)", "UHD": "🔷 | 4K UHD", "ХХХ": "🔞 | XXX ADULTS",
}


def parse(path):
    text = open(path, encoding="utf-8-sig").read()
    if re.search(r"token=(?!\[T\])[A-Za-z0-9]", text):
        sys.exit("this copy still has a token in it: use the file made by 1cent-export.bat")
    rows, name, grp = [], None, None
    for line in text.splitlines():
        line = line.strip()
        if line.startswith("#EXTINF"):
            name = line.split(",", 1)[1].strip() if "," in line else ""
        elif line.startswith("#EXTGRP:"):
            grp = line[8:].strip()
        elif line.startswith("http") and name:
            m = re.search(r"only4\.tv/(\d+)/", line)
            if m and grp:
                rows.append((grp, re.sub(r"\s+", " ", name), int(m.group(1))))
            name = None
    return rows


def main():
    rows = parse(sys.argv[1])
    if len(rows) < 500:
        sys.exit(f"only {len(rows)} channels read: not written")
    groups, cats = {}, []
    for g, _, _ in rows:
        if g not in groups:
            groups[g] = str(len(groups) + 1)
            cats.append({"category_id": groups[g], "category_name": NAMES.get(g, g), "parent_id": 0})
    seen, streams = {}, []
    for k, (g, name, oid) in enumerate(rows, 1):
        n = seen.get(oid, 0)
        seen[oid] = n + 1
        streams.append({"num": k, "name": name, "stream_type": "live", "stream_id": oid + OFFSET * n, "stream_icon": "",
                        "epg_channel_id": None, "added": "0", "category_id": groups[g], "custom_sid": "",
                        "tv_archive": 0, "direct_source": "", "tv_archive_duration": 0})
    os.makedirs(os.path.join(OUT, "cat"), exist_ok=True)
    dump = lambda o, f: json.dump(o, open(os.path.join(OUT, f), "w", encoding="utf-8"), ensure_ascii=True, separators=(",", ":"))
    dump(cats, "live_categories.json")
    dump(streams, "live_streams.json")
    for c in cats:
        dump([s for s in streams if s["category_id"] == c["category_id"]], f"cat/{c['category_id']}.json")
    # the list every playlist is built from (guide ids and logos found earlier are kept)
    old = {}
    if os.path.exists(os.path.join(OUT, "channel_map.json")):
        old = {c["stream_id"]: c for c in json.load(open(os.path.join(OUT, "channel_map.json"), encoding="utf-8"))}
    cmap = []
    for s in streams:
        c = {"stream_id": s["stream_id"], "name": s["name"], "group": next(x["category_name"] for x in cats if x["category_id"] == s["category_id"])}
        for k in ("epg", "logo"):
            if old.get(s["stream_id"], {}).get(k):
                c[k] = old[s["stream_id"]][k]
        cmap.append(c)
    json.dump(cmap, open(os.path.join(OUT, "channel_map.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=0)
    json.dump({"ids": {c["category_name"]: int(c["category_id"]) for c in cats}},
              open(os.path.join(OUT, "category_ids.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    arr = {"from": "claude", "saved": datetime.now(timezone.utc).isoformat(timespec="seconds"),
           "order": [c["category_id"] for c in cats], "hidden": [c["category_id"] for c in cats], "shown": [],
           "hidden_channels": [], "channel_order": {}, "names": {}}
    json.dump(arr, open(os.path.join(OUT, "owner_arrange.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    print(f"{len(cats)} groups, {len(streams)} channels written to {OUT} (all groups hidden)")


if __name__ == "__main__":
    main()
