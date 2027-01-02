#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""The hour of a match, when the listings page has it wrong.

1 January 2027: Al Nassr - Al Hilal stood on the match screen at 17:30 UTC
and was played at 16:30. Al Ittihad - Al Taawoun had stood half an hour late
the day before, and Al Qadsiah - Al Khaleej stood an hour late for the day
after: the page had kept an older calendar's hour for the evening match of
every day of that round. Everything else here knew better. Thmanyah's guide,
which this repository publishes itself, had all nine matches of the round on
the league's own hours, and so had the score service.

So an hour is no longer one page's word. For every match on the board the
hours the other sources give it are laid side by side, and the row moves only
when ALL of this is true:

  * the score service has the same two sides at another hour, thirteen minutes
    to six hours away, and does not have them at the row's own hour as well
    (the women's match and the men's of the same two clubs on one day);
  * at least one more source says that same hour, to five minutes, and it is
    not a source that reads the page;
  * more sources speak for the new hour than for the old one.

One voice alone changes nothing. A source that does not answer changes
nothing. Every row that moves is named in the log, with who said what.

A ROW THAT CAME FROM A CHANNEL'S OWN GRID IS ANOTHER CASE. beIN's guide and
the Canadian ones say when the PROGRAMME begins: Millwall - Wolves stood at
12:20 for a 12:30 kickoff, and Leeds - Everton, which beIN opened with half
an hour of studio, at 19:30 for 20:00. Such a row never claimed to be the
kickoff, so the score service alone may say it, as long as the programme
begins before it and by no more than a studio's length.

