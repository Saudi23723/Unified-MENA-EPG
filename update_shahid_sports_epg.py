#!/usr/bin/env python3
import html
import re
import sys
from collections import defaultdict
from datetime import date, datetime, timedelta, timezone
from pathlib import Path
from urllib.parse import urljoin

import requests
from bs4 import BeautifulSoup
from zoneinfo import ZoneInfo
import xml.etree.ElementTree as ET

import live_soccer_tv

from epg_lib import (
    COMPETITION_NAME, fill_wait, fold_name, is_channel_name, is_not_a_team,
    label_fixtures, merge_transliterations,
    with_live_badge,
)

# -----------------------------------------------------------------------------
# Shahid Sports Guide EPG
# - ONE Guide channel only
# - Text/HTML sources only; NO OCR
# - Keeps "لا توجد مباريات مجدولة" when no verified matches are found
# - Every detected match appears on the EPG strip at kickoff time
# - Description shows the whole day's schedule in source time only
# -----------------------------------------------------------------------------

RIYADH_TZ = ZoneInfo("Asia/Riyadh")
LIVE_SOCCER_TV_TZ = ZoneInfo("America/New_York")  # LiveSoccerTV HTML schedule is rendered in US Eastern time
NOW = datetime.now(RIYADH_TZ)

OUT = Path("shahid_sports_epg.xml")
CHANNEL_ID = "ShahidSportsGuide"

GOAL_HOME = "https://www.goal.com/ar"
KOOORA_HOME = "https://www.kooora.com/"
SCORES365_HOME = "https://www.365scores.com/ar/news/magazine/"
LIVE_SOCCER_TV = "https://www.livesoccertv.com/channels/shahid/"
LIVE_FOOTBALL_TV = "https://www.livefootballtv.info/channel/mbc-shahid-sports"
BUNDESLIGA_MATCHDAY = "https://www.bundesliga.com/en/bundesliga/matchday/2026-2027/{matchday}"
BUNDESLIGA_PRESEASON = "https://www.bundesliga.com/en/bundesliga/news/2026-27-pre-season-plans-tours-friendly-fixtures-results-bayern-munich-37680"

KEEP_DAYS_BACK = 1
KEEP_DAYS_FORWARD = 14

HEADERS = {
    "User-Agent": (
        "Mozilla/5.0 (X11; Linux x86_64) "
        "AppleWebKit/537.36 (KHTML, like Gecko) "
        "Chrome/126.0 Safari/537.36"
    ),
    "Accept-Language": "ar,en;q=0.8",
}

SOURCE_PRIORITY = {
    "365Scores": 100,
    "Goal": 90,
    "Kooora": 85,
    "LiveSoccerTV": 80,
    "LiveFootballTV": 75,
    "BundesligaOfficial": 110,
}

TIME_RE = re.compile(r"(?<!\d)([01]?\d|2[0-3])[:.]([0-5]\d)(?!\d)")
TIME_AMPM_RE = re.compile(
    r"(?<!\d)(1[0-2]|0?[1-9])[:.]([0-5]\d)\s*(am|pm|a\.m\.|p\.m\.)\b",
    re.I,
)

SHAHID_RE = re.compile(
    r"(?:\bshahid\b(?:\s*(?:vip|sports?|plus))?)"
    r"|(?:\bmbc\s*shahid\b)"
    # "MBC Sport" is the Arabic broadcaster. "MBC Sports+" is a Korean
    # channel of no relation, and livesoccertv lists it, so the plus sign
    # has to be excluded or a K-League match lands on this guide.
    r"|(?:\bmbc\s*sports?\b(?!\s*\+))"
    r"|(?:شاهد(?:\s*(?:vip|سبورت|الرياضية))?)",
    re.I,
)

AR_MONTHS = {
    "يناير": 1,
    "فبراير": 2,
    "مارس": 3,
    "أبريل": 4,
    "ابريل": 4,
    "مايو": 5,
    "يونيو": 6,
    "يوليو": 7,
    "أغسطس": 8,
    "اغسطس": 8,
    "سبتمبر": 9,
    "أكتوبر": 10,
    "اكتوبر": 10,
    "نوفمبر": 11,
    "ديسمبر": 12,
}

EN_MONTHS = {
    "january": 1,
    "february": 2,
    "march": 3,
    "april": 4,
    "may": 5,
    "june": 6,
    "july": 7,
    "august": 8,
    "september": 9,
    "october": 10,
    "november": 11,
    "december": 12,
    "jan": 1,
    "feb": 2,
    "mar": 3,
    "apr": 4,
    "jun": 6,
    "jul": 7,
    "aug": 8,
    "sep": 9,
    "sept": 9,
    "oct": 10,
    "nov": 11,
    "dec": 12,
}

NOISE_WORDS = {
    "mbc shahid sports",
    "shahid",
    "shahid vip",
    "shahid sports",
    "coppa italia",
    "bundesliga",
    "dfl-supercup",
    "dfl supercup",
    "dfb pokal",
    "copa del rey",
    "italian serie a",
    "serie a",
    "football",
}


def log(message):
    print(message, flush=True)


def warn(message):
    print(f"WARN {message}", file=sys.stderr, flush=True)


def norm(value):
    value = html.unescape(value or "")
    value = value.replace("\u200f", " ").replace("\u200e", " ").replace("\xa0", " ")
    return re.sub(r"[ \t]+", " ", value).strip()


def fetch(url, timeout=20):
    response = requests.get(url, headers=HEADERS, timeout=timeout)
    response.raise_for_status()
    return response.text


def in_window(dt):
    return NOW - timedelta(days=KEEP_DAYS_BACK) <= dt <= NOW + timedelta(days=KEEP_DAYS_FORWARD)


