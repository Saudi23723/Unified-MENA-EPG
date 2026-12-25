#!/usr/bin/env python3
"""Is the guide TRUE, not only full? (owner, 24 Dec 2026: "every two or three days I tell you to make sure the guides
are right, and every time you say all of it is")

Every check before this one asked whether a channel had a row on the air. A row that says "nobody listed anything" is a
row, and a match an hour late is a row: OSN had been empty for two months, Alkass for ten days, ON Sport an hour late
since Egypt left summer time, and all of them passed. This asks two other questions, every half hour (epg_monitor.yml):

  1. WHICH CHANNELS SAY NOTHING: every hour of the next day is a stand-in ("لم يُعلن البث").
  2. DO THE HOURS AGREE: every match a guide marks live is compared with the same match in every other guide, on the
     boards, and on an outside score service. A guide that starts a match after its kickoff, or far before it, is
     named, with both hours.

Reads the guides of this repository and what the apps get; asks no provider anything. Writes <out>/truth.json (branch
epg-status, beside the monitor's own files) and prints the findings.

With --arab (once a day) a third question: the Arab channels' own day against elcinema's page of the same channel, by
the hours their programmes begin at, whatever language the names are in. The MBC channels, whose guide is Shahid's
own, are read with them: when those agree the page's clock is right.

    python tools/guide_truth.py <xtream-data dir> <out dir> [--arab]
"""
from __future__ import annotations

import base64
import collections
import contextlib
import datetime as dt
import glob
import io
import json
import os
import re
import sys
import time
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, ROOT)
UTC = dt.timezone.utc
GUIDES = ("unified_mena_epg.xml", "official_sports_epg.xml", "now_hk_epg.xml", "starhub_epg.xml")
SILENT = re.compile(r"No listing published|لم يُعلن البث")
LIVE = re.compile(r"🔴|\blive\b|مباشر|canlı|🔵", re.I)
WAITING = re.compile(r"⏳|⏰|✅|NEXT|FINISHED|التالي|القادمة|بعد\s")
MARKS = re.compile(r"[\u2066-\u2069\u200e\u200f]")
# the boards print kickoffs, a channel's own guide prints when its broadcast begins
BOARD = re.compile(r"^(?:Today|Hoops|Ball|Multi|Turkish)", re.I)
EARLY, LATE = 100, 15            # minutes a broadcast may begin before the kickoff / after it
SCORES = "https://site.web.api.espn.com/apis/site/v2/sports/{sport}/scoreboard"
SPORTS = ("soccer/all", "basketball/nba", "football/nfl", "hockey/nhl")


def when(stamp: str) -> dt.datetime:
    return dt.datetime.strptime(stamp, "%Y%m%d%H%M%S %z").astimezone(UTC)


def silent(xd: str) -> list[dict]:
    """the guides the apps use that say nothing for a whole day, and how many channels sit on each"""
    users: collections.Counter = collections.Counter()
    for f in glob.glob(os.path.join(xd, "map", "*", "*.json")):
        users.update(json.load(open(f, encoding="utf-8")).values())
    now, out = int(time.time()), []
    for ref, n in users.items():
        try:
            rows = json.load(open(os.path.join(xd, "epg", ref + ".json"), encoding="utf-8"))["epg_listings"]
        except (OSError, ValueError, KeyError):
            continue
        ahead = [base64.b64decode(r["title"]).decode("utf-8", "replace") for r in rows
                 if int(r["stop_timestamp"]) > now and int(r["start_timestamp"]) < now + 86400]
        if ahead and all(SILENT.search(t) for t in ahead):
            out.append({"guide": ref, "channels": n})
    return sorted(out, key=lambda x: -x["channels"])


