#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Whose check is it? The screens one gate of the self-test is about.

channel_gate_selftest.py holds eighty checks, and a pass that fails one
publishes nothing unless the failure names a screen. Most of them never do,
because they test CODE and not a picture, and so the strictest answer was
given to the mildest questions:

  31 December 2026, 17:58 in Chicago. A check of the second board's order
  took a race out of this season's Formula 1 calendar. At midnight UTC the
  calendar turned to 2027, the race was gone, and the check failed. It is
  about one board. For 23.7 hours nothing at all was published: the matches,
  the news, the weather and the prayer times of every television stood still.

  30 September 2026. A check about the Roya link froze every screen for five
  hours. No screen reads the Roya link.

So a failing check is traced to what it tests: the modules the gate uses, and
from there to the builds that stand on those modules, read from the import
statements themselves. Nothing is written down by hand and nothing can fall
out of step.

    a check of other_sports_epg       -> the boards built from it
    a check of update_onsport_epg     -> no screen: it is a guide's own
    a check of epg_lib or the encoder -> every screen, nothing is published

Only a publishing pass asks this. tools/whole_build_gate.py, which stands
before every push, still refuses ANY failure that names no screen: new code
has to be right, and a running channel has to keep running.
"""
from __future__ import annotations

import ast
import glob
import os
import types
from functools import lru_cache

ROOT = os.path.dirname(os.path.abspath(__file__))

# What draws, encodes and publishes them all. A check about one of these is
# about every screen whatever the import graph says: a build does not import
# the encoder that runs after it.
EVERY_SCREEN_STANDS_ON = frozenset((
    "match_screen_video", "publish_screens", "quarantine_screens",
    "segment_branch", "channels", "one_pass", "flip_marks", "match_board",
    "board_links", "board_marks", "epg_lib", "sports_dashboard_m3u"))


@lru_cache(maxsize=1)
def _paths() -> dict[str, str]:
    found = {}
    for path in (glob.glob(os.path.join(ROOT, "tools", "*.py"))
                 + glob.glob(os.path.join(ROOT, "*.py"))):
        found[os.path.basename(path)[:-3]] = path
    return found


@lru_cache(maxsize=None)
def _imported_by(path: str) -> frozenset[str]:
    """This repository's own modules a file imports, wherever in it."""
    try:
        with open(path, encoding="utf-8") as handle:
            tree = ast.parse(handle.read())
    except (OSError, SyntaxError, ValueError):
        return frozenset()
    found = set()
    for node in ast.walk(tree):
        if isinstance(node, ast.Import):
            found |= {alias.name.split(".")[0] for alias in node.names}
        elif isinstance(node, ast.ImportFrom) and node.module:
            found.add(node.module.split(".")[0])
    return frozenset(found & set(_paths()))


def stands_on(module: str, paths: dict[str, str]) -> set[str]:
    """A module and everything of ours it needs, however far down."""
    seen, left = set(), [module]
    while left:
        name = left.pop()
        if name in seen or name not in paths:
            continue
        seen.add(name)
        left.extend(_imported_by(paths[name]))
    return seen


def _code(block: types.CodeType):
    yield block
    for constant in block.co_consts:
        if isinstance(constant, types.CodeType):
            yield from _code(constant)


def tested_by(gate, paths: dict[str, str]) -> set[str]:
    """The modules of this repository one gate function uses."""
    found, seen, left = set(), set(), [gate]
    while left:
        function = left.pop()
        if function in seen:
            continue
        seen.add(function)
        around = function.__globals__
        for block in _code(function.__code__):
            for name in block.co_names:
                if name in paths:
                    found.add(name)
                said = around.get(name)
                if isinstance(said, types.ModuleType):
                    if said.__name__ in paths:
                        found.add(said.__name__)
                elif isinstance(said, types.FunctionType):
                    if said.__globals__ is around:
                        left.append(said)       # a helper beside the gate
                    elif said.__module__ in paths:
                        found.add(said.__module__)
    return found


def screens_of_a_gate(gate) -> list[str] | None:
    """The screens a gate is about; [] for none; None for the whole build."""
    import channels
    import publish_screens

    paths = _paths()
    about = tested_by(gate, paths) - {"channel_gate_selftest", "gate_blame"}
    if not about or about & EVERY_SCREEN_STANDS_ON:
        return None
    found = []
    for module in channels.BUILDS:
        if module in paths and stands_on(module, paths) & about:
            found += [screen for screen in channels.screens_of(module)
                      if screen not in found]
    if len(found) == len(publish_screens.SCREENS):
        return None
    return found


def tag(gate) -> str:
    """What is written behind a failure for the pass to read."""
    try:
        screens = screens_of_a_gate(gate)
    except Exception as exc:                                  # noqa: BLE001
        print(f"  (whose check {gate.__name__} is could not be told: {exc})")
        return ""
    if screens is None:
        return ""
    return f" [concerns: {', '.join(screens) or 'no screen'}]"