def parse_date(text, reference=None):
    text = norm(text)
    reference = reference or NOW.date()
    low = text.casefold()

    # dd/mm/yyyy or dd-mm-yyyy
    m = re.search(r"\b(\d{1,2})[/-](\d{1,2})[/-](20\d{2})\b", text)
    if m:
        d, mo, y = map(int, m.groups())
        try:
            return date(y, mo, d)
        except ValueError:
            pass

    # Arabic: 19 أغسطس 2026
    months = "|".join(map(re.escape, AR_MONTHS))
    m = re.search(rf"\b(\d{{1,2}})\s+({months})(?:\s+(20\d{{2}}))?\b", text, re.I)
    if m:
        d = int(m.group(1))
        mo = AR_MONTHS[m.group(2)]
        y = int(m.group(3)) if m.group(3) else reference.year
        try:
            candidate = date(y, mo, d)
            if candidate < reference - timedelta(days=180):
                candidate = date(y + 1, mo, d)
            return candidate
        except ValueError:
            pass

    # English: Saturday, 22 August [2026] / Aug 22, 2026
    en_names = "|".join(sorted((re.escape(x) for x in EN_MONTHS), key=len, reverse=True))
    m = re.search(rf"\b(\d{{1,2}})\s+({en_names})(?:\s+(20\d{{2}}))?\b", low, re.I)
    if m:
        d = int(m.group(1))
        mo = EN_MONTHS[m.group(2).casefold()]
        y = int(m.group(3)) if m.group(3) else reference.year
        try:
            candidate = date(y, mo, d)
            if candidate < reference - timedelta(days=180):
                candidate = date(y + 1, mo, d)
            return candidate
        except ValueError:
            pass

    m = re.search(rf"\b({en_names})\s+(\d{{1,2}})(?:,?\s+(20\d{{2}}))?\b", low, re.I)
    if m:
        mo = EN_MONTHS[m.group(1).casefold()]
        d = int(m.group(2))
        y = int(m.group(3)) if m.group(3) else reference.year
        try:
            candidate = date(y, mo, d)
            if candidate < reference - timedelta(days=180):
                candidate = date(y + 1, mo, d)
            return candidate
        except ValueError:
            pass

    if "بعد غد" in low:
        return reference + timedelta(days=2)
    if any(x in low for x in ("غداً", "غدا", "بكرا", "بكرة", "tomorrow")):
        return reference + timedelta(days=1)
    if any(x in low for x in ("اليوم", "today")):
        return reference
    return None


def extract_time(text):
    text = norm(text)

    m = TIME_AMPM_RE.search(text)
    if m:
        hour, minute = int(m.group(1)), int(m.group(2))
        ap = m.group(3).casefold()
        if ap.startswith("p") and hour != 12:
            hour += 12
        if ap.startswith("a") and hour == 12:
            hour = 0
        return hour, minute

    m = TIME_RE.search(text)
    if not m:
        return None

    hour, minute = int(m.group(1)), int(m.group(2))
    nearby = text[max(0, m.start() - 24):min(len(text), m.end() + 30)].casefold()
    if 1 <= hour <= 11 and ("مساء" in nearby or "pm" in nearby):
        hour += 12
    elif hour == 12 and ("صباح" in nearby or "am" in nearby):
        hour = 0
    return hour, minute


def extract_riyadh_time(text):
    """Prefer the time explicitly labelled Mecca/Saudi/Riyadh when a row has several times."""
    text = norm(text)
    matches = list(TIME_RE.finditer(text))
    if not matches:
        return extract_time(text)

    labels = ("مكة", "السعودية", "الرياض", "mecca", "makkah", "saudi", "riyadh")
    low = text.casefold()

    best = None
    best_distance = 10**9
    for m in matches:
        for label in labels:
            pos = low.find(label, m.end())
            if pos != -1 and pos - m.end() <= 45:
                distance = pos - m.end()
                if distance < best_distance:
                    best = m
                    best_distance = distance

    if best is None:
        # In Arabic schedule rows, Mecca/Saudi is often the LAST time shown.
        best = matches[-1]

    return int(best.group(1)), int(best.group(2))


def make_dt(day, hour, minute, source_tz=RIYADH_TZ):
    # Preserve the source timezone in XMLTV. TiviMate will convert the timestamp
    # to the device timezone from the explicit UTC offset.
    return datetime(day.year, day.month, day.day, int(hour), int(minute), tzinfo=source_tz)


def clean_side(value):
    value = norm(value)
    value = re.sub(r"^(?:⚽|🏆|📺|⏰|•|\||✅|🔥|🎙️|🎙|🗓️|🗓)+\s*", "", value)
    return value.strip(" |:-–—")


def competition_from(lines) -> str:
    """The competition and round named alongside a fixture, if any.

    LiveFootballTV prints them on their own lines above the two teams:

        الدوري الألماني
        الجولة 2
        Bayern München
        Stuttgart
        MBC Shahid Sports

    looks_like_team turns those two lines down, correctly — they are not
    clubs. Until now they were then dropped on the floor, so the guide
    knew which match was on and could not say which competition it
    belonged to. They are read back here and shown with the fixture.

    Joined with a comma in source order, so "الدوري الألماني، الجولة 2"
    reads as it was printed rather than being reordered or translated.
    """
    found = []
    for item in lines:
        value = clean_side(item)
        if not value or len(value) > 60:
            continue
        if SHAHID_RE.search(value) or TIME_RE.search(value):
            continue
        if COMPETITION_NAME.search(value) and value not in found:
            found.append(value)
    return "، ".join(found[:2])


