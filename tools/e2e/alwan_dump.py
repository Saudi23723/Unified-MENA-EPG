"""One-off: save Alwan's last poster pictures (as Telegram serves them) to the alwan-tmp branch."""
import sys, os
sys.path.insert(0, ".")
import update_alwan_epg as a
posts = a.fetch_posts(1)
os.makedirs("posters", exist_ok=True)
for k, p in enumerate(posts):
    u = a._poster_url(p)
    if u and not __import__("re").search(r"[ء-ي]{3}", a.post_text(p)):
        b = a.requests.get(u, headers=a.HEADERS, timeout=35).content
        open(f"posters/{a.telegram_post_date(p)}_{k}.jpg", "wb").write(b)
        print("saved", a.telegram_post_date(p), len(b))