def fixture(title: str) -> str:
    """a row's title down to its two sides"""
    t = MARKS.sub("", title)
    t = re.sub(r"🔴\s*(?:LIVE|مباشر)?\s*·?\s*|•\s*Live\s*🔵|\[Live[^\]]*\]", "", t, flags=re.I)
    t = re.sub(r"\s+-\s+[^-]*\d{4}/\d{4}.*$", "", t)
    t = re.sub(r"^\s*(?:Live\s+)?(?:PL|EFL|NBA|NFL|SPFL|LaLiga|Serie A|WSL)?\s*:\s*", "", t)
    # "A - B · beIN 1 · Sky Main Event": the sides are one part, the channels the others
    parts = [p.strip() for p in t.split("·") if p.strip()]
    return next((p for p in parts if re.search(r"\s(?:-|–|v|vs\.?|@|x|ضد)\s", p)), parts[0] if parts else "")


def live_rows() -> list[tuple]:
    """(start, sides, channel's name, channel's id) for every match a guide marks live"""
    out, seen = [], set()
    now = dt.datetime.now(UTC)
    for f in GUIDES:
        try:
            root = ET.parse(os.path.join(ROOT, f)).getroot()
        except Exception as exc:  # noqa: BLE001
            print(f"{f} not read: {exc}")
            continue
        names = {c.get("id"): c.findtext("display-name") or "" for c in root.findall("channel")}
        for p in root.findall("programme"):
            title = p.findtext("title") or ""
            if not LIVE.search(title) or WAITING.search(title):
                continue
            start = when(p.get("start"))
            if not now - dt.timedelta(hours=12) <= start <= now + dt.timedelta(days=5):
                continue
            row = (start, fixture(title), names.get(p.get("channel")) or p.get("channel"), p.get("channel"))
            if (row[0], row[1], row[3]) not in seen:
                seen.add((row[0], row[1], row[3]))
                out.append(row)
    return sorted(out)


def scores() -> list[tuple]:
    """(kickoff, "home - away") from the score service, today and the next days; nothing when it does not answer"""
    from epg_lib import fetch, new_session
    out, session = [], new_session()
    for sport in SPORTS:
        for step in range(-1, 4):
            day = dt.datetime.now(UTC) + dt.timedelta(days=step)
            try:
                data = fetch(session, SCORES.format(sport=sport), params={"dates": f"{day:%Y%m%d}", "limit": "600"}).json()
            except Exception as exc:  # noqa: BLE001
                print(f"scores {sport} {day:%d-%m} not read: {str(exc)[:90]}")
                continue
            for e in data.get("events") or []:
                try:
                    sides = {c["homeAway"]: c["team"]["displayName"] for c in e["competitions"][0]["competitors"]}
                    out.append((dt.datetime.fromisoformat(e["date"].replace("Z", "+00:00")).astimezone(UTC),
                                f"{sides['home']} - {sides['away']}"))
                except (KeyError, IndexError, ValueError):
                    continue
    return out