def channels_from(lines) -> str:
    """The other channels named alongside a fixture, if any.

    LiveFootballTV lists every channel carrying a match, this guide's own
    among them:

        الدوري الألماني
        Union Berlin
        Eintracht Frankfurt
        MBC Shahid Sports
        MBC Action

    Reading "the last two plausible names" off that block gives
    "Eintracht Frankfurt - MBC Action", and that is exactly what reached
    the guide: a television channel published as a football club. The
    channel gate now refuses those lines outright.

    Refusing them is only half the answer. A viewer who sees the match on
    this guide is better off knowing it is also on MBC Action than having
    that fact silently dropped, so the names are read back here and shown
    with the fixture — the guide says where else to watch instead of
    inventing an opponent out of it.

    This guide's own name is left out: saying "also on Shahid" inside the
    Shahid guide tells nobody anything.
    """
    found = []
    for item in lines:
        value = clean_side(item)
        if not value or len(value) > 40:
            continue
        if TIME_RE.search(value) or SHAHID_RE.search(value):
            continue
        if is_channel_name(value) and value not in found:
            found.append(value)
    return "، ".join(found[:3])


def looks_like_team(value):
    value = clean_side(value)
    if not value:
        return False
    low = value.casefold()

    bad = (
        "أغسطس", "اغسطس", "سبتمبر", "أكتوبر", "اكتوبر", "نوفمبر", "ديسمبر",
        "يناير", "فبراير", "مارس", "أبريل", "ابريل", "مايو", "يونيو", "يوليو",
        "اليوم", "غدا", "غداً", "بتوقيت", "الساعة", "موعد", "القنوات", "الناقلة",
        "المصدر", "كتب", "تحرير", "آخر تحديث", "اخر تحديث",
        "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
    )
    if any(word in low for word in bad):
        return False
    # Dates, competitions and stages, in both scripts and on word
    # boundaries — see DATE_WORD and COMPETITION_NAME. The list above had
    # learned each kind in one language only: it rejected "أغسطس" and
    # published "August", rejected "الجولة 2" and published "Round 2".
    #
    # Saying a line is not a club is not the same as saying it is worth
    # nothing. The competition it names is kept — see competition_from,
    # which reads it back out of the same lines this one turns down.
    if is_not_a_team(value):
        return False
    if low in NOISE_WORDS:
        return False
    if SHAHID_RE.fullmatch(value):
        return False
    if re.search(r"\b20\d{2}\b", value) or TIME_RE.search(value):
        return False
    letters = sum(ch.isalpha() for ch in value)
    if letters < 2:
        return False
    if len(value) > 70 or len(value.split()) > 8:
        return False
    return True


def fixture_from_text(text):
    text = norm(text)
    separators = (
        r"🆚",
        r"⚔️?",
        r"\bvs\.?\b",
        r"\bv\.?\b",
        r"\bضد\b",
        r"\s[-–—]\s",
    )

    for sep in separators:
        m = re.search(rf"(.{{2,75}}?)\s*(?:{sep})\s*(.{{2,75}})", text, re.I)
        if not m:
            continue
        first = clean_side(m.group(1))
        second = clean_side(m.group(2))
        if looks_like_team(first) and looks_like_team(second):
            return f"{first} - {second}"
    return None


def fixture_from_cells(cells):
    # Usually the fixture is its own table cell.
    for cell in cells:
        title = fixture_from_text(cell)
        if title:
            return title

    # Some sites use two separate team cells.
    teamish = []
    for cell in cells:
        value = clean_side(cell)
        if not looks_like_team(value):
            continue
        if SHAHID_RE.search(value) or TIME_RE.search(value):
            continue
        if any(noise in value.casefold() for noise in NOISE_WORDS):
            continue
        teamish.append(value)

    if len(teamish) >= 2:
        return f"{teamish[0]} - {teamish[1]}"
    return None


# One club, several spellings. These are matched on the folded, lowercased,
# punctuation-stripped form, which is why the keys carry no accents: by the
# time they run, "München" is already "munchen".
#
# Each pair here was seen in one published slot, the same match printed
# twice because two sources spelled it differently:
#
#     FC Koln - Hoffenheim + Köln - Hoffenheim
#     Mainz - Paderborn + Mainz 05 - Paderborn
#     RB Leipzig - B. Monchengladbach + RB Leipzig - Borussia M'gladbach
#
# This decides only whether two rows are the same match. It never changes
# a name a viewer reads, so the risk of a wrong entry is a lost fixture,
# not a wrong one — which is why nothing here merges on a guess.
TEAM_NAME_ALIASES = (
    (r"\bm\s*gladbach\b|\bmonchengladbach\b|\bmgladbach\b", "gladbach"),
    (r"\bmunchen\b|\bmuenchen\b", "munich"),
    (r"\bhamburger\b", "hamburg"),
    (r"\beintracht\s+frankfurt\b", "frankfurt"),
    (r"\b1899\b", " "),
    # "Borussia" tells Dortmund from Mönchengladbach in prose and nothing
    # apart once the city is normalised, so both sides drop it or neither
    # can match: "B. Monchengladbach" against "Borussia M'gladbach".
    (r"\bborussia\b|\bbor\b|بوروسيا", " "),
    # A lone letter left by an abbreviation — "B. Monchengladbach" — is an
    # initial, never an identity. Run after the aliases so it cannot eat a
    # letter one of them still needs.
    (r"\b[a-z]\b", " "),
    # The founding year German clubs carry in their name — Schalke 04,
    # Mainz 05, Bayer 04 — printed by some sources and not by others.
    (r"\b\d{2}\b", " "),
)


def normalize_name(value):
    # Fold the accent before anything compares the string. Sources spell one
    # club several ways, and comparing literally showed the same match twice
    # in one slot: "FC Koln - Hoffenheim + Köln - Hoffenheim".
    value = fold_name(norm(value)).casefold()
    value = re.sub(r"[^\w\u0600-\u06ff ]+", " ", value)
    for pattern, replacement in TEAM_NAME_ALIASES:
        value = re.sub(pattern, replacement, value)
    value = re.sub(r"\b(?:fc|cf|club|sv|vfb|1|نادي)\b", " ", value, flags=re.I)
    return re.sub(r"\s+", " ", value).strip()


def title_signature(title):
    parts = [normalize_name(x) for x in norm(title).split(" - ", 1)]
    if len(parts) != 2 or not all(parts):
        return norm(title).casefold()
    return "|".join(sorted(parts))


