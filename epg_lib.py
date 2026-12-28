#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Shared, hardened helpers for every EPG generator script in this repository.

Design goals (applies to every script that imports this module):
  - Never crash the whole run because one source failed (network error,
    schema change, empty response). Log a WARN and continue.
  - Never overwrite a previously good XMLTV file with an empty/broken one.
  - Always write atomically (write to .tmp, validate, os.replace).
  - Always produce valid, non-overlapping XMLTV programmes.
  - Mark events that are happening right now with a "Live" suffix so
    TiviMate (and any XMLTV client) shows it at a glance.
"""

from __future__ import annotations

import json
import os
import re
import time
import unicodedata
from difflib import SequenceMatcher
import xml.etree.ElementTree as ET
from datetime import datetime, timedelta, timezone
from zoneinfo import ZoneInfo
from html import unescape

import requests

UTC = timezone.utc

USER_AGENT = (
    "Mozilla/5.0 (X11; Linux x86_64) "
    "AppleWebKit/537.36 (KHTML, like Gecko) "
    "Chrome/126.0 Safari/537.36"
)

HTTP_TIMEOUT = 20
# A source having a bad moment should not cost a whole cycle. Four
# attempts with a growing pause spans roughly half a minute of trying,
# which covers a restart or a blip; anything longer than that is not a
# blip, and the guide keeps its previous file and tries again on its own
# schedule rather than holding the run open.
HTTP_RETRIES = 4
HTTP_BACKOFF = 3.0

# Suffix appended to the title of a programme that is airing right now.
# Kept as a single constant so every script renders it identically.
LIVE_SUFFIX = " • Live \U0001F7E2"  # " • Live 🟢"


def log(msg: str) -> None:
    print(msg, flush=True)


def warn(msg: str) -> None:
    print(f"WARN {msg}", flush=True)


def norm(s: str) -> str:
    return re.sub(r"\s+", " ", unescape(s or "")).strip()


def utc_now() -> datetime:
    return datetime.now(UTC)


def new_session(extra_headers: dict | None = None) -> requests.Session:
    s = requests.Session()
    headers = {
        "User-Agent": USER_AGENT,
        "Accept-Language": "ar,en-US;q=0.9,en;q=0.8",
    }
    if extra_headers:
        headers.update(extra_headers)
    s.headers.update(headers)
    return s


def fetch(session: requests.Session, url: str, *, params=None, headers=None,
          method: str = "GET", json_body=None, data=None,
          retries: int = HTTP_RETRIES, timeout: int = HTTP_TIMEOUT):
    """GET/POST with retries + exponential backoff. Raises on final failure.

    `json_body` sends a JSON body; `data` sends a form-encoded (or raw)
    body — pass at most one of them. A 403 is a permanent access/blocking
    response, not a transient network failure: retrying it wastes the shared
    build budget and causes later channel generators to be skipped.
    """
    last: Exception | None = None
    for attempt in range(1, retries + 1):
        try:
            r = session.request(
                method, url, params=params, headers=headers,
                json=json_body, data=data, timeout=timeout,
            )
            r.raise_for_status()
            return r
        except Exception as exc:  # noqa: BLE001 - deliberately broad, retried
            last = exc
            response = getattr(exc, "response", None)
            # 404 and 410 the same way: a page that is not there is not there
            # ten seconds later either. open-epg's dead files were asked for
            # three times each, two months long — three minutes of every pass.
            if response is not None and response.status_code in (403, 404, 410):
                warn(f"permanent {response.status_code} — not retrying {url}")
                break
            if attempt < retries:
                wait = HTTP_BACKOFF * attempt
                warn(f"retry {attempt}/{retries - 1} after {wait:.0f}s | {url} | {exc}")
                time.sleep(wait)
    raise last  # type: ignore[misc]


# LIVEFOOTBALLTV'S CLOCK, READ ONE WAY BY EVERY GUIDE.
#
# The page prints the Gulf's clock (UTC+3, no summer time) and its markup's
# startDate runs an hour fast as UTC. today_matches_epg measured both and was
# right; ON Sport and Fajer read the printed clock as Cairo's, which is the
# same thing only while Egypt keeps summer time. From 30 October 2026 every
# ON Sport match taken from the page was an hour late: السكة الحديد - فاركو,
# 25 December, stood at 15:30 Cairo while the club, FilGoal and four papers
# said 14:30. The Jordan guide read the markup as true UTC and was an hour
# late all year.
LFTV_CLOCK = ZoneInfo("Asia/Riyadh")
LFTV_MARKUP_IS_FAST_BY = timedelta(hours=1)


def lftv_kickoff(day, hour: int, minute: int) -> datetime:
    """The instant of a kickoff printed on livefootballtv, as UTC."""
    return datetime(day.year, day.month, day.day, hour, minute,
                    tzinfo=LFTV_CLOCK).astimezone(UTC)


def lftv_marked(published: datetime, hour: int, minute: int) -> datetime:
    """The same, for a row that has the printed clock and the markup: the
    clock gives the hour, the markup (less its hour) says which day."""
    if published.tzinfo is None:
        published = published.replace(tzinfo=UTC)
    near = published.astimezone(UTC) - LFTV_MARKUP_IS_FAST_BY
    around = near.astimezone(LFTV_CLOCK).date()
    return min((lftv_kickoff(around + timedelta(days=step), hour, minute)
                for step in (-1, 0, 1)), key=lambda at: abs(at - near))


def xmltv_time(dt: datetime) -> str:
    return dt.astimezone(UTC).strftime("%Y%m%d%H%M%S +0000")


def is_live_now(start: datetime, stop: datetime, now: datetime | None = None) -> bool:
    now = now or utc_now()
    return start <= now < stop


def live_title(title: str, start: datetime, stop: datetime, now: datetime | None = None) -> str:
    """Append the Live marker to a title only while the event is in progress."""
    if is_live_now(start, stop, now):
        return f"{title}{LIVE_SUFFIX}"
    return title


def add_programme(
    root: ET.Element,
    channel_id: str,
    start: datetime,
    stop: datetime,
    title: str,
    desc: str = "",
    *,
    category: str | None = None,
    icon: str | None = None,
    live_eligible: bool = False,
    now: datetime | None = None,
    alt_titles: list[tuple[str, str]] | None = None,
) -> ET.Element | None:
    """Append one <programme> element. When live_eligible=True the title gets
    the Live marker automatically if `now` falls inside [start, stop).

    `alt_titles` is a list of (lang, text) written as further <title>
    elements right after the main one — for a guide that has the same
    programme in two languages and wants both in the file. XMLTV allows
    repeated <title>, and a player picks whichever language it prefers,
    falling back to the first. So pass the language you want shown as
    `title`, and the other as an alt.
    """
    # A programme that ends when it starts, or before, is not a programme.
    # XMLTV validators reject it, players draw nothing, and the health
    # check fails the whole guide over it — which is exactly what happened
    # to four Tivibu channels. Refused here, at the one door every guide
    # writes through, rather than in each guide that might create one.
    if stop <= start:
        return None

    shown_title = live_title(title, start, stop, now) if live_eligible else title

    p = ET.SubElement(
        root, "programme",
        start=xmltv_time(start), stop=xmltv_time(stop), channel=channel_id,
    )
    lang = "ar" if re.search(r"[؀-ۿ]", shown_title) else "en"
    ET.SubElement(p, "title", lang=lang).text = shown_title
    for alt_lang, alt_text in (alt_titles or []):
        alt_text = (alt_text or "").strip()
        # Skip an alt that is empty or just repeats what is already shown.
        if alt_text and alt_text != shown_title:
            ET.SubElement(p, "title", lang=alt_lang).text = alt_text
    if desc:
        dlang = "ar" if re.search(r"[؀-ۿ]", desc) else "en"
        ET.SubElement(p, "desc", lang=dlang).text = desc
    if category:
        clang = "ar" if re.search(r"[؀-ۿ]", category) else "en"
        ET.SubElement(p, "category", lang=clang).text = category
    # One rule for the Live category, wherever the badge came from: the
    # caller may have badged the title itself (a source that declares a
    # live broadcast), or asked for the on-air rule below. Either way the
    # programme is tagged Live exactly once, so a player can filter on it
    # on every guide rather than only on the ones that remembered.
    if carries_live_badge(shown_title) or (live_eligible and is_live_now(start, stop, now)):
        ET.SubElement(p, "category", lang="en").text = "Live"
    if icon:
        ET.SubElement(p, "icon", src=icon)
    return p


# How far past "now" every channel must have something to say.
#
# A source that publishes to the end of its own day leaves the channel
# blank the moment that day runs out, and a player renders a blank as a
# dead channel. Four Tivibu channels did exactly this: sixty rows, no
# holes at all, and the last one ended fifteen minutes ago.
#
# Two days, not eight hours: a player reads the guide when it last
# refreshed, not every twenty minutes. Measured 5 October 2026 on the
# published links: at eight hours, 8 of the second playlist's channels
# (MBC Masr Drama, OSN Kids...) were blank by evening and 97 by the next
# morning for a player that had not refreshed since.
NEVER_BLANK_FOR = timedelta(hours=48)

# A hole narrower than this is not a hole. Two passes closing the same gap
# a few milliseconds apart — one in a reader, one here — left a row whose
# start and stop rounded to the same second, which XMLTV calls invalid and
# the health check failed the whole guide over. Nothing a viewer can see
# lives inside a minute.
SMALLEST_GAP = timedelta(minutes=1)

# What a channel says when the guide genuinely does not know. Both scripts
# because these files are read on Arabic and Turkish televisions alike.
NOTHING_KNOWN = "لم يُعلن البث — No listing published"


def existing_programme_count(path: str) -> int:
    """Real programmes in a published file — the filler does not count.

    close_every_gap writes a row wherever a channel would otherwise show a
    blank. Counting those would have the regression guard compare this
    run's real programmes against the last run's real programmes PLUS its
    filler, so a guide that had not changed at all could look like it had
    collapsed. Both sides have to be the same measurement.
    """
    try:
        if not os.path.exists(path):
            return 0
        return sum(1 for programme in ET.parse(path).getroot()
                   .findall("programme")
                   if (programme.findtext("title") or "").strip()
                   != NOTHING_KNOWN)
    except Exception:
        return 0


def existing_channel_count(path: str) -> int:
    try:
        if not os.path.exists(path):
            return 0
        return len(ET.parse(path).getroot().findall("channel"))
    except Exception:
        return 0


# A run that comes back with a fraction of what the file already holds is
# far more likely to be a source half-answering than a real schedule
# change, and publishing it would empty out a guide people are using. The
# floor is deliberately low — a guide may legitimately shrink when a
# source is swapped or a tournament ends — so it only catches a collapse,
# not ordinary movement. MIN_KEEP_RATIO is what a run must retain of the
# previous file to be allowed to replace it.
MIN_KEEP_RATIO = 0.35
# Below this many programmes the ratio is meaningless: a guide with 8
# entries dropping to 2 is noise, not a collapse.
REGRESSION_FLOOR = 40


def collapsed_against_previous(root: ET.Element, output_path: str) -> str:
    """Why this run must not replace the existing file, or "" if it may.

    Compares both counts. Returning a reason rather than a bool keeps the
    warning specific enough to act on.
    """
    for label, new_count, old_count in (
        ("programmes", len(root.findall("programme")),
         existing_programme_count(output_path)),
        ("channels", len(root.findall("channel")),
         existing_channel_count(output_path)),
    ):
        if old_count < REGRESSION_FLOOR or new_count >= old_count * MIN_KEEP_RATIO:
            continue
        return (f"{new_count} {label} this run against {old_count} in the "
                f"existing file — under {MIN_KEEP_RATIO:.0%} of it")
    return ""


def keep_from_previous(root: ET.Element, output_path: str, ids,
                       now: datetime | None = None) -> list[str]:
    """Carry the previous file's schedule for channels this run lost.

    A source that fails for one run (beIN's sports API did, and 31 sports
    channels left the guide for twenty minutes) must not take its channels
    off a viewer's guide. For each id in ``ids`` that this tree does not
    carry but the published file does, the old channel and every programme
    still to end are put back. Only ids the caller names are carried, so a
    channel removed on purpose is never kept alive by this.
    """
    now = now or datetime.now(timezone.utc)
    have = {c.get("id") for c in root.findall("channel")}
    wanted = {i for i in ids if i not in have}
    if not wanted or not os.path.exists(output_path):
        return []
    try:
        old = ET.parse(output_path).getroot()
    except (ET.ParseError, OSError):
        return []
    kept: list[str] = []
    for channel in old.findall("channel"):
        if channel.get("id") not in wanted:
            continue
        rows = []
        for programme in old.findall("programme"):
            if programme.get("channel") != channel.get("id"):
                continue
            try:
                stop = datetime.strptime(programme.get("stop", ""),
                                         "%Y%m%d%H%M%S %z")
            except ValueError:
                continue
            if stop > now:
                rows.append(programme)
        if not rows:
            continue
        root.append(channel)
        root.extend(rows)
        kept.append(channel.get("id"))
    return kept


def order_for_xmltv(root: ET.Element) -> int:
    """Put every <channel> before every <programme>, in place.

    XMLTV's DTD is `<!ELEMENT tv (channel*, programme*)>` — all channels,
    then all programmes. A guide that appends a channel after it has begun
    writing programmes still *contains* that channel, and every check here
    still finds it, but a strict reader is entitled to stop accepting
    channel declarations once programmes have started, and TiviMate does.

    That is not hypothetical. The Jordan guide reads its own channels and
    then hands the tree to aljadeed_epg, aljazeera_epg and filler_epg in
    turn, each declaring its channel and then writing its programmes — four
    channel blocks interleaved with programmes. On a television, the first
    twenty-seven channels appeared and the eighteen after them did not,
    while every check in this repository reported them present, because
    they *were* present, only in a place a reader may ignore. The merged
    guide had thirteen such blocks, one per source.

    Ordering here rather than in each generator means no guide can make
    this mistake again: they may build a tree in whatever order suits
    them, and it leaves through this function correct.

    Returns the number of channel blocks the tree had before reordering —
    1 (or 0) was already valid, more was not.
    """
    children = list(root)
    blocks, previous = 0, None
    for node in children:
        if node.tag not in ("channel", "programme"):
            continue
        if node.tag == "channel" and previous != "channel":
            blocks += 1
        previous = node.tag

    if blocks > 1:
        channels = [n for n in children if n.tag == "channel"]
        programmes = [n for n in children if n.tag == "programme"]
        others = [n for n in children if n.tag not in ("channel", "programme")]
        for node in children:
            root.remove(node)
        for node in others + channels + programmes:
            root.append(node)

    return blocks


def close_every_gap(root: ET.Element, now=None) -> int:
    """Give every channel in this file something to show at every minute.

    Gap-filling was first bolted onto the two readers whose holes had been
    noticed. That was the wrong altitude and it showed: the next check
    found holes in three more channels nobody had thought about, and one
    reader's fill stopped at its last row, so the channel went blank again
    fifteen minutes later.

    A guide should not be able to publish a blank row at all. This runs on
    the finished tree, so it holds for every channel of every guide,
    including ones added later by someone who never read this comment.

    Real programmes are never moved, shortened or dropped — filler only
    occupies time nothing else claims, between the first row and
    NEVER_BLANK_FOR past now.
    """
    now = now or datetime.now(timezone.utc)
    horizon = now + NEVER_BLANK_FOR

    def when(raw):
        raw = (raw or "").strip()
        for shape in ("%Y%m%d%H%M%S %z", "%Y%m%d%H%M%S"):
            try:
                value = datetime.strptime(raw, shape)
                return (value if value.tzinfo
                        else value.replace(tzinfo=timezone.utc))
            except ValueError:
                continue
        return None

    spans: dict[str, list] = {}
    for programme in root.findall("programme"):
        start, stop = when(programme.get("start")), when(programme.get("stop"))
        if start and stop and stop > start:
            spans.setdefault(programme.get("channel"), []).append(
                (start, stop, id(programme), programme))

    added = 0
    for channel in root.findall("channel"):
        cid = channel.get("id")
        rows = sorted(spans.get(cid, []))
        if not rows:
            # A declared channel with no programmes at all is worse than
            # one with a stand-in: the player shows a dead row all day.
            add_programme(root, cid, now - timedelta(hours=1), horizon,
                          NOTHING_KNOWN)
            added += 1
            continue

        cursor = min(rows[0][0], now)
        last = None
        for start, stop, _key, programme in rows:
            if start - cursor >= SMALLEST_GAP:
                add_programme(root, cid, cursor, start, NOTHING_KNOWN)
                added += 1
            elif start > cursor and last is not None:
                # A seam under a minute — Roya's ends one show at 20:59:39
                # and starts the next at 21:00:00. Too short for a filler
                # row, but a player looking in those seconds shows a dead
                # channel (and the health check, run at 20:59:59 on 11
                # October 2026, failed on exactly that). The show before
                # runs on to the next one: nothing is cut or moved.
                last.set("stop", start.strftime("%Y%m%d%H%M%S %z"))
                added += 1
            if stop >= cursor:
                last = programme
            cursor = max(cursor, stop)
        if horizon - cursor >= SMALLEST_GAP:
            add_programme(root, cid, cursor, horizon, NOTHING_KNOWN)
            added += 1

    if added:
        log(f"filled {added} gap(s) so no channel shows a blank row")
    return added



# The owner's own playlist names for channels this repository already
# guides — "8K: beIN SP⚽RTS 1 ᴴᴰ ◉" for beIN SPORTS 1, "M: AD PREMIUM 1 ᴴᴰ"
# for STARZPLAY's AD Premium 1 — kept in playlist_aliases.json by
# att_epg.py. Asked for as "assign": the player matches a channel with no
# guide id by its name, so each of these names is written onto the very
# channel it shows, in whichever guide carries that channel. No new link.
PLAYLIST_ALIASES = "playlist_aliases.json"


def add_playlist_names(root: ET.Element) -> int:
    try:
        with open(PLAYLIST_ALIASES, encoding="utf-8") as handle:
            names = json.load(handle).get("names") or {}
    except (OSError, ValueError):
        return 0
    added = 0
    for ch in root.findall("channel"):
        extra = names.get(ch.get("id") or "")
        if not extra:
            continue
        have = {d.text for d in ch.findall("display-name")}
        icon = ch.find("icon")
        for name in extra:
            if name not in have:
                el = ET.Element("display-name")
                el.text = name
                # Display names before the icon, as the XMLTV DTD orders them.
                ch.insert(list(ch).index(icon) if icon is not None else len(ch), el)
                have.add(name)
                added += 1
    return added

def write_xml_atomic(
    root: ET.Element,
    output_path: str,
    *,
    keep_old_if_empty: bool = True,
    check_overlaps: bool = True,
    guard_regression: bool = True,
    min_programmes: int = 0,
    generator_name: str = "Unified MENA EPG",
) -> bool:
    """Validate + atomically write an XMLTV tree. Returns True if written.

    Two things it refuses to do, both about protecting a file that is
    already good: replace it with a run that produced nothing, and replace
    it with a run that collapsed to a fraction of it. Either way the
    previous file stays exactly as it is and the run says why.

    Pass guard_regression=False only where a large drop is expected and
    intended — a guide deliberately narrowed to fewer channels, or moved
    to a source that publishes fewer days. Give such a guide a
    min_programmes floor instead: comparing against the previous file is
    meaningless once the size has legitimately changed, but an absolute
    floor still catches a source that half-answers.
    """
    # Before anything is measured or written: no channel may have a hole.
    blocks = order_for_xmltv(root)
    if blocks > 1:
        log(f"{output_path}: {blocks} channel blocks were interleaved with "
            f"programmes — reordered so every channel precedes every "
            f"programme, as XMLTV requires")

    programme_count = len(root.findall("programme"))

    if programme_count == 0 and keep_old_if_empty and existing_programme_count(output_path) > 0:
        warn(
            f"0 programmes produced this run — sources likely unreachable. "
            f"Keeping previous {output_path} untouched."
        )
        return False

    if min_programmes and programme_count < min_programmes:
        if existing_programme_count(output_path) > 0:
            warn(
                f"REFUSING to publish {output_path}: {programme_count} programmes "
                f"is under this guide's floor of {min_programmes}. Keeping the "
                f"previous file untouched."
            )
            return False
        warn(f"{output_path}: {programme_count} programmes is under the floor of "
             f"{min_programmes}, but there is no previous file to keep — "
             f"publishing it rather than leaving nothing.")

    if guard_regression:
        reason = collapsed_against_previous(root, output_path)
        if reason:
            warn(
                f"REFUSING to publish {output_path}: {reason}. "
                f"Keeping the previous file untouched. If this drop is real "
                f"and intended, pass guard_regression=False for this guide."
            )
            return False

    add_playlist_names(root)

    try:
        ET.indent(root, space="  ")
    except AttributeError:
        pass

    # Only now, once the guards above have judged the real content: no
    # channel may be left with a hole. Filling before they ran would have
    # padded a collapsed run back up to a healthy-looking count and walked
    # it straight past the guard that exists to catch exactly that.
    close_every_gap(root)
    order_for_xmltv(root)

    tmp_path = f"{output_path}.tmp"
    ET.ElementTree(root).write(tmp_path, encoding="utf-8", xml_declaration=True)

    # Refuse to ever leave a malformed file behind.
    tree = ET.parse(tmp_path)

    # Structural sanity check: every programme must have stop > start and
    # programmes per channel must not overlap.
    def _p(s: str) -> datetime:
        return datetime.strptime(s, "%Y%m%d%H%M%S %z")

    # Overlap is a property of the schedule, not of the order the file
    # happens to store it in — XMLTV allows any order and several guides
    # here do write out of order. Collect per channel, then judge sorted,
    # so an unsorted-but-valid file is never rejected.
    spans: dict[str, list[tuple[datetime, datetime]]] = {}
    for pr in tree.getroot().findall("programme"):
        ch = pr.get("channel")
        st, sp = _p(pr.get("start")), _p(pr.get("stop"))
        if sp <= st:
            raise ValueError(f"invalid programme duration on {ch}: {pr.get('start')} -> {pr.get('stop')}")
        if check_overlaps:
            spans.setdefault(ch, []).append((st, sp))

    for ch, rows in spans.items():
        cursor = None
        for st, sp in sorted(rows):
            if cursor is not None and st < cursor:
                raise ValueError(f"overlapping programmes on {ch} at {st:%Y%m%d%H%M%S %z}")
            cursor = sp if cursor is None else max(cursor, sp)

    os.replace(tmp_path, output_path)
    log(f"Written and XML-validated: {output_path} ({programme_count} programmes)")
    return True


def resolve_overlaps(events: list[dict]) -> list[dict]:
    """Sort a single channel's events by start and remove overlaps.

    XMLTV cannot express two programmes at once on one channel, and some
    sources publish them anyway — Spor Ekranı gives every live slot a
    padded three-hour window, so two events beginning together is routine.
    Something has to give; this chooses which.

    **A start time is kept as published; a stop time is what gives way.**
    An event that begins before the previous one has ended cuts that
    previous event short rather than being pushed out behind it.

    It used to be the other way round, and it put real broadcasts at the
    wrong hour. Spor Ekranı listed both "Badminton - Neslihan Arın" and
    "Paletli Yüzme" starting 18:00 on tabii Spor 7; the second was shoved
    to 21:00, three hours after it actually began, and published that way.
    A viewer setting a reminder from that would have missed it entirely.
    A stop time is an estimate — for a live match nobody knows it in
    advance — while a start time is the one number the source is sure of
    and the one a viewer acts on. So the estimate yields.

    Two events that begin at the very same minute cannot both survive: the
    first in sort order is kept and the other dropped, since cutting one
    short would leave it with no duration at all.
    """
    ordered = sorted(events, key=lambda e: (e["start"], e["stop"]))
    out: list[dict] = []
    for ev in ordered:
        start, stop = ev["start"], ev["stop"]
        if stop <= start:
            continue
        if out:
            previous = out[-1]
            if start < previous["stop"]:
                if start <= previous["start"]:
                    # Same minute: keeping both is impossible and cutting
                    # the earlier one leaves it empty, so this one goes.
                    continue
                previous["stop"] = start
        out.append({**ev, "start": start, "stop": stop})
    return out


def dedupe_events(events: list[dict], key_fn, priority_fn=None) -> list[dict]:
    """Keep the highest-priority event per key (default: first wins)."""
    best: dict = {}
    for ev in events:
        k = key_fn(ev)
        old = best.get(k)
        if old is None:
            best[k] = ev
            continue
        if priority_fn and priority_fn(ev) > priority_fn(old):
            best[k] = ev
    return list(best.values())


def run_main(build_fn, output_path: str) -> int:
    """Standard entrypoint wrapper: never let an uncaught exception break the
    workflow's git step — always exit cleanly and preserve the old file."""
    try:
        return build_fn()
    except Exception as exc:  # noqa: BLE001
        warn(f"FATAL: {exc}")
        if existing_programme_count(output_path) > 0:
            warn(f"Keeping previous {output_path} untouched after fatal error.")
            return 0
        return 1


