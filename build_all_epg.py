#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Build every guide in one run, merge them, and report what happened.

Why this exists — the scheduling problem it fixes
-------------------------------------------------

Every guide used to carry its own hourly cron, and the merge followed all
fourteen of them through workflow_run. That came to roughly 750 workflow
runs a day in one repository, and GitHub answered the way it does: it
started delaying and dropping this repository's scheduled events. The
symptom was measured on 28 August, not guessed at —

  tabii Spor, cron "37 * * * *", the runs it actually got:
    26 Aug 13:37, 16:03, 18:21, 21:08 | 27 Aug 01:01, 11:58, 22:32
    28 Aug 06:16, then nothing for seven and a half hours

  Alkass, cron "15 * * * *":
    27 Aug 09:42, 20:28 | 28 Aug 05:21, then nothing for eight

Two things are visible there. The gaps: eight to eleven hours on an
hourly schedule. And the minutes: of nine tabii runs, exactly one landed
on :37 — the rest were the same events delivered up to three quarters of
an hour late. That is throttling, and the lever on it is the number of
scheduled events the repository asks for.

So there is now one scheduled build instead of fifteen. It runs every
generator in sequence, merges, and pushes. A whole pass measured 5m29s
the day it went in.

The second effect matters as much as the first. A dropped per-guide cron
used to strand that one guide until its own cron came round again — tabii
sat eleven hours behind while every other guide was current. Every pass
here rebuilds everything, so any single successful run heals the whole
lot at once, no matter how many were missed before it.

Why it does not just run once and exit
--------------------------------------

Cutting the volume was not enough on its own. With the fifteen crons gone
and this one left, GitHub still dropped the 14:27, 14:47 and 15:07
events — three in a row, on a workflow asking for three events an hour
against the four hundred a day it had been asking for. Whatever the
scheduler is doing, correctness cannot be made to depend on it.

So a scheduled run does not build once. It builds, publishes, waits for
the next twenty-minute mark, and builds again — nine passes, not quite
three hours, from a single landed event. Whatever the scheduler does
after that, the guides keep being rebuilt every twenty minutes.

Two events an hour are asked for, which is two chances an hour of
starting a fresh ticker after a long silence, and the workflow cancels a
run in progress when a new one lands so they can never pile up. Forty-
eight scheduled events a day against the four hundred that were being
throttled.

Each pass publishes on its own, immediately. A run that is cancelled or
killed in its fifth pass has already pushed the first four; nothing waits
for the end, and a cancellation almost always lands during a sleep.

A run started by hand or by a code change builds once and stops — the
--once flag. There is nothing to bridge there.

What it does not do
-------------------

It does not stop on a failure. A generator that raises, times out or
writes nothing keeps its previously published file — write_xml_atomic in
epg_lib guarantees that — so one broken source costs one guide's
freshness and nothing else. The run stays green and publishes the rest;
the summary table says plainly which one failed and how far ahead each
guide still reaches.

The job goes red only if the merge failed on the last pass, because that
is the state the link is actually left in. A merge that failed at :07 and
succeeded at :27 is reported as a warning and not as a red run: the link
is fine, and a red one there would train the eye to ignore it.