def event_group_key(event):
    # Same fixture on same Riyadh calendar date = one event.
    # Use one common calendar date only for dedupe grouping; keep the original
    # source timezone on the event timestamp itself.
    return (event["start"].astimezone(RIYADH_TZ).date().isoformat(), title_signature(event["title"]))


# Facts about a match that any source may know and no source owns.
#
# The ranking decides whose kickoff time and whose spelling to trust. It
# has no business deciding which competition the match belongs to, or
# which other channels carry it: those are simply true or not, and the
# source that happened to print them is usually not the highest-ranked
# one. LiveFootballTV is the only page that lists the channels and it sits
# lowest at 75, so every Bundesliga fixture — BundesligaOfficial, 110 —
# threw the channel list away. The guide had been taught to say
# "يُبث أيضًا على: MBC Action" and then never said it once.
SHARED_FACTS = ("competition", "channels")


def choose_best_event(events):
    """The best-ranked event, keeping what the others knew.

    Timing and title come from the highest-priority source. Anything in
    SHARED_FACTS is filled in from whichever candidate has it, in rank
    order, so a fact survives even when the source that supplied it lost.
    """
    def rank(event):
        source = event.get("source_name", "")
        return SOURCE_PRIORITY.get(source, 0)

    ordered = sorted(events, key=lambda e: (rank(e), e["start"]), reverse=True)
    best = dict(ordered[0])
    for fact in SHARED_FACTS:
        if (best.get(fact) or "").strip():
            continue
        for other in ordered[1:]:
            value = (other.get(fact) or "").strip()
            if value:
                best[fact] = value
                break
    return best


def dedupe(events):
    grouped = defaultdict(list)
    for event in events:
        if in_window(event["start"]):
            grouped[event_group_key(event)].append(event)

    output = []
    for _, candidates in grouped.items():
        best = choose_best_event(candidates)
        output.append(best)

        if len(candidates) > 1:
            sources = ", ".join(sorted({x.get("source_name", "?") for x in candidates}))
            log(f"DEDUPE | {best['start']:%Y-%m-%d %H:%M} | {best['title']} | sources={sources}")

    return sorted(output, key=lambda e: (e["start"], e["title"]))


def article_date(soup):
    candidates = []
    for selector in ("h1", "title"):
        tag = soup.select_one(selector)
        if tag:
            candidates.append(norm(tag.get_text(" ", strip=True)))
    candidates.append(norm(soup.get_text(" ", strip=True))[:7000])
    for candidate in candidates:
        parsed = parse_date(candidate, NOW.date())
        if parsed:
            return parsed
    return NOW.date()


def discover_daily_articles(home_url, label):
    try:
        soup = BeautifulSoup(fetch(home_url), "html.parser")
    except Exception as exc:
        warn(f"{label} discovery failed: {exc}")
        return []

    urls, seen = [], set()
    for anchor in soup.find_all("a", href=True):
        text = norm(anchor.get_text(" ", strip=True))
        href = norm(anchor.get("href"))
        combined = f"{text} {href}"

        if label in ("Goal", "Kooora"):
            wanted = "جدول مباريات اليوم" in combined
            if not wanted:
                continue
        else:
            if "/ar/news/magazine/" not in urljoin(home_url, href):
                continue

        url = urljoin(home_url, href).split("#", 1)[0]
        if not url.startswith(("http://", "https://")):
            continue
        low_url = url.casefold()
        if any(x in low_url for x in (
            "facebook.com/sharer", "facebook.com/dialog", "content-tag/",
            "mailto:", "fb-messenger:", "/tag/", "/category/"
        )):
            continue
        if url in seen:
            continue
        seen.add(url)
        urls.append(url)

    limit = 12 if label in ("Goal", "Kooora") else 120
    log(f"{label} schedule articles discovered: {len(urls)}")
    return urls[:limit]


def parse_table_article(url, label):
    """Parse schedule/news tables and keep ONLY rows locally marked Shahid/MBC Shahid."""
    try:
        soup = BeautifulSoup(fetch(url), "html.parser")
    except Exception as exc:
        warn(f"{label} article failed {url}: {exc}")
        return []

    day = article_date(soup)
    if day < NOW.date() - timedelta(days=KEEP_DAYS_BACK + 2):
        return []
    if day > NOW.date() + timedelta(days=KEEP_DAYS_FORWARD + 2):
        return []

    events = []

    # Best path: table rows.
    for row in soup.find_all("tr"):
        cells = [norm(c.get_text(" ", strip=True)) for c in row.find_all(["th", "td"])]
        cells = [c for c in cells if c]
        if not cells:
            continue

        row_text = " | ".join(cells)
        attrs = " ".join(
            norm(str(x))
            for tag in row.find_all(True)
            for x in (
                tag.get("alt"), tag.get("title"), tag.get("aria-label"),
                tag.get("src"), tag.get("href"), tag.get("class"), tag.get("id")
            )
            if x
        )
        marker_text = f"{row_text} | {attrs}"
        if not SHAHID_RE.search(marker_text):
            continue

        title = fixture_from_cells(cells)
        if not title:
            continue

        time_value = extract_riyadh_time(row_text)
        if not time_value:
            continue

        row_day = parse_date(row_text, day) or day
        start = make_dt(row_day, time_value[0], time_value[1])
        if not in_window(start):
            continue

        events.append({
            "start": start,
            "title": title,
            "source": url,
            "source_name": label,
        })

    # Local text fallback for sites that render schedule as cards instead of <tr>.
    if not events:
        lines = [norm(x) for x in soup.get_text("\n", strip=True).splitlines() if norm(x)]
        for i, line in enumerate(lines):
            if not SHAHID_RE.search(line):
                continue

            block_lines = lines[max(0, i - 3):min(len(lines), i + 4)]
            block = " | ".join(block_lines)
            if len(block) > 1200:
                continue

            title = next((fixture_from_text(x) for x in block_lines if fixture_from_text(x)), None)
            time_value = extract_riyadh_time(block)
            if not title or not time_value:
                continue

            row_day = parse_date(block, day) or day
            start = make_dt(row_day, time_value[0], time_value[1])
            if not in_window(start):
                continue

            events.append({
                "start": start,
                "title": title,
                "source": url,
                "source_name": label,
            })

    events = dedupe(events)
    if events:
        log(f"{label} Shahid fixtures from {url}: {len(events)}")
    return events


