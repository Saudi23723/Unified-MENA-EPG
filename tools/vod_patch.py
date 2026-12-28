"""Movies and series for a playlist whose provider refuses the Cloudflare relay (Dream4k, Strong; 28 Oct 2026).

Reads the provider's movie / series groups and lists ONCE with the login from the GitHub secrets (never printed,
never written), applies the owner's order file (xtream/<playlist>/vod_order.json, series_order.json: the same
"tidy" / "only" / "first" / "hide" / "visible" rules as the relay) and writes what the relay then serves as is:
    <out>/vod_categories.json, <out>/series_categories.json, <out>/vod/<category_id>.json, <out>/series/<category_id>.json,
    <out>/vod_streams.json, <out>/series.json
Hidden groups' titles are left out. JSON is ASCII-only (\\u escapes), as DreamTV needs.

usage: PROVIDER_URL=... python tools/vod_patch.py dream4k _patch/dream4k
exit 0 = written, 3 = refused, 1 = other failure (nothing written)
"""
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def login():
    host = os.environ.get("PROVIDER_HOST", "").rstrip("/")
    user, pw = os.environ.get("PROVIDER_USER", ""), os.environ.get("PROVIDER_PASS", "")
    link = os.environ.get("PROVIDER_URL", "").strip()
    if link and not (user and pw):
        u = urllib.parse.urlsplit(link)
        q = urllib.parse.parse_qs(u.query)
        host, user, pw = f"{u.scheme}://{u.netloc}", (q.get("username") or [""])[0], (q.get("password") or [""])[0]
    return host, user, pw


def get(host, user, pw, action):
    q = urllib.parse.urlencode({"username": user, "password": pw, "action": action})
    with urllib.request.urlopen(urllib.request.Request(f"{host}/player_api.php?{q}",
                                                       headers={"User-Agent": "Lavf/60.3.100"}), timeout=180) as r:
        return json.load(r)


# (owner, 8 Dec 2026: "the way the list is written is not professional") the provider's little raised letters and
# decorations, written plainly: "8K MOVIES ⁸ᴷ ⁸¹⁹²ᵖ" -> "8K MOVIES 8192p", "TOP MOVIES ⁴ᴷ ³⁸⁴⁰ᴾ ᴰᴼᴸᴮʸ" -> "TOP MOVIES 4K 3840P DOLBY"
_SUP_CHARS = set("⁰¹²³⁴⁵⁶⁷⁸⁹ᴬᴮᴰᴱᴳᴴᴵᴶᴷᴸᴹᴺᴼᴾᴿᵀᵁⱽᵂᵃᵇᶜᵈᵉᶠᵍʰⁱʲᵏˡᵐⁿᵒᵖʳˢᵗᵘᵛʷˣʸᶻ")
_SUP = str.maketrans("⁰¹²³⁴⁵⁶⁷⁸⁹ᴬᴮᴰᴱᴳᴴᴵᴶᴷᴸᴹᴺᴼᴾᴿᵀᵁⱽᵂᵃᵇᶜᵈᵉᶠᵍʰⁱʲᵏˡᵐⁿᵒᵖʳˢᵗᵘᵛʷˣʸᶻ",
                     "0123456789ABDEGHIJKLMNOPRTUVWabcdefghijklmnoprstuvwxyz")


_SMALL = str.maketrans("ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡʏᴢѕ", "ABCDEFGHIJKLMNOPQRSTUVWYZS")


def pretty(n):
    words = []
    for w in str(n or "").split():
        raised = all(ch in _SUP_CHARS for ch in w)
        w = w.translate(_SUP).translate(_SMALL)
        words.append(w.upper() if raised and not re.fullmatch(r"\d+p", w, re.I) else w)
    n = re.sub(r"[⭐🌟✨★☆✪●◉🔸🔹▫️]+", " ", " ".join(words))
    n = re.sub(r"(?i)\b(\d{3,4})p\b", lambda m: m.group(1) + "p", n)
    out = []
    for w in n.split():                      # "8K MOVIES 8K" -> "8K MOVIES"
        if w.upper() not in (x.upper() for x in out):
            out.append(w)
    return " ".join(out).strip()