Whether a guide has quietly aged out is health_check.py's question, on
its own schedule. This one's job is to keep the link fed.
"""

from __future__ import annotations

import json
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

import epg_lib
from datetime import datetime, timedelta, timezone

UTC = timezone.utc

# (label, script, published file)
#
# Order is the order they run in. It is not significant to the result —
# every generator writes its own file and reads no other — so it is kept
# in the order the guides were added, which makes a diff against the old
# per-guide workflows easy to read.
GENERATORS: list[tuple[str, str, str]] = [
    ("beIN SPORTS Qatar",   "bein_sports_qatar_epg.py",        "bein_sports_qatar_epg.xml"),
    ("beIN SPORTS Türkiye", "bein_sports_turkey_epg.py",       "bein_sports_turkey_epg.xml"),
    ("Jordan (Roya)",       "roya_jordan_epg.py",              "roya_jordan_epg.xml"),
    ("Jordan Sports",       "JORDAN_SPORTS_FINAL_VERIFIED.py", "jordan_sports_epg.xml"),
    ("ON Sport",            "update_onsport_epg.py",           "onsport_epg.xml"),
    ("Alwan Sports",        "update_alwan_epg.py",             "alwan_sports_epg.xml"),
    ("Alkass",              "alkass_epg.py",                   "alkass_epg.xml"),
    ("STARZPLAY",           "starzplay_epg.py",                "starzplay_epg.xml"),
    ("Fajer Sports",        "update_fajer_sports_epg.py",      "fajer_sports_epg.xml"),
    ("Shahid Sports",       "update_shahid_sports_epg.py",     "shahid_sports_epg.xml"),
    ("Shasha",              "update_shasha_epg.py",            "shasha_epg.xml"),
    ("tabii Spor",          "update_tabii_epg.py",             "tabii_spor_1_10_epg.xml"),
    ("Thmanyah",            "update_thmanyah_epg.py",          "thmanyah_epg.xml"),
    ("Hub Premier",         "starhub_epg.py",                  "starhub_epg.xml"),
    ("NOW Sports HK",       "now_hk_epg.py",                   "now_hk_epg.xml"),
]

# مباريات اليوم is deliberately NOT in the list above, and that is the fix
# to a fault rather than an omission. This build and the ten-minute one used
# to both write today_matches_epg.xml and its boards, and two writers for
# one file is a race even when each of them is correct on its own: this
# build regenerates the XML and the boards but stages only the XML (it has
# no encoder), so a pass that lands between the ten-minute build's board
# redraw and its push published new boards with no segments — or new XML
# on top of boards the ten-minute build was about to replace. What reached
# main was one commit carrying pieces of two runs, and the screen gate
# found the mismatch. Every generator here writes a file nothing else
# writes; مباريات اليوم has its own workflow, with its own encoder, that
# draws the boards and publishes each board together with the segment
# encoded from it. This build now rebuilds the guides around it and leaves
# it entirely to that workflow, which also runs the moment this one
# finishes (workflow_run), so the merge below still reads a fresh copy.

MERGE_SCRIPT = "merge_epg.py"
MERGED = "unified_mena_epg.xml"

# A rebuild that comes back with less than this share of what is already
# published has not had a quiet day; it has lost a source. The published
# file is put back and the run says so.
#
# Six of the thirteen generators already refuse this themselves, through
# write_xml_atomic's regression guard. Seven write their own XML and have no
# such guard, and three of those seven are not ours to change. Doing it here
# covers all thirteen without touching any of them.
#
# Half is deliberately far below ordinary variation. Across a week of runs
# no guide moved by more than a few per cent between consecutive builds,
# and the two real collapses on record — ON Sport losing FilGoal, and the
# Combined pipeline before it was retired — were far past it.
COLLAPSE_FLOOR = 0.5

# Pictures a guide's programmes point at. No generator here draws them any
# more — the ten-minute workflow owns boards and segments for every screen
# it publishes — but the rule the screen gate taught is kept anyway: a
# board and the video segment encoded from it are one thing in two files,
# and whoever publishes the first has to publish the second in the same
# commit or the television goes on showing the old picture. This build has
# no encoder and no ffmpeg, so even if a generator were to draw a board
# here, the pair could not leave this runner whole. The ten-minute
# workflow redraws the same boards from the same source and publishes
# board and segment together — so the boards are left to it, and anything
# on disk here is simply not staged.
BOARDS = "boards"


def staged_paths() -> list[str]:
    """What to hand `git add`: the guides, and nothing that has a partner.

    git add fails the whole command on a pathspec that matches nothing, so
    this stays a list of patterns that always match something — naming a
    directory that has not been written yet would stage no guide at all.
    """
    return ["*.xml"]

# ON Sport did not collapse to nothing when FilGoal died. It collapsed to
# placeholder: ten real events and sixty-two rows saying it did not know,
# which is a full file by any count of rows. So the share of rows that say
# nothing is checked too, against the same ceilings health_check enforces.
# A rebuild that crosses its guide's ceiling, when what is published is
# still under it, is the same failure wearing a different shape.
CEILINGS_FILE = "guide_ceilings.json"
STANDIN_TITLE = re.compile(
    r"لا توجد مباراة|لا يوجد|مباراة لم تُعلن|لم يُعلن البث"
    r"|No listing published|PPV — حسب المباراة|Tanıtım|24/7",
    re.I)

# Rows that fill the space between broadcasts rather than announcing one:
# a countdown, or the single row that covers a long wait.
#
# Counting them as programmes made the collapse guard measure the wrong
# thing. A guide with 17 matches published 640 rows because the gaps were
# filled hour by hour; when the filling was made sane the row count halved
# and the guard would have called that a collapse and restored the old
# file — for ever, since the published file never moves. Worse, it was
# blind in the direction that matters: a guide whose source had died could
# keep 600 countdown rows pointed at one stale fixture and sail past a
# floor set on rows.
#
# So the floor counts what a guide is actually for: how many broadcasts it
# knows about.
FILLER_TITLE = re.compile(r"\u23f0|·\s*بعد\s|المباراة القادمة")

# A generator that has not finished in this long is not going to. The
# whole set normally runs in a few minutes; this is the brake, not the
# budget.
PER_SCRIPT_TIMEOUT = timedelta(minutes=6)

# And a brake on the set, so a pass can never sit against the job's own
# timeout and be killed before it has merged and pushed anything at all.
# Whatever has not started by then is skipped and keeps its previous
# file; the merge and the push still happen.
TOTAL_BUDGET = timedelta(minutes=16)

# A scheduled run bridges the gap to the next one rather than building
# once — see the docstring. Nine passes twenty minutes apart, so one
# landed event covers not quite three hours on its own.
#
# The length is set by how long the scheduler has actually gone quiet.
# Before the consolidation the observed gaps ran two to eleven hours; the
# afternoon it went in, three events an hour were dropped in a row and
# then a fourth. Three hours covers the common case outright and turns
# the worst one from eleven hours dark into eight.
#
# It costs nothing when the scheduler is behaving: the workflow cancels a
# run in progress when a new event lands, so a ticker that is no longer
# needed is replaced rather than left to finish. Almost every such
# cancellation lands during a sleep, and a pass that is cut off has
# already published everything the passes before it built.
CYCLE = timedelta(minutes=20)
PASSES = 9


def run(script: str, budget_left: timedelta) -> tuple[str, float]:
    """Run one generator. Returns (outcome, seconds)."""
    limit = min(PER_SCRIPT_TIMEOUT, budget_left)
    started = time.monotonic()
    print(f"\n{'=' * 72}\n== {script}\n{'=' * 72}", flush=True)
    try:
        done = subprocess.run(
            [sys.executable, "-u", script],
            timeout=limit.total_seconds(),
        )
    except subprocess.TimeoutExpired:
        print(f"::warning::{script} passed {limit} and was stopped; its "
              f"previously published file is kept")
        return "timed out", time.monotonic() - started
    except Exception as exc:                       # pragma: no cover
        print(f"::warning::{script} could not be started: {exc}")
        return "not started", time.monotonic() - started
    seconds = time.monotonic() - started
    if done.returncode != 0:
        print(f"::warning::{script} exited {done.returncode}; its "
              f"previously published file is kept")
        return f"exit {done.returncode}", seconds
    return "ok", seconds


def stop_of(programme) -> datetime | None:
    """When a programme ends, in UTC, or None if it does not say."""
    value = programme.get("stop") or ""
    raw, offset = value[:14], value[-5:]
    if len(raw) != 14:
        return None
    try:
        stop = datetime.strptime(raw, "%Y%m%d%H%M%S")
    except ValueError:
        return None
    if len(offset) == 5 and offset[0] in "+-":
        sign = 1 if offset[0] == "+" else -1
        stop = stop.replace(tzinfo=timezone(sign * timedelta(
            hours=int(offset[1:3]), minutes=int(offset[3:5]))))
    else:
        stop = stop.replace(tzinfo=UTC)
    return stop.astimezone(UTC)


def count(root, own_only: bool = False) -> tuple[int, int, int]:
    """(programmes, rows that say the guide does not know, real broadcasts).

    One function, so a rebuild and the file it is compared against are
    always counted the same way.

    Only what has not finished yet is counted. Counting the whole file
    locked guides for good: once the guard kept a published file, the
    matches in it that had already aired went on counting against every
    later rebuild, the published file never moved again, so its count
    never fell — and a quiet day with no games froze Alwan, Shahid,
    Shasha, tabii and Thmanyah from 21 September, discarding the real
    matches their sources were still finding. Counting only what is still
    to come, a kept file's count falls as its matches air, and the guard
    lets go by itself.
    """
    now = datetime.now(UTC)
    per: dict[str, list] = {}
    for programme in root.findall("programme"):
        # own_only: the playlist-guide rows a file only carries along (Playlist.Guide. ids) are left out of the
        # count, so their size changing (25 Nov 2026: the coverage list came back, 12,110 channels down to the
        # 1,102 no other link guides) is never mistaken for the file's own guide collapsing
        if own_only and (programme.get("channel") or "").startswith("Playlist.Guide."):
            continue
        stop = stop_of(programme)
        if stop is not None and stop <= now:
            continue
        title = (programme.findtext("title") or "").strip()
        slot = per.setdefault(programme.get("channel"), [0, 0, set(), 0])
        slot[0] += 1
        if not STANDIN_TITLE.search(title):
            slot[2].add(title)
        if STANDIN_TITLE.search(title):
            slot[1] += 1
        elif not FILLER_TITLE.search(title):
            slot[3] += 1
    for slot in per.values():
        # A channel saying one single thing all day is saying nothing,
        # whatever that thing is.
        if slot[0] >= 4 and len(slot[2]) <= 1:
            slot[1] = slot[0]
            slot[3] = 0
    return (sum(v[0] for v in per.values()),
            sum(v[1] for v in per.values()),
            sum(v[3] for v in per.values()))


# files that carry the owner's playlist guide beside their own (alkass_epg.py: add_playlist_guide_to)
CARRIES_PLAYLIST_GUIDE = {"alkass_epg.xml"}


def measure(path: str) -> tuple[int, int, int]:
    """Count a file on disk."""
    if not os.path.exists(path):
        return 0, 0, 0
    try:
        return count(ET.parse(path).getroot(), path in CARRIES_PLAYLIST_GUIDE)
    except Exception:
        return 0, 0, 0


def committed(path: str) -> tuple[int, int, int]:
    """The same measurement, taken on what is already published."""
    done = subprocess.run(["git", "show", f"HEAD:{path}"],
                          capture_output=True, check=False)
    if done.returncode != 0 or not done.stdout:
        return 0, 0, 0
    try:
        return count(ET.fromstring(done.stdout), path in CARRIES_PLAYLIST_GUIDE)
    except Exception:
        return 0, 0, 0



# HARD SIZE CEILING (owner, 15 Dec 2026). GitHub rejects any file over 100 MB,
# and one rejected file stops the whole push, so every guide goes stale. It
# happened with alkass_epg.xml: alkass.net was unreachable, the generator kept
# its old file, and closing the gaps of the ~13,500 carried playlist channels
# grew it to 102 MB. So no file leaves this build over the ceiling, whatever
# wrote it: the carried Playlist.Guide.* rows that start furthest out go first
# (a now/next guide needs the soonest ones), then, only if that is not enough,
# any rows furthest out; channels left with no row are dropped.
SIZE_CEILING = 80_000_000


def fit_under_ceiling(root, label: str) -> int:
    """Trim root in place until it serialises under SIZE_CEILING. Returns rows dropped."""
    dropped = 0
    for _ in range(4):
        size = len(ET.tostring(root, encoding="utf-8"))
        if size <= SIZE_CEILING:
            break
        kids = list(root)
        progs = [c for c in kids if c.tag == "programme"]
        carried = [c for c in progs
                   if (c.get("channel") or "").startswith("Playlist.Guide.")]
        pool = carried if carried else progs
        if not pool:
            break
        sample = pool[:3000]
        avg = max(1.0, sum(len(ET.tostring(c, encoding="utf-8")) for c in sample)
                  / len(sample))
        need = min(len(pool), int((size - SIZE_CEILING) / avg) + 20000)
        far = sorted(pool, key=lambda c: c.get("start") or "", reverse=True)[:need]
        gone = {id(c) for c in far}
        root[:] = [c for c in kids if id(c) not in gone]
        dropped += len(gone)
    if dropped:
        alive = {c.get("channel") for c in root.findall("programme")}
        root[:] = [c for c in root if not (
            c.tag == "channel" and (c.get("id") or "").startswith("Playlist.Guide.")
            and c.get("id") not in alive)]
        print(f"::warning::{label}: over the {SIZE_CEILING // 1_000_000} MB ceiling — "
              f"dropped {dropped} far-off carried row(s) -> "
              f"{len(ET.tostring(root, encoding='utf-8')) // 1_000_000} MB")
    return dropped


def cap_file(label: str, path: str) -> None:
    """Final pass on a finished file: only parsed when it is near the limit."""
    try:
        if not os.path.exists(path) or os.path.getsize(path) <= SIZE_CEILING:
            return
        tree = ET.parse(path)
        if fit_under_ceiling(tree.getroot(), label):
            tmp = f"{path}.cap"
            tree.write(tmp, encoding="utf-8", xml_declaration=True)
            ET.parse(tmp)
            os.replace(tmp, path)
    except Exception as exc:
        print(f"::warning::{label}: size ceiling could not be applied ({exc})")


def close_gaps_in(label: str, path: str) -> str | None:
    """Give every channel in a freshly built file something to show.

    Seven of the thirteen generators write their own file instead of going
    through write_xml_atomic, so the gap-closing that lives there reaches
    barely half the guides. Rewriting those seven to use the shared writer
    would touch guides that are working, and the ones that work are the
    ones not to touch.

    So the guarantee is applied here instead, to the finished file, where
    it does not care which code wrote it. Every guide gets it, including
    any added later by someone who never opens epg_lib — and no working
    generator is altered to get it.

    Returns a note when it changed something, so the pass can say so.
    """
    if not os.path.exists(path):
        return None
    try:
        tree = ET.parse(path)
    except Exception as exc:
        print(f"::warning::{label}: {path} could not be re-read to close its "
              f"gaps ({exc}) — published as its generator wrote it")
        return None

    root = tree.getroot()
    try:
        filled = epg_lib.close_every_gap(root)
    except Exception as exc:
        print(f"::warning::{label}: could not close gaps ({exc}) — published "
              f"as its generator wrote it")
        return None
    # The owner's playlist names, for the same reason: write_xml_atomic
    # writes them, and the guides that write their own file never got
    # them — Thmanyah, Shasha's SD feeds, Jordan Sport and Alwan's
    # documentary showed nothing on Family4k (6 October 2026) while
    # playlist_aliases.json held every one of those names.
    try:
        named = epg_lib.add_playlist_names(root)
    except Exception as exc:
        print(f"::warning::{label}: could not add the playlist names ({exc})")
        named = 0
    trimmed = fit_under_ceiling(root, label)
    if not filled and not named and not trimmed:
        return None

    try:
        epg_lib.order_for_xmltv(root)
        tmp = f"{path}.gaps"
        ET.ElementTree(root).write(tmp, encoding="utf-8",
                                   xml_declaration=True)
        # Parse it back before it replaces anything: a guide that is merely
        # missing filler is far better than one that is malformed.
        ET.parse(tmp)
        os.replace(tmp, path)
    except Exception as exc:
        print(f"::warning::{label}: gap-filled file was not valid ({exc}) — "
              f"kept the generator's own file")
        return None
    return ", ".join(x for x in (filled and f"closed {filled} gap(s)",
                                 named and f"{named} playlist name(s)",
                                 trimmed and f"trimmed {trimmed} row(s) to fit") if x)


def keep_published_if_collapsed(label: str, path: str,
                                ceilings: dict) -> str | None:
    """Put the published file back if this rebuild is a collapse.

    Returns a note when it intervened, so the caller can say so in the
    table rather than leaving it to a log line.
    """
    was_rows, was_blank, was_real = committed(path)
    now_rows, now_blank, now_real = measure(path)
    if not was_rows or not now_rows:
        return None

    reason = None
    # Broadcasts, not rows — see FILLER_TITLE. Rows are the fallback for a
    # guide that has never had a real one to count.
    if was_real:
        if now_real < was_real * COLLAPSE_FLOOR:
            reason = (f"{now_real} matches against {was_real} already "
                      f"published — under half")
    elif now_rows < was_rows * COLLAPSE_FLOOR:
        reason = (f"{now_rows} programmes against {was_rows} already "
                  f"published — under half")
    else:
        ceiling = ceilings.get(path)
        if isinstance(ceiling, (int, float)):
            was_share = 100 * was_blank / was_rows
            now_share = 100 * now_blank / now_rows
            if now_share > ceiling >= was_share:
                reason = (f"{now_share:.0f}% of it says it does not know what "
                          f"is on, against {was_share:.0f}% published and a "
                          f"ceiling of {ceiling}%")

    if reason is None:
        return None

    restored = subprocess.run(["git", "checkout", "--", path],
                              check=False).returncode == 0
    print(f"::warning::{label}: {reason}. "
          f"{'Kept the published file' if restored else 'COULD NOT restore ' + path}"
          f" — a source has almost certainly stopped answering.")
    return "collapsed, kept published" if restored else "collapsed, NOT restored"


def describe(path: str, now: datetime) -> tuple[str, str, str]:
    """(channels, programmes, how far ahead) for a published file."""
    if not os.path.exists(path):
        return "—", "—", "missing"
    try:
        root = ET.parse(path).getroot()
    except Exception:
        return "—", "—", "unparsable"

    channels = len(root.findall("channel"))
    newest = None
    programmes = 0
    for programme in root.findall("programme"):
        programmes += 1
        stop = stop_of(programme)
        if stop is None:
            continue
        if newest is None or stop > newest:
            newest = stop

    if newest is None:
        ahead = "nothing"
    else:
        hours = (newest - now).total_seconds() / 3600
        ahead = f"{hours:+.1f} h" if abs(hours) < 48 else f"{hours / 24:+.1f} d"
    return str(channels), str(programmes), ahead


def summarise(rows: list[tuple[str, str, float, str, str, str]],
              merge_outcome: str) -> None:
    """Print the table, and put it on the run's summary page as well."""
    header = ("| Guide | Result | Time | Channels | Programmes | Reaches ahead |\n"
              "|---|---|---:|---:|---:|---:|\n")
    body = "".join(
        f"| {label} | {'✅' if outcome == 'ok' else '⚠️ ' + outcome} | "
        f"{seconds:.0f}s | {channels} | {programmes} | {ahead} |\n"
        for label, outcome, seconds, channels, programmes, ahead in rows)
    table = header + body

    print("\n" + table)
    print(f"merge: {merge_outcome}")

    path = os.environ.get("GITHUB_STEP_SUMMARY")
    if not path:
        return
    with open(path, "a", encoding="utf-8") as fh:
        fh.write("## Guides built this run\n\n")
        fh.write(table)
        fh.write(f"\n**Merged link:** {merge_outcome}\n")
        failed = [r[0] for r in rows if r[1] != "ok"]
        if failed:
            fh.write(f"\nKept the previous file for: {', '.join(failed)}\n")