# ---------------------------------------------------------------------------
# Guide-channel helpers: live badge + "time until kickoff" countdown
# ---------------------------------------------------------------------------

LRM = "‎"

# The blue badge used by the guide-style channels (Shasha, Shahid). It marks
# the programme as a LIVE BROADCAST — the standard EPG meaning — so it stays
# visible when browsing ahead, exactly like update_alwan_epg.py does.
LIVE_BADGE = "• Live \U0001F535"  # "• Live 🔵"

# Same badge in other colours, so each guide can be told apart at a glance
# in a merged listing: green for Thmanyah, purple for Alkass and STARZPLAY.
LIVE_BADGE_GREEN = "• Live \U0001F7E2"   # "• Live 🟢"
LIVE_BADGE_PURPLE = "• Live \U0001F7E3"  # "• Live 🟣"


def ltr(value: str) -> str:
    """Wrap a Latin run so it keeps its own order inside RTL text."""
    return f"{LRM}{value}{LRM}"


def with_live_badge(title: str, badge: str = LIVE_BADGE) -> str:
    return f"{title} {ltr(badge)}"


def carries_live_badge(title: str) -> bool:
    """Whether a title has already been marked as a live broadcast.

    Any of the three colours counts. add_programme uses this to attach the
    Live category, so a guide that badges a title never has to remember to
    add the category too — the two can no longer drift apart.
    """
    return any(b in (title or "")
               for b in (LIVE_BADGE, LIVE_BADGE_GREEN, LIVE_BADGE_PURPLE, LIVE_SUFFIX))