def tidy(n):
    n = re.sub(r"^\s*\|[A-Z]{2,6}\|\s*✪?\s*", "", str(n or "")).replace("ـ", "")
    n = re.sub(r"\s*\[(\d{3,4}p)\]\s*$", "", re.sub(r"^\s*[A-Z]{2,6}\s*:\s*", "", n), flags=re.I)
    return re.sub(r"\s+", " ", n).strip()


# Fields DreamTV reads only from the details screen (get_series_info / get_vod_info, which still have them): left
# out of the long lists. Strong's full series list was 17 MB and DreamTV froze loading it (owner, 1-3 Nov 2026).
HEAVY = ("plot", "cast", "director", "genre", "backdrop_path", "youtube_trailer", "trailer", "release_date",
         "episode_run_time", "custom_sid", "direct_source", "description", "actors")


def light(x):
    return {k: v for k, v in x.items() if k not in HEAVY}


def arrange(cats, want):
    """The relay's rules (cloudflare/worker2.js groups())."""
    if want.get("tidy"):
        cats = [dict(c, category_name=tidy(c.get("category_name"))) for c in cats]
    vis = want.get("visible") or []
    pos = {(tidy(n) if want.get("tidy") else str(n).strip()): i for i, n in enumerate(vis)}
    if want.get("only"):
        cats = [c for c in cats if str(c.get("category_name") or "").strip() in pos]
    first = [re.compile(f, re.I) for f in want.get("first") or []]
    hide = [re.compile(f, re.I) for f in want.get("hide") or []]
    if hide:
        cats = [c for c in cats if not any(r.search(str(c.get("category_name") or "")) for r in hide)]
    def lead(n):
        for i, r in enumerate(first):
            if r.search(n):
                return i
        return len(first)
    order = sorted(enumerate(cats), key=lambda t: (lead(str(t[1].get("category_name") or "").strip()) * 10**7
                                                   + pos.get(str(t[1].get("category_name") or "").strip(), 10**6), t[0]))
    return [c for _, c in order]


def with_new(kind, cats, shown, want, known_dir):
    """(owner, 8 Dec 2026: "when the provider adds movie / series groups they don't show") with an "only these" list,
    a group the provider adds AFTER the list was made shows too, at the end: the groups there when this began are kept
    in <known_dir>/known_<kind>.json and stay as the owner left them; anything not among them is new."""
    if not want.get("only"):
        return shown, None
    try:
        known = set(json.load(open(os.path.join(known_dir, f"known_{kind}.json"), encoding="utf-8")))
    except Exception:  # noqa: BLE001 - the first time: everything there now is known, nothing is new
        known = {str(c.get("category_id")) for c in cats}
    have = {str(c.get("category_id")) for c in shown}
    hide = [re.compile(f, re.I) for f in want.get("hide") or []]
    new = [c for c in cats if str(c.get("category_id")) not in known and str(c.get("category_id")) not in have
           and not any(r.search(str(c.get("category_name") or "")) for r in hide)]
    if want.get("tidy"):
        new = [dict(c, category_name=tidy(c.get("category_name"))) for c in new]
    return shown + new, sorted(known)