def clashes(rows: list[tuple], outside: list[tuple], same) -> tuple[list[dict], int, int]:
    """matches whose hours do not agree; how many matches were compared; how many with the outside service"""
    near = dt.timedelta(hours=30)
    groups: list[list[tuple]] = []
    for row in rows:
        home = next((g for g in groups if abs(g[0][0] - row[0]) < near and same(g[0][1], row[1])), None)
        if home is None:
            groups.append([row])
        else:
            home.append(row)
    out, compared, known = [], 0, 0
    for g in groups:
        first: dict[str, tuple] = {}
        for row in g:
            first.setdefault(row[3], row)
        starts = sorted(r[0] for r in first.values())
        real = [k for k, title in outside if abs(k - starts[0]) < near and same(title, g[0][1])]
        boards = [r[0] for r in first.values() if BOARD.match(r[3])]
        if real:
            kickoff, said = min(real, key=lambda k: abs(k - starts[len(starts) // 2])), "scores"
            known += 1
        elif len(first) < 2:
            continue
        elif boards:
            kickoff, said = min(boards), "board"
        else:
            # Nobody here says the kickoff. A broadcast begins before it, by an hour as often as by half of one, so
            # the last of them is the nearest to it and only a guide far ahead of that one is wrong for certain.
            kickoff, said = starts[-1], "guides"
        compared += 1
        wrong = [r for r in first.values()
                 if not -EARLY <= (r[0] - kickoff).total_seconds() / 60 <= LATE]
        if wrong:
            out.append({"match": g[0][1][:90], "kickoff": kickoff.isoformat(), "by": said,
                        "wrong": [{"channel": r[2], "id": r[3], "start": r[0].isoformat()} for r in wrong[:12]],
                        "right": len(first) - len(wrong)})
    return out, compared, known


# elcinema's number of a channel -> the guides the apps use for it (kind/id)
ARAB = {
    1127: ["o/Shahid387238.mbc"], 1128: ["o/Shahid400917.mbc"], 1129: ["o/Shahid400919.mbc"], 1194: ["o/Shahid387251.mbc"],
    1239: ["o/Shahid387290.mbc"], 1299: ["u/Roya_RoyaTV"], 1298: ["u/AmmanTV.jo"], 1341: ["u/LBCSat.lb"], 1216: ["u/AlJadeed.lb"],
    1296: ["o/Shahid49923518527492.mbc"], 1289: ["u/RotanaCinemaKSA.sa"], 1148: ["u/RotanaCinemaEgypt.sa"], 1358: ["u/RotanaComedy.sa"],
    1147: ["u/RotanaDrama.sa"], 1217: ["u/RotanaClassic.sa"], 1188: ["u/SharjahTV.ae"], 1169: ["u/DubaiTV.ae", "a/Playlist.AE1Dubaiae"],
    1177: ["u/SamaDubai.ae", "a/Playlist.AE1SamaDubaiae"], 1261: ["u/ZeeAlwan.ae"], 1136: ["u/AbuDhabiTV.ae"], 1135: ["u/AlEmaratTV.ae"],
    1198: ["a/Playlist.AE1CBCae"], 1199: ["a/Playlist.AE1CBCDramaae"], 1290: ["a/Playlist.AE1DMCae"], 1292: ["a/Playlist.AE1DMCDramaae"],
    1280: ["a/Playlist.AE1Tenae"], 1176: ["a/Playlist.AE1Cimaae"], 1174: ["a/Playlist.AE1AlKaheraWalNasae"],
    1252: ["a/Playlist.AE1AlKaheraWalNas2ae"], 1134: ["a/Playlist.AE1OnDramaae"], 1156: ["a/Playlist.AE1NileDramaae"],
    1336: ["a/Playlist.AE1MasperoZamanae"], 1223: ["a/Playlist.AE1AlNaharDramaae"], 1297: ["a/Playlist.AE1SBCHDae"],
    1317: ["a/Playlist.AE1OmanTVHDae"], 1373: ["a/Playlist.AE1MixOneae"], 1382: ["a/Playlist.FR1Alaraby2fr"],
    1119: ["a/Playlist.CH1AlMasriyach"], 1399: ["u/MBC_Masr_Drama"], 1323: ["u/beINMovies2.qa"], 1327: ["u/beINSeries1.qa"],
}


def shift(theirs: list[int], ours: list[int]) -> tuple[float, int, float]:
    """(share of the day that begins at the same minutes, the shift in minutes that fits best, its share)"""
    if min(len(theirs), len(ours)) < 4:
        return 0.0, 0, 0.0
    few = min(len(theirs), len(ours))

    def share(by):
        return sum(any(abs(t + by * 60 - o) <= 300 for o in ours) for t in theirs) / few
    best = max(range(-720, 721, 5), key=lambda by: (round(share(by), 3), -abs(by)))
    return min(1.0, share(0)), best, min(1.0, share(best))


def arab(xd: str) -> list[dict]:
    """the Arab channels' day beside elcinema's"""
    import elcinema_jo
    from epg_lib import new_session
    session, out = new_session(), []
    elcinema_jo.PATIENCE = 400.0
    lo, hi = time.time() - 3 * 3600, time.time() + 26 * 3600
    for number, refs in ARAB.items():
        try:
            page = [r for r in elcinema_jo.any_channel(session, number) if lo <= r["start"].timestamp() < hi]
        except Exception as exc:  # noqa: BLE001
            print(f"  elcinema {number} not read: {str(exc)[:80]}")
            continue
        for ref in refs:
            try:
                rows = json.load(open(os.path.join(xd, "epg", ref + ".json"), encoding="utf-8"))["epg_listings"]
            except (OSError, ValueError, KeyError):
                rows = []
            ours = [r for r in rows if lo <= int(r["start_timestamp"]) < hi]
            same, by, share = shift([int(r["start"].timestamp()) for r in page], [int(r["start_timestamp"]) for r in ours])
            now = next((base64.b64decode(r["title"]).decode("utf-8", "replace") for r in ours
                        if int(r["start_timestamp"]) <= time.time() < int(r["stop_timestamp"])), "")
            said = next((r["name"] for r in page if r["start"].timestamp() <= time.time() < r["stop"].timestamp()), "")
            out.append({"number": number, "guide": ref, "theirs": len(page), "ours": len(ours), "same": round(same, 2),
                        "shift": by, "share": round(share, 2), "now": now[:60], "elcinema_now": said[:60]})
    return out


def on_the_page(out: str, report: dict, clock) -> None:
    """both answers as the first two rows of the admin site's list of guides (summary.json, written by epg_monitor.py
    just before this): the page shows any row it finds there, so nothing in the page itself changes"""
    path = os.path.join(out, "summary.json")
    try:
        summary = json.load(open(path, encoding="utf-8"))
    except (OSError, ValueError):
        return

    def hour(stamp: str) -> str:
        return dt.datetime.fromisoformat(stamp).astimezone(clock).strftime("%d/%m %H:%M")

    wrong, nothing = report["clashes"], report["silent"]
    said = [f"{c['match']}: {', '.join(w['channel'] for w in c['wrong'][:3])} "
            f"{hour(c['wrong'][0]['start'])} والصح {hour(c['kickoff'])}" for c in wrong[:6]]
    names = [f"{x['guide'].split('/', 1)[1]} ({x['channels']})" for x in nothing[:12]]
    rows = [("ساعات المباريات", "مقارنة الأدلة ببعضها وبموقع نتائج", "down" if wrong else "ok",
             "وقت غلط — " + " | ".join(said) if wrong else f"{report['matches']} مباراة، الساعات متطابقة"),
            ("قنوات مصدرها ساكت", "لم يُعلن البث طول اليوم", "warn" if nothing else "ok",
             f"{sum(x['channels'] for x in nothing)} قناة: " + "، ".join(names) if nothing else "ولا قناة")]
    summary["sources"] = [{"name": name, "file": what, "channels": 0, "programmes": "", "next48": 0, "ahead_h": None,
                           "updated": report["made"], "state": state, "why": why, "built": False}
                          for name, what, state, why in rows] + summary["sources"]
    json.dump(summary, open(path, "w", encoding="utf-8"), ensure_ascii=False, separators=(",", ":"))


def main(xd: str, out: str) -> int:
    with contextlib.redirect_stdout(io.StringIO()):
        import today_matches_epg
    rows = live_rows()
    found, compared, known = clashes(rows, scores(), today_matches_epg.same_match)
    nothing = silent(xd)
    report = {"made": int(time.time()), "matches": compared, "with_scores": known, "clashes": found, "silent": nothing}
    if "--arab" in sys.argv:
        report["arab"] = arab(xd)
        for x in report["arab"]:
            print(f"  ARAB | {x['number']} {x['guide']} | {x['theirs']} / {x['ours']} rows | same hours {x['same']:.0%} | best at "
                  f"{x['shift']:+d} min {x['share']:.0%} | now: {x['now']} | elcinema: {x['elcinema_now']}")
    os.makedirs(out, exist_ok=True)
    json.dump(report, open(os.path.join(out, "truth.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    on_the_page(out, report, today_matches_epg.VIEWER)
    print(f"{compared} live matches compared ({known} with the score service): {len(found)} with hours that disagree")
    for c in found:
        print(f"  WRONG HOUR | {c['match']} | kickoff {c['kickoff'][5:16]} ({c['by']}) | "
              + "; ".join(f"{w['channel']} {w['start'][5:16]}" for w in c["wrong"]))
    print(f"{len(nothing)} guide(s) say nothing for a day, on {sum(x['channels'] for x in nothing)} channel(s)")
    for x in nothing[:60]:
        print(f"  SILENT | {x['guide']} | {x['channels']} channel(s)")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1], sys.argv[2]))