def publish() -> bool:
    """Commit and push whatever this pass rewrote.

    Every pass publishes on its own rather than at the end of the run, so
    a run killed in its third pass has already delivered the first two.
    The retry loop is here because several workflows used to race for the
    same branch; only this one pushes guides now, but a merge landing at
    the same moment would still reject the push.
    """
    subprocess.run(["git", "add", "--"] + staged_paths(), check=False)
    staged = subprocess.run(["git", "diff", "--cached", "--quiet"],
                            check=False).returncode
    if staged == 0:
        print("nothing changed, nothing to push")
        return True

    # Whatever branch the run is on, which on a scheduled run is main.
    # Naming it rather than hard-coding main is what lets this be
    # exercised end to end from a branch without touching the real guide.
    branch = os.environ.get("GITHUB_REF_NAME") or "main"

    subprocess.run(["git", "commit", "-m", "Update every EPG"], check=False)

    # Rebasing generated files against a moving branch is the wrong shape
    # and it cost a whole night: a rebase stopped on a conflict in a guide,
    # left .git/rebase-merge behind, and every later attempt died on
    # "there is already a rebase-merge directory". The build kept producing
    # correct files and never published one of them.
    #
    # Nothing here needs merging. These XML files are written whole by the
    # pass that just ran, so on a rejection the answer is simply: take the
    # branch as it now stands, put our files back on top, commit that.
    built = {path: open(path, "rb").read()
             for _, _, path in GENERATORS + [("", "", MERGED)]
             if os.path.exists(path)}
    # The boards are deliberately absent here — see BOARDS above. They are
    # already published, by the pass that also encoded the screen from
    # them, and a reset --hard restores exactly that published pair.

    for attempt in range(1, 6):
        if subprocess.run(["git", "push", "origin", f"HEAD:{branch}"],
                          check=False).returncode == 0:
            print(f"pushed on attempt {attempt}")
            return True
        print(f"push rejected, rebuilding on top of {branch} "
              f"({attempt}/5)")

        # Leave no half-finished rebase behind, whoever started it.
        subprocess.run(["git", "rebase", "--abort"], check=False,
                       capture_output=True)
        subprocess.run(["git", "merge", "--abort"], check=False,
                       capture_output=True)
        subprocess.run(["git", "fetch", "origin", branch], check=False)
        subprocess.run(["git", "reset", "--hard", "FETCH_HEAD"], check=False)

        # Their code and everything else; our guides.
        for path, blob in built.items():
            with open(path, "wb") as handle:
                handle.write(blob)
        subprocess.run(["git", "add", "--"] + staged_paths(), check=False)
        if subprocess.run(["git", "diff", "--cached", "--quiet"],
                          check=False).returncode == 0:
            print("the branch already carries these guides")
            return True
        subprocess.run(["git", "commit", "-m", "Update every EPG"],
                       check=False)
        time.sleep(2 + attempt * 2)
    print("::error::could not push after five attempts")
    return False


