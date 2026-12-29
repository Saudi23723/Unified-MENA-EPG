# SAUDI.TV for Samsung TVs (Tizen)

A Samsung TV does not run Android apps, so this is a separate app (HTML + JavaScript, Samsung's own player, AVPlay).

- `index.html`, `boot.js`, `config.xml`, `icon.png`: the installed part.
- `../ios/samsung.js`: the screens. Our site serves it at `/tv/samsung.js` and the installed app takes the newest from
  there each time it opens, so **a change to the screens reaches the TVs with a push, without installing again**.
  `app.js` here is the copy packed in the app, opened when the site does not answer (the job packs the newest one).
- `config.xml` must have neither `allow-navigation` nor `content-security-policy`: either one puts the app under Tizen's
  strict rules (no styles in the page, no scripts from our site) and the screen comes out black (first TV, 27 Dec 2026).
- ES5 and plain CSS only: a 2017 set runs a 2016 browser engine.

The same as on Android: the device code and the admin site, the playlists, the owner's order of the groups
(`xtream/<playlist>/owner_arrange.json` + `hidden_live.json`), the guide (branch `xtream-data`), favorites, movies, series,
resume, Sports today, Arrange, favorites and places shared between the devices of one customer. Multiview (two channels) on
TVs with Tizen 7 or newer (2023 on): the channel that plays keeps its player on the way in and out (`Player.give` / `take`),
so the listeners of a player are set once, before the start, as Samsung wants. Not in it: the VPN, recording, home cameras.

## The package
`.github/workflows/samsung.yml` packs and signs it into the release `samsung` (`SAUDITV.wgt`). The TV takes only a package
signed for it: the installer on the phone or the laptop signs it again with a Samsung account.

## On a TV
1. TV: *Apps* → 12345 → Developer mode ON + the address of the phone or laptop → off and on.
2. The installer (Apps2Samsung on an Android phone or a laptop, or Tizen Studio), same Wi-Fi → the TV → `SAUDITV.wgt`.

For the store: Samsung reviews every TV app and can refuse players that open provider playlists.
