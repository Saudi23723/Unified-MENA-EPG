#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""One broken screen holds back one screen, not the whole publish.

THE FAULT THIS REPLACES
-----------------------
The publish workflow ran the screen gate and, on any failure at all,
stopped. That is the right instinct — a torn screen must not reach a
player — but it was applied to the wrong unit. On 2026-09-09 the
Turkish PPV channel's guide ran empty while its playlist still claimed
six segments, and five gates said so:

    SCREEN: 'dubai_turkish_ppv_ the playlist names one segment per board'
    SCREEN: 'dubai_turkish_ppv_ every real programme points at one of ...'
    ... three more, every one of them naming the same screen

The step exited 1, `Publish refreshed indicators` never ran, and all
THIRTEEN channels' boards froze on a fault that belonged to one of
them. Twice that evening. The reader's word for it was that the gates
"keep sending me emails and failures", and they were right: the gate
found a real break and then punished twelve innocent screens for it.

WHAT THIS DOES
--------------
A failing check is one of two kinds.

  ABOUT A SCREEN'S OWN FILES, and it names the screen. Its boards, its
  playlist and its guide do not agree. That screen is put back to what main
  already publishes — the reader keeps watching last hour's Turkish PPV
  rather than a torn one — and every other screen goes out on time, for as
  long as the fault lasts.

  ABOUT CODE, and it names none. That used to stop everything: on the first
  day of 2027 a check of the second board's order looked for a race that had
  left the calendar with the old year, and for 23.7 hours the matches, the
  news, the weather and the prayer times of every television stood still.
  gate_blame.py now says which screens stand on the code a check tests.
  Those are held back and the others go out. A check no screen stands on
  holds nothing back. One about what they all share holds them all.

AND NO CHECK OF CODE HOLDS A SCREEN FOR LONGER THAN THREE HOURS. The code
passed the very same check before it was pushed (tools/whole_build_gate.py
stands there and lets nothing by), so when it fails on a running channel it
is the day or the data that moved. After three hours yesterday's matches are
certainly wrong and the check is only perhaps right: the screens go out
again, and the fault stays reported until somebody mends it.

A SCREEN THAT DOES NOT PLAY IS A TORN SCREEN. tools/audit_dashboard_hls.py
plays every reel once and used to stop the pass at the first one that failed.
The first rehearsal of a day to come (tools/rehearsal.py) met a screen without
a page, and the other twenty stayed in with it. What it finds comes here now
(--torn), and that screen alone is put back.

PUT BACK MEANS ALL OF IT. Since September main carries neither the pictures
nor the segments (tools/segment_branch.py), and git, which neither shows nor
restores them, left this pass's pictures under last pass's playlist: the
screen that was held back did not fit together any more, the audit refused
it, and nothing at all was published. They are taken off the disk here and
brought back from the branch they live on.