def main(playlist, out):
    host, user, pw = login()
    if not (host and user and pw):
        print("login secrets not set - nothing done")
        return 0
    res = {}
    try:
        for kind, cat_action, list_action in (("vod", "get_vod_categories", "get_vod_streams"),
                                              ("series", "get_series_categories", "get_series")):
            res[kind] = (get(host, user, pw, cat_action), get(host, user, pw, list_action))
    except urllib.error.HTTPError as e:
        print(f"provider answered {e.code}")
        return 3 if e.code in (401, 403) else 1
    except Exception as e:  # noqa: BLE001 - never print the URL (it holds the login)
        print(f"provider not reachable ({type(e).__name__})")
        return 1
    dump = lambda o, p: (os.makedirs(os.path.dirname(p), exist_ok=True),
                         json.dump(o, open(p, "w", encoding="utf-8"), ensure_ascii=True, separators=(",", ":")))
    for kind, (cats, items) in res.items():
        if not isinstance(cats, list) or not isinstance(items, list):
            print(f"{kind}: unexpected answer")
            return 1
        # an empty answer is a provider hiccup, not "no movies": the last good lists stay (Dream4k, 3 Nov 2026)
        if not cats or not items:
            print(f"{kind}: provider sent an empty list - last lists kept")
            return 1
        f = os.path.join(ROOT, "xtream", playlist, "vod_order.json" if kind == "vod" else "series_order.json")
        want = json.load(open(f, encoding="utf-8")) if os.path.exists(f) else {}
        shown, known = with_new(kind, cats, arrange(cats, want), want, os.environ.get("KNOWN_DIR") or out)
        shown = [dict(c, category_name=pretty(c.get("category_name"))) for c in shown]
        if known is not None:
            dump(known, os.path.join(out, f"known_{kind}.json"))
        keep = {str(c.get("category_id")) for c in shown}
        # every group the provider sent, with how many titles it has and whether it is shown (names only, no login):
        # to answer "why is this group missing" at once (owner, 8 Dec 2026: Indian movies 2027)
        n_in = {}
        for x in items:
            n_in[str(x.get("category_id"))] = n_in.get(str(x.get("category_id")), 0) + 1
        dump([[str(c.get("category_id")), str(c.get("category_name") or ""), n_in.get(str(c.get("category_id")), 0),
               str(c.get("category_id")) in keep] for c in cats], os.path.join(out, f"all_{kind}_groups.json"))
        items = [x for x in items if str(x.get("category_id")) in keep]
        dump(shown, os.path.join(out, f"{kind}_categories.json"))
        dump(items, os.path.join(out, "vod_streams.json" if kind == "vod" else "series.json"))
        by = {}
        for x in items:
            by.setdefault(str(x.get("category_id")), []).append(x)
        for cid in keep:
            dump(by.get(cid, []), os.path.join(out, kind, f"{cid}.json"))
        print(f"{playlist} {kind}: {len(shown)} of {len(cats)} groups, {len(items)} titles")
    return 0


def changed(playlist, have):
    """--check (owner, 5 Dec 2026: "new movie / series groups don't come at once, live is fast"): only the two group
    lists are asked for (two small requests) and compared with the published ones; 10 = a group came or went (the
    full lists are then read again at once instead of within 2 hours), 0 = the same, 1 = could not tell."""
    host, user, pw = login()
    if not (host and user and pw):
        return 0
    try:
        for kind, cat_action in (("vod", "get_vod_categories"), ("series", "get_series_categories")):
            cats = get(host, user, pw, cat_action)
            if not isinstance(cats, list) or not cats:
                return 1
            f = os.path.join(ROOT, "xtream", playlist, "vod_order.json" if kind == "vod" else "series_order.json")
            want = json.load(open(f, encoding="utf-8")) if os.path.exists(f) else {}
            now = [str(c.get("category_id")) for c in with_new(kind, cats, arrange(cats, want), want, have)[0]]
            try:
                was = [str(c.get("category_id")) for c in json.load(open(os.path.join(have, f"{kind}_categories.json"), encoding="utf-8"))]
            except Exception:  # noqa: BLE001
                return 10
            if set(now) != set(was):
                print(f"{playlist} {kind}: groups changed ({len(set(now) - set(was))} new, {len(set(was) - set(now))} gone)")
                return 10
    except Exception as e:  # noqa: BLE001 - never print the URL (it holds the login)
        print(f"check failed ({type(e).__name__})")
        return 1
    return 0


if __name__ == "__main__":
    if sys.argv[1] == "--check":
        sys.exit(changed(sys.argv[2], sys.argv[3]))
    sys.exit(main(sys.argv[1], sys.argv[2]))