def parse_livesoccertv():
    """Parse the dedicated MBC Shahid channel schedule, including upcoming day headings."""
    try:
        soup = BeautifulSoup(fetch(LIVE_SOCCER_TV), "html.parser")
    except Exception as exc:
        warn(f"LiveSoccerTV failed: {exc}")
        return []

    events = []
    current_day = None

    # Walk schedule-like blocks in document order. Day headings such as
    # 'Saturday, 22 August' set the date for following match rows.
    for node in soup.find_all(["h2", "h3", "h4", "h5", "tr", "li"]):
        text = norm(node.get_text(" ", strip=True))
        if not text:
            continue

        parsed_day = parse_date(text, NOW.date())
        if parsed_day and not TIME_RE.search(text) and len(text) < 100:
            current_day = parsed_day
            continue

        title = fixture_from_text(text)
        if not title:
            continue

        time_value = extract_time(text)
        row_day = parse_date(text, NOW.date()) or current_day
        if not time_value or not row_day:
            continue

        start = make_dt(row_day, time_value[0], time_value[1], LIVE_SOCCER_TV_TZ)
        if not in_window(start):
            continue

        # Dedicated channel page is already Shahid-specific. Still reject obvious
        # site-wide 'Top Matches' entries by requiring a schedule/table row OR
        # explicit MBC/Shahid marker in the local block.
        local_html = norm(str(node))
        if node.name != "tr" and not SHAHID_RE.search(local_html):
            continue

        events.append({
            "start": start,
            "title": title,
            "source": LIVE_SOCCER_TV,
            "source_name": "LiveSoccerTV",
        })

    # Extra fallback: identify date headings and then short text windows.
    if not events:
        lines = [norm(x) for x in soup.get_text("\n", strip=True).splitlines() if norm(x)]
        current_day = None
        for i, line in enumerate(lines):
            d = parse_date(line, NOW.date())
            if d and len(line) < 100 and not TIME_RE.search(line):
                current_day = d
                continue

            title = fixture_from_text(line)
            if not title or not current_day:
                continue

            block = " | ".join(lines[max(0, i - 2):min(len(lines), i + 3)])
            time_value = extract_time(block)
            if not time_value:
                continue

            start = make_dt(current_day, time_value[0], time_value[1], LIVE_SOCCER_TV_TZ)
            if in_window(start):
                events.append({
                    "start": start,
                    "title": title,
                    "source": LIVE_SOCCER_TV,
                    "source_name": "LiveSoccerTV",
                })

    # THE ROW'S OWN INSTANT DECIDES. Every row carries its kickoff as an
    # epoch beside the printed hour (live_soccer_tv.py reads the same
    # attribute). The heading above it put Dortmund - Mainz of Friday 8
    # January under Saturday the 2nd: a heading this reader does not know for
    # one leaves every match after it on the day before (25 December 2026).
    exact = {}
    for row in soup.find_all("tr"):
        clock = row.select_one("span.ts[dv]")
        instant = live_soccer_tv.instant(clock.get("dv")) if clock else None
        title = instant and fixture_from_cells(
            [norm(cell.get_text(" ", strip=True)) for cell in row.find_all("td")])
        if title:
            exact[title_signature(title)] = instant.astimezone(LIVE_SOCCER_TV_TZ)
    for event in events:
        event["start"] = exact.get(title_signature(event["title"]), event["start"])

    events = dedupe(events)
    log(f"LiveSoccerTV Shahid fixtures detected: {len(events)}")
    return events


def parse_livefootballtv():
    """Parse the dedicated MBC Shahid Sports guide from LiveFootballTV."""
    try:
        soup = BeautifulSoup(fetch(LIVE_FOOTBALL_TV), "html.parser")
    except Exception as exc:
        warn(f"LiveFootballTV failed: {exc}")
        return []

    lines = [norm(x) for x in soup.get_text("\n", strip=True).splitlines() if norm(x)]
    events = []
    current_day = None
    pending_time = None
    pending_lines = []

    for line in lines:
        d = parse_date(line, NOW.date())
        # Dedicated page date headings are compact, e.g. Tuesday, 01/09/2026.
        if d and len(line) < 100 and not SHAHID_RE.search(line):
            current_day = d
            pending_time = None
            pending_lines = []
            continue

        # On this page a standalone time begins one match block.
        if re.fullmatch(r"(?:[01]?\d|2[0-3]):[0-5]\d", line):
            tv = extract_time(line)
            if tv:
                pending_time = tv
                pending_lines = []
            continue

        if pending_time is not None:
            pending_lines.append(line)

        if pending_time is None or current_day is None:
            continue

        if "mbc shahid sports" not in line.casefold():
            continue

        # Prefer an explicit vs/ضد pattern if present.
        block = " | ".join(pending_lines)
        title = fixture_from_text(block)

        # The competition is named on the same lines as the fixture, and
        # is read whichever way the fixture itself was found.
        competition = competition_from(pending_lines)

        # So are the other channels carrying it — see channels_from.
        channels = channels_from(pending_lines)

        # LiveFootballTV often renders competition + team1 + team2 + channel on
        # separate lines, without a VS token. In that case take the last two
        # plausible team names before the channel label.
        if not title:
            candidates = []
            for item in pending_lines[:-1]:
                value = clean_side(item)
                low = value.casefold()
                if not looks_like_team(value):
                    continue
                if low in NOISE_WORDS:
                    continue
                if SHAHID_RE.search(value):
                    continue
                candidates.append(value)
            if len(candidates) >= 2:
                title = f"{candidates[-2]} - {candidates[-1]}"

        if title:
            start = make_dt(current_day, pending_time[0], pending_time[1])
            if in_window(start):
                events.append({
                    "start": start,
                    "title": title,
                    "competition": competition,
                    "channels": channels,
                    "source": LIVE_FOOTBALL_TV,
                    "source_name": "LiveFootballTV",
                })

        pending_time = None
        pending_lines = []

    events = dedupe(events)
    log(f"LiveFootballTV Shahid fixtures detected: {len(events)}")
    return events