# Marks a row as a countdown rather than a broadcast. Without it a guide
# full of "Bayern München - Stuttgart · بعد 7 س" reads, at a glance in a
# grid, as seven hours of Bayern München — the clock is what says the row
# is a wait, not a programme.
COUNTDOWN_MARK = "\u23f0"          # ⏰


# Words that name a date, a competition or a stage of one — never a club.
#
# Every guide that reads a fixture out of prose has to tell a team from a
# heading, and each had learned that in one language only. Shahid rejected
# "أغسطس" and published "August"; rejected "الجولة 2" and published
# "Round 2"; rejected "الدوري الفرنسي" and published "Premier League" —
# and the mirror image, rejecting "Monday" while publishing "الاثنين".
# Nine such pairs, each one a heading that reached the guide dressed as a
# fixture in whichever language the filter had not been taught.
#
# One vocabulary, both scripts, in one place, so a guide cannot be strict
# in Arabic and careless in English.
#
# Matched on word boundaries, never as substrings, and that matters in
# both directions: "ودية" sits inside "السعودية" and "cup" inside a dozen
# innocent words. \b works on Arabic letters here because they are word
# characters, so "ودية" cannot fire inside "السعودية".
# Split in two, because the two halves are worth different things.
#
# A date is furniture: "أغسطس" on a page is the day the page was written,
# and there is nothing to keep. A competition is not — "الدوري الألماني،
# الجولة 2" says which league and which matchday, which is exactly what a
# viewer opening a programme wants to read. Telling a club from a heading
# is one job; throwing the heading away afterwards is a different and
# worse decision, and this repository was making it.
DATE_WORD = re.compile(
    # months
    r"\b(?:january|february|march|april|may|june|july|august|september"
    r"|october|november|december)\b"
    r"|\b(?:jan|feb|mar|apr|jun|jul|aug|sept?|oct|nov|dec)\b"
    r"|\b(?:يناير|فبراير|مارس|[أا]بريل|مايو|يونيو|يوليو|[أا]غسطس|سبتمبر"
    r"|[أا]كتوبر|نوفمبر|ديسمبر|كانون|شباط|[آأا]ذار|نيسان|[أا]يار|حزيران"
    r"|تموز|[آأا]ب|[أا]يلول|تشرين)\b"
    # weekdays
    r"|\b(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)\b"
    r"|\b(?:mon|tue|tues|wed|thu|thur|thurs|fri|sat|sun)\b"
    r"|\b(?:الاثنين|الإثنين|الثلاثاء|الأربعاء|الاربعاء|الخميس|الجمعة"
    r"|السبت|الأحد|الاحد|اليوم|غدا|غد[اً]?|[أا]مس)\b"
    , re.I,
)