WHAT WAS SETTLED IS WRITTEN DOWN, in kickoff_hours.json, because the sources
fall silent when a match begins: yallakora prints a score where the hour
stood, and the score service can miss a pass. Without the note a row would
jump back an hour in the middle of the match it had just got right. A note is
dropped a day after its match, and at once when the score service has the
match at some other hour.
"""
from __future__ import annotations

import json
import os
import re
import tempfile
import time
from datetime import datetime, timedelta, timezone

import own_guides
from epg_lib import fetch, log, norm, warn

UTC = timezone.utc
SCOREBOARD = ("https://site.web.api.espn.com/apis/site/v2/sports/soccer/all/"
              "scoreboard")
MEMORY = "kickoff_hours.json"

# The score service is asked every twenty minutes, not at every pass, and its
# last answer stands in for six hours when it does not answer.
CACHE = os.path.join(tempfile.gettempdir(), "kickoff_scores.json")
CACHE_FOR = 20 * 60
STANDS_IN_FOR = 6 * 3600

AGREE = timedelta(minutes=5)          # two sources saying one hour
SAME_HOUR = timedelta(minutes=12)     # the board's own slack between two pages
FURTHEST = timedelta(hours=6)         # farther away it is not the same kickoff
STUDIO = timedelta(minutes=100)       # how long before a kickoff a grid may open

# The guides published here that print the KICKOFF and not the studio before
# it, and that do not take their hours from the listings page. Measured on
# 1 January 2027: Alwan's 110 matches stood on the board's own minute, all of
# them, and Thmanyah's nine on the league's. beIN opens ten minutes early,
# and Fajer, Shasha and ON Sport read the page itself: none of them is a
# second opinion.
KICKOFF_GUIDES = (("Thmanyah", "thmanyah_epg.xml"),
                  ("Alwan", "alwan_sports_epg.xml"))

# THE SAME TWO NAMES CAN BE ANOTHER MATCH: the women's teams, the youth, the
# reserves. Their rows are left alone, and so is what is said about them.
OTHER_TEAMS = re.compile(
    r"\b(?:women|woman|ladies|femenin[oa]|feminin[oae]?|femminile|frauen|wsl|"
    r"nwsl|u-?\s?\d\d|under[- ]\d\d|youth|primavera|juvenil|reserves?|b team|"
    r"futsal|beach|legends|w)\b|f[ée]minine|سيدات|نسائ|تحت\s*\d|ناشئ|أساطير",
    re.I)
LIVE = re.compile(r"🔴|\blive\b|مباشر|canlı|🔵|🟢", re.I)
WAITING = re.compile(r"⏳|⏰|✅|NEXT|FINISHED|التالي|القادمة|بعد\s", re.I)
MARKS = re.compile(r"[\u2066-\u2069\u200e\u200f]|🔴|🔵|🟢")

# THE SAUDI LEAGUE'S CLUBS, in the ways the sources write them. The board's
# own test for one club in two scripts knows few of them, and its table of
# pairs is read for every league: النصر is a club in Riyadh, in Dubai and in
# Kuwait. This one is read only for a match of the Saudi competitions.
SAUDI = re.compile(r"saudi|السعودي|روشن|خادم الحرمين|king'?s? cup", re.I)
SAUDI_CLUBS = (
    ("ahli", "الأهلي"), ("ittihad itihad", "الاتحاد"), ("hilal", "الهلال"),
    ("nassr nasr", "النصر"), ("shabab", "الشباب"),
    ("qadsiah qadisiya qadisiyah qadsiya qadsiyah qadsia qadisiyya qadisiyyah",
     "القادسية"),
    ("ettifaq ittifaq etifaq", "الاتفاق"),
    ("taawoun taawon taawun taawoon", "التعاون"), ("fateh fath", "الفتح"),
    ("khaleej khalij", "الخليج"), ("riyadh riyad", "الرياض"),
    ("fayha feiha faiha feyha", "الفيحاء"), ("hazem hazm", "الحزم"),
    ("kholood khulood kholoud khulud", "الخلود"), ("neom", "نيوم"),
    ("diriyah diriyyah diraiyah diriya draih deraiya", "الدرعية"),
    ("faisaly faysaly faisali", "الفيصلي"), ("abha", "أبها"),
    ("okhdood okhdoud ukhdood", "الأخدود"), ("najma najmah", "النجمة"),
    ("damac damak dhamk", "ضمك"), ("wehda wahda", "الوحدة"),
    ("raed", "الرائد"), ("tai taee", "الطائي"), ("batin", "الباطن"),
    ("adalah adala", "العدالة"), ("orobah orubah orouba", "العروبة"),
    ("jabalain", "الجبلين"),
)
# What is written around a club's name and is not its name.
AROUND = {"al", "fc", "sc", "sfc", "cf", "club", "saudi", "saudia", "jeddah",
          "saihat", "the", "نادي", "جدة", "السعودي"}


def _plain(word: str) -> str:
    """A word without the letters its writers do not agree on."""
    word = re.sub(r"[\u064b-\u0652\u0640]", "", word)
    word = word.translate(str.maketrans("أإآىة", "اااية"))
    return word[2:] if word.startswith("ال") and len(word) > 4 else word


_SAUDI = {}
for _latin, _arabic in SAUDI_CLUBS:
    for _word in _latin.split() + [_plain(_arabic)]:
        _SAUDI[_word] = _arabic
_AROUND = {_plain(_word) for _word in AROUND}


def saudi_club(name: str) -> str:
    """Which club of the Saudi league a name is; "" when it is none of them."""
    words = [_plain(word) for word in
             re.split(r"[\s\-.'’]+", norm(name).casefold()) if word]
    words = [word for word in words if word not in _AROUND]
    if len(words) != 1:
        return ""
    word = words[0]
    return _SAUDI.get(word) or (_SAUDI.get(word[2:], "")
                                if word.startswith("al") else "")


def sides(title: str) -> tuple[str, str]:
    """The two sides of "A - B", or two empty strings."""
    parts = re.split(r"\s+-\s+", norm(MARKS.sub(" ", title or "")), maxsplit=1)
    return (parts[0], parts[1]) if len(parts) == 2 else ("", "")


def one_fixture(title: str, said: str, saudi: bool, same_match) -> bool:
    """Do two titles name one match, in any script and either order?"""
    if same_match(title, said):
        return True
    first, second = sides(title), sides(said)
    if not first[0] or not second[0]:
        return False
    if same_match(title, f"{second[1]} - {second[0]}"):
        return True
    if not saudi:
        return False
    ours, theirs = [set(map(saudi_club, pair)) for pair in (first, second)]
    return "" not in ours and len(ours) == 2 and ours == theirs


# ------------------------------------------------------------ who says what

def guides_say() -> list[tuple[str, datetime, str]]:
    """(guide, kickoff, "A - B") for every match our kickoff guides carry."""
    out = []
    for name, path in KICKOFF_GUIDES:
        for row in own_guides.programmes(path, ""):
            if not LIVE.search(row["title"]) or WAITING.search(row["title"]):
                continue
            home, away = own_guides.fixture_in(row["title"])
            if home and away:
                out.append((name, row["start"].astimezone(UTC),
                            norm(MARKS.sub(" ", f"{home} - {away}"))))
    return list(dict.fromkeys(out))


def read_scores(data: dict) -> list[tuple[str, str]]:
    """(kickoff, "home - away") for every timed match of one day's answer."""
    out = []
    for event in data.get("events") or []:
        try:
            card = event["competitions"][0]
            if card.get("timeValid") is False:
                continue                    # the day is known, not the hour
            state = (((event.get("status") or {}).get("type") or {})
                     .get("name") or "")
            if re.search(r"POSTPONED|CANCELED|CANCELLED|ABANDONED", state):
                continue
            named = {side["homeAway"]: side["team"]["displayName"]
                     for side in card["competitors"]}
            start = datetime.fromisoformat(event["date"].replace("Z", "+00:00"))
            out.append((start.astimezone(UTC).isoformat(),
                        f"{named['home']} - {named['away']}"))
        except (KeyError, IndexError, ValueError, TypeError, AttributeError):
            continue
    return out


