#!/usr/bin/env python3
"""
Alwan Sports XMLTV updater.

Source:
  Public Telegram channel: https://t.me/s/AlwanSports

Behavior:
  • Reads only Alwan Sports Telegram (web preview pages, with pagination).
  • Extracts date + teams + time + Alwan channel number.
  • Supports posts containing several fixtures.
  • Ignores Telegram placeholders and headings such as "جدول مباريات الغد".
  • Keeps existing future EPG entries if Telegram temporarily returns no useful data.
  • Never overwrites a good XML with an empty/broken one (atomic write + validation).
  • Does NOT touch any Thmanyah files or code.

Output channel ids / display-names are IDENTICAL to the previous version,
so existing TiviMate channel mappings keep working.

Dependencies:
  requests
  beautifulsoup4
"""

import html
import os
import re
import sys
import time
from datetime import datetime, timedelta, date
from pathlib import Path

import requests
from bs4 import BeautifulSoup
from zoneinfo import ZoneInfo
import xml.etree.ElementTree as ET


TZ = ZoneInfo("Asia/Riyadh")
NOW = datetime.now(TZ)

OUT = Path("alwan_sports_epg.xml")
CHANNEL_SLUG = "AlwanSports"
TELEGRAM_URL = f"https://t.me/s/{CHANNEL_SLUG}"

KEEP_DAYS_BACK = 1
KEEP_DAYS_FORWARD = 7

# How far a written date may sit from the post that carries it before the
# YEAR in it is treated as a typo rather than as a fact. See
# believable_year.
YEAR_SLACK_DAYS = 180

# How many Telegram preview pages to walk back through.
# Page 1 = newest ~20 posts. Each extra page goes ~20 posts further back.
TELEGRAM_PAGES = 3

# Abort (leave the existing XML untouched) if Telegram gives us fewer
# than this many posts. Protects against 429 / preview-disabled / landing page.
MIN_POSTS_REQUIRED = 3

# Default match length in minutes. Automatically shortened if another match
# starts sooner on the same channel, so the extra minutes are only ever
# taken from an empty slot and never from the next match.
MATCH_MINUTES = 115

# What to put in the empty slots between matches.
#
#   "next_match" : one block per gap, naming the next match and its kickoff
#                  time, e.g. "التالي 21:00 — الهلال - النصر".
#                  Falls back to "لا توجد مباراة مجدولة" when nothing is
#                  scheduled ahead on that channel.
#   "simple"     : one block per gap, always "لا توجد مباراة مجدولة".
#   "off"        : no filler at all; TiviMate shows its own "No information".
#
# NOTE: a live countdown ("2h 15m left") is impossible in XMLTV. The guide is
# a static file the player caches, so any countdown would freeze at the moment
# the file was generated. The kickoff time below never goes stale.
FILLER_MODE = "next_match"

# Filler blocks are cut at midnight so the guide reads cleanly day by day.
SPLIT_FILLER_AT_MIDNIGHT = True

# Show the kickoff clock inside the "التالي" block title.
#
# Disabled: that clock is in the SOURCE timezone (Asia/Riyadh), while the
# guide draws the block in the device's own timezone, so the two numbers
# disagree on screen. The information is not lost - the block ends exactly
# when the match starts, TiviMate labels that edge in local time, and the
# full kickoff time stays in the block description.
# The ⏰ icon is kept either way.
SHOW_NEXT_MATCH_TIME = False

# Label appended to every match block. Set to "" to turn it off.
#
# It marks the broadcast as live rather than counting down, so it is also
# visible when you browse ahead in the guide - the standard EPG meaning.
LIVE_LABEL = "🔴 LIVE"

# Arabic forces right-to-left layout, so anything Latin placed at the END of
# a title is rendered at the far LEFT. That is how the clock and LIVE end up
# on the left with the Arabic on the right, without translating any names.
LRM = "\u200e"

HEADERS = {
    "User-Agent": (
        "Mozilla/5.0 (X11; Linux x86_64) "
        "AppleWebKit/537.36 (KHTML, like Gecko) "
        "Chrome/126.0 Safari/537.36"
    ),
    "Accept-Language": "ar,en;q=0.8",
}

# Arabic-Indic and Persian digits -> ASCII digits.
DIGIT_MAP = str.maketrans(
    "٠١٢٣٤٥٦٧٨٩۰۱۲۳۴۵۶۷۸۹",
    "01234567890123456789",
)

TIME_RE = re.compile(r"(?<!\d)([01]?\d|2[0-3])[:.]([0-5]\d)(?!\d)")

# Suffixes that mean PM / AM when they appear right after the time.
# The lookahead stops "م" from matching the first letter of words like "مباراة".
PM_SUFFIX_RE = re.compile(
    r"^\s*[\-–—,،]?\s*"
    r"(?:pm|p\.m\.?|مساءً|مساءاً|مساءا|مساء|ليلاً|ليلا|م)"
    r"(?![\u0621-\u064A])",
    re.I,
)

AM_SUFFIX_RE = re.compile(
    r"^\s*[\-–—,،]?\s*"
    r"(?:am|a\.m\.?|صباحاً|صباحا|صباح|فجراً|فجرا|ص)"
    r"(?![\u0621-\u064A])",
    re.I,
)

# Examples supported:
# ألوان 1 / الوان 2 / ALWAN 3 / Alwan Sports 4 / ألوان سبورت 5 / ALWAN SPORT HD 6
ALWAN_RE = re.compile(
    r"(?:ألوان|الوان|ألون|ALWAN)"
    r"(?:\s*(?:SPORTS?|سبورتس|سبورت|الرياضية|رياضة))?"
    r"(?:\s*(?:HD|SD|4K|UHD|RAW))?"
    r"\s*[.\-:#]?\s*"
    r"(10|[1-9])(?!\d)",
    re.I,
)

# Strong separators. "\bVS?\b\.?" needs the word boundary, otherwise the bare
# "V" alternative matches the v inside names like Liverpool and splits it.
SEPARATOR = r"(?:🆚|⚔️|⚔|\bVS?\b\.?|ضد|×|✖️|✖)"

MATCH_LINE_RE = re.compile(
    rf"(.{{2,100}}?)\s*{SEPARATOR}\s*(.{{2,100}})",
    re.I,
)

# Dash separator is far more ambiguous ("12-01-2026", "Al-Ahli"), so it needs
# real whitespace on both sides and is only tried after the strong separators.
MATCH_LINE_DASH_RE = re.compile(r"(.{2,100}?)\s+[-–—]\s+(.{2,100})")

BARE_SEPARATORS = {
    "VS",
    "VS.",
    "V",
    "V.",
    "🆚",
    "⚔",
    "⚔️",
    "ضد",
    "×",
    "✖",
    "✖️",
}

HAS_LETTER_RE = re.compile(r"[^\W\d_]", re.UNICODE)

# Words that never appear inside a "team vs team" line, but do appear in
# headings that happen to contain a dash ("الجولة 5 - الدوري السعودي").
# Only used to filter the ambiguous dash separator.
DASH_HEADING_WORDS = (
    "الجولة",
    "جولة",
    "الموسم",
    "المجموعة",
    "التعليق",
    "المعلق",
    "الاستوديو",
    "الأستوديو",
    "التغطية",
    "اشترك",
    "رابط",
    "تحميل",
    "تردد",
    "الترتيب",
)

AR_MONTHS = {
    "يناير": 1,
    "كانون الثاني": 1,
    "فبراير": 2,
    "شباط": 2,
    "مارس": 3,
    "آذار": 3,
    "اذار": 3,
    "أبريل": 4,
    "ابريل": 4,
    "نيسان": 4,
    "مايو": 5,
    "أيار": 5,
    "ايار": 5,
    "يونيو": 6,
    "حزيران": 6,
    "يوليو": 7,
    "تموز": 7,
    "أغسطس": 8,
    "اغسطس": 8,
    "آب": 8,
    "سبتمبر": 9,
    "أيلول": 9,
    "ايلول": 9,
    "أكتوبر": 10,
    "اكتوبر": 10,
    "تشرين الأول": 10,
    "تشرين الاول": 10,
    "نوفمبر": 11,
    "تشرين الثاني": 11,
    "ديسمبر": 12,
    "كانون الأول": 12,
    "كانون الاول": 12,
}

TOMORROW_WORDS = (
    "غداً",
    "غدا",
    "الغد",
    "بكرا",
    "بكرة",
    "بكره",
)

DAY_AFTER_WORDS = (
    "بعد غد",
    "بعد الغد",
    "بعد غداً",
    "بعد بكرا",
    "بعد بكرة",
)

