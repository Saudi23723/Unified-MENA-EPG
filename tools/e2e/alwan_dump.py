"""One-off: what the Alwan reader does with each picture post."""
import sys, traceback
sys.path.insert(0, ".")
import update_alwan_epg as a
posts = a.fetch_posts(3)
for p in posts:
    a.parse_schedule_list(a.post_text(p), a.telegram_post_date(p), everything=True)
print("known teams", len(a.KNOWN_TEAMS))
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
