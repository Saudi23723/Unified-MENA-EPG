#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""The match screens as DATA: what is on them, with world times.

WHY. A board is a picture, and a picture has one clock. There are two sets
of pictures — the reader's own and the Gulf's — and on 27 December 2026 a
television in Dallas showed the first one: every kickoff two hours early.
A third set would be ten more reels to encode in every pass, and the next
country would need a fourth.

The television that can draw a page itself needs only the rows. So this
writes them once per pass, from the records the boards were drawn with
(board_marks), each kickoff as a moment in world time. The app prints it
in the clock of the television it is on, wherever that is.

One file, sports_boards.json, keyed by the reel's own playlist name:

    {"screen": [[start, minutes on air, competition, fixture, where], …],
     "sports": […], …}

A screen this pass did not build keeps the rows it had. Nothing depends on
this file: a device that cannot read it shows the reel, as before.
"""
from __future__ import annotations

import json
import os
import re
import sys

import board_marks
import publish_screens
from epg_lib import on_air_for, on_air_span
from match_board import vsport_where, without_repeats

OUTPUT = "sports_boards.json"
FIRST_CLOCK = "America/Los_Angeles"   # the Gulf's boards are the same matches again


def reel_of(board: str) -> str | None:
    """The playlist a board belongs to: today_matches_3.png -> screen."""
    prefix = re.sub(r"\d+\.png$", "", board)
    for screen in publish_screens.SCREENS.values():
        if screen[0] == prefix:
            return screen[2].rsplit(".", 1)[0]
    return None


def rows_now() -> dict[str, list]:
    found: dict[str, dict] = {}
    for kept in board_marks.every_record():
        name = os.path.basename(kept.get("name", ""))
        reel = reel_of(name)
        # a page of an earlier pass that this one no longer draws
        gone = not os.path.exists(os.path.join(
            kept.get("board_dir") or "boards", name))
        if reel is None or gone or kept.get("viewer") != FIRST_CLOCK:
            continue
        rows = found.setdefault(reel, {})
        for event in without_repeats([dict(r) for r in kept["rows"]]):
            start = int(event["start"].timestamp())
            minutes = round(on_air_span(event, on_air_for).total_seconds() / 60)
            row = [start, minutes, (event.get("competition") or "").strip(),
                   (event.get("title") or "").strip(),
                   vsport_where(event.get("channels"))]
            rows[(start, row[2], row[3])] = row
    return {reel: [rows[key] for key in sorted(rows)]
            for reel, rows in found.items()}


def main() -> int:
    fresh = rows_now()
    if not fresh:
        print("no board has been drawn in this checkout — nothing to write")
        return 0
    try:
        with open(OUTPUT, encoding="utf-8") as handle:
            kept = json.load(handle)
    except (OSError, ValueError):
        kept = {}
    kept.update(fresh)
    text = "{" + ",\n".join(
        json.dumps(reel) + ": " + json.dumps(
            rows, ensure_ascii=False, separators=(",", ":"))
        for reel, rows in sorted(kept.items())) + "}\n"
    tmp = OUTPUT + ".tmp"
    with open(tmp, "w", encoding="utf-8", newline="\n") as handle:
        handle.write(text)
    os.replace(tmp, OUTPUT)
    print(f"{OUTPUT}: " + ", ".join(
        f"{reel} {len(rows)}" for reel, rows in sorted(kept.items())))
    return 0


if __name__ == "__main__":
    sys.exit(main())