COMPETITION_NAME = re.compile(
    r"\b(?:league|cup|supercup|trophy|championship|friendly|qualifier"
    r"|qualifiers|playoff|playoffs|matchday|matchweek|gameweek|round"
    r"|week|leg|group|stage|final|finals|semi|quarter)\b"
    r"|\b(?:semi|quarter)[\s-]?finals?\b"
    r"|\b(?:super\s+cup|play[\s-]?off)\b"
    # Competition names in their own language, which is how a source
    # prints them whatever language the rest of the page is in.
    r"|\b(?:coppa|copa|supercoppa|supercopa|liga|laliga|serie|bundesliga"
    r"|ligue|eredivisie|primeira|dfb|dfl|efl|uefa|fifa|caf|afc|concacaf"
    r"|pokal|taca|superliga)\b"
    r"|\b(?:الدوري|الجولة|الأسبوع|الاسبوع|بطولة|البطولة|كأس|الكأس|السوبر"
    r"|النهائي|نهائي|المجموعة|مجموعة|ذهاب|[إا]ياب|ودية|تصفيات|تمهيدي"
    r"|الترتيب|الممتاز)\b",
    re.I,
)


# One club, written in two scripts.
#
# A guide reading several sources gets the same match twice, once in each
# script, and printed them both into one slot:
#
#     Union Berlin - Eintracht Frankfurt
#     + أونيون برلين - أينتراخت فرانكفورت
#
# A table of club names in both scripts would answer this, and would have
# to grow to every club in the world and be kept there. It is the wrong
# unit of work. The alphabet is the right one: Arabic sports writing
# transliterates a foreign club sound by sound, and there are 28 letters.
# Reduce both spellings to the same skeleton and the comparison holds for
# any club, including ones nobody has heard of yet.
ARABIC_LETTER = re.compile(r"[\u0600-\u06ff]")

# Arabic letter to the Latin sound it stands for. Emphatic pairs collapse
# (ص/س, ض/د, ط/ت, ظ/ز) — no European name distinguishes them — and ع, which
# has no Latin sound at all, disappears.
ARABIC_SOUND = {
    "ب": "b", "ت": "t", "ث": "t", "ج": "g", "ح": "h", "خ": "k", "د": "d",
    # ج stands for both sounds a source may write, and Latin "j" is levelled
    # to a vowel below (Juventus is يوفنتوس). Reading it as "g" is what lets
    # "Leipzig" meet "لايبزيج"; as "j" the Arabic ended in a vowel and the
    # Latin in a consonant, and they never met.
    "ذ": "z", "ر": "r", "ز": "z", "س": "s", "ش": "s", "ص": "s", "ض": "d",
    "ط": "t", "ظ": "z", "ع": "", "غ": "g", "ف": "f", "ق": "k", "ك": "k",
    "ل": "l", "م": "m", "ن": "n", "ه": "h", "ة": "h", "و": "w", "ي": "y",
    "ى": "y", "ا": "a", "أ": "a", "إ": "a", "آ": "a", "ء": "", "ؤ": "w",
    "ئ": "y", "پ": "b", "چ": "s", "ڤ": "f", "گ": "g", "ژ": "j",
}

# Latin spellings of one sound, longest first so "sch" is read before "ch".
_SOUND_DIGRAPHS = (("tsch", "s"), ("sch", "s"), ("ch", "s"), ("sh", "s"),
                   ("ph", "f"), ("th", "t"), ("ck", "k"), ("kh", "k"),
                   ("gh", "g"), ("ts", "s"), ("zz", "s"))
_SOUND_SINGLES = (("c", "k"), ("q", "k"), ("x", "ks"), ("v", "f"),
                  ("z", "s"), ("p", "b"), ("j", "y"))

# Corporate furniture that one source prints and another does not. It sits
# at either end depending on the club — "FC Köln" but "Hamburger SV" — and
# stripping it only from the front left "Hamburger SV" as "hambargarsf"
# against "هامبورج"'s "hambarg", which scored 0.78 and stayed two clubs.
_CLUB_AFFIX = (r"rb|ac|as|ss|ssc|sc|fc|cf|afc|cd|ca|us|vfb|vfl|tsg|fsv|sv"
               r"|fk|sk|bk|if|ff|bsc|tsv|spvgg|kv|rc|ogc|psg")
_CLUB_PREFIX = re.compile(rf"^(?:{_CLUB_AFFIX})\b", re.I)
_CLUB_SUFFIX = re.compile(rf"\b(?:{_CLUB_AFFIX})$", re.I)

# The definite article, stripped from the RAW text on purpose: "الهلال"
# carries it, "إلفيرسبيرج" begins with a hamza and does not. Folding first
# turns إ into ا and destroys the difference, which cost Elversberg its
# match against its own Arabic spelling.
_CLUB_ARTICLE = re.compile(r"^(?:al|el)[\s-]+|^ال(?=.)", re.I)


def club_skeleton(value: str) -> str:
    """A club name reduced to the sounds both scripts agree on."""
    value = (value or "").strip()
    value = _CLUB_SUFFIX.sub("", _CLUB_PREFIX.sub("", value).strip()).strip()
    value = _CLUB_ARTICLE.sub("", value).strip()
    value = unicodedata.normalize("NFKD", value)
    value = "".join(c for c in value if not unicodedata.combining(c)).lower()
    if ARABIC_LETTER.search(value):
        value = "".join(ARABIC_SOUND.get(ch, ch if ch.isascii() else "")
                        for ch in value)
    for old, new in _SOUND_DIGRAPHS:
        value = value.replace(old, new)
    for old, new in _SOUND_SINGLES:
        value = value.replace(old, new)
    value = re.sub(r"[^a-z]", "", value)
    # Arabic writes long vowels only, so every vowel becomes one symbol
    # rather than vanishing. Deleting them made "الهلال" and "الأهلي" the
    # same string, and "Mainz" the same as "Monza".
    value = re.sub(r"[aeiouwy]+", "a", value)
    return re.sub(r"(.)\1+", r"\1", value)


# Below this, a skeleton is too small to judge on resemblance alone: at
# five letters "Torino" and "Toronto" score 0.92. Short names still match,
# but only on an exact skeleton.
CLUB_SKELETON_FLOOR = 7
# Measured, not chosen. Over 25 real cross-script pairs and 35 pairs of
# genuinely different clubs written one in each script, every threshold
# from 0.90 down to 0.84 merged none of the 35; 0.85 is the loosest that
# still catches "Hamburger SV" against "هامبورج", which scored 0.875 and
# stayed two clubs while the guide printed the match twice.
CLUB_SIMILARITY = 0.85


