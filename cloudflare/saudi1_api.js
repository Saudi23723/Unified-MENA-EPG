// SAUDI.1 accounts: the owner's admin page + the app's device activation (owner, 3 Nov 2026).
// The app shows a device code; the owner opens /admin, enters the code, picks the playlist and types the
// customer's login. The app's Reload then gets it. Logins are kept encrypted (AES-GCM, key = secret ENC_KEY).
// Bindings: D1 database DB, secret ENC_KEY (random, set once). The admin password is chosen by the owner on
// first open of /admin and stored only as a salted PBKDF2 hash.
const PLAYLISTS = {
  strong: "https://strong.1saifsaudi.workers.dev", dream4k: "https://dream4k.1saifsaudi.workers.dev",
  argon: "https://argon.1saifsaudi.workers.dev", hydra: "https://hydra.1saifsaudi.workers.dev",
  family4k: "https://family4k.1saifsaudi.workers.dev", aroma: "https://aroma.1saifsaudi.workers.dev",
  up1: "https://up1.1saifsaudi.workers.dev",
};
const J = { "Content-Type": "application/json; charset=utf-8", "Access-Control-Allow-Origin": "*", "Cache-Control": "no-store" };
const json = (o, s = 200) => new Response(JSON.stringify(o), { status: s, headers: J });
const b64 = (u8) => btoa(String.fromCharCode(...new Uint8Array(u8)));
const ub64 = (s) => Uint8Array.from(atob(s), (c) => c.charCodeAt(0));

let grpDone = false;
async function schema(db) {
  await db.batch([
    db.prepare("CREATE TABLE IF NOT EXISTS devices (code TEXT PRIMARY KEY, created INTEGER, seen INTEGER, model TEXT, name TEXT, playlist TEXT, login TEXT, expires INTEGER, active INTEGER DEFAULT 1)"),
    db.prepare("CREATE TABLE IF NOT EXISTS admin (k TEXT PRIMARY KEY, v TEXT)"),
    db.prepare("CREATE TABLE IF NOT EXISTS sessions (token TEXT PRIMARY KEY, until INTEGER)"),
    // more playlists on the same device (owner, 3 Nov 2026): the app's Playlists screen switches between them
    db.prepare("CREATE TABLE IF NOT EXISTS extras (code TEXT, playlist TEXT, login TEXT, PRIMARY KEY (code, playlist))"),
    // a WireGuard VPN for the device (owner, 3 Nov 2026), stored encrypted like the logins
    db.prepare("CREATE TABLE IF NOT EXISTS vpn (code TEXT PRIMARY KEY, conf TEXT)"),
    // what each device is watching (owner, 6 Nov 2026) and the viewer's own backup (favorites, continue watching...)
    db.prepare("CREATE TABLE IF NOT EXISTS now (code TEXT PRIMARY KEY, t INTEGER, playlist TEXT, kind TEXT, title TEXT)"),
    // where the device is (owner, 11 Nov 2026): country/city of its internet, and whether it comes through our VPN
    // the Oracle VPN server and its files are gone (owner, 11 Nov 2026): only a Proton file pasted for each device
    db.prepare("DROP TABLE IF EXISTS vpnpool"),
    // the removed 1cent playlist (owner, 2 Dec 2026): its logins on the devices go too
    db.prepare("DELETE FROM extras WHERE playlist='1cent'"),
    db.prepare("CREATE TABLE IF NOT EXISTS place (code TEXT PRIMARY KEY, t INTEGER, country TEXT, city TEXT, vpn INTEGER)"),
    db.prepare("CREATE TABLE IF NOT EXISTS backup (code TEXT PRIMARY KEY, t INTEGER, data TEXT)"),
    // devices of one customer share favorites + continue watching (owner, 24 Nov 2026): one slice per customer name
    db.prepare("CREATE TABLE IF NOT EXISTS sync (name TEXT PRIMARY KEY, t INTEGER, h TEXT, data TEXT)"),
    // promo codes (owner, 9 Nov 2026): made on the admin page, each opens ONE device ONCE
    // the name on the welcome screen (owner, 11 Nov 2026): typed by the owner for each device
    db.prepare("CREATE TABLE IF NOT EXISTS welcome (code TEXT PRIMARY KEY, name TEXT)"),
    db.prepare("CREATE TABLE IF NOT EXISTS promo (code TEXT PRIMARY KEY, created INTEGER, note TEXT, used_by TEXT, used_at INTEGER)"),
    // the app's own health reports (owner, 13 Nov 2026: "make sure these errors never happen again"): when the app
    // stops by an error or its screen freezes, the device sends what happened, so it is seen and fixed the same day
    db.prepare("CREATE TABLE IF NOT EXISTS health (id INTEGER PRIMARY KEY AUTOINCREMENT, code TEXT, t INTEGER, kind TEXT, ver TEXT, info TEXT)"),
  ]);
  // the group a device belongs to (owner, 24 Nov 2026): the devices of one group share favorites and continue watching
  if (!grpDone) { try { await db.prepare("ALTER TABLE devices ADD COLUMN grp TEXT").run(); } catch (e) {} grpDone = true; }
}

async function key(env) {
  return crypto.subtle.importKey("raw", ub64(env.ENC_KEY), "AES-GCM", false, ["encrypt", "decrypt"]);
}
async function seal(env, obj) {
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const ct = await crypto.subtle.encrypt({ name: "AES-GCM", iv }, await key(env), new TextEncoder().encode(JSON.stringify(obj)));
  return b64(iv) + "." + b64(ct);
}
async function open(env, s) {
  const [iv, ct] = s.split(".");
  return JSON.parse(new TextDecoder().decode(await crypto.subtle.decrypt({ name: "AES-GCM", iv: ub64(iv) }, await key(env), ub64(ct))));
}
async function hash(pw, salt) {
  const k = await crypto.subtle.importKey("raw", new TextEncoder().encode(pw), "PBKDF2", false, ["deriveBits"]);
  return b64(await crypto.subtle.deriveBits({ name: "PBKDF2", hash: "SHA-256", salt: ub64(salt), iterations: 100000 }, k, 256));
}
const cookie = (req) => (req.headers.get("Cookie") || "").match(/s1=([A-Za-z0-9_-]+)/)?.[1] || "";

async function authed(env, req) {
  const t = cookie(req);
  if (!t) return false;
  const r = await env.DB.prepare("SELECT until FROM sessions WHERE token=?").bind(t).first();
  return !!r && r.until > Date.now();
}