def build_once() -> bool:
    """One pass: every generator, then the merge, then a push."""
    started = time.monotonic()
    print(f"Building every guide — {datetime.now(UTC):%Y-%m-%d %H:%M} UTC, "
          f"{len(GENERATORS)} generators")

    ceilings: dict = {}
    if os.path.exists(CEILINGS_FILE):
        try:
            ceilings = json.load(open(CEILINGS_FILE, encoding="utf-8"))
        except Exception as exc:
            print(f"::warning::{CEILINGS_FILE} unreadable ({exc}) — this pass "
                  f"can only catch a collapse by row count, not by content")

    rows: list[tuple[str, str, float, str, str, str]] = []
    for label, script, output in GENERATORS:
        spent = timedelta(seconds=time.monotonic() - started)
        left = TOTAL_BUDGET - spent
        if left <= timedelta(seconds=30):
            print(f"::warning::out of time before {script}; it keeps its "
                  f"previously published file and the merge goes ahead")
            outcome, seconds = "skipped, out of time", 0.0
        else:
            outcome, seconds = run(script, left)
            if outcome == "ok":
                collapsed = keep_published_if_collapsed(label, output, ceilings)
                if collapsed:
                    outcome = collapsed
                else:
                    # Only on a file this pass is actually publishing: a
                    # restored file is already whole and must not be touched.
                    note = close_gaps_in(label, output)
                    if note:
                        outcome = f"ok, {note}"
        rows.append((label, outcome, seconds, "", "", ""))

    # Every file is measured after the whole set has run, so the table
    # reads as one consistent snapshot rather than as thirteen taken
    # minutes apart.
    now = datetime.now(UTC)
    rows = [(label, outcome, seconds, *describe(output, now))
            for (label, outcome, seconds, *_), (_l, _s, output)
            in zip(rows, GENERATORS)]

    print(f"\n{'=' * 72}\n== {MERGE_SCRIPT}\n{'=' * 72}", flush=True)
    merged_ok = subprocess.run([sys.executable, "-u", MERGE_SCRIPT]).returncode == 0

    channels, programmes, ahead = describe(MERGED, datetime.now(UTC))
    merge_outcome = (f"{'✅' if merged_ok else '❌ FAILED'} — {channels} channels, "
                     f"{programmes} programmes, reaches {ahead}")
    summarise(rows, merge_outcome)

    took = timedelta(seconds=round(time.monotonic() - started))
    print(f"\nWhole build took {took}")

    if not merged_ok:
        print("::warning::the merge failed — the link the player reads was "
              "not rebuilt this pass")
        return False
    if ahead in ("missing", "unparsable", "nothing"):
        print(f"::warning::{MERGED} is {ahead} after a merge that reported "
              f"success")
        return False

    # last guard before anything is committed: no file may reach GitHub's limit
    for label, _script, output in GENERATORS:
        cap_file(label, output)
    cap_file("merged guide", MERGED)

    return publish()


