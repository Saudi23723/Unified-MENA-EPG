#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Are the screens being published, and is every one of them let out?

On 31 December 2026 at 17:58 in Chicago the screens stopped, and the first
thing to say so was a guide that had nearly run out, twenty-three hours
later. The runs in between were green: a pass that publishes nothing is not
a run that fails. This asks the two questions that would have told on the
same evening:

  * when did the screens last go out? Of 886 passes in the last days of
    December none kept the next waiting for more than twenty minutes, so an
    hour and a half of silence is a fault.
  * is a check holding a screen back, or failing without holding one
    (held_back.json, written by quarantine_screens.py), for three hours?

A red run is an e-mail to the owner, so one fault turns it red once in eight
hours and not at every look.

    python tools/screens_watch.py            (needs GH_TOKEN, asks the API)
"""
from __future__ import annotations

import json
import os
import sys
import urllib.request
from datetime import datetime, timedelta, timezone

REPO = os.environ.get("GITHUB_REPOSITORY", "Saudi23723/Unified-MENA-EPG")
SILENT = timedelta(minutes=90)
TOO_LONG = timedelta(hours=3)
SAY_IT_AGAIN = timedelta(hours=8)
# What a pass calls its commit (publish_screens.COMMIT_MESSAGE). Not one
# file's own history: the matches' guide stays the same file for an hour
# when nothing in it changes, while the passes go out every few minutes.
A_PASS = "Update today's matches"
ITSELF = "screens_watch.yml"


def moment(text: str) -> datetime:
    return datetime.fromisoformat(text.replace("Z", "+00:00"))


def problems(published: datetime | None, notes: dict, now: datetime
             ) -> list[str]:
    """What is wrong, in sentences; nothing when nothing is."""
    found = []
    if published is not None and now - published > SILENT:
        hours = (now - published).total_seconds() / 3600
        found.append(f"no screen has been published for {hours:.1f} hours "
                     f"(last: {published:%d %B %H:%M} UTC)")
    for name, note in sorted(notes.items()):
        try:
            since = moment(note["since"])
        except (KeyError, TypeError, ValueError):
            continue
        if now - since <= TOO_LONG:
            continue
        whom = note.get("screens")
        whom = whom if isinstance(whom, str) else ", ".join(whom or ())
        found.append(f"a check has failed since {since:%d %B %H:%M} UTC, "
                     f"about {whom or 'no screen'}: {note.get('said', name)}")
    return found


def ask(path: str):
    request = urllib.request.Request(
        f"https://api.github.com/repos/{REPO}/{path}",
        headers={"Accept": "application/vnd.github+json",
                 "Authorization": f"Bearer {os.environ.get('GH_TOKEN', '')}"})
    with urllib.request.urlopen(request, timeout=30) as answer:
        return json.load(answer)


def last_pass() -> datetime | None:
    """When a pass last went out; the oldest commit seen when none did."""
    oldest = None
    for page in (1, 2, 3):
        commits = ask(f"commits?sha=main&per_page=100&page={page}")
        for commit in commits:
            oldest = moment(commit["commit"]["committer"]["date"])
            if commit["commit"]["message"].startswith(A_PASS):
                return oldest
        if len(commits) < 100:
            break
    return oldest


def main() -> int:
    now = datetime.now(timezone.utc)
    published = None
    try:
        published = last_pass()
        print(f"the screens last went out {published:%d %B %H:%M} UTC, "
              f"{(now - published).total_seconds() / 60:.0f} minutes ago")
    except Exception as exc:                                  # noqa: BLE001
        print(f"::warning::GitHub did not say when they last went out ({exc})")
    try:
        with open("held_back.json", encoding="utf-8") as handle:
            notes = json.load(handle)
    except (OSError, ValueError):
        notes = {}
    print(f"{len(notes)} check(s) failing at the last pass")

    found = problems(published, notes, now)
    if not found:
        print("the screens are well")
        return 0
    for line in found:
        print(f"::error::{line}")
    try:
        runs = ask(f"actions/workflows/{ITSELF}/runs?status=failure"
                   f"&per_page=1")["workflow_runs"]
        if runs and now - moment(runs[0]["created_at"]) < SAY_IT_AGAIN:
            print(f"said already at {runs[0]['created_at']}: this run stays "
                  f"green")
            return 0
    except Exception as exc:                                  # noqa: BLE001
        print(f"(whether it was said already could not be told: {exc})")
    return 1


if __name__ == "__main__":
    sys.exit(main())