def same_club(first: str, second: str) -> bool:
    """Whether two spellings, one Arabic and one Latin, name one club.

    Cross-script only, deliberately. Within one script the guides already
    compare names strictly, and measured against real pairs a fuzzy match
    inside one script is unsafe at every threshold — "Mainz"/"Monza",
    "Al Nassr"/"Al Nasar" and "الهلال"/"الأهلي" all score at or above
    anything that still catches real duplicates. Across scripts the same
    measurement is clean: of 28 pairs of genuinely different clubs written
    one in each script, none matched.

    Losing a fixture is worse than showing one twice, so this errs at the
    strict end and misses some real pairs rather than risking a wrong one.
    """
    if bool(ARABIC_LETTER.search(first)) == bool(ARABIC_LETTER.search(second)):
        return False
    a, b = club_skeleton(first), club_skeleton(second)
    if not a or not b:
        return False
    if a == b:
        return True
    # THE TRAILING VOWEL, which is a spelling difference and not a
    # different club.
    #
    # Arabic writes long vowels only, so a name that ends in a vowel
    # loses it: تولوز reduces to "talas" where Toulouse gives "talasa",
    # and ليل to "lal" where Lille gives "lala". One letter, at the end,
    # every time — and both are under the seven at which resemblance is
    # allowed to decide anything, so both were refused and Alwan's own
    # listings could not be matched to the board's.
    #
    # This is structural rather than a ratio, which is why it is allowed
    # where a ratio is not: it says the two skeletons are the same word
    # with a final vowel written or not written. Measured before it was
    # written, over 45 pairs of genuinely DIFFERENT clubs, one in each
    # script — الهلال/Al Ahly, تولوز/Toulon, ليل/Lens, موناكو/Monza,
    # فيرونا/Venezia, الوحدة/Al Wehdat and forty more — it merges NONE of
    # them, while catching Toulouse and Lille outright.
    #
    # FIVE letters must survive the trim, and five is not a taste — it is
    # what the corpus allows. Run against the 34 pairs of genuinely
    # different clubs this repository already keeps:
    #
    #     floor 3   MERGES Mainz/مونزا and Monza/ماينتس   catches تولوز, ليل
    #     floor 4   MERGES Mainz/مونزا and Monza/ماينتس   catches تولوز
    #     floor 5   merges none                            catches تولوز
    #     floor 6   merges none                            catches nothing
    #
    # Mainz and Monza reduce to "mans" and "mansa", which is the whole
    # trap this project has fought since the beginning, and a floor of
    # four walks straight into it. Five refuses it and still recovers
    # Toulouse. Lille stays refused at three letters, and that is the
    # right answer rather than a shortfall: at three letters this rule
    # cannot tell a spelling from a different club, and Mainz proves it.
    bare_a, bare_b = a.rstrip("a"), b.rstrip("a")
    if bare_a == bare_b and len(bare_a) >= 5:
        return True
    if len(a) < CLUB_SKELETON_FLOOR or len(b) < CLUB_SKELETON_FLOOR:
        return False
    return SequenceMatcher(None, a, b).ratio() >= CLUB_SIMILARITY


# A channel that is another channel again, in a different picture. Sky
# Sports Ultra HDR carries whatever Main Event or F1 is carrying at that
# moment — it is a simulcast, not a second place to watch — so a row
# reading "Sky Sports F1 · Sky Sports Ultra HDR" spends half its width
# saying one thing twice, on a board where only two or three channels fit
# beside the event at all. Asked for by name.
#
# Held as a pattern rather than a name because the same feed is written
# "Sky Sports Ultra HDR", "Sky Ultra HDR" and "Sky Sports+ Ultra HDR"
# across the pages this repository reads.
A_SIMULCAST = re.compile(r"ultra\s*hdr|\buhd\b", re.I)


def drop_simulcasts(channels):
    """The channels worth a row, with the same feed's HDR twin removed.

    Only ever when something else survives. A simulcast is a duplicate of
    a channel a viewer already has, and dropping the LAST name on a row
    would turn a duplicate into an unanswered "where do I watch this" —
    which is the one thing every board here refuses to do. So if Ultra HDR
    is all a row has, it stays and the viewer is told something true.
    """
    kept = [name for name in channels if not A_SIMULCAST.search(name or "")]
    return kept or list(channels)


def same_fixture(first: str, second: str) -> bool:
    """Whether two "A - B" titles name one match across the two scripts.

    Both sides must match. One side agreeing is a coincidence; two sides
    agreeing, at the same kickoff minute on the same channel, is the same
    match written twice.
    """
    left = [x.strip() for x in (first or "").split(" - ")]
    right = [x.strip() for x in (second or "").split(" - ")]
    if len(left) != 2 or len(right) != 2 or not all(left) or not all(right):
        return False
    return same_club(left[0], right[0]) and same_club(left[1], right[1])


def merge_transliterations(titles):
    """Collapse one slot's titles so a match appears once, not once a script.

    Order is preserved and the first spelling of each match wins, so the
    guide keeps whichever the higher-priority source supplied rather than
    whichever sorts first.
    """
    kept: list[str] = []
    for title in titles:
        if not any(same_fixture(title, other) for other in kept):
            kept.append(title)
    return kept


def fold_name(value: str) -> str:
    """A club name with its accents and Arabic diacritics folded away.

    Sources spell the same club differently and a guide that compares
    names literally then shows one match twice:

        Elversberg - Bayer Leverkusen + FC Koln - Hoffenheim
        + Köln - Hoffenheim + Mainz 05 - Paderborn …

    "FC Koln" and "Köln" are one club; so are "Bayern München" and
    "Bayern Munchen". Folding the accent (and ß, ø, æ, đ, which decomposing
    alone does not touch) makes those spellings one string, so dedupe can
    do its job.

    On Arabic the same fold removes the harakat a source may or may not
    print and levels the alef and ya variants — أ إ آ to ا, ى to ي, ة to ه
    — which is the same class of difference in that script.
    """
    value = unicodedata.normalize("NFKD", value or "")
    value = "".join(ch for ch in value if not unicodedata.combining(ch))
    for old, new in (("ß", "ss"), ("ø", "o"), ("æ", "ae"), ("œ", "oe"),
                     ("đ", "d"), ("ł", "l"), ("ð", "d"), ("þ", "th"),
                     ("ى", "ي"), ("ة", "ه")):
        value = value.replace(old, new).replace(old.upper(), new)
    return value


CHANNEL_NAME = re.compile(
    # Broadcaster and channel brands, in both scripts. A club never carries
    # one of these words, and a channel almost always does.
    r"\b(?:bein|be\s?in|ssc|ssc\s*sports?|shahid|starzplay|tod|tabii"
    r"|thmanyah|alkass|al\s*kass|dubai\s*sports?|abu\s*dhabi\s*sports?"
    r"|ad\s*sports?|dazn|espn|sky\s*sports?|bt\s*sports?|tnt\s*sports?"
    r"|canal\+?|movistar|amazon\s*prime|prime\s*video|dsports?"
    r"|supersport|sporttv|sport\s*tv|eleven\s*sports?|viaplay|nova\s*sports?"
    r"|arena\s*sport|digi\s*sport|match\s*tv|setanta|astro|sonyliv"
    r"|fox\s*sports?|cbs\s*sports?|nbc\s*sports?|usa\s*network|peacock"
    r"|paramount\+?|apple\s*tv|netflix|youtube|twitch|rmc\s*sport"
    r"|s\s*sport|idman|varzish|ontime|on\s*time|onsport|on\s*sport"
    # A trailing number is part of the channel, not the end of the name:
    # "Sport TV1" reached a guide as a club because the word boundary
    # after "tv" fell inside "tv1" and the whole brand stopped matching.
    r"|jrtv|roya|tivibu|trt\s*spor|smart\s*spor)\s*\d*\b"
    # MBC's own family: any MBC-something is a channel, never a club, and
    # that is the whole point — "MBC Action" reached a guide dressed as
    # Eintracht Frankfurt's opponent because only "MBC Sport" was known.
    r"|\bmbc(?:\s*\w+)?\b"
    # The generic words a channel name is built from. "sports" alone is not
    # enough (Sporting, Sport Boys), so these need a qualifier or a number.
    r"|\b(?:channel|kanal|قناة|قنوات)\b"
    # A picture-quality suffix is weak evidence on its own: "Football HD"
    # is a channel and "Ulsan HD FC" is a Korean football club. Matching HD
    # anywhere refused that club as a team name, which costs a fixture —
    # the expensive direction. So the suffix only counts behind a word that
    # is itself broadcast vocabulary, and only at the end of the name.
    r"|\b(?:sports?|football|channel|tv|movies?|news|cinema|drama|max|extra)"
    r"\s*\w*\s*(?:hd|sd|4k|uhd)\s*\d*\s*$"
    r"|\b(?:بي\s*[إا]ن|بين\s*سبورت|[أا]بو\s*ظبي\s*الرياضية"
    r"|دبي\s*الرياضية|الكأس|ثمانية|شاهد|ستارزبلاي|تود|تابي"
    r"|[أا]ون\s*تايم|[أا]ون\s*سبورت|الرياضية)\b",
    re.I,
)


def is_channel_name(value: str) -> bool:
    """Whether this text names a channel or a broadcaster rather than a club.

    Every guide in this repository reads fixtures out of prose, and every
    source prints the carrying channel on the same lines as the two teams.
    A parser that takes "the last two plausible names" therefore reaches
    for the channel the moment a page lists one more channel than usual —
    which is how "Eintracht Frankfurt - MBC Action" was published as a
    fixture, MBC Action being a television channel and not a football club.

    The name is the gate, in one place, so no guide can be strict about the
    broadcaster it belongs to and careless about everybody else's.
    """
    return bool(CHANNEL_NAME.search(value or ""))


def is_not_a_team(value: str) -> bool:
    """Whether this text names something other than a club.

    Three kinds of text turn up where a team name belongs, and each one
    reached a published guide at some point: a date ("August", "الجولة 2"
    is not a date but arrives the same way), a competition, and a channel.
    """
    return bool(DATE_WORD.search(value or "")
                or COMPETITION_NAME.search(value or "")
                or CHANNEL_NAME.search(value or ""))


