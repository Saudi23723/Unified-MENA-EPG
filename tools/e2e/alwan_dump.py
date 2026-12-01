"""One-off: print every Alwan Telegram post as the guide sees it (text lines + whether it has a picture)."""
import sys
sys.path.insert(0, ".")
import update_alwan_epg as a
posts = a.fetch_posts(3)
for p in posts:
    d = a.telegram_post_date(p)
    photos = [x.get("style", "")[:160] for x in p.select(".tgme_widget_message_photo_wrap")]
    t = a.post_text(p)
    print("=====", d, "| photos:", len(photos), "|", " ".join(photos)[:200])
    print(t.replace("\n", " ¦ ")[:1500])