Held back is not fixed. What fails, since when and whom it holds is written
to held_back.json and published with the screens; tools/screens_watch.py
reads it and turns its run red, which is an e-mail to the owner.
"""
from __future__ import annotations

import json
import os
import re
import subprocess
import sys
from datetime import datetime, timedelta, timezone

from publish_screens import SCREENS, belongs_to_screen

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)),
                                "tools"))
import segment_branch  # noqa: E402

HOLD_FOR = timedelta(hours=3)
NOTES = "held_back.json"

# "  SCREEN: 'dubai_turkish_ppv_ the playlist names ...' -> 6, expected 0"
# "  gate_turkeys_own_league_is_read could not run: no such file"
A_FAILURE = re.compile(
    r"^\s{2}(?:[A-Z][A-Z0-9_]*: (.*)|(gate_\w+ could not run: .*))$")
# What channel_gate_selftest writes behind a failure of code.
A_CONCERN = re.compile(r"\s*\[concerns: ([^\]]*)\]\s*$")
# The gate's own closing line, which is not a failure.
A_TALLY = re.compile(r"^\d+ gate\(s\) let something through:")


def failures_in(log: str) -> list[str]:
    """Every failing gate line, from the tally onwards."""
    out, counting = [], False
    for line in log.splitlines():
        if A_TALLY.match(line.strip()):
            counting = True
            continue
        if not counting:
            continue
        found = A_FAILURE.match(line)
        if found:
            out.append(found.group(1) or found.group(2))
    return out


def name_of(failure: str) -> str:
    """A failure without what it measured, so two passes call it the same."""
    said = A_CONCERN.sub("", failure)
    said = re.sub(r"^[A-Z][A-Z0-9_]*: ", "", said)
    said = said.partition(" -> ")[0]
    return said.partition(" could not run")[0].strip()


def concerned(failure: str) -> list[str] | None:
    """The screens a failure of code is about; None when it is about all."""
    said = A_CONCERN.search(failure)
    if said is None:
        return None
    if said.group(1) == "no screen":
        return []
    names = [name.strip() for name in said.group(1).split(",")]
    return names if all(name in SCREENS for name in names) else None


def screen_named_in(failure: str) -> str | None:
    """Which screen this failure is about, if it is about one at all.

    LONGEST PREFIX WINS. "turkish_ppv_" is a substring of
    "dubai_turkish_ppv_", so the shorter one would claim the Dubai
    screen's failures and hold back the wrong channel.
    """
    failure = A_CONCERN.sub("", failure)
    best = None
    for name, screen in SCREENS.items():
        prefix = screen[0]
        if prefix in failure:
            if best is None or len(prefix) > len(SCREENS[best][0]):
                best = name
    return best


def git(*args: str) -> subprocess.CompletedProcess:
    return subprocess.run(("git",) + args, capture_output=True, text=True)


def touched() -> list[tuple[str, str]]:
    """Every path this pass changed, as (status, path)."""
    out = []
    for line in git("status", "--porcelain").stdout.splitlines():
        if len(line) < 4:
            continue
        out.append((line[:2].strip(), line[3:].strip().strip('"')))
    return out


def hold_back(name: str) -> list[str]:
    """Put one screen's files back to what is already published."""
    screen = SCREENS[name]
    held = []
    for status, path in touched():
        if not belongs_to_screen(path, screen):
            continue
        if status == "??":
            # Built this pass and never published: it has no committed
            # version to go back to, so it goes away.
            try:
                os.remove(path)
            except OSError:
                continue
        else:
            if git("checkout", "HEAD", "--", path).returncode != 0:
                continue
        held.append(path)
    return held + off_the_disk(screen)


def off_the_disk(screen: tuple[str, str, str, str]) -> list[str]:
    """Remove this pass's pictures and segments of a screen: git ignores
    them, and bring_back() fetches the published ones."""
    tracked = set(git("ls-files", "--", "boards", "stream")
                  .stdout.splitlines())
    named = set()
    if screen[0] in segment_branch.MOVED:
        named = segment_branch.named_on_disk(screen[0])
    gone = []
    for folder in ("boards", "stream"):
        for file in sorted(os.listdir(folder)) if os.path.isdir(folder) else ():
            path = f"{folder}/{file}"
            if not belongs_to_screen(path, screen) or path in tracked:
                continue
            if folder == "stream" and file in named:
                continue                # the published playlist plays it
            try:
                os.remove(path)
            except OSError:
                continue
            gone.append(path)
    return gone


def bring_back() -> None:
    """The published pictures and segments of whatever was put back."""
    try:
        segment_branch.hydrate()
    except Exception as exc:                                  # noqa: BLE001
        print(f"::warning::the published pictures could not be brought back "
              f"({exc})")


def read_notes(path: str = NOTES) -> dict[str, dict]:
    """What was failing at the last pass: {name: {since, screens, said}}."""
    try:
        with open(path, encoding="utf-8") as handle:
            notes = json.load(handle)
    except (OSError, ValueError):
        return {}
    return {name: note for name, note in notes.items()
            if isinstance(note, dict)} if isinstance(notes, dict) else {}


def write_notes(notes: dict[str, dict], path: str = NOTES) -> None:
    try:
        with open(path, "w", encoding="utf-8") as handle:
            json.dump(notes, handle, ensure_ascii=False, indent=1,
                      sort_keys=True)
            handle.write("\n")
    except OSError as exc:
        print(f"::warning::{path} could not be written ({exc})")