def parse_bundesliga_official():
    """Read the official Bundesliga matchday pages directly.

    The official English matchday page currently exposes kick-off times in UTC
    (example: Bayern-Stuttgart is 18:30 there = 20:30 CEST).
    We parse DATE -> TIME -> TEAM-CODE PAIR in document order.
    """
    events = []

    TEAM = {
        "FCB": "Bayern Munich",
        "VFB": "VfB Stuttgart",
        "BVB": "Borussia Dortmund",
        "HSV": "Hamburg",
        "FCU": "Union Berlin",
        "SGE": "Eintracht Frankfurt",
        "ELV": "Elversberg",
        "B04": "Bayer Leverkusen",
        "KOE": "Cologne",
        "TSG": "Hoffenheim",
        "M05": "Mainz",
        "SCP": "Paderborn",
        "RBL": "RB Leipzig",
        "BMG": "Borussia Mönchengladbach",
        "SCF": "Freiburg",
        "SVW": "Werder Bremen",
        "FCA": "Augsburg",
        "S04": "Schalke",
        "WOB": "Wolfsburg",
        "STP": "St. Pauli",
        "FCH": "Heidenheim",
        "KSV": "Holstein Kiel",
    }

    months = {
        "january": 1, "february": 2, "march": 3, "april": 4,
        "may": 5, "june": 6, "july": 7, "august": 8,
        "september": 9, "october": 10, "november": 11, "december": 12,
    }

    def add_utc(day, hh, mm, home, away, source):
        start_utc = datetime(day.year, day.month, day.day, hh, mm, tzinfo=timezone.utc)
        start = start_utc
        if in_window(start):
            events.append({
                "start": start,
                "title": f"{home} - {away}",
                "source": source,
                "source_name": "BundesligaOfficial",
            })

    # The opening four matchdays have exact dates/times confirmed.
    for md in range(1, 5):
        url = BUNDESLIGA_MATCHDAY.format(matchday=md)
        try:
            soup = BeautifulSoup(fetch(url), "html.parser")
        except Exception as exc:
            warn(f"Bundesliga official matchday {md} failed: {exc}")
            continue

        # Keep compact visible chunks in DOM order.
        lines = [norm(x) for x in soup.stripped_strings if norm(x)]
        current_day = None
        pending_time = None

        for line in lines:
            low = line.casefold()

            # e.g. "Friday 28 August" or "Saturday 5 September"
            dm = re.search(
                r"\b(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)?\s*"
                r"(\d{1,2})\s+"
                r"(january|february|march|april|may|june|july|august|september|october|november|december)"
                r"(?:\s+(2026|2027))?\b",
                low,
            )
            if dm:
                year = int(dm.group(3) or (2026 if months[dm.group(2)] >= 7 else 2027))
                try:
                    current_day = date(year, months[dm.group(2)], int(dm.group(1)))
                    pending_time = None
                except ValueError:
                    current_day = None
                continue

            tm = re.fullmatch(r"([01]?\d|2[0-3]):([0-5]\d)", line)
            if tm and current_day:
                pending_time = (int(tm.group(1)), int(tm.group(2)))
                continue

            # Official page renders fixture as e.g. "FCB VFB".
            pair = re.fullmatch(r"([A-Z0-9]{2,4})\s+([A-Z0-9]{2,4})", line)
            if pair and current_day and pending_time:
                a, b = pair.groups()
                if a in TEAM and b in TEAM:
                    add_utc(
                        current_day,
                        pending_time[0], pending_time[1],
                        TEAM[a], TEAM[b],
                        url,
                    )
                    pending_time = None

    # Franz Beckenbauer Supercup, official Bundesliga date/time:
    # 22 Aug 2026, 20:30 CEST = 18:30 UTC.
    add_utc(
        date(2026, 8, 22), 18, 30,
        "Borussia Dortmund", "Bayern Munich",
        BUNDESLIGA_PRESEASON,
    )

    events = dedupe(events)
    log(f"BundesligaOfficial Shahid fixtures detected: {len(events)}")
    return events


# THE GUIDES THAT PRINT THE KICKOFF ITSELF. A listings page can be wrong
# about a minute and nothing in this file could tell: on 27 September
# 2026 livesoccertv put Yemen - Qatar at 11:00 New York, 18:00 Riyadh,
# and the guide counted down to 18:00 for a match that kicked off at
# 18:55. It was the only source that had the match, so no ranking could
# correct it. The Shasha and Alwan guides this repository already
# publishes both had 18:55: Shasha from its own channel listing, Alwan
# from the channel's own posts. Both mark the kickoff programme itself
# as live, so their start IS the kickoff, unlike a broadcaster's grid,
# which opens with the studio.
KICKOFF_GUIDES = ("shasha_epg.xml", "alwan_sports_epg.xml")

# How far another guide's kickoff may sit from this one and still be the
# same match with a wrong minute. Both clubs have to match, and two clubs
# do not meet twice in a couple of hours.
KICKOFF_SLACK = timedelta(hours=2)

# The sources a second opinion may correct: the two listings pages. The
# federation's and the league's own pages are the authority on their own
# fixtures and are not second-guessed.
LISTINGS = {"LiveSoccerTV", "LiveFootballTV"}


