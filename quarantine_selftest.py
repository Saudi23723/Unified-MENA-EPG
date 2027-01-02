#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Does the quarantine hold back the right screen, and only that screen?

Written before the thing shipped, because the last time a guard went
into a publish workflow without one it was placed above the step that
installed what it imported, the job died in twenty seconds and channel
6 was dark for twenty-four minutes.

The two ways this can be wrong are opposite and both bad:

  TOO EAGER   a failure about the whole build gets blamed on a screen,
              one channel is held back, and a torn build publishes.
  TOO SHY     a failure that names a screen is not recognised, nothing
              publishes, and thirteen channels freeze for one — the
              fault this file exists to end.

So both are tested, on the REAL log of the run that caused this.

AND A THIRD, which took 23.7 hours on the first day of 2027: TOO LONG. A
check of one board's code failed on a date, it named no screen, and every
screen stood still until somebody asked. So whom a check of code is about is
tested as well (gate_blame.py), and that it lets go after three hours.
"""
import json
import os
import sys
from datetime import datetime, timedelta, timezone

import gate_blame
import quarantine_screens as q

NOW = datetime.now(timezone.utc)

FAILED = 0


def check(what, got, want):
    global FAILED
    ok = got == want
    FAILED += not ok
    print(f"  {'ok  ' if ok else 'BAD '} {what}"
          + ("" if ok else f"\n         got {got!r}, wanted {want!r}"))


# The gate's own output from run 34400636215, which froze every channel.
THE_REAL_LOG = """
7 gate(s) let something through:

  SCREEN: 'dubai_turkish_ppv_ the playlist names one segment per board' -> 6, expected 0
  SCREEN: "dubai_turkish_ppv_ every real programme points at one of the screen's own boards" -> [0], expected []
  SCREEN: 'dubai_turkish_ppv_ and every board it points at is published' -> [0], expected []
  SCREEN: 'dubai_turkish_ppv_ one manifest line per day the guide programmes' -> 0, expected 1
  SCREEN: "dubai_turkish_ppv_ each programme points at its day's first board" -> [0], expected []
  ROW: 'and there the competition changes nothing, because it is not drawn' -> False, expected True
  ALWAN: "and its Toulouse - Lille can now find the board's" -> [], expected ['تولوز - ليل']

A guide that publishes another channel's match is worse than one that publishes nothing.
"""

ONLY_ONE_SCREEN = """
5 gate(s) let something through:

  SCREEN: 'dubai_turkish_ppv_ the playlist names one segment per board' -> 6, expected 0
  SCREEN: "dubai_turkish_ppv_ every real programme points at one of the screen's own boards" -> [0], expected []
  SCREEN: 'dubai_turkish_ppv_ and every board it points at is published' -> [0], expected []
  SCREEN: 'dubai_turkish_ppv_ one manifest line per day the guide programmes' -> 0, expected 1
  SCREEN: "dubai_turkish_ppv_ each programme points at its day's first board" -> [0], expected []
"""

TWO_SCREENS = """
2 gate(s) let something through:

  SCREEN: 'turkish_ppv_ the playlist names one segment per board' -> 3, expected 0
  SCREEN: 'ball_sports_ and every board it points at is published' -> [0], expected []
"""

# The failure of 1 January 2027, as the pass reads it now.
THE_YEAR_TURNED = """
1 gate(s) let something through:

::error::gate_the_second_board_keeps_the_readers_order could not run: list index out of range [concerns: other_sports, dubai_sports]
  gate_the_second_board_keeps_the_readers_order could not run: list index out of range [concerns: other_sports, dubai_sports]
"""

NOBODYS = """
2 gate(s) let something through:

  ROYA: 'the nested rows find their channel' -> 0, expected 4 [concerns: no screen]
  SCREEN: 'ball_sports_ and every board it points at is published' -> [0], expected []
"""

UNTRACED = """
1 gate(s) let something through:

  gate_no_guide_reads_a_stranger could not run: no such file
