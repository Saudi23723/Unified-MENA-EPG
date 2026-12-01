"""One-off: what the Alwan reader does with each picture post."""
import sys, traceback
sys.path.insert(0, ".")
import update_alwan_epg as a
posts = a.fetch_posts(1)
for p in posts:
    u = a._poster_url(p)
    if not u:
        continue
    print("=====", a.telegram_post_date(p), repr(a.post_text(p)[:80]), u[:60])
    try:
        im_ev = a.parse_post(p)
        print("events:", len(im_ev))
        for e in im_ev:
            print("  ", e["channel"], e["start"], e["title"])
    except Exception:
        traceback.print_exc()