def the_same_two_clubs(first, second):
    """Both clubs of one fixture in the other, across the scripts."""
    import own_guides

    left, right = own_guides.fixture_in(first), own_guides.fixture_in(second)
    if not all(left) or not all(right):
        return False
    if (bool(own_guides.A_YOUTH_SIDE.search(first))
            != bool(own_guides.A_YOUTH_SIDE.search(second))):
        return False
    straight = (own_guides.one_club(left[0], right[0])
                and own_guides.one_club(left[1], right[1]))
    crossed = (own_guides.one_club(left[0], right[1])
               and own_guides.one_club(left[1], right[0]))
    return straight or crossed


def kickoffs_our_guides_print():
    """(start, title, guide) for every live-marked kickoff in KICKOFF_GUIDES."""
    import own_guides

    rows = []
    for path in KICKOFF_GUIDES:
        for row in own_guides.programmes(path, ""):
            if own_guides.A_LIVE_AIRING.search(row["title"]):
                rows.append((row["start"], row["title"], path))
    return rows


def second_opinion(events, rows=None):
    """Correct a listings page's kickoff where our own guides agree on another.

    Only when EVERY guide that has the match agrees on one minute, and it
    is not this one. Guides that disagree with each other correct
    nothing.
    """
    rows = kickoffs_our_guides_print() if rows is None else rows
    for event in events:
        if event.get("source_name") not in LISTINGS:
            continue
        seen = {}
        for start, title, path in rows:
            if abs(start - event["start"]) > KICKOFF_SLACK:
                continue
            if the_same_two_clubs(event["title"], title):
                seen.setdefault(start.astimezone(timezone.utc), set()).add(path)
        if len(seen) != 1:
            continue
        agreed, paths = next(iter(seen.items()))
        if agreed == event["start"].astimezone(timezone.utc):
            continue
        moved = agreed.astimezone(event["start"].tzinfo)
        log(f"KICKOFF | {event['title']} | {event.get('source_name')} said "
            f"{event['start']:%Y-%m-%d %H:%M %z}, "
            f"{', '.join(sorted(paths))} say {moved:%H:%M %z} — corrected")
        event["start"] = moved
    return events


def collect_all_sources():
    events = []

    # 365Scores is CONFIRMATION-ONLY for Shahid.
    # IMPORTANT: never create an XMLTV programme from a 365Scores timestamp.
    # Its magazine pages can contain article publish/update times that are not
    # match kick-off times. We still discover the source for visibility, but
    # its times are deliberately ignored.
    discover_daily_articles(SCORES365_HOME, "365Scores")
    log("365Scores confirmation-only mode | TIMES IGNORED | no programme creation")

    # Daily Arabic schedule tables whose locally-labelled kick-off times may
    # create programmes.
    for label, home in (
        ("Goal", GOAL_HOME),
        ("Kooora", KOOORA_HOME),
    ):
        urls = discover_daily_articles(home, label)
        for url in urls:
            events.extend(parse_table_article(url, label))

    events.extend(parse_bundesliga_official())

    # Dedicated Shahid/MBC Shahid channel schedule pages.
    events.extend(parse_livesoccertv())
    events.extend(parse_livefootballtv())

    # A single unified pass groups every source's fixtures by (Riyadh
    # calendar day, normalized team pair) and keeps only the highest
    # -priority source per fixture -- see normalize_name/title_signature.
    # This is what previously caught only LiveSoccerTV/LiveFootballTV
    # duplicates against BundesligaOfficial and missed Goal/Kooora
    # duplicates with spelling variants (e.g. "Munich" vs "München").
    return second_opinion(dedupe(events))