"""

print("Reading the failures out of a gate log")
check("every failing gate is found, and the prose after them is not",
      len(q.failures_in(THE_REAL_LOG)), 7)
check("a log with no tally yields nothing to act on",
      q.failures_in("all gates hold\n"), [])

print("\nBlaming the right screen")
check("the Dubai screen is blamed, not the first-clock one whose "
      "prefix is inside its name",
      q.screen_named_in(
          "SCREEN: 'dubai_turkish_ppv_ the playlist names one segment "
          "per board' -> 6, expected 0"),
      "dubai_turkish_ppv")
check("and the first-clock screen is still blamed for its own",
      q.screen_named_in("SCREEN: 'turkish_ppv_ one manifest line' -> 0"),
      "turkish_ppv")
check("a gate that names no screen is blamed on no screen",
      q.screen_named_in(
          "ROW: 'and there the competition changes nothing' -> False"),
      None)
check("nor is the Alwan one, which is about a guide and not a screen",
      q.screen_named_in(
          "ALWAN: \"and its Toulouse - Lille can now find the board's\""),
      None)

print("\nDeciding what to do with a whole log")

# THE DECISION IS ASKED OF main(), NOT REBUILT HERE. This file first
# reimplemented the blame loop locally and checked its own copy, so
# deleting the whole-build guard out of main() changed nothing any
# check could see: the injection ran and the suite still said every
# guard held. A test that rebuilds the thing it is testing tests the
# rebuild. So main() is run, on a real log file, in a scratch
# repository of its own — it moves files, and it is not going to move
# this one's.


WRITTEN = {}        # held_back.json as the last verdict left it


def verdict(log, notes=None):
    """What main() does with this log: (screens held back, published).

    `notes` is what the pass before wrote into held_back.json.
    """
    import os
    import subprocess
    import tempfile

    was = os.getcwd()
    with tempfile.TemporaryDirectory() as room:
        os.chdir(room)
        try:
            subprocess.run(("git", "init", "-q", "."), check=True)
            for name, value in (("user.email", "t@t"), ("user.name", "t")):
                subprocess.run(("git", "config", name, value), check=True)
            os.makedirs("boards")
            os.makedirs("stream")
            # One published file per screen, so a held-back screen has
            # something to be put back to and the count is real.
            for prefix, xml, playlist, _stamp in q.SCREENS.values():
                for path in (f"boards/{prefix}0.png",
                             f"stream/{playlist}", xml):
                    with open(path, "w") as handle:
                        handle.write("published\n")
            subprocess.run(("git", "add", "-A"), check=True)
            subprocess.run(("git", "commit", "-qm", "published"),
                           check=True)
            # This pass rebuilt every one of them, and drew a SECOND
            # board for each that was never published. A held-back
            # screen's new board has no committed version to return to,
            # so it has to be removed rather than left: a board the
            # manifest does not count sits on the wrong side of the
            # boards-versus-manifest gate for ever. Without one of these
            # in the room, deleting that branch out of hold_back changed
            # nothing any check could see.
            for prefix, xml, playlist, _stamp in q.SCREENS.values():
                for path in (f"boards/{prefix}0.png",
                             f"stream/{playlist}", xml):
                    with open(path, "w") as handle:
                        handle.write("fresh\n")
                with open(f"boards/{prefix}1.png", "w") as handle:
                    handle.write("never published\n")
            with open("gate.log", "w") as handle:
                handle.write(log)
            if notes is not None:
                q.write_notes(notes)

            sys.argv = ["quarantine_screens.py", "gate.log"]
            code = q.main()

            held = sorted(
                name for name, screen in q.SCREENS.items()
                if open(screen[1]).read().strip() == "published")
            # A screen that was held back must have lost its unpublished
            # board; one that published must have kept it.
            strays = sorted(
                name for name, screen in q.SCREENS.items()
                if os.path.exists(f"boards/{screen[0]}1.png"))
            WRITTEN.clear()
            WRITTEN.update(q.read_notes())
            return held, code == 0, strays
        finally:
            os.chdir(was)


EVERY = sorted(q.SCREENS)
real = verdict(THE_REAL_LOG)
check("the real log lets NOTHING NEW out: two of its seven gates are "
      "about the whole build, so every screen keeps its published copy",
      real[:2], (EVERY, True))
check("and no screen keeps a board that was never published",
      real[2], [])
one = verdict(ONLY_ONE_SCREEN)
check("with those two gates now fixed, the same run holds back "
      "Turkish PPV alone and publishes",
      one[:2], (["dubai_turkish_ppv"], True))
check("the held-back screen's unpublished board goes with it, and "
      "every other screen keeps its own",
      "dubai_turkish_ppv" not in one[2] and len(one[2]) == len(q.SCREENS) - 1,
      True)
check("two broken screens hold back two, and every other screen goes out",
      verdict(TWO_SCREENS)[:2], (["ball_sports", "turkish_ppv"], True))

print("\nA check of code holds back who stands on that code, and no other")
turned = verdict(THE_YEAR_TURNED)
check("the year that turned costs the second board and nothing else",
      turned[:2], (["dubai_sports", "other_sports"], True))
check("and it is written down, with the hour and the words",
      [(name, note["screens"], "list index" in note["said"])
       for name, note in WRITTEN.items()],
      [("gate_the_second_board_keeps_the_readers_order",
        ["other_sports", "dubai_sports"], True)])
check("a check no screen stands on holds nobody back; the torn screen "
      "beside it is still held",
      verdict(NOBODYS)[:2], (["ball_sports"], True))
check("a gate that crashed is a failure too, and untraced it holds all",
      verdict(UNTRACED)[:2], (EVERY, True))

print("\nAnd it lets go after three hours")


def failing_since(name, hours, screens):
    return {name: {"since": (NOW - timedelta(hours=hours)).isoformat(),
                   "screens": screens, "said": "-"}}


late = "gate_the_second_board_keeps_the_readers_order"
check("held at two hours and a half",
      verdict(THE_YEAR_TURNED, failing_since(late, 2.5, []))[0],
      ["dubai_sports", "other_sports"])
check("out again at three",
      verdict(THE_YEAR_TURNED, failing_since(late, 3.1, []))[:2], ([], True))
check("with the hour it began still written down for the watch",
      WRITTEN[late]["since"] < (NOW - timedelta(hours=3)).isoformat(), True)
check("the whole build too",
      verdict(UNTRACED, failing_since("gate_no_guide_reads_a_stranger", 4,
                                      "all of them"))[:2], ([], True))
torn = "'ball_sports_ and every board it points at is published'"
check("but never a screen whose own files do not agree",
      verdict(NOBODYS, failing_since(torn, 30, ["ball_sports"]))[0],
      ["ball_sports"])
check("an hour that lies ahead is not an hour passed",
      verdict(THE_YEAR_TURNED, failing_since(late, -48, []))[0],
      ["dubai_sports", "other_sports"])
check("a failure is the same one when it measures something else",
      q.name_of("ROW: 'the day is whole' -> 3, expected 4 [concerns: f1]"),
      q.name_of("'the day is whole' -> 9, expected 4"))
check("notes nobody can read are no notes",
      q.read_notes("/nowhere/at/all.json"), {})

print("\nA reel that does not play is put back whole, and alone")


def put_back_whole():
    """A pass whose reel is broken, in a repository like the real one.

    Main carries the playlist, the stamp, the ledgers and the guide; the
    pictures and the segments live on hls-segments and git ignores them.
    That is where putting a screen back failed from September on: the
    pictures of the broken pass stayed under the playlist of the last good
    one, and nothing here could see it, because this room had no such files.
    """
    import subprocess
    import tempfile

    def git(*args):
        subprocess.run(("git", "-c", "user.name=t", "-c", "user.email=t@t")
                       + args, check=True, capture_output=True)

    def put(**files):
        for path, text in files.items():
            path = path.replace("__", "/").replace("_dot_", ".")
            os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
            with open(path, "w") as handle:
                handle.write(text)

    was = os.getcwd()
    with tempfile.TemporaryDirectory() as room:
        try:
            os.chdir(room)
            git("init", "-q", "--bare", "-b", "main", "origin.git")
            git("clone", "-q", "origin.git", "work")
            os.chdir("work")
            git("checkout", "-q", "-b", "main")
            with open(".gitignore", "w") as handle:
                handle.write("boards/*\nstream/*.ts\n")
            for name in ("ball_sports", "f1"):
                put(**{f"stream__{name}_dot_m3u8": f"{name}_0.aaaaaaaa.ts\n",
                       f"stream__{name}_dot_sha256": "published\n",
                       f"stream__{name}_keeping_dot_txt": "",
                       f"{name}_epg_dot_xml": "published\n"})
            git("add", "-A")
            git("commit", "-qm", "published")
            git("push", "-q", "origin", "main")
            # the branch the pictures and the segments live on
            git("checkout", "-q", "--orphan", "hls-segments")
            git("rm", "-rfq", "--cached", ".")
            for name in ("ball_sports", "f1"):
                put(**{f"boards__{name}_0_dot_png": "published",
                       f"boards__{name}_days_dot_txt": "1\n",
                       f"stream__{name}_0.aaaaaaaa_dot_ts": "published"})
            git("add", "-f", "boards", "stream/ball_sports_0.aaaaaaaa.ts",
                "stream/f1_0.aaaaaaaa.ts")
            git("commit", "-qm", "segments")
            git("push", "-q", "origin", "hls-segments")
            git("checkout", "-qf", "main")
            # the pass: two pages each, and the published segment swept
            for name in ("ball_sports", "f1"):
                put(**{f"boards__{name}_0_dot_png": "fresh",
                       f"boards__{name}_1_dot_png": "fresh",
                       f"boards__{name}_days_dot_txt": "",
                       f"stream__{name}_0.bbbbbbbb_dot_ts": "fresh",
                       f"stream__{name}_1.cccccccc_dot_ts": "fresh",
                       f"stream__{name}_dot_m3u8":
                           f"{name}_0.bbbbbbbb.ts\n{name}_1.cccccccc.ts\n",
                       f"{name}_epg_dot_xml": "fresh\n"})
                if os.path.exists(f"stream/{name}_0.aaaaaaaa.ts"):
                    os.remove(f"stream/{name}_0.aaaaaaaa.ts")
            with open("audit.json", "w") as handle:
                json.dump({"ball_sports": "ball_sports: no pages were "
                                          "generated"}, handle)
            sys.argv = ["quarantine_screens.py", "--torn", "audit.json"]
            code = q.main()
            there = {}
            for folder in ("boards", "stream"):
                for file in sorted(os.listdir(folder)):
                    if file.startswith(("ball_sports", "f1")):
                        with open(f"{folder}/{file}") as handle:
                            there[file] = handle.read().strip()
            return code, there, q.read_notes()
        finally:
            os.chdir(was)


code, there, noted = put_back_whole()
check("the pass goes on", code, 0)
check("the reel, its one picture, its day count and its segment are the "
      "published ones, and nothing of the broken pass is left",
      {file: text for file, text in there.items()
       if file.startswith("ball_sports")},
      {"ball_sports.m3u8": "ball_sports_0.aaaaaaaa.ts",
       "ball_sports.sha256": "published", "ball_sports_keeping.txt": "",
       "ball_sports_0.png": "published", "ball_sports_days.txt": "1",
       "ball_sports_0.aaaaaaaa.ts": "published"})
check("the screen beside it keeps both its new pages",
      [there.get(f) for f in ("f1_0.png", "f1_1.png", "f1_1.cccccccc.ts",
                              "f1.m3u8")],
      ["fresh", "fresh", "fresh", "f1_0.bbbbbbbb.ts\nf1_1.cccccccc.ts"])
check("and it is written down as the audit's finding",
      [(name, note["screens"], note["audit"]) for name, note in noted.items()],
      [("ball_sports does not play", ["ball_sports"], True)])
mixed = {"ball_sports does not play": {
    "since": "2027-01-01T00:00:00+00:00", "screens": ["ball_sports"],
    "said": "-", "audit": True}}
verdict(NOBODYS, mixed)
check("the gate's verdict leaves the audit's note alone",
      "ball_sports does not play" in WRITTEN, True)

print("\nWhom a check is about is read from the code")


def _stranger():
    return len("a check that uses nothing of ours")


import channel_gate_selftest as gates  # noqa: E402

f1_night = gate_blame.screens_of_a_gate(
    gates.gate_the_second_board_keeps_the_readers_order)
check("the second board's order is the second board's",
      {"other_sports", "dubai_sports"} <= set(f1_night), True)
check("and not the matches', the news', the weather's, the prayers' or F1's",
      sorted({"today_matches", "dubai_matches", "today_news", "dubai_news",
              "today_weather", "dubai_weather", "today_prayer", "f1",
              "dubai_f1"} & set(f1_night)), [])
check("no screen stands on the Roya link",
      gate_blame.screens_of_a_gate(
          gates.gate_roya_nested_programmes_are_mapped_back_to_their_channel),
      [])
check("every screen stands on the club names",
      gate_blame.screens_of_a_gate(gates.gate_not_a_team), None)
check("and on the encoder",
      gate_blame.screens_of_a_gate(
          gates.gate_the_channel_plays_the_days_in_order), None)
check("a check that uses nothing of ours is about everything",
      gate_blame.screens_of_a_gate(_stranger), None)
check("the news is nobody else's",
      gate_blame.screens_of_a_gate(
          gates.gate_the_news_channel_says_only_what_a_newsroom_published),
      ["today_news", "dubai_news"])

print("\nThe publisher lets by what the quarantine has dealt with")
import publish_screens as publisher  # noqa: E402

was_main, was_failures = gates.main, list(gates.FAILURES)
was_notes = q.read_notes


def allowed(failures, notes):
    gates.main = lambda: gates.FAILURES.extend(failures)
    q.read_notes = lambda path=q.NOTES: notes
    try:
        return publisher.the_gate_allows_publishing()[0]
    finally:
        gates.main, q.read_notes = was_main, was_notes
        gates.FAILURES[:] = was_failures


crash = f"{late} could not run: list index out of range [concerns: other_sports]"
check("a failure it has met", allowed([crash], {late: {}}), True)
check("not one it has never seen", allowed([crash], {}), False)
check("a torn screen, as before",
      allowed(["SCREEN: 'ball_sports_ one line per day' -> 0"], {}), True)
check("and a quiet gate", allowed([], {}), True)

print("\nEvery screen the publisher knows can be blamed for its own gate")
missed = [name for name, screen in q.SCREENS.items()
          if q.screen_named_in(f"SCREEN: '{screen[0]} something' -> x")
          != name]
check("no screen's prefix is swallowed by another's", missed, [])

print("\nall quarantine guards hold" if not FAILED
      else f"\n{FAILED} guard(s) did not hold")
sys.exit(1 if FAILED else 0)