def arabic_count(number: int, one: str, two: str, few: str, many: str) -> str:
    """A number with its unit, in the form Arabic actually uses.

    Arabic does not simply put a numeral in front of a noun. One and two
    are the word alone, three to ten take the plural, and eleven upward
    take the singular again:

        1  ساعة        2  ساعتين      3  3 ساعات     19  19 ساعة
        1  دقيقة       2  دقيقتين     5  5 دقائق     30  30 دقيقة

    Written the wrong way it reads as a machine talking. Written this way
    a viewer reads it without stopping, which is the whole point of a
    countdown they glance at.
    """
    if number == 1:
        return one
    if number == 2:
        return two
    if 3 <= number <= 10:
        return f"{number} {few}"
    return f"{number} {many}"


def countdown_label(minutes) -> str:
    """Arabic 'time remaining', spelled so it can only be read one way.

    This used to abbreviate: "19 س و30 د". On a television, in a line that
    also carries Latin club names, the single letters drift away from
    their numbers and a viewer cannot tell whether that says nineteen
    minutes, thirty minutes, or thirty hours and nineteen minutes. It was
    reported as exactly those three readings.

    So the units are written out. "19 ساعة و30 دقيقة" cannot be read three
    ways however the line is laid out, because each number carries its own
    word rather than a letter that can float off.
    """
    minutes = max(int(minutes), 0)
    if minutes == 0:
        # The last block of a countdown ends at kickoff, so this is the
        # width of one rounding — "0 د" would read as though the match had
        # already started.
        return "أقل من دقيقة"

    hours, mins = divmod(minutes, 60)
    days, hours = divmod(hours, 24)

    def days_word(n):
        return arabic_count(n, "يوم", "يومين", "أيام", "يوم")

    def hours_word(n):
        return arabic_count(n, "ساعة", "ساعتين", "ساعات", "ساعة")

    def mins_word(n):
        return arabic_count(n, "دقيقة", "دقيقتين", "دقائق", "دقيقة")

    if days:
        return (f"{days_word(days)} و{hours_word(hours)}" if hours
                else days_word(days))
    if hours and mins:
        return f"{hours_word(hours)} و{mins_word(mins)}"
    if hours:
        return hours_word(hours)
    return mins_word(mins)


# A match already under way is still worth watching, and the moment it is
# on is exactly the moment a viewer wants to know where. So the row does
# not vanish at kickoff — it turns round and counts up.
#
# Deliberately "بدأت قبل ١٥ دقيقة" and not "+15": nobody here knows the
# referee's clock. Stoppage time is not published, half time is not
# announced, and a guide that printed "+50" through the interval would be
# stating something it cannot know. How long ago it kicked off is always
# true and tells a viewer the same thing — how much they missed.
def elapsed_title(what: str, minutes) -> str:
    minutes = max(int(minutes), 0)
    if minutes < 1:
        return in_reading_order(f"{what} {isolate('·')} بدأت الآن", names=what)
    return in_reading_order(
        f"{what} {isolate('·')} بدأت قبل {countdown_label(minutes)}",
        names=what)


# How long a football broadcast occupies the strip once it starts.
#
# Ninety minutes is playing time, not clock time. With the interval and
# stoppage a match kicking off at 19:00 is still on air near 20:50, so a
# row cleared at ninety would disappear while people were still watching.
MATCH_ON_AIR = timedelta(minutes=115)


# HOW LONG EACH SPORT IS ACTUALLY ON THE AIR.
#
# Every board used the football figure for everything, so a five-hour
# fight card wore انتهى ninety minutes into its main event, a grand prix
# weekend session went dark while the cars were still running, and an
# NFL game read "finished" at half time. The indicators were not wrong
# about the clock; they were wrong about the sport.
#
# One number per sport, deliberately generous — a row that says مباشر a
# few minutes past the finish is right far more often than a row that
# says انتهى while the event is on.
ON_AIR_BY_SPORT = {
    "Football": MATCH_ON_AIR,
    "Futsal": timedelta(hours=2),
    "Handball": timedelta(hours=2),
    "Volleyball": timedelta(hours=3),
    "Beach Volleyball": timedelta(hours=2),
    "Basketball": timedelta(hours=3),
    "FIBA": timedelta(hours=3),
    "NBA": timedelta(hours=3),
    "WNBA": timedelta(hours=3),
    "NFL": timedelta(hours=4),
    "MLB": timedelta(hours=4),
    "Rugby": timedelta(hours=3),
    "Tennis": timedelta(hours=4),
    "Padel": timedelta(hours=3),
    "Snooker": timedelta(hours=4),
    "Darts": timedelta(hours=4),
    "Golf": timedelta(hours=6),
    "Cycling": timedelta(hours=6),
    "Athletics": timedelta(hours=4),
    "Swimming": timedelta(hours=3),
    "Triathlon": timedelta(hours=4),
    "Olympics": timedelta(hours=4),
    "Asian Games": timedelta(hours=4),
    "Commonwealth Games": timedelta(hours=4),
    "Pan American Games": timedelta(hours=4),
    "European Games": timedelta(hours=4),
    "African Games": timedelta(hours=4),
    "F1": timedelta(hours=3),

    "MotoGP": timedelta(hours=3),
    "WRC": timedelta(hours=4),
    "Boxing": timedelta(hours=5),
    "MMA": timedelta(hours=5),
    # RWS runs 19:10 to about 22:00 in Bangkok.
    "Muay Thai": timedelta(hours=3),
    # A wrestling row is either a pro card, which runs three hours and
    # some, or a championship DAY from the federation's calendar, whose
    # sessions run from the morning qualification to the evening finals.
    # Five hours covers the card without ever calling a finished one live
    # all evening, and the eight-hour ceiling above still caps the day.
    "Wrestling": timedelta(hours=5),
}
# Nothing is called "on now" for longer than this, whatever a source says.
ON_AIR_CEILING = timedelta(hours=8)
ON_AIR_FLOOR = timedelta(minutes=30)


# A row naming two opponents — "Puerto Rico W vs Canada W", "Marquez vs
# Fonseca" — is ONE match. A match ends when the match ends; it can never
# stay on the air for the broadcaster's whole window. Session rows ("US
# Open: Men's Semifinals", a race day, a fight card) are the opposite:
# the listing covers the broadcast, so the source's own span is the truth.
A_MATCHUP = re.compile(
    r"\b(?:vs\.?|v)\b|\s[-–—]\s.*\b(?:vs\.?|v)\b", re.I)

# The games where one "sport" covers a fortnight of everything.
MULTI_SPORT_GAMES = frozenset({
    "Olympics", "Asian Games", "Commonwealth Games",
    "Pan American Games", "European Games", "African Games",
})

# A DISCIPLINE NAMED IN THE TITLE BEATS THE GAMES IT BELONGS TO.
#
# "Qatar vs Jordan - Basketball Men - Asian Games Aichi-Nagoya 2026" was
# taking four hours on the air, because its sport is "Asian Games" and
# four hours is what a games SESSION runs — an afternoon of athletics,
# a morning of heats. This is not a session. It is one basketball game,
# it says so in its own title, and the table above already knows a
# basketball game is three. Measured on the published guide: the row was
# still wearing مباشر three and a quarter hours after tip-off, and the
# cut in the file sat at start + 4h, not +3h. Thirteen head-to-heads on
# channel two carried the extra hour, and the two women's football ones
# carried two.
#
# So a head-to-head at a games answers with the discipline its title
# names, and only a row that names no discipline the table knows falls
# back on the games' own figure — which is the right answer for the
# session rows this was written for.
#
# Longest name first, so "Beach Volleyball" is never read as volleyball.
_DISCIPLINE_IN_TITLE = [
    (sport, re.compile(r"\b" + re.escape(sport) + r"\b", re.I))
    for sport in sorted(ON_AIR_BY_SPORT, key=len, reverse=True)
    if sport not in MULTI_SPORT_GAMES
]


# TENNIS IS TWO LENGTHS UNDER ONE NAME. The four hours in the table is a
# man's Grand Slam singles match, best of five sets, which really does
# run that long and sometimes longer. A woman's match and every doubles
# match are best of THREE, and are over inside two hours.
#
# Measured on the board: "2026 US Open Tennis: Women's Final" kicked off
# at 20:00 and was still wearing مباشر at 23:30 — three and a half hours
# into a two-set final that had finished well before. The row was
# obeying the table; the table was answering for the wrong match.
#
# Two and a half hours rather than two, because the figure is allowed to
# run past the finish a little — a row that says انتهى while a match is
# on is the worse mistake — and a three-setter with a tie-break in it
# reaches two hours on its own.
TENNIS_BEST_OF_THREE = timedelta(hours=2, minutes=30)
A_BEST_OF_THREE = re.compile(
    r"\bwomen'?s?\b|\bwoman\b|\bladies\b|\bwta\b"
    r"|\bdoubles\b|\bmixed\b", re.I)


def discipline_named_by(event):
    """The on-air figure for the discipline this row names, if it names one."""
    said = f"{event.get('title') or ''} {event.get('competition') or ''}"
    for sport, word in _DISCIPLINE_IN_TITLE:
        if word.search(said):
            return ON_AIR_BY_SPORT[sport]
    return None