def write_xml(events):
    tv = ET.Element("tv", {"generator-info-name": "Shahid Sports Guide FINAL"})
    channel = ET.SubElement(tv, "channel", {"id": CHANNEL_ID})
    ET.SubElement(channel, "icon", {"src": "https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/main/logos/shahid.png"})
    ET.SubElement(channel, "display-name", {"lang": "en"}).text = "Shahid | Guide"
    ET.SubElement(channel, "display-name", {"lang": "ar"}).text = "شاهد | Guide"

    window_start = NOW.replace(hour=0, minute=0, second=0, microsecond=0)
    window_end = window_start + timedelta(days=KEEP_DAYS_FORWARD + 1)

    by_day = defaultdict(list)
    for event in dedupe(events):
        if in_window(event["start"]):
            by_day[event["start"].astimezone(RIYADH_TZ).date()].append(event)

    def source_time(event):
        # Show only the time supplied by that source. No Abu Dhabi / Las Vegas
        # conversions are embedded in the guide; TiviMate handles local display.
        return event["start"].strftime("%H:%M")

    def day_description(day, day_events):
        if not day_events:
            return f"مباريات Shahid Sports - {day:%Y-%m-%d}\n\nلا توجد مباريات مجدولة."

        lines = [f"مباريات Shahid Sports - {day:%Y-%m-%d}", ""]
        for event in sorted(day_events, key=lambda x: (x["start"], x["title"])):
            # The competition, where the source named one. It used to be
            # read off the page, recognised as not being a club, and then
            # dropped — so the guide could say a match was on and not say
            # which competition it belonged to.
            competition = (event.get("competition") or "").strip()
            # Where else the match is carried, when the source said so.
            # A channel name used to end up in the opponent's place; it is
            # named here as a channel instead of being thrown away.
            channels = (event.get("channels") or "").strip()
            lines.append(f"{source_time(event)} | {event['title']}"
                         + (f" — {competition}" if competition else "")
                         + (f" | يُبث أيضًا على: {channels}" if channels else ""))
        return "\n".join(lines)

    def add_programme(start, stop, title, description):
        # Boundaries mix datetimes from different source timezones (Riyadh,
        # US Eastern, UTC...); min()/comparisons keep whichever operand's
        # tzinfo "won", so normalize to one timezone before formatting or
        # adjacent <programme> tags render with inconsistent UTC offsets.
        start = start.astimezone(RIYADH_TZ)
        stop = stop.astimezone(RIYADH_TZ)
        if stop <= start:
            return
        p = ET.SubElement(tv, "programme", {
            "start": start.strftime("%Y%m%d%H%M%S %z"),
            "stop": stop.strftime("%Y%m%d%H%M%S %z"),
            "channel": CHANNEL_ID,
        })
        ET.SubElement(p, "title", {"lang": "ar"}).text = title
        ET.SubElement(p, "category", {"lang": "en"}).text = "Sports"
        ET.SubElement(p, "desc", {"lang": "ar"}).text = description

    # Every kickoff across the whole window, so a countdown near the end of a
    # day can still point at tomorrow's first match instead of going blank.
    all_kickoffs = sorted({
        e["start"] for day in by_day.values() for e in day
    })
    # Joined with " + " for the same reason the slot titles are, so a
    # countdown names the coming matches exactly as the row it counts down
    # to will name them.
    def slot_title(kickoff):
        """Every match at one kickoff, each named once.

        Sources disagree on script as well as spelling, so one match
        arrived twice — "Union Berlin - Eintracht Frankfurt" beside
        "أونيون برلين - أينتراخت فرانكفورت" — and dedupe, which compares
        names, could not see they were the same. merge_transliterations
        compares the sounds instead. See epg_lib.
        """
        # Lettered and each isolated, because a television showed six club
        # names and an Arabic countdown as one unbroken line — see
        # label_fixtures in epg_lib.
        return label_fixtures(merge_transliterations(sorted(
            e["title"] for day in by_day.values() for e in day
            if e["start"] == kickoff
        )))

    titles_at = {k: slot_title(k) for k in all_kickoffs}

    def next_kickoff_after(moment):
        return next((k for k in all_kickoffs if k >= moment), None)

    def add_countdown(gap_start, gap_stop, description):
        """Fill a gap: one row for the long wait, a countdown near kickoff.

        See fill_wait in epg_lib — the shape is shared with Shasha so the
        two guides cannot drift apart, and so the horizon that stopped this
        guide publishing 623 countdown rows for 17 matches is set once.
        """
        fill_wait(
            gap_start, gap_stop,
            next_kickoff_after,
            lambda kickoff: titles_at[kickoff],
            lambda start, stop, title: add_programme(
                start, stop, title, description),
            "لا توجد مباراة معلنة بعد",
        )

    # ONE TIMELINE, NOT ONE PER DAY — the same as Shasha's guide. The wait
    # between matches was cut at every Riyadh midnight, a boundary that is
    # nobody else's midnight, so a viewer on another clock saw a fresh
    # "next match" row each day at an odd hour. The player draws its own
    # days; a wait is one row from one match to the countdown before the
    # next, whatever dates it crosses.
    def desc_for(moment):
        day = moment.astimezone(RIYADH_TZ).date()
        return day_description(day, dedupe(by_day.get(day, [])))

    def wait(gap_start, gap_stop):
        upcoming = next_kickoff_after(gap_start)
        add_countdown(gap_start, gap_stop,
                      desc_for(upcoming if upcoming and upcoming < gap_stop
                               else gap_start))

    kickoff_times = [k for k in all_kickoffs if window_start <= k < window_end]
    cursor = window_start
    for index, kickoff in enumerate(kickoff_times):
        if kickoff > cursor:
            wait(cursor, kickoff)
        next_kickoff = kickoff_times[index + 1] if index + 1 < len(kickoff_times) else None
        stop = min(kickoff + timedelta(hours=3), window_end)
        if next_kickoff:
            stop = min(stop, next_kickoff)
        if stop <= cursor:
            continue
        # Matches kicking off at the same minute share one row, named the
        # way the countdown pointing at it names them — see slot_title.
        add_programme(max(kickoff, cursor), stop,
                      with_live_badge(slot_title(kickoff)), desc_for(kickoff))
        cursor = max(cursor, stop)
    if cursor < window_end:
        wait(cursor, window_end)

    ET.indent(tv, space="  ")
    ET.ElementTree(tv).write(OUT, encoding="utf-8", xml_declaration=True)

    # Validation: one channel, no overlaps, current-time coverage.
    root = ET.parse(OUT).getroot()
    channels = root.findall("channel")
    if len(channels) != 1 or channels[0].get("id") != CHANNEL_ID:
        raise RuntimeError("Shahid Guide validation failed: expected exactly one Guide channel")

    slots = []
    for p in root.findall("programme"):
        if p.get("channel") != CHANNEL_ID:
            continue
        s = datetime.strptime(p.get("start") or "", "%Y%m%d%H%M%S %z")
        e = datetime.strptime(p.get("stop") or "", "%Y%m%d%H%M%S %z")
        slots.append((s, e))

    slots.sort()
    for i in range(1, len(slots)):
        if slots[i][0] < slots[i - 1][1]:
            raise RuntimeError("Shahid Guide validation failed: overlapping programmes")

    current = any(s <= NOW < e for s, e in slots)
    log("SHAHID CURRENT COVERAGE | " + ("YES" if current else "NO"))
    log(
        "SHAHID GUIDE DAYS | "
        + ", ".join(f"{day}:{len(items)}" for day, items in sorted(by_day.items()))
    )
    if not current:
        raise RuntimeError("Shahid Guide validation failed: no current coverage")


def main():
    log("SHAHID FINAL vTIMEFIX-365SAFE | 365 TIMES IGNORED | SOURCE TIME XMLTV | TIVIMATE AUTO-CONVERT | NO ABU DHABI/LAS VEGAS | NO OCR")
    fresh = collect_all_sources()

    log(f"Shahid total verified programmes: {len(fresh)}")
    for event in fresh:
        log(
            f"  SHAHID GUIDE | {event['start']:%Y-%m-%d %H:%M %z} SOURCE TIME | "
            f"{event['title']} | {event.get('source_name', '?')}"
        )

    write_xml(fresh)
    log(f"Written: {OUT}")


if __name__ == "__main__":
    main()
