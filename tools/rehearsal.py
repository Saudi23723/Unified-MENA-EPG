#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""What a pass would meet in two days, read while there is time to mend it.

The faults that stopped these screens were twice faults of a DATE: the clocks
going back, and the year turning. The code was the same the day before and
every check of it was green, because every check asks about today.

rehearsal.yml runs one whole pass with the clock two days ahead, at four
hours of that day, against a copy of the repository that lives and dies with
the runner, and hands its output to this. The very first one found a screen
that would have been built without a page on the evening of 3 January 2027,
and would have kept all the others in. It looks for three things:

  * a check that fails on that day, or a screen that does not play
    (held_back.json, as the pass left it)
  * a build that stops with an error of its own on that day
  * a pass that does not reach its end

A source that does not answer a question about the day after tomorrow is not
a fault, and neither is a board with nothing on it.

    python tools/rehearsal.py <the pass's output> <its exit code>
"""
from __future__ import annotations

import json
import re
import sys

# "───── today_matches_epg.py ─────"
A_COMMAND = re.compile(r"^─{3,} (\S+\.py)(?: .*)? ─{3,}$")
NOT_BUILT = re.compile(r"^::warning::(\w+) did not build")
NOT_ENCODED = re.compile(r"^::warning::(\S+) did not encode")
# The errors a silent or refusing source raises; every other one is ours.
THE_NETWORKS = re.compile(
    r"^(?:requests\.exceptions|urllib3|urllib\.error|ssl|socket|http\.client)"
    r"\.|^(?:ConnectionError|TimeoutError|ConnectionResetError)\b")
AN_ERROR = re.compile(r"^(?:[A-Za-z_][\w.]*\.)?[A-Z]\w*"
                      r"(?:Error|Exception|Exit|Warning|Interrupt)\b.*$")


def last_error_before(lines: list[str], at: int) -> str:
    """The error a build ended with, from the lines it printed."""
    for line in reversed(lines[:at]):
        if A_COMMAND.match(line):
            return ""
        if AN_ERROR.match(line):
            return line
    return ""


def problems(log: str, code: int, notes: dict) -> list[str]:
    found = []
    lines = [line.rstrip() for line in log.splitlines()]
    for at, line in enumerate(lines):
        stopped = NOT_BUILT.match(line)
        if stopped:
            error = last_error_before(lines, at)
            if not THE_NETWORKS.match(error):
                found.append(f"{stopped.group(1)} does not build on that day: "
                             f"{error or 'no error was printed'}")
        stopped = NOT_ENCODED.match(line)
        if stopped:
            found.append(f"{stopped.group(1)} does not encode on that day")
    for name, note in sorted(notes.items()):
        whom = note.get("screens")
        whom = whom if isinstance(whom, str) else ", ".join(whom or ())
        found.append(f"a check fails on that day, about {whom or 'no screen'}"
                     f": {note.get('said', name)}")
    if code != 0:
        last = [line for line in lines if line.startswith("::error::")][-3:]
        found.append("the pass does not reach its end on that day: "
                     + (" / ".join(last) or f"exit code {code}"))
    return found


def main() -> int:
    with open(sys.argv[1], encoding="utf-8", errors="replace") as handle:
        log = handle.read()
    code = int(sys.argv[2])
    try:
        with open("held_back.json", encoding="utf-8") as handle:
            notes = json.load(handle)
    except (OSError, ValueError):
        notes = {}
    found = problems(log, code, notes)
    for line in found:
        print(f"::error::{line}")
    if not found:
        print("the pass runs to its end on that day, and no check fails")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