def _is_a_matchup(event) -> bool:
    title = event.get("title") or ""
    if event.get("home") and event.get("away"):
        return True
    return bool(A_MATCHUP.search(title))


def on_air_for(event) -> timedelta:
    """How long this one row counts as under way.

    A matchup always answers with its sport's real duration, even when a
    source hangs a day-long end time on it — a volleyball match is over
    inside three hours, whatever the grid says. At a multi-sport games,
    where the "sport" is the games itself, a matchup answers with the
    discipline its own title names — see discipline_named_by. Only a
    session row may borrow the source's own span (bounded by the
    ceiling); anything left answers with the sport's figure, then
    football's.
    """
    if not isinstance(event, dict):
        return MATCH_ON_AIR
    sports = ON_AIR_BY_SPORT.get(event.get("sport") or "", MATCH_ON_AIR)
    if event.get("sport") == "Tennis" and A_BEST_OF_THREE.search(
            f"{event.get('title') or ''} {event.get('competition') or ''}"):
        return TENNIS_BEST_OF_THREE
    if _is_a_matchup(event):
        if event.get("sport") in MULTI_SPORT_GAMES:
            named = discipline_named_by(event)
            if named is not None:
                return named
        return sports
    start, end = event.get("start"), event.get("end")
    if start is not None and end is not None:
        try:
            span = end - start
        except TypeError:
            span = None
        if span is not None and ON_AIR_FLOOR <= span <= ON_AIR_CEILING:
            return span
    return sports


def on_air_span(event, live_for=None) -> timedelta:
    """The length a caller means by "under way" for this one row.

    A caller may name the span outright, hand in a function of the event,
    or say nothing and take the sport's own figure. Every screen resolves
    it here so that a board, a page and a row title cannot disagree about
    when the same event stops being on the air.

    A BROADCASTER'S OWN LENGTH BEATS THE TABLE, and that is what
    "on_air_for" on the event means: not a source's end time, which is
    routinely a day-long placeholder and is why on_air_for() above
    ignores one on a matchup, but a duration the broadcaster PUBLISHED
    for this exact broadcast. Sport TV carries one on every row.

    The table is a guess by sport — 115 minutes for football, four hours
    for tennis — so مباشر stands for the guessed length whatever the
    fixture actually does. Asked for outright: "و زبط علامة Live لجميع
    القنوات بالحقيقة تكون نازلة على ال event او المباراة". A published
    length is the nearest thing to the truth a static guide can hold.

    Still bounded by the floor and the ceiling, because a published
    length can be wrong too — a thirty-second trailer is not a broadcast
    and an all-day slot is not one either.
    """
    stated = event.get("on_air_for") if isinstance(event, dict) else None
    if (isinstance(stated, timedelta)
            and ON_AIR_FLOOR <= stated <= ON_AIR_CEILING):
        return stated
    if callable(live_for):
        return live_for(event)
    return live_for if live_for is not None else on_air_for(event)


def status_of(event, now, live_for=None) -> str:
    """"upcoming", "live" or "over" — the ONE answer every screen uses.

    The picture board, the text page and the row title all asked this
    question separately and could answer it differently. They ask here
    now, so مباشر, التالي and انتهى cannot disagree across a channel.
    """
    start = event["start"]
    if now < start:
        return "upcoming"
    return "live" if now < start + on_air_span(event, live_for) else "over"


def still_on_air_at(events, moment, live_for=None) -> list:
    """The rows that began before this instant and have not come off yet.

    A viewer day ends at a fixed hour, and a match does not. A baseball
    game starting at 04:00 runs four hours, so at 07:00 — where the
    dashboard channels cut their day — it is still being played, and the
    new day, which knows only its own fixtures, opened by counting down
    to something else. The game was on the air and the channel had
    stopped saying so.

    So the day that begins is handed whatever is still running from the
    day that ended. It is not one of the new day's fixtures and is never
    counted as one; it is only still true.
    """
    return [event for event in events
            if event["start"] < moment
            < event["start"] + on_air_span(event, live_for)]


def add_day_in_blocks(tv, channel_id, opens, closes, events, describe, *,
                      icon=None, live_for=None) -> int:
    """Programme one day as the stretches over which its status holds still.

    THE LIVE MARK WAS FROZEN INTO A DAY-LONG ROW. The dashboard channels
    wrote one programme per viewer day — 07:00 to 07:00 — and put the
    status in its title: "🔴 مباشر · San Diego Padres - San Francisco
    Giants". That sentence is true while the game is on and false for the
    rest of the day, and nothing in the file said when it stopped being
    true. A player showing that row at 04:27 still said مباشر because the
    build had caught the game at 03:04.

    So the mark could only ever be as fresh as the last build, and when
    the scheduler drops a slot — which it does, for hours at a time — the
    channel sits there claiming a finished game is on the air. "ليش ال
    live indicator رجع يعلق" is exactly that: not a wrong mark, a mark
    with no expiry.

    A static file CAN say when a sentence stops being true; it only has
    to be cut where the sentence changes. That is what countdown_step
    below already does for the numbers, for the same reason and in nearly
    the same words — the player always shows the block covering now, so
    what it says stays correct without the file being fetched again. This
    brings it to the status: the cuts are the instants an event goes on
    the air and the instants one comes off it, each block titled for its
    OWN start. مباشر then appears and clears on the clock, whether or not
    a build has run since.

    on_air_span answers when a row comes off the air, so a baseball game
    and a football match are each cut at their own end rather than at a
    figure borrowed from the other.

    Consecutive blocks that come out saying the same thing are one block
    again: two kickoffs in the same minute are one cut, not two, and a
    match ending while another is still on does not change what the row
    says, so it does not earn a row of its own. A day with nothing on it
    comes out as the single programme it has always been.

    THE TITLE DECIDES THAT, NOT THE PAGE UNDER IT. Cutting wherever
    either changed put 34 of channel one's 82 rows next to a row saying
    exactly the same sentence — "🔴 مباشر · Rennes - Marseille" three
    times running, five minutes, three minutes, two minutes — because a
    kickoff elsewhere on the card had moved a mark on the page while the
    row itself stood still. A guide is scrolled by its rows, and that is
    the wall countdown_step was cut back to avoid.

    So the page rides with the row it belongs to, written for the moment
    that row begins. It is a snapshot, as it was when the whole day was
    one programme; the difference is that it is now retaken every time
    the row it sits under changes rather than once a day.
    """
    cuts = {opens}
    for event in events:
        span = on_air_span(event, live_for)
        start = event["start"]
        stop = start + span
        for moment in (start, stop):
            if opens < moment < closes:
                cuts.add(moment)

        # NEXT is also time-dependent. A block that starts three hours before
        # kickoff must not keep saying the original countdown until kickoff;
        # cut it at the shared countdown steps so the title on every dashboard
        # remains true even when the XML file is not downloaded again.
        if start > opens:
            countdown_from = start - COUNTDOWN_HORIZON
            if opens < countdown_from < closes:
                cuts.add(countdown_from)
            cursor = max(opens, countdown_from)
            while cursor < start:
                if opens < cursor < closes:
                    cuts.add(cursor)
                remaining = start - cursor
                step = countdown_step(remaining)
                following = min(cursor + step, start)
                if following <= cursor:
                    break
                cursor = following

    blocks: list[list] = []
    edges = sorted(cuts) + [closes]
    for at, until in zip(edges, edges[1:]):
        if until <= at:
            continue
        title, desc = describe(at)
        # WHICH ROWS ARE ON THE AIR AT THIS INSTANT, and not just what
        # the title says about the headline one.
        #
        # Merging on the title alone left the PAGE lying. The page is a
        # snapshot taken at the block's start, and the title names only
        # the headline fixture — so when a DIFFERENT match ended, the
        # title did not change, the blocks merged, and that match kept
        # its 🔴 on the page until the headline changed. Measured on the
        # published guide: 58 rows held a live mark after they had
        # finished, the worst for an hour and three quarters.
        #
        # "و زبط علامة Live لجميع القنوات بالحقيقة تكون نازلة على ال
        # event او المباراة" — so a block ends when ANY row goes on or
        # comes off the air, which is exactly when the page stops being
        # true. The cuts for those instants were already in the set
        # above; only the merge was throwing them away.
        on_air = frozenset(
            index for index, event in enumerate(events)
            if event["start"] <= at < event["start"] + on_air_span(
                event, live_for))
        if blocks and blocks[-1][2] == title and blocks[-1][4] == on_air:
            blocks[-1][1] = until
        else:
            blocks.append([at, until, title, desc, on_air])

    for at, until, title, desc, _on_air in blocks:
        add_programme(tv, channel_id, at, until, title, desc, icon=icon)
    return len(blocks)


# How often the "started N ago" row is rewritten while a match is on.
ELAPSED_STEP = timedelta(minutes=15)


