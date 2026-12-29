# What the TV apps were made with

Everything here was made on 27 and 28 December 2026 for the Samsung app (`ios/samsung.js`, `samsung/`). Nothing here runs by itself.

| Folder | What it is |
| --- | --- |
| `tests/` | A stand-in for the site, a relay, a provider, the picture server and a Samsung TV's player, and the tests that press the remote's keys |
| `welcome_film/` | The welcome film (`ios/welcome2.mp4`): the drawing in C, the letters, the sound, the render |
| `quran_logos/` | The reciters' logos (`logos/quran/`) and the table that finds them by a channel's name |
| `previews/` | The three ideas for the player that were shown on 28 December |

## The tests

```
bash tools/tv_app/tests/setup.sh      # copies them to /tmp/msx, makes the test film, starts the three servers
cd /tmp/msx && python3 player.py      # one test; each ends with ALL OK or says what failed
node raw.js dream4k 10 0.3,1,2,3,5    # how long a slow TV would not hear the remote after the welcome
```

They expect the repository at `/tmp/m2`. `lib.py` and `speed.py` use the real lists of Dream4K from the branch `live-patch`; `setup.sh` gets them.

Tests: `film` (the welcome), `player`, `vod`, `vod2` (films and series), `lib`, `speed` (their lists on the TV), `guide`, `find` (guide, reminders, search, PIN, backup), `lists` (sorting, Continue watching, the matches), `sel`, `back`, `press` (the selection, Back, first press), `ten`, `eleven` (favorites, screens, clock, moving favorites), `why` (the reason why a video does not start, trying again), `two` (Multiview, also on a TV that cannot).

## What a Samsung TV does and does not do

- The installed package (`samsung/`) only loads `ios/samsung.js` of the branch main, through the site. A push reaches the TVs in about ten minutes, when the app is closed and opened. When it does not answer in 8 seconds the package opens its own copy.
- The code must stay ES5: `node node_modules/acorn/bin/acorn --ecma5 --silent ios/samsung.js`.
- `config.xml` must never carry `allow-navigation` or `content-security-policy`: the app opened to a black screen.
- The page is deaf to the remote while it works. Anything long goes through `pieces()`; long answers through `getBig()`. Settings, App, "Longest stops" shows what the TV itself measured.
- A TV shows a film brighter than a page: a picture never takes the place of a film while it is looked at.
- The TV's player gives an app no sound samples (no finding of the intro), no audio offset, no smooth speed, no recording. A second picture only from Tizen 7 (2023) on: two players of `webapis.avplaystore`, the second one with `setStreamingProperty("IN_APP_MULTIVIEW", "VIDEO_VIEW_RESOURCE_SUB")` before it is prepared, as in Samsung's AVPlay page; whether a cheap 2023 set has the second path shows only on the set itself. Holding Back closes any app.
- Nothing is learnt from what the viewer does (the owner, 28 December 2026: "as on Android or not at all").

## Going back

- One version back: `git show <commit>:ios/samsung.js > ios/samsung.js`, commit, push. The TVs take it when they are opened again.
- Everything as it was on 28 December 2026: the branch `backup-2026-12-28` (nothing writes to it).