// our own VPN server (Oracle, 11 Nov 2026): a device whose address is this one is on the VPN
async function place(env, req, code) {
  const cf = req.cf || {};
  // the app says whether its VPN is on (?vpn=1)
  const on = new URL(req.url).searchParams.get("vpn") === "1";
  try {
    await env.DB.prepare("INSERT OR REPLACE INTO place (code, t, country, city, vpn) VALUES (?,?,?,?,?)")
      .bind(code, Date.now(), String(cf.country || ""), String(cf.city || "").slice(0, 60), on ? 1 : 0).run();
  } catch (e) {}
}
const app = {
  async fetch(req, env) {
    const url = new URL(req.url), p = url.pathname;
    if (req.method === "OPTIONS") return new Response(null, { headers: J });
    await schema(env.DB);

    // ---- the app ----
    // the web app's way round a provider that sends the browser somewhere it may not go (an http edge server, no CORS):
    // the page asks for the stream through here ONLY after playing it directly failed. Only a working (active, not
    // expired) device may use it; a playlist's links are rewritten so the segments come through here too
    // GET /api/ok?code=12345678 -> 200 when the device may watch (the Deno route, deno/px.ts, asks this)
    if (p === "/api/ok") {
      const code = (url.searchParams.get("code") || "").replace(/\D/g, "");
      const d = code.length === 8 ? await env.DB.prepare("SELECT active, expires, login FROM devices WHERE code=?").bind(code).first() : null;
      const yes = d && d.active && d.login && !(d.expires && d.expires < Date.now());
      return new Response(yes ? "ok" : "no", { status: yes ? 200 : 403 });
    }

    if (p === "/api/px") {
      const CORS = { "Access-Control-Allow-Origin": "*", "Access-Control-Expose-Headers": "Content-Length,Content-Range,Accept-Ranges", "Cache-Control": "no-store" };
      const code = (url.searchParams.get("code") || "").replace(/\D/g, "");
      const target = url.searchParams.get("u") || "";
      const d = code.length === 8 ? await env.DB.prepare("SELECT active, expires, login FROM devices WHERE code=?").bind(code).first() : null;
      if (!d || !d.active || !d.login || (d.expires && d.expires < Date.now())) return new Response("not allowed", { status: 403, headers: CORS });
      let t; try { t = new URL(target); } catch (e) { return new Response("bad link", { status: 400, headers: CORS }); }
      if (!/^https?:$/.test(t.protocol) || /^(localhost|127\.|10\.|192\.168\.|169\.254\.|0\.)/.test(t.hostname)) return new Response("bad link", { status: 400, headers: CORS });
      const h = { "User-Agent": "Lavf/60.3.100" };
      const rg = req.headers.get("Range"); if (rg) h.Range = rg;
      // redirects followed here, one by one: a provider address that is a bare IP (http://1.2.3.4:80/...) cannot be
      // fetched from a worker (Cloudflare error 1003, seen 25 Nov 2026 on argon), so it goes by its sslip.io name,
      // which is the same IP (1.2.3.4.sslip.io → 1.2.3.4)
      const named = (u) => { const x = new URL(u); if (/^\d{1,3}(\.\d{1,3}){3}$/.test(x.hostname)) x.hostname = x.hostname + ".sslip.io"; return x.toString(); };
      let r, at = named(t.toString());
      const hops = [];   // ?dbg=1: the answer of each step (codes, schemes and ports only)
      try {
        for (let hop = 0; hop < 6; hop++) {
          r = await fetch(at, { headers: h, redirect: "manual" });
          { const x = new URL(at); hops.push(r.status + " " + x.protocol.replace(":", "") + ":" + (x.port || "") + (x.hostname.endsWith(".sslip.io") ? " ip" : "") + (r.headers.get("server") ? " server=" + r.headers.get("server").slice(0, 20) : "")); }
          const loc = r.status >= 300 && r.status < 400 ? r.headers.get("location") : null;
          if (!loc) break;
          const nx = new URL(loc, at), was = new URL(at);
          // a provider behind Cloudflare sends a worker's http request to https (up1: 301 → 404 there, 25 Nov 2026):
          // asked once more over http, saying so
          if (was.protocol === "http:" && nx.protocol === "https:" && nx.hostname === was.hostname && nx.pathname === was.pathname && !h["X-Forwarded-Proto"]) {
            h["X-Forwarded-Proto"] = "http"; h["CF-Visitor"] = '{"scheme":"http"}'; continue;
          }
          at = named(nx.toString());
        }
      } catch (e) { return new Response("provider unreachable " + hops.join(" > "), { status: 502, headers: CORS }); }
      if (url.searchParams.get("dbg") === "1") return new Response(hops.join(" > "), { headers: CORS });
      const ct = r.headers.get("content-type") || "";
      const path = new URL(at).pathname.toLowerCase();
      if (r.ok && !/\.(ts|m4s|aac|mp4|mkv|avi|mp3)$/.test(path) && (/mpegurl/i.test(ct) || /\.m3u8$/.test(path))) {
        const base = at;
        const via = (u) => url.origin + "/api/px?code=" + code + "&u=" + encodeURIComponent(new URL(u, base).toString());
        const body = (await r.text()).split(/\r?\n/).map((ln) => {
          if (!ln.trim()) return ln;
          if (ln[0] === "#") return ln.replace(/URI="([^"]+)"/g, (m, u) => 'URI="' + via(u) + '"');
          return via(ln.trim());
        }).join("\n");
        return new Response(body, { headers: { ...CORS, "Content-Type": "application/vnd.apple.mpegurl" } });
      }
      const out = new Headers(CORS);
      for (const k of ["content-type", "content-length", "content-range", "accept-ranges"]) if (r.headers.get(k)) out.set(k, r.headers.get(k));
      // ⬇ in the web player (owner, 28 Nov 2026): the same file, handed over as a download (Safari keeps it in Files)
      const dl = (url.searchParams.get("dl") || "").replace(/[^\w\u0600-\u06FF .()\-]/g, " ").trim().slice(0, 120);
      if (dl) out.set("Content-Disposition", "attachment; filename*=UTF-8''" + encodeURIComponent(dl));
      return new Response(r.body, { status: r.status, headers: out });
    }

    // GET /api/device?code=12345678&model=Chromecast  -> {status:"pending"} | {status:"active", server, user, pass, name, expires}
    if (p === "/api/device" && url.searchParams.get("web") === "1") {
      // the iPhone / Safari web app (owner, 2 Dec 2026: "activation in Safari should be once, not a new code every
      // time"): Safari may empty a page's own storage, so the device code is also kept in a cookie set by this site
      // itself (a site's own cookie stays a year); the page reads it back when its storage comes back empty
      const code = (url.searchParams.get("code") || "").replace(/\D/g, "");
      const u = new URL(req.url); u.searchParams.delete("web");
      const r = await app.fetch(new Request(u.toString(), req), env);
      if (code.length !== 8) return r;
      const out = new Response(r.body, r);
      out.headers.append("Set-Cookie", `sdc=${code}; Max-Age=34560000; Path=/; Secure; SameSite=Lax`);
      return out;
    }
    if (p === "/api/device") {
      const code = (url.searchParams.get("code") || "").replace(/\D/g, "");
      if (code.length !== 8) return json({ status: "bad code" }, 400);
      const now = Date.now();
      if (await env.DB.prepare("SELECT code FROM devices WHERE code=?").bind(code).first()) await place(env, req, code);
      const d = await env.DB.prepare("SELECT * FROM devices WHERE code=?").bind(code).first();
      if (!d) {
        await env.DB.prepare("INSERT INTO devices (code, created, seen, model, active) VALUES (?,?,?,?,1)")
          .bind(code, now, now, (url.searchParams.get("model") || "").slice(0, 60)).run();
        return json({ status: "pending" });
      }
      await env.DB.prepare("UPDATE devices SET seen=? WHERE code=?").bind(now, code).run();
      if (!d.active) return json({ status: "stopped" });
      if (d.expires && d.expires < now) return json({ status: "expired", expires: d.expires });
      if (!d.login || !d.playlist) return json({ status: "pending" });
      const l = await open(env, d.login);
      const lists = [{ name: d.playlist, server: PLAYLISTS[d.playlist] || d.playlist, user: l.user, pass: l.pass }];
      const ex = await env.DB.prepare("SELECT playlist, login FROM extras WHERE code=?").bind(code).all();
      for (const e of ex.results || []) {
        try { const x = await open(env, e.login); lists.push({ name: e.playlist, server: PLAYLISTS[e.playlist] || e.playlist, user: x.user, pass: x.pass }); } catch (err) {}
      }
      let vpn = "";
      const v = await env.DB.prepare("SELECT conf FROM vpn WHERE code=?").bind(code).first();
      if (v) { try { vpn = (await open(env, v.conf)).conf || ""; } catch (err) {} }
      const wr = await env.DB.prepare("SELECT name FROM welcome WHERE code=?").bind(code).first();
      return json({ status: "active", server: lists[0].server, user: l.user, pass: l.pass, name: d.name || "", welcome: (wr && wr.name) || "", expires: d.expires || 0, playlists: lists, vpn,
        // the time zone of where the device is now (from its internet): the guide and the matches follow a traveller (owner, 11 Nov 2026)
        // (none while the device's VPN is on: that is the VPN's country, not where the device is)
        tz: url.searchParams.get("vpn") === "1" ? "" : ((req.cf && req.cf.timezone) || "") });
    }

    // POST /api/ping {code, off}: the app is open (every minute) or went away / the TV went to standby (owner, 5 Dec
    // 2026: "connected now" and a device turned off shown faster). Off = not connected and nothing playing, at once.
    if (p === "/api/ping" && req.method === "POST") {
      const b = await req.json().catch(() => ({}));
      const code = String(b.code || "").replace(/\D/g, "");
      if (code.length !== 8) return json({ error: "bad code" }, 400);
      const now = Date.now();
      if (b.off) await env.DB.batch([
        env.DB.prepare("UPDATE devices SET seen=? WHERE code=?").bind(now - 10 * 60000, code),
        env.DB.prepare("UPDATE now SET t=? WHERE code=?").bind(now - 10 * 60000, code),
      ]);
      else await env.DB.prepare("UPDATE devices SET seen=? WHERE code=?").bind(now, code).run();
      return json({ ok: true });
    }
    // POST /api/now {code, playlist, kind, title}: the app says what is playing (every 45 s while it plays);
    // {code, stop: true}: nothing plays any more
    if (p === "/api/now" && req.method === "POST") {
      const b = await req.json().catch(() => ({}));
      const code = String(b.code || "").replace(/\D/g, "");
      if (code.length !== 8) return json({ error: "bad code" }, 400);
      const d = await env.DB.prepare("SELECT code FROM devices WHERE code=?").bind(code).first();
      if (!d) return json({ error: "unknown device" }, 404);
      const now = Date.now();
      if (b.stop) {
        // the last thing watched stays readable on the admin page ("last watched"): only its time is moved back
        await env.DB.prepare("UPDATE now SET t=? WHERE code=?").bind(now - 10 * 60000, code).run();
        return json({ ok: true });
      }
      await env.DB.batch([
        env.DB.prepare("INSERT OR REPLACE INTO now (code, t, playlist, kind, title) VALUES (?,?,?,?,?)")
          .bind(code, now, String(b.playlist || "").slice(0, 40), String(b.kind || "").slice(0, 16), String(b.title || "").slice(0, 160)),
        env.DB.prepare("UPDATE devices SET seen=? WHERE code=?").bind(now, code),
      ]);
      await place(env, req, code);
      return json({ ok: true });
    }
    // POST /api/health {code, kind: crash|freeze, ver, info}: the app reports an error or a frozen screen
    if (p === "/api/health" && req.method === "POST") {
      const b = await req.json().catch(() => ({}));
      const code = String(b.code || "").replace(/\D/g, "");
      if (code.length !== 8) return json({ error: "bad code" }, 400);
      const d = await env.DB.prepare("SELECT code FROM devices WHERE code=?").bind(code).first();
      if (!d) return json({ error: "unknown device" }, 404);
      const now = Date.now();
      const n = await env.DB.prepare("SELECT COUNT(*) AS n FROM health WHERE code=? AND t>?").bind(code, now - 86400000).first();
      if ((n && n.n) >= 30) return json({ ok: true, kept: false });   // a device in a loop does not fill the table
      const kind = String(b.kind || "") === "freeze" ? "freeze" : "crash";
      await env.DB.batch([
        env.DB.prepare("INSERT INTO health (code, t, kind, ver, info) VALUES (?,?,?,?,?)")
          .bind(code, now, kind, String(b.ver || "").slice(0, 20), String(b.info || "").slice(0, 6000)),
        env.DB.prepare("DELETE FROM health WHERE id NOT IN (SELECT id FROM health ORDER BY id DESC LIMIT 500)"),
      ]);
      return json({ ok: true });
    }
    // POST /api/promo {code: device code, promo}: a promo code is spent on this device (once, one device)
    if (p === "/api/promo" && req.method === "POST") {
      const b = await req.json().catch(() => ({}));
      const code = String(b.code || "").replace(/\D/g, "");
      const promo = String(b.promo || "").toUpperCase().replace(/[^A-Z0-9]/g, "");
      if (code.length !== 8 || promo.length !== 8) return json({ error: "The promo code has 8 letters and numbers" }, 400);
      await new Promise((r) => setTimeout(r, 800));   // slow guessing down
      const pr = await env.DB.prepare("SELECT code, used_by FROM promo WHERE code=?").bind(promo).first();
      if (!pr) return json({ error: "This promo code is not valid" }, 404);
      if (pr.used_by && pr.used_by !== code) return json({ error: "This promo code was already used" }, 409);
      const now = Date.now();
      const d = await env.DB.prepare("SELECT code FROM devices WHERE code=?").bind(code).first();
      if (!d) await env.DB.prepare("INSERT INTO devices (code, created, seen, model, active) VALUES (?,?,?,?,1)").bind(code, now, now, "").run();
      // spent only if still free (two devices at the same moment: one wins)
      const u = await env.DB.prepare("UPDATE promo SET used_by=?, used_at=? WHERE code=? AND (used_by IS NULL OR used_by=?)").bind(code, now, promo, code).run();
      if (!u.meta || !u.meta.changes) return json({ error: "This promo code was already used" }, 409);
      return json({ ok: true });
    }
    // the viewer's backup, kept under the device code: POST {code, data} saves, GET ?code= gives it back
    if (p === "/api/backup") {
      if (req.method === "POST") {
        const b = await req.json().catch(() => ({}));
        const code = String(b.code || "").replace(/\D/g, "");
        const data = String(b.data || "");
        if (code.length !== 8 || !data || data.length > 400000) return json({ error: "bad backup" }, 400);
        const d = await env.DB.prepare("SELECT code FROM devices WHERE code=?").bind(code).first();
        if (!d) return json({ error: "unknown device" }, 404);
        await env.DB.prepare("INSERT OR REPLACE INTO backup (code, t, data) VALUES (?,?,?)").bind(code, Date.now(), data).run();
        return json({ ok: true });
      }
      const code = (url.searchParams.get("code") || "").replace(/\D/g, "");
      const r = await env.DB.prepare("SELECT t, data FROM backup WHERE code=?").bind(code).first();
      return r ? json({ t: r.t, data: r.data }) : json({ error: "no backup" }, 404);
    }

    // cloud sync per customer: the devices that carry the same customer name (set by the owner) see the same favorites
    // and continue-watching. POST {code, data, h} stores the slice, GET ?code=&h= gives it only when it differs from h
    if (p === "/api/sync") {
      const code = String((req.method === "POST" ? (await req.clone().json().catch(() => ({}))).code : url.searchParams.get("code")) || "").replace(/\D/g, "");
      const d = code.length === 8 ? await env.DB.prepare("SELECT grp FROM devices WHERE code=?").bind(code).first() : null;
      const nm = d && String(d.grp || "").trim().toLowerCase();
      if (!nm) return json({ error: "no group" }, 404);
      if (req.method === "POST") {
        const b = await req.json().catch(() => ({}));
        const data = String(b.data || "");
        if (!data || data.length > 300000) return json({ error: "bad data" }, 400);
        await env.DB.prepare("INSERT OR REPLACE INTO sync (name, t, h, data) VALUES (?,?,?,?)").bind(nm, Date.now(), String(b.h || ""), data).run();
        return json({ ok: true });
      }
      const r = await env.DB.prepare("SELECT t, h, data FROM sync WHERE name=?").bind(nm).first();
      if (!r) return json({ none: true });
      if (r.h && r.h === (url.searchParams.get("h") || "")) return json({ same: true });
      return json({ t: r.t, h: r.h, data: r.data });
    }

    // ---- paying for access (owner, 10 Nov 2026): someone outside the owner's circle pays through the owner's own
    // Stripe Payment Link; the paid device is marked for the owner, who then finishes the activation as always.
    const adminV = async (k) => (await env.DB.prepare("SELECT v FROM admin WHERE k=?").bind(k).first())?.v || "";
    const html = (body) => new Response(`<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>SAUDI.TV</title>
<style>body{margin:0;min-height:100vh;display:grid;place-items:center;background:#070a12;color:#fff;font-family:system-ui,sans-serif}main{max-width:420px;padding:32px 24px;text-align:center}
h1{letter-spacing:.2em;font-size:22px}h1 b{color:#10b981}p{color:#b6bfd0;line-height:1.7}.price{font-size:44px;font-weight:800;margin:18px 0}.code{font:700 22px ui-monospace,monospace;letter-spacing:.12em;color:#10b981}
a.btn{display:block;margin-top:22px;background:#10b981;color:#04130d;font-weight:800;font-size:19px;padding:16px;border-radius:14px;text-decoration:none}</style></head><body><main><h1>SAUDI<b>.TV</b></h1>${body}</main></body></html>`,
      { headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store" } });
    const safe = (t) => String(t).replace(/[&<>"']/g, (c) => "&#" + c.charCodeAt(0) + ";");
    if (p === "/api/pay") {
      const on = (await adminV("pay_on")) === "1" && !!(await adminV("pay_link"));
      const pr = String(await adminV("pay_price")).replace(/[^0-9.]/g, "");
      return json({ on, price: on && pr ? "$" + pr : "", url: on ? url.origin + "/buy?d=" + (url.searchParams.get("code") || "").replace(/\D/g, "") : "" });
    }
    if (p === "/buy") {
      const d = (url.searchParams.get("d") || "").replace(/\D/g, "");
      const link = await adminV("pay_link");
      if ((await adminV("pay_on")) !== "1" || !link || d.length !== 8) return html("<p>This page is not available.</p>");
      // Venmo (owner, 10 Nov 2026): the amount and the device code are filled in; the owner activates on seeing the payment
      const price = String(await adminV("pay_price")).replace(/[^0-9.]/g, "");
      const note = "SAUDI.TV device " + d.slice(0, 4) + " " + d.slice(4);
      const go = /^https?:\/\//i.test(link) ? link
        : "https://venmo.com/" + encodeURIComponent(link.replace(/^@/, "")) + "?txn=pay" + (price ? "&amount=" + price : "") + "&note=" + encodeURIComponent(note);
      return html(`<p>Access for the device</p><div class="code">${d.slice(0, 4)} ${d.slice(4)}</div><div class="price">${price ? "$" + safe(price) : ""}</div>
<p>One payment with Venmo. Keep the note as it is (it has your device code): your device is activated as soon as the payment is seen.</p><a class="btn" href="${safe(go)}">Pay with Venmo</a>`);
    }
    if (p === "/paid") {
      const sid = url.searchParams.get("session_id") || "";
      if (!env.STRIPE_KEY || !/^cs_[A-Za-z0-9_]+$/.test(sid)) return html("<p>This page is not available.</p>");
      const r = await fetch("https://api.stripe.com/v1/checkout/sessions/" + sid, { headers: { Authorization: "Bearer " + env.STRIPE_KEY } });
      const sx = r.ok ? await r.json() : {};
      const d = String(sx.client_reference_id || "").replace(/\D/g, "");
      if (sx.payment_status !== "paid" || d.length !== 8) return html("<p>The payment is not complete yet. If you paid, wait a minute and open this page again.</p>");
      const now = Date.now();
      // one mark per payment (opening the page twice changes nothing)
      const had = await env.DB.prepare("SELECT code FROM promo WHERE note=?").bind("stripe " + sid).first();
      if (!had) {
        const dev = await env.DB.prepare("SELECT code FROM devices WHERE code=?").bind(d).first();
        if (!dev) await env.DB.prepare("INSERT INTO devices (code, created, seen, model, active) VALUES (?,?,?,?,1)").bind(d, now, now, "").run();
        const A = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        const c = "PAID" + Array.from(crypto.getRandomValues(new Uint8Array(4)), (x) => A[x % A.length]).join("");
        await env.DB.prepare("INSERT INTO promo (code, created, note, used_by, used_at) VALUES (?,?,?,?,?)").bind(c, now, "stripe " + sid, d, now).run();
      }
      return html(`<p style="font-size:54px;margin:0">✓</p><p>Payment received. Thank you.</p><div class="code">${d.slice(0, 4)} ${d.slice(4)}</div><p>Your device will be activated shortly — keep SAUDI.TV open, it starts by itself.</p>`);
    }

    // short link for Downloader: saudi1.1saifsaudi.workers.dev/apk
    // the iPhone / iPad app (owner, 18 Nov 2026): a web app at /tv, its files read from the repo's ios/ folder, so a
    // change to the app needs no new paste of this worker. Open https://saudi1.1saifsaudi.workers.dev/tv on the phone.
    if (p === "/tv") return Response.redirect(url.origin + "/tv/", 301);
    if (p.startsWith("/tv/")) {
      const f = p.slice(4) || "index.html";
      const types = { html: "text/html; charset=utf-8", json: "application/manifest+json", png: "image/png", js: "text/javascript" };
      const ext = f.split(".").pop();
      if (!/^[a-z0-9_-]+\.[a-z0-9]+$/.test(f) || !types[ext]) return new Response("not found", { status: 404 });
      const r = await fetch("https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/main/ios/" + f, { cf: { cacheTtl: 120, cacheEverything: true } });
      if (!r.ok) return new Response("not found", { status: 404 });
      return new Response(r.body, { headers: { "Content-Type": types[ext], "Cache-Control": "public, max-age=120" } });
    }
    // the page sent to customers: how to install on a TV, an Android phone / tablet and an iPhone (owner, 21 Nov 2026)
    if (p === "/get" || p === "/get/" || p === "/download") {
      const r = await fetch("https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/main/ios/get.html", { cf: { cacheTtl: 120, cacheEverything: true } });
      if (!r.ok) return Response.redirect(url.origin + "/apk", 302);
      return new Response(r.body, { headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "public, max-age=120" } });
    }
    // the app file itself from here (owner, 2 Dec 2026: a Chromecast got "problem parsing the package" from Downloader):
    // GitHub now sends the file from release-assets.githubusercontent.com, a host some TVs' networks / DNS do not reach,
    // so this link no longer sends the device there: it fetches the file and hands it over itself, as an .apk
    // the owner's admin app (owner, 5 Dec 2026): saudi1.1saifsaudi.workers.dev/admin-app
    if (p === "/admin-app" || p === "/admin-app/") return Response.redirect("https://github.com/Saudi23723/Unified-MENA-EPG/releases/download/saudi-admin/SAUDI_Admin.apk", 302);
    if (p === "/apk" || p === "/apk/" || p === "/apk/SAUDI1.apk") {
      const r = await fetch("https://github.com/Saudi23723/Unified-MENA-EPG/releases/download/saudi1/SAUDI1.apk", { redirect: "follow" });
      if (!r.ok) return Response.redirect("https://github.com/Saudi23723/Unified-MENA-EPG/releases/download/saudi1/SAUDI1.apk", 302);
      const h = { "Content-Type": "application/vnd.android.package-archive", "Content-Disposition": "attachment; filename=SAUDI1.apk", "Cache-Control": "no-store" };
      const len = r.headers.get("Content-Length"); if (len) h["Content-Length"] = len;
      return new Response(r.body, { headers: h });
    }

    // ---- the owner's admin page ----
    if (p === "/" || p === "/admin") return new Response(PAGE, { headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store" } });

    if (p === "/admin/api/state") {
      const set = await env.DB.prepare("SELECT v FROM admin WHERE k='hash'").first();
      return json({ setup: !set, signed: await authed(env, req), playlists: Object.keys(PLAYLISTS) });
    }
    if (p === "/admin/api/login" && req.method === "POST") {
      const { password, setup } = await req.json();
      if (!password || password.length < 8) return json({ error: "The password needs at least 8 characters" }, 400);
      const h = await env.DB.prepare("SELECT v FROM admin WHERE k='hash'").first();
      const s = await env.DB.prepare("SELECT v FROM admin WHERE k='salt'").first();
      if (!h) {  // first open: the owner chooses the password (only with the one-time setup link)
        if (!env.SETUP_KEY || setup !== env.SETUP_KEY) return json({ error: "Use the setup link" }, 403);
        const salt = b64(crypto.getRandomValues(new Uint8Array(16)));
        await env.DB.batch([
          env.DB.prepare("INSERT INTO admin (k,v) VALUES ('salt',?)").bind(salt),
          env.DB.prepare("INSERT INTO admin (k,v) VALUES ('hash',?)").bind(await hash(password, salt)),
        ]);
      } else if ((await hash(password, s.v)) !== h.v) {
        await new Promise((r) => setTimeout(r, 1500));
        return json({ error: "Wrong password" }, 401);
      }
      const token = b64(crypto.getRandomValues(new Uint8Array(24))).replace(/\+/g, "-").replace(/\//g, "_").replace(/=/g, "");
      await env.DB.prepare("INSERT INTO sessions (token, until) VALUES (?,?)").bind(token, Date.now() + 30 * 86400000).run();
      return new Response(JSON.stringify({ ok: true }), { headers: { ...J,
        "Set-Cookie": `s1=${token}; Path=/; Max-Age=2592000; HttpOnly; Secure; SameSite=Strict` } });
    }
    if (p.startsWith("/admin/api/")) {
      if (!(await authed(env, req))) return json({ error: "Sign in" }, 401);
      // the last health reports of all devices, newest first, with the device's name
      if (p === "/admin/api/health") {
        const r = await env.DB.prepare("SELECT h.id, h.code, h.t, h.kind, h.ver, h.info, d.name FROM health h LEFT JOIN devices d ON d.code=h.code ORDER BY h.id DESC LIMIT 100").all();
        return json({ health: r.results || [] });
      }
      if (p === "/admin/api/health/clear" && req.method === "POST") {
        await env.DB.prepare("DELETE FROM health").run();
        return json({ ok: true });
      }
      if (p === "/admin/api/devices") {
        const r = await env.DB.prepare("SELECT code, created, seen, model, name, grp, playlist, expires, active, login IS NOT NULL AS has_login FROM devices ORDER BY seen DESC").all();
        const ex = await env.DB.prepare("SELECT code, playlist FROM extras").all();
        const by = {};
        for (const e of ex.results || []) (by[e.code] = by[e.code] || []).push(e.playlist);
        const vp = await env.DB.prepare("SELECT code FROM vpn").all();
        const hv = new Set((vp.results || []).map((x) => x.code));
        const prs = await env.DB.prepare("SELECT code, used_by FROM promo WHERE used_by IS NOT NULL").all();
        const pb = {};
        for (const x of prs.results || []) pb[x.used_by] = x.code;
        const pl = await env.DB.prepare("SELECT code, t, country, city, vpn FROM place").all();
        const wb = {};
        for (const x of pl.results || []) wb[x.code] = x;
        const wl = await env.DB.prepare("SELECT code, name FROM welcome").all();
        const wn = {};
        for (const x of wl.results || []) wn[x.code] = x.name;
        const nw = await env.DB.prepare("SELECT code, t, playlist, kind, title FROM now").all();
        const nb = {};
        for (const n of nw.results || []) nb[n.code] = n;
        return json({ devices: (r.results || []).map((d) => ({ ...d, extras: by[d.code] || [], has_vpn: hv.has(d.code), promo: pb[d.code] || "",
          now_t: nb[d.code]?.t || 0, now_playlist: nb[d.code]?.playlist || "", now_kind: nb[d.code]?.kind || "", now_title: nb[d.code]?.title || "",
          welcome: wn[d.code] || "", country: wb[d.code]?.country || "", city: wb[d.code]?.city || "", on_vpn: !!wb[d.code]?.vpn, place_t: wb[d.code]?.t || 0 })) });
      }
      if (p === "/admin/api/group" && req.method === "POST") {
        const b = await req.json();
        const code = String(b.code || "").replace(/\D/g, "");
        await env.DB.prepare("UPDATE devices SET grp=? WHERE code=?").bind(String(b.grp || "").trim().slice(0, 40), code).run();
        return json({ ok: true });
      }
      if (p === "/admin/api/pay") {
        if (req.method === "POST") {
          const b = await req.json();
          const link = String(b.link || "").trim();
          if (link && !/^https:\/\/[a-z0-9.-]+\//i.test(link) && !/^@?[A-Za-z0-9_-]{3,40}$/.test(link)) return json({ error: "اكتب اسم المستخدم على Venmo بس (حروف وأرقام و - و _)" }, 400);
          await env.DB.batch([
            env.DB.prepare("INSERT OR REPLACE INTO admin (k,v) VALUES ('pay_price',?)").bind(String(b.price || "").slice(0, 30)),
            env.DB.prepare("INSERT OR REPLACE INTO admin (k,v) VALUES ('pay_link',?)").bind(link.slice(0, 300)),
            env.DB.prepare("INSERT OR REPLACE INTO admin (k,v) VALUES ('pay_on',?)").bind(b.on ? "1" : "0"),
          ]);
          return json({ ok: true });
        }
        return json({ price: await adminV("pay_price"), link: await adminV("pay_link"), on: (await adminV("pay_on")) === "1", has_key: !!env.STRIPE_KEY });
      }
      if (p === "/admin/api/promos") {
        const r = await env.DB.prepare("SELECT code, created, note, used_by, used_at FROM promo ORDER BY created DESC").all();
        return json({ promos: r.results || [] });
      }
      if (p === "/admin/api/promo" && req.method === "POST") {
        const b = await req.json();
        const n = Math.max(1, Math.min(20, Number(b.n) || 1));
        const A = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";   // no 0/O, 1/I: read out loud without mistakes
        const codes = [];
        for (let i = 0; i < n; i++) {
          const r = crypto.getRandomValues(new Uint8Array(8));
          const c = Array.from(r, (x) => A[x % A.length]).join("");
          await env.DB.prepare("INSERT OR IGNORE INTO promo (code, created, note) VALUES (?,?,?)").bind(c, Date.now() + i, String(b.note || "").slice(0, 60)).run();
          codes.push(c);
        }
        return json({ ok: true, codes });
      }
      if (p === "/admin/api/promo_delete" && req.method === "POST") {
        const { code } = await req.json();
        await env.DB.prepare("DELETE FROM promo WHERE code=?").bind(String(code)).run();
        return json({ ok: true });
      }
      if (p === "/admin/api/vpn" && req.method === "POST") {
        const b = await req.json();
        const code = String(b.code || "").replace(/\D/g, "");
        const conf = String(b.conf || "").trim();
        if (!conf) { await env.DB.prepare("DELETE FROM vpn WHERE code=?").bind(code).run(); return json({ ok: true }); }
        if (!/\[Interface\]/i.test(conf) || !/\[Peer\]/i.test(conf) || !/PrivateKey\s*=/i.test(conf)) return json({ error: "هذا مش ملف WireGuard (.conf) — من Proton: Downloads ← WireGuard configuration" }, 400);
        await env.DB.prepare("INSERT OR REPLACE INTO vpn (code, conf) VALUES (?,?)").bind(code, await seal(env, { conf })).run();
        return json({ ok: true });
      }
      if (p === "/admin/api/extra" && req.method === "POST") {
        const b = await req.json();
        const code = String(b.code || "").replace(/\D/g, "");
        if (!PLAYLISTS[b.playlist]) return json({ error: "Unknown playlist" }, 400);
        if (b.remove) { await env.DB.prepare("DELETE FROM extras WHERE code=? AND playlist=?").bind(code, b.playlist).run(); return json({ ok: true }); }
        if (!b.user || !b.pass) return json({ error: "اكتب اليوزر والباسوورد" }, 400);
        const d = await env.DB.prepare("SELECT code FROM devices WHERE code=?").bind(code).first();
        if (!d) return json({ error: "احفظ الجهاز أول" }, 400);
        await env.DB.prepare("INSERT OR REPLACE INTO extras (code, playlist, login) VALUES (?,?,?)")
          .bind(code, b.playlist, await seal(env, { user: String(b.user).trim(), pass: String(b.pass).trim() })).run();
        return json({ ok: true });
      }
      if (p === "/admin/api/save" && req.method === "POST") {
        const b = await req.json();
        const code = String(b.code || "").replace(/\D/g, "");
        if (code.length !== 8) return json({ error: "The device code has 8 digits" }, 400);
        if (b.playlist && !PLAYLISTS[b.playlist]) return json({ error: "Unknown playlist" }, 400);
        const d = await env.DB.prepare("SELECT code, login FROM devices WHERE code=?").bind(code).first();
        const login = b.user && b.pass ? await seal(env, { user: String(b.user).trim(), pass: String(b.pass).trim() }) : d?.login || null;
        const expires = b.expires ? Date.parse(b.expires + "T23:59:59Z") || 0 : 0;
        if (!d) await env.DB.prepare("INSERT INTO devices (code, created, seen, name, playlist, login, expires, active) VALUES (?,?,?,?,?,?,?,1)")
          .bind(code, Date.now(), 0, b.name || "", b.playlist || "", login, expires).run();
        else await env.DB.prepare("UPDATE devices SET name=?, playlist=?, login=?, expires=?, active=? WHERE code=?")
          .bind(b.name || "", b.playlist || "", login, expires, b.active === false ? 0 : 1, code).run();
        if (b.grp !== undefined) await env.DB.prepare("UPDATE devices SET grp=? WHERE code=?").bind(String(b.grp || "").trim().slice(0, 40), code).run();
        if (b.welcome !== undefined) {
          const w = String(b.welcome || "").trim().slice(0, 30);
          if (w) await env.DB.prepare("INSERT OR REPLACE INTO welcome (code, name) VALUES (?,?)").bind(code, w).run();
          else await env.DB.prepare("DELETE FROM welcome WHERE code=?").bind(code).run();
        }
        return json({ ok: true });
      }
      // a device that got a new code (the app was removed and put back): its customer, playlists, VPN, settings
      // backup and history move to the new code (owner, 22 Nov 2026)
      if (p === "/admin/api/recode" && req.method === "POST") {
        const b = await req.json();
        const from = String(b.from || "").replace(/\D/g, ""), to = String(b.to || "").replace(/\D/g, "");
        if (from.length !== 8 || to.length !== 8 || from === to) return json({ error: "كود الجهاز 8 أرقام" }, 400);
        const old = await env.DB.prepare("SELECT code FROM devices WHERE code=?").bind(from).first();
        if (!old) return json({ error: "الجهاز القديم مش موجود" }, 400);
        const taken = await env.DB.prepare("SELECT login FROM devices WHERE code=?").bind(to).first();
        if (taken && taken.login) return json({ error: "الكود الجديد مفعّل على جهاز ثاني" }, 400);
        const tables = ["devices", "extras", "vpn", "now", "place", "backup", "welcome", "health"];
        const st = [];
        for (const t of tables) if (t !== "health") st.push(env.DB.prepare(`DELETE FROM ${t} WHERE code=?`).bind(to));
        for (const t of tables) st.push(env.DB.prepare(`UPDATE ${t} SET code=? WHERE code=?`).bind(to, from));
        await env.DB.batch(st);
        return json({ ok: true });
      }
      if (p === "/admin/api/delete" && req.method === "POST") {
        const { code } = await req.json();
        await env.DB.prepare("DELETE FROM devices WHERE code=?").bind(String(code)).run();
        await env.DB.prepare("DELETE FROM extras WHERE code=?").bind(String(code)).run();
        await env.DB.prepare("DELETE FROM vpn WHERE code=?").bind(String(code)).run();
        await env.DB.prepare("DELETE FROM now WHERE code=?").bind(String(code)).run();
        await env.DB.prepare("DELETE FROM backup WHERE code=?").bind(String(code)).run();
        await env.DB.prepare("DELETE FROM welcome WHERE code=?").bind(String(code)).run();
        return json({ ok: true });
      }
      if (p === "/admin/api/logout" && req.method === "POST") {
        await env.DB.prepare("DELETE FROM sessions WHERE token=?").bind(cookie(req)).run();
        return json({ ok: true });
      }
    }
    return json({ error: "not found" }, 404);
  },
};
export default app;

// the admin page (scratch source: admin.html), stored as base64 so the upload is plain code
const PAGE = new TextDecoder().decode(Uint8Array.from(atob("PCFkb2N0eXBlIGh0bWw+PGh0bWwgbGFuZz0iYXIiIGRpcj0icnRsIj48aGVhZD48bWV0YSBjaGFyc2V0PSJ1dGYtOCI+PG1ldGEgbmFtZT0idmlld3BvcnQiIGNvbnRlbnQ9IndpZHRoPWRldmljZS13aWR0aCxpbml0aWFsLXNjYWxlPTEiPgo8dGl0bGU+U0FVREkuVFYgwrcg2YTZiNit2Kkg2KfZhNil2K/Yp9ix2Kk8L3RpdGxlPgo8c3R5bGU+Cjpyb290ey0tYmc6IzA5MGMxMjstLXA6IzEyMTcyMjstLXAyOiMxOTIwMmU7LS1wMzojMjIyYjNkOy0tbGluZTojMjMyYzNlOy0tdDojZjJmNGY4Oy0tdDI6IzlhYTNiNTstLXQzOiM2Yjc0ODg7LS1hOiMwMGQ2OGY7LS1hMjojMDBiMzc3Oy0tcjojZmY0ZDVlOy0teTojZmZiMDIwOy0tYjojNGRhM2ZmOy0tc2g6MCAxMHB4IDMwcHggcmdiYSgwLDAsMCwuMzUpfQoqe2JveC1zaXppbmc6Ym9yZGVyLWJveH1odG1sLGJvZHl7aGVpZ2h0OjEwMCV9CmJvZHl7bWFyZ2luOjA7YmFja2dyb3VuZDpyYWRpYWwtZ3JhZGllbnQoMTIwMHB4IDYwMHB4IGF0IDEwMCUgLTEwJSwjMGYyYTIwIDAsdHJhbnNwYXJlbnQgNjAlKSx2YXIoLS1iZyk7Y29sb3I6dmFyKC0tdCk7Zm9udDoxNXB4LzEuNTUgc3lzdGVtLXVpLC1hcHBsZS1zeXN0ZW0sIlNlZ29lIFVJIixUYWhvbWEsc2Fucy1zZXJpZn0KYXtjb2xvcjppbmhlcml0fS5oaWRle2Rpc3BsYXk6bm9uZSFpbXBvcnRhbnR9Lm11dGVke2NvbG9yOnZhcigtLXQyKX0uY29kZXtmb250LWZhbWlseTp1aS1tb25vc3BhY2UsTWVubG8sbW9ub3NwYWNlO2xldHRlci1zcGFjaW5nOjEuNXB4O2RpcmVjdGlvbjpsdHI7ZGlzcGxheTppbmxpbmUtYmxvY2s7d2hpdGUtc3BhY2U6bm93cmFwfQouc2hlbGx7ZGlzcGxheTpncmlkO2dyaWQtdGVtcGxhdGUtY29sdW1uczoyNDBweCAxZnI7bWluLWhlaWdodDoxMDB2aH0KYXNpZGV7YmFja2dyb3VuZDpyZ2JhKDE4LDIzLDM0LC44NSk7YmFja2Ryb3AtZmlsdGVyOmJsdXIoMTBweCk7Ym9yZGVyLWxlZnQ6MXB4IHNvbGlkIHZhcigtLWxpbmUpO3BhZGRpbmc6MjJweCAxNHB4O3Bvc2l0aW9uOnN0aWNreTt0b3A6MDtoZWlnaHQ6MTAwdmg7ZGlzcGxheTpmbGV4O2ZsZXgtZGlyZWN0aW9uOmNvbHVtbjtnYXA6NnB4fQouYnJhbmR7Zm9udC1zaXplOjI0cHg7Zm9udC13ZWlnaHQ6ODAwO2xldHRlci1zcGFjaW5nOi41cHg7cGFkZGluZzo0cHggMTBweCAxOHB4O2RpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpyaWdodH0uYnJhbmQgYntjb2xvcjp2YXIoLS1hKX0KLm5hdntkaXNwbGF5OmZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2dhcDoxMHB4O3BhZGRpbmc6MTFweCAxMnB4O2JvcmRlci1yYWRpdXM6MTJweDtjb2xvcjp2YXIoLS10Mik7Y3Vyc29yOnBvaW50ZXI7Zm9udC13ZWlnaHQ6NjAwO2JvcmRlcjowO2JhY2tncm91bmQ6bm9uZTt3aWR0aDoxMDAlO3RleHQtYWxpZ246cmlnaHQ7Zm9udC1zaXplOjE1cHh9Ci5uYXY6aG92ZXJ7YmFja2dyb3VuZDp2YXIoLS1wMik7Y29sb3I6dmFyKC0tdCl9Lm5hdi5vbntiYWNrZ3JvdW5kOmxpbmVhci1ncmFkaWVudCg5MGRlZyx0cmFuc3BhcmVudCxyZ2JhKDAsMjE0LDE0MywuMTYpKTtjb2xvcjp2YXIoLS10KTtib3gtc2hhZG93Omluc2V0IC0zcHggMCAwIHZhcigtLWEpfQoubmF2IC5pY3t3aWR0aDoyMnB4O3RleHQtYWxpZ246Y2VudGVyfS5zcGFjZXJ7ZmxleDoxfQptYWlue3BhZGRpbmc6MjZweCAzMHB4IDYwcHg7bWF4LXdpZHRoOjEyNDBweDt3aWR0aDoxMDAlfQoudG9we2Rpc3BsYXk6ZmxleDthbGlnbi1pdGVtczpjZW50ZXI7anVzdGlmeS1jb250ZW50OnNwYWNlLWJldHdlZW47Z2FwOjE0cHg7bWFyZ2luLWJvdHRvbToyMnB4O2ZsZXgtd3JhcDp3cmFwfQpoMXttYXJnaW46MDtmb250LXNpemU6MjZweH1oMnttYXJnaW46MCAwIDRweDtmb250LXNpemU6MThweH0uc3Vie2NvbG9yOnZhcigtLXQyKTttYXJnaW46MnB4IDAgMH0KLmJ0bntiYWNrZ3JvdW5kOnZhcigtLWEpO2NvbG9yOiMwMzE0MGM7Ym9yZGVyOjA7Ym9yZGVyLXJhZGl1czoxMXB4O3BhZGRpbmc6MTFweCAxOHB4O2ZvbnQtd2VpZ2h0OjgwMDtmb250LXNpemU6MTQuNXB4O2N1cnNvcjpwb2ludGVyO2Rpc3BsYXk6aW5saW5lLWZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2dhcDo4cHg7dHJhbnNpdGlvbjouMTVzfQouYnRuOmhvdmVye2JhY2tncm91bmQ6dmFyKC0tYTIpfS5idG4uZ2hvc3R7YmFja2dyb3VuZDp2YXIoLS1wMik7Y29sb3I6dmFyKC0tdCk7Ym9yZGVyOjFweCBzb2xpZCB2YXIoLS1saW5lKX0uYnRuLmdob3N0OmhvdmVye2JhY2tncm91bmQ6dmFyKC0tcDMpfQouYnRuLnJlZHtiYWNrZ3JvdW5kOnJnYmEoMjU1LDc3LDk0LC4xNCk7Y29sb3I6dmFyKC0tcik7Ym9yZGVyOjFweCBzb2xpZCByZ2JhKDI1NSw3Nyw5NCwuMzUpfS5idG4uc217cGFkZGluZzo3cHggMTJweDtmb250LXNpemU6MTNweDtib3JkZXItcmFkaXVzOjlweH0KLnN0YXRze2Rpc3BsYXk6Z3JpZDtncmlkLXRlbXBsYXRlLWNvbHVtbnM6cmVwZWF0KGF1dG8tZml0LG1pbm1heCgxMzhweCwxZnIpKTtnYXA6MTRweDttYXJnaW4tYm90dG9tOjIycHh9Ci5zdGF0e2JhY2tncm91bmQ6bGluZWFyLWdyYWRpZW50KDE4MGRlZyx2YXIoLS1wMiksdmFyKC0tcCkpO2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7Ym9yZGVyLXJhZGl1czoxNnB4O3BhZGRpbmc6MTZweCAxOHB4O2JveC1zaGFkb3c6dmFyKC0tc2gpO2N1cnNvcjpwb2ludGVyO3RyYW5zaXRpb246LjE1c30KLnN0YXQ6aG92ZXJ7dHJhbnNmb3JtOnRyYW5zbGF0ZVkoLTJweCk7Ym9yZGVyLWNvbG9yOiMyZjNhNTJ9Ci5zdGF0IC5ue2ZvbnQtc2l6ZTozMHB4O2ZvbnQtd2VpZ2h0OjgwMDttYXJnaW4tdG9wOjRweH0uc3RhdCAubHtjb2xvcjp2YXIoLS10Mik7Zm9udC1zaXplOjEzcHg7ZGlzcGxheTpmbGV4O2FsaWduLWl0ZW1zOmNlbnRlcjtnYXA6N3B4fQouZG90e3dpZHRoOjlweDtoZWlnaHQ6OXB4O2JvcmRlci1yYWRpdXM6NTAlO2Rpc3BsYXk6aW5saW5lLWJsb2NrfQouY2FyZHtiYWNrZ3JvdW5kOnZhcigtLXApO2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7Ym9yZGVyLXJhZGl1czoxOHB4O2JveC1zaGFkb3c6dmFyKC0tc2gpfQouY2FyZC1oe2Rpc3BsYXk6ZmxleDthbGlnbi1pdGVtczpjZW50ZXI7anVzdGlmeS1jb250ZW50OnNwYWNlLWJldHdlZW47Z2FwOjEycHg7cGFkZGluZzoxNnB4IDE4cHg7Ym9yZGVyLWJvdHRvbToxcHggc29saWQgdmFyKC0tbGluZSk7ZmxleC13cmFwOndyYXB9Ci50b29sc3tkaXNwbGF5OmZsZXg7Z2FwOjhweDtmbGV4LXdyYXA6d3JhcDthbGlnbi1pdGVtczpjZW50ZXJ9Ci5zZWFyY2h7YmFja2dyb3VuZDp2YXIoLS1wMik7Ym9yZGVyOjFweCBzb2xpZCB2YXIoLS1saW5lKTtib3JkZXItcmFkaXVzOjExcHg7cGFkZGluZzo5cHggMTJweDtjb2xvcjp2YXIoLS10KTttaW4td2lkdGg6MjQwcHg7Zm9udC1zaXplOjE0cHh9Ci5jaGlwe2JhY2tncm91bmQ6dmFyKC0tcDIpO2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7Y29sb3I6dmFyKC0tdDIpO2JvcmRlci1yYWRpdXM6OTlweDtwYWRkaW5nOjZweCAxM3B4O2ZvbnQtc2l6ZToxM3B4O2N1cnNvcjpwb2ludGVyO2ZvbnQtd2VpZ2h0OjYwMH0KLmNoaXAub257YmFja2dyb3VuZDpyZ2JhKDAsMjE0LDE0MywuMTQpO2JvcmRlci1jb2xvcjpyZ2JhKDAsMjE0LDE0MywuNSk7Y29sb3I6dmFyKC0tYSl9Ci53cmFwe292ZXJmbG93LXg6YXV0b310YWJsZXt3aWR0aDoxMDAlO2JvcmRlci1jb2xsYXBzZTpjb2xsYXBzZX0KdGgsdGR7dGV4dC1hbGlnbjpyaWdodDtwYWRkaW5nOjEycHggMTRweDtib3JkZXItYm90dG9tOjFweCBzb2xpZCB2YXIoLS1saW5lKTtmb250LXNpemU6MTRweDt2ZXJ0aWNhbC1hbGlnbjptaWRkbGV9CnRoe2NvbG9yOnZhcigtLXQzKTtmb250LXdlaWdodDo3MDA7Zm9udC1zaXplOjEycHg7dGV4dC10cmFuc2Zvcm06dXBwZXJjYXNlO2xldHRlci1zcGFjaW5nOi41cHh9CnRib2R5IHRye3RyYW5zaXRpb246LjEycztjdXJzb3I6cG9pbnRlcn10Ym9keSB0cjpob3ZlcntiYWNrZ3JvdW5kOnJnYmEoMjU1LDI1NSwyNTUsLjAyNSl9Ci53aG8gYntkaXNwbGF5OmJsb2NrfS53aG8gc21hbGx7Y29sb3I6dmFyKC0tdDMpfQoudGFne2Rpc3BsYXk6aW5saW5lLWZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2dhcDo2cHg7cGFkZGluZzozcHggMTBweDtib3JkZXItcmFkaXVzOjk5cHg7Zm9udC1zaXplOjEycHg7YmFja2dyb3VuZDp2YXIoLS1wMyk7bWFyZ2luOjJweCAwIDJweCA0cHg7Zm9udC13ZWlnaHQ6NjAwfQouc3R7ZGlzcGxheTppbmxpbmUtZmxleDthbGlnbi1pdGVtczpjZW50ZXI7Z2FwOjdweDtmb250LXdlaWdodDo3MDA7Zm9udC1zaXplOjEzcHh9Ci5zLW9ue2NvbG9yOnZhcigtLWEpfS5zLXdhaXR7Y29sb3I6dmFyKC0tYil9LnMtZXhwe2NvbG9yOnZhcigtLXIpfS5zLW9mZntjb2xvcjp2YXIoLS10Myl9LnMtc29vbntjb2xvcjp2YXIoLS15KX0KLm9ubGluZXt3aWR0aDo4cHg7aGVpZ2h0OjhweDtib3JkZXItcmFkaXVzOjUwJTtiYWNrZ3JvdW5kOnZhcigtLWEpO2JveC1zaGFkb3c6MCAwIDAgNHB4IHJnYmEoMCwyMTQsMTQzLC4xOCk7ZGlzcGxheTppbmxpbmUtYmxvY2t9Ci5lbXB0eXtwYWRkaW5nOjQwcHg7dGV4dC1hbGlnbjpjZW50ZXI7Y29sb3I6dmFyKC0tdDIpfQovKiBkcmF3ZXIgKi8KLnNjcmlte3Bvc2l0aW9uOmZpeGVkO2luc2V0OjA7YmFja2dyb3VuZDpyZ2JhKDAsMCwwLC41NSk7YmFja2Ryb3AtZmlsdGVyOmJsdXIoMnB4KTt6LWluZGV4OjIwO29wYWNpdHk6MDtwb2ludGVyLWV2ZW50czpub25lO3RyYW5zaXRpb246LjJzfQouc2NyaW0ub3BlbntvcGFjaXR5OjE7cG9pbnRlci1ldmVudHM6YXV0b30KLmRyYXdlcntwb3NpdGlvbjpmaXhlZDt0b3A6MDtib3R0b206MDtsZWZ0OjA7d2lkdGg6bWluKDUyMHB4LDEwMCUpO2JhY2tncm91bmQ6dmFyKC0tcCk7Ym9yZGVyLXJpZ2h0OjFweCBzb2xpZCB2YXIoLS1saW5lKTt6LWluZGV4OjIxO3RyYW5zZm9ybTp0cmFuc2xhdGVYKC0xMDAlKTt0cmFuc2l0aW9uOi4yNXMgY3ViaWMtYmV6aWVyKC4yLC44LC4yLDEpO2Rpc3BsYXk6ZmxleDtmbGV4LWRpcmVjdGlvbjpjb2x1bW47Ym94LXNoYWRvdzp2YXIoLS1zaCl9Ci5kcmF3ZXIub3Blbnt0cmFuc2Zvcm06bm9uZX0KLmRoe3BhZGRpbmc6MjBweCAyMnB4O2JvcmRlci1ib3R0b206MXB4IHNvbGlkIHZhcigtLWxpbmUpO2Rpc3BsYXk6ZmxleDtqdXN0aWZ5LWNvbnRlbnQ6c3BhY2UtYmV0d2VlbjthbGlnbi1pdGVtczpjZW50ZXJ9Ci5kYntwYWRkaW5nOjZweCAyMnB4IDIycHg7b3ZlcmZsb3c6YXV0bztmbGV4OjE7bWluLWhlaWdodDowfS5kZntwYWRkaW5nOjE2cHggMjJweDtib3JkZXItdG9wOjFweCBzb2xpZCB2YXIoLS1saW5lKTtkaXNwbGF5OmZsZXg7Z2FwOjEwcHg7ZmxleC13cmFwOndyYXB9Ci5zZWN7bWFyZ2luLXRvcDoyMHB4O3BhZGRpbmc6MTZweDtib3JkZXI6MXB4IHNvbGlkIHZhcigtLWxpbmUpO2JvcmRlci1yYWRpdXM6MTRweDtiYWNrZ3JvdW5kOnZhcigtLXAyKX0KLnNlYyBoM3ttYXJnaW46MCAwIDRweDtmb250LXNpemU6MTRweDtjb2xvcjp2YXIoLS1hKTtkaXNwbGF5OmZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2dhcDo4cHh9CmxhYmVse2Rpc3BsYXk6YmxvY2s7Y29sb3I6dmFyKC0tdDIpO2ZvbnQtc2l6ZToxMi41cHg7bWFyZ2luOjEycHggMCA1cHg7Zm9udC13ZWlnaHQ6NjAwfQppbnB1dCxzZWxlY3R7d2lkdGg6MTAwJTtiYWNrZ3JvdW5kOnZhcigtLWJnKTtjb2xvcjp2YXIoLS10KTtib3JkZXI6MXB4IHNvbGlkIHZhcigtLWxpbmUpO2JvcmRlci1yYWRpdXM6MTBweDtwYWRkaW5nOjExcHggMTJweDtmb250LXNpemU6MTVweH0KaW5wdXQ6Zm9jdXMsc2VsZWN0OmZvY3Vze291dGxpbmU6MnB4IHNvbGlkIHZhcigtLWEpO2JvcmRlci1jb2xvcjp0cmFuc3BhcmVudH0KLmdyaWQye2Rpc3BsYXk6Z3JpZDtncmlkLXRlbXBsYXRlLWNvbHVtbnM6MWZyIDFmcjtnYXA6MTBweH0ucXVpY2t7ZGlzcGxheTpmbGV4O2dhcDo2cHg7bWFyZ2luLXRvcDo4cHg7ZmxleC13cmFwOndyYXB9Ci54bHtkaXNwbGF5OmZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2p1c3RpZnktY29udGVudDpzcGFjZS1iZXR3ZWVuO3BhZGRpbmc6OXB4IDEycHg7Ym9yZGVyOjFweCBzb2xpZCB2YXIoLS1saW5lKTtib3JkZXItcmFkaXVzOjEwcHg7bWFyZ2luLXRvcDo4cHg7YmFja2dyb3VuZDp2YXIoLS1iZyl9Ci5tc2d7bWluLWhlaWdodDoyMnB4O21hcmdpbi10b3A6MTBweDtmb250LXdlaWdodDo2MDB9Lm9re2NvbG9yOnZhcigtLWEpfS5iYWR7Y29sb3I6dmFyKC0tcil9Ci5zd2l0Y2h7ZGlzcGxheTpmbGV4O2FsaWduLWl0ZW1zOmNlbnRlcjtqdXN0aWZ5LWNvbnRlbnQ6c3BhY2UtYmV0d2VlbjttYXJnaW4tdG9wOjEycHh9Ci50Z3twb3NpdGlvbjpyZWxhdGl2ZTt3aWR0aDo0NnB4O2hlaWdodDoyNnB4O2JhY2tncm91bmQ6dmFyKC0tcDMpO2JvcmRlci1yYWRpdXM6OTlweDtjdXJzb3I6cG9pbnRlcjt0cmFuc2l0aW9uOi4ycztib3JkZXI6MH0KLnRnOjphZnRlcntjb250ZW50OiIiO3Bvc2l0aW9uOmFic29sdXRlO3RvcDozcHg7cmlnaHQ6M3B4O3dpZHRoOjIwcHg7aGVpZ2h0OjIwcHg7Ym9yZGVyLXJhZGl1czo1MCU7YmFja2dyb3VuZDojZmZmO3RyYW5zaXRpb246LjJzfQoudGcub257YmFja2dyb3VuZDp2YXIoLS1hKX0udGcub246OmFmdGVye3JpZ2h0OjIzcHh9Ci5sb2dpbnttYXgtd2lkdGg6NDIwcHg7bWFyZ2luOjEydmggYXV0bztwYWRkaW5nOjI4cHh9Ci50b2FzdHtwb3NpdGlvbjpmaXhlZDtib3R0b206MjJweDtsZWZ0OjUwJTt0cmFuc2Zvcm06dHJhbnNsYXRlWCgtNTAlKSB0cmFuc2xhdGVZKDMwcHgpO2JhY2tncm91bmQ6dmFyKC0tcDMpO2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7cGFkZGluZzoxMnB4IDE4cHg7Ym9yZGVyLXJhZGl1czoxMnB4O29wYWNpdHk6MDt0cmFuc2l0aW9uOi4yNXM7ei1pbmRleDo0MDtmb250LXdlaWdodDo2MDB9Ci50b2FzdC5zaG93e29wYWNpdHk6MTt0cmFuc2Zvcm06dHJhbnNsYXRlWCgtNTAlKX0KLmhlbHB7ZGlzcGxheTpncmlkO2dyaWQtdGVtcGxhdGUtY29sdW1uczpyZXBlYXQoYXV0by1maXQsbWlubWF4KDI2MHB4LDFmcikpO2dhcDoxNHB4fQouaGVscCAuY2FyZHtwYWRkaW5nOjE4cHh9LmhlbHAgb2x7bWFyZ2luOjhweCAwIDA7cGFkZGluZy1pbmxpbmUtc3RhcnQ6MjBweDtjb2xvcjp2YXIoLS10Mil9Ci5waWxse2ZvbnQtc2l6ZToxMXB4O3BhZGRpbmc6MnB4IDhweDtib3JkZXItcmFkaXVzOjk5cHg7YmFja2dyb3VuZDp2YXIoLS1wMyk7Y29sb3I6dmFyKC0tdDIpfQpAbWVkaWEgKG1heC13aWR0aDo4MjBweCl7LnNoZWxse2dyaWQtdGVtcGxhdGUtY29sdW1uczoxZnJ9YXNpZGV7cG9zaXRpb246c3RhdGljO2hlaWdodDphdXRvO2ZsZXgtZGlyZWN0aW9uOnJvdztvdmVyZmxvdy14OmF1dG87cGFkZGluZzoxMHB4O2JvcmRlcjowO2JvcmRlci1ib3R0b206MXB4IHNvbGlkIHZhcigtLWxpbmUpfQogLmJyYW5ke3BhZGRpbmc6NnB4IDEwcHh9Lm5hdnt3aWR0aDphdXRvO3doaXRlLXNwYWNlOm5vd3JhcH0uc3BhY2Vye2Rpc3BsYXk6bm9uZX1tYWlue3BhZGRpbmc6MThweCAxNHB4fS5zZWFyY2h7bWluLXdpZHRoOjA7ZmxleDoxfQogLmhpZGUtbXtkaXNwbGF5Om5vbmV9dGgsdGR7cGFkZGluZzoxMHB4IDhweH19Ci5ub3dvbiwubm93b2Zme2Rpc3BsYXk6YmxvY2s7bWFyZ2luLXRvcDo0cHg7Zm9udC1zaXplOjEycHg7bGluZS1oZWlnaHQ6MS41O3doaXRlLXNwYWNlOm5vcm1hbH0ubm93b257Y29sb3I6dmFyKC0tYSl9Lm5vd29mZntjb2xvcjp2YXIoLS10Myl9LndoZXJle2Rpc3BsYXk6YmxvY2s7bWFyZ2luLXRvcDoycHh9LnZwbm9ue2NvbG9yOiMyZTlkNWI7Zm9udC13ZWlnaHQ6NjAwfQp0ci5ncnAgdGR7YmFja2dyb3VuZDp2YXIoLS1jYXJkMixyZ2JhKDI1NSwyNTUsMjU1LC4wNSkpO2ZvbnQtd2VpZ2h0OjcwMDtwYWRkaW5nOjEwcHggMTRweDtib3JkZXItdG9wOjFweCBzb2xpZCByZ2JhKDI1NSwyNTUsMjU1LC4wOCl9PC9zdHlsZT48L2hlYWQ+PGJvZHk+Cgo8ZGl2IGlkPSJsb2dpbiIgY2xhc3M9ImNhcmQgbG9naW4gaGlkZSI+CiAgPGRpdiBjbGFzcz0iYnJhbmQiIHN0eWxlPSJwYWRkaW5nOjAgMCAxMHB4Ij5TQVVESTxiPi5UVjwvYj48L2Rpdj4KICA8aDIgaWQ9Imx0Ij7Yr9iu2YjZhCDZhNmI2K3YqSDYp9mE2KXYr9in2LHYqTwvaDI+PHAgaWQ9ImxoIiBjbGFzcz0ibXV0ZWQiPjwvcD4KICA8bGFiZWw+2YPZhNmF2Kkg2KfZhNiz2LE8L2xhYmVsPjxpbnB1dCBpZD0icHciIHR5cGU9InBhc3N3b3JkIiBhdXRvY29tcGxldGU9ImN1cnJlbnQtcGFzc3dvcmQiPgogIDxkaXYgc3R5bGU9Im1hcmdpbi10b3A6MTZweCI+PGJ1dHRvbiBpZD0iZ28iIGNsYXNzPSJidG4iIHN0eWxlPSJ3aWR0aDoxMDAlO2p1c3RpZnktY29udGVudDpjZW50ZXIiPtiv2K7ZiNmEPC9idXR0b24+PC9kaXY+PGRpdiBpZD0ibG0iIGNsYXNzPSJtc2cgYmFkIj48L2Rpdj4KPC9kaXY+Cgo8ZGl2IGlkPSJhcHAiIGNsYXNzPSJzaGVsbCBoaWRlIj4KICA8YXNpZGU+CiAgICA8ZGl2IGNsYXNzPSJicmFuZCI+U0FVREk8Yj4uVFY8L2I+PC9kaXY+CiAgICA8YnV0dG9uIGNsYXNzPSJuYXYgb24iIGRhdGEtdj0iZGFzaCI+PHNwYW4gY2xhc3M9ImljIj7il6c8L3NwYW4+INmE2YjYrdipINin2YTYqtit2YPZhTwvYnV0dG9uPgogICAgPGJ1dHRvbiBjbGFzcz0ibmF2IiBkYXRhLXY9ImRldnMiPjxzcGFuIGNsYXNzPSJpYyI+4pakPC9zcGFuPiDYp9mE2KPYrNmH2LLYqTwvYnV0dG9uPgogICAgPGJ1dHRvbiBjbGFzcz0ibmF2IiBkYXRhLXY9ImVwZyI+PHNwYW4gY2xhc3M9ImljIj7wn5OhPC9zcGFuPiDYp9mE2K/ZhNmK2YQgKEVQRyk8L2J1dHRvbj4KICAgIDxidXR0b24gY2xhc3M9Im5hdiIgZGF0YS12PSJwcm9tbyI+PHNwYW4gY2xhc3M9ImljIj7wn46fPC9zcGFuPiBQcm9tbyBjb2RlczwvYnV0dG9uPgogICAgPGJ1dHRvbiBjbGFzcz0ibmF2IiBkYXRhLXY9InBheSI+PHNwYW4gY2xhc3M9ImljIj7wn5KzPC9zcGFuPiDYp9mE2K/Zgdi5PC9idXR0b24+CiAgICA8YnV0dG9uIGNsYXNzPSJuYXYiIGRhdGEtdj0iaGVscCI+PHNwYW4gY2xhc3M9ImljIj4/PC9zcGFuPiDYt9ix2YrZgtipINin2YTYp9iz2KrYrtiv2KfZhTwvYnV0dG9uPgogICAgPGRpdiBjbGFzcz0ic3BhY2VyIj48L2Rpdj4KICAgIDxidXR0b24gY2xhc3M9Im5hdiIgaWQ9Im91dCI+PHNwYW4gY2xhc3M9ImljIj7ijos8L3NwYW4+INiu2LHZiNisPC9idXR0b24+CiAgPC9hc2lkZT4KICA8bWFpbj4KICAgIDxkaXYgY2xhc3M9InRvcCI+CiAgICAgIDxkaXY+PGgxIGlkPSJ2dCI+2YTZiNit2Kkg2KfZhNiq2K3Zg9mFPC9oMT48cCBjbGFzcz0ic3ViIiBpZD0idnMiPtmG2LjYsdipINiz2LHZiti52Kkg2LnZhNmJINmD2YQg2KfZhNij2KzZh9iy2Kk8L3A+PC9kaXY+CiAgICAgIDxkaXYgY2xhc3M9InRvb2xzIj48YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGlkPSJyZWZyZXNoIj7in7Mg2KrYrdiv2YrYqzwvYnV0dG9uPjxidXR0b24gY2xhc3M9ImJ0biIgaWQ9ImFkZCI+77yLINis2YfYp9iyINis2K/ZitivPC9idXR0b24+PC9kaXY+CiAgICA8L2Rpdj4KCiAgICA8c2VjdGlvbiBpZD0idi1kYXNoIj4KICAgICAgPGRpdiBjbGFzcz0ic3RhdHMiIGlkPSJzdGF0cyI+PC9kaXY+CiAgICAgIDxkaXYgY2xhc3M9ImNhcmQiPgogICAgICAgIDxkaXYgY2xhc3M9ImNhcmQtaCI+PGgyPtmK2K3Yqtin2Kwg2KfZhtiq2KjYp9mH2YM8L2gyPjxzcGFuIGNsYXNzPSJtdXRlZCIgaWQ9ImF0dG4tbiI+PC9zcGFuPjwvZGl2PgogICAgICAgIDxkaXYgY2xhc3M9IndyYXAiPjx0YWJsZT48dGJvZHkgaWQ9ImF0dG4iPjwvdGJvZHk+PC90YWJsZT48L2Rpdj4KICAgICAgPC9kaXY+CiAgICAgIDxkaXYgY2xhc3M9ImNhcmQiPgogICAgICAgIDxkaXYgY2xhc3M9ImNhcmQtaCI+PGgyPti12K3YqSDYp9mE2KrYt9io2YrZgjwvaDI+PHNwYW4gY2xhc3M9Im11dGVkIiBpZD0iaGwtbiI+PC9zcGFuPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgaWQ9ImhsLWNsciI+2YXYs9itPC9idXR0b24+PC9kaXY+CiAgICAgICAgPHAgY2xhc3M9Im11dGVkIj7Zg9mEINmF2LHYqSDYp9mE2KrYt9io2YrZgiDYqNmK2KrYs9mD2ZHYsSDYqNiu2LfYoyDYo9mIINin2YTYtNin2LTYqSDYqNiq2LnZhNmCINi52YTZiSDYo9mKINis2YfYp9iy2Iwg2KjZitmI2LXZhCDZh9mI2YYg2YTYrdin2YTZhyDYtNmIINi12KfYsS48L3A+CiAgICAgICAgPGRpdiBjbGFzcz0id3JhcCI+PHRhYmxlPjx0Ym9keSBpZD0iaGwiPjwvdGJvZHk+PC90YWJsZT48L2Rpdj4KICAgICAgPC9kaXY+CiAgICA8L3NlY3Rpb24+CgogICAgPHNlY3Rpb24gaWQ9InYtZGV2cyIgY2xhc3M9ImhpZGUiPgogICAgICA8ZGl2IGNsYXNzPSJjYXJkIj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkLWgiPgogICAgICAgICAgPGRpdiBjbGFzcz0idG9vbHMiIGlkPSJjaGlwcyI+PC9kaXY+CiAgICAgICAgICA8aW5wdXQgY2xhc3M9InNlYXJjaCIgaWQ9InEiIHBsYWNlaG9sZGVyPSLYqNit2Ks6INmD2YjYr9iMINin2LPZhdiMIHBsYXlsaXN04oCmIj4KICAgICAgICA8L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJ3cmFwIj48dGFibGU+CiAgICAgICAgICA8dGhlYWQ+PHRyPjx0aD7Yp9mE2YPZiNivPC90aD48dGg+2KfZhNiy2KjZiNmGPC90aD48dGg+UGxheWxpc3RzPC90aD48dGg+2KfZhNit2KfZhNipPC90aD48dGggY2xhc3M9ImhpZGUtbSI+2KLYrtixINi42YfZiNixPC90aD48dGggY2xhc3M9ImhpZGUtbSI+2YrZhtiq2YfZijwvdGg+PC90cj48L3RoZWFkPgogICAgICAgICAgPHRib2R5IGlkPSJ0YiI+PC90Ym9keT48L3RhYmxlPjwvZGl2PgogICAgICA8L2Rpdj4KICAgIDwvc2VjdGlvbj4KCiAgICA8c2VjdGlvbiBpZD0idi1lcGciIGNsYXNzPSJoaWRlIj4KICAgICAgPGRpdiBjbGFzcz0ic3RhdHMiIGlkPSJlcGctc3RhdHMiPjwvZGl2PgogICAgICA8ZGl2IGNsYXNzPSJjYXJkIj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkLWgiPjxoMj7Zhdi12KfYr9ixINin2YTYr9mE2YrZhDwvaDI+PHNwYW4gY2xhc3M9Im11dGVkIiBpZD0iZXBnLXQiPjwvc3Bhbj4KICAgICAgICAgIDxkaXYgY2xhc3M9InRvb2xzIj48YSBjbGFzcz0iYnRuIGdob3N0IHNtIiB0YXJnZXQ9Il9ibGFuayIgcmVsPSJub29wZW5lciIgaHJlZj0iaHR0cHM6Ly9naXRodWIuY29tL1NhdWRpMjM3MjMvVW5pZmllZC1NRU5BLUVQRy9hY3Rpb25zL3dvcmtmbG93cy91cGRhdGVfYWxsX2VwZy55bWwiPuKfsyDYqNmG2KfYoSDZg9mEINin2YTYo9iv2YTYqSDYp9mE2KLZhjwvYT4KICAgICAgICAgIDxhIGNsYXNzPSJidG4gZ2hvc3Qgc20iIHRhcmdldD0iX2JsYW5rIiByZWw9Im5vb3BlbmVyIiBocmVmPSJodHRwczovL2dpdGh1Yi5jb20vU2F1ZGkyMzcyMy9VbmlmaWVkLU1FTkEtRVBHL2FjdGlvbnMvd29ya2Zsb3dzL3VwZGF0ZV9hcmdvbl9lcGcueW1sIj7in7Mg2KrYrdiv2YrYqyDYp9mE2YLZhtmI2KfYqjwvYT4KICAgICAgICAgIDxhIGNsYXNzPSJidG4gZ2hvc3Qgc20iIHRhcmdldD0iX2JsYW5rIiByZWw9Im5vb3BlbmVyIiBocmVmPSJodHRwczovL2dpdGh1Yi5jb20vU2F1ZGkyMzcyMy9VbmlmaWVkLU1FTkEtRVBHL2FjdGlvbnMvd29ya2Zsb3dzL2VwZ19tb25pdG9yLnltbCI+4p+zINin2YHYrdi1INmH2LPZhzwvYT48L2Rpdj48L2Rpdj4KICAgICAgICA8cCBjbGFzcz0ibXV0ZWQiIHN0eWxlPSJwYWRkaW5nOjAgMThweCI+2YPZhCDZhti1INiz2KfYudipINio2YrZhtmB2K3YtSDZhNit2KfZhNmHOiDZg9mEINmF2YTZgSDYr9mE2YrZhNiMINmE2YjZitmGINmI2KfYtdmE2Iwg2YjYotiu2LEg2YXYsdipINiq2K3Yr9mR2KsuINin2YTYo9it2YXYsSDZiNin2YLZgdiMINin2YTYo9i12YHYsSDZgtix2ZHYqCDZitiu2YTYtSDYo9mIINmF2Kcg2YHZitmHINio2LHYp9mF2Kwg2K3ZgtmK2YLZitipLiDYp9mE2KPYstix2KfYsSDYqNiq2YHYqtitIEdpdEh1YjogPGI+UnVuIHdvcmtmbG93PC9iPiDZiNio2YrYqti12YTZkditINmE2K3Yp9mE2YcuPC9wPgogICAgICAgIDxkaXYgY2xhc3M9IndyYXAiPjx0YWJsZT48dGhlYWQ+PHRyPjx0aD7Yp9mE2K/ZhNmK2YQ8L3RoPjx0aD7Yp9mE2K3Yp9mE2Kk8L3RoPjx0aD7ZhNmI2YrZhiDZiNin2LXZhDwvdGg+PHRoIGNsYXNzPSJoaWRlLW0iPtio2LHYp9mF2Kw8L3RoPjx0aCBjbGFzcz0iaGlkZS1tIj7Yotiu2LEg2KrYrdiv2YrYqzwvdGg+PC90cj48L3RoZWFkPjx0Ym9keSBpZD0iZXBnLXNyYyI+PC90Ym9keT48L3RhYmxlPjwvZGl2PgogICAgICA8L2Rpdj4KICAgICAgPGRpdiBjbGFzcz0iY2FyZCI+CiAgICAgICAgPGRpdiBjbGFzcz0iY2FyZC1oIj48aDI+2LTZiCDYqNmK2YjYtdmEINmE2YTYqti32KjZitmCPC9oMj48L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJ3cmFwIj48dGFibGU+PHRoZWFkPjx0cj48dGg+2YbZiNi5INin2YTZhdi12K/YsTwvdGg+PHRoPtmC2YbZiNin2Kog2YHZitmH2Kcg2KjYsdin2YXYrDwvdGg+PHRoPtmE2YjZitmGINmI2KfYtdmEPC90aD48L3RyPjwvdGhlYWQ+PHRib2R5IGlkPSJlcGcta2luZHMiPjwvdGJvZHk+PC90YWJsZT48L2Rpdj4KICAgICAgPC9kaXY+CiAgICAgIDxkaXYgY2xhc3M9ImNhcmQiPgogICAgICAgIDxkaXYgY2xhc3M9ImNhcmQtaCI+PGRpdiBjbGFzcz0idG9vbHMiIGlkPSJlcGctcGxzIj48L2Rpdj4KICAgICAgICAgIDxpbnB1dCBjbGFzcz0ic2VhcmNoIiBpZD0iZXBnLXEiIHBsYWNlaG9sZGVyPSLYp9io2K3YqyDYudmGINmC2YbYp9ipINij2Ygg2YXYrNmF2YjYudip4oCmIj48L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJ0b29scyIgc3R5bGU9InBhZGRpbmc6MTBweCAxOHB4IiBpZD0iZXBnLWYiPjwvZGl2PgogICAgICAgIDxkaXYgY2xhc3M9IndyYXAiPjx0YWJsZT48dGhlYWQ+PHRyPjx0aD7Yp9mE2YLZhtin2Kk8L3RoPjx0aD7Yp9mE2YXYrNmF2YjYudipPC90aD48dGg+2KfZhNiv2YTZitmEPC90aD48dGg+2YfYs9mHIC8g2KjYudiv2YfYpzwvdGg+PC90cj48L3RoZWFkPjx0Ym9keSBpZD0iZXBnLWNoIj48L3Rib2R5PjwvdGFibGU+PC9kaXY+CiAgICAgICAgPHAgY2xhc3M9Im11dGVkIiBzdHlsZT0icGFkZGluZzo4cHggMThweCIgaWQ9ImVwZy1tb3JlIj48L3A+CiAgICAgIDwvZGl2PgogICAgPC9zZWN0aW9uPgoKICAgIDxzZWN0aW9uIGlkPSJ2LXByb21vIiBjbGFzcz0iaGlkZSI+CiAgICAgIDxkaXYgY2xhc3M9ImNhcmQiPgogICAgICAgIDxkaXYgY2xhc3M9ImNhcmQtaCI+PGgyPtmD2YjYryDYrNiv2YrYrzwvaDI+PHNwYW4gY2xhc3M9Im11dGVkIiBpZD0icHJvbW8tbiI+PC9zcGFuPjwvZGl2PgogICAgICAgIDxkaXYgc3R5bGU9InBhZGRpbmc6MTRweCAxOHB4O2Rpc3BsYXk6ZmxleDtnYXA6MTBweDtmbGV4LXdyYXA6d3JhcDthbGlnbi1pdGVtczplbmQiPgogICAgICAgICAgPGRpdj48bGFiZWw+2YTZhdmK2YbYnyAo2YXZhNin2K3YuNipINil2YTZgyk8L2xhYmVsPjxpbnB1dCBpZD0icG5vdGUiIHBsYWNlaG9sZGVyPSLZhdir2YTYp9mLOiDYo9io2Ygg2KPYrdmF2K8iPjwvZGl2PgogICAgICAgICAgPGRpdj48bGFiZWw+2KfZhNi52K/YrzwvbGFiZWw+PHNlbGVjdCBpZD0icGNvdW50Ij48b3B0aW9uPjE8L29wdGlvbj48b3B0aW9uPjM8L29wdGlvbj48b3B0aW9uPjU8L29wdGlvbj48b3B0aW9uPjEwPC9vcHRpb24+PC9zZWxlY3Q+PC9kaXY+CiAgICAgICAgICA8YnV0dG9uIGNsYXNzPSJidG4iIGlkPSJwZ2VuIj7vvIsg2KPYtdiv2LE8L2J1dHRvbj4KICAgICAgICA8L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJ3cmFwIj48dGFibGU+CiAgICAgICAgICA8dGhlYWQ+PHRyPjx0aD7Yp9mE2YPZiNivPC90aD48dGg+2YTZhdmK2YY8L3RoPjx0aD7Yp9mE2K3Yp9mE2Kk8L3RoPjx0aD48L3RoPjwvdHI+PC90aGVhZD4KICAgICAgICAgIDx0Ym9keSBpZD0icHRiIj48L3Rib2R5PjwvdGFibGU+PC9kaXY+CiAgICAgIDwvZGl2PgogICAgPC9zZWN0aW9uPgoKICAgIDxzZWN0aW9uIGlkPSJ2LXBheSIgY2xhc3M9ImhpZGUiPgogICAgICA8ZGl2IGNsYXNzPSJjYXJkIj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkLWgiPjxoMj7Yp9mE2K/Zgdi5INiv2KfYrtmEINin2YTYqti32KjZitmCPC9oMj48c3BhbiBjbGFzcz0ibXV0ZWQiIGlkPSJwYXktc3QiPjwvc3Bhbj48L2Rpdj4KICAgICAgICA8ZGl2IHN0eWxlPSJwYWRkaW5nOjE0cHggMThweDttYXgtd2lkdGg6NjQwcHgiPgogICAgICAgICAgPHAgY2xhc3M9Im11dGVkIiBzdHlsZT0iZm9udC1zaXplOjEzLjVweDtsaW5lLWhlaWdodDoxLjgiPtin2YTZhNmKINmF2Kcg2LnZhtiv2YcgUHJvbW8gY29kZSDYqNmK2LTZiNmBINi52YTZiSDYtNin2LTYqSDYp9mE2KrZgdi52YrZhCDYstixIMKrQnV5IGFjY2Vzc8K7INmF2LkgUVIuINio2YrZgdiq2K0g2YXZhiDYqtmE2YHZiNmG2Ycg2LXZgdit2Kkg2YHZitmH2Kcg2YPZiNivINis2YfYp9iy2Ycg2YjYp9mE2LPYudixINmI2LLYsSA8Yj5QYXkgd2l0aCBWZW5tbzwvYj7YjCDZiNin2YTZhdio2YTYuiDZiNin2YTZhdmE2KfYrdi42KkgKNmD2YjYryDYp9mE2KzZh9in2LIpINmF2LnYqNmR2YrZitmGINmE2K3Yp9mE2YfZhS4g2YTZhdinINiq2YjYtdmE2YMg2KfZhNiv2YHYudipINi52YTZiSBWZW5tb9iMINin2YTZhdmE2KfYrdi42Kkg2YHZitmH2Kcg2YPZiNivINin2YTYrNmH2KfYsjog2YHYudmR2YTZhyDZhdmGIMKr2KfZhNij2KzZh9iy2KnCuyDYstmKINin2YTYudin2K/YqS48L3A+CiAgICAgICAgICA8bGFiZWw+2KfZhNiz2LnYsSDYp9mE2YTZiiDYqNmK2LjZh9ixINmE2YTYstio2YjZhiAo2LHZgtmFINio2KfZhNiv2YjZhNin2LEpPC9sYWJlbD48aW5wdXQgaWQ9InBheS1wcmljZSIgcGxhY2Vob2xkZXI9IjI1MCIgc3R5bGU9ImRpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpsZWZ0Ij4KICAgICAgICAgIDxsYWJlbD7Yp9iz2YUg2KfZhNmF2LPYqtiu2K/ZhSDYudmE2YkgVmVubW8gKNio2K/ZiNmGIEApPC9sYWJlbD48aW5wdXQgaWQ9InBheS1saW5rIiBwbGFjZWhvbGRlcj0iU2FpZi1TYXVkaSIgc3R5bGU9ImRpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpsZWZ0Ij4KICAgICAgICAgIDxkaXYgY2xhc3M9InN3aXRjaCI+PHNwYW4+2KfZhNiv2YHYuSDYtNi62ZHYp9mEPC9zcGFuPjxidXR0b24gY2xhc3M9InRnIiBpZD0icGF5LW9uIiB0eXBlPSJidXR0b24iPjwvYnV0dG9uPjwvZGl2PgogICAgICAgICAgPGRpdiBzdHlsZT0ibWFyZ2luLXRvcDoxMnB4Ij48YnV0dG9uIGNsYXNzPSJidG4iIGlkPSJwYXktc2F2ZSI+2K3Zgdi4PC9idXR0b24+IDxzcGFuIGNsYXNzPSJtdXRlZCIgaWQ9InBheS1tc2ciPjwvc3Bhbj48L2Rpdj4KICAgICAgICA8L2Rpdj4KICAgICAgPC9kaXY+CiAgICA8L3NlY3Rpb24+CgogICAgPHNlY3Rpb24gaWQ9InYtaGVscCIgY2xhc3M9ImhpZGUiPgogICAgICA8ZGl2IGNsYXNzPSJoZWxwIj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkIj48aDI+2LLYqNmI2YYg2KzYr9mK2K88L2gyPjxvbD48bGk+2KfZhNiy2KjZiNmGINmK2YbYstmR2YQgU0FVREkuVFYg2YXZhiBEb3dubG9hZGVyINmI2YrZgdiq2K3Zhy48L2xpPjxsaT7YqNmK2LfZhNi5INi52YTZiSDYtNin2LTYqtmHINmD2YjYryDZhdmGIDgg2KPYsdmC2KfZhS48L2xpPjxsaT7Zh9mI2YY6IO+8iyDYrNmH2KfYsiDYrNiv2YrYryDihpAg2KfZg9iq2Kgg2KfZhNmD2YjYryDZiNin2YTYp9iz2YUg2YjYp9mE2YAgcGxheWxpc3Qg2YjYp9mE2YrZiNiy2LEuPC9saT48bGk+2KfZhNiy2KjZiNmGINmK2YPYqNizIFJlbG9hZCDigJQg2K7ZhNi1LjwvbGk+PC9vbD48L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkIj48aDI+2KPZg9ir2LEg2YXZhiBwbGF5bGlzdDwvaDI+PG9sPjxsaT7Yp9mB2KrYrSDYp9mE2KzZh9in2LIg4oaQINmC2LPZhSDCq1BsYXlsaXN0cyDYpdi22KfZgdmK2KnCuy48L2xpPjxsaT7Yp9iu2KrYp9ixINin2YTZgCBwbGF5bGlzdCDZiNin2YPYqtioINin2YTZitmI2LLYsSDZiNin2YTYqNin2LPZiNmI2LHYryDihpAg2KPYttmBLjwvbGk+PGxpPtin2YTYstio2YjZhiDYqNmK2K7Yqtin2LEg2KjZitmG2YfZhSDZhdmGIMKrUGxheWxpc3Rzwrsg2KjYp9mE2KrYt9io2YrZgi48L2xpPjwvb2w+PC9kaXY+CiAgICAgICAgPGRpdiBjbGFzcz0iY2FyZCI+PGgyPtiq2KzYr9mK2K8g2YjYpdmK2YLYp9mBPC9oMj48b2w+PGxpPtin2YHYqtitINin2YTYrNmH2KfYsiDihpAg2KPYstix2KfYsSArMzAgLyArOTAgLyArMzY1INmK2YjZhS48L2xpPjxsaT7Cq9in2YTYrNmH2KfYsiDYtNi62ZHYp9mEwrsg2KrYt9mB2YrZhyDYqNmK2YjZgtmBINin2YTYrtiv2YXYqSDZgdmI2LHYp9mLINi52YbYryDYp9mE2LLYqNmI2YYuPC9saT48bGk+2KfZhNij2KzZh9iy2Kkg2KfZhNmE2Yog2KjYqtmG2KrZh9mKINiu2YTYp9mEIDcg2KPZitin2YUg2KjYqti32YTYuSDYqNin2YTYo9i12YHYsS48L2xpPjwvb2w+PC9kaXY+CiAgICAgICAgPGRpdiBjbGFzcz0iY2FyZCI+PGgyPtin2YTYo9mF2KfZhjwvaDI+PG9sPjxsaT7Yp9mE2YrZiNiy2LEg2YjYp9mE2KjYp9iz2YjZiNix2K8g2YXYrdmB2YjYuNmK2YYg2YXYtNmB2ZHYsdmK2YYuPC9saT48bGk+2KfZhNio2KfYs9mI2YjYsdivINmF2Kcg2KjZitix2KzYuSDZiti42YfYsSDZh9mI2YYg2KPYqNiv2KfZiyDigJQg2KfYqtix2YPZhyDZgdin2LbZiiDZhNmK2KjZgtmJINin2YTZgtiv2YrZhS48L2xpPjxsaT7Ysdin2KjYtyDYp9mE2KrYt9io2YrZgjogPHNwYW4gY2xhc3M9ImNvZGUiPnNhdWRpMS4xc2FpZnNhdWRpLndvcmtlcnMuZGV2L2Fwazwvc3Bhbj48L2xpPjwvb2w+PC9kaXY+CiAgICAgIDwvZGl2PgogICAgPC9zZWN0aW9uPgogIDwvbWFpbj4KPC9kaXY+Cgo8ZGl2IGNsYXNzPSJzY3JpbSIgaWQ9InNjcmltIj48L2Rpdj4KPGRpdiBjbGFzcz0iZHJhd2VyIiBpZD0iZHJhd2VyIj4KICA8ZGl2IGNsYXNzPSJkaCI+PGRpdj48aDIgaWQ9ImR0Ij7YrNmH2KfYsiDYrNiv2YrYrzwvaDI+PGRpdiBjbGFzcz0ibXV0ZWQiIGlkPSJkc3ViIj48L2Rpdj48L2Rpdj48YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGlkPSJkeCI+4pyVPC9idXR0b24+PC9kaXY+CiAgPGRpdiBjbGFzcz0iZGIiPgogICAgPGRpdiBjbGFzcz0ic2VjIj4KICAgICAgPGgzPuKRoCDYp9mE2KzZh9in2LIg2YjYp9mE2LLYqNmI2YY8L2gzPgogICAgICA8bGFiZWw+2YPZiNivINin2YTYrNmH2KfYsiAoOCDYo9ix2YLYp9mFINmF2YYg2LTYp9i02Kkg2KfZhNiy2KjZiNmGKTwvbGFiZWw+PGlucHV0IGlkPSJjb2RlIiBpbnB1dG1vZGU9Im51bWVyaWMiIG1heGxlbmd0aD0iOSIgcGxhY2Vob2xkZXI9IjEyMzQgNTY3OCIgY2xhc3M9ImNvZGUiIHN0eWxlPSJ0ZXh0LWFsaWduOnJpZ2h0Ij4KICAgICAgPGxhYmVsPtin2LPZhSDYp9mE2LLYqNmI2YY8L2xhYmVsPjxpbnB1dCBpZD0ibmFtZSIgcGxhY2Vob2xkZXI9ItmF2KvZhNin2Ys6INij2KjZiCDYo9it2YXYryI+ICAgICAgIDxsYWJlbD7Yp9mE2YXYrNmF2YjYudipICjYp9mE2KPYrNmH2LLYqSDYqNmG2YHYsyDYp9mE2YXYrNmF2YjYudipINio2KrYqtiy2KfZhdmGINmF2YHYttmE2KrZh9inINmI2KXZg9mF2KfZhCDYp9mE2YXYtNin2YfYr9ipKTwvbGFiZWw+PGlucHV0IGlkPSJncnAiIHBsYWNlaG9sZGVyPSLZhdir2YTYp9mLOiBTYWlmIiBtYXhsZW5ndGg9IjQwIj4gICAgICAgPGxhYmVsPtin2YTYp9iz2YUg2LnZhNmJINi02KfYtNipINin2YTYqtix2K3ZitioIChXZWxjb21lIOKApik8L2xhYmVsPjxpbnB1dCBpZD0id25hbWUiIHBsYWNlaG9sZGVyPSLZhdir2YTYp9mLOiBMYWl0aCIgbWF4bGVuZ3RoPSIzMCI+CiAgICAgIDxkaXYgY2xhc3M9InN3aXRjaCI+PHNwYW4+2KfZhNis2YfYp9iyINi02LrZkdin2YQ8L3NwYW4+PGJ1dHRvbiBjbGFzcz0idGcgb24iIGlkPSJhY3QiIHR5cGU9ImJ1dHRvbiI+PC9idXR0b24+PC9kaXY+CiAgICA8L2Rpdj4KICAgIDxkaXYgY2xhc3M9InNlYyI+CiAgICAgIDxoMz7ikaEg2KfZhNmAIFBsYXlsaXN0INin2YTYo9iz2KfYs9mK2Kk8L2gzPgogICAgICA8bGFiZWw+UGxheWxpc3Q8L2xhYmVsPjxzZWxlY3QgaWQ9InBsIj48L3NlbGVjdD4KICAgICAgPGRpdiBjbGFzcz0iZ3JpZDIiPgogICAgICAgIDxkaXY+PGxhYmVsPtin2YTZitmI2LLYsTwvbGFiZWw+PGlucHV0IGlkPSJ1IiBhdXRvY29tcGxldGU9Im9mZiI+PC9kaXY+CiAgICAgICAgPGRpdj48bGFiZWw+2KfZhNio2KfYs9mI2YjYsdivPC9sYWJlbD48aW5wdXQgaWQ9InAiIHR5cGU9InBhc3N3b3JkIiBhdXRvY29tcGxldGU9Im5ldy1wYXNzd29yZCI+PC9kaXY+CiAgICAgIDwvZGl2PgogICAgICA8ZGl2IGNsYXNzPSJtdXRlZCIgaWQ9ImxoaW50IiBzdHlsZT0iZm9udC1zaXplOjEyLjVweDttYXJnaW4tdG9wOjZweCI+PC9kaXY+CiAgICA8L2Rpdj4KICAgIDxkaXYgY2xhc3M9InNlYyI+CiAgICAgIDxoMz7ikaIg2KfZhNin2LTYqtix2KfZgzwvaDM+CiAgICAgIDxsYWJlbD7ZitmG2KrZh9mKINio2KrYp9ix2YrYriAo2YHYp9i22YogPSDYqNiv2YjZhiDYp9mG2KrZh9in2KEpPC9sYWJlbD48aW5wdXQgaWQ9ImV4IiB0eXBlPSJkYXRlIj4KICAgICAgPGRpdiBjbGFzcz0icXVpY2siPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgZGF0YS1hZGQ9IjMwIj4rMzAg2YrZiNmFPC9idXR0b24+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBkYXRhLWFkZD0iOTAiPis5MCDZitmI2YU8L2J1dHRvbj48YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGRhdGEtYWRkPSIxODAiPis2INi02YfZiNixPC9idXR0b24+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBkYXRhLWFkZD0iMzY1Ij4r2LPZhtipPC9idXR0b24+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBkYXRhLWFkZD0iMCI+2KjYr9mI2YYg2KfZhtiq2YfYp9ihPC9idXR0b24+PC9kaXY+CiAgICA8L2Rpdj4KICAgIDxkaXYgY2xhc3M9InNlYyIgaWQ9InhzZWMiPgogICAgICA8aDM+4pGjIFBsYXlsaXN0cyDYpdi22KfZgdmK2Kk8L2gzPgogICAgICA8ZGl2IGlkPSJ4bGlzdCI+PC9kaXY+CiAgICAgIDxkaXYgY2xhc3M9ImdyaWQyIiBzdHlsZT0ibWFyZ2luLXRvcDo2cHgiPjxkaXY+PGxhYmVsPlBsYXlsaXN0PC9sYWJlbD48c2VsZWN0IGlkPSJ4cGwiPjwvc2VsZWN0PjwvZGl2PjxkaXY+PC9kaXY+CiAgICAgICAgPGRpdj48bGFiZWw+2KfZhNmK2YjYstixPC9sYWJlbD48aW5wdXQgaWQ9Inh1IiBhdXRvY29tcGxldGU9Im9mZiI+PC9kaXY+PGRpdj48bGFiZWw+2KfZhNio2KfYs9mI2YjYsdivPC9sYWJlbD48aW5wdXQgaWQ9InhwIiB0eXBlPSJwYXNzd29yZCIgYXV0b2NvbXBsZXRlPSJuZXctcGFzc3dvcmQiPjwvZGl2PjwvZGl2PgogICAgICA8ZGl2IHN0eWxlPSJtYXJnaW4tdG9wOjEwcHgiPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgaWQ9InhhZGQiPu+8iyDYo9i22YEgcGxheWxpc3Q8L2J1dHRvbj48L2Rpdj4KICAgIDwvZGl2PgogICAgPGRpdiBjbGFzcz0ic2VjIiBpZD0idnNlYyI+CiAgICAgIDxoMz7ikaQgVlBOIMK3IFByb3RvbiAo2YXYrNin2YbZiik8L2gzPgogICAgICA8ZGl2IGNsYXNzPSJtdXRlZCIgc3R5bGU9ImZvbnQtc2l6ZToxMi41cHg7bGluZS1oZWlnaHQ6MS43Ij7ZhNmD2YQg2KzZh9in2LIg2K3Ys9in2KggUHJvdG9uINmF2KzYp9mG2Yog2K7Yp9i1INmB2YrZhzogPGI+YWNjb3VudC5wcm90b252cG4uY29tPC9iPiDihpAgRG93bmxvYWRzIOKGkCA8Yj5XaXJlR3VhcmQgY29uZmlndXJhdGlvbjwvYj4g4oaQIFBsYXRmb3JtOiBBbmRyb2lkIOKGkCDYs9mK2LHZgdixINmF2KzYp9mG2YogKEZyZWUpIOKGkCBDcmVhdGUg4oaQIERvd25sb2FkLiDYp9mB2KrYrSDYp9mE2YXZhNmBICjigI4uY29uZikg2YjYp9mE2LXZgiDZg9mEINin2YTZhNmKINmB2YrZhyDZh9mI2YYuINin2YTYo9is2YfYstipINin2YTZhNmKINmF2Kcg2KXZhNmH2KcgVlBOINmH2YjZhiDZhdinINio2YrYuNmH2LHZhNmH2Kcg2K7Zitin2LEgVlBOINij2KjYr9in2YsuPC9kaXY+CiAgICAgIDxkaXYgaWQ9InZzdGF0ZSIgc3R5bGU9Im1hcmdpbi10b3A6OHB4O2ZvbnQtc2l6ZToxM3B4Ij48L2Rpdj4KICAgICAgPHRleHRhcmVhIGlkPSJ2Y29uZiIgcm93cz0iNyIgc3BlbGxjaGVjaz0iZmFsc2UiIHBsYWNlaG9sZGVyPSJbSW50ZXJmYWNlXSYjMTA7UHJpdmF0ZUtleSA9IOKApiYjMTA7QWRkcmVzcyA9IDEwLjIuMC4yLzMyJiMxMDsmIzEwO1tQZWVyXSYjMTA7UHVibGljS2V5ID0g4oCmJiMxMDtFbmRwb2ludCA9IOKApjo1MTgyMCIgc3R5bGU9IndpZHRoOjEwMCU7bWFyZ2luLXRvcDo4cHg7ZGlyZWN0aW9uOmx0cjt0ZXh0LWFsaWduOmxlZnQ7Zm9udC1mYW1pbHk6bW9ub3NwYWNlO2ZvbnQtc2l6ZToxMnB4Ij48L3RleHRhcmVhPgogICAgICA8ZGl2IHN0eWxlPSJtYXJnaW4tdG9wOjhweDtkaXNwbGF5OmZsZXg7Z2FwOjEwcHgiPgogICAgICAgIDxidXR0b24gY2xhc3M9ImJ0biBzbSIgaWQ9InZzYXZlIj7YrdmB2Lgg2KfZhNmAIFZQTjwvYnV0dG9uPgogICAgICAgIDxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgaWQ9InZkZWwiPti02YrZhCDYp9mE2YAgVlBOPC9idXR0b24+CiAgICAgIDwvZGl2PgogICAgPC9kaXY+CiAgICA8ZGl2IGNsYXNzPSJtc2ciIGlkPSJzbSI+PC9kaXY+CiAgPC9kaXY+CiAgPGRpdiBjbGFzcz0iZGYiPjxidXR0b24gY2xhc3M9ImJ0biIgaWQ9InNhdmUiPtit2YHYuDwvYnV0dG9uPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCIgaWQ9ImNhbmNlbCI+2KXZhNi62KfYoTwvYnV0dG9uPjxzcGFuIGNsYXNzPSJzcGFjZXIiIHN0eWxlPSJmbGV4OjEiPjwvc3Bhbj48YnV0dG9uIGNsYXNzPSJidG4gcmVkIGhpZGUiIGlkPSJkZWwiPtit2LDZgSDYp9mE2KzZh9in2LI8L2J1dHRvbj48L2Rpdj4KPC9kaXY+CjxkaXYgY2xhc3M9InRvYXN0IiBpZD0idG9hc3QiPjwvZGl2PgoKPHNjcmlwdD4KY29uc3QgJCA9IChpZCkgPT4gZG9jdW1lbnQuZ2V0RWxlbWVudEJ5SWQoaWQpOwpjb25zdCBhcGkgPSAocCwgYikgPT4gZmV0Y2goJy9hZG1pbi9hcGkvJyArIHAsIGIgPyB7IG1ldGhvZDogJ1BPU1QnLCBoZWFkZXJzOiB7ICdDb250ZW50LVR5cGUnOiAnYXBwbGljYXRpb24vanNvbicgfSwgYm9keTogSlNPTi5zdHJpbmdpZnkoYiksIGNyZWRlbnRpYWxzOiAnc2FtZS1vcmlnaW4nIH0gOiB7IGNyZWRlbnRpYWxzOiAnc2FtZS1vcmlnaW4nIH0pCiAgLnRoZW4oYXN5bmMgKHIpID0+ICh7IG9rOiByLm9rLCAuLi4oYXdhaXQgci5qc29uKCkuY2F0Y2goKCkgPT4gKHt9KSkpIH0pKTsKY29uc3QgZXNjID0gKHMpID0+IFN0cmluZyhzID8/ICcnKS5yZXBsYWNlKC9bJjw+IiddL2csIChjKSA9PiAoeyAnJic6ICcmYW1wOycsICc8JzogJyZsdDsnLCAnPic6ICcmZ3Q7JywgJyInOiAnJnF1b3Q7JywgIiciOiAnJiMzOTsnIH1bY10pKTsKY29uc3QgREFZID0gODY0MDAwMDA7CmNvbnN0IGFnbyA9ICh0KSA9PiB7IGlmICghdCkgcmV0dXJuICfigJQnOyBjb25zdCBtID0gTWF0aC5yb3VuZCgoRGF0ZS5ub3coKSAtIHQpIC8gNjAwMDApOyByZXR1cm4gbSA8IDEgPyAn2KfZhNii2YYnIDogbSA8IDYwID8gYCR7bX0g2K/ZgtmK2YLYqWAgOiBtIDwgMTQ0MCA/IGAke01hdGgucm91bmQobSAvIDYwKX0g2LPYp9i52KlgIDogYCR7TWF0aC5yb3VuZChtIC8gMTQ0MCl9INmK2YjZhWA7IH07CmNvbnN0IGRheSA9ICh0KSA9PiB0ID8gbmV3IERhdGUodCkudG9JU09TdHJpbmcoKS5zbGljZSgwLCAxMCkgOiAnJzsKY29uc3QgcHJldHR5ID0gKGMpID0+IGMucmVwbGFjZSgvKFxkezR9KShcZHs0fSkvLCAnJDEgJDInKTsKbGV0IGRldnMgPSBbXSwgcGxheWxpc3RzID0gW10sIGZpbHRlciA9ICdhbGwnLCBlZGl0aW5nID0gbnVsbDsKCmZ1bmN0aW9uIHRvYXN0KHQpIHsgY29uc3QgZSA9ICQoJ3RvYXN0Jyk7IGUudGV4dENvbnRlbnQgPSB0OyBlLmNsYXNzTGlzdC5hZGQoJ3Nob3cnKTsgY2xlYXJUaW1lb3V0KGUuX3QpOyBlLl90ID0gc2V0VGltZW91dCgoKSA9PiBlLmNsYXNzTGlzdC5yZW1vdmUoJ3Nob3cnKSwgMjYwMCk7IH0KCmZ1bmN0aW9uIHN0YXRlKGQpIHsKICBjb25zdCBub3cgPSBEYXRlLm5vdygpOwogIGlmICghZC5hY3RpdmUpIHJldHVybiB7IGs6ICdvZmYnLCB0OiAn2YXZiNmC2YjZgScgfTsKICBpZiAoZC5leHBpcmVzICYmIGQuZXhwaXJlcyA8IG5vdykgcmV0dXJuIHsgazogJ2V4cCcsIHQ6ICfZhdmG2KrZh9mKJyB9OwogIGlmICghZC5oYXNfbG9naW4gfHwgIWQucGxheWxpc3QpIHJldHVybiB7IGs6ICd3YWl0JywgdDogJ9io2KfZhtiq2LjYp9ixINin2YTYqtmB2LnZitmEJyB9OwogIGlmIChkLmV4cGlyZXMgJiYgZC5leHBpcmVzIC0gbm93IDwgNyAqIERBWSkgcmV0dXJuIHsgazogJ3Nvb24nLCB0OiBg2YrZhtiq2YfZiiDYrtmE2KfZhCAke01hdGgubWF4KDEsIE1hdGguY2VpbCgoZC5leHBpcmVzIC0gbm93KSAvIERBWSkpfSDZitmI2YVgIH07CiAgcmV0dXJuIHsgazogJ29uJywgdDogJ9i02LrZkdin2YQnIH07Cn0KY29uc3QgaXNPbmxpbmUgPSAoZCkgPT4gZC5zZWVuICYmIERhdGUubm93KCkgLSBkLnNlZW4gPCAyMCAqIDYwMDAwOwovLyB3aGF0IHRoZSBkZXZpY2UgaXMgd2F0Y2hpbmcgbm93ICh0b2xkIGJ5IHRoZSBhcHAgZXZlcnkgMTAwIHMpIG9yIHdhdGNoZWQgbGFzdApjb25zdCBLSU5EID0geyBsaXZlOiAn8J+TuicsIG1vdmllOiAn8J+OrCcsIHNlcmllczogJ/Cfjp4nLCByZWNvcmRpbmc6ICfij7onLCB2aWRlbzogJ+KWticgfTsKY29uc3QgaXNXYXRjaGluZyA9IChkKSA9PiBkLm5vd190ICYmIERhdGUubm93KCkgLSBkLm5vd190IDwgNCAqIDYwMDAwOwovLyB3aGVyZSB0aGUgZGV2aWNlIGlzIG5vdywgZnJvbSBpdHMgaW50ZXJuZXQ6IGZsYWcgKyBjb3VudHJ5ICsgY2l0eSwgYW5kIPCflJIgd2hlbiBpdCBjb21lcyB0aHJvdWdoIG91ciBWUE4KY29uc3QgZmxhZyA9IChjKSA9PiBjICYmIGMubGVuZ3RoID09PSAyID8gU3RyaW5nLmZyb21Db2RlUG9pbnQoLi4uWy4uLmMudG9VcHBlckNhc2UoKV0ubWFwKCh4KSA9PiAxMjczOTcgKyB4LmNoYXJDb2RlQXQoMCkpKSA6ICcnOwpmdW5jdGlvbiB3aGVyZShkKSB7CiAgaWYgKCFkLmNvdW50cnkpIHJldHVybiAnJzsKICBsZXQgbiA9IGQuY291bnRyeTsgdHJ5IHsgbiA9IG5ldyBJbnRsLkRpc3BsYXlOYW1lcyhbJ2FyJ10sIHsgdHlwZTogJ3JlZ2lvbicgfSkub2YoZC5jb3VudHJ5KSB8fCBkLmNvdW50cnk7IH0gY2F0Y2ggKGUpIHt9CiAgY29uc3QgdiA9IGQub25fdnBuID8gJyA8c3BhbiBjbGFzcz0idnBub24iPvCflJIgVlBOINi02LrZkdin2YQgKFByb3Rvbik8L3NwYW4+JyA6IGQuaGFzX3ZwbiA/ICcgPHNwYW4gY2xhc3M9Im11dGVkIj7CtyBWUE4g2YXYt9mB2Yo8L3NwYW4+JyA6ICcnOwogIHJldHVybiBgPHNtYWxsIGNsYXNzPSJ3aGVyZSI+8J+TjSAke2ZsYWcoZC5jb3VudHJ5KX0gJHtlc2Mobil9JHtkLmNpdHkgPyAnIMK3ICcgKyBlc2MoZC5jaXR5KSA6ICcnfSR7dn08L3NtYWxsPmA7Cn0KZnVuY3Rpb24gd2F0Y2hpbmcoZCkgewogIGlmICghZC5ub3dfdCB8fCAhZC5ub3dfdGl0bGUpIHJldHVybiAnJzsKICBjb25zdCB3aGF0ID0gYCR7S0lORFtkLm5vd19raW5kXSB8fCAn4pa2J30gJHtlc2MoZC5ub3dfdGl0bGUpfSR7ZC5ub3dfcGxheWxpc3QgPyAnIDxzcGFuIGNsYXNzPSJtdXRlZCI+wrcgJyArIGVzYyhkLm5vd19wbGF5bGlzdCkgKyAnPC9zcGFuPicgOiAnJ31gOwogIHJldHVybiBpc1dhdGNoaW5nKGQpID8gYDxzbWFsbCBjbGFzcz0ibm93b24iPjxzcGFuIGNsYXNzPSJvbmxpbmUiPjwvc3Bhbj7Ziti02KfZh9ivINin2YTYotmGOiAke3doYXR9PC9zbWFsbD5gIDogYDxzbWFsbCBjbGFzcz0ibm93b2ZmIj7Yotiu2LEg2YXYtNin2YfYr9ipICjZgtio2YQgJHthZ28oZC5ub3dfdCl9KTogJHt3aGF0fTwvc21hbGw+YDsKfQoKYXN5bmMgZnVuY3Rpb24gaW5pdCgpIHsKICBjb25zdCBzID0gYXdhaXQgYXBpKCdzdGF0ZScpOwogIHBsYXlsaXN0cyA9IHMucGxheWxpc3RzIHx8IFtdOwogIGNvbnN0IG9wdHMgPSBwbGF5bGlzdHMubWFwKChwKSA9PiBgPG9wdGlvbiB2YWx1ZT0iJHtlc2MocCl9Ij4ke2VzYyhwKX08L29wdGlvbj5gKS5qb2luKCcnKTsKICAkKCdwbCcpLmlubmVySFRNTCA9IG9wdHM7ICQoJ3hwbCcpLmlubmVySFRNTCA9IG9wdHM7CiAgaWYgKHMuc2lnbmVkKSByZXR1cm4gc2hvdygpOwogICQoJ2xvZ2luJykuY2xhc3NMaXN0LnJlbW92ZSgnaGlkZScpOwogIGlmIChzLnNldHVwKSB7ICQoJ2x0JykudGV4dENvbnRlbnQgPSAn2KPZiNmEINmF2LHYqTog2KfYrtiq2KfYsSDZg9mE2YXYqSDYs9ixINmE2YTYpdiv2KfYsdipJzsgJCgnbGgnKS50ZXh0Q29udGVudCA9ICc4INij2K3YsdmBINi52YTZiSDYp9mE2KPZgtmELiDZh9in2Yog2KfZhNmD2YTZhdipINio2KrYr9iu2YTZgyDYudmE2Ykg2KfZhNmF2YjZgti5INmF2YYg2KPZiiDYrNmH2KfYsi4nOyAkKCdwdycpLmF1dG9jb21wbGV0ZSA9ICduZXctcGFzc3dvcmQnOyB9CiAgJCgncHcnKS5mb2N1cygpOwp9CiQoJ2dvJykub25jbGljayA9IGFzeW5jICgpID0+IHsKICBjb25zdCByID0gYXdhaXQgYXBpKCdsb2dpbicsIHsgcGFzc3dvcmQ6ICQoJ3B3JykudmFsdWUsIHNldHVwOiBuZXcgVVJMU2VhcmNoUGFyYW1zKGxvY2F0aW9uLnNlYXJjaCkuZ2V0KCdzZXR1cCcpIHx8ICcnIH0pOwogIGlmIChyLm9rKSB7ICQoJ3B3JykudmFsdWUgPSAnJzsgc2hvdygpOyB9IGVsc2UgJCgnbG0nKS50ZXh0Q29udGVudCA9IHIuZXJyb3IgfHwgJ9iu2LfYoyc7Cn07CiQoJ3B3Jykub25rZXlkb3duID0gKGUpID0+IHsgaWYgKGUua2V5ID09PSAnRW50ZXInKSAkKCdnbycpLmNsaWNrKCk7IH07CiQoJ291dCcpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7IGF3YWl0IGFwaSgnbG9nb3V0Jywge30pOyBsb2NhdGlvbi5yZWxvYWQoKTsgfTsKCmZ1bmN0aW9uIHNob3coKSB7ICQoJ2xvZ2luJykuY2xhc3NMaXN0LmFkZCgnaGlkZScpOyAkKCdhcHAnKS5jbGFzc0xpc3QucmVtb3ZlKCdoaWRlJyk7IGxvYWQoKTsgfQoKY29uc3QgVklFV1MgPSB7IGRhc2g6IFsn2YTZiNit2Kkg2KfZhNiq2K3Zg9mFJywgJ9mG2LjYsdipINiz2LHZiti52Kkg2LnZhNmJINmD2YQg2KfZhNij2KzZh9iy2KknXSwgZGV2czogWyfYp9mE2KPYrNmH2LLYqScsICfZg9mEINin2YTYstio2KfZitmGIOKAlCDYp9i22LrYtyDYudmE2Ykg2KPZiiDYrNmH2KfYsiDZhNiq2LnYr9mK2YTZhyddLCBwcm9tbzogWydQcm9tbyBjb2RlcycsICfZg9mEINmD2YjYryDYqNmK2LTYqti62YQg2YXYsdipINmI2K3Yr9ipINi52YTZiSDYrNmH2KfYsiDZiNin2K3YryddLCBwYXk6IFsn2KfZhNiv2YHYuScsICfYp9mE2YTZiiDYqNix2Kcg2KfZhNiv2KfYptix2Kkg2KjZitiv2YHYuSDigJQg2YjYp9mE2YTZiiDYrNmI2ZHYp9mH2Kcg2KjZitin2K7YryBQcm9tbyBjb2RlJ10sIGhlbHA6IFsn2LfYsdmK2YLYqSDYp9mE2KfYs9iq2K7Yr9in2YUnLCAn2K7Yt9mI2KfYqiDYs9ix2YrYudipJ10sIGVwZzogWyfYp9mE2K/ZhNmK2YQgKEVQRyknLCAn2YPZhCDZhdi12KfYr9ixINin2YTYr9mE2YrZhCDZiNmD2YQg2YLZhtin2Kk6INi02LrZkdin2YQg2YjZhNinINmI2KfZgtmB2Iwg2YjYtNmIINi52YTZitmH2Kcg2YfYs9mHJ10gfTsKZnVuY3Rpb24gdmlldyh2KSB7CiAgZG9jdW1lbnQucXVlcnlTZWxlY3RvckFsbCgnLm5hdltkYXRhLXZdJykuZm9yRWFjaCgobikgPT4gbi5jbGFzc0xpc3QudG9nZ2xlKCdvbicsIG4uZGF0YXNldC52ID09PSB2KSk7CiAgT2JqZWN0LmtleXMoVklFV1MpLmZvckVhY2goKGspID0+ICQoJ3YtJyArIGspLmNsYXNzTGlzdC50b2dnbGUoJ2hpZGUnLCBrICE9PSB2KSk7CiAgJCgndnQnKS50ZXh0Q29udGVudCA9IFZJRVdTW3ZdWzBdOyAkKCd2cycpLnRleHRDb250ZW50ID0gVklFV1Nbdl1bMV07CiAgaWYgKHYgPT09ICdwcm9tbycpIGxvYWRQcm9tb3MoKTsKICBpZiAodiA9PT0gJ3BheScpIGxvYWRQYXkoKTsKICBpZiAodiA9PT0gJ2VwZycpIGxvYWRFcGcoKTsKfQovLyAtLS0tLS0tLS0tIHRoZSBndWlkZSBtb25pdG9yIChvd25lciwgOCBEZWMgMjAyNik6IHJlYWQgZnJvbSB0aGUgZXBnLXN0YXR1cyBicmFuY2gsIG1hZGUgZXZlcnkgMzAgbWludXRlcyAtLS0tLS0tLS0tCmNvbnN0IEVQR19SQVcgPSAnaHR0cHM6Ly9yYXcuZ2l0aHVidXNlcmNvbnRlbnQuY29tL1NhdWRpMjM3MjMvVW5pZmllZC1NRU5BLUVQRy9lcGctc3RhdHVzLyc7CmNvbnN0IFNUID0geyBvazogWyfYtNi62ZHYp9mEJywgJ3Mtb24nXSwgd2FybjogWyfYp9mG2KrYqNmHJywgJ3Mtc29vbiddLCBkb3duOiBbJ9mI2KfZgtmBJywgJ3MtZXhwJ10gfTsKY29uc3QgQ0hfU1QgPSB7IG9rOiBbJ+KckycsICdzLW9uJ10sIG5vbmU6IFsn2YXYpyDYpdmE2YfYpyDYr9mE2YrZhCcsICdzLWV4cCddLCBtaXNzaW5nOiBbJ9in2YTYr9mE2YrZhCDZhdi0INmI2KfYtdmEJywgJ3MtZXhwJ10sIGVtcHR5OiBbJ9in2YTYr9mE2YrZhCDZgdin2LbZiicsICdzLXNvb24nXSB9Owpjb25zdCBocnMgPSAoaCkgPT4gaCA9PSBudWxsID8gJ+KAlCcgOiBoIDwgNDggPyBgJHtNYXRoLnJvdW5kKGgpfSDYs9in2LnYqWAgOiBgJHsoaCAvIDI0KS50b0ZpeGVkKDEpfSDZitmI2YVgOwpsZXQgZXBnUGwgPSAnJywgZXBnRGF0YSA9IG51bGwsIGVwZ0YgPSAnYmFkJzsKYXN5bmMgZnVuY3Rpb24gbG9hZEVwZygpIHsKICBsZXQgczsKICB0cnkgeyBzID0gYXdhaXQgKGF3YWl0IGZldGNoKEVQR19SQVcgKyAnc3VtbWFyeS5qc29uP3Q9JyArIERhdGUubm93KCksIHsgY2FjaGU6ICduby1zdG9yZScgfSkpLmpzb24oKTsgfQogIGNhdGNoIChlKSB7ICQoJ2VwZy1zcmMnKS5pbm5lckhUTUwgPSAnPHRyPjx0ZCBjb2xzcGFuPSI1IiBjbGFzcz0iZW1wdHkiPtmF2Kcg2YLYr9ix2Kog2KPZgtix2Kcg2KfZhNmB2K3YtSDigJQg2KzYsdmR2Kgg2YPZhdin2YYg2LTZiNmKPC90ZD48L3RyPic7IHJldHVybjsgfQogICQoJ2VwZy10JykudGV4dENvbnRlbnQgPSAn2KLYrtixINmB2K3YtSDZgtio2YQgJyArIGFnbyhzLnQgKiAxMDAwKTsKICBjb25zdCBiYWQgPSBzLnNvdXJjZXMuZmlsdGVyKCh4KSA9PiB4LnN0YXRlICE9PSAnb2snKS5sZW5ndGg7CiAgY29uc3QgbWlzcyA9IHMucGxheWxpc3RzLnJlZHVjZSgoYSwgcCkgPT4gYSArIHAud2l0aG91dCwgMCksIG53ID0gcy5wbGF5bGlzdHMucmVkdWNlKChhLCBwKSA9PiBhICsgcC5uZXdfd2l0aG91dCwgMCk7CiAgJCgnZXBnLXN0YXRzJykuaW5uZXJIVE1MID0gW1sn2KfZhNij2K/ZhNipJywgcy5zb3VyY2VzLmxlbmd0aCwgJ3ZhcigtLXQyKSddLCBbJ9i02LrZkdin2YTYqScsIHMuc291cmNlcy5sZW5ndGggLSBiYWQsICd2YXIoLS1hKSddLCBbJ9io2K/Zh9inINin2YbYqtio2KfZhycsIGJhZCwgYmFkID8gJ3ZhcigtLXIpJyA6ICd2YXIoLS1hKSddLAogICAgWyfZgtmG2YjYp9iqINio2YTYpyDYr9mE2YrZhCcsIG1pc3MsICd2YXIoLS15KSddLCBbJ9is2K/Zitiv2Kkg2KjZhNinINiv2YTZitmEJywgbncsIG53ID8gJ3ZhcigtLXIpJyA6ICd2YXIoLS1hKSddXQogICAgLm1hcCgoW2wsIG4sIGNdKSA9PiBgPGRpdiBjbGFzcz0ic3RhdCI+PGRpdiBjbGFzcz0ibCI+PHNwYW4gY2xhc3M9ImRvdCIgc3R5bGU9ImJhY2tncm91bmQ6JHtjfSI+PC9zcGFuPiR7bH08L2Rpdj48ZGl2IGNsYXNzPSJuIj4ke259PC9kaXY+PC9kaXY+YCkuam9pbignJyk7CiAgJCgnZXBnLXNyYycpLmlubmVySFRNTCA9IHMuc291cmNlcy5tYXAoKHgpID0+IGA8dHI+PHRkPjxiPiR7ZXNjKHgubmFtZSl9PC9iPjxicj48c21hbGwgY2xhc3M9Im11dGVkIj4ke2VzYyh4LmZpbGUpfTwvc21hbGw+PC90ZD4KICAgIDx0ZD48c3BhbiBjbGFzcz0ic3QgJHtTVFt4LnN0YXRlXVsxXX0iPiR7U1RbeC5zdGF0ZV1bMF19PC9zcGFuPjxicj48c21hbGwgY2xhc3M9Im11dGVkIj4ke2VzYyh4LndoeSl9PC9zbWFsbD48L3RkPgogICAgPHRkPiR7aHJzKHguYWhlYWRfaCl9JHt4LmJ1aWx0ID8gYDxicj48c21hbGwgY2xhc3M9Im11dGVkIj4ke3gubmV4dDQ4fSDYqNix2YbYp9mF2Kwg2KjYp9mE2YAgNDgg2LPYp9i52Kk8L3NtYWxsPmAgOiAnJ308L3RkPjx0ZCBjbGFzcz0iaGlkZS1tIj4ke3gucHJvZ3JhbW1lc308L3RkPjx0ZCBjbGFzcz0iaGlkZS1tIG11dGVkIj4ke3gudXBkYXRlZCA/ICfZgtio2YQgJyArIGFnbyh4LnVwZGF0ZWQgKiAxMDAwKSA6ICfigJQnfTwvdGQ+PC90cj5gKS5qb2luKCcnKTsKICAkKCdlcGcta2luZHMnKS5pbm5lckhUTUwgPSBzLmtpbmRzLmZpbHRlcigoaykgPT4gay5jaGFubmVscykubWFwKChrKSA9PiBgPHRyPjx0ZD48Yj4ke2VzYyhrLm5hbWUpfTwvYj4ke2subGlua3MubGVuZ3RoID8gJzxicj48c21hbGwgY2xhc3M9Im11dGVkIj4nICsgay5saW5rcy5tYXAoKGwpID0+IGAke2VzYyhsLm5hbWUpfTogJHtsLndpdGh9IMK3ICR7aHJzKGwuYWhlYWRfaCl9YCkuam9pbignIMK3ICcpICsgJzwvc21hbGw+JyA6ICcnfTwvdGQ+CiAgICA8dGQ+JHtrLndpdGh9IC8gJHtrLmNoYW5uZWxzfTwvdGQ+PHRkPjxzcGFuIGNsYXNzPSJzdCAke1NUW2suc3RhdGVdWzFdfSI+JHtocnMoay5haGVhZF9oKX08L3NwYW4+PC90ZD48L3RyPmApLmpvaW4oJycpOwogICQoJ2VwZy1wbHMnKS5pbm5lckhUTUwgPSBzLnBsYXlsaXN0cy5maWx0ZXIoKHApID0+IHAuY2hhbm5lbHMpLm1hcCgocCkgPT4gYDxidXR0b24gY2xhc3M9ImNoaXAke3AucGxheWxpc3QgPT09IGVwZ1BsID8gJyBvbicgOiAnJ30iIGRhdGEtcGw9IiR7ZXNjKHAucGxheWxpc3QpfSI+JHtlc2MocC5wbGF5bGlzdCl9IMK3ICR7cC53aXRob3V0fSDYqNmE2Kcg2K/ZhNmK2YQke3AubmV3X3dpdGhvdXQgPyAnIMK3ICcgKyBwLm5ld193aXRob3V0ICsgJyDYrNiv2YrYr9ipJyA6ICcnfTwvYnV0dG9uPmApLmpvaW4oJycpOwogICQoJ2VwZy1wbHMnKS5xdWVyeVNlbGVjdG9yQWxsKCdbZGF0YS1wbF0nKS5mb3JFYWNoKChiKSA9PiBiLm9uY2xpY2sgPSAoKSA9PiBvcGVuUGwoYi5kYXRhc2V0LnBsKSk7CiAgaWYgKCFlcGdQbCkgb3BlblBsKChzLnBsYXlsaXN0cy5maW5kKChwKSA9PiBwLnBsYXlsaXN0ID09PSAnc3Ryb25nJykgfHwgcy5wbGF5bGlzdHNbMF0pLnBsYXlsaXN0KTsgZWxzZSBkcmF3RXBnKCk7Cn0KYXN5bmMgZnVuY3Rpb24gb3BlblBsKHBsKSB7CiAgZXBnUGwgPSBwbDsgZG9jdW1lbnQucXVlcnlTZWxlY3RvckFsbCgnI2VwZy1wbHMgLmNoaXAnKS5mb3JFYWNoKChiKSA9PiBiLmNsYXNzTGlzdC50b2dnbGUoJ29uJywgYi5kYXRhc2V0LnBsID09PSBwbCkpOwogICQoJ2VwZy1jaCcpLmlubmVySFRNTCA9ICc8dHI+PHRkIGNvbHNwYW49IjQiIGNsYXNzPSJlbXB0eSI+4oCmPC90ZD48L3RyPic7CiAgdHJ5IHsgZXBnRGF0YSA9IGF3YWl0IChhd2FpdCBmZXRjaChFUEdfUkFXICsgcGwgKyAnLmpzb24/dD0nICsgRGF0ZS5ub3coKSwgeyBjYWNoZTogJ25vLXN0b3JlJyB9KSkuanNvbigpOyB9IGNhdGNoIChlKSB7IGVwZ0RhdGEgPSBudWxsOyB9CiAgZHJhd0VwZygpOwp9CmZ1bmN0aW9uIGRyYXdFcGcoKSB7CiAgY29uc3QgRiA9IFtbJ2JhZCcsICfYqNmE2Kcg2K/ZhNmK2YQnXSwgWyduZXcnLCAn2KzYr9mK2K/YqSDYqNmE2Kcg2K/ZhNmK2YQnXSwgWydhbGwnLCAn2KfZhNmD2YQnXV07CiAgJCgnZXBnLWYnKS5pbm5lckhUTUwgPSBGLm1hcCgoW2ssIGxdKSA9PiBgPGJ1dHRvbiBjbGFzcz0iY2hpcCR7ZXBnRiA9PT0gayA/ICcgb24nIDogJyd9IiBkYXRhLWY9IiR7a30iPiR7bH08L2J1dHRvbj5gKS5qb2luKCcnKTsKICAkKCdlcGctZicpLnF1ZXJ5U2VsZWN0b3JBbGwoJ1tkYXRhLWZdJykuZm9yRWFjaCgoYikgPT4gYi5vbmNsaWNrID0gKCkgPT4geyBlcGdGID0gYi5kYXRhc2V0LmY7IGRyYXdFcGcoKTsgfSk7CiAgaWYgKCFlcGdEYXRhKSB7ICQoJ2VwZy1jaCcpLmlubmVySFRNTCA9ICc8dHI+PHRkIGNvbHNwYW49IjQiIGNsYXNzPSJlbXB0eSI+2YXYpyDZgdmKINio2YrYp9mG2KfYqiDZhNmH2KfZiiDYp9mE2YAgcGxheWxpc3Q8L3RkPjwvdHI+JzsgcmV0dXJuOyB9CiAgY29uc3QgcSA9ICQoJ2VwZy1xJykudmFsdWUudHJpbSgpLnRvTG93ZXJDYXNlKCksIHdlZWsgPSBEYXRlLm5vdygpIC8gMTAwMCAtIDcgKiA4NjQwMDsKICBsZXQgcm93cyA9IGVwZ0RhdGEucm93cy5maWx0ZXIoKHIpID0+IGVwZ0YgPT09ICdhbGwnIHx8IChyWzRdICE9PSAnb2snICYmIChlcGdGID09PSAnYmFkJyB8fCByWzldID49IHdlZWspKSk7CiAgaWYgKHEpIHJvd3MgPSByb3dzLmZpbHRlcigocikgPT4gKHJbMV0gKyAnICcgKyByWzJdICsgJyAnICsgclszXSkudG9Mb3dlckNhc2UoKS5pbmNsdWRlcyhxKSk7CiAgcm93cy5zb3J0KChhLCBiKSA9PiAoYls5XSA+PSB3ZWVrKSAtIChhWzldID49IHdlZWspIHx8IGFbMl0ubG9jYWxlQ29tcGFyZShiWzJdKSk7CiAgY29uc3Qgc2hvd24gPSByb3dzLnNsaWNlKDAsIDQwMCk7CiAgJCgnZXBnLWNoJykuaW5uZXJIVE1MID0gc2hvd24ubGVuZ3RoID8gc2hvd24ubWFwKChyKSA9PiBgPHRyPjx0ZD48Yj4ke2VzYyhyWzFdKX08L2I+JHtyWzldID49IHdlZWsgJiYgcls0XSAhPT0gJ29rJyA/ICcgPHNwYW4gY2xhc3M9InN0IHMtc29vbiI+2KzYr9mK2K/YqTwvc3Bhbj4nIDogJyd9PC90ZD48dGQgY2xhc3M9Im11dGVkIj4ke2VzYyhyWzJdKX08L3RkPgogICAgPHRkPjxzcGFuIGNsYXNzPSJzdCAke0NIX1NUW3JbNF1dWzFdfSI+JHtDSF9TVFtyWzRdXVswXX08L3NwYW4+JHtyWzNdID8gJzxicj48c21hbGwgY2xhc3M9Im11dGVkIGNvZGUiPicgKyBlc2MoclszXSkgKyAnPC9zbWFsbD4nIDogJyd9PC90ZD4KICAgIDx0ZD4ke3JbNV0gPyAnPGI+JyArIGVzYyhyWzVdKSArICc8L2I+JyA6ICc8c3BhbiBjbGFzcz0ibXV0ZWQiPuKAlDwvc3Bhbj4nfSR7cls2XSA/ICc8YnI+PHNtYWxsIGNsYXNzPSJtdXRlZCI+2KjYudiv2YfYpzogJyArIGVzYyhyWzZdKSArICc8L3NtYWxsPicgOiAnJ30ke3JbN10gPyAnPGJyPjxzbWFsbCBjbGFzcz0ibXV0ZWQiPicgKyBlc2Mocls3XSkgKyAnPC9zbWFsbD4nIDogJyd9PC90ZD48L3RyPmApLmpvaW4oJycpCiAgICA6ICc8dHI+PHRkIGNvbHNwYW49IjQiIGNsYXNzPSJlbXB0eSI+2YjZhNinINmC2YbYp9ipIPCfkYw8L3RkPjwvdHI+JzsKICAkKCdlcGctbW9yZScpLnRleHRDb250ZW50ID0gcm93cy5sZW5ndGggPiBzaG93bi5sZW5ndGggPyBg2KjZitio2YrZkdmGINij2YjZhCAke3Nob3duLmxlbmd0aH0g2YXZhiAke3Jvd3MubGVuZ3RofSDigJQg2KfYs9iq2LnZhdmEINin2YTYqNit2KtgIDogYCR7cm93cy5sZW5ndGh9INmC2YbYp9ipYDsKfQokKCdlcGctcScpLm9uaW5wdXQgPSAoKSA9PiBkcmF3RXBnKCk7Ci8vIC0tLS0tLS0tLS0gcGF5bWVudCAtLS0tLS0tLS0tCmFzeW5jIGZ1bmN0aW9uIGxvYWRQYXkoKSB7CiAgY29uc3QgciA9IGF3YWl0IGFwaSgncGF5Jyk7CiAgJCgncGF5LXByaWNlJykudmFsdWUgPSByLnByaWNlIHx8ICcnOyAkKCdwYXktbGluaycpLnZhbHVlID0gci5saW5rIHx8ICcnOyAkKCdwYXktb24nKS5jbGFzc0xpc3QudG9nZ2xlKCdvbicsICEhci5vbik7CiAgJCgncGF5LXN0JykudGV4dENvbnRlbnQgPSAoci5vbiA/ICfYtNi62ZHYp9mEJyA6ICfZhdi32YHZiicpICsgKHIubGluayA/ICcgwrcgVmVubW8gQCcgKyByLmxpbmsucmVwbGFjZSgvXkAvLCAnJykgOiAnJyk7Cn0KJCgncGF5LW9uJykub25jbGljayA9ICgpID0+ICQoJ3BheS1vbicpLmNsYXNzTGlzdC50b2dnbGUoJ29uJyk7CiQoJ3BheS1zYXZlJykub25jbGljayA9IGFzeW5jICgpID0+IHsKICBjb25zdCByID0gYXdhaXQgYXBpKCdwYXknLCB7IHByaWNlOiAkKCdwYXktcHJpY2UnKS52YWx1ZS50cmltKCksIGxpbms6ICQoJ3BheS1saW5rJykudmFsdWUudHJpbSgpLCBvbjogJCgncGF5LW9uJykuY2xhc3NMaXN0LmNvbnRhaW5zKCdvbicpIH0pOwogICQoJ3BheS1tc2cnKS50ZXh0Q29udGVudCA9IHIub2sgPyAn2KfZhtit2YHYuCDinJMnIDogKHIuZXJyb3IgfHwgJ9iu2LfYoycpOyBsb2FkUGF5KCk7Cn07Ci8vIC0tLS0tLS0tLS0gcHJvbW8gY29kZXM6IG9uZSB1c2UsIG9uZSBkZXZpY2UgLS0tLS0tLS0tLQpjb25zdCBwY29kZSA9IChjKSA9PiBjLnJlcGxhY2UoLyguezR9KSguezR9KS8sICckMS0kMicpOwphc3luYyBmdW5jdGlvbiBsb2FkUHJvbW9zKCkgewogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ3Byb21vcycpOyBjb25zdCBsaXN0ID0gci5wcm9tb3MgfHwgW107CiAgY29uc3QgZnJlZSA9IGxpc3QuZmlsdGVyKChwKSA9PiAhcC51c2VkX2J5KS5sZW5ndGg7CiAgJCgncHJvbW8tbicpLnRleHRDb250ZW50ID0gYCR7ZnJlZX0g2KzYp9mH2LIgwrcgJHtsaXN0Lmxlbmd0aCAtIGZyZWV9INmF2LPYqti52YXZhGA7CiAgJCgncHRiJykuaW5uZXJIVE1MID0gbGlzdC5sZW5ndGggPyBsaXN0Lm1hcCgocCkgPT4gewogICAgY29uc3QgZCA9IHAudXNlZF9ieSA/IGRldnMuZmluZCgoeCkgPT4geC5jb2RlID09PSBwLnVzZWRfYnkpIDogbnVsbDsKICAgIGNvbnN0IHN0ID0gcC51c2VkX2J5ID8gYDxzcGFuIGNsYXNzPSJzdCBzLW9mZiI+2YXYs9iq2LnZhdmEIMK3ICR7ZXNjKGQ/Lm5hbWUgfHwgcHJldHR5KHAudXNlZF9ieSkpfSDCtyDZgtio2YQgJHthZ28ocC51c2VkX2F0KX08L3NwYW4+YCA6ICc8c3BhbiBjbGFzcz0ic3Qgcy1vbiI+2KzYp9mH2LI8L3NwYW4+JzsKICAgIHJldHVybiBgPHRyPjx0ZD48c3BhbiBjbGFzcz0iY29kZSI+JHtlc2MocGNvZGUocC5jb2RlKSl9PC9zcGFuPjwvdGQ+PHRkPiR7ZXNjKHAubm90ZSB8fCAnJyl9PC90ZD48dGQ+JHtzdH08L3RkPgogICAgICA8dGQgc3R5bGU9InRleHQtYWxpZ246bGVmdCI+JHtwLnVzZWRfYnkgPyAnJyA6IGA8YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGRhdGEtY3A9IiR7ZXNjKHBjb2RlKHAuY29kZSkpfSI+2YbYs9iuPC9idXR0b24+IGB9PGJ1dHRvbiBjbGFzcz0iYnRuIHJlZCBzbSIgZGF0YS1wZD0iJHtlc2MocC5jb2RlKX0iPtit2LDZgTwvYnV0dG9uPjwvdGQ+PC90cj5gOwogIH0pLmpvaW4oJycpIDogJzx0cj48dGQgY29sc3Bhbj0iNCIgY2xhc3M9ImVtcHR5Ij7ZhdinINmB2Yog2KPZg9mI2KfYryDigJQg2KPYtdiv2LEg2KPZiNmEINmD2YjYryDZhdmGINmB2YjZgjwvdGQ+PC90cj4nOwogICQoJ3B0YicpLnF1ZXJ5U2VsZWN0b3JBbGwoJ1tkYXRhLWNwXScpLmZvckVhY2goKGIpID0+IGIub25jbGljayA9ICgpID0+IHsgbmF2aWdhdG9yLmNsaXBib2FyZD8ud3JpdGVUZXh0KGIuZGF0YXNldC5jcCk7IHRvYXN0KCfYp9mG2KrYs9iuOiAnICsgYi5kYXRhc2V0LmNwKTsgfSk7CiAgJCgncHRiJykucXVlcnlTZWxlY3RvckFsbCgnW2RhdGEtcGRdJykuZm9yRWFjaCgoYikgPT4gYi5vbmNsaWNrID0gYXN5bmMgKCkgPT4geyBpZiAoIWNvbmZpcm0oJ9it2LDZgSDYp9mE2YPZiNiv2J8nKSkgcmV0dXJuOyBhd2FpdCBhcGkoJ3Byb21vX2RlbGV0ZScsIHsgY29kZTogYi5kYXRhc2V0LnBkIH0pOyBsb2FkUHJvbW9zKCk7IH0pOwp9CiQoJ3BnZW4nKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ3Byb21vJywgeyBuOiArJCgncGNvdW50JykudmFsdWUsIG5vdGU6ICQoJ3Bub3RlJykudmFsdWUudHJpbSgpIH0pOwogIGlmIChyLm9rKSB7ICQoJ3Bub3RlJykudmFsdWUgPSAnJzsgdG9hc3QoJ9iq2YUg2KXYtdiv2KfYsSAnICsgKHIuY29kZXMgfHwgW10pLmxlbmd0aCArICcg2YPZiNivJyk7IGxvYWRQcm9tb3MoKTsgfSBlbHNlIHRvYXN0KHIuZXJyb3IgfHwgJ9iu2LfYoycpOwp9Owpkb2N1bWVudC5xdWVyeVNlbGVjdG9yQWxsKCcubmF2W2RhdGEtdl0nKS5mb3JFYWNoKChuKSA9PiBuLm9uY2xpY2sgPSAoKSA9PiB2aWV3KG4uZGF0YXNldC52KSk7Cgphc3luYyBmdW5jdGlvbiBsb2FkKCkgewogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ2RldmljZXMnKTsKICBpZiAoci5vayA9PT0gZmFsc2UgJiYgci5lcnJvcikgeyBsb2NhdGlvbi5yZWxvYWQoKTsgcmV0dXJuOyB9CiAgZGV2cyA9IHIuZGV2aWNlcyB8fCBbXTsKICByZW5kZXJTdGF0cygpOyByZW5kZXJUYWJsZSgpOyByZW5kZXJBdHRuKCk7CiAgbG9hZEhlYWx0aCgpOwp9CmFzeW5jIGZ1bmN0aW9uIGxvYWRIZWFsdGgoKSB7CiAgY29uc3QgciA9IGF3YWl0IGFwaSgnaGVhbHRoJyk7CiAgY29uc3QgaCA9IHIuaGVhbHRoIHx8IFtdOwogICQoJ2hsLW4nKS50ZXh0Q29udGVudCA9IGgubGVuZ3RoID8gYCR7aC5sZW5ndGh9INiq2YLYsdmK2LFgIDogJyc7CiAgJCgnaGwnKS5pbm5lckhUTUwgPSBoLmxlbmd0aCA/IGgubWFwKCh4KSA9PiBgPHRyPjx0ZD48c3BhbiBjbGFzcz0ic3QgJHt4LmtpbmQgPT09ICdvZmYtYWlyJyA/ICdzLW9uJyA6IHgua2luZCA9PT0gJ2ZyZWV6ZScgPyAncy1zb29uJyA6ICdzLW9mZid9Ij4ke3gua2luZCA9PT0gJ29mZi1haXInID8gJ9mC2YbYp9ipINiz2YjYr9inINi52YbYryDYp9mE2YXYstmI2K8nIDogeC5raW5kID09PSAnZnJlZXplJyA/ICfYudmE2ZHZgtiqINin2YTYtNin2LTYqScgOiAn2KrYs9mD2ZHYsSDYqNiu2LfYoyd9PC9zcGFuPjwvdGQ+CiAgICA8dGQ+JHtlc2MoeC5uYW1lIHx8IHByZXR0eSh4LmNvZGUpKX08YnI+PHNtYWxsIGNsYXNzPSJtdXRlZCI+JHtlc2MoeC52ZXIpfSDCtyDZgtio2YQgJHthZ28oeC50KX08L3NtYWxsPjwvdGQ+CiAgICA8dGQ+PGRldGFpbHM+PHN1bW1hcnkgY2xhc3M9Im11dGVkIj7Yp9mE2KrZgdin2LXZitmEPC9zdW1tYXJ5PjxwcmUgZGlyPSJsdHIiIHN0eWxlPSJ3aGl0ZS1zcGFjZTpwcmUtd3JhcDtmb250LXNpemU6MTFweDttYXgtaGVpZ2h0OjI2MHB4O292ZXJmbG93OmF1dG8iPiR7ZXNjKHguaW5mbyl9PC9wcmU+PC9kZXRhaWxzPjwvdGQ+PC90cj5gKS5qb2luKCcnKQogICAgOiAnPHRyPjx0ZCBjbGFzcz0ibXV0ZWQiPuKckyDZiNmE2Kcg2LnYt9mEINi52YTZiSDYo9mKINis2YfYp9iyPC90ZD48L3RyPic7Cn0KJCgnaGwtY2xyJykub25jbGljayA9IGFzeW5jICgpID0+IHsgaWYgKCFjb25maXJtKCfZhdiz2K0g2YPZhCDYp9mE2KrZgtin2LHZitix2J8nKSkgcmV0dXJuOyBhd2FpdCBhcGkoJ2hlYWx0aC9jbGVhcicsIHt9KTsgbG9hZEhlYWx0aCgpOyB9OwokKCdyZWZyZXNoJykub25jbGljayA9ICgpID0+IGxvYWQoKS50aGVuKCgpID0+IHRvYXN0KCfYqtmFINin2YTYqtit2K/ZitirJykpOwoKZnVuY3Rpb24gY291bnRzKCkgewogIGNvbnN0IGMgPSB7IGFsbDogZGV2cy5sZW5ndGgsIG9uOiAwLCB3YWl0OiAwLCBzb29uOiAwLCBleHA6IDAsIG9mZjogMCwgb25saW5lOiAwLCB3YXRjaDogMCB9OwogIGRldnMuZm9yRWFjaCgoZCkgPT4geyBjW3N0YXRlKGQpLmtdKys7IGlmIChpc09ubGluZShkKSkgYy5vbmxpbmUrKzsgaWYgKGlzV2F0Y2hpbmcoZCkpIGMud2F0Y2grKzsgfSk7CiAgcmV0dXJuIGM7Cn0KZnVuY3Rpb24gcmVuZGVyU3RhdHMoKSB7CiAgY29uc3QgYyA9IGNvdW50cygpOwogIGNvbnN0IFMgPSBbWydhbGwnLCAn2YPZhCDYp9mE2KPYrNmH2LLYqScsIGMuYWxsLCAndmFyKC0tdDIpJ10sIFsnb25saW5lJywgJ9mF2KrYtdmEINin2YTYotmGJywgYy5vbmxpbmUsICd2YXIoLS1hKSddLCBbJ3dhdGNoJywgJ9mK2LTYp9mH2K8g2KfZhNii2YYnLCBjLndhdGNoLCAndmFyKC0tYSknXSwgWydvbicsICfYtNi62ZHYp9mEJywgYy5vbiArIGMuc29vbiwgJ3ZhcigtLWEpJ10sCiAgICBbJ3dhaXQnLCAn2KjYp9mG2KrYuNin2LEg2KfZhNiq2YHYudmK2YQnLCBjLndhaXQsICd2YXIoLS1iKSddLCBbJ3Nvb24nLCAn2YrZhtiq2YfZiiDYrtmE2KfZhCA3INij2YrYp9mFJywgYy5zb29uLCAndmFyKC0teSknXSwgWydleHAnLCAn2YXZhtiq2YfZiicsIGMuZXhwLCAndmFyKC0tciknXSwgWydvZmYnLCAn2YXZiNmC2YjZgScsIGMub2ZmLCAndmFyKC0tdDMpJ11dOwogICQoJ3N0YXRzJykuaW5uZXJIVE1MID0gUy5tYXAoKFtrLCBsLCBuLCBjb2xdKSA9PiBgPGRpdiBjbGFzcz0ic3RhdCIgZGF0YS1mPSIke2t9Ij48ZGl2IGNsYXNzPSJsIj48c3BhbiBjbGFzcz0iZG90IiBzdHlsZT0iYmFja2dyb3VuZDoke2NvbH0iPjwvc3Bhbj4ke2x9PC9kaXY+PGRpdiBjbGFzcz0ibiI+JHtufTwvZGl2PjwvZGl2PmApLmpvaW4oJycpOwogIGRvY3VtZW50LnF1ZXJ5U2VsZWN0b3JBbGwoJy5zdGF0JykuZm9yRWFjaCgocykgPT4gcy5vbmNsaWNrID0gKCkgPT4geyBmaWx0ZXIgPSBzLmRhdGFzZXQuZjsgdmlldygnZGV2cycpOyByZW5kZXJUYWJsZSgpOyB9KTsKICBjb25zdCBGID0gW1snYWxsJywgJ9in2YTZg9mEJ10sIFsnb25saW5lJywgJ9mF2KrYtdmEINin2YTYotmGJ10sIFsnd2F0Y2gnLCAn2YrYtNin2YfYryDYp9mE2KLZhiddLCBbJ29uJywgJ9i02LrZkdin2YQnXSwgWyd3YWl0JywgJ9io2KfZhtiq2LjYp9ixINin2YTYqtmB2LnZitmEJ10sIFsnc29vbicsICfZitmG2KrZh9mKINmC2LHZitio2KfZiyddLCBbJ2V4cCcsICfZhdmG2KrZh9mKJ10sIFsnb2ZmJywgJ9mF2YjZgtmI2YEnXV07CiAgJCgnY2hpcHMnKS5pbm5lckhUTUwgPSBGLm1hcCgoW2ssIGxdKSA9PiBgPGJ1dHRvbiBjbGFzcz0iY2hpcCR7ZmlsdGVyID09PSBrID8gJyBvbicgOiAnJ30iIGRhdGEtZj0iJHtrfSI+JHtsfSA8c3BhbiBjbGFzcz0icGlsbCI+JHtrID09PSAnb24nID8gYy5vbiArIGMuc29vbiA6IGNba119PC9zcGFuPjwvYnV0dG9uPmApLmpvaW4oJycpOwogIGRvY3VtZW50LnF1ZXJ5U2VsZWN0b3JBbGwoJy5jaGlwJykuZm9yRWFjaCgoYikgPT4gYi5vbmNsaWNrID0gKCkgPT4geyBmaWx0ZXIgPSBiLmRhdGFzZXQuZjsgcmVuZGVyU3RhdHMoKTsgcmVuZGVyVGFibGUoKTsgfSk7Cn0KZnVuY3Rpb24gcm93KGQpIHsKICBjb25zdCBzID0gc3RhdGUoZCk7CiAgY29uc3QgcGxzID0gKGQucGxheWxpc3QgPyBgPHNwYW4gY2xhc3M9InRhZyI+JHtlc2MoZC5wbGF5bGlzdCl9PC9zcGFuPmAgOiAnPHNwYW4gY2xhc3M9Im11dGVkIj7igJQ8L3NwYW4+JykgKyAoZC5leHRyYXMgfHwgW10pLm1hcCgoeCkgPT4gYDxzcGFuIGNsYXNzPSJ0YWciPisgJHtlc2MoeCl9PC9zcGFuPmApLmpvaW4oJycpOwogIHJldHVybiBgPHRyIGRhdGEtYz0iJHtlc2MoZC5jb2RlKX0iPjx0ZD48c3BhbiBjbGFzcz0iY29kZSI+JHtwcmV0dHkoZXNjKGQuY29kZSkpfTwvc3Bhbj48L3RkPgogICAgPHRkIGNsYXNzPSJ3aG8iPjxiPiR7ZC5uYW1lID8gZXNjKGQubmFtZSkgOiAnPHNwYW4gY2xhc3M9Im11dGVkIj7YqNiv2YjZhiDYp9iz2YU8L3NwYW4+J308L2I+PHNtYWxsPiR7ZXNjKGQubW9kZWwgfHwgJycpfTwvc21hbGw+JHt3aGVyZShkKX0ke3dhdGNoaW5nKGQpfTwvdGQ+CiAgICA8dGQ+JHtwbHN9JHtkLmhhc192cG4gPyAnPHNwYW4gY2xhc3M9InRhZyI+8J+boSBWUE48L3NwYW4+JyA6ICcnfSR7ZC5wcm9tbyA/ICc8c3BhbiBjbGFzcz0idGFnIj4nICsgKGQucHJvbW8uc3RhcnRzV2l0aCgnUEFJRCcpID8gJ/CfkrMg2K/Zgdi5JyA6ICfwn46fICcgKyBlc2MoZC5wcm9tby5yZXBsYWNlKC8oLns0fSkoLns0fSkvLCAnJDEtJDInKSkpICsgJzwvc3Bhbj4nIDogJyd9PC90ZD48dGQ+PHNwYW4gY2xhc3M9InN0IHMtJHtzLmt9Ij4ke2lzT25saW5lKGQpID8gJzxzcGFuIGNsYXNzPSJvbmxpbmUiPjwvc3Bhbj4nIDogJyd9JHtzLnR9PC9zcGFuPjwvdGQ+CiAgICA8dGQgY2xhc3M9ImhpZGUtbSBtdXRlZCI+JHthZ28oZC5zZWVuKX08L3RkPjx0ZCBjbGFzcz0iaGlkZS1tIG11dGVkIj4ke2RheShkLmV4cGlyZXMpIHx8ICfigJQnfTwvdGQ+PC90cj5gOwp9CmZ1bmN0aW9uIGJpbmRSb3dzKHRiKSB7IHRiLnF1ZXJ5U2VsZWN0b3JBbGwoJ3RyW2RhdGEtY10nKS5mb3JFYWNoKCh0cikgPT4gdHIub25jbGljayA9ICgpID0+IG9wZW5EcmF3ZXIodHIuZGF0YXNldC5jKSk7IH0KZnVuY3Rpb24gcmVuZGVyVGFibGUoKSB7CiAgY29uc3QgcSA9ICQoJ3EnKS52YWx1ZS50cmltKCkudG9Mb3dlckNhc2UoKS5yZXBsYWNlKC9ccy9nLCAnJyk7CiAgY29uc3QgbGlzdCA9IGRldnMuZmlsdGVyKChkKSA9PiB7CiAgICBjb25zdCBrID0gc3RhdGUoZCkuazsKICAgIGlmIChmaWx0ZXIgPT09ICd3YXRjaCcgPyAhaXNXYXRjaGluZyhkKSA6IGZpbHRlciA9PT0gJ29ubGluZScgPyAhaXNPbmxpbmUoZCkgOiBmaWx0ZXIgPT09ICdvbicgPyAhKGsgPT09ICdvbicgfHwgayA9PT0gJ3Nvb24nKSA6IGZpbHRlciAhPT0gJ2FsbCcgJiYgayAhPT0gZmlsdGVyKSByZXR1cm4gZmFsc2U7CiAgICBpZiAoIXEpIHJldHVybiB0cnVlOwogICAgcmV0dXJuIFtkLmNvZGUsIGQubmFtZSwgZC5wbGF5bGlzdCwgZC5tb2RlbCwgZC5ub3dfdGl0bGUsIC4uLihkLmV4dHJhcyB8fCBbXSldLnNvbWUoKHYpID0+IFN0cmluZyh2IHx8ICcnKS50b0xvd2VyQ2FzZSgpLnJlcGxhY2UoL1xzL2csICcnKS5pbmNsdWRlcyhxKSk7CiAgfSk7CiAgLy8gZGV2aWNlcyBvZiBvbmUgZ3JvdXAgKHRoZSBmaWVsZCAi2KfZhNmF2KzZhdmI2LnYqSIpIGFyZSBzaG93biB0b2dldGhlcjogdGhleSBzaGFyZSBmYXZvcml0ZXMgYW5kIGNvbnRpbnVlIHdhdGNoaW5nCiAgY29uc3QgZ3JwID0gbmV3IE1hcCgpLCBsb29zZSA9IFtdOwogIGxpc3QuZm9yRWFjaCgoZCkgPT4geyBjb25zdCBrID0gU3RyaW5nKGQuZ3JwIHx8ICcnKS50cmltKCkudG9Mb3dlckNhc2UoKTsgaWYgKCFrKSBsb29zZS5wdXNoKGQpOyBlbHNlIHsgaWYgKCFncnAuaGFzKGspKSBncnAuc2V0KGssIFtdKTsgZ3JwLmdldChrKS5wdXNoKGQpOyB9IH0pOwogIGNvbnN0IHBhcnRzID0gW107CiAgWy4uLmdycC5lbnRyaWVzKCldLnNvcnQoKGEsIGIpID0+IGFbMF0ubG9jYWxlQ29tcGFyZShiWzBdKSkuZm9yRWFjaCgoW2ssIGRzXSkgPT4gewogICAgcGFydHMucHVzaChgPHRyIGNsYXNzPSJncnAiPjx0ZCBjb2xzcGFuPSI2Ij7wn5GlICR7ZXNjKGRzWzBdLmdycCl9IDxzbWFsbCBjbGFzcz0ibXV0ZWQiPsK3ICR7ZHMubGVuZ3RofSAke2RzLmxlbmd0aCA+IDEgPyAn2KPYrNmH2LLYqSDCtyDYp9mE2YXZgdi22YTYqSDZiNil2YPZhdin2YQg2KfZhNmF2LTYp9mH2K/YqSDZhdiq2LLYp9mF2YbYqSDYqNmK2YbZh9mFJyA6ICfYrNmH2KfYsid9PC9zbWFsbD48L3RkPjwvdHI+YCArIGRzLm1hcChyb3cpLmpvaW4oJycpKTsKICB9KTsKICBpZiAobG9vc2UubGVuZ3RoKSBwYXJ0cy5wdXNoKChncnAuc2l6ZSA/IGA8dHIgY2xhc3M9ImdycCI+PHRkIGNvbHNwYW49IjYiPtio2K/ZiNmGINmF2KzZhdmI2LnYqSA8c21hbGwgY2xhc3M9Im11dGVkIj7CtyDZhdinINio2KrYqtiy2KfZhdmGICjYrdi3INmF2KzZhdmI2LnYqSDYqNiu2KfZhtipICLYp9mE2YXYrNmF2YjYudipIik8L3NtYWxsPjwvdGQ+PC90cj5gIDogJycpICsgbG9vc2UubWFwKHJvdykuam9pbignJykpOwogICQoJ3RiJykuaW5uZXJIVE1MID0gbGlzdC5sZW5ndGggPyBwYXJ0cy5qb2luKCcnKSA6IGA8dHI+PHRkIGNvbHNwYW49IjYiIGNsYXNzPSJlbXB0eSI+2YXYpyDZgdmKINij2KzZh9iy2Kkg2YfZiNmGPC90ZD48L3RyPmA7CiAgYmluZFJvd3MoJCgndGInKSk7Cn0KJCgncScpLm9uaW5wdXQgPSByZW5kZXJUYWJsZTsKZnVuY3Rpb24gcmVuZGVyQXR0bigpIHsKICBjb25zdCBvcmRlciA9IHsgd2FpdDogMCwgc29vbjogMSwgZXhwOiAyIH07CiAgY29uc3QgbGlzdCA9IGRldnMuZmlsdGVyKChkKSA9PiBzdGF0ZShkKS5rIGluIG9yZGVyKS5zb3J0KChhLCBiKSA9PiBvcmRlcltzdGF0ZShhKS5rXSAtIG9yZGVyW3N0YXRlKGIpLmtdKTsKICAkKCdhdHRuLW4nKS50ZXh0Q29udGVudCA9IGxpc3QubGVuZ3RoID8gYCR7bGlzdC5sZW5ndGh9INis2YfYp9iyYCA6ICcnOwogICQoJ2F0dG4nKS5pbm5lckhUTUwgPSBsaXN0Lmxlbmd0aCA/IGxpc3QubWFwKHJvdykuam9pbignJykgOiBgPHRyPjx0ZCBjbGFzcz0iZW1wdHkiPtmD2YQg2LTZiiDYqtmF2KfZhSDinJMg4oCUINmF2Kcg2YHZiiDYo9is2YfYstipINio2KfZhtiq2LjYp9ixINij2Ygg2YXZhtiq2YfZitipPC90ZD48L3RyPmA7CiAgYmluZFJvd3MoJCgnYXR0bicpKTsKfQoKLy8gLS0tLS0tLS0tLSBkcmF3ZXIgLS0tLS0tLS0tLQpmdW5jdGlvbiBvcGVuRHJhd2VyKGNvZGUpIHsKICBlZGl0aW5nID0gY29kZSA/IGRldnMuZmluZCgoeCkgPT4geC5jb2RlID09PSBjb2RlKSA6IG51bGw7CiAgY29uc3QgZCA9IGVkaXRpbmcgfHwge307CiAgJCgnZHQnKS50ZXh0Q29udGVudCA9IGVkaXRpbmcgPyAoZC5uYW1lIHx8ICfYrNmH2KfYsiAnICsgcHJldHR5KGQuY29kZSkpIDogJ9is2YfYp9iyINis2K/ZitivJzsKICAkKCdkc3ViJykuaW5uZXJIVE1MID0gZWRpdGluZyA/IGA8c3BhbiBjbGFzcz0iY29kZSI+JHtwcmV0dHkoZXNjKGQuY29kZSkpfTwvc3Bhbj4gwrcgJHtlc2MoZC5tb2RlbCB8fCAnJyl9IMK3INii2K7YsSDYuNmH2YjYsSAke2FnbyhkLnNlZW4pfSR7d2F0Y2hpbmcoZCkgPyAnPGJyPicgKyB3YXRjaGluZyhkKSA6ICcnfWAgOiAn2KfZg9iq2Kgg2KfZhNmD2YjYryDYp9mE2YTZiiDYuNin2YfYsSDYudmE2Ykg2LTYp9i02Kkg2KfZhNiy2KjZiNmGJzsKICAkKCdjb2RlJykudmFsdWUgPSBkLmNvZGUgPyBwcmV0dHkoZC5jb2RlKSA6ICcnOyAkKCdjb2RlJykuZGlzYWJsZWQgPSBmYWxzZTsKICAkKCduYW1lJykudmFsdWUgPSBkLm5hbWUgfHwgJyc7ICQoJ3duYW1lJykudmFsdWUgPSBkLndlbGNvbWUgfHwgJyc7ICQoJ2dycCcpLnZhbHVlID0gZC5ncnAgfHwgJyc7ICQoJ3BsJykudmFsdWUgPSBkLnBsYXlsaXN0IHx8IHBsYXlsaXN0c1swXSB8fCAnJzsKICAkKCd1JykudmFsdWUgPSAnJzsgJCgncCcpLnZhbHVlID0gJyc7ICQoJ2V4JykudmFsdWUgPSBkYXkoZC5leHBpcmVzKTsKICAkKCdsaGludCcpLnRleHRDb250ZW50ID0gZC5oYXNfbG9naW4gPyAn2KfZhNmK2YjYstixINmF2K3ZgdmI2Lgg2YjZhdi02YHZkdixLiDYp9mD2KrYqCDZitmI2LLYsSDZiNio2KfYs9mI2YjYsdivINis2K/Yp9ivINio2LMg2KXYsNinINio2K/ZgyDYqti62YrZkdix2YfZhS4nIDogJ9in2YPYqtioINin2YTZitmI2LLYsSDZiNin2YTYqNin2LPZiNmI2LHYryDYqtio2Lkg2KfZhNmAIHBsYXlsaXN0Lic7CiAgJCgnYWN0JykuY2xhc3NMaXN0LnRvZ2dsZSgnb24nLCBlZGl0aW5nID8gISFkLmFjdGl2ZSA6IHRydWUpOwogICQoJ2RlbCcpLmNsYXNzTGlzdC50b2dnbGUoJ2hpZGUnLCAhZWRpdGluZyk7ICQoJ3hzZWMnKS5jbGFzc0xpc3QudG9nZ2xlKCdoaWRlJywgIWVkaXRpbmcpOyAkKCd2c2VjJykuY2xhc3NMaXN0LnRvZ2dsZSgnaGlkZScsICFlZGl0aW5nKTsKICAkKCd2Y29uZicpLnZhbHVlID0gJyc7IHZkcmF3KGQuaGFzX3Zwbik7CiAgcmVuZGVyRXh0cmFzKCk7ICQoJ3NtJykudGV4dENvbnRlbnQgPSAnJzsKICAkKCdzY3JpbScpLmNsYXNzTGlzdC5hZGQoJ29wZW4nKTsgJCgnZHJhd2VyJykuY2xhc3NMaXN0LmFkZCgnb3BlbicpOwogIHNldFRpbWVvdXQoKCkgPT4gKGVkaXRpbmcgPyAkKCduYW1lJykgOiAkKCdjb2RlJykpLmZvY3VzKCksIDI1MCk7Cn0KZnVuY3Rpb24gY2xvc2VEcmF3ZXIoKSB7ICQoJ3NjcmltJykuY2xhc3NMaXN0LnJlbW92ZSgnb3BlbicpOyAkKCdkcmF3ZXInKS5jbGFzc0xpc3QucmVtb3ZlKCdvcGVuJyk7IGVkaXRpbmcgPSBudWxsOyB9CiQoJ2FkZCcpLm9uY2xpY2sgPSAoKSA9PiBvcGVuRHJhd2VyKG51bGwpOwokKCdkeCcpLm9uY2xpY2sgPSAkKCdjYW5jZWwnKS5vbmNsaWNrID0gJCgnc2NyaW0nKS5vbmNsaWNrID0gY2xvc2VEcmF3ZXI7CmRvY3VtZW50LmFkZEV2ZW50TGlzdGVuZXIoJ2tleWRvd24nLCAoZSkgPT4geyBpZiAoZS5rZXkgPT09ICdFc2NhcGUnKSBjbG9zZURyYXdlcigpOyB9KTsKJCgnYWN0Jykub25jbGljayA9ICgpID0+ICQoJ2FjdCcpLmNsYXNzTGlzdC50b2dnbGUoJ29uJyk7CmRvY3VtZW50LnF1ZXJ5U2VsZWN0b3JBbGwoJ1tkYXRhLWFkZF0nKS5mb3JFYWNoKChiKSA9PiBiLm9uY2xpY2sgPSAoKSA9PiB7CiAgY29uc3QgbiA9ICtiLmRhdGFzZXQuYWRkOwogIGlmICghbikgeyAkKCdleCcpLnZhbHVlID0gJyc7IHJldHVybjsgfQogIGNvbnN0IGN1ciA9ICQoJ2V4JykudmFsdWUgPyBEYXRlLnBhcnNlKCQoJ2V4JykudmFsdWUpIDogMDsKICAkKCdleCcpLnZhbHVlID0gZGF5KE1hdGgubWF4KGN1ciwgRGF0ZS5ub3coKSkgKyBuICogREFZKTsKfSk7CmZ1bmN0aW9uIHJlbmRlckV4dHJhcygpIHsKICBjb25zdCB4cyA9IGVkaXRpbmc/LmV4dHJhcyB8fCBbXTsKICAkKCd4bGlzdCcpLmlubmVySFRNTCA9IHhzLmxlbmd0aCA/IHhzLm1hcCgoeCkgPT4gYDxkaXYgY2xhc3M9InhsIj48c3BhbiBjbGFzcz0idGFnIj4ke2VzYyh4KX08L3NwYW4+PGJ1dHRvbiBjbGFzcz0iYnRuIHJlZCBzbSIgZGF0YS14PSIke2VzYyh4KX0iPti02YrZhDwvYnV0dG9uPjwvZGl2PmApLmpvaW4oJycpIDogJzxkaXYgY2xhc3M9Im11dGVkIiBzdHlsZT0iZm9udC1zaXplOjEzcHgiPtmF2Kcg2YHZiiBwbGF5bGlzdHMg2KXYttin2YHZitipLjwvZGl2Pic7CiAgJCgneGxpc3QnKS5xdWVyeVNlbGVjdG9yQWxsKCdbZGF0YS14XScpLmZvckVhY2goKGIpID0+IGIub25jbGljayA9IGFzeW5jICgpID0+IHsKICAgIGlmICghY29uZmlybShg2LTZitmEICR7Yi5kYXRhc2V0Lnh9INmF2YYg2YfYsNinINin2YTYrNmH2KfYstifYCkpIHJldHVybjsKICAgIGF3YWl0IGFwaSgnZXh0cmEnLCB7IGNvZGU6IGVkaXRpbmcuY29kZSwgcGxheWxpc3Q6IGIuZGF0YXNldC54LCByZW1vdmU6IHRydWUgfSk7CiAgICBhd2FpdCByZWxvYWRFZGl0aW5nKCk7IHRvYXN0KCfYp9mG2LTYp9mE2KonKTsKICB9KTsKfQphc3luYyBmdW5jdGlvbiByZWxvYWRFZGl0aW5nKCkgeyBjb25zdCBjID0gZWRpdGluZz8uY29kZTsgYXdhaXQgbG9hZCgpOyBpZiAoYykgeyBlZGl0aW5nID0gZGV2cy5maW5kKCh4KSA9PiB4LmNvZGUgPT09IGMpOyByZW5kZXJFeHRyYXMoKTsgfSB9CiQoJ3hhZGQnKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGlmICghZWRpdGluZykgcmV0dXJuOwogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ2V4dHJhJywgeyBjb2RlOiBlZGl0aW5nLmNvZGUsIHBsYXlsaXN0OiAkKCd4cGwnKS52YWx1ZSwgdXNlcjogJCgneHUnKS52YWx1ZSwgcGFzczogJCgneHAnKS52YWx1ZSB9KTsKICBpZiAoci5vaykgeyAkKCd4dScpLnZhbHVlID0gJyc7ICQoJ3hwJykudmFsdWUgPSAnJzsgYXdhaXQgcmVsb2FkRWRpdGluZygpOyB0b2FzdCgn2KfZhti22KfZgdiqIOKckyDigJQg2K7ZhNmKINin2YTYstio2YjZhiDZitmD2KjYsyBSZWxvYWQnKTsgfQogIGVsc2UgJCgnc20nKS5pbm5lckhUTUwgPSBgPHNwYW4gY2xhc3M9ImJhZCI+JHtlc2Moci5lcnJvcil9PC9zcGFuPmA7Cn07Ci8vIFByb3RvbiBvbmx5IChvd25lciwgMTEgTm92IDIwMjYpOiBwYXN0ZSB0aGUgZGV2aWNlJ3Mgb3duIFByb3RvbiBXaXJlR3VhcmQgZmlsZSwgb3IgdGFrZSBpdCBvZmYKY29uc3QgdmRyYXcgPSAob24pID0+IHsKICAkKCd2c3RhdGUnKS5pbm5lckhUTUwgPSBvbiA/ICc8c3BhbiBjbGFzcz0ib2siPvCfm6Eg2YfYsNinINin2YTYrNmH2KfYsiDYudmG2K/ZhyBWUE4g4oCUINio2YrYuNmH2LHZhNmHINiy2LEgVlBOIE9OL09GRjwvc3Bhbj4nIDogJzxzcGFuIGNsYXNzPSJtdXRlZCI+2YXYpyDZgdmKIFZQTiDZhNmH2LDYpyDYp9mE2KzZh9in2LIgKNmF2Kcg2KjZiti42YfYsdmE2Ycg2KPZiiDYrtmK2KfYsSBWUE4pPC9zcGFuPic7CiAgJCgndmRlbCcpLmNsYXNzTGlzdC50b2dnbGUoJ2hpZGUnLCAhb24pOwp9OwokKCd2c2F2ZScpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgaWYgKCFlZGl0aW5nKSByZXR1cm47CiAgY29uc3QgciA9IGF3YWl0IGFwaSgndnBuJywgeyBjb2RlOiBlZGl0aW5nLmNvZGUsIGNvbmY6ICQoJ3Zjb25mJykudmFsdWUgfSk7CiAgaWYgKHIub2spIHsgJCgndmNvbmYnKS52YWx1ZSA9ICcnOyBhd2FpdCByZWxvYWRFZGl0aW5nKCk7IHZkcmF3KGVkaXRpbmcuaGFzX3Zwbik7IHRvYXN0KCdWUE4g2KfZhtit2YHYuCDigJQg2K7ZhNmKINin2YTYstio2YjZhiDZitmD2KjYsyBSZWxvYWQnKTsgfQogIGVsc2UgJCgnc20nKS5pbm5lckhUTUwgPSBgPHNwYW4gY2xhc3M9ImJhZCI+JHtlc2Moci5lcnJvcil9PC9zcGFuPmA7Cn07CiQoJ3ZkZWwnKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGlmICghZWRpdGluZyB8fCAhY29uZmlybSgn2LTZitmEINin2YTZgCBWUE4g2YXZhiDZh9iw2Kcg2KfZhNis2YfYp9iy2J8nKSkgcmV0dXJuOwogIGF3YWl0IGFwaSgndnBuJywgeyBjb2RlOiBlZGl0aW5nLmNvZGUsIGNvbmY6ICcnIH0pOyBhd2FpdCByZWxvYWRFZGl0aW5nKCk7IHZkcmF3KGVkaXRpbmcuaGFzX3Zwbik7IHRvYXN0KCfYp9mG2LTYp9mEIOKAlCDYqNmK2K7YqtmB2Yog2K7Zitin2LEg2KfZhNmAIFZQTiDZhdmGINin2YTYrNmH2KfYsicpOwp9OwokKCdzYXZlJykub25jbGljayA9IGFzeW5jICgpID0+IHsKICBjb25zdCBjb2RlID0gJCgnY29kZScpLnZhbHVlLnJlcGxhY2UoL1xEL2csICcnKTsKICBpZiAoY29kZS5sZW5ndGggIT09IDgpIHsgJCgnc20nKS5pbm5lckhUTUwgPSAnPHNwYW4gY2xhc3M9ImJhZCI+2YPZiNivINin2YTYrNmH2KfYsiA4INij2LHZgtin2YU8L3NwYW4+JzsgcmV0dXJuOyB9CiAgLy8gYSBuZXcgY29kZSBmb3IgdGhpcyBkZXZpY2UgKHRoZSBhcHAgd2FzIHB1dCBiYWNrKTogZXZlcnl0aGluZyBtb3ZlcyB0byBpdCBmaXJzdAogIGlmIChlZGl0aW5nICYmIGNvZGUgIT09IGVkaXRpbmcuY29kZSkgewogICAgaWYgKCFjb25maXJtKGDZhtmC2YQgJHtlZGl0aW5nLm5hbWUgfHwgJ9in2YTYrNmH2KfYsid9INmF2YYg2KfZhNmD2YjYryAke3ByZXR0eShlZGl0aW5nLmNvZGUpfSDZhNmE2YPZiNivINin2YTYrNiv2YrYryAke3ByZXR0eShjb2RlKX3Yn2ApKSByZXR1cm47CiAgICBjb25zdCBtID0gYXdhaXQgYXBpKCdyZWNvZGUnLCB7IGZyb206IGVkaXRpbmcuY29kZSwgdG86IGNvZGUgfSk7CiAgICBpZiAoIW0ub2spIHsgJCgnc20nKS5pbm5lckhUTUwgPSBgPHNwYW4gY2xhc3M9ImJhZCI+JHtlc2MobS5lcnJvcil9PC9zcGFuPmA7IHJldHVybjsgfQogICAgYXdhaXQgbG9hZCgpOyBlZGl0aW5nID0gZGV2cy5maW5kKCh4KSA9PiB4LmNvZGUgPT09IGNvZGUpIHx8IGVkaXRpbmc7CiAgfQogIGNvbnN0IGQgPSBkZXZzLmZpbmQoKHgpID0+IHguY29kZSA9PT0gY29kZSk7CiAgaWYgKCFkPy5oYXNfbG9naW4gJiYgKCEkKCd1JykudmFsdWUgfHwgISQoJ3AnKS52YWx1ZSkpIHsgJCgnc20nKS5pbm5lckhUTUwgPSAnPHNwYW4gY2xhc3M9ImJhZCI+2KfZg9iq2Kgg2KfZhNmK2YjYstixINmI2KfZhNio2KfYs9mI2YjYsdivPC9zcGFuPic7IHJldHVybjsgfQogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ3NhdmUnLCB7IGNvZGUsIG5hbWU6ICQoJ25hbWUnKS52YWx1ZS50cmltKCksIHdlbGNvbWU6ICQoJ3duYW1lJykudmFsdWUudHJpbSgpLCBncnA6ICQoJ2dycCcpLnZhbHVlLnRyaW0oKSwgcGxheWxpc3Q6ICQoJ3BsJykudmFsdWUsIHVzZXI6ICQoJ3UnKS52YWx1ZSwgcGFzczogJCgncCcpLnZhbHVlLCBleHBpcmVzOiAkKCdleCcpLnZhbHVlLCBhY3RpdmU6ICQoJ2FjdCcpLmNsYXNzTGlzdC5jb250YWlucygnb24nKSB9KTsKICBpZiAoIXIub2spIHsgJCgnc20nKS5pbm5lckhUTUwgPSBgPHNwYW4gY2xhc3M9ImJhZCI+JHtlc2Moci5lcnJvcil9PC9zcGFuPmA7IHJldHVybjsgfQogICQoJ3AnKS52YWx1ZSA9ICcnOyBjbG9zZURyYXdlcigpOyBhd2FpdCBsb2FkKCk7IHRvYXN0KCfYp9mG2K3Zgdi4IOKckyDigJQg2K7ZhNmKINin2YTYstio2YjZhiDZitmD2KjYsyBSZWxvYWQnKTsKfTsKJCgnZGVsJykub25jbGljayA9IGFzeW5jICgpID0+IHsKICBpZiAoIWVkaXRpbmcgfHwgIWNvbmZpcm0oYNit2LDZgSDYp9mE2KzZh9in2LIgJHtwcmV0dHkoZWRpdGluZy5jb2RlKX0g2YbZh9in2KbZitin2YvYn2ApKSByZXR1cm47CiAgYXdhaXQgYXBpKCdkZWxldGUnLCB7IGNvZGU6IGVkaXRpbmcuY29kZSB9KTsgY2xvc2VEcmF3ZXIoKTsgYXdhaXQgbG9hZCgpOyB0b2FzdCgn2KfZhtit2LDZgScpOwp9Owppbml0KCk7CnNldEludGVydmFsKCgpID0+IHsgaWYgKCEkKCdhcHAnKS5jbGFzc0xpc3QuY29udGFpbnMoJ2hpZGUnKSAmJiAhJCgnZHJhd2VyJykuY2xhc3NMaXN0LmNvbnRhaW5zKCdvcGVuJykpIGxvYWQoKTsgfSwgMTUwMDApOwo8L3NjcmlwdD48L2JvZHk+PC9odG1sPgo="), (c) => c.charCodeAt(0)));