def _since(note: dict | None, now: datetime) -> datetime:
    try:
        return min(datetime.fromisoformat(note["since"]), now)
    except (TypeError, KeyError, ValueError):
        return now


def decide(failures: list[str], notes: dict[str, dict], now: datetime
           ) -> tuple[dict[str, list[str]], list[str], dict[str, dict]]:
    """Whom these failures hold back, which hold nobody, what to write down."""
    blamed: dict[str, list[str]] = {}
    free, kept = [], {}
    for failure in failures:
        torn = screen_named_in(failure)
        about = [torn] if torn else concerned(failure)
        since = _since(notes.get(name_of(failure)), now)
        kept[name_of(failure)] = {
            "since": since.isoformat(timespec="seconds"),
            "screens": "all of them" if about is None else about,
            "said": A_CONCERN.sub("", failure)[:400]}
        if about == [] or (not torn and now - since >= HOLD_FOR):
            free.append(failure)
            continue
        for name in SCREENS if about is None else about:
            blamed.setdefault(name, []).append(failure)
    return blamed, free, kept


def put_back(blamed: dict[str, list[str]]) -> None:
    for name, why in sorted(blamed.items()):
        held = hold_back(name)
        print(f"::warning::{name} is being held back — it keeps the copy "
              f"already published")
        for failure in why:
            print(f"    {failure}")
        print(f"    {len(held)} file(s) put back to the published copy")
    if blamed:
        bring_back()
    print(f"{len(blamed)} screen(s) held back, "
          f"{len(SCREENS) - len(blamed)} publishing normally")


def by_the_audit(notes: dict[str, dict]) -> dict[str, dict]:
    """The notes the audit wrote; the gate's own verdict leaves them alone."""
    return {name: note for name, note in notes.items() if note.get("audit")}


def torn(path: str) -> int:
    """Hold back the screens the audit could not play: {name: why}."""
    try:
        with open(path, encoding="utf-8") as handle:
            found = {name: str(why) for name, why in json.load(handle).items()
                     if name in SCREENS}
    except (OSError, ValueError, AttributeError) as exc:
        print(f"::error::could not read what the audit found ({exc})")
        return 1
    notes, now = read_notes(), datetime.now(timezone.utc)
    was = by_the_audit(notes)
    kept = {name: note for name, note in notes.items() if name not in was}
    for name, why in found.items():
        key = f"{name} does not play"
        kept[key] = {"since": _since(was.get(key), now).isoformat(
                         timespec="seconds"),
                     "screens": [name], "said": why[:400], "audit": True}
    put_back({name: [why] for name, why in found.items()})
    write_notes(kept)
    return 0


def main() -> int:
    if len(sys.argv) < 2 or (sys.argv[1] == "--torn" and len(sys.argv) < 3):
        print("usage: quarantine_screens.py <gate log> | --all-clear | "
              "--torn <what the audit found>", file=sys.stderr)
        return 2
    if sys.argv[1] == "--torn":
        return torn(sys.argv[2])
    notes = read_notes()
    if sys.argv[1] == "--all-clear":
        left = by_the_audit(notes)
        if len(left) < len(notes):
            print("no check fails any more: no screen is held back for one")
        write_notes(left)
        return 0
    try:
        with open(sys.argv[1], encoding="utf-8") as handle:
            log = handle.read()
    except OSError as exc:
        print(f"::error::could not read the gate log ({exc})")
        return 1

    failures = failures_in(log)
    if not failures:
        print("::error::the gate failed but named no gate — "
              "not publishing on a report this file cannot read")
        return 1

    blamed, free, kept = decide(failures, notes, datetime.now(timezone.utc))
    for failure in free:
        note = kept[name_of(failure)]
        why = (f"it has failed since {note['since']} and holds nobody back "
               f"any longer" if note["screens"] else "no screen stands on it")
        print(f"::warning::a check fails and the screens go out: {failure} "
              f"({why})")
    put_back(blamed)
    # Written after the files went back, so it is never one of them.
    write_notes({**by_the_audit(notes), **kept})
    return 0


if __name__ == "__main__":
    sys.exit(main())