def countdown_step(remaining: timedelta) -> timedelta:
    """How long the next countdown block should last.

    A countdown written into a static XMLTV file would go stale instantly,
    so instead the gap before a match is filled with consecutive blocks,
    each labelled with the time left at *its own* start. The player always
    shows the block covering "now", so the number stays correct without the
    file being re-downloaded.

    The length of a block IS the largest error in the number it shows: a
    thirty-minute block still says "بعد 30 دقيقة" in its final minute. So
    the step is the whole trade between an exact number and a readable
    guide, and rows are not cheap after all — chasing two-minute accuracy
    filled 93% of a guide with countdown, which is what a viewer sees when
    they scroll it.

    An hour out, nobody minds whether it says 55 or 60 minutes. So: an
    hour at a time, half an hour inside the last hour, and a quarter of an
    hour inside the last quarter — that last step only because "بعد 30
    دقيقة" one minute before kickoff is not a rounding, it is wrong in the
    direction that makes someone miss the start.

    Four or five blocks now cover what took twenty-five.

    The one rule that still holds absolutely: a block may never be longer
    than the time it is counting down, which is what the min() below is
    for.
    """
    if remaining <= timedelta(minutes=15):
        step = timedelta(minutes=15)
    elif remaining <= timedelta(hours=1):
        step = timedelta(minutes=30)
    else:
        step = timedelta(hours=1)

    # Both callers already clamp the block to kickoff, so this changes
    # nothing they do — but a function that answers "two minutes" when one
    # is left is stating something untrue, and the next caller may not
    # clamp. It never proposes a block longer than what remains.
    return min(step, remaining) if remaining > timedelta(0) else step


# How long before kickoff a countdown starts.
#
# A countdown has to be cut into blocks to stay accurate in a static file,
# and that is fine for the last stretch before a match. Run over an empty
# night it turns the channel into a wall: a guide with 17 matches in it was
# publishing 640 rows, 623 of them countdown blocks, because a five-day gap
# between two matches was filled hour by hour with "بعد 4 أيام و7 ساعات".
# Nobody reads a ticker four days out — scrolling the guide, every row said
# the same thing.
#
# Past this horizon the whole wait is one row instead, naming what is
# coming. The grid already prints when that row ends, in the viewer's own
# timezone, so the guide answers "what is next, and when" the way a
# television guide does, without a clock baked into a title that would be
# wrong everywhere but one country.
COUNTDOWN_HORIZON = timedelta(hours=3)


def waiting_title(what: str) -> str:
    """The title of the single row that covers a long wait."""
    return in_reading_order(
        f"{COUNTDOWN_MARK} المباراة القادمة {isolate('·')} {what}",
        names=what)


def close_channel_gaps(rows, window_start, window_end, title: str):
    """Give a channel something to show at every minute of its window.

    A player renders a hole as a blank row, and a viewer reads a blank row
    as a dead channel. Two of these were live in the published guides:
    Tivibu Spor, whose upstream feed had stopped supplying anything past
    yesterday evening, and Al Jadeed, whose source publishes 03:00 to 20:59
    and leaves six hours of every night unwritten.

    Neither is our data being wrong. Both are the guide having nothing to
    say and saying it by going blank instead of out loud.

    Takes and returns rows of {"start", "stop", "title"}, sorted, with the
    holes — and any lead-in or run-out inside the window — filled by a row
    carrying `title`. Existing rows are never moved, shortened or dropped:
    the filler only occupies time nothing else claims.
    """
    kept = sorted((r for r in rows if r["stop"] > r["start"]),
                  key=lambda r: r["start"])
    out: list[dict] = []
    cursor = window_start

    for row in kept:
        if row["start"] > cursor:
            out.append({"start": cursor, "stop": row["start"], "title": title,
                        "filler": True})
        out.append(row)
        cursor = max(cursor, row["stop"])

    if cursor < window_end:
        out.append({"start": cursor, "stop": window_end, "title": title,
                    "filler": True})
    return out


def fill_wait(gap_start, gap_stop, next_kickoff_after, title_at, emit,
              nothing_title: str) -> None:
    """Fill the space between broadcasts the way a guide should read.

    One shape, shared, because two guides had grown their own copy of it
    and both had the same fault. A gap is covered by:

      * one row for the long wait, up to COUNTDOWN_HORIZON before kickoff,
      * a countdown from there to kickoff, blocks shortening as it nears,
      * one row to the end of the gap when no match is announced at all.

    The caller supplies the pieces that differ between guides:
      next_kickoff_after(moment) -> the next kickoff at or after moment
      title_at(kickoff)          -> what to call the match(es) then
      emit(start, stop, title)   -> add one programme
      nothing_title              -> what to show when nothing is coming

    A gap runs from one match to the next, across dates if it must: the
    guide's times are absolute and the player draws its own days, so a wait
    cut at one zone's midnight read as a new row at an odd hour everywhere
    else.
    """
    cursor = gap_start
    while cursor < gap_stop:
        upcoming = next_kickoff_after(cursor)
        if upcoming is None:
            # Nothing announced. One row for the rest, not a row per hour
            # repeating that there is nothing.
            emit(cursor, gap_stop, nothing_title)
            return

        what = title_at(upcoming)

        # Still far out: one row for the whole wait.
        countdown_from = upcoming - COUNTDOWN_HORIZON
        if cursor < countdown_from:
            stop = min(countdown_from, gap_stop)
            if stop <= cursor:
                return
            emit(cursor, stop, waiting_title(what))
            cursor = stop
            continue

        remaining = upcoming - cursor
        stop = min(cursor + countdown_step(remaining), gap_stop, upcoming)
        if stop <= cursor:
            return
        emit(cursor, stop,
             countdown_title(what, remaining.total_seconds() // 60))
        cursor = stop


# Unicode bidirectional isolates. Everything between FSI and PDI is laid
# out on its own, so a Latin club name cannot reorder the Arabic around it
# and the Arabic cannot pull the club name apart.
#
# This is the fix for what a television actually showed:
#
#     ⏰ Fiorentina - Frosinone + Monza - Udinese + Sassuolo - Torino · بعد15 ساعة و
#
# One long line of Latin names with Arabic at the end, and the renderer
# decides where each run begins. The countdown drifted from its number,
# the separator wandered, and the line could not be read left to right or
# right to left. It is not a wording problem — it is a direction problem,
# and it needs direction marks, not different words.
FSI = "\u2068"      # first-strong isolate: open a run, let it pick its own way
LRI = "\u2066"      # left-to-right isolate: and lay this one out left to right
RLI = "\u2067"      # right-to-left isolate
PDI = "\u2069"      # pop directional isolate: close any of them
LRM = "\u200e"      # a left-to-right anchor, for renderers too old for FSI

# The letters that number the matches sharing one slot. A viewer scanning a
# row of three fixtures needs somewhere for the eye to land, and " + "
# between six club names gives it nothing — the photo of a real screen
# showed one unbroken line.
SLOT_LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"


def isolate(value: str) -> str:
    """Wrap a run so its direction is decided by itself, not its neighbours."""
    value = (value or "").strip()
    return f"{FSI}{value}{PDI}" if value else ""


def in_reading_order(line: str, names: str | None = None) -> str:
    """Force the whole line to run the way its match names read.

    Isolating each name fixed the names and broke their order. An isolate
    hides its contents from the line's own direction, so with every name
    isolated the first strong character left is the Arabic of "بعد" — the
    line becomes right-to-left, and A) B) C) come out on screen as

        C) Sassuolo - B) Monza - Udinese A) Fiorentina - Frosinone

    which is what a television showed. Each name was correct and the
    sequence was reversed.

    So the line is wrapped once more, in an isolate that states the
    direction outright: left-to-right when the matches are in Latin,
    right-to-left when they are in Arabic. The names keep their own order
    either way; only the order of the list follows the script it is
    written in.
    """
    line = (line or "").strip()
    if not line:
        return ""
    # Judged on `names` when given — the countdown tail is always Arabic,
    # so weighing the whole line would send "A - B · بعد ساعة" right to
    # left and reverse two Latin names for the sake of four Arabic words.
    bare = re.sub(r"[\u2066-\u2069\u200e\u200f]", "",
                  names if names is not None else line)
    latin = len(re.findall(r"[A-Za-z]", bare))
    arabic = len(ARABIC_LETTER.findall(bare))
    return f"{RLI if arabic > latin else LRI}{line}{PDI}"


def label_fixtures(titles) -> str:
    """One slot's matches, lettered and each isolated from the others.

        A) Fiorentina - Frosinone   B) Monza - Udinese   C) Sassuolo - Torino

    A single match is left unlettered — "A)" in front of one fixture is
    noise, and the letters exist only to separate several.
    """
    kept = [t.strip() for t in titles if t and t.strip()]
    if not kept:
        return ""
    if len(kept) == 1:
        return isolate(kept[0])
    return "  ".join(
        isolate(f"{SLOT_LETTERS[i % len(SLOT_LETTERS)]}) {t}")
        for i, t in enumerate(kept))


def countdown_title(what: str, minutes) -> str:
    """One countdown row, worded identically wherever it is used.

    Shahid and Shasha each built this string themselves and had drifted
    apart in their separators. Building it here means the two guides
    cannot disagree about how a wait is written.
    """
    # The Arabic tail is isolated from the names in front of it, so the
    # number and its unit stay together whatever the names are made of.
    return in_reading_order(
        f"{COUNTDOWN_MARK} {what} {isolate('·')} بعد {countdown_label(minutes)}",
        names=what)


def group_concurrent(events: list[dict], key="start") -> dict:
    """start-time -> [events]. Matches kicking off together must become ONE
    programme: a guide channel can only show one entry per time slot, so
    emitting them separately makes the player hide all but one."""
    slots: dict = {}
    for ev in events:
        slots.setdefault(ev[key], []).append(ev)
    return slots
