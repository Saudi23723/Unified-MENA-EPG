#!/usr/bin/env python3
"""Play every dashboard stream once: none may skip, stall or corrupt a page.

    python tools/audit_dashboard_hls.py                  every screen
    python tools/audit_dashboard_hls.py f1 dubai_f1      only these

What does not play is written down, screen by screen, in /tmp/hls_audit.json
({name: why}), for the pass to hold back that screen and no other
(quarantine_screens.py --torn). It used to stop at the first failure, and the
pass with it: one reel without a page kept twenty good ones in. Exit code 1
says some screen failed, 2 that nothing could be played at all.
"""
from __future__ import annotations

import json
import math
import os
import re
import shutil
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import match_screen_video as video  # noqa: E402

BAD_DECODE = (
    "corrupt input packet",
    "packet corrupt",
    "non monotonically increasing",
)


FOUND = "/tmp/hls_audit.json"


class DoesNotPlay(Exception):
    """One screen's stream, and what is wrong with it."""


def fail(message: str) -> None:
    raise DoesNotPlay(message)


def probe(path: str) -> tuple[float, float, int]:
    done = subprocess.run(
        ["ffprobe", "-v", "error", "-select_streams", "v:0",
         "-show_entries", "stream=start_time,duration,has_b_frames",
         "-of", "json", path],
        check=False, capture_output=True, text=True,
    )
    if done.returncode != 0:
        fail(f"{path}: ffprobe failed: {done.stderr.strip()[:240]}")
    try:
        stream = json.loads(done.stdout)["streams"][0]
        return (float(stream["start_time"]), float(stream["duration"]),
                int(stream["has_b_frames"]))
    except (KeyError, IndexError, TypeError, ValueError, json.JSONDecodeError):
        fail(f"{path}: incomplete ffprobe result")


def audit(name: str) -> None:
    prefix, playlist_name, _stamp, hold = video.SCREENS[name]
    video.HOLD = hold
    manifest = os.path.join(video.OUT_DIR, playlist_name)
    if not os.path.exists(manifest):
        fail(f"{name}: missing {manifest}")
    text = open(manifest, encoding="utf-8").read()
    if "#EXT-X-ENDLIST" in text or "#EXT-X-PLAYLIST-TYPE:" in text:
        fail(f"{name}: playlist is finite and can run dry")
    if "#EXT-X-START:TIME-OFFSET=0.0,PRECISE=YES" not in text:
        fail(f"{name}: valid page-zero start directive is missing")
    if "#EXT-X-START:TIME-OFFSET:" in text:
        fail(f"{name}: malformed start directive is present")

    boards = video.whole_days(prefix, video.boards(prefix))
    # A page may have more than one content-addressed TS now: the encoder
    # precomputes the board's NEXT/LIVE/FINISHED states and the playlist
    # selects one by the absolute occurrence time.  The board number is the
    # ordering invariant; the hash suffix is intentionally state-specific.
    expected = [os.path.splitext(os.path.basename(board))[0]
                for board in boards]
    if not expected:
        fail(f"{name}: no pages were generated")
    refs = re.findall(r"(?m)^([^#\s]+\.ts)$", text)
    reel = len(expected)
    first_stems = [ref.split(".", 1)[0] for ref in refs[:reel]]
    if first_stems != expected:
        fail(f"{name}: first reel is not page 0..{reel - 1} in order")
    if len(refs) <= reel:
        fail(f"{name}: playlist contains only one reel and will buffer at its end")
    if refs[-video.JOIN_BACK].split(".", 1)[0] != expected[0]:
        fail(f"{name}: normal live join point is not page zero")

    found = re.search(r"(?m)^#EXT-X-MEDIA-SEQUENCE:(\d+)$", text)
    if not found or int(found.group(1)) % reel:
        fail(f"{name}: media sequence is not aligned to page zero")
    durations = [float(value) for value in re.findall(r"#EXTINF:([\d.]+)", text)]
    if sum(durations) < video.WINDOW_MINUTES * 60 - max(durations):
        fail(f"{name}: live runway is shorter than the configured window")

    missing = [ref for ref in set(refs)
               if not os.path.exists(os.path.join(video.OUT_DIR, ref))]
    if missing:
        fail(f"{name}: playlist names missing segments: {missing[:4]}")

    timing = [probe(os.path.join(video.OUT_DIR, segment))
              for segment in refs[:reel]]
    for page, (start, duration, bframes) in enumerate(timing):
        if bframes:
            fail(f"{name}: page {page} still contains B-frames")
        if page:
            boundary = timing[page - 1][0] + timing[page - 1][1]
            gap = start - boundary
            # AAC packets make the measured reel step 32–56 ms longer than
            # the video itself. That tiny positive padding is intentional;
            # overlap or a human-visible gap is not.
            if gap < -0.002 or gap > 0.100:
                fail(f"{name}: timestamp gap/overlap before page {page}: "
                     f"{gap:.3f}s")

    # Decode one complete reel plus one page. The wrap is a declared
    # discontinuity; ordinary page boundaries must produce no corrupt packet
    # and no non-monotonic DTS warning.
    frames = max(1, math.ceil((sum(durations[:reel]) + hold / 2) * video.FPS))
    done = subprocess.run(
        ["ffmpeg", "-nostdin", "-v", "warning", "-live_start_index", "0",
         "-i", manifest, "-map", "0:v:0", "-frames:v", str(frames),
         "-f", "null", "-"],
        check=False, capture_output=True, text=True, timeout=90,
    )
    lowered = done.stderr.lower()
    bad = [needle for needle in BAD_DECODE if needle in lowered]
    if done.returncode != 0 or bad:
        fail(f"{name}: HLS decode failed ({done.returncode}, {bad}): "
             f"{done.stderr.strip()[:300]}")
    print(f"ok {name}: {reel} page(s), {len(refs)} live entries, no skip/corruption")


def main(names: list[str]) -> int:
    if not shutil.which("ffmpeg") or not shutil.which("ffprobe"):
        print("FAIL ffmpeg and ffprobe are required")
        return 2
    names = names or list(video.SCREENS)
    found: dict[str, str] = {}
    for name in names:
        try:
            audit(name)
        except DoesNotPlay as why:
            found[name] = str(why)
        except Exception as exc:                              # noqa: BLE001
            # (a decode that never ends, a manifest that cannot be read)
            found[name] = f"{name}: {type(exc).__name__}: {str(exc)[:240]}"
        if name in found:
            print(f"FAIL {found[name]}")
    with open(FOUND, "w", encoding="utf-8") as handle:
        json.dump(found, handle, ensure_ascii=False, indent=1)
    if found:
        print(f"{len(found)} of {len(names)} dashboard streams do not play")
        return 1
    print(f"all {len(names)} dashboard streams passed")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