def revive_screens() -> None:
    """Bring the screen chain back if it has died (tools/revive_workflows.sh
    says why). Every twenty minutes while this run is alive, so a chain
    GitHub broke mid-run is not left dead until the next cron lands."""
    if not os.environ.get("GH_TOKEN"):
        return
    try:
        subprocess.run(["bash", "tools/revive_workflows.sh", "update_today_matches.yml"],
                       timeout=60, check=False)
    except Exception as exc:  # noqa: BLE001 - a watchdog never breaks the build
        print(f"::warning::revive: {exc}", flush=True)


def main() -> int:
    once = "--once" in sys.argv
    passes = 1 if once else PASSES
    started = time.monotonic()
    ok = False

    for index in range(passes):
        print(f"\n########  pass {index + 1} of {passes}  "
              f"########", flush=True)
        ok = build_once()
        revive_screens()

        if index + 1 >= passes:
            break

        # Sleep to the next twenty-minute mark measured from the start of
        # the run, not from the end of the pass, so the marks stay put
        # however long a pass took. A pass that overran its slot goes
        # straight into the next one rather than sliding the whole run.
        due = (index + 1) * CYCLE.total_seconds()
        wait = due - (time.monotonic() - started)
        if wait > 0:
            print(f"\nnext pass in {timedelta(seconds=round(wait))} — "
                  f"the guides just published stand until then", flush=True)
            time.sleep(wait)

    # The colour of the run reports the state the link was left in, so a
    # pass that failed and a later one that fixed it is a warning, not a
    # red run. An earlier failure is already annotated where it happened.
    if not ok:
        print("::error::the last pass did not publish — the link may be "
              "behind its sources")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