def scores_say(session, floor: datetime, ceiling: datetime,
               path: str = CACHE) -> list[tuple[datetime, str]]:
    """The score service's hours for the board's days; [] when it is silent.

    Asked at most every twenty minutes, one question per day, once each and
    never for long: a pass must not wait for a second opinion.
    """
    now = time.time()
    try:
        with open(path, encoding="utf-8") as fh:
            kept = json.load(fh)
        kept = {day: (float(at), rows) for day, (at, rows) in kept.items()}
    except (OSError, ValueError, TypeError, AttributeError):
        kept = {}
    days, day = [], floor.astimezone(UTC).date() - timedelta(days=1)
    while day <= ceiling.astimezone(UTC).date():
        days.append(f"{day:%Y%m%d}")
        day += timedelta(days=1)
    answers = True
    for day in days:
        if now - kept.get(day, (0, []))[0] < CACHE_FOR or not answers:
            continue
        try:
            data = fetch(session, SCOREBOARD, retries=1, timeout=12,
                         params={"dates": day, "limit": "600"}).json()
            kept[day] = (now, read_scores(data))
        except Exception as exc:                              # noqa: BLE001
            answers = False                 # the others would not answer either
            warn(f"the score service did not answer ({str(exc)[:90]}) — "
                 f"hours are judged on what it said before")
    kept = {day: value for day, value in kept.items()
            if day in days and now - value[0] < STANDS_IN_FOR}
    try:
        with open(path, "w", encoding="utf-8") as fh:
            json.dump(kept, fh, ensure_ascii=False)
    except OSError:
        pass
    found = {(start, said) for _at, rows in kept.values()
             for start, said in rows}
    return sorted((datetime.fromisoformat(start), said)
                  for start, said in found)


# --------------------------------------------------------------- the verdict

def _note(title: str, start: datetime) -> str:
    return f"{norm(title)}|{start.astimezone(UTC):%Y-%m-%dT%H:%MZ}"


def verdict(event: dict, spoken: list[tuple[str, datetime, str]],
            scores: list[tuple[datetime, str]], same_match,
            opens: frozenset = frozenset()) -> dict:
    """What the other sources say about one row's hour.

    {"hour": the hour it should have or None, "by": who says it, "against":
    who says the row's own, "scores": every hour the score service has}
    """
    title, start = event["title"], event["start"]
    nothing = {"hour": None, "by": [], "against": [], "scores": []}
    competition = event.get("competition") or ""
    if OTHER_TEAMS.search(title) or OTHER_TEAMS.search(competition):
        return nothing
    saudi = bool(SAUDI.search(competition))
    a_programme = (start, norm(title)) in opens

    # Nearly every row ends here: the service has it on the same minute.
    if not a_programme and any(
            abs(at - start) <= SAME_HOUR and same_match(title, said)
            for at, said in scores):
        return dict(nothing, scores=[start])

    def about(rows):
        for who, at, said in rows:
            if abs(at - start) <= FURTHEST and not OTHER_TEAMS.search(said) \
                    and one_fixture(title, said, saudi, same_match):
                yield who, at

    hours = sorted({at for _who, at in
                    about(("scores", at, said) for at, said in scores)})
    if not hours:
        return nothing
    voices = list(about(spoken))
    against = sorted({who for who, at in voices
                      if abs(at - start) <= SAME_HOUR})
    if a_programme and not against:
        if len(hours) == 1 and timedelta(0) < hours[0] - start <= STUDIO:
            return dict(nothing, hour=hours[0], scores=hours,
                        by=["the channel's own programme opens before it"])
        return dict(nothing, scores=[start])
    if any(abs(at - start) <= SAME_HOUR for at in hours):
        return dict(nothing, scores=[start])
    against = against or ["the page"]
    found = dict(nothing, scores=hours, against=against)
    if len(hours) != 1:
        return found                        # which of the two would it be?
    found["by"] = sorted({who for who, at in voices
                          if abs(at - hours[0]) <= AGREE and who not in against})
    if found["by"] and 1 + len(found["by"]) > len(against):
        found["hour"] = hours[0]
    return found