EN_WEEKDAYS = ("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

AR_WEEKDAYS = (
    "الاثنين",
    "الثلاثاء",
    "الأربعاء",
    "الخميس",
    "الجمعة",
    "السبت",
    "الأحد",
)

# Category written on filler blocks. read_existing() accepts only "Sports",
# so filler can never be re-imported as if it were a real match.
FILLER_CATEGORY = "Filler"

FILLER_MARKERS = (
    "لا توجد مباريات مجدولة",
    "لا توجد مباراة مجدولة",
    "المباراة القادمة",
    "التالي",
    "لا توجد مباراة معلنة",
    "لا توجد مباراة حالياً",
    "no information",
    "no scheduled matches",
    "no match currently",
)


def log(message):
    print(message, flush=True)


def warn(message):
    print(f"WARN {message}", file=sys.stderr, flush=True)


def norm(value):
    value = html.unescape(value or "")
    value = value.replace("\u200f", " ").replace("\u200e", " ")
    value = value.replace("\u200b", "").replace("\u0640", "")
    value = value.replace("\xa0", " ")
    value = value.translate(DIGIT_MAP)
    return re.sub(r"[ \t]+", " ", value).strip()


def fetch(url, attempts=3):
    last_error = None

    for attempt in range(1, attempts + 1):
        try:
            response = requests.get(url, headers=HEADERS, timeout=35)
            response.raise_for_status()
            return response.text

        except Exception as exc:
            last_error = exc

            if attempt < attempts:
                time.sleep(3 * attempt)

    raise last_error


def fetch_posts(pages=TELEGRAM_PAGES):
    """
    Walk back through Telegram's public preview pages.

    Page 1 shows only the newest ~20 posts, which is not always enough
    when the channel posts clips or ads after the schedule.
    """
    collected = {}
    url = TELEGRAM_URL

    for page in range(1, pages + 1):
        try:
            soup = BeautifulSoup(fetch(url), "html.parser")

        except Exception as exc:
            if page == 1:
                raise

            warn(f"Alwan Telegram page {page} failed: {exc}")
            break

        posts = soup.select(".tgme_widget_message")

        if not posts:
            break

        ids = []
        new_on_page = 0

        for post in posts:
            key = post.get("data-post") or str(id(post))

            if key not in collected:
                collected[key] = post
                new_on_page += 1

            match = re.search(r"/(\d+)\s*$", key)

            if match:
                ids.append(int(match.group(1)))

        log(f"Alwan Telegram page {page}: {len(posts)} posts ({new_on_page} new)")

        if not ids or new_on_page == 0 or page == pages:
            break

        url = f"{TELEGRAM_URL}?before={min(ids)}"

    return list(collected.values())


def in_window(dt):
    return (
        NOW - timedelta(days=KEEP_DAYS_BACK)
        <= dt
        <= NOW + timedelta(days=KEEP_DAYS_FORWARD)
    )


def telegram_post_date(post):
    tag = post.select_one("time[datetime]")

    if tag:
        raw = tag.get("datetime", "")

        try:
            return datetime.fromisoformat(
                raw.replace("Z", "+00:00")
            ).astimezone(TZ).date()

        except Exception:
            pass

    return NOW.date()


def believable_year(found, reference):
    """The same day and month, in the year nearest the post itself.

    THE YEAR IN THE HEADER IS NOT ALWAYS THE YEAR. Measured 2026-09-20:
    Alwan posted "جدول مباريات الغد 20-9-2029" on 19/09/2026 — the day
    and the month right, the year mistyped. Read literally that put a
    whole day's card three years out, in_window threw away every fixture
    in the post, and all ten channels read "لا توجد مباراة مجدولة" while
    Alwan had in fact published twenty matches.

    So a year that lands the date more than half a year from the post is
    not believed, and the nearest of (year-1, year, year+1) to the post's
    own date is used instead. Nothing publishable is lost by this: the
    guide only ever carries KEEP_DAYS_FORWARD days, so a date that far
    out is dropped either way — the only thing that changes is whether a
    mistyped year takes the day and the month down with it.
    """
    if abs((found - reference).days) <= YEAR_SLACK_DAYS:
        return found

    best = found

    for year in (reference.year - 1, reference.year, reference.year + 1):
        try:
            candidate = found.replace(year=year)
        except ValueError:          # 29 February in a common year
            continue

        if abs((candidate - reference).days) < abs((best - reference).days):
            best = candidate

    return best


def parse_explicit_date(text, reference):
    text = norm(text)
    low = text.lower()

    m = re.search(r"\b(\d{1,2})[/-](\d{1,2})[/-](20\d{2})\b", text)

    if m:
        day, month, year = map(int, m.groups())

        try:
            return believable_year(date(year, month, day), reference)
        except ValueError:
            pass

    months_pattern = "|".join(
        map(re.escape, sorted(AR_MONTHS, key=len, reverse=True))
    )

    m = re.search(
        rf"(?<!\d)(\d{{1,2}})\s+({months_pattern})(?:\s+(20\d{{2}}))?",
        text,
        re.I,
    )

    if m:
        day = int(m.group(1))
        month = AR_MONTHS[m.group(2)]
        year = int(m.group(3)) if m.group(3) else reference.year

        try:
            found = date(year, month, day)
        except ValueError:
            found = None

        if found:
            # A bare "12 مارس" near a year boundary should roll forward.
            if not m.group(3) and (found - reference).days < -YEAR_SLACK_DAYS:
                try:
                    found = date(year + 1, month, day)
                except ValueError:
                    pass

            return found

    # Important: check "بعد غد" before "غد".
    if any(word in low for word in DAY_AFTER_WORDS):
        return reference + timedelta(days=2)

    if any(word in low for word in TOMORROW_WORDS):
        return reference + timedelta(days=1)

    if "اليوم" in low:
        return reference

    return None


def ltr(value):
    """Wrap a Latin run so it keeps its own order inside RTL text."""
    return f"{LRM}{value}{LRM}"


# "Al-Riyadh (الرياض)" -> "الرياض". Cleans up bilingual titles left behind by
# an earlier version, so they are not treated as different matches.
BILINGUAL_RE = re.compile(r"[A-Za-z][A-Za-z0-9.\-'’ ]*\s*\(\s*([^()]+?)\s*\)")

LIVE_SUFFIX_RE = re.compile(r"\s*[·—\-]?\s*(?:🔴|⏺|●)?\s*LIVE\s*$", re.I)


def strip_decorations(title):
    """
    Undo everything write_xml adds to a title, so a title read back from the
    XML compares equal to the same fixture freshly parsed from Telegram.

    Without this, "هال - مان يونايتد 🔴 LIVE" and "هال - مان يونايتد" count as
    two different matches and the merge duplicates them on every run.
    """
    value = (title or "").replace(LRM, "").replace("\u200f", "")
    value = BILINGUAL_RE.sub(r"\1", value)
    value = LIVE_SUFFIX_RE.sub("", value)
    return norm(value)


def clean_team(value):
    value = norm(value)

    # Remove common emoji/labels around team names.
    value = re.sub(
        r"^(?:⚽|🏆|📺|⏰|🕘|🕗|🕖|🔴|🟢|🔵|🟡|🟣|🟠|⚪|•|\||✅|🔥|▪|▫|◾|◽|➖|👈|👉)+\s*",
        "",
        value,
    )

    value = re.sub(
        r"\s*(?:📺|⏰|🎙|🏟|القناة|الساعة|التوقيت|المعلق).*$",
        "",
        value,
        flags=re.I,
    )

    return value.strip(" |:-–—")


def _valid_team(value):
    return bool(value) and len(value) <= 70 and bool(HAS_LETTER_RE.search(value))


def fixture_from_line(line, allow_dash=True):
    """
    Turn "TEAM A vs TEAM B" into "TEAM A - TEAM B", or return None.

    allow_dash=False disables the ambiguous " - " separator. Callers use this
    to prefer real separators (🆚 / VS / ضد) whenever a post contains any.
    """
    line = norm(line)

    # Explicitly reject headings/placeholders.
    bad = (
        "please open telegram",
        "view this post",
        "جدول مباريات",
        "جدول اليوم",
        "جدول الغد",
        "أهم مباريات",
        "اهم مباريات",
        "مواعيد مباريات",
    )

    low = line.lower()

    if any(x in low for x in bad):
        return None

    match = MATCH_LINE_RE.search(line)

    if match:
        team_a = clean_team(match.group(1))
        team_b = clean_team(match.group(2))

        if _valid_team(team_a) and _valid_team(team_b):
            return f"{team_a} - {team_b}"

    if not allow_dash:
        return None

    if any(word in line for word in DASH_HEADING_WORDS):
        return None

    match = MATCH_LINE_DASH_RE.search(line)

    if match:
        team_a = clean_team(match.group(1))
        team_b = clean_team(match.group(2))

        if _valid_team(team_a) and _valid_team(team_b):
            return f"{team_a} - {team_b}"

    return None


def post_text(post):
    """
    Telegram's public page can move text between selectors.
    Prefer the text/caption nodes; only use the whole bubble as fallback.
    """
    candidates = []

    for selector in (
        ".tgme_widget_message_text",
        ".tgme_widget_message_caption",
    ):
        for node in post.select(selector):
            text = node.get_text("\n", strip=True)

            if text and text not in candidates:
                candidates.append(text)

    if not candidates:
        bubble = post.select_one(".tgme_widget_message_bubble")

        if bubble:
            candidates.append(bubble.get_text("\n", strip=True))

    return html.unescape("\n".join(candidates)).strip()


def _is_bare_separator(line):
    return norm(line).upper().strip(" .") in {
        s.strip(" .") for s in BARE_SEPARATORS
    }


def _anchor_ranges(lines):
    """
    Locate every fixture in the post as an inclusive (start, end) line range.

    Handles both:
        TEAM A VS TEAM B          -> (i, i)
    and:
        TEAM A
        VS
        TEAM B                    -> (i-1, i+1)

    Returns non-overlapping ranges in document order.
    """
    def collect(allow_dash):
        found = []

        for index, line in enumerate(lines):
            if _is_bare_separator(line):
                if index == 0 or index + 1 >= len(lines):
                    continue

                team_a = clean_team(lines[index - 1])
                team_b = clean_team(lines[index + 1])

                if _valid_team(team_a) and _valid_team(team_b):
                    found.append((index - 1, index + 1))

                continue

            if fixture_from_line(line, allow_dash=allow_dash):
                found.append((index, index))

        return found

    # A post that uses real separators anywhere should not also have its
    # headings picked up through the ambiguous " - " separator.
    candidates = collect(allow_dash=False) or collect(allow_dash=True)

    accepted = []

    for start, end in sorted(candidates, key=lambda r: (r[0], -(r[1] - r[0]))):
        if accepted and start <= accepted[-1][1]:
            continue

        accepted.append((start, end))

    return accepted


def _has_time(text):
    return TIME_RE.search(text) is not None


def split_into_fixture_blocks(text):
    """
    Cut the post into ONE non-overlapping block per fixture.

    The previous version used a fixed window (index-3 .. index+6) around every
    fixture line. Those windows overlap, so a match could pick up the kickoff
    time or channel number belonging to the match next to it.

    Posts put the metadata either after the teams:
        TEAM A VS TEAM B
        22:00
        الوان 2
    or before them:
        ⏰ 22:00
        📺 الوان 2
        TEAM A VS TEAM B

    The orientation is detected per post by looking at where the times sit,
    then each block is cut accordingly. Each block also carries a wider
    fallback region, used only when the strict block has no time or channel.

    Returns a list of (primary_block, wide_block) string pairs.
    """
    lines = [norm(x) for x in text.splitlines() if norm(x)]
    anchors = _anchor_ranges(lines)

    if not anchors:
        return []

    regions = []

    for position, (start, end) in enumerate(anchors):
        prev_end = anchors[position - 1][1] if position > 0 else -1
        next_start = anchors[position + 1][0] if position + 1 < len(anchors) else len(lines)

        regions.append(
            {
                "start": start,
                "end": end,
                "before": lines[prev_end + 1:start],
                "after": lines[end + 1:next_start],
            }
        )

    before_hits = sum(1 for r in regions if _has_time("\n".join(r["before"])))
    after_hits = sum(1 for r in regions if _has_time("\n".join(r["after"])))
    meta_before = before_hits > after_hits

    blocks = []

    for region in regions:
        body = lines[region["start"]:region["end"] + 1]

        if meta_before:
            primary = region["before"] + body
        else:
            primary = body + region["after"]

        wide = region["before"] + body + region["after"]

        blocks.append(("\n".join(primary), "\n".join(wide)))

    return blocks


def fixture_from_block(block):
    lines = [norm(x) for x in block.splitlines() if norm(x)]

    # One-line fixture first, preferring real separators over " - ".
    for allow_dash in (False, True):
        for line in lines:
            fixture = fixture_from_line(line, allow_dash=allow_dash)

            if fixture:
                return fixture

    # Then support the "VS on its own line" layout.
    for index, line in enumerate(lines):
        if not _is_bare_separator(line):
            continue

        if index > 0 and index + 1 < len(lines):
            team_a = clean_team(lines[index - 1])
            team_b = clean_team(lines[index + 1])

            if _valid_team(team_a) and _valid_team(team_b):
                return f"{team_a} - {team_b}"

    return None


def channel_from_block(block):
    match = ALWAN_RE.search(norm(block))

    if match:
        return int(match.group(1))

    return None


def time_from_block(block):
    block = norm(block)
    match = TIME_RE.search(block)

    if not match:
        return None

    hour = int(match.group(1))
    minute = int(match.group(2))

    # Look at what directly follows the time, not the whole block, so one
    # match's "مساء" cannot flip a different match's kickoff time.
    tail = block[match.end():match.end() + 16]

    is_pm = bool(PM_SUFFIX_RE.match(tail))
    is_am = bool(AM_SUFFIX_RE.match(tail))

    if not is_pm and not is_am:
        low = block.lower()
        is_pm = "pm" in low or "مساء" in low
        is_am = "am" in low or "صباح" in low

    if is_pm and 1 <= hour <= 11:
        hour += 12

    # 12 PM stays 12; 12 AM becomes 00.
    if is_am and hour == 12:
        hour = 0

    return hour, minute


# AN ANNOUNCEMENT THAT IS NOT A FIXTURE.
#
# Alwan does not only carry football. Measured on a runner, these posts
# yield ZERO rows each, and every one of them is a real broadcast on a
# real channel:
#
#   تشاهدون اليوم الحدث المباشر ل WWE NIGHT OF CHAMPIONS على الوان الرياضية 6
#   تشاهدون اليوم في تمام الساعة 4:00 مساءً السباق النهائي لجائزة موناكو … 9
#   تشاهدون اليوم في تمام الساعة 4:00 مساءً نهائي بطولة رولان غاروس 8
#   تشاهدون اليوم في تمام الساعة 11:59 مساءً WBC World Heavyweight … 6
#
# parse_post requires a FIXTURE, a channel and a time, and refuses
# without all three. A wrestling night, a grand prix, a tennis final and
# a world title fight have no "A - B" in them, so fixture_from_block
# finds nothing and the row is dropped — which is why Alwan 6, 8 and 9
# sit at "لا توجد مباراة مجدولة" while they are broadcasting.
#
# THE DEPTH WAS NOT THE FAULT, and that was checked before anything was
# changed: ten pages against the builder's three yielded exactly the
# same fixtures — "FIXTURES THE BUILDER'S DEPTH NEVER SEES: 0". Raising
# TELEGRAM_PAGES would have changed nothing and hidden this.
#
# The name is taken only when the post says it is announcing something.
# That is the second anchor, and it is needed: channel and time alone
# would let any sentence with a number and a clock in it become a
# broadcast.
AN_ANNOUNCEMENT = re.compile(
    r"تشاهدون|شاهدوا|شاهدو|تابعوا|الحدث\s+المباشر|بث\s+مباشر|مباشرة\s+على",
    re.I)

# The words that introduce the announcement rather than name the event.
AN_INTRO = re.compile(
    r"^(?:\s*(?:تشاهدون|شاهدوا|شاهدو|تابعوا)\s*)?"
    r"(?:\s*(?:اليوم|غدا|غداً|الان|الآن)\s*)?"
    r"(?:\s*في\s*تمام\s*)?"
    r"(?:\s*الساعة\s*[\d:.٠-٩]*\s*"
    r"(?:مساءً|مساء|صباحاً|صباحا|ظهراً|ظهرا|am|pm)?\s*)?"
    r"(?:\s*(?:الحدث\s+المباشر|البث\s+المباشر|مباشرة|المباشر)\s*)?"
    r"(?:\s*(?:ل|لـ|من)\s+)?",
    re.I)

# What ends the name: the phrase that hands over to the channel.
A_HANDOVER = re.compile(r"\s*(?:على|عبر|من\s+خلال)\s*$")


def event_from_block(block):
    """A single named broadcast — a fight, a race, a final — or None.

    Only ever consulted when there is no fixture, so nothing that reads
    as a football match can be reinterpreted by this.
    """
    text = norm(block)
    if not AN_ANNOUNCEMENT.search(text):
        return None

    # Everything before the channel is where the name lives.
    where = ALWAN_RE.search(text)
    if not where:
        return None
    said = text[:where.start()]

    # Cut the handover word off the end, then the announcement words off
    # the front. Whatever survives is what Alwan called it.
    said = A_HANDOVER.sub("", norm(said))
    said = norm(AN_INTRO.sub("", said, count=1))
    said = strip_decorations(said)
    said = norm(re.sub(r"\s*(?:على|عبر)\s*$", "", said))

    # A name has to be a name. Two words of Arabic filler, a stray
    # number, or what is left after stripping an empty announcement are
    # not broadcasts, and a guide that invents one is worse than a guide
    # that admits it does not know.
    letters = re.sub(r"[^\w\u0600-\u06FF]", "", said)
    if len(said) < 6 or len(letters) < 5:
        return None
    return said



# ---------------------------------------------------------------------------
# THE SCHEDULE LIST (Alwan's format since October 2026) AND THE POSTER (since
# 29 Nov 2026). Owner, 1 Dec 2026: "they write it like this now - find a way,
# whether they write it this way or like before".
#
# The list, one post per day, a line per piece:
#   📆 ¦ جدول مباريات الغد 26-11-2026 ¦ الدوري الأوروبي ¦ 🇪🇺 ¦ 🇬🇷 ¦ أولمبياكوس ¦ 🆚 ¦ ميلان ¦ ⚽️ ¦ 8:45pmالوان ¦ 1⃣ ¦ ...
# the kickoff glued to the word الوان and the channel a keycap digit on the next
# line - which the old reader never matched, so every post since then gave none.
# The poster: a picture of the same table (number pill, home - away, time,
# competition), read with tesseract like Fajer's posters.

KEYCAP_RE = re.compile(r"((?:[0-9]️?⃣)+)")
LIST_TIME_RE = re.compile(r"(\d{1,2})[:.](\d{2})\s*(am|pm|ص|م)?", re.I)
HEAD_DATE_RE = re.compile(r"(\d{1,2})-(\d{1,2})-(20\d\d)")
SEP_LINE = "🆚"


def _plain(line):
    """Only the words of a line (flags, ⚽️, 🆚 and the like gone)."""
    return norm(re.sub(r"[^\w؀-ۿ\s\.\-']", " ", line)).strip()


def _is_wordy(line):
    return len(re.sub(r"[^؀-ۿA-Za-z]", "", line)) >= 2


def _clock(h, m, ap):
    h = int(h); m = int(m); ap = (ap or "").lower()
    if ap in ("pm", "م") and 1 <= h <= 11:
        h += 12
    if ap in ("am", "ص") and h == 12:
        h = 0
    return h, m


KNOWN_TEAMS = set()   # every team name Alwan wrote in its list posts: the poster's reading is checked against them
# the clubs and national teams Alwan shows most, as it spells them (owner, 2 Dec 2026: "لذييزيج" for لايبزيج): the
# poster's reading is set right against these as well as against the names its list posts used
SEED_TEAMS = set("ليفربول، مان سيتي، مانشستر سيتي، مان يونايتد، مانشستر يونايتد، أرسنال، تشيلسي، توتنهام، نيوكاسل، أستون فيلا، إيفرتون، برايتون، بورنموث، برينتفورد، بريتتغورد، كريستال بالاس، فولهام، وست هام، ولفرهامبتون، نوتينغهام، ليدز، ساندرلاند، بيرنلي، هال سيتي، ليستر سيتي، ساوثهامبتون، إيبسويتش، كوفنتري، ريال مدريد، برشلونة، أتلتيكو مدريد، ريال سوسيداد، إشبيلية، فالنسيا، فياريال، ريال بيتيس، أتلتيك بلباو، جيرونا، سيلتا فيغو، أوساسونا، خيتافي، إسبانيول، مايوركا، ألافيس، رايو فاليكانو، إنتر، إنتر ميلان، ميلان، يوفنتوس، نابولي، روما، لاتسيو، أتالانتا، فيورنتينا، بولونيا، تورينو، جنوى، كالياري، ليتشي، أودينيزي، بايرن ميونخ، دورتموند، لايبزيج، لايبزيغ، ليفركوزن، شتوتغارت، فرانكفورت، فولفسبورغ، هيرتا برلين، مونشنغلادباخ، فرايبورغ، هوفنهايم، دريسدن، باريس سان جيرمان، مارسيليا، موناكو، ليون، ليل، نيس، الهلال، النصر، الاتحاد، الأهلي، الشباب، الاتفاق، التعاون، الفتح، الزمالك، بيراميدز، الوداد، الرجاء، الترجي، الصفاقسي، غلطة سراي، فنربخشة، بشكتاش، طرابزون، بنفيكا، بورتو، سبورتنغ، أياكس، آيندهوفن، فينورد، سيلتك، رينجرز، السعودية، مصر، المغرب، الجزائر، تونس، الأردن، العراق، قطر، الإمارات، الكويت، عمان، البحرين، فلسطين، سوريا، لبنان، ليبيا، البرازيل، الأرجنتين، فرنسا، ألمانيا، إسبانيا، إنجلترا، إيطاليا، البرتغال، هولندا، بلجيكا، كولومبيا، تشيلي، فنزويلا، المكسيك، عجمان، السيب، شباب الأهلي، إيست بنغال، فايكينغ، فاينورد، سلافيا براغ، كلوب بروج، أيك أثينا، سبورتينغ لشبونة، شاختار، فنربخشة، لاسك، بودو غليمت، سلوفان براتيسلافا، أركاداغ، كوهار، المحرق، الريان، النهضة، الفيصلي، الخالدية، الكويت، الوحدة، ناساف، بالميراس، تولوكا، الزوراء، كومو، رايو فاليكانو، بوروسيا دورتموند، شتوتغارت، لانس، الغرافة، الغراف، الحسين، إلتشي، نيفتشي، فينيسيا، ريزه سبور، تروا، بريست، بارما، شالكه، حوريا، تشوروم، نواذيبو، ساسولو، كالياري، ملقا، القوة الجوية، الشمال، تراكتور، باختاكور، استقلال، الشرطة، صباح، أربيل، الجزيرة، الدحيل، السد، العربي، الوكرة، العين، الشارقة، الوصل، شباب الأهلي دبي، القادسية، الكويت، الرفاع، الحد، الفيحاء، الرائد، الخليج، الأخدود، الحزم، الرياض، القادسية، ضمك، الوحدة، الخلود، النجمة".split("، "))


def parse_schedule_list(text, post_day, everything=False):
    """The day's list post -> events (channel, start, title). [] when it is not one."""
    if SEP_LINE not in text or not KEYCAP_RE.search(text):
        return []
    lines = [x.strip() for x in text.split("\n") if x.strip()]
    head = HEAD_DATE_RE.search(text)
    day = post_day
    if head:
        try:
            day = date(int(head.group(3)), int(head.group(2)), int(head.group(1)))
        except ValueError:
            day = post_day
    out, comp = [], ""
    for i, line in enumerate(lines):
        if line != SEP_LINE:
            # a competition heading: words, not next to 🆚, not a clock
            if _is_wordy(line) and "جدول" not in line and not LIST_TIME_RE.search(line) and \
                    (i + 1 >= len(lines) or lines[i + 1] != SEP_LINE) and (i == 0 or lines[i - 1] != SEP_LINE):
                nxt = [x for x in lines[i + 1:i + 4]]
                if not any(x == SEP_LINE for x in nxt[:2]):
                    comp = _plain(line)
            continue
        a = next((_plain(x) for x in reversed(lines[max(0, i - 3):i]) if _is_wordy(x)), "")
        b = next((_plain(x) for x in lines[i + 1:i + 4] if _is_wordy(x) and not LIST_TIME_RE.search(x)), "")
        clock, chan = None, None
        for x in lines[i + 1:i + 8]:
            if clock is None:
                m = LIST_TIME_RE.search(x)
                if m:
                    clock = _clock(m.group(1), m.group(2), m.group(3)); continue
            if clock is not None:
                k = KEYCAP_RE.search(x)
                if k:
                    chan = int(re.sub(r"\D", "", k.group(1))); break
            if x == SEP_LINE:
                break
        if not (a and b and clock and chan):
            continue
        KNOWN_TEAMS.update((a, b))
        start = datetime(day.year, day.month, day.day, clock[0], clock[1], tzinfo=TZ)
        if everything or in_window(start):
            out.append({"channel": chan, "start": start, "title": f"{a} - {b}" + (f" | {comp}" if comp else ""),
                        "source": TELEGRAM_URL})
    return out


AR_MONTHS = {"يناير": 1, "فبراير": 2, "مارس": 3, "ابريل": 4, "أبريل": 4, "مايو": 5, "يونيو": 6, "يوليو": 7,
             "اغسطس": 8, "أغسطس": 8, "سبتمبر": 9, "اكتوبر": 10, "أكتوبر": 10, "نوفمبر": 11, "ديسمبر": 12}


KNOWN_COMPS = ["الدوري الإنجليزي الممتاز", "الدوري الإسباني", "الدوري الإيطالي", "الدوري الألماني", "الدوري الفرنسي",
               "الدوري التركي", "الدوري البرتغالي", "الدوري الهولندي", "كأس ألمانيا", "كأس إيطاليا", "كأس إسبانيا",
               "كأس الرابطة الإنجليزية", "كأس الاتحاد الإنجليزي", "كأس فرنسا", "كأس العالم تحت 17", "كأس العالم تحت 20",
               "دوري أبطال أوروبا", "الدوري الأوروبي", "دوري المؤتمر الأوروبي", "دوري الأمم الأوروبية",
               "دوري أبطال إفريقيا", "كأس الكونفيدرالية", "دوري أبطال آسيا للنخبة", "دوري أبطال آسيا 2",
               "كأس العالم للأندية", "تصفيات كأس العالم", "مباراة ودية"]


def known_team(t):
    """The name as Alwan writes it when the reading is clearly one it wrote before; "" when it is not.

    Strict on purpose (a wrong team is worse than a raw reading): a near-identical spelling, the same name read
    backwards (tesseract hands some Arabic words back reversed), or the known name inside a reading barely longer."""
    import difflib
    KNOWN_TEAMS.update(SEED_TEAMS)
    if not t:
        return ""
    if t in KNOWN_TEAMS:
        return t

    # the letter forms tesseract mixes up on Alwan's posters count as the same letter (ى/ي, ة/ه, أ/إ/آ/ا)
    fold = lambda x: x.translate(str.maketrans("ىةأإآ", "يهااا"))
    folded = {}
    for k in KNOWN_TEAMS:
        folded.setdefault(fold(k), k)
    if fold(t) in folded:
        return folded[fold(t)]

    def close(c, cut, longer_ok):
        # a short name one letter off is often ANOTHER team ("إلتشي" Elche is not "ليتشي" Lecce): short readings must
        # be nearly exact
        cut = max(cut, 0.9) if len(c) <= 6 else cut
        m = difflib.get_close_matches(fold(c), list(folded), n=1, cutoff=cut)
        m = [folded[m[0]]] if m else m
        if not m or abs(len(m[0]) - len(c)) > 2:
            return ""
        # a long reading (two words, "اربس سان جيرمان") is the known name even when that is a letter longer
        if len(c) >= 8 and " " in c:
            return m[0]
        # a reading with a letter too many is the known name ("جندوى" = "جنوى"); a known name LONGER than a clean
        # reading is another team ("تشيلي" Chile is not "تشيلسي" Chelsea)
        return m[0] if longer_ok or len(m[0]) <= len(c) else ""
    hit = close(t, 0.8, False) or close(t[::-1], 0.86, True)
    if hit:
        return hit
    inside = [k for k in KNOWN_TEAMS if len(k) >= 4 and k in t and len(t) - len(k) <= 7 and (t.startswith(k) or t.endswith(k))]
    return max(inside, key=len) if inside else ""


def known_comp(read_text):
    """The competition as Alwan names it, when the picture's text is close enough to one; else nothing."""
    import difflib
    t = norm(read_text)
    if len(t) < 4:
        return ""
    best = max(KNOWN_COMPS, key=lambda k: difflib.SequenceMatcher(None, t, k).ratio())
    return best if difflib.SequenceMatcher(None, t, best).ratio() >= 0.7 else ""


def _poster_url(post):
    for w in post.select(".tgme_widget_message_photo_wrap"):
        m = re.search(r"url\('([^']+)'\)", w.get("style", ""))
        if m:
            return m.group(1)
    return None


def parse_poster_rows(im, day):
    """The table as Alwan draws it since Dec 2026 (owner, 2 Dec 2026: today's poster was not read): each row has its
    kick-off in orange; the rows are found from those orange times, the columns from where they sit, so the reader
    follows the layout instead of fixed places. Channel = the white digit in the pill at the right (voted)."""
    import numpy as np
    import pytesseract
    from PIL import Image, ImageOps
    a = np.asarray(im).astype(int); H, W, _ = a.shape
    r, g, b = a[..., 0], a[..., 1], a[..., 2]
    orange = (r > 200) & (g > 120) & (g < 205) & (b < 100)
    cols = orange[int(.12 * H):].sum(0)
    lim = cols[int(.2 * W):int(.7 * W)].max() if W else 0
    # the time column: where most of the orange is (club badges with a little orange are left out)
    xs = [x for x in range(int(.2 * W), int(.7 * W)) if cols[x] > max(3, lim * .25)]
    if not xs:
        return []
    # (18 Dec 2026: the poster of 18 Dec was not read at all) a club badge with orange in it (Goztepe, Petro de Luanda)
    # sat in the same band, so the "time column" ran from the badge to the times and the names had no room left:
    # the column is now the one run of orange columns that holds the most orange (the times), badges apart
    runs, cur = [], [xs[0]]
    for x in xs[1:]:
        if x - cur[-1] <= max(6, int(.04 * W)):
            cur.append(x)
        else:
            runs.append(cur); cur = [x]
    runs.append(cur)
    # the times sit in the middle of the row; a run whose orange is all left of the middle is a badge
    mid = [r for r in runs if max(r) > .5 * W] or runs
    best = max(mid, key=lambda r: sum(cols[x] for x in r))
    tx0, tx1 = min(best), max(best)
    band = orange[:, tx0:tx1 + 1].sum(1); on = band > 2
    rows = []; y = int(.12 * H)
    while y < H:
        if on[y]:
            y0 = y
            while y < H and on[y]:
                y += 1
            if y - y0 >= max(6, int(H * .012)):
                rows.append((y0, y))
        y += 1

    def ocr(box, lang, psm, cfg=""):
        c = im.crop(box).convert("L"); k = max(2, int(round(1650 / W * 3)))
        c = ImageOps.invert(c.resize((max(1, c.width * k), max(1, c.height * k)), Image.LANCZOS))
        return pytesseract.image_to_string(c, lang=lang, config=f"--psm {psm} {cfg}").strip()

    def side(s):
        words = []
        for w in s.split():
            if "\u200e" in w or "\u200f" in w:      # tesseract marks the words it hands back reversed
                w = w.replace("\u200e", "").replace("\u200f", "")[::-1]
            w = re.sub(r"[^\u0621-\u064A\.]", "", w)
            if len(w) >= 2:
                words.append(w)
        # a stray two-letter piece at either end is the badge or the dash read as letters ("سلافيا براغ جد")
        while len(words) > 1 and len(words[-1]) <= 2:
            words.pop()
        while len(words) > 1 and len(words[0]) <= 2:
            words.pop(0)
        return " ".join(words)

    out = []
    for y0, y1 in rows:
        pad = int((y1 - y0) * .5); ya, yb = max(0, y0 - pad), min(H, y1 + pad)
        t = ocr((tx0 - 4, ya, tx1 + 6, yb), "eng", 7, "-c tessedit_char_whitelist=0123456789:APM").replace(" ", "")
        mm = re.search(r"(1[0-2]|0?[1-9]):([0-5]\d)([AP])?", t)
        if not mm:
            continue
        # the channel pill: white digit, several readings, the digit most agree on
        # (owner, 5 Dec 2026: the posters of 5 and 6 Dec never reached the guide - every run read all the week's
        # posters this way, 72 readings a row, and was stopped at 6 minutes before it wrote anything): the readings
        # stop as soon as three agree; the slow full set only when they do not
        votes = {}

        def vote(x0, x1, th, k, psm):
            sub = a[ya:yb, int(x0 * W):int(x1 * W)]
            bw = Image.fromarray(np.where(sub.min(2) > th, 0, 255).astype("uint8"))
            big = bw.resize((bw.width * k, bw.height * k), Image.LANCZOS)
            d = re.sub(r"\D", "", pytesseract.image_to_string(big, lang="eng", config=f"--psm {psm} -c tessedit_char_whitelist=0123456789"))
            if d and d[0] != "0":
                votes[d[0]] = votes.get(d[0], 0) + 1
        for x0, x1, th, k, psm in ((.91, .965, 170, 4, "10"), (.905, .975, 150, 4, "8"), (.915, .96, 190, 6, "10"),
                                   (.91, .965, 150, 6, "7"), (.905, .975, 190, 4, "13")):
            vote(x0, x1, th, k, psm)
            if votes and max(votes.values()) >= 3:
                break
        if not votes or max(votes.values()) < 3:
            for x0, x1 in ((.905, .975), (.91, .965), (.915, .96)):
                for th in (150, 170, 190):
                    for k in (4, 6):
                        for psm in ("7", "8", "10", "13"):
                            vote(x0, x1, th, k, psm)
        votes.pop("0", None)
        if not votes:
            continue
        chan = int(max(votes, key=votes.get))
        # the names: the zone between the time and the pill, cut at the widest gap in its middle (around the dash):
        # the right part is the home team, the left the away team, each read on its own (one reading of the whole
        # line sometimes came back with the two names swapped)
        zx0, zx1 = tx1 + int(.03 * W), int(.86 * W)

        def read_side(x0, x1):
            # (owner, 8 Dec 2026: "make sure Alwan reads every poster right") a few readings of the name: the first
            # that is a team Alwan wrote before wins; else the reading most of them agree on
            seen = {}
            fold = lambda x: x.translate(str.maketrans("ىةأإآ", "يهااا"))
            exact = {fold(k): k for k in KNOWN_TEAMS}
            fuzzy = ""
            for white, th, psm in ((False, 0, 7), (True, 160, 7), (True, 140, 7), (True, 180, 7), (False, 0, 8), (True, 160, 8)):
                if white:
                    c = Image.fromarray(np.where(a[ya:yb, x0:x1].min(2) > th, 0, 255).astype("uint8"))
                    c = c.resize((c.width * 3, c.height * 3), Image.LANCZOS)
                    t = pytesseract.image_to_string(c, lang="ara", config=f"--psm {psm}")
                else:
                    t = ocr((x0, ya, x1, yb), "ara", psm)
                t = side(t.replace("-", " "))
                if len(t) < 3:
                    continue
                # a reading that IS a team Alwan wrote before (letter forms aside) wins at once
                for cand in (t, " ".join(w[::-1] for w in t.split())):
                    if fold(cand) in exact:
                        return exact[fold(cand)]
                fuzzy = fuzzy or known_team(t) or known_team(" ".join(w[::-1] for w in t.split()))
                seen[t] = seen.get(t, 0) + 1
            # else a near spelling of a known team; else what most readings agree on
            if fuzzy:
                return fuzzy
            return max(seen, key=lambda x: (seen[x], len(x))) if seen else ""
        # the layout of 6 Dec 2026 on: the kick-off in the middle, the home team on its right and the away team on its
        # left (the competition further left); the earlier one has both names between the time and the pill
        if (tx0 + tx1) / 2 > .45 * W:
            a1 = read_side(tx1 + int(.03 * W), int(.80 * W))
            b1 = read_side(int(.355 * W), tx0 - int(.03 * W))
            ka = known_team(a1) or known_team(" ".join(w[::-1] for w in a1.split()))
            kb = known_team(b1) or known_team(" ".join(w[::-1] for w in b1.split()))
            a1, b1 = ka or a1, kb or b1
            if len(a1) < 3 and len(b1) < 3:
                continue
            clock = _clock(mm.group(1), mm.group(2), ((mm.group(3) or "P") + "M").lower())
            start = datetime(day.year, day.month, day.day, clock[0], clock[1], tzinfo=TZ)
            if in_window(start):
                title = f"{a1} - {b1}" if len(a1) >= 3 and len(b1) >= 3 else (a1 if len(a1) >= 3 else b1)
                out.append({"channel": chan, "start": start, "title": title, "source": TELEGRAM_URL})
            continue
        zone = a[ya:yb, zx0:zx1].min(2) > 160
        has = zone.any(0); n = len(has); best = (0, 0, 0); run = None
        for x in range(int(n * .2), int(n * .8)):
            if not has[x]:
                run = x if run is None else run
                if x - run + 1 > best[0]:
                    best = (x - run + 1, run, x)
            else:
                run = None
        a1 = b1 = ""
        if best[0] >= 3:
            cut = zx0 + (best[1] + best[2]) // 2
            a1 = read_side(cut, zx1)
            b1 = read_side(zx0, cut)
        if not a1 or not b1:
            # no clear gap: the whole line, split at the dash
            for white in (False, True):
                if white:
                    c = Image.fromarray(np.where(a[ya:yb, zx0:zx1].min(2) > 160, 0, 255).astype("uint8"))
                    c = c.resize((c.width * 3, c.height * 3), Image.LANCZOS)
                    teams = pytesseract.image_to_string(c, lang="ara", config="--psm 7")
                else:
                    teams = ocr((zx0, ya, zx1, yb), "ara", 7)
                parts = [side(x) for x in re.split(r"\s[-–—_=١]\s|\s-|-\s", teams) if side(x)]
                if len(parts) >= 2 and len(parts[0]) >= 3 and len(parts[-1]) >= 3:
                    a1, b1 = parts[0], parts[-1]
                    break
        # tesseract sometimes hands a name back letter-reversed: the reading that matches a known name wins
        ka = known_team(a1) or known_team(" ".join(w[::-1] for w in a1.split()))
        kb = known_team(b1) or known_team(" ".join(w[::-1] for w in b1.split()))
        a1, b1 = ka or a1, kb or b1
        if len(a1) < 3 and len(b1) < 3:
            continue
        clock = _clock(mm.group(1), mm.group(2), ((mm.group(3) or "P") + "M").lower())
        start = datetime(day.year, day.month, day.day, clock[0], clock[1], tzinfo=TZ)
        if in_window(start):
            # one name not read: the match is still on its channel at its time, with the name that was read
            title = f"{a1} - {b1}" if len(a1) >= 3 and len(b1) >= 3 else (a1 if len(a1) >= 3 else b1)
            out.append({"channel": chan, "start": start, "title": title, "source": TELEGRAM_URL})
    return in_order(out)


# digits tesseract mixes up in the orange kick-offs (owner's poster of 8 Dec: 8:45 PM read as 6:45)
_LOOKALIKE = {"6": "85", "8": "63", "5": "6", "3": "8", "9": "8", "0": "8"}


READ_DAYS = set()   # the days whose matches the published guide already has (filled in main)


def in_order(rows):
    """Alwan's table runs in kick-off order: a time out of that order was misread - the reading with one look-alike
    digit changed that falls between its neighbours replaces it (none fits: the row stays as read)."""
    for i, e in enumerate(rows):
        prev = rows[i - 1]["start"] if i else None
        nxt = next((r["start"] for r in rows[i + 1:]), None)
        t = e["start"]
        if (prev is None or t >= prev) and (nxt is None or t <= nxt):
            continue
        s = t.strftime("%I%M")
        for j, ch in enumerate(s):
            for alt in _LOOKALIKE.get(ch, ""):
                c = s[:j] + alt + s[j + 1:]
                try:
                    h, m = int(c[:2]) % 12 + (12 if t.hour >= 12 else 0), int(c[2:])
                    cand = t.replace(hour=h, minute=m)
                except ValueError:
                    continue
                if (prev is None or cand >= prev) and (nxt is None or cand <= nxt):
                    e["start"] = cand
                    break
            else:
                continue
            break
    return rows


def parse_poster(post, post_day):
    """The day's table as a picture -> events. [] when tesseract is missing or it is not the table."""
    url = _poster_url(post)
    if not url:
        return []
    try:
        import io
        import pytesseract
        from PIL import Image, ImageOps
    except Exception:
        log("Alwan poster: no OCR here (pytesseract/tesseract missing), skipped")
        return []
    try:
        im = Image.open(io.BytesIO(requests.get(url, headers=HEADERS, timeout=35).content)).convert("RGB")
    except Exception as exc:
        warn(f"Alwan poster not read: {exc}")
        return []
    W, H = im.size
    if W < 500 or not (0.45 < H / W < 0.70):
        log(f"Alwan poster skipped: {W}x{H} is not the table's shape")
        return []
    # "جدول مباريات الغد" is the next day's table: one whose day is already out of the guide's window is not read
    # at all (each one read took 1-2 minutes), nor one whose day the guide already has from an earlier run
    nxt = post_day + timedelta(days=1)
    if not in_window(datetime(nxt.year, nxt.month, nxt.day, 23, 59, tzinfo=TZ)):
        return []
    # (owner, 8 Dec 2026) today's and the coming days' posters are read again on every run, so a better reading
    # replaces an earlier wrong one; only an older day the guide already has is not read again
    if nxt in READ_DAYS and nxt < NOW.date():
        log(f"Alwan poster {nxt}: already in the guide from an earlier run, not read again")
        return []
    def up(box, k=None):
        c = im.crop(box)
        k = k or max(2, int(round(1650 / W * 2)))
        return c.resize((c.width * k, c.height * k), Image.LANCZOS)

    def prep(c, th=140):
        g = ImageOps.invert(ImageOps.grayscale(c))
        return g.point(lambda v, th=th: 0 if v < th else 255)

    def ar(s):
        words = []
        for w in s.split():
            if "\u200e" in w or "\u200f" in w:      # tesseract hands some names back reversed
                w = w.replace("\u200e", "").replace("\u200f", "")[::-1]
            w = re.sub(r"[^\u0621-\u064A\.]", "", w)
            if len(w) >= 2:
                words.append(w)
        return " ".join(words)

    def read(box):
        # a few readings (Telegram's copy is ~800 px): the first that gives a word
        c = up(box)
        for th in (140, 110, 170):
            for psm in ("7", "8"):
                t = ar(pytesseract.image_to_string(prep(c, th), lang="ara", config="--psm " + psm))
                if len(t) >= 3:
                    return t
        return ""

    def badge(box):
        # the number in the dark-green pill is white: the bright pixels, read a few ways, the digit most agree on
        g = ImageOps.grayscale(up(box, 4))
        votes = {}
        for th in (150, 170, 190, 210):
            bw = g.point(lambda v, th=th: 0 if v > th else 255)
            for psm in ("7", "8", "10"):
                d0 = re.sub(r"\D", "", pytesseract.image_to_string(bw, lang="eng", config="--psm " + psm + " -c tessedit_char_whitelist=123456789"))
                if d0:
                    votes[d0[0]] = votes.get(d0[0], 0) + 1
        return max(votes, key=votes.get) if votes else ""

    head = pytesseract.image_to_string(prep(up((int(.25 * W), 0, int(.75 * W), int(.16 * H)))), lang="ara+eng", config="--psm 6")
    # the heading is not needed to know the table (the poster of 5 Dec was skipped because its heading read
    # "السبت 5 ديسمير"): the rows found from the orange kick-off times are the proof; the heading only gives the day
    titled = "مباريات" in head or "جدول" in head or re.search(r"\d{1,2}\s*(" + "|".join(AR_MONTHS) + r")", head)
    head = head.replace("ديسمير", "ديسمبر").replace("ديسببر", "ديسمبر")
    day = post_day + timedelta(days=1)                 # "جدول مباريات الغد": tomorrow's table
    m = re.search(r"(\d{1,2})\s*(" + "|".join(AR_MONTHS) + r")\s*(20\d\d)?", head)
    if m:
        try:
            day = date(int(m.group(3) or day.year), AR_MONTHS[m.group(2)], int(m.group(1)))
        except ValueError:
            pass
    # the newer layout first (rows found from the orange kick-off times); the older one when that finds nothing
    try:
        newer = parse_poster_rows(im, day)
    except Exception as exc:
        warn(f"Alwan poster (rows by time) failed: {exc}")
        newer = []
    if newer:
        log(f"Alwan poster {day}: {len(newer)} match(es) read")
        return newer
    if not titled:
        log(f"Alwan poster skipped: no schedule heading and no kick-off times ({norm(head)[:60]!r})")
        return []
    # the rows: one dark-green channel pill each, on the right
    px = im.load(); rows = []; run = None
    for y in range(int(.15 * H), H):
        n = sum(1 for x in range(int(.90 * W), int(.98 * W)) if 55 < px[x, y][1] < 130 and px[x, y][0] < 50 and px[x, y][2] < 50)
        on = n > int(.02 * W)
        if on and run is None:
            run = y
        if not on and run is not None:
            if y - run > int(.025 * H):
                rows.append((run, y))
            run = None
    out = []
    for r0, r1 in rows:
        pad = int((r1 - r0) * .35)
        y0, y1 = r0 - pad, r1 + pad
        ch = badge((int(.905 * W), r0, int(.97 * W), r1))
        mm = None
        for th in (120, 150, 100):
            tm = pytesseract.image_to_string(prep(up((int(.43 * W), y0, int(.58 * W), y1)), th), lang="eng", config="--psm 7")
            mm = re.search(r"(\d{1,2})[:.](\d{2})\s*([AP]M)?", tm.upper().replace(" ", ""))
            if mm:
                break
        if not ch or not mm:
            continue
        chan = int(ch[0]); clock = _clock(mm.group(1), mm.group(2), (mm.group(3) or "PM").lower())
        a = read((int(.745 * W), y0, int(.86 * W), y1))
        b = read((int(.60 * W), y0, int(.73 * W), y1))
        comp = ""
        for th in (140, 110, 170):
            comp = known_comp(ar(pytesseract.image_to_string(prep(up((int(.13 * W), y0 - pad, int(.33 * W), y1 + pad)), th), lang="ara", config="--psm 6")))
            if comp:
                break
        # the names checked against the ones Alwan wrote before: one known name is enough to trust the other reading
        # (a new team); neither known = the reading is noise, and the row says only the competition
        ka, kb = known_team(a), known_team(b)
        if ka or kb:
            a, b = ka or a, kb or b
        elif KNOWN_TEAMS:
            a = b = ""
        # both teams, else the competition: a match in the guide is never invented
        if len(a) >= 3 and len(b) >= 3:
            title = f"{a} - {b}" + (f" | {comp}" if comp else "")
        elif comp:
            title = f"مباراة {comp}"
        else:
            continue
        start = datetime(day.year, day.month, day.day, clock[0], clock[1], tzinfo=TZ)
        if in_window(start):
            out.append({"channel": chan, "start": start, "title": title, "source": TELEGRAM_URL})
    log(f"Alwan poster {day}: {len(out)} match(es) read")
    return out


def parse_post(post):
    text = post_text(post)

    if not text:
        return []

    # Hard reject Telegram placeholders.
    if "Please open Telegram to view this post" in text:
        return []

    post_day = telegram_post_date(post)
    # the day's list (Oct 2026 on) or the day's poster (29 Nov 2026 on)
    listed = parse_schedule_list(text, post_day)
    if listed:
        return listed
    # a picture with no Arabic words beside it (Telegram's own footer — "Alwan Sports ❤ 9 3.17K views 13:04" — is
    # not a caption) is the day's poster
    if _poster_url(post):
        if not re.search(r"[\u0621-\u064A]{3}", text):
            return parse_poster(post, post_day)
        log(f"Alwan picture with a caption, read as text: {norm(text)[:50]!r}")
    explicit_day = parse_explicit_date(text, post_day)
    default_day = explicit_day or post_day

    events = []

    for primary, wide in split_into_fixture_blocks(text):
        block = primary

        fixture = fixture_from_block(block)
        channel = channel_from_block(block)
        time_value = time_from_block(block)

        # Only widen when the strict block is missing something.
        if channel is None or time_value is None:
            block = wide
            fixture = fixture or fixture_from_block(block)
            channel = channel if channel is not None else channel_from_block(block)
            time_value = time_value or time_from_block(block)

        # A named single broadcast, when there is no fixture at all. The
        # channel and the clock are still required — this only supplies
        # the third piece, and only for a post that says it is announcing
        # something.
        if not fixture:
            fixture = event_from_block(block)

        # We require ALL three pieces. No guessing.
        if not fixture or channel is None or time_value is None:
            continue

        day = parse_explicit_date(block, default_day) or default_day
        hour, minute = time_value

        start = datetime(
            day.year,
            day.month,
            day.day,
            hour,
            minute,
            tzinfo=TZ,
        )

        if not in_window(start):
            continue

        events.append(
            {
                "channel": channel,
                "start": start,
                "title": fixture,
                "source": TELEGRAM_URL,
            }
        )

    return events


def event_key(event):
    return (
        int(event["channel"]),
        event["start"].strftime("%Y%m%d%H%M"),
        norm(event["title"]).casefold(),
    )


def dedupe(events):
    output = []
    seen = set()

    for event in sorted(
        events,
        key=lambda x: (x["start"], int(x["channel"]), x["title"]),
    ):
        key = event_key(event)

        if key in seen:
            continue

        seen.add(key)
        output.append(event)

    return output


# Matches the ids this script writes (Alwan3_sports_hd) and any older
# AlwanSports3 style id, so nothing is lost when upgrading.
CHANNEL_ID_RE = re.compile(r"^Alwan(?:\s|_|-)?(10|[1-9])(?:[_\-\s]|$)", re.I)
LEGACY_ID_RE = re.compile(r"AlwanSports?[_\-\s]?(10|[1-9])(?!\d)", re.I)


def channel_number_from_id(channel_id):
    for pattern in (CHANNEL_ID_RE, LEGACY_ID_RE):
        match = pattern.search(channel_id or "")

        if match:
            return int(match.group(1))

    return None


def is_filler_title(title):
    low = (title or "").casefold()
    return any(marker.casefold() in low for marker in FILLER_MARKERS)


def read_existing():
    if not OUT.exists():
        return []

    try:
        root = ET.parse(OUT).getroot()

    except Exception as exc:
        warn(f"Existing Alwan XML unreadable: {exc}")
        return []

    events = []

    for programme in root.findall("programme"):
        channel = channel_number_from_id(programme.get("channel") or "")

        if channel is None:
            continue

        raw_start = programme.get("start") or ""

        try:
            start = datetime.strptime(raw_start[:14], "%Y%m%d%H%M%S").replace(tzinfo=TZ)

        except Exception:
            continue

        if not in_window(start):
            continue

        title_node = programme.find("title")

        if title_node is None or not norm(title_node.text):
            continue

        title = strip_decorations(title_node.text)

        if not title:
            continue

        # IMPORTANT:
        # Never import generated filler back as if it were a real match.
        # Otherwise every hourly run keeps recycling filler entries and
        # eventually pollutes/duplicates the EPG.
        if is_filler_title(title):
            continue

        # Keep only genuine sports programmes from the previous XML.
        category_node = programme.find("category")

        if category_node is not None:
            category = norm(category_node.text).casefold()

            if category and category != "sports":
                continue

        events.append(
            {
                "channel": channel,
                "start": start,
                "title": title,
                "source": "existing XML",
            }
        )

    return dedupe(events)


def merge_existing(existing, fresh):
    combined = {}

    for event in existing:
        combined[event_key(event)] = event

    # Fresh Telegram data wins over anything already on disk.
    for event in fresh:
        combined[event_key(event)] = event

    return dedupe(
        [event for event in combined.values() if in_window(event["start"])]
    )


CHANNEL_NUMBERS = list(range(1, 11))

VARIANTS = [
    ("sport",        "Alwan Sport {n}"),
    ("sports",       "Alwan Sports {n}"),
    ("sport_hd",     "Alwan Sport {n} HD"),
    ("sport_sd",     "Alwan Sport {n} SD"),
    ("sport_4k",     "Alwan Sport {n} 4K"),
    ("sport_raw",    "Alwan Sport {n} RAW"),
    ("sports_hd",    "Alwan Sports {n} HD"),
    ("sports_sd",    "Alwan Sports {n} SD"),
    ("sports_4k",    "Alwan Sports {n} 4K"),
    ("sports_raw",   "Alwan Sports {n} RAW"),
]


def write_xml(events):
    """
    TiviMate-oriented XMLTV with REAL separate EPG entries for common
    playlist naming variants.

    For each Alwan number 1-10 we generate these separate EPG channels:
      - Alwan Sport N
      - Alwan Sports N
      - Alwan Sport N HD / SD / 4K / RAW
      - Alwan Sports N HD / SD / 4K / RAW

    All variants for the same number receive the SAME real matches and filler.
    Channel ids and display-names are unchanged from the previous version.
    """

    tv = ET.Element(
        "tv",
        {"generator-info-name": "Alwan Sports Telegram EPG"},
    )

    channel_ids_by_number = {n: [] for n in CHANNEL_NUMBERS}

    for number in CHANNEL_NUMBERS:
        for key, label_template in VARIANTS:
            channel_id = f"Alwan{number}_{key}"
            display_name = label_template.format(n=number)

            channel = ET.SubElement(tv, "channel", {"id": channel_id})
            ET.SubElement(channel, "icon", {"src": "https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/main/logos/alwan.png"})
            ET.SubElement(
                channel,
                "display-name",
                {"lang": "en"},
            ).text = display_name

            channel_ids_by_number[number].append(channel_id)

    real_by_number = {number: [] for number in CHANNEL_NUMBERS}

    for event in events:
        number = int(event["channel"])

        if number in real_by_number:
            real_by_number[number].append(event)

    window_start = NOW.astimezone(TZ).replace(
        hour=0,
        minute=0,
        second=0,
        microsecond=0,
    )
    window_end = window_start + timedelta(days=KEEP_DAYS_FORWARD + 1)

    # Give every match an end time, shortened when the next match on the same
    # channel starts sooner. Overlapping programmes confuse TiviMate.
    spans_by_number = {}

    for number in CHANNEL_NUMBERS:
        ordered = sorted(real_by_number[number], key=lambda item: item["start"])
        spans = []

        for position, event in enumerate(ordered):
            stop = event["start"] + timedelta(minutes=MATCH_MINUTES)

            if position + 1 < len(ordered):
                stop = min(stop, ordered[position + 1]["start"])

            if stop <= event["start"]:
                continue

            spans.append((event, stop))

        spans_by_number[number] = spans

    # Real programmes.
    for number in CHANNEL_NUMBERS:
        for event, stop in spans_by_number[number]:
            for channel_id in channel_ids_by_number[number]:
                programme = ET.SubElement(
                    tv,
                    "programme",
                    {
                        "start": event["start"].strftime("%Y%m%d%H%M%S %z"),
                        "stop": stop.strftime("%Y%m%d%H%M%S %z"),
                        "channel": channel_id,
                    },
                )

                ET.SubElement(
                    programme,
                    "title",
                    {"lang": "ar"},
                ).text = (
                    f"{event['title']} {ltr(LIVE_LABEL)}"
                    if LIVE_LABEL
                    else event["title"]
                )

                ET.SubElement(
                    programme,
                    "category",
                    {"lang": "en"},
                ).text = "Sports"

                ET.SubElement(
                    programme,
                    "desc",
                    {"lang": "ar"},
                ).text = (
                    f"القناة: Alwan Sport {number}\n"
                    f"المصدر: {event['source']}"
                )

    def format_when(moment, reference_day):
        """Latin-only, so it can be pushed to the left edge of the title."""
        clock = moment.strftime("%H:%M")

        if reference_day is not None and moment.date() == reference_day:
            return clock

        weekday = EN_WEEKDAYS[moment.weekday()]
        return f"{weekday} {moment.day}/{moment.month} {clock}"

    def add_filler(number, channel_id, gap_start, gap_stop, next_event):
        """
        One block per gap (optionally cut at midnight), naming the next match.

        The kickoff time is written out in full rather than as a countdown:
        the guide is a cached static file, so a countdown would be wrong
        minutes after it was generated.
        """
        chunks = []
        cursor = gap_start

        while cursor < gap_stop:
            if SPLIT_FILLER_AT_MIDNIGHT:
                next_midnight = (cursor + timedelta(days=1)).replace(
                    hour=0,
                    minute=0,
                    second=0,
                    microsecond=0,
                )
                stop = min(next_midnight, gap_stop)
            else:
                stop = gap_stop

            chunks.append((cursor, stop))
            cursor = stop

        for start, stop in chunks:
            if next_event is None or FILLER_MODE == "simple":
                title = "لا توجد مباراة مجدولة"
                description = (
                    f"لا توجد مباراة معلنة على Alwan Sport {number} "
                    f"في هذا الوقت."
                )
            else:
                when = format_when(next_event["start"], start.date())

                # Arabic first, Latin last -> the icon and any clock render
                # on the far left.
                marker = f"⏰ {when}" if SHOW_NEXT_MATCH_TIME else "⏰"
                title = f"التالي: {next_event['title']} {ltr(marker)}"

                description = (
                    f"المباراة القادمة على Alwan Sport {number}:\n"
                    f"{next_event['title']}\n"
                    f"{ltr(format_when(next_event['start'], None))}"
                )

            programme = ET.SubElement(
                tv,
                "programme",
                {
                    "start": start.strftime("%Y%m%d%H%M%S %z"),
                    "stop": stop.strftime("%Y%m%d%H%M%S %z"),
                    "channel": channel_id,
                },
            )

            ET.SubElement(
                programme,
                "title",
                {"lang": "ar"},
            ).text = title

            ET.SubElement(
                programme,
                "category",
                {"lang": "en"},
            ).text = FILLER_CATEGORY

            ET.SubElement(
                programme,
                "desc",
                {"lang": "ar"},
            ).text = description

    # Build non-overlapping filler gaps once per channel number,
    # then duplicate those gaps to every naming variant.
    for number in CHANNEL_NUMBERS if FILLER_MODE != "off" else []:
        intervals = []

        for event, stop in spans_by_number[number]:
            s = max(event["start"], window_start)
            e = min(stop, window_end)

            if e > s:
                intervals.append((s, e))

        intervals.sort()
        merged = []

        for s, e in intervals:
            if not merged or s > merged[-1][1]:
                merged.append([s, e])
            else:
                merged[-1][1] = max(merged[-1][1], e)

        gaps = []
        cursor = window_start

        for s, e in merged:
            if s > cursor:
                gaps.append((cursor, s))

            cursor = max(cursor, e)

        if cursor < window_end:
            gaps.append((cursor, window_end))

        ordered_events = [event for event, _ in spans_by_number[number]]

        for channel_id in channel_ids_by_number[number]:
            for gap_start, gap_stop in gaps:
                # The first real match starting at or after this gap ends.
                next_event = next(
                    (
                        event
                        for event in ordered_events
                        if event["start"] >= gap_stop
                    ),
                    None,
                )

                add_filler(number, channel_id, gap_start, gap_stop, next_event)

    expected_programmes = sum(
        len(spans_by_number[number]) for number in CHANNEL_NUMBERS
    ) * len(VARIANTS)

    ET.indent(tv, space="  ")

    # Write to a temporary file first. A crash or a failed validation must
    # never leave TiviMate with a truncated or empty guide.
    tmp = OUT.with_name(OUT.name + ".tmp")

    try:
        ET.ElementTree(tv).write(tmp, encoding="utf-8", xml_declaration=True)
        validate_xml(tmp, channel_ids_by_number, expected_programmes)

        # Alwan's other channels — films, series, songs, children's,
        # Quran, F1, WWE, UFC — on this same link, which is the one the
        # player reads Alwan from (see alwan_channels_epg). Added after
        # the sports guide has passed its own validation; a failure
        # here publishes the sports guide exactly as it was.
        try:
            import alwan_channels_epg
            alwan_channels_epg.add_to(tv)
            alwan_channels_epg.add_placeholders_to(tv)
            ET.indent(tv, space="  ")
            ET.ElementTree(tv).write(tmp, encoding="utf-8",
                                     xml_declaration=True)
        except Exception as exc:                            # noqa: BLE001
            print(f"WARN Alwan channels skipped: {exc}")
            ET.ElementTree(tv).write(tmp, encoding="utf-8",
                                     xml_declaration=True)

        os.replace(tmp, OUT)

    except Exception:
        if tmp.exists():
            try:
                tmp.unlink()
            except OSError:
                pass

        raise


def validate_xml(path, channel_ids_by_number, expected_programmes):
    root = ET.parse(path).getroot()

    expected_channel_count = len(CHANNEL_NUMBERS) * len(VARIANTS)
    actual_channels = root.findall("channel")

    if len(actual_channels) != expected_channel_count:
        raise RuntimeError(
            f"Alwan XML validation failed; expected "
            f"{expected_channel_count} channel entries, got {len(actual_channels)}"
        )

    known_ids = {channel.get("id") for channel in actual_channels}

    programme_counts = {channel_id: 0 for channel_id in known_ids}
    spans = {channel_id: [] for channel_id in known_ids}
    total = 0
    real_total = 0

    for programme in root.findall("programme"):
        channel_id = programme.get("channel") or ""

        if channel_id not in known_ids:
            raise RuntimeError(
                f"Alwan XML validation failed; programme on unknown channel {channel_id}"
            )

        total += 1

        title_node = programme.find("title")

        if title_node is None or not norm(title_node.text):
            raise RuntimeError(
                f"Alwan XML validation failed; empty title on {channel_id}"
            )

        category_node = programme.find("category")
        category = norm(category_node.text) if category_node is not None else ""

        # A block counts as a real match only if BOTH signals agree.
        # Structural (category) and textual (title) checks together mean a
        # filler block can never be miscounted, or re-imported next run.
        is_filler = (
            category.casefold() != "sports"
            or is_filler_title(title_node.text)
        )

        if not is_filler:
            real_total += 1
            programme_counts[channel_id] += 1

        try:
            start_dt = datetime.strptime(
                (programme.get("start") or "")[:14],
                "%Y%m%d%H%M%S",
            ).replace(tzinfo=TZ)

            stop_dt = datetime.strptime(
                (programme.get("stop") or "")[:14],
                "%Y%m%d%H%M%S",
            ).replace(tzinfo=TZ)

        except Exception:
            raise RuntimeError(
                f"Alwan XML validation failed; bad timestamps on {channel_id}"
            )

        if stop_dt <= start_dt:
            raise RuntimeError(
                f"Alwan XML validation failed; non-positive duration on {channel_id}"
            )

        spans[channel_id].append((start_dt, stop_dt))

    # Every parsed fixture must have reached every naming variant.
    if real_total != expected_programmes:
        raise RuntimeError(
            f"Alwan XML validation failed; expected {expected_programmes} "
            f"match entries, got {real_total}"
        )

    # No two programmes on the same channel may overlap.
    for channel_id, items in spans.items():
        items.sort()

        for index in range(1, len(items)):
            if items[index][0] < items[index - 1][1]:
                raise RuntimeError(
                    f"Alwan XML validation failed; overlapping programmes on {channel_id}"
                )

    # Compact per-number log.
    for number in CHANNEL_NUMBERS:
        ids = channel_ids_by_number[number]
        per_variant = {programme_counts[i] for i in ids}

        if len(per_variant) != 1:
            raise RuntimeError(
                f"Alwan XML validation failed; naming variants of channel "
                f"{number} received different programme counts: {sorted(per_variant)}"
            )

        log(
            f"ALWAN {number} VARIANTS | "
            f"entries={len(ids)} | "
            f"matches_per_variant={per_variant.pop()}"
        )

    log(
        f"Total programme entries written: {total} "
        f"(matches: {real_total}, filler: {total - real_total})"
    )


def main():
    existing = read_existing()
    log(f"Existing REAL Alwan programmes kept: {len(existing)}")
    # a day counts as read with 3 matches or more (one after midnight from the day before does not)
    from collections import Counter
    READ_DAYS.update(d for d, n in Counter(e["start"].date() for e in existing).items() if n >= 3)

    try:
        posts = fetch_posts()

    except Exception as exc:
        warn(f"Alwan Telegram fetch failed: {exc}")
        warn("Existing XML left untouched")
        return 0

    log(f"Alwan Telegram posts visible: {len(posts)}")

    # A landing page, a 429, or a disabled preview all look like "success"
    # with almost no posts. Never rebuild the guide from that.
    if len(posts) < MIN_POSTS_REQUIRED:
        warn(
            f"Only {len(posts)} Telegram posts returned "
            f"(expected at least {MIN_POSTS_REQUIRED}); existing XML left untouched"
        )
        return 0

    fresh = []
    debug_count = 0

    # the team names of every list post first (the posters' readings are checked against them)
    for post in posts:
        try:
            parse_schedule_list(post_text(post), telegram_post_date(post), everything=True)
        except Exception:
            pass
    log(f"Alwan team names known from its lists: {len(KNOWN_TEAMS)}")

    for post in posts:
        parsed = parse_post(post)

        if parsed:
            fresh.extend(parsed)

        elif debug_count < 4:
            text = post_text(post)

            if text:
                excerpt = norm(text.replace("\n", " | "))[:500]
                log("ALWAN DEBUG UNPARSED: " + excerpt)
                debug_count += 1

    fresh = dedupe(fresh)

    log(f"Alwan newly detected programmes: {len(fresh)}")

    for event in fresh:
        log(
            f"  ALWAN {event['channel']} | "
            f"{event['start']:%Y-%m-%d %H:%M} | "
            f"{event['title']}"
        )

    # a day whose poster was read again (3 matches or more) replaces what the guide had for it: the earlier
    # reading's names (some read wrong) are not kept beside the new ones
    from collections import Counter as _C
    had = _C(e["start"].date() for e in existing)
    # only a reading as full as the earlier one replaces it (a poster read half way never wipes a full day)
    redone = {d for d, n in _C(e["start"].date() for e in fresh if "t.me" in str(e.get("source", ""))).items()
              if n >= 3 and n >= had.get(d, 0) - 1}
    if redone:
        before = len(existing)
        existing = [e for e in existing if e["start"].date() not in redone]
        log(f"Alwan days read again from their posters: {', '.join(str(d) for d in sorted(redone))} ({before - len(existing)} earlier rows replaced)")
    merged = merge_existing(existing, fresh)

    log(f"Alwan total programmes after merge: {len(merged)}")

    # No fixtures at all is still a guide to write. The real rows already
    # on disk are in `merged` (merge_existing keeps every one still in the
    # window), so writing loses nothing — and NOT writing froze everything
    # else on this link: the playlist's channels and the hand-assign
    # channels added since never reached it (stc tv's, 8 October 2026,
    # were on the Alkass and Roya links and missing here because Telegram
    # had posted no match that morning).
    if not merged:
        warn("No usable Alwan fixtures at all; the sports channels carry "
             "their filler, the rest of the link is written as usual")

    if not fresh and existing:
        warn("No new usable Alwan fixtures; existing programmes reused")

    try:
        write_xml(merged)

    except Exception as exc:
        warn(f"Alwan XML not written: {exc}")
        return 1

    log(f"Written: {OUT}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