def settle(events: list[dict], spoken: list[tuple[str, datetime, str]],
           scores: list[tuple[datetime, str]], same_match, *,
           opens: frozenset = frozenset(),
           now: datetime | None = None, path: str = MEMORY) -> list[dict]:
    """The board's rows on the hour the sources agree on, in order.

    `spoken` is (source, kickoff, "A - B") from every source but the score
    service, the listings page itself included: it speaks for its own hour.
    `opens` is (start, title) of the rows a channel's own grid gave.
    """
    now = now or datetime.now(UTC)
    try:
        with open(path, encoding="utf-8") as fh:
            notes = {key: note for key, note in json.load(fh).items()
                     if datetime.fromisoformat(note["hour"])
                     > now - timedelta(days=1)}
    except (OSError, ValueError, KeyError, TypeError, AttributeError):
        notes = {}

    out, moved, doubted = [], 0, []
    for event in events:
        found = verdict(event, spoken, scores, same_match, opens)
        key = _note(event["title"], event["start"])
        hour, by = found["hour"], found["by"]
        if hour is not None:
            notes[key] = {"hour": hour.isoformat(),
                          "by": ["the score service"] + by}
        elif key in notes:
            hour = datetime.fromisoformat(notes[key]["hour"])
            by = notes[key]["by"][1:]
            if any(abs(said - hour) > AGREE for said in found["scores"]):
                del notes[key]              # it says something else by now
                hour = None
        if hour is None:
            if found["scores"] and found["against"]:
                doubted.append(
                    f"{event['title']} {event['start']:%d/%m %H:%M}Z "
                    f"({', '.join(found['against'])}); the score service: "
                    + ", ".join(f"{at:%H:%M}" for at in found["scores"]))
            out.append(event)
            continue
        log(f"  kickoff: {event['title']} {event['start']:%d/%m %H:%M}Z -> "
            f"{hour:%H:%M}Z — the score service, {', '.join(by)}")
        out.append(dict(event, start=hour.astimezone(event["start"].tzinfo)))
        moved += 1

    for line in doubted[:20]:
        log(f"  kickoff left as it is, one voice against it: {line}")
    log(f"  kickoffs: {len(events)} looked at, {moved} moved, "
        f"{len(doubted)} in doubt")
    try:
        text = json.dumps(dict(sorted(notes.items())), ensure_ascii=False,
                          indent=1) + "\n"
        with open(path, "w", encoding="utf-8") as fh:
            fh.write(text)
    except OSError as exc:
        warn(f"the settled hours could not be written down ({exc})")
    return sorted(out, key=lambda event: event["start"])


def judge(events: list[dict], pages: dict[str, list[dict]],
          grids: list[dict], session, floor: datetime, ceiling: datetime,
          same_match, *, now: datetime | None = None,
          path: str = MEMORY) -> list[dict]:
    """settle(), with everything it needs fetched — and never in the way.

    `pages` print kickoffs, `grids` are rows a channel's own guide gave. A
    second opinion that breaks must not cost the board: whatever goes wrong
    here, the rows are published on the hours they came with.
    """
    try:
        spoken = [(who, event["start"], event["title"])
                  for who, rows in pages.items() for event in rows]
        opens = frozenset((event["start"], norm(event["title"]))
                          for event in grids)
        return settle(events, spoken + guides_say(),
                      scores_say(session, floor, ceiling), same_match,
                      opens=opens, now=now, path=path)
    except Exception as exc:                                  # noqa: BLE001
        warn(f"the kickoff hours could not be compared ({exc!r}) — every row "
             f"keeps its own")
        return events
