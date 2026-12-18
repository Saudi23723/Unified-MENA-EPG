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

let grpDone = false, tokDone = false, privSeenDone = false, relayDone = false, pingDone = false, purgeDone = false;
// the owner's own relay server (Hetzner, Falkenstein; 17 Dec 2026): devices switched to it play through it
const RELAY = "";   // the Hetzner relay was closed on 17 Dec 2026 (Strong refuses server addresses: 511)
const AUTO_PRIVATE = true;
// the app that keeps everything when its link changes (guide, favorites, Continue watching by the playlist's name, and
// it says its version): an older app keeps the public link until it has updated itself (owner, 9 Dec 2026: "the
// customer must not feel anything when his link changes")
const PRIV_MIN = 226;
const newTok = () => b64(crypto.getRandomValues(new Uint8Array(12))).replace(/\+/g, "-").replace(/\//g, "_").replace(/=/g, "");
// a device's private link for one playlist: this site's own address, the device's secret, the playlist's name
const privLink = (origin, tok, pl) => `${origin}/r/${tok}/${pl}`;
async function schema(db) {
  await db.batch([
    db.prepare("CREATE TABLE IF NOT EXISTS devices (code TEXT PRIMARY KEY, created INTEGER, seen INTEGER, model TEXT, name TEXT, playlist TEXT, login TEXT, expires INTEGER, active INTEGER DEFAULT 1)"),
    db.prepare("CREATE TABLE IF NOT EXISTS admin (k TEXT PRIMARY KEY, v TEXT)"),
    db.prepare("CREATE TABLE IF NOT EXISTS sessions (token TEXT PRIMARY KEY, until INTEGER)"),
    // more playlists on the same device (owner, 3 Nov 2026): the app's Playlists screen switches between them
    db.prepare("CREATE TABLE IF NOT EXISTS extras (code TEXT, playlist TEXT, login TEXT, PRIMARY KEY (code, playlist))"),
    // a WireGuard VPN for the device (owner, 3 Nov 2026), stored encrypted like the logins
    db.prepare("CREATE TABLE IF NOT EXISTS vpn (code TEXT PRIMARY KEY, conf TEXT)"),
    // Surfshark (owner, 17 Dec 2026): each device that gets it holds one of SS_SLOTS WireGuard keys
    db.prepare("CREATE TABLE IF NOT EXISTS ss (code TEXT PRIMARY KEY, slot INTEGER)"),
    // the owner's home cameras (Dahua NVR, owner 9 Dec 2026: "Live Home" in the app on the devices he picks), stored
    // encrypted like the logins: the NVR's serial number, its user and password, how many cameras
    db.prepare("CREATE TABLE IF NOT EXISTS cams (code TEXT PRIMARY KEY, conf TEXT)"),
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
    // item by item (owner, 16 Dec 2026: "exact"): one row per favorite / title / position, the newest change wins
    db.prepare("CREATE TABLE IF NOT EXISTS sync_kv (name TEXT, k TEXT, t INTEGER, v TEXT, at INTEGER, PRIMARY KEY (name, k))"),
    db.prepare("CREATE INDEX IF NOT EXISTS sync_kv_at ON sync_kv (name, at)"),
    // promo codes (owner, 9 Nov 2026): made on the admin page, each opens ONE device ONCE
    // the name on the welcome screen (owner, 11 Nov 2026): typed by the owner for each device
    db.prepare("CREATE TABLE IF NOT EXISTS welcome (code TEXT PRIMARY KEY, name TEXT)"),
    db.prepare("CREATE TABLE IF NOT EXISTS promo (code TEXT PRIMARY KEY, created INTEGER, note TEXT, used_by TEXT, used_at INTEGER)"),
    // the app's own health reports (owner, 13 Nov 2026: "make sure these errors never happen again"): when the app
    // stops by an error or its screen freezes, the device sends what happened, so it is seen and fixed the same day
    db.prepare("CREATE TABLE IF NOT EXISTS health (id INTEGER PRIMARY KEY AUTOINCREMENT, code TEXT, t INTEGER, kind TEXT, ver TEXT, info TEXT)"),
    // a channel's guide chosen on the admin site (owner, 8 Dec 2026): only the request is kept here; GitHub writes it
    // into the repository (tools/epg_web_apply.py), which stays the one place the guides come from
    // devices the owner deleted (owner, 17 Dec 2026: "I delete a device and it comes back"): their app keeps asking,
    // and that no longer makes it again; a save / promo / payment for the code brings it back on purpose
    db.prepare("CREATE TABLE IF NOT EXISTS gone (code TEXT PRIMARY KEY, t INTEGER)"),
    // where a new code came from (owner, 18 Dec 2026: "find out where these come from first — hackers?"):
    // the browser / app, the network (company), the place and which site opened it
    db.prepare("CREATE TABLE IF NOT EXISTS src (code TEXT PRIMARY KEY, t INTEGER, ua TEXT, org TEXT, asn INTEGER, country TEXT, city TEXT, site TEXT)"),
    db.prepare("CREATE TABLE IF NOT EXISTS epg_edits (id INTEGER PRIMARY KEY AUTOINCREMENT, t INTEGER, pl TEXT, sid INTEGER, epg TEXT, name TEXT)"),
  ]);
  // the group a device belongs to (owner, 24 Nov 2026): the devices of one group share favorites and continue watching
  if (!grpDone) { try { await db.prepare("ALTER TABLE devices ADD COLUMN grp TEXT").run(); } catch (e) {} grpDone = true; }
  // the device's own private link (owner, 8 Dec 2026: "a link of its own for each customer, made and renewed with one
  // click"): empty = the device uses the public playlist links, as before
  if (!tokDone) { try { await db.prepare("ALTER TABLE devices ADD COLUMN tok TEXT").run(); } catch (e) {} tokDone = true; }
  // when the device last came through its private link (owner, 9 Dec 2026: "🔒 working on the private link ✓")
  if (!privSeenDone) { try { await db.prepare("ALTER TABLE devices ADD COLUMN priv_seen INTEGER").run(); } catch (e) {} privSeenDone = true; }
  // the device plays through our relay server (owner, 17 Dec 2026: "I choose who goes through the server")
  // when the app last said "my screen is open" (owner, 17 Dec 2026: "the TV is off and it says on"): only the app's
  // own sign every minute counts as connected; any other call (a check, a guide) no longer does; 0 = it went away
  if (!pingDone) { try { await db.prepare("ALTER TABLE devices ADD COLUMN ping_t INTEGER").run(); } catch (e) {} pingDone = true; }
  if (!relayDone) { try { await db.prepare("ALTER TABLE devices ADD COLUMN relay INTEGER DEFAULT 0").run(); } catch (e) {} relayDone = true; }
  // the owner (17 Dec 2026 21:23, again 18 Dec 07:24): every device still waiting for activation taken off the admin site, once
  if (!purgeDone) {
    try {
      if (!(await db.prepare("SELECT v FROM admin WHERE k='purge_pending_1218'").first())) {
        const now = Date.now();
        await db.batch([
          db.prepare("INSERT OR REPLACE INTO gone (code, t) SELECT code, ? FROM devices WHERE login IS NULL OR playlist IS NULL").bind(now),
          db.prepare("DELETE FROM devices WHERE login IS NULL OR playlist IS NULL"),
          db.prepare("INSERT OR REPLACE INTO admin (k, v) VALUES ('purge_pending_1218', ?)").bind(String(now)),
        ]);
      }
    } catch (e) {}
    purgeDone = true;
  }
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
    // ---- a device's private link: /r/<secret>/<playlist>/<what the app asks> ----
    // Only that device's secret opens it (a new one from the admin page closes the old at once; a stopped or expired
    // device gets nothing). Everything goes on to the playlist's own relay, which stays as it is: lists and the
    // guide come back through here, a video is sent on to the provider exactly as the public link does.
    if (p.startsWith("/r/")) {
      const m = p.match(/^\/r\/([A-Za-z0-9_-]{12,40})\/([a-z0-9]+)(\/.*)?$/);
      if (!m || !PLAYLISTS[m[2]]) return new Response("Not found", { status: 404 });
      const d = await env.DB.prepare("SELECT code, active, expires, priv_seen FROM devices WHERE tok=?").bind(m[1]).first();
      if (!d || !d.active || (d.expires && d.expires < Date.now())) return new Response("This link is closed", { status: 403 });
      // written at most every 10 minutes (not on every request)
      if (!d.priv_seen || Date.now() - d.priv_seen > 600000) await env.DB.prepare("UPDATE devices SET priv_seen=? WHERE code=?").bind(Date.now(), d.code).run();
      const target = PLAYLISTS[m[2]] + (m[3] || "/") + url.search;
      const h = new Headers();
      for (const k of ["user-agent", "range", "accept", "accept-encoding", "if-none-match", "if-modified-since"]) { const v = req.headers.get(k); if (v) h.set(k, v); }
      const r = await fetch(target, { method: req.method === "HEAD" ? "HEAD" : "GET", headers: h, redirect: "manual" });
      const out = new Headers(r.headers);
      out.set("Access-Control-Allow-Origin", "*");
      // the relay's own address never shows: a redirect back into the relay is made to go through this link
      const loc = out.get("Location");
      if (loc && loc.startsWith(PLAYLISTS[m[2]])) out.set("Location", privLink(url.origin, m[1], m[2]) + loc.slice(PLAYLISTS[m[2]].length));
      return new Response(r.body, { status: r.status, headers: out });
    }
    // GET /api/epg-ask: what GitHub has to do for the guides - a check asked for on the admin site, and the guide
    // choices of the last 14 days (playlist, channel number, guide id: nothing private). GitHub's loop reads it
    // every 30 seconds (live_patch.yml) and writes the new ones into the repository.
    if (p === "/api/epg-ask") {
      const c = await env.DB.prepare("SELECT v FROM admin WHERE k='epg_check'").first();
      const ra = await env.DB.prepare("SELECT v FROM admin WHERE k='run_all'").first();
      const rc = await env.DB.prepare("SELECT v FROM admin WHERE k='run_channels'").first();
      const r = await env.DB.prepare("SELECT id, t, pl, sid, epg FROM epg_edits WHERE t > ? ORDER BY id").bind(Date.now() - 14 * 86400000).all();
      return json({ check: c ? +c.v : 0, run_all: ra ? +ra.v : 0, run_channels: rc ? +rc.v : 0, edits: r.results || [] });
    }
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
      // a private link (this site's /r/<secret>/<playlist>/...) is asked of the playlist's relay itself (a worker
      // does not fetch its own address), only with this device's own secret
      if (t.hostname === url.hostname && t.pathname.startsWith("/r/")) {
        const m = t.pathname.match(/^\/r\/([A-Za-z0-9_-]{12,40})\/([a-z0-9]+)(\/.*)?$/);
        const own = m && PLAYLISTS[m[2]] ? await env.DB.prepare("SELECT code FROM devices WHERE tok=? AND code=?").bind(m[1], code).first() : null;
        if (!own) return new Response("not allowed", { status: 403, headers: CORS });
        t = new URL(PLAYLISTS[m[2]] + (m[3] || "/") + t.search);
      }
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
      const u = new URL(req.url); u.searchParams.delete("web"); u.searchParams.set("wa", "1");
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
        if (await env.DB.prepare("SELECT code FROM gone WHERE code=?").bind(code).first()) return json({ status: "deleted" });
        await env.DB.prepare("INSERT INTO devices (code, created, seen, model, active) VALUES (?,?,?,?,1)")
          .bind(code, now, now, (url.searchParams.get("model") || "").slice(0, 60)).run();
        try {
          const cf = req.cf || {}, h = req.headers;
          let site = h.get("Origin") || h.get("Referer") || "";
          try { site = site ? new URL(site).host : (url.searchParams.get("wa") ? "web" : "app"); } catch (e) { site = "?"; }
          await env.DB.prepare("INSERT OR REPLACE INTO src (code, t, ua, org, asn, country, city, site) VALUES (?,?,?,?,?,?,?,?)")
            .bind(code, now, String(h.get("User-Agent") || "").slice(0, 200), String(cf.asOrganization || "").slice(0, 80), Number(cf.asn || 0),
              String(cf.country || ""), String(cf.city || "").slice(0, 60), site.slice(0, 60)).run();
          await place(env, req, code);
        } catch (e) {}
        return json({ status: "pending" });
      }
      await env.DB.prepare("UPDATE devices SET seen=? WHERE code=?").bind(now, code).run();
      if (!d.active) return json({ status: "stopped" });
      if (d.expires && d.expires < now) return json({ status: "expired", expires: d.expires });
      if (!d.login || !d.playlist) return json({ status: "pending" });
      const l = await open(env, d.login);
      // the web app keeps everything by the playlist's name; the TV app from PRIV_MIN on
      const canPriv = url.searchParams.get("wa") === "1" || Number(url.searchParams.get("v") || 0) >= PRIV_MIN;
      const srv = (pl) => (d.tok && canPriv && PLAYLISTS[pl]) ? privLink(url.origin, d.tok, pl) : (PLAYLISTS[pl] || pl);
      const lists = [{ name: d.playlist, server: srv(d.playlist), user: l.user, pass: l.pass }];
      const ex = await env.DB.prepare("SELECT playlist, login FROM extras WHERE code=?").bind(code).all();
      for (const e of ex.results || []) {
        try { const x = await open(env, e.login); lists.push({ name: e.playlist, server: srv(e.playlist), user: x.user, pass: x.pass }); } catch (err) {}
      }
      let vpn = "";
      const v = await env.DB.prepare("SELECT conf FROM vpn WHERE code=?").bind(code).first();
      if (v) { try { vpn = (await open(env, v.conf)).conf || ""; } catch (err) {} }
      if (/^SS:[A-Z]{2}$/.test(vpn)) vpn = "";   // Surfshark was refunded (17 Dec 2026): no VPN for a device that had it
      let cams = null;
      const cm = await env.DB.prepare("SELECT conf FROM cams WHERE code=?").bind(code).first();
      if (cm) { try { cams = await open(env, cm.conf); } catch (err) {} }
      const wr = await env.DB.prepare("SELECT name FROM welcome WHERE code=?").bind(code).first();
      const relay = d.relay ? RELAY : "";
      return json({ status: "active", cams, relay, server: lists[0].server, user: l.user, pass: l.pass, name: d.name || "", welcome: (wr && wr.name) || "", expires: d.expires || 0, playlists: lists, vpn,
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
        env.DB.prepare("UPDATE devices SET seen=?, ping_t=0 WHERE code=?").bind(now - 10 * 60000, code),
        env.DB.prepare("UPDATE now SET t=? WHERE code=?").bind(now - 10 * 60000, code),
      ]);
      else await env.DB.prepare("UPDATE devices SET seen=?, ping_t=? WHERE code=?").bind(now, now, code).run();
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
        env.DB.prepare("UPDATE devices SET seen=?, ping_t=? WHERE code=?").bind(now, now, code),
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
      // "report": the viewer's own Report problem from the player (owner, 16 Dec 2026)
      const kind = ["freeze", "report"].includes(String(b.kind || "")) ? String(b.kind) : "crash";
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
      await env.DB.prepare("DELETE FROM gone WHERE code=?").bind(code).run();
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
    // item by item: the device sends what changed on it (each with the time it changed) and gets back what changed on
    // the others since it last asked; one row per item, a newer time replaces an older one, a removal is a row too
    // the relay server asks whether a device may play through it (only devices switched on here, active, not expired)
    if (p === "/api/relay-ok") {
      const code = (url.searchParams.get("code") || "").replace(/\D/g, "");
      const d = code.length === 8 ? await env.DB.prepare("SELECT relay, active, expires FROM devices WHERE code=?").bind(code).first() : null;
      const ok = !!(d && d.relay && d.active && !(d.expires && d.expires < Date.now()));
      return json({ ok });
    }
    if (p === "/api/sync2" && req.method === "POST") {
      const b = await req.json().catch(() => ({}));
      const code = String(b.code || "").replace(/\D/g, "");
      const d = code.length === 8 ? await env.DB.prepare("SELECT grp FROM devices WHERE code=?").bind(code).first() : null;
      const nm = d && String(d.grp || "").trim().toLowerCase();
      if (!nm) return json({ error: "no group" }, 404);
      const now = Date.now();
      const items = Array.isArray(b.items) ? b.items.slice(0, 400) : [];
      const st = [];
      for (const it of items) {
        const k = String(it.k || "").slice(0, 300);
        if (!k) continue;
        const t = Math.min(Number(it.t) || 0, now + 60000);   // a device clock far ahead cannot win for ever
        const v = it.v === null || it.v === undefined ? null : String(it.v).slice(0, 20000);
        st.push(env.DB.prepare("INSERT INTO sync_kv (name, k, t, v, at) VALUES (?,?,?,?,?) ON CONFLICT(name, k) DO UPDATE SET t=excluded.t, v=excluded.v, at=excluded.at WHERE excluded.t > sync_kv.t")
          .bind(nm, k, t, v, now));
      }
      if (st.length) await env.DB.batch(st);
      const since = Number(b.since) || 0;
      const r = await env.DB.prepare("SELECT k, t, v FROM sync_kv WHERE name=? AND at>=?").bind(nm, since).all();
      return json({ now, rows: r.results || [] });
    }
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
        await env.DB.prepare("DELETE FROM gone WHERE code=?").bind(d).run();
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
    // our own domain (owner, 17 Dec 2026): the web app there runs on plain http, so Safari plays a playlist's video
    // straight from the provider on the viewer's own internet (an https page may not); a browser that tries https
    // first is sent back to http
    if (url.hostname === "saudi1tv.uk" || url.hostname === "www.saudi1tv.uk") {
      if (p === "/" || p === "") return Response.redirect("http://saudi1tv.uk/tv/", 302);
      if (url.protocol === "https:" && (p === "/tv" || p.startsWith("/tv/"))) return Response.redirect("http://saudi1tv.uk" + p + url.search, 302);
    }
    if (p === "/robots.txt") return new Response("User-agent: *\nDisallow: /\n", { headers: { "Content-Type": "text/plain" } });
    if (p === "/tv") return Response.redirect(url.origin + "/tv/", 301);
    if (p.startsWith("/tv/")) {
      const f = p.slice(4) || "index.html";
      const types = { html: "text/html; charset=utf-8", json: "application/manifest+json", png: "image/png", js: "text/javascript" };
      const ext = f.split(".").pop();
      if (!/^[a-z0-9_-]+\.[a-z0-9]+$/.test(f) || !types[ext]) return new Response("not found", { status: 404 });
      const r = await fetch("https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/main/ios/" + f, { cf: { cacheTtl: 120, cacheEverything: true } });
      if (!r.ok) return new Response("not found", { status: 404 });
      return new Response(r.body, { headers: { "Content-Type": types[ext], "Cache-Control": "public, max-age=120", "X-Robots-Tag": "noindex, nofollow" } });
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
      // a device's private link: "new" makes or renews it (the old one closes at once), "off" goes back to the public
      // links; code "all" does it for every device
      if (p === "/admin/api/link" && req.method === "POST") {
        const b = await req.json().catch(() => ({}));
        const act = b.action === "off" ? "off" : "new";
        const codes = b.code === "all"
          ? ((await env.DB.prepare(act === "new" ? "SELECT code FROM devices WHERE tok IS NULL OR tok=''" : "SELECT code FROM devices").all()).results || []).map((x) => x.code)
          : [String(b.code || "").replace(/\D/g, "")].filter((c) => c.length === 8);
        if (!codes.length && b.code !== "all") return json({ error: "The device code has 8 digits" }, 400);
        const done = {};
        for (const c of codes) {
          const t = act === "new" ? newTok() : null;
          await env.DB.prepare("UPDATE devices SET tok=? WHERE code=?").bind(t, c).run();
          done[c] = t ? privLink(url.origin, t, "") : "";
        }
        return json({ ok: true, done });
      }
      // the EPG page: choose a channel's guide, or ask for a check now
      if (p === "/admin/api/epg-edit" && req.method === "POST") {
        const b = await req.json().catch(() => ({}));
        const pl = String(b.pl || ""), sid = parseInt(b.sid, 10), epg = String(b.epg || "").trim();
        if (!PLAYLISTS[pl] || !(sid > 0)) return json({ error: "Unknown channel" }, 400);
        if (epg && !/^(-|([uoarle]:)?[A-Za-z0-9][A-Za-z0-9._&+'() -]{0,150})$/.test(epg)) return json({ error: "Not a guide id" }, 400);
        const r = await env.DB.prepare("INSERT INTO epg_edits (t, pl, sid, epg, name) VALUES (?,?,?,?,?)")
          .bind(Date.now(), pl, sid, epg, String(b.name || "").slice(0, 120)).run();
        return json({ ok: true, id: r.meta && r.meta.last_row_id });
      }
      // the two builds started from the site itself (owner, 8 Dec 2026: "not through GitHub"): every guide, or the
      // channels' guides; GitHub's loop starts them within 30 seconds
      if (p === "/admin/api/epg-run" && req.method === "POST") {
        const b = await req.json().catch(() => ({}));
        const k = b.what === "all" ? "run_all" : "run_channels";
        await env.DB.prepare("INSERT INTO admin (k,v) VALUES (?,?) ON CONFLICT(k) DO UPDATE SET v=excluded.v").bind(k, String(Date.now())).run();
        return json({ ok: true });
      }
      if (p === "/admin/api/epg-check" && req.method === "POST") {
        await env.DB.prepare("INSERT INTO admin (k,v) VALUES ('epg_check',?) ON CONFLICT(k) DO UPDATE SET v=excluded.v").bind(String(Date.now())).run();
        return json({ ok: true });
      }
      if (p === "/admin/api/epg-edits") {
        const r = await env.DB.prepare("SELECT id, t, pl, sid, epg, name FROM epg_edits ORDER BY id DESC LIMIT 200").all();
        return json({ edits: r.results || [] });
      }
      if (p === "/admin/api/health/clear" && req.method === "POST") {
        await env.DB.prepare("DELETE FROM health").run();
        return json({ ok: true });
      }
      if (p === "/admin/api/devices") {
        // a code that was never activated and whose page stayed open under 30 s is a passer-by, not a customer: web
        // crawlers and link previews open the web app once (owner, 18 Dec 2026: "these keep showing up"). A real
        // customer waits on the code screen, which asks again every 8 s. Such leftovers go after a day.
        // a code never activated whose page stayed open under 30 s is a passer-by (crawler, scanner, link preview), not a
        // customer waiting on the code screen (which asks every 8 s): not shown, and gone after a day (owner, 18 Dec 2026)
        await env.DB.prepare("DELETE FROM devices WHERE login IS NULL AND seen - created < 30000 AND seen < ?").bind(Date.now() - 86400000).run();
        const r = await env.DB.prepare("SELECT code, created, seen, model, name, grp, playlist, expires, active, login IS NOT NULL AS has_login, tok, priv_seen, relay, ping_t FROM devices WHERE NOT (login IS NULL AND seen - created < 30000) ORDER BY seen DESC").all();
        const ex = await env.DB.prepare("SELECT code, playlist FROM extras").all();
        const by = {};
        for (const e of ex.results || []) (by[e.code] = by[e.code] || []).push(e.playlist);
        const vp = await env.DB.prepare("SELECT code FROM vpn").all();
        const hv = new Set((vp.results || []).map((x) => x.code));
        const cmr = await env.DB.prepare("SELECT code FROM cams").all();
        const hc = new Set((cmr.results || []).map((x) => x.code));
        const prs = await env.DB.prepare("SELECT code, used_by FROM promo WHERE used_by IS NOT NULL").all();
        const pb = {};
        for (const x of prs.results || []) pb[x.used_by] = x.code;
        const pl = await env.DB.prepare("SELECT code, t, country, city, vpn FROM place").all();
        const wb = {};
        for (const x of pl.results || []) wb[x.code] = x;
        const wl = await env.DB.prepare("SELECT code, name FROM welcome").all();
        const wn = {};
        for (const x of wl.results || []) wn[x.code] = x.name;
        const sr = await env.DB.prepare("SELECT code, ua, org, asn, site FROM src").all();
        const sb = {};
        for (const x of sr.results || []) sb[x.code] = x;
        const nw = await env.DB.prepare("SELECT code, t, playlist, kind, title FROM now").all();
        const nb = {};
        for (const n of nw.results || []) nb[n.code] = n;
        return json({ devices: (r.results || []).map((d) => ({ ...d, extras: by[d.code] || [], has_vpn: hv.has(d.code), has_cams: hc.has(d.code), promo: pb[d.code] || "",
          now_t: nb[d.code]?.t || 0, now_playlist: nb[d.code]?.playlist || "", now_kind: nb[d.code]?.kind || "", now_title: nb[d.code]?.title || "",
          welcome: wn[d.code] || "", country: wb[d.code]?.country || "", city: wb[d.code]?.city || "", on_vpn: !!wb[d.code]?.vpn, place_t: wb[d.code]?.t || 0,
          src: !d.has_login && sb[d.code] ? sb[d.code] : null })) });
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
      // the home cameras of a device: empty serial = taken off
      if (p === "/admin/api/cams" && req.method === "POST") {
        const b = await req.json();
        const code = String(b.code || "").replace(/\D/g, "");
        const sn = String(b.sn || "").trim().replace(/\s+/g, "");
        const host = String(b.host || "").trim().replace(/^\w+:\/\//, "").replace(/\/.*$/, "");
        if (!sn && !host) { await env.DB.prepare("DELETE FROM cams WHERE code=?").bind(code).run(); return json({ ok: true }); }
        if (sn && !/^[A-Za-z0-9]{8,32}$/.test(sn)) return json({ error: "الرقم التسلسلي (SN) لازم يكون حروف وأرقام بس" }, 400);
        if (host && !/^[A-Za-z0-9.-]{3,80}(:\d{1,5})?$/.test(host)) return json({ error: "العنوان المباشر لازم يكون نطاق DDNS أو IP" }, 400);
        const old = await env.DB.prepare("SELECT conf FROM cams WHERE code=?").bind(code).first();
        let prev = {}; if (old) { try { prev = await open(env, old.conf); } catch (e) {} }
        const conf = { sn, host: host.replace(/:\d+$/, ""), rport: Math.max(1, Math.min(65535, parseInt(b.rport, 10) || (host.match(/:(\d+)$/) ? +host.match(/:(\d+)$/)[1] : 0) || prev.rport || 554)),
          wport: Math.max(1, Math.min(65535, parseInt(b.wport, 10) || prev.wport || 80)),
          user: String(b.user || "").trim() || prev.user || "admin", pass: String(b.pass || "") || prev.pass || "",
          ch: Math.max(1, Math.min(64, parseInt(b.ch, 10) || prev.ch || 4)), cloud: b.cloud === "amcrest" ? "amcrest" : "easy4ip" };
        if (!conf.pass) return json({ error: "حط باسورد الـ NVR" }, 400);
        await env.DB.prepare("INSERT OR REPLACE INTO cams (code, conf) VALUES (?,?)").bind(code, await seal(env, conf)).run();
        return json({ ok: true });
      }
      // the relay switch of one device, and what plays through the relay right now
      if (p === "/admin/api/relay" && req.method === "POST") {
        const b = await req.json();
        const code = String(b.code || "").replace(/\D/g, "");
        await env.DB.prepare("UPDATE devices SET relay=? WHERE code=?").bind(b.on ? 1 : 0, code).run();
        return json({ ok: true });
      }
      if (p === "/admin/api/relay-health") {
        try { const r = await fetch(RELAY + "/health", { cf: { cacheTtl: 0 } }); return json(await r.json()); }
        catch (e) { return json({ ok: false, error: "the relay server does not answer" }); }
      }
      if (p === "/admin/api/vpn" && req.method === "POST") {
        const b = await req.json();
        const code = String(b.code || "").replace(/\D/g, "");
        const conf = String(b.conf || "").trim();
        await env.DB.prepare("DELETE FROM ss WHERE code=?").bind(code).run();
        if (!conf) { await env.DB.prepare("DELETE FROM vpn WHERE code=?").bind(code).run(); return json({ ok: true }); }
        // "WARP": the app signs this device up with Cloudflare WARP by itself (free, its own key; owner 17 Dec 2026)
        if (conf.toUpperCase() !== "WARP" && (!/\[Interface\]/i.test(conf) || !/\[Peer\]/i.test(conf) || !/PrivateKey\s*=/i.test(conf))) return json({ error: "هذا مش ملف WireGuard (.conf) — من Proton: Downloads ← WireGuard configuration" }, 400);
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
        await env.DB.prepare("DELETE FROM gone WHERE code=?").bind(code).run();
        if (!d) await env.DB.prepare("INSERT INTO devices (code, created, seen, name, playlist, login, expires, active) VALUES (?,?,?,?,?,?,?,1)")
          .bind(code, Date.now(), 0, b.name || "", b.playlist || "", login, expires).run();
        else await env.DB.prepare("UPDATE devices SET name=?, playlist=?, login=?, expires=?, active=? WHERE code=?")
          .bind(b.name || "", b.playlist || "", login, expires, b.active === false ? 0 : 1, code).run();
        // a device activated now (it had no login before) gets its own private link at once (owner, 8 Dec 2026:
        // "each customer his own link, automatically"); the devices already working keep theirs until the owner says
        // (held back: the app before 1.0.210 reads its playlist's name from the address, so a private link would cost it
        // its guide and its Continue watching; switched on again once every device runs the app that reads the link)
        if (AUTO_PRIVATE && !d?.login && login) await env.DB.prepare("UPDATE devices SET tok=? WHERE code=? AND (tok IS NULL OR tok='')").bind(newTok(), code).run();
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
        const tables = ["devices", "extras", "vpn", "ss", "cams", "now", "place", "backup", "welcome", "health"];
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
        await env.DB.prepare("DELETE FROM vpn WHERE code=?").bind(String(code)).run(); await env.DB.prepare("DELETE FROM ss WHERE code=?").bind(String(code)).run();
        await env.DB.prepare("DELETE FROM cams WHERE code=?").bind(String(code)).run();
        await env.DB.prepare("DELETE FROM now WHERE code=?").bind(String(code)).run();
        await env.DB.prepare("DELETE FROM backup WHERE code=?").bind(String(code)).run();
        await env.DB.prepare("DELETE FROM welcome WHERE code=?").bind(String(code)).run();
        await env.DB.prepare("INSERT OR REPLACE INTO gone (code, t) VALUES (?,?)").bind(String(code), Date.now()).run();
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
const PAGE = new TextDecoder().decode(Uint8Array.from(atob("PCFkb2N0eXBlIGh0bWw+PGh0bWwgbGFuZz0iYXIiIGRpcj0icnRsIj48aGVhZD48bWV0YSBjaGFyc2V0PSJ1dGYtOCI+PG1ldGEgbmFtZT0idmlld3BvcnQiIGNvbnRlbnQ9IndpZHRoPWRldmljZS13aWR0aCxpbml0aWFsLXNjYWxlPTEiPgo8dGl0bGU+U0FVREkuVFYgwrcg2YTZiNit2Kkg2KfZhNil2K/Yp9ix2Kk8L3RpdGxlPgo8c3R5bGU+Cjpyb290ey0tYmc6IzA5MGMxMjstLXA6IzEyMTcyMjstLXAyOiMxOTIwMmU7LS1wMzojMjIyYjNkOy0tbGluZTojMjMyYzNlOy0tdDojZjJmNGY4Oy0tdDI6IzlhYTNiNTstLXQzOiM2Yjc0ODg7LS1hOiMwMGQ2OGY7LS1hMjojMDBiMzc3Oy0tcjojZmY0ZDVlOy0teTojZmZiMDIwOy0tYjojNGRhM2ZmOy0tc2g6MCAxMHB4IDMwcHggcmdiYSgwLDAsMCwuMzUpfQoqe2JveC1zaXppbmc6Ym9yZGVyLWJveH1odG1sLGJvZHl7aGVpZ2h0OjEwMCV9CmJvZHl7bWFyZ2luOjA7YmFja2dyb3VuZDpyYWRpYWwtZ3JhZGllbnQoMTIwMHB4IDYwMHB4IGF0IDEwMCUgLTEwJSwjMGYyYTIwIDAsdHJhbnNwYXJlbnQgNjAlKSx2YXIoLS1iZyk7Y29sb3I6dmFyKC0tdCk7Zm9udDoxNXB4LzEuNTUgc3lzdGVtLXVpLC1hcHBsZS1zeXN0ZW0sIlNlZ29lIFVJIixUYWhvbWEsc2Fucy1zZXJpZn0KYXtjb2xvcjppbmhlcml0fS5oaWRle2Rpc3BsYXk6bm9uZSFpbXBvcnRhbnR9Lm11dGVke2NvbG9yOnZhcigtLXQyKX0uY29kZXtmb250LWZhbWlseTp1aS1tb25vc3BhY2UsTWVubG8sbW9ub3NwYWNlO2xldHRlci1zcGFjaW5nOjEuNXB4O2RpcmVjdGlvbjpsdHI7ZGlzcGxheTppbmxpbmUtYmxvY2s7d2hpdGUtc3BhY2U6bm93cmFwfQouc2hlbGx7ZGlzcGxheTpncmlkO2dyaWQtdGVtcGxhdGUtY29sdW1uczoyNDBweCAxZnI7bWluLWhlaWdodDoxMDB2aH0KYXNpZGV7YmFja2dyb3VuZDpyZ2JhKDE4LDIzLDM0LC44NSk7YmFja2Ryb3AtZmlsdGVyOmJsdXIoMTBweCk7Ym9yZGVyLWxlZnQ6MXB4IHNvbGlkIHZhcigtLWxpbmUpO3BhZGRpbmc6MjJweCAxNHB4O3Bvc2l0aW9uOnN0aWNreTt0b3A6MDtoZWlnaHQ6MTAwdmg7ZGlzcGxheTpmbGV4O2ZsZXgtZGlyZWN0aW9uOmNvbHVtbjtnYXA6NnB4fQouYnJhbmR7Zm9udC1zaXplOjI0cHg7Zm9udC13ZWlnaHQ6ODAwO2xldHRlci1zcGFjaW5nOi41cHg7cGFkZGluZzo0cHggMTBweCAxOHB4O2RpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpyaWdodH0uYnJhbmQgYntjb2xvcjp2YXIoLS1hKX0KLm5hdntkaXNwbGF5OmZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2dhcDoxMHB4O3BhZGRpbmc6MTFweCAxMnB4O2JvcmRlci1yYWRpdXM6MTJweDtjb2xvcjp2YXIoLS10Mik7Y3Vyc29yOnBvaW50ZXI7Zm9udC13ZWlnaHQ6NjAwO2JvcmRlcjowO2JhY2tncm91bmQ6bm9uZTt3aWR0aDoxMDAlO3RleHQtYWxpZ246cmlnaHQ7Zm9udC1zaXplOjE1cHh9Ci5uYXY6aG92ZXJ7YmFja2dyb3VuZDp2YXIoLS1wMik7Y29sb3I6dmFyKC0tdCl9Lm5hdi5vbntiYWNrZ3JvdW5kOmxpbmVhci1ncmFkaWVudCg5MGRlZyx0cmFuc3BhcmVudCxyZ2JhKDAsMjE0LDE0MywuMTYpKTtjb2xvcjp2YXIoLS10KTtib3gtc2hhZG93Omluc2V0IC0zcHggMCAwIHZhcigtLWEpfQoubmF2IC5pY3t3aWR0aDoyMnB4O3RleHQtYWxpZ246Y2VudGVyfS5zcGFjZXJ7ZmxleDoxfQptYWlue3BhZGRpbmc6MjZweCAzMHB4IDYwcHg7bWF4LXdpZHRoOjEyNDBweDt3aWR0aDoxMDAlfQoudG9we2Rpc3BsYXk6ZmxleDthbGlnbi1pdGVtczpjZW50ZXI7anVzdGlmeS1jb250ZW50OnNwYWNlLWJldHdlZW47Z2FwOjE0cHg7bWFyZ2luLWJvdHRvbToyMnB4O2ZsZXgtd3JhcDp3cmFwfQpoMXttYXJnaW46MDtmb250LXNpemU6MjZweH1oMnttYXJnaW46MCAwIDRweDtmb250LXNpemU6MThweH0uc3Vie2NvbG9yOnZhcigtLXQyKTttYXJnaW46MnB4IDAgMH0KLmJ0bntiYWNrZ3JvdW5kOnZhcigtLWEpO2NvbG9yOiMwMzE0MGM7Ym9yZGVyOjA7Ym9yZGVyLXJhZGl1czoxMXB4O3BhZGRpbmc6MTFweCAxOHB4O2ZvbnQtd2VpZ2h0OjgwMDtmb250LXNpemU6MTQuNXB4O2N1cnNvcjpwb2ludGVyO2Rpc3BsYXk6aW5saW5lLWZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2dhcDo4cHg7dHJhbnNpdGlvbjouMTVzfQouYnRuOmhvdmVye2JhY2tncm91bmQ6dmFyKC0tYTIpfS5idG4uZ2hvc3R7YmFja2dyb3VuZDp2YXIoLS1wMik7Y29sb3I6dmFyKC0tdCk7Ym9yZGVyOjFweCBzb2xpZCB2YXIoLS1saW5lKX0uYnRuLmdob3N0OmhvdmVye2JhY2tncm91bmQ6dmFyKC0tcDMpfQouYnRuLnJlZHtiYWNrZ3JvdW5kOnJnYmEoMjU1LDc3LDk0LC4xNCk7Y29sb3I6dmFyKC0tcik7Ym9yZGVyOjFweCBzb2xpZCByZ2JhKDI1NSw3Nyw5NCwuMzUpfS5idG4uc217cGFkZGluZzo3cHggMTJweDtmb250LXNpemU6MTNweDtib3JkZXItcmFkaXVzOjlweH0KLnN0YXRze2Rpc3BsYXk6Z3JpZDtncmlkLXRlbXBsYXRlLWNvbHVtbnM6cmVwZWF0KGF1dG8tZml0LG1pbm1heCgxMzhweCwxZnIpKTtnYXA6MTRweDttYXJnaW4tYm90dG9tOjIycHh9Ci5zdGF0e2JhY2tncm91bmQ6bGluZWFyLWdyYWRpZW50KDE4MGRlZyx2YXIoLS1wMiksdmFyKC0tcCkpO2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7Ym9yZGVyLXJhZGl1czoxNnB4O3BhZGRpbmc6MTZweCAxOHB4O2JveC1zaGFkb3c6dmFyKC0tc2gpO2N1cnNvcjpwb2ludGVyO3RyYW5zaXRpb246LjE1c30KLnN0YXQ6aG92ZXJ7dHJhbnNmb3JtOnRyYW5zbGF0ZVkoLTJweCk7Ym9yZGVyLWNvbG9yOiMyZjNhNTJ9Ci5zdGF0IC5ue2ZvbnQtc2l6ZTozMHB4O2ZvbnQtd2VpZ2h0OjgwMDttYXJnaW4tdG9wOjRweH0uc3RhdCAubHtjb2xvcjp2YXIoLS10Mik7Zm9udC1zaXplOjEzcHg7ZGlzcGxheTpmbGV4O2FsaWduLWl0ZW1zOmNlbnRlcjtnYXA6N3B4fQouZG90e3dpZHRoOjlweDtoZWlnaHQ6OXB4O2JvcmRlci1yYWRpdXM6NTAlO2Rpc3BsYXk6aW5saW5lLWJsb2NrfQouY2FyZHtiYWNrZ3JvdW5kOnZhcigtLXApO2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7Ym9yZGVyLXJhZGl1czoxOHB4O2JveC1zaGFkb3c6dmFyKC0tc2gpfQouY2FyZC1oe2Rpc3BsYXk6ZmxleDthbGlnbi1pdGVtczpjZW50ZXI7anVzdGlmeS1jb250ZW50OnNwYWNlLWJldHdlZW47Z2FwOjEycHg7cGFkZGluZzoxNnB4IDE4cHg7Ym9yZGVyLWJvdHRvbToxcHggc29saWQgdmFyKC0tbGluZSk7ZmxleC13cmFwOndyYXB9Ci50b29sc3tkaXNwbGF5OmZsZXg7Z2FwOjhweDtmbGV4LXdyYXA6d3JhcDthbGlnbi1pdGVtczpjZW50ZXJ9Ci5zZWFyY2h7YmFja2dyb3VuZDp2YXIoLS1wMik7Ym9yZGVyOjFweCBzb2xpZCB2YXIoLS1saW5lKTtib3JkZXItcmFkaXVzOjExcHg7cGFkZGluZzo5cHggMTJweDtjb2xvcjp2YXIoLS10KTttaW4td2lkdGg6MjQwcHg7Zm9udC1zaXplOjE0cHh9Ci5jaGlwe2JhY2tncm91bmQ6dmFyKC0tcDIpO2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7Y29sb3I6dmFyKC0tdDIpO2JvcmRlci1yYWRpdXM6OTlweDtwYWRkaW5nOjZweCAxM3B4O2ZvbnQtc2l6ZToxM3B4O2N1cnNvcjpwb2ludGVyO2ZvbnQtd2VpZ2h0OjYwMH0KLmNoaXAub257YmFja2dyb3VuZDpyZ2JhKDAsMjE0LDE0MywuMTQpO2JvcmRlci1jb2xvcjpyZ2JhKDAsMjE0LDE0MywuNSk7Y29sb3I6dmFyKC0tYSl9Ci53cmFwe292ZXJmbG93LXg6YXV0b310YWJsZXt3aWR0aDoxMDAlO2JvcmRlci1jb2xsYXBzZTpjb2xsYXBzZX0KdGgsdGR7dGV4dC1hbGlnbjpyaWdodDtwYWRkaW5nOjEycHggMTRweDtib3JkZXItYm90dG9tOjFweCBzb2xpZCB2YXIoLS1saW5lKTtmb250LXNpemU6MTRweDt2ZXJ0aWNhbC1hbGlnbjptaWRkbGV9CnRoe2NvbG9yOnZhcigtLXQzKTtmb250LXdlaWdodDo3MDA7Zm9udC1zaXplOjEycHg7dGV4dC10cmFuc2Zvcm06dXBwZXJjYXNlO2xldHRlci1zcGFjaW5nOi41cHh9CnRib2R5IHRye3RyYW5zaXRpb246LjEycztjdXJzb3I6cG9pbnRlcn10Ym9keSB0cjpob3ZlcntiYWNrZ3JvdW5kOnJnYmEoMjU1LDI1NSwyNTUsLjAyNSl9Ci53aG8gYntkaXNwbGF5OmJsb2NrfS53aG8gc21hbGx7Y29sb3I6dmFyKC0tdDMpfQoudGFne2Rpc3BsYXk6aW5saW5lLWZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2dhcDo2cHg7cGFkZGluZzozcHggMTBweDtib3JkZXItcmFkaXVzOjk5cHg7Zm9udC1zaXplOjEycHg7YmFja2dyb3VuZDp2YXIoLS1wMyk7bWFyZ2luOjJweCAwIDJweCA0cHg7Zm9udC13ZWlnaHQ6NjAwfQouc3R7ZGlzcGxheTppbmxpbmUtZmxleDthbGlnbi1pdGVtczpjZW50ZXI7Z2FwOjdweDtmb250LXdlaWdodDo3MDA7Zm9udC1zaXplOjEzcHh9Ci5zLW9ue2NvbG9yOnZhcigtLWEpfS5zLXdhaXR7Y29sb3I6dmFyKC0tYil9LnMtZXhwe2NvbG9yOnZhcigtLXIpfS5zLW9mZntjb2xvcjp2YXIoLS10Myl9LnMtc29vbntjb2xvcjp2YXIoLS15KX0KLm9ubGluZXt3aWR0aDo4cHg7aGVpZ2h0OjhweDtib3JkZXItcmFkaXVzOjUwJTtiYWNrZ3JvdW5kOnZhcigtLWEpO2JveC1zaGFkb3c6MCAwIDAgNHB4IHJnYmEoMCwyMTQsMTQzLC4xOCk7ZGlzcGxheTppbmxpbmUtYmxvY2t9Ci5lbXB0eXtwYWRkaW5nOjQwcHg7dGV4dC1hbGlnbjpjZW50ZXI7Y29sb3I6dmFyKC0tdDIpfQovKiBkcmF3ZXIgKi8KLnNjcmlte3Bvc2l0aW9uOmZpeGVkO2luc2V0OjA7YmFja2dyb3VuZDpyZ2JhKDAsMCwwLC41NSk7YmFja2Ryb3AtZmlsdGVyOmJsdXIoMnB4KTt6LWluZGV4OjIwO29wYWNpdHk6MDtwb2ludGVyLWV2ZW50czpub25lO3RyYW5zaXRpb246LjJzfQouc2NyaW0ub3BlbntvcGFjaXR5OjE7cG9pbnRlci1ldmVudHM6YXV0b30KLmRyYXdlcntwb3NpdGlvbjpmaXhlZDt0b3A6MDtib3R0b206MDtsZWZ0OjA7d2lkdGg6bWluKDUyMHB4LDEwMCUpO2JhY2tncm91bmQ6dmFyKC0tcCk7Ym9yZGVyLXJpZ2h0OjFweCBzb2xpZCB2YXIoLS1saW5lKTt6LWluZGV4OjIxO3RyYW5zZm9ybTp0cmFuc2xhdGVYKC0xMDAlKTt0cmFuc2l0aW9uOi4yNXMgY3ViaWMtYmV6aWVyKC4yLC44LC4yLDEpO2Rpc3BsYXk6ZmxleDtmbGV4LWRpcmVjdGlvbjpjb2x1bW47Ym94LXNoYWRvdzp2YXIoLS1zaCl9Ci5kcmF3ZXIub3Blbnt0cmFuc2Zvcm06bm9uZX0KLmRoe3BhZGRpbmc6MjBweCAyMnB4O2JvcmRlci1ib3R0b206MXB4IHNvbGlkIHZhcigtLWxpbmUpO2Rpc3BsYXk6ZmxleDtqdXN0aWZ5LWNvbnRlbnQ6c3BhY2UtYmV0d2VlbjthbGlnbi1pdGVtczpjZW50ZXJ9Ci5kYntwYWRkaW5nOjZweCAyMnB4IDIycHg7b3ZlcmZsb3c6YXV0bztmbGV4OjE7bWluLWhlaWdodDowfS5kZntwYWRkaW5nOjE2cHggMjJweDtib3JkZXItdG9wOjFweCBzb2xpZCB2YXIoLS1saW5lKTtkaXNwbGF5OmZsZXg7Z2FwOjEwcHg7ZmxleC13cmFwOndyYXB9Ci5zZWN7bWFyZ2luLXRvcDoyMHB4O3BhZGRpbmc6MTZweDtib3JkZXI6MXB4IHNvbGlkIHZhcigtLWxpbmUpO2JvcmRlci1yYWRpdXM6MTRweDtiYWNrZ3JvdW5kOnZhcigtLXAyKX0KLnNlYyBoM3ttYXJnaW46MCAwIDRweDtmb250LXNpemU6MTRweDtjb2xvcjp2YXIoLS1hKTtkaXNwbGF5OmZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2dhcDo4cHh9CmxhYmVse2Rpc3BsYXk6YmxvY2s7Y29sb3I6dmFyKC0tdDIpO2ZvbnQtc2l6ZToxMi41cHg7bWFyZ2luOjEycHggMCA1cHg7Zm9udC13ZWlnaHQ6NjAwfQppbnB1dCxzZWxlY3R7d2lkdGg6MTAwJTtiYWNrZ3JvdW5kOnZhcigtLWJnKTtjb2xvcjp2YXIoLS10KTtib3JkZXI6MXB4IHNvbGlkIHZhcigtLWxpbmUpO2JvcmRlci1yYWRpdXM6MTBweDtwYWRkaW5nOjExcHggMTJweDtmb250LXNpemU6MTVweH0KaW5wdXQ6Zm9jdXMsc2VsZWN0OmZvY3Vze291dGxpbmU6MnB4IHNvbGlkIHZhcigtLWEpO2JvcmRlci1jb2xvcjp0cmFuc3BhcmVudH0KLmdyaWQye2Rpc3BsYXk6Z3JpZDtncmlkLXRlbXBsYXRlLWNvbHVtbnM6MWZyIDFmcjtnYXA6MTBweH0ucXVpY2t7ZGlzcGxheTpmbGV4O2dhcDo2cHg7bWFyZ2luLXRvcDo4cHg7ZmxleC13cmFwOndyYXB9Ci54bHtkaXNwbGF5OmZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2p1c3RpZnktY29udGVudDpzcGFjZS1iZXR3ZWVuO3BhZGRpbmc6OXB4IDEycHg7Ym9yZGVyOjFweCBzb2xpZCB2YXIoLS1saW5lKTtib3JkZXItcmFkaXVzOjEwcHg7bWFyZ2luLXRvcDo4cHg7YmFja2dyb3VuZDp2YXIoLS1iZyl9Ci5tc2d7bWluLWhlaWdodDoyMnB4O21hcmdpbi10b3A6MTBweDtmb250LXdlaWdodDo2MDB9Lm9re2NvbG9yOnZhcigtLWEpfS5iYWR7Y29sb3I6dmFyKC0tcil9Ci5zd2l0Y2h7ZGlzcGxheTpmbGV4O2FsaWduLWl0ZW1zOmNlbnRlcjtqdXN0aWZ5LWNvbnRlbnQ6c3BhY2UtYmV0d2VlbjttYXJnaW4tdG9wOjEycHh9Ci50Z3twb3NpdGlvbjpyZWxhdGl2ZTt3aWR0aDo0NnB4O2hlaWdodDoyNnB4O2JhY2tncm91bmQ6dmFyKC0tcDMpO2JvcmRlci1yYWRpdXM6OTlweDtjdXJzb3I6cG9pbnRlcjt0cmFuc2l0aW9uOi4ycztib3JkZXI6MH0KLnRnOjphZnRlcntjb250ZW50OiIiO3Bvc2l0aW9uOmFic29sdXRlO3RvcDozcHg7cmlnaHQ6M3B4O3dpZHRoOjIwcHg7aGVpZ2h0OjIwcHg7Ym9yZGVyLXJhZGl1czo1MCU7YmFja2dyb3VuZDojZmZmO3RyYW5zaXRpb246LjJzfQoudGcub257YmFja2dyb3VuZDp2YXIoLS1hKX0udGcub246OmFmdGVye3JpZ2h0OjIzcHh9Ci5sb2dpbnttYXgtd2lkdGg6NDIwcHg7bWFyZ2luOjEydmggYXV0bztwYWRkaW5nOjI4cHh9Ci50b2FzdHtwb3NpdGlvbjpmaXhlZDtib3R0b206MjJweDtsZWZ0OjUwJTt0cmFuc2Zvcm06dHJhbnNsYXRlWCgtNTAlKSB0cmFuc2xhdGVZKDMwcHgpO2JhY2tncm91bmQ6dmFyKC0tcDMpO2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7cGFkZGluZzoxMnB4IDE4cHg7Ym9yZGVyLXJhZGl1czoxMnB4O29wYWNpdHk6MDt0cmFuc2l0aW9uOi4yNXM7ei1pbmRleDo0MDtmb250LXdlaWdodDo2MDB9Ci50b2FzdC5zaG93e29wYWNpdHk6MTt0cmFuc2Zvcm06dHJhbnNsYXRlWCgtNTAlKX0KLmhlbHB7ZGlzcGxheTpncmlkO2dyaWQtdGVtcGxhdGUtY29sdW1uczpyZXBlYXQoYXV0by1maXQsbWlubWF4KDI2MHB4LDFmcikpO2dhcDoxNHB4fQouaGVscCAuY2FyZHtwYWRkaW5nOjE4cHh9LmhlbHAgb2x7bWFyZ2luOjhweCAwIDA7cGFkZGluZy1pbmxpbmUtc3RhcnQ6MjBweDtjb2xvcjp2YXIoLS10Mil9Ci5waWxse2ZvbnQtc2l6ZToxMXB4O3BhZGRpbmc6MnB4IDhweDtib3JkZXItcmFkaXVzOjk5cHg7YmFja2dyb3VuZDp2YXIoLS1wMyk7Y29sb3I6dmFyKC0tdDIpfQpAbWVkaWEgKG1heC13aWR0aDo4MjBweCl7LnNoZWxse2dyaWQtdGVtcGxhdGUtY29sdW1uczoxZnJ9YXNpZGV7cG9zaXRpb246c3RhdGljO2hlaWdodDphdXRvO2ZsZXgtZGlyZWN0aW9uOnJvdztvdmVyZmxvdy14OmF1dG87cGFkZGluZzoxMHB4O2JvcmRlcjowO2JvcmRlci1ib3R0b206MXB4IHNvbGlkIHZhcigtLWxpbmUpfQogLmJyYW5ke3BhZGRpbmc6NnB4IDEwcHh9Lm5hdnt3aWR0aDphdXRvO3doaXRlLXNwYWNlOm5vd3JhcH0uc3BhY2Vye2Rpc3BsYXk6bm9uZX1tYWlue3BhZGRpbmc6MThweCAxNHB4fS5zZWFyY2h7bWluLXdpZHRoOjA7ZmxleDoxfQogLmhpZGUtbXtkaXNwbGF5Om5vbmV9dGgsdGR7cGFkZGluZzoxMHB4IDhweH1bZGF0YS1tXXtkaXNwbGF5OmJsb2NrfQogYXNpZGV7cG9zaXRpb246c3RpY2t5O3RvcDowO3otaW5kZXg6MTU7YmFja2dyb3VuZDpyZ2JhKDE0LDE4LDI3LC45Nyk7LXdlYmtpdC1vdmVyZmxvdy1zY3JvbGxpbmc6dG91Y2g7c2Nyb2xsYmFyLXdpZHRoOm5vbmV9YXNpZGU6Oi13ZWJraXQtc2Nyb2xsYmFye2Rpc3BsYXk6bm9uZX0KIC5zdGF0c3tncmlkLXRlbXBsYXRlLWNvbHVtbnM6cmVwZWF0KDIsbWlubWF4KDAsMWZyKSk7Z2FwOjEwcHh9LnN0YXR7cGFkZGluZzoxMnB4IDE0cHg7Ym9yZGVyLXJhZGl1czoxNHB4fS5zdGF0IC5ue2ZvbnQtc2l6ZToyNHB4fQogaDF7Zm9udC1zaXplOjIycHh9LnRvcHttYXJnaW4tYm90dG9tOjE0cHh9LmNhcmR7Ym9yZGVyLXJhZGl1czoxNHB4O21hcmdpbi1ib3R0b206MTRweH0uY2FyZC1oe3BhZGRpbmc6MTJweH0uc2VhcmNoe21pbi13aWR0aDowO3dpZHRoOjEwMCV9CiAuZ3NlbHttaW4td2lkdGg6MDt3aWR0aDoxMDAlfS5kaHtwYWRkaW5nOjE0cHggMTZweH0uZGJ7cGFkZGluZzo0cHggMTRweCAxNnB4fS5kZntwYWRkaW5nOjEycHggMTRweH0uc2Vje3BhZGRpbmc6MTJweH0KIC5ncmlkMntncmlkLXRlbXBsYXRlLWNvbHVtbnM6MWZyfS50b2FzdHt3aWR0aDpjYWxjKDEwMCUgLSAzMnB4KTt0ZXh0LWFsaWduOmNlbnRlcn1pbnB1dCxzZWxlY3QsdGV4dGFyZWF7Zm9udC1zaXplOjE2cHh9CiAvKiBldmVyeSB0YWIgb24gdGhlIHBob25lIGF0IG9uY2UsIG5vIHNpZGV3YXlzIHNjcm9sbGluZyAob3duZXIsIDkgRGVjIDIwMjY6ICJ0aGUgYXBwIGRvZXNuJ3QgZmVlbCByaWdodCBvbiBhIHBob25lIikgKi8KIGFzaWRle2Rpc3BsYXk6Z3JpZDtncmlkLXRlbXBsYXRlLWNvbHVtbnM6cmVwZWF0KDQsbWlubWF4KDAsMWZyKSk7Z2FwOjZweDtvdmVyZmxvdzp2aXNpYmxlO3BhZGRpbmc6OHB4fQogYXNpZGUgLmJyYW5kLGFzaWRlIC5zcGFjZXJ7ZGlzcGxheTpub25lfQogYXNpZGUgLm5hdntkaXNwbGF5OmZsZXg7ZmxleC1kaXJlY3Rpb246Y29sdW1uO2FsaWduLWl0ZW1zOmNlbnRlcjtqdXN0aWZ5LWNvbnRlbnQ6Y2VudGVyO2dhcDozcHg7cGFkZGluZzo4cHggNHB4O2ZvbnQtc2l6ZToxMS41cHg7bGluZS1oZWlnaHQ6MS4yO3doaXRlLXNwYWNlOm5vcm1hbDt0ZXh0LWFsaWduOmNlbnRlcjttaW4taGVpZ2h0OjU0cHg7Ym9yZGVyLXJhZGl1czoxMnB4fQogYXNpZGUgLm5hdiAuaWN7Zm9udC1zaXplOjE3cHg7bWFyZ2luOjB9fQoubm93b24sLm5vd29mZntkaXNwbGF5OmJsb2NrO21hcmdpbi10b3A6NHB4O2ZvbnQtc2l6ZToxMnB4O2xpbmUtaGVpZ2h0OjEuNTt3aGl0ZS1zcGFjZTpub3JtYWx9Lm5vd29ue2NvbG9yOnZhcigtLWEpfS5ub3dvZmZ7Y29sb3I6dmFyKC0tdDMpfS53aGVyZXtkaXNwbGF5OmJsb2NrO21hcmdpbi10b3A6MnB4fS52cG5vbntjb2xvcjojMmU5ZDViO2ZvbnQtd2VpZ2h0OjYwMH0KW2RhdGEtbV17ZGlzcGxheTpub25lfQovKiBwaG9uZSAob3duZXIsIDggRGVjIDIwMjY6ICJjb21wYXRpYmxlIHdpdGggdGhlIHBob25lLCB3aXRob3V0IGFueSBpc3N1ZSIpOiBub3RoaW5nIHdpZGVyIHRoYW4gdGhlIHNjcmVlbiAqLwptYWluLC5jYXJkLC5zZWMsLmRyYXdlciwuZGJ7bWluLXdpZHRoOjB9dGQgc21hbGwsLm11dGVkLC5wcm9nIHB7b3ZlcmZsb3ctd3JhcDphbnl3aGVyZX10ZCAuY29kZSwua3YgLmNvZGV7d2hpdGUtc3BhY2U6bm9ybWFsO3dvcmQtYnJlYWs6YnJlYWstYWxsfQoucGljayBidXR0b257ZmxleC13cmFwOndyYXA7dGV4dC1hbGlnbjpsZWZ0fWltZyx2aWRlb3ttYXgtd2lkdGg6MTAwJX10ZXh0YXJlYXttYXgtd2lkdGg6MTAwJX0KLmdzZWx7d2lkdGg6YXV0bzttaW4td2lkdGg6MjIwcHg7bWF4LXdpZHRoOjEwMCU7cGFkZGluZzo4cHggMTJweDtmb250LXNpemU6MTRweH0KLnRte2ZvbnQtZmFtaWx5OnVpLW1vbm9zcGFjZSxNZW5sbyxtb25vc3BhY2U7ZGlyZWN0aW9uOmx0cjtkaXNwbGF5OmlubGluZS1ibG9jaztjb2xvcjp2YXIoLS10Mik7Zm9udC1zaXplOjEycHh9Ci5wcm9ne3BhZGRpbmc6MTJweCAxNHB4O2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7Ym9yZGVyLXJhZGl1czoxMnB4O2JhY2tncm91bmQ6dmFyKC0tYmcpO21hcmdpbi10b3A6OHB4fS5wcm9nIGJ7ZGlzcGxheTpibG9jazttYXJnaW46MnB4IDB9Ci5wcm9nIHB7bWFyZ2luOjZweCAwIDA7Y29sb3I6dmFyKC0tdDIpO2ZvbnQtc2l6ZToxMy41cHg7bGluZS1oZWlnaHQ6MS43O3doaXRlLXNwYWNlOnByZS13cmFwfQoucGlja3ttYXgtaGVpZ2h0OjMyMHB4O292ZXJmbG93OmF1dG87bWFyZ2luLXRvcDo4cHg7Ym9yZGVyOjFweCBzb2xpZCB2YXIoLS1saW5lKTtib3JkZXItcmFkaXVzOjEycHh9Ci5waWNrIGJ1dHRvbntkaXNwbGF5OmZsZXg7anVzdGlmeS1jb250ZW50OnNwYWNlLWJldHdlZW47Z2FwOjEwcHg7d2lkdGg6MTAwJTtwYWRkaW5nOjEwcHggMTJweDtiYWNrZ3JvdW5kOm5vbmU7Ym9yZGVyOjA7Ym9yZGVyLWJvdHRvbToxcHggc29saWQgdmFyKC0tbGluZSk7Y29sb3I6dmFyKC0tdCk7Y3Vyc29yOnBvaW50ZXI7dGV4dC1hbGlnbjpsZWZ0O2ZvbnQtc2l6ZToxMy41cHh9Ci5waWNrIGJ1dHRvbjpob3ZlciwucGljayBidXR0b24ub257YmFja2dyb3VuZDpyZ2JhKDAsMjE0LDE0MywuMTIpfS5waWNrIC5jb2Rle2ZvbnQtc2l6ZToxMi41cHg7bGV0dGVyLXNwYWNpbmc6LjNweDt3aGl0ZS1zcGFjZTpub3JtYWw7d29yZC1icmVhazpicmVhay1hbGx9Ci5rdntkaXNwbGF5OmdyaWQ7Z3JpZC10ZW1wbGF0ZS1jb2x1bW5zOmF1dG8gMWZyO2dhcDo2cHggMTRweDtmb250LXNpemU6MTMuNXB4O21hcmdpbi10b3A6NnB4fS5rdiBzcGFuOm50aC1jaGlsZChvZGQpe2NvbG9yOnZhcigtLXQyKX0KdHIuZ3JwIHRke2JhY2tncm91bmQ6dmFyKC0tY2FyZDIscmdiYSgyNTUsMjU1LDI1NSwuMDUpKTtmb250LXdlaWdodDo3MDA7cGFkZGluZzoxMHB4IDE0cHg7Ym9yZGVyLXRvcDoxcHggc29saWQgcmdiYSgyNTUsMjU1LDI1NSwuMDgpfS5lY2hne21hcmdpbi10b3A6NnB4O3BhZGRpbmc6NXB4IDEwcHg7Zm9udC1zaXplOjEycHh9CiNlcGctY2ggdHJbZGF0YS1zaWRde2N1cnNvcjpwb2ludGVyfQojZXBnLWNoIHRyW2RhdGEtc2lkXTphY3RpdmV7YmFja2dyb3VuZDpyZ2JhKDI1NSwyNTUsMjU1LC4wNil9Cjwvc3R5bGU+PC9oZWFkPjxib2R5PgoKPGRpdiBpZD0ibG9naW4iIGNsYXNzPSJjYXJkIGxvZ2luIGhpZGUiPgogIDxkaXYgY2xhc3M9ImJyYW5kIiBzdHlsZT0icGFkZGluZzowIDAgMTBweCI+U0FVREk8Yj4uVFY8L2I+PC9kaXY+CiAgPGgyIGlkPSJsdCI+2K/YrtmI2YQg2YTZiNit2Kkg2KfZhNil2K/Yp9ix2Kk8L2gyPjxwIGlkPSJsaCIgY2xhc3M9Im11dGVkIj48L3A+CiAgPGxhYmVsPtmD2YTZhdipINin2YTYs9ixPC9sYWJlbD48aW5wdXQgaWQ9InB3IiB0eXBlPSJwYXNzd29yZCIgYXV0b2NvbXBsZXRlPSJjdXJyZW50LXBhc3N3b3JkIj4KICA8ZGl2IHN0eWxlPSJtYXJnaW4tdG9wOjE2cHgiPjxidXR0b24gaWQ9ImdvIiBjbGFzcz0iYnRuIiBzdHlsZT0id2lkdGg6MTAwJTtqdXN0aWZ5LWNvbnRlbnQ6Y2VudGVyIj7Yr9iu2YjZhDwvYnV0dG9uPjwvZGl2PjxkaXYgaWQ9ImxtIiBjbGFzcz0ibXNnIGJhZCI+PC9kaXY+CjwvZGl2PgoKPGRpdiBpZD0iYXBwIiBjbGFzcz0ic2hlbGwgaGlkZSI+CiAgPGFzaWRlPgogICAgPGRpdiBjbGFzcz0iYnJhbmQiPlNBVURJPGI+LlRWPC9iPjwvZGl2PgogICAgPGJ1dHRvbiBjbGFzcz0ibmF2IG9uIiBkYXRhLXY9ImRhc2giPjxzcGFuIGNsYXNzPSJpYyI+4penPC9zcGFuPiDZhNmI2K3YqSDYp9mE2KrYrdmD2YU8L2J1dHRvbj4KICAgIDxidXR0b24gY2xhc3M9Im5hdiIgZGF0YS12PSJkZXZzIj48c3BhbiBjbGFzcz0iaWMiPuKWpDwvc3Bhbj4g2KfZhNij2KzZh9iy2Kk8L2J1dHRvbj4KICAgIDxidXR0b24gY2xhc3M9Im5hdiIgZGF0YS12PSJlcGciPjxzcGFuIGNsYXNzPSJpYyI+8J+ToTwvc3Bhbj4g2KfZhNiv2YTZitmEIChFUEcpPC9idXR0b24+CiAgICA8YnV0dG9uIGNsYXNzPSJuYXYiIGRhdGEtdj0icHJvbW8iPjxzcGFuIGNsYXNzPSJpYyI+8J+Onzwvc3Bhbj4gUHJvbW8gY29kZXM8L2J1dHRvbj4KICAgIDxidXR0b24gY2xhc3M9Im5hdiIgZGF0YS12PSJwYXkiPjxzcGFuIGNsYXNzPSJpYyI+8J+Sszwvc3Bhbj4g2KfZhNiv2YHYuTwvYnV0dG9uPgogICAgPGJ1dHRvbiBjbGFzcz0ibmF2IiBkYXRhLXY9ImhlbHAiPjxzcGFuIGNsYXNzPSJpYyI+Pzwvc3Bhbj4g2LfYsdmK2YLYqSDYp9mE2KfYs9iq2K7Yr9in2YU8L2J1dHRvbj4KICAgIDxkaXYgY2xhc3M9InNwYWNlciI+PC9kaXY+CiAgICA8YnV0dG9uIGNsYXNzPSJuYXYiIGlkPSJvdXQiPjxzcGFuIGNsYXNzPSJpYyI+4o6LPC9zcGFuPiDYrtix2YjYrDwvYnV0dG9uPgogIDwvYXNpZGU+CiAgPG1haW4+CiAgICA8ZGl2IGNsYXNzPSJ0b3AiPgogICAgICA8ZGl2PjxoMSBpZD0idnQiPtmE2YjYrdipINin2YTYqtit2YPZhTwvaDE+PHAgY2xhc3M9InN1YiIgaWQ9InZzIj7Zhti42LHYqSDYs9ix2YrYudipINi52YTZiSDZg9mEINin2YTYo9is2YfYstipPC9wPjwvZGl2PgogICAgICA8ZGl2IGNsYXNzPSJ0b29scyI+PGEgY2xhc3M9ImJ0biBzbSBoaWRlIiBpZD0iYXBwbmV3IiBocmVmPSIvYWRtaW4tYXBwIj7irIcg2YbYs9iu2Kkg2KzYr9mK2K/YqSDZhdmGINin2YTYqti32KjZitmCPC9hPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgaWQ9InJlZnJlc2giPuKfsyDYqtit2K/ZitirPC9idXR0b24+PGJ1dHRvbiBjbGFzcz0iYnRuIiBpZD0iYWRkIj7vvIsg2KzZh9in2LIg2KzYr9mK2K88L2J1dHRvbj48L2Rpdj4KICAgIDwvZGl2PgoKICAgIDxzZWN0aW9uIGlkPSJ2LWRhc2giPgogICAgICA8ZGl2IGNsYXNzPSJzdGF0cyIgaWQ9InN0YXRzIj48L2Rpdj4KICAgICAgPGRpdiBjbGFzcz0iY2FyZCI+CiAgICAgICAgPGRpdiBjbGFzcz0iY2FyZC1oIj48aDI+2YrYrdiq2KfYrCDYp9mG2KrYqNin2YfZgzwvaDI+PHNwYW4gY2xhc3M9Im11dGVkIiBpZD0iYXR0bi1uIj48L3NwYW4+PC9kaXY+CiAgICAgICAgPGRpdiBjbGFzcz0id3JhcCI+PHRhYmxlPjx0Ym9keSBpZD0iYXR0biI+PC90Ym9keT48L3RhYmxlPjwvZGl2PgogICAgICA8L2Rpdj4KICAgICAgPGRpdiBjbGFzcz0iY2FyZCI+CiAgICAgICAgPGRpdiBjbGFzcz0iY2FyZC1oIj48aDI+2LXYrdipINin2YTYqti32KjZitmCPC9oMj48c3BhbiBjbGFzcz0ibXV0ZWQiIGlkPSJobC1uIj48L3NwYW4+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBpZD0iaGwtY2xyIj7Zhdiz2K08L2J1dHRvbj48L2Rpdj4KICAgICAgICA8cCBjbGFzcz0ibXV0ZWQiPtmD2YQg2YXYsdipINin2YTYqti32KjZitmCINio2YrYqtiz2YPZkdixINio2K7Yt9ijINij2Ygg2KfZhNi02KfYtNipINio2KrYudmE2YIg2LnZhNmJINij2Yog2KzZh9in2LLYjCDYqNmK2YjYtdmEINmH2YjZhiDZhNit2KfZhNmHINi02Ygg2LXYp9ixLjwvcD4KICAgICAgICA8ZGl2IGNsYXNzPSJ3cmFwIj48dGFibGU+PHRib2R5IGlkPSJobCI+PC90Ym9keT48L3RhYmxlPjwvZGl2PgogICAgICA8L2Rpdj4KICAgIDwvc2VjdGlvbj4KCiAgICA8c2VjdGlvbiBpZD0idi1kZXZzIiBjbGFzcz0iaGlkZSI+CiAgICAgIDxkaXYgY2xhc3M9ImNhcmQiPgogICAgICAgIDxkaXYgY2xhc3M9ImNhcmQtaCI+CiAgICAgICAgICA8ZGl2IGNsYXNzPSJ0b29scyIgaWQ9ImNoaXBzIj48L2Rpdj4KICAgICAgICAgIDxpbnB1dCBjbGFzcz0ic2VhcmNoIiBpZD0icSIgcGxhY2Vob2xkZXI9Itio2K3Yqzog2YPZiNiv2Iwg2KfYs9mF2IwgcGxheWxpc3TigKYiPgogICAgICAgICAgPGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIGhpZGUiIGlkPSJsYWxsIj7wn5SSINix2YjYp9io2Lcg2K7Yp9i12Kkg2YTZhNmD2YQ8L2J1dHRvbj4KICAgICAgICA8L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJ3cmFwIj48dGFibGU+CiAgICAgICAgICA8dGhlYWQ+PHRyPjx0aD7Yp9mE2YPZiNivPC90aD48dGg+2KfZhNiy2KjZiNmGPC90aD48dGg+UGxheWxpc3RzPC90aD48dGg+2KfZhNit2KfZhNipPC90aD48dGggY2xhc3M9ImhpZGUtbSI+2KLYrtixINi42YfZiNixPC90aD48dGggY2xhc3M9ImhpZGUtbSI+2YrZhtiq2YfZijwvdGg+PC90cj48L3RoZWFkPgogICAgICAgICAgPHRib2R5IGlkPSJ0YiI+PC90Ym9keT48L3RhYmxlPjwvZGl2PgogICAgICA8L2Rpdj4KICAgIDwvc2VjdGlvbj4KCiAgICA8c2VjdGlvbiBpZD0idi1lcGciIGNsYXNzPSJoaWRlIj4KICAgICAgPGRpdiBjbGFzcz0ic3RhdHMiIGlkPSJlcGctc3RhdHMiPjwvZGl2PgogICAgICA8ZGl2IGNsYXNzPSJjYXJkIj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkLWgiPjxoMj7Zhdi12KfYr9ixINin2YTYr9mE2YrZhDwvaDI+PHNwYW4gY2xhc3M9Im11dGVkIiBpZD0iZXBnLXQiPjwvc3Bhbj4KICAgICAgICAgIDxkaXYgY2xhc3M9InRvb2xzIj48YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGRhdGEtcnVuPSJhbGwiPuKfsyDYqNmG2KfYoSDZg9mEINin2YTYo9iv2YTYqSDYp9mE2KLZhjwvYnV0dG9uPgogICAgICAgICAgPGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBkYXRhLXJ1bj0iY2hhbm5lbHMiPuKfsyDYqtit2K/ZitirINin2YTZgtmG2YjYp9iqPC9idXR0b24+CiAgICAgICAgICA8YnV0dG9uIGNsYXNzPSJidG4gc20iIGlkPSJlcGctY2hlY2siPuKfsyDYp9mB2K3YtSDZh9iz2Yc8L2J1dHRvbj48L2Rpdj48L2Rpdj4KICAgICAgICA8cCBjbGFzcz0ibXV0ZWQiIHN0eWxlPSJwYWRkaW5nOjAgMThweCI+2YPZhCDZhti1INiz2KfYudipINio2YrZhtmB2K3YtSDZhNit2KfZhNmHOiDZg9mEINmF2YTZgSDYr9mE2YrZhNiMINmE2YjZitmGINmI2KfYtdmE2Iwg2YjYotiu2LEg2YXYsdipINiq2K3Yr9mR2KsuINin2YTYo9it2YXYsSDZiNin2YLZgdiMINin2YTYo9i12YHYsSDZgtix2ZHYqCDZitiu2YTYtSDYo9mIINmF2Kcg2YHZitmHINio2LHYp9mF2Kwg2K3ZgtmK2YLZitipLiA8Yj7Yp9mB2K3YtSDZh9iz2Yc8L2I+INio2YrZgdit2LUg2K7ZhNin2YQg2K/ZgtmK2YLYqSDYo9mIINir2YbYqtmK2YYuIDxiPtio2YbYp9ihINmD2YQg2KfZhNij2K/ZhNipPC9iPiDYqNmK2KzZitioINmD2YQg2KfZhNij2K/ZhNipINmF2YYg2YXYtdin2K/YsdmH2Kcg2YXZhiDYrNiv2YrYryAoMTDigJMyMCDYr9mC2YrZgtipKdiMINmIPGI+2KrYrdiv2YrYqyDYp9mE2YLZhtmI2KfYqjwvYj4g2KjZitmI2LLZkdi5INin2YTYo9iv2YTYqSDYudmE2Ykg2YLZhtmI2KfYqiDZg9mEINin2YTZgCBwbGF5bGlzdHMgKDXigJMxMCDYr9mC2KfYptmCKS4g2YPZhCDYpdi02Yog2YXZhiDZh9mI2YbYjCDZiNit2KfZhNipINmD2YQg2YjYp9it2K8g2KrYrdiqLjwvcD4KICAgICAgICA8ZGl2IGNsYXNzPSJ3cmFwIj48dGFibGU+PHRoZWFkPjx0cj48dGg+2KfZhNi02LrZhNipPC90aD48dGg+2KfZhNit2KfZhNipPC90aD48dGggY2xhc3M9ImhpZGUtbSI+2KjZhNmR2LQ8L3RoPjx0aCBjbGFzcz0iaGlkZS1tIj7Yo9iu2K88L3RoPjwvdHI+PC90aGVhZD48dGJvZHkgaWQ9ImVwZy1ydW5zIj48L3Rib2R5PjwvdGFibGU+PC9kaXY+CiAgICAgICAgPGRpdiBjbGFzcz0id3JhcCI+PHRhYmxlPjx0aGVhZD48dHI+PHRoPtin2YTYr9mE2YrZhDwvdGg+PHRoPtin2YTYrdin2YTYqTwvdGg+PHRoPtmE2YjZitmGINmI2KfYtdmEPC90aD48dGggY2xhc3M9ImhpZGUtbSI+2KjYsdin2YXYrDwvdGg+PHRoIGNsYXNzPSJoaWRlLW0iPtii2K7YsSDYqtit2K/ZitirPC90aD48L3RyPjwvdGhlYWQ+PHRib2R5IGlkPSJlcGctc3JjIj48L3Rib2R5PjwvdGFibGU+PC9kaXY+CiAgICAgIDwvZGl2PgogICAgICA8ZGl2IGNsYXNzPSJjYXJkIj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkLWgiPjxoMj7YtNmIINio2YrZiNi12YQg2YTZhNiq2LfYqNmK2YI8L2gyPjwvZGl2PgogICAgICAgIDxkaXYgY2xhc3M9IndyYXAiPjx0YWJsZT48dGhlYWQ+PHRyPjx0aD7ZhtmI2Lkg2KfZhNmF2LXYr9ixPC90aD48dGg+2YLZhtmI2KfYqiDZgdmK2YfYpyDYqNix2KfZhdisPC90aD48dGg+2YTZiNmK2YYg2YjYp9i12YQ8L3RoPjwvdHI+PC90aGVhZD48dGJvZHkgaWQ9ImVwZy1raW5kcyI+PC90Ym9keT48L3RhYmxlPjwvZGl2PgogICAgICA8L2Rpdj4KICAgICAgPGRpdiBjbGFzcz0iY2FyZCI+CiAgICAgICAgPGRpdiBjbGFzcz0iY2FyZC1oIj48ZGl2IGNsYXNzPSJ0b29scyIgaWQ9ImVwZy1wbHMiPjwvZGl2PgogICAgICAgICAgPGlucHV0IGNsYXNzPSJzZWFyY2giIGlkPSJlcGctcSIgcGxhY2Vob2xkZXI9Itin2KjYrdirINi52YYg2YLZhtin2KnYjCDZhdis2YXZiNi52Kkg2KPZiCDYr9mE2YrZhOKApiI+PC9kaXY+CiAgICAgICAgPGRpdiBjbGFzcz0idG9vbHMiIHN0eWxlPSJwYWRkaW5nOjEwcHggMThweCIgaWQ9ImVwZy1mIj48L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJ0b29scyIgc3R5bGU9InBhZGRpbmc6MCAxOHB4IDEwcHgiPjxzZWxlY3QgaWQ9ImVwZy1nIiBjbGFzcz0iZ3NlbCI+PG9wdGlvbiB2YWx1ZT0iIj7Zg9mEINin2YTZhdis2YXZiNi52KfYqjwvb3B0aW9uPjwvc2VsZWN0PjwvZGl2PgogICAgICAgIDxwIGNsYXNzPSJtdXRlZCIgc3R5bGU9InBhZGRpbmc6MCAxOHB4IDhweDtmb250LXNpemU6MTIuNXB4Ij7Yp9i22LrYtyA8Yj7inI/vuI8g2LrZitmR2LEg2KfZhNiv2YTZitmEPC9iPiDYo9mIINi52YTZiSDYo9mKINmC2YbYp9ipOiDYqNiq2LTZiNmBINin2YTYqNix2YbYp9mF2Kwg2YPYp9mF2YQg2YXYuSDYp9mE2YjZgtiqINmI2KfZhNmI2LXZgdiMINmI2YXZhiDZiNmK2YYg2KzYp9mKINiv2YTZitmE2YfYp9iMINmI2KjYqtmC2K/YsSDYqti62YrZkdixINiv2YTZitmE2YfYpyDZhdmGINmH2YjZhiDigJQg2KjZitiq2LfYqNmR2YIg2LnZhNmJIEdpdEh1YiDZhNit2KfZhNmHINiu2YTYp9mEINiv2YLYp9im2YIuPC9wPgogICAgICAgIDxkaXYgY2xhc3M9IndyYXAiPjx0YWJsZT48dGhlYWQ+PHRyPjx0aD7Yp9mE2YLZhtin2Kk8L3RoPjx0aCBjbGFzcz0iaGlkZS1tIj7Yp9mE2YXYrNmF2YjYudipPC90aD48dGg+2KfZhNiv2YTZitmEPC90aD48dGg+2YfYs9mHIC8g2KjYudiv2YfYpzwvdGg+PC90cj48L3RoZWFkPjx0Ym9keSBpZD0iZXBnLWNoIj48L3Rib2R5PjwvdGFibGU+PC9kaXY+CiAgICAgICAgPHAgY2xhc3M9Im11dGVkIiBzdHlsZT0icGFkZGluZzo4cHggMThweCIgaWQ9ImVwZy1tb3JlIj48L3A+CiAgICAgIDwvZGl2PgogICAgPC9zZWN0aW9uPgoKICAgIDxzZWN0aW9uIGlkPSJ2LXByb21vIiBjbGFzcz0iaGlkZSI+CiAgICAgIDxkaXYgY2xhc3M9ImNhcmQiPgogICAgICAgIDxkaXYgY2xhc3M9ImNhcmQtaCI+PGgyPtmD2YjYryDYrNiv2YrYrzwvaDI+PHNwYW4gY2xhc3M9Im11dGVkIiBpZD0icHJvbW8tbiI+PC9zcGFuPjwvZGl2PgogICAgICAgIDxkaXYgc3R5bGU9InBhZGRpbmc6MTRweCAxOHB4O2Rpc3BsYXk6ZmxleDtnYXA6MTBweDtmbGV4LXdyYXA6d3JhcDthbGlnbi1pdGVtczplbmQiPgogICAgICAgICAgPGRpdj48bGFiZWw+2YTZhdmK2YbYnyAo2YXZhNin2K3YuNipINil2YTZgyk8L2xhYmVsPjxpbnB1dCBpZD0icG5vdGUiIHBsYWNlaG9sZGVyPSLZhdir2YTYp9mLOiDYo9io2Ygg2KPYrdmF2K8iPjwvZGl2PgogICAgICAgICAgPGRpdj48bGFiZWw+2KfZhNi52K/YrzwvbGFiZWw+PHNlbGVjdCBpZD0icGNvdW50Ij48b3B0aW9uPjE8L29wdGlvbj48b3B0aW9uPjM8L29wdGlvbj48b3B0aW9uPjU8L29wdGlvbj48b3B0aW9uPjEwPC9vcHRpb24+PC9zZWxlY3Q+PC9kaXY+CiAgICAgICAgICA8YnV0dG9uIGNsYXNzPSJidG4iIGlkPSJwZ2VuIj7vvIsg2KPYtdiv2LE8L2J1dHRvbj4KICAgICAgICA8L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJ3cmFwIj48dGFibGU+CiAgICAgICAgICA8dGhlYWQ+PHRyPjx0aD7Yp9mE2YPZiNivPC90aD48dGg+2YTZhdmK2YY8L3RoPjx0aD7Yp9mE2K3Yp9mE2Kk8L3RoPjx0aD48L3RoPjwvdHI+PC90aGVhZD4KICAgICAgICAgIDx0Ym9keSBpZD0icHRiIj48L3Rib2R5PjwvdGFibGU+PC9kaXY+CiAgICAgIDwvZGl2PgogICAgPC9zZWN0aW9uPgoKICAgIDxzZWN0aW9uIGlkPSJ2LXBheSIgY2xhc3M9ImhpZGUiPgogICAgICA8ZGl2IGNsYXNzPSJjYXJkIj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkLWgiPjxoMj7Yp9mE2K/Zgdi5INiv2KfYrtmEINin2YTYqti32KjZitmCPC9oMj48c3BhbiBjbGFzcz0ibXV0ZWQiIGlkPSJwYXktc3QiPjwvc3Bhbj48L2Rpdj4KICAgICAgICA8ZGl2IHN0eWxlPSJwYWRkaW5nOjE0cHggMThweDttYXgtd2lkdGg6NjQwcHgiPgogICAgICAgICAgPHAgY2xhc3M9Im11dGVkIiBzdHlsZT0iZm9udC1zaXplOjEzLjVweDtsaW5lLWhlaWdodDoxLjgiPtin2YTZhNmKINmF2Kcg2LnZhtiv2YcgUHJvbW8gY29kZSDYqNmK2LTZiNmBINi52YTZiSDYtNin2LTYqSDYp9mE2KrZgdi52YrZhCDYstixIMKrQnV5IGFjY2Vzc8K7INmF2LkgUVIuINio2YrZgdiq2K0g2YXZhiDYqtmE2YHZiNmG2Ycg2LXZgdit2Kkg2YHZitmH2Kcg2YPZiNivINis2YfYp9iy2Ycg2YjYp9mE2LPYudixINmI2LLYsSA8Yj5QYXkgd2l0aCBWZW5tbzwvYj7YjCDZiNin2YTZhdio2YTYuiDZiNin2YTZhdmE2KfYrdi42KkgKNmD2YjYryDYp9mE2KzZh9in2LIpINmF2LnYqNmR2YrZitmGINmE2K3Yp9mE2YfZhS4g2YTZhdinINiq2YjYtdmE2YMg2KfZhNiv2YHYudipINi52YTZiSBWZW5tb9iMINin2YTZhdmE2KfYrdi42Kkg2YHZitmH2Kcg2YPZiNivINin2YTYrNmH2KfYsjog2YHYudmR2YTZhyDZhdmGIMKr2KfZhNij2KzZh9iy2KnCuyDYstmKINin2YTYudin2K/YqS48L3A+CiAgICAgICAgICA8bGFiZWw+2KfZhNiz2LnYsSDYp9mE2YTZiiDYqNmK2LjZh9ixINmE2YTYstio2YjZhiAo2LHZgtmFINio2KfZhNiv2YjZhNin2LEpPC9sYWJlbD48aW5wdXQgaWQ9InBheS1wcmljZSIgcGxhY2Vob2xkZXI9IjI1MCIgc3R5bGU9ImRpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpsZWZ0Ij4KICAgICAgICAgIDxsYWJlbD7Yp9iz2YUg2KfZhNmF2LPYqtiu2K/ZhSDYudmE2YkgVmVubW8gKNio2K/ZiNmGIEApPC9sYWJlbD48aW5wdXQgaWQ9InBheS1saW5rIiBwbGFjZWhvbGRlcj0iU2FpZi1TYXVkaSIgc3R5bGU9ImRpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpsZWZ0Ij4KICAgICAgICAgIDxkaXYgY2xhc3M9InN3aXRjaCI+PHNwYW4+2KfZhNiv2YHYuSDYtNi62ZHYp9mEPC9zcGFuPjxidXR0b24gY2xhc3M9InRnIiBpZD0icGF5LW9uIiB0eXBlPSJidXR0b24iPjwvYnV0dG9uPjwvZGl2PgogICAgICAgICAgPGRpdiBzdHlsZT0ibWFyZ2luLXRvcDoxMnB4Ij48YnV0dG9uIGNsYXNzPSJidG4iIGlkPSJwYXktc2F2ZSI+2K3Zgdi4PC9idXR0b24+IDxzcGFuIGNsYXNzPSJtdXRlZCIgaWQ9InBheS1tc2ciPjwvc3Bhbj48L2Rpdj4KICAgICAgICA8L2Rpdj4KICAgICAgPC9kaXY+CiAgICA8L3NlY3Rpb24+CgogICAgPHNlY3Rpb24gaWQ9InYtaGVscCIgY2xhc3M9ImhpZGUiPgogICAgICA8ZGl2IGNsYXNzPSJoZWxwIj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkIj48aDI+2LLYqNmI2YYg2KzYr9mK2K88L2gyPjxvbD48bGk+2KfZhNiy2KjZiNmGINmK2YbYstmR2YQgU0FVREkuVFYg2YXZhiBEb3dubG9hZGVyINmI2YrZgdiq2K3Zhy48L2xpPjxsaT7YqNmK2LfZhNi5INi52YTZiSDYtNin2LTYqtmHINmD2YjYryDZhdmGIDgg2KPYsdmC2KfZhS48L2xpPjxsaT7Zh9mI2YY6IO+8iyDYrNmH2KfYsiDYrNiv2YrYryDihpAg2KfZg9iq2Kgg2KfZhNmD2YjYryDZiNin2YTYp9iz2YUg2YjYp9mE2YAgcGxheWxpc3Qg2YjYp9mE2YrZiNiy2LEuPC9saT48bGk+2KfZhNiy2KjZiNmGINmK2YPYqNizIFJlbG9hZCDigJQg2K7ZhNi1LjwvbGk+PC9vbD48L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkIj48aDI+2KPZg9ir2LEg2YXZhiBwbGF5bGlzdDwvaDI+PG9sPjxsaT7Yp9mB2KrYrSDYp9mE2KzZh9in2LIg4oaQINmC2LPZhSDCq1BsYXlsaXN0cyDYpdi22KfZgdmK2KnCuy48L2xpPjxsaT7Yp9iu2KrYp9ixINin2YTZgCBwbGF5bGlzdCDZiNin2YPYqtioINin2YTZitmI2LLYsSDZiNin2YTYqNin2LPZiNmI2LHYryDihpAg2KPYttmBLjwvbGk+PGxpPtin2YTYstio2YjZhiDYqNmK2K7Yqtin2LEg2KjZitmG2YfZhSDZhdmGIMKrUGxheWxpc3Rzwrsg2KjYp9mE2KrYt9io2YrZgi48L2xpPjwvb2w+PC9kaXY+CiAgICAgICAgPGRpdiBjbGFzcz0iY2FyZCI+PGgyPtiq2KzYr9mK2K8g2YjYpdmK2YLYp9mBPC9oMj48b2w+PGxpPtin2YHYqtitINin2YTYrNmH2KfYsiDihpAg2KPYstix2KfYsSArMzAgLyArOTAgLyArMzY1INmK2YjZhS48L2xpPjxsaT7Cq9in2YTYrNmH2KfYsiDYtNi62ZHYp9mEwrsg2KrYt9mB2YrZhyDYqNmK2YjZgtmBINin2YTYrtiv2YXYqSDZgdmI2LHYp9mLINi52YbYryDYp9mE2LLYqNmI2YYuPC9saT48bGk+2KfZhNij2KzZh9iy2Kkg2KfZhNmE2Yog2KjYqtmG2KrZh9mKINiu2YTYp9mEIDcg2KPZitin2YUg2KjYqti32YTYuSDYqNin2YTYo9i12YHYsS48L2xpPjwvb2w+PC9kaXY+CiAgICAgICAgPGRpdiBjbGFzcz0iY2FyZCI+PGgyPtin2YTYo9mF2KfZhjwvaDI+PG9sPjxsaT7Yp9mE2YrZiNiy2LEg2YjYp9mE2KjYp9iz2YjZiNix2K8g2YXYrdmB2YjYuNmK2YYg2YXYtNmB2ZHYsdmK2YYuPC9saT48bGk+2KfZhNio2KfYs9mI2YjYsdivINmF2Kcg2KjZitix2KzYuSDZiti42YfYsSDZh9mI2YYg2KPYqNiv2KfZiyDigJQg2KfYqtix2YPZhyDZgdin2LbZiiDZhNmK2KjZgtmJINin2YTZgtiv2YrZhS48L2xpPjxsaT7Ysdin2KjYtyDYp9mE2KrYt9io2YrZgjogPHNwYW4gY2xhc3M9ImNvZGUiPnNhdWRpMS4xc2FpZnNhdWRpLndvcmtlcnMuZGV2L2Fwazwvc3Bhbj48L2xpPjwvb2w+PC9kaXY+CiAgICAgIDwvZGl2PgogICAgPC9zZWN0aW9uPgogIDwvbWFpbj4KPC9kaXY+Cgo8ZGl2IGNsYXNzPSJzY3JpbSIgaWQ9ImVzY3JpbSI+PC9kaXY+CjxkaXYgY2xhc3M9ImRyYXdlciIgaWQ9ImVkcmF3ZXIiPgogIDxkaXYgY2xhc3M9ImRoIj48ZGl2PjxoMiBpZD0iZXQiPjwvaDI+PGRpdiBjbGFzcz0ibXV0ZWQiIGlkPSJlc3ViIj48L2Rpdj48L2Rpdj48YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGlkPSJleDIiPuKclTwvYnV0dG9uPjwvZGl2PgogIDxkaXYgY2xhc3M9ImRiIiBpZD0iZWJvZHkiPjwvZGl2Pgo8L2Rpdj4KPGRpdiBjbGFzcz0ic2NyaW0iIGlkPSJzY3JpbSI+PC9kaXY+CjxkaXYgY2xhc3M9ImRyYXdlciIgaWQ9ImRyYXdlciI+CiAgPGRpdiBjbGFzcz0iZGgiPjxkaXY+PGgyIGlkPSJkdCI+2KzZh9in2LIg2KzYr9mK2K88L2gyPjxkaXYgY2xhc3M9Im11dGVkIiBpZD0iZHN1YiI+PC9kaXY+PC9kaXY+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBpZD0iZHgiPuKclTwvYnV0dG9uPjwvZGl2PgogIDxkaXYgY2xhc3M9ImRiIj4KICAgIDxkaXYgY2xhc3M9InNlYyI+CiAgICAgIDxoMz7ikaAg2KfZhNis2YfYp9iyINmI2KfZhNiy2KjZiNmGPC9oMz4KICAgICAgPGxhYmVsPtmD2YjYryDYp9mE2KzZh9in2LIgKDgg2KPYsdmC2KfZhSDZhdmGINi02KfYtNipINin2YTYstio2YjZhik8L2xhYmVsPjxpbnB1dCBpZD0iY29kZSIgaW5wdXRtb2RlPSJudW1lcmljIiBtYXhsZW5ndGg9IjkiIHBsYWNlaG9sZGVyPSIxMjM0IDU2NzgiIGNsYXNzPSJjb2RlIiBzdHlsZT0idGV4dC1hbGlnbjpyaWdodCI+CiAgICAgIDxsYWJlbD7Yp9iz2YUg2KfZhNiy2KjZiNmGPC9sYWJlbD48aW5wdXQgaWQ9Im5hbWUiIHBsYWNlaG9sZGVyPSLZhdir2YTYp9mLOiDYo9io2Ygg2KPYrdmF2K8iPiAgICAgICA8bGFiZWw+2KfZhNmF2KzZhdmI2LnYqSAo2KfZhNij2KzZh9iy2Kkg2KjZhtmB2LMg2KfZhNmF2KzZhdmI2LnYqSDYqNiq2KrYstin2YXZhiDZhdmB2LbZhNiq2YfYpyDZiNil2YPZhdin2YQg2KfZhNmF2LTYp9mH2K/YqSk8L2xhYmVsPjxpbnB1dCBpZD0iZ3JwIiBwbGFjZWhvbGRlcj0i2YXYq9mE2KfZizogU2FpZiIgbWF4bGVuZ3RoPSI0MCI+ICAgICAgIDxsYWJlbD7Yp9mE2KfYs9mFINi52YTZiSDYtNin2LTYqSDYp9mE2KrYsdit2YrYqCAoV2VsY29tZSDigKYpPC9sYWJlbD48aW5wdXQgaWQ9InduYW1lIiBwbGFjZWhvbGRlcj0i2YXYq9mE2KfZizogTGFpdGgiIG1heGxlbmd0aD0iMzAiPgogICAgICA8ZGl2IGNsYXNzPSJzd2l0Y2giPjxzcGFuPtin2YTYrNmH2KfYsiDYtNi62ZHYp9mEPC9zcGFuPjxidXR0b24gY2xhc3M9InRnIG9uIiBpZD0iYWN0IiB0eXBlPSJidXR0b24iPjwvYnV0dG9uPjwvZGl2PgogICAgPC9kaXY+CiAgICA8ZGl2IGNsYXNzPSJzZWMiPgogICAgICA8aDM+4pGhINin2YTZgCBQbGF5bGlzdCDYp9mE2KPYs9in2LPZitipPC9oMz4KICAgICAgPGxhYmVsPlBsYXlsaXN0PC9sYWJlbD48c2VsZWN0IGlkPSJwbCI+PC9zZWxlY3Q+CiAgICAgIDxkaXYgY2xhc3M9ImdyaWQyIj4KICAgICAgICA8ZGl2PjxsYWJlbD7Yp9mE2YrZiNiy2LE8L2xhYmVsPjxpbnB1dCBpZD0idSIgYXV0b2NvbXBsZXRlPSJvZmYiPjwvZGl2PgogICAgICAgIDxkaXY+PGxhYmVsPtin2YTYqNin2LPZiNmI2LHYrzwvbGFiZWw+PGlucHV0IGlkPSJwIiB0eXBlPSJwYXNzd29yZCIgYXV0b2NvbXBsZXRlPSJuZXctcGFzc3dvcmQiPjwvZGl2PgogICAgICA8L2Rpdj4KICAgICAgPGRpdiBjbGFzcz0ibXV0ZWQiIGlkPSJsaGludCIgc3R5bGU9ImZvbnQtc2l6ZToxMi41cHg7bWFyZ2luLXRvcDo2cHgiPjwvZGl2PgogICAgPC9kaXY+CiAgICA8ZGl2IGNsYXNzPSJzZWMiPgogICAgICA8aDM+4pGiINin2YTYp9i02KrYsdin2YM8L2gzPgogICAgICA8bGFiZWw+2YrZhtiq2YfZiiDYqNiq2KfYsdmK2K4gKNmB2KfYttmKID0g2KjYr9mI2YYg2KfZhtiq2YfYp9ihKTwvbGFiZWw+PGlucHV0IGlkPSJleCIgdHlwZT0iZGF0ZSI+CiAgICAgIDxkaXYgY2xhc3M9InF1aWNrIj48YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGRhdGEtYWRkPSIzMCI+KzMwINmK2YjZhTwvYnV0dG9uPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgZGF0YS1hZGQ9IjkwIj4rOTAg2YrZiNmFPC9idXR0b24+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBkYXRhLWFkZD0iMTgwIj4rNiDYtNmH2YjYsTwvYnV0dG9uPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgZGF0YS1hZGQ9IjM2NSI+K9iz2YbYqTwvYnV0dG9uPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgZGF0YS1hZGQ9IjAiPtio2K/ZiNmGINin2YbYqtmH2KfYoTwvYnV0dG9uPjwvZGl2PgogICAgPC9kaXY+CiAgICA8ZGl2IGNsYXNzPSJzZWMiIGlkPSJ4c2VjIj4KICAgICAgPGgzPuKRoyBQbGF5bGlzdHMg2KXYttin2YHZitipPC9oMz4KICAgICAgPGRpdiBpZD0ieGxpc3QiPjwvZGl2PgogICAgICA8ZGl2IGNsYXNzPSJncmlkMiIgc3R5bGU9Im1hcmdpbi10b3A6NnB4Ij48ZGl2PjxsYWJlbD5QbGF5bGlzdDwvbGFiZWw+PHNlbGVjdCBpZD0ieHBsIj48L3NlbGVjdD48L2Rpdj48ZGl2PjwvZGl2PgogICAgICAgIDxkaXY+PGxhYmVsPtin2YTZitmI2LLYsTwvbGFiZWw+PGlucHV0IGlkPSJ4dSIgYXV0b2NvbXBsZXRlPSJvZmYiPjwvZGl2PjxkaXY+PGxhYmVsPtin2YTYqNin2LPZiNmI2LHYrzwvbGFiZWw+PGlucHV0IGlkPSJ4cCIgdHlwZT0icGFzc3dvcmQiIGF1dG9jb21wbGV0ZT0ibmV3LXBhc3N3b3JkIj48L2Rpdj48L2Rpdj4KICAgICAgPGRpdiBzdHlsZT0ibWFyZ2luLXRvcDoxMHB4Ij48YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGlkPSJ4YWRkIj7vvIsg2KPYttmBIHBsYXlsaXN0PC9idXR0b24+PC9kaXY+CiAgICA8L2Rpdj4KICAgIDxkaXYgY2xhc3M9InNlYyBoaWRlIiBpZD0ibHNlYyI+CiAgICAgIDxoMz7wn5SSINin2YTYsdin2KjYtyDYp9mE2K7Yp9i1PC9oMz4KICAgICAgPGRpdiBjbGFzcz0ibXV0ZWQiIHN0eWxlPSJmb250LXNpemU6MTIuNXB4O2xpbmUtaGVpZ2h0OjEuNyI+2LHYp9io2Lcg2YTZh9iw2Kcg2KfZhNis2YfYp9iyINmE2K3Yp9mE2Ycg2KjYr9mEINin2YTYsdin2KjYtyDYp9mE2LnYp9mFLiA8Yj7Ysdin2KjYtyDYrNiv2YrYrzwvYj4g2KjZitiz2YPZkdixINin2YTZgtiv2YrZhSDZgdmI2LHYp9mL2Iwg2YjYp9mE2KrYt9io2YrZgiDYudmG2K8g2KfZhNiy2KjZiNmGINio2YrYp9iu2K8g2KfZhNis2K/ZitivINmE2K3Yp9mE2YcgKNij2YjZhCDZhdinINmK2YHYqtitINij2Ygg2YrZg9io2LMgUmVsb2FkKS4g2KfZhNix2KfYqNi3INin2YTYudin2YUg2KjZiti22YQg2LTYutmR2KfZhCDZhNmE2KPYrNmH2LLYqSDYp9mE2KvYp9mG2YrYqS48L2Rpdj4KICAgICAgPGRpdiBpZD0ibHN0YXRlIiBzdHlsZT0ibWFyZ2luLXRvcDo4cHg7Zm9udC1zaXplOjEzcHgiPjwvZGl2PgogICAgICA8ZGl2IHN0eWxlPSJtYXJnaW4tdG9wOjhweDtkaXNwbGF5OmZsZXg7Z2FwOjEwcHg7ZmxleC13cmFwOndyYXAiPjxidXR0b24gY2xhc3M9ImJ0biBzbSIgaWQ9ImxuZXciPtix2KfYqNi3INiu2KfYtSDYrNiv2YrYrzwvYnV0dG9uPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgaWQ9ImxvZmYiPtix2KzZkdi52Ycg2YTZhNix2KfYqNi3INin2YTYudin2YU8L2J1dHRvbj48L2Rpdj4KICAgIDwvZGl2PgogICAgPGRpdiBjbGFzcz0ic2VjIiBpZD0idnNlYyI+CiAgICAgIDxoMz7ikaQgVlBOPC9oMz4KICAgICAgPGRpdiBzdHlsZT0ibWFyZ2luOjZweCAwIDEwcHg7ZGlzcGxheTpmbGV4O2dhcDoxMHB4O2FsaWduLWl0ZW1zOmNlbnRlcjtmbGV4LXdyYXA6d3JhcCI+CiAgICAgICAgPGJ1dHRvbiBjbGFzcz0iYnRuIHNtIiBpZD0idndhcnAiPvCfm6Eg2LTYutmR2YQgV0FSUCAo2YXYrNin2YbZiiDCtyDYqtmE2YLYp9im2YopPC9idXR0b24+CiAgICAgICAgPHNwYW4gY2xhc3M9Im11dGVkIiBzdHlsZT0iZm9udC1zaXplOjEyLjVweCI+2KjZg9io2LPYqTog2KfZhNiq2LfYqNmK2YIg2KjZiti52YXZhCDZhNmH2KfZhNis2YfYp9iyIFZQTiDZhdis2KfZhtmKINmF2YYgQ2xvdWRmbGFyZSDZhNit2KfZhNmHIOKAlCDYqNiv2YjZhiDZhdmE2YHYp9iqPC9zcGFuPgogICAgICA8L2Rpdj4KICAgICAgPGRpdiBjbGFzcz0ibXV0ZWQiIHN0eWxlPSJmb250LXNpemU6MTIuNXB4O21hcmdpbi1ib3R0b206NHB4Ij7Yo9mIINmF2YTZgSBXaXJlR3VhcmQgKFByb3RvbiDYo9mIINi62YrYsdmHKTo8L2Rpdj4KICAgICAgPGRpdiBjbGFzcz0ibXV0ZWQiIHN0eWxlPSJmb250LXNpemU6MTIuNXB4O2xpbmUtaGVpZ2h0OjEuNyI+2YTZg9mEINis2YfYp9iyINit2LPYp9ioIFByb3RvbiDZhdis2KfZhtmKINiu2KfYtSDZgdmK2Yc6IDxiPmFjY291bnQucHJvdG9udnBuLmNvbTwvYj4g4oaQIERvd25sb2FkcyDihpAgPGI+V2lyZUd1YXJkIGNvbmZpZ3VyYXRpb248L2I+IOKGkCBQbGF0Zm9ybTogQW5kcm9pZCDihpAg2LPZitix2YHYsSDZhdis2KfZhtmKIChGcmVlKSDihpAgQ3JlYXRlIOKGkCBEb3dubG9hZC4g2KfZgdiq2K0g2KfZhNmF2YTZgSAo4oCOLmNvbmYpINmI2KfZhNi12YIg2YPZhCDYp9mE2YTZiiDZgdmK2Ycg2YfZiNmGLiDYp9mE2KPYrNmH2LLYqSDYp9mE2YTZiiDZhdinINil2YTZh9inIFZQTiDZh9mI2YYg2YXYpyDYqNmK2LjZh9ix2YTZh9inINiu2YrYp9ixIFZQTiDYo9io2K/Yp9mLLjwvZGl2PgogICAgICA8ZGl2IGlkPSJ2c3RhdGUiIHN0eWxlPSJtYXJnaW4tdG9wOjhweDtmb250LXNpemU6MTNweCI+PC9kaXY+CiAgICAgIDx0ZXh0YXJlYSBpZD0idmNvbmYiIHJvd3M9IjciIHNwZWxsY2hlY2s9ImZhbHNlIiBwbGFjZWhvbGRlcj0iW0ludGVyZmFjZV0mIzEwO1ByaXZhdGVLZXkgPSDigKYmIzEwO0FkZHJlc3MgPSAxMC4yLjAuMi8zMiYjMTA7JiMxMDtbUGVlcl0mIzEwO1B1YmxpY0tleSA9IOKApiYjMTA7RW5kcG9pbnQgPSDigKY6NTE4MjAiIHN0eWxlPSJ3aWR0aDoxMDAlO21hcmdpbi10b3A6OHB4O2RpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpsZWZ0O2ZvbnQtZmFtaWx5Om1vbm9zcGFjZTtmb250LXNpemU6MTJweCI+PC90ZXh0YXJlYT4KICAgICAgPGRpdiBzdHlsZT0ibWFyZ2luLXRvcDo4cHg7ZGlzcGxheTpmbGV4O2dhcDoxMHB4Ij4KICAgICAgICA8YnV0dG9uIGNsYXNzPSJidG4gc20iIGlkPSJ2c2F2ZSI+2K3Zgdi4INin2YTZgCBWUE48L2J1dHRvbj4KICAgICAgICA8YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGlkPSJ2ZGVsIj7YtNmK2YQg2KfZhNmAIFZQTjwvYnV0dG9uPgogICAgICA8L2Rpdj4KICAgIDwvZGl2PgogICAgPGRpdiBjbGFzcz0ic2VjIiBpZD0iY3NlYyI+CiAgICAgIDxoMz7wn4+gINmD2KfZhdmK2LHYp9iqINin2YTYqNmK2KogKExpdmUgSG9tZSk8L2gzPgogICAgICA8ZGl2IGNsYXNzPSJtdXRlZCIgc3R5bGU9ImZvbnQtc2l6ZToxMi41cHg7bGluZS1oZWlnaHQ6MS43Ij7YrNmH2KfYsiDYp9mE2KrYs9is2YrZhCAoTlZSKSDYqtio2LkgRGFodWEuIDxiPtin2YTYo9mB2LbZhCDZiNin2YTYo9ir2KjYqjog2KfZhNi52YbZiNin2YYg2KfZhNmF2KjYp9i02LE8L2I+ICjZhti32KfZgiBERE5TINij2YggSVAg2KfZhNi52KfZhSkg2YXYuSDYqtit2YjZitmEINmF2YbZgdiwIDU1NCDYqNin2YTYsdin2YjYqtixIOKAlCDYqNmK2LTYqti62YQg2KjYtNmD2YTZhtinINin2YTZg9in2YXZhCDYqNiv2YjZhiDYo9mKINiz2YrYsdmB2LEg2YjYs9mK2LcuINil2LDYpyDZhdinINmB2Yog2LnZhtmI2KfZhiDZhdio2KfYtNix2Iwg2KjZitis2LHZkdioINi52YYg2LfYsdmK2YIg2LPYrdin2KjYqSBEYWh1YSDYqNin2YTYsdmC2YUg2KfZhNiq2LPZhNiz2YTZiiAoU04pLiDYp9mE2KPYrNmH2LLYqSDYp9mE2YTZiiDZhdinINil2YTZh9inINmD2KfZhdmK2LHYp9iqINmH2YjZhiDZhdinINio2YrYuNmH2LHZhNmH2Kcg2LLYsSBMaXZlIEhvbWUuINmF2Kcg2YHZiiDYqtiz2KzZitmEOiDYqNirINmF2KjYp9i02LEg2KjYsy48L2Rpdj4KICAgICAgPGRpdiBpZD0iY3N0YXRlIiBzdHlsZT0ibWFyZ2luLXRvcDo4cHg7Zm9udC1zaXplOjEzcHgiPjwvZGl2PgogICAgICA8ZGl2IHN0eWxlPSJkaXNwbGF5OmdyaWQ7Z3JpZC10ZW1wbGF0ZS1jb2x1bW5zOjFmciAxZnI7Z2FwOjhweDttYXJnaW4tdG9wOjhweCI+CiAgICAgICAgPGlucHV0IGlkPSJjaG9zdCIgcGxhY2Vob2xkZXI9Itin2YTYudmG2YjYp9mGINin2YTZhdio2KfYtNixOiBERE5TINij2YggSVAgKNin2YTYo9mB2LbZhCkiIHN0eWxlPSJkaXJlY3Rpb246bHRyO3RleHQtYWxpZ246bGVmdCI+CiAgICAgICAgPGlucHV0IGlkPSJjcnBvcnQiIHR5cGU9Im51bWJlciIgbWluPSIxIiBtYXg9IjY1NTM1IiBwbGFjZWhvbGRlcj0i2YXZhtmB2LAgUlRTUCAoNTU0KSIgc3R5bGU9ImRpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpsZWZ0Ij4KICAgICAgICA8aW5wdXQgaWQ9ImNzbiIgcGxhY2Vob2xkZXI9Itij2Ygg2KfZhNix2YLZhSDYp9mE2KrYs9mE2LPZhNmKIFNOICjYs9it2KfYqNipKSIgc3R5bGU9ImRpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpsZWZ0Ij4KICAgICAgICA8aW5wdXQgaWQ9ImNjaCIgdHlwZT0ibnVtYmVyIiBtaW49IjEiIG1heD0iNjQiIHBsYWNlaG9sZGVyPSLYudiv2K8g2KfZhNmD2KfZhdmK2LHYp9iqIiBzdHlsZT0iZGlyZWN0aW9uOmx0cjt0ZXh0LWFsaWduOmxlZnQiPgogICAgICAgIDxpbnB1dCBpZD0iY3VzZXIiIHBsYWNlaG9sZGVyPSLYp9iz2YUg2KfZhNmF2LPYqtiu2K/ZhSAoYWRtaW4pIiBhdXRvY29tcGxldGU9Im9mZiIgc3R5bGU9ImRpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpsZWZ0Ij4KICAgICAgICA8aW5wdXQgaWQ9ImNwYXNzIiB0eXBlPSJwYXNzd29yZCIgcGxhY2Vob2xkZXI9Itio2KfYs9mI2LHYryDYp9mE2YAgTlZSIiBhdXRvY29tcGxldGU9Im5ldy1wYXNzd29yZCIgc3R5bGU9ImRpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpsZWZ0Ij4KICAgICAgPC9kaXY+CiAgICAgIDxkaXYgc3R5bGU9Im1hcmdpbi10b3A6OHB4O2Rpc3BsYXk6ZmxleDtnYXA6MTBweCI+CiAgICAgICAgPGJ1dHRvbiBjbGFzcz0iYnRuIHNtIiBpZD0iY3NhdmUiPtit2YHYuCDYp9mE2YPYp9mF2YrYsdin2Ko8L2J1dHRvbj4KICAgICAgICA8YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGlkPSJjZGVsIj7YtNmK2YQg2KfZhNmD2KfZhdmK2LHYp9iqPC9idXR0b24+CiAgICAgIDwvZGl2PgogICAgPC9kaXY+CiAgICA8ZGl2IGNsYXNzPSJtc2ciIGlkPSJzbSI+PC9kaXY+CiAgPC9kaXY+CiAgPGRpdiBjbGFzcz0iZGYiPjxidXR0b24gY2xhc3M9ImJ0biIgaWQ9InNhdmUiPtit2YHYuDwvYnV0dG9uPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCIgaWQ9ImNhbmNlbCI+2KXZhNi62KfYoTwvYnV0dG9uPjxzcGFuIGNsYXNzPSJzcGFjZXIiIHN0eWxlPSJmbGV4OjEiPjwvc3Bhbj48YnV0dG9uIGNsYXNzPSJidG4gcmVkIGhpZGUiIGlkPSJkZWwiPtit2LDZgSDYp9mE2KzZh9in2LI8L2J1dHRvbj48L2Rpdj4KPC9kaXY+CjxkaXYgY2xhc3M9InRvYXN0IiBpZD0idG9hc3QiPjwvZGl2PgoKPHNjcmlwdD4KY29uc3QgJCA9IChpZCkgPT4gZG9jdW1lbnQuZ2V0RWxlbWVudEJ5SWQoaWQpOwpjb25zdCBhcGkgPSAocCwgYikgPT4gZmV0Y2goJy9hZG1pbi9hcGkvJyArIHAsIGIgPyB7IG1ldGhvZDogJ1BPU1QnLCBoZWFkZXJzOiB7ICdDb250ZW50LVR5cGUnOiAnYXBwbGljYXRpb24vanNvbicgfSwgYm9keTogSlNPTi5zdHJpbmdpZnkoYiksIGNyZWRlbnRpYWxzOiAnc2FtZS1vcmlnaW4nIH0gOiB7IGNyZWRlbnRpYWxzOiAnc2FtZS1vcmlnaW4nIH0pCiAgLnRoZW4oYXN5bmMgKHIpID0+ICh7IG9rOiByLm9rLCAuLi4oYXdhaXQgci5qc29uKCkuY2F0Y2goKCkgPT4gKHt9KSkpIH0pKTsKY29uc3QgZXNjID0gKHMpID0+IFN0cmluZyhzID8/ICcnKS5yZXBsYWNlKC9bJjw+IiddL2csIChjKSA9PiAoeyAnJic6ICcmYW1wOycsICc8JzogJyZsdDsnLCAnPic6ICcmZ3Q7JywgJyInOiAnJnF1b3Q7JywgIiciOiAnJiMzOTsnIH1bY10pKTsKY29uc3QgREFZID0gODY0MDAwMDA7CmNvbnN0IGFnbyA9ICh0KSA9PiB7IGlmICghdCkgcmV0dXJuICfigJQnOyBjb25zdCBtID0gTWF0aC5yb3VuZCgoRGF0ZS5ub3coKSAtIHQpIC8gNjAwMDApOyByZXR1cm4gbSA8IDEgPyAn2KfZhNii2YYnIDogbSA8IDYwID8gYCR7bX0g2K/ZgtmK2YLYqWAgOiBtIDwgMTQ0MCA/IGAke01hdGgucm91bmQobSAvIDYwKX0g2LPYp9i52KlgIDogYCR7TWF0aC5yb3VuZChtIC8gMTQ0MCl9INmK2YjZhWA7IH07CmNvbnN0IGRheSA9ICh0KSA9PiB0ID8gbmV3IERhdGUodCkudG9JU09TdHJpbmcoKS5zbGljZSgwLCAxMCkgOiAnJzsKY29uc3QgcHJldHR5ID0gKGMpID0+IGMucmVwbGFjZSgvKFxkezR9KShcZHs0fSkvLCAnJDEgJDInKTsKbGV0IGRldnMgPSBbXSwgcGxheWxpc3RzID0gW10sIGZpbHRlciA9ICdhbGwnLCBlZGl0aW5nID0gbnVsbDsKCmZ1bmN0aW9uIHRvYXN0KHQpIHsgY29uc3QgZSA9ICQoJ3RvYXN0Jyk7IGUudGV4dENvbnRlbnQgPSB0OyBlLmNsYXNzTGlzdC5hZGQoJ3Nob3cnKTsgY2xlYXJUaW1lb3V0KGUuX3QpOyBlLl90ID0gc2V0VGltZW91dCgoKSA9PiBlLmNsYXNzTGlzdC5yZW1vdmUoJ3Nob3cnKSwgMjYwMCk7IH0KCmZ1bmN0aW9uIHN0YXRlKGQpIHsKICBjb25zdCBub3cgPSBEYXRlLm5vdygpOwogIGlmICghZC5hY3RpdmUpIHJldHVybiB7IGs6ICdvZmYnLCB0OiAn2YXZiNmC2YjZgScgfTsKICBpZiAoZC5leHBpcmVzICYmIGQuZXhwaXJlcyA8IG5vdykgcmV0dXJuIHsgazogJ2V4cCcsIHQ6ICfZhdmG2KrZh9mKJyB9OwogIGlmICghZC5oYXNfbG9naW4gfHwgIWQucGxheWxpc3QpIHJldHVybiB7IGs6ICd3YWl0JywgdDogJ9io2KfZhtiq2LjYp9ixINin2YTYqtmB2LnZitmEJyB9OwogIGlmIChkLmV4cGlyZXMgJiYgZC5leHBpcmVzIC0gbm93IDwgNyAqIERBWSkgcmV0dXJuIHsgazogJ3Nvb24nLCB0OiBg2YrZhtiq2YfZiiDYrtmE2KfZhCAke01hdGgubWF4KDEsIE1hdGguY2VpbCgoZC5leHBpcmVzIC0gbm93KSAvIERBWSkpfSDZitmI2YVgIH07CiAgcmV0dXJuIHsgazogJ29uJywgdDogJ9i02LrZkdin2YQnIH07Cn0KLy8gY29ubmVjdGVkID0gdGhlIGFwcCdzIG93biBzaWduIGluIHRoZSBsYXN0IDMgbWludXRlcyAoMTcgRGVjIDIwMjY6IG90aGVyIGNhbGxzIG1hZGUgYSBUViB0aGF0IHdhcyBvZmYgbG9vayBvbikKY29uc3QgaXNPbmxpbmUgPSAoZCkgPT4gZC5waW5nX3QgIT0gbnVsbCA/IChkLnBpbmdfdCA+IDAgJiYgRGF0ZS5ub3coKSAtIGQucGluZ190IDwgMyAqIDYwMDAwKSA6IChkLnNlZW4gJiYgRGF0ZS5ub3coKSAtIGQuc2VlbiA8IDMgKiA2MDAwMCk7ICAgLy8gdGhlIGFwcCBzYXlzIGl0IGlzIG9wZW4gZXZlcnkgbWludXRlICg1IERlYyAyMDI2KQovLyB3aGF0IHRoZSBkZXZpY2UgaXMgd2F0Y2hpbmcgbm93ICh0b2xkIGJ5IHRoZSBhcHAgZXZlcnkgMTAwIHMpIG9yIHdhdGNoZWQgbGFzdApjb25zdCBLSU5EID0geyBsaXZlOiAn8J+TuicsIG1vdmllOiAn8J+OrCcsIHNlcmllczogJ/Cfjp4nLCByZWNvcmRpbmc6ICfij7onLCB2aWRlbzogJ+KWticgfTsKY29uc3QgaXNXYXRjaGluZyA9IChkKSA9PiBkLm5vd190ICYmIERhdGUubm93KCkgLSBkLm5vd190IDwgMiAqIDYwMDAwOyAgIC8vIHdoYXQgcGxheXMgaXMgc2FpZCBldmVyeSA0NSBzCi8vIHdoZXJlIHRoZSBkZXZpY2UgaXMgbm93LCBmcm9tIGl0cyBpbnRlcm5ldDogZmxhZyArIGNvdW50cnkgKyBjaXR5LCBhbmQg8J+UkiB3aGVuIGl0IGNvbWVzIHRocm91Z2ggb3VyIFZQTgpjb25zdCBmbGFnID0gKGMpID0+IGMgJiYgYy5sZW5ndGggPT09IDIgPyBTdHJpbmcuZnJvbUNvZGVQb2ludCguLi5bLi4uYy50b1VwcGVyQ2FzZSgpXS5tYXAoKHgpID0+IDEyNzM5NyArIHguY2hhckNvZGVBdCgwKSkpIDogJyc7CmZ1bmN0aW9uIHdoZXJlKGQpIHsKICBpZiAoIWQuY291bnRyeSkgcmV0dXJuICcnOwogIGxldCBuID0gZC5jb3VudHJ5OyB0cnkgeyBuID0gbmV3IEludGwuRGlzcGxheU5hbWVzKFsnYXInXSwgeyB0eXBlOiAncmVnaW9uJyB9KS5vZihkLmNvdW50cnkpIHx8IGQuY291bnRyeTsgfSBjYXRjaCAoZSkge30KICBjb25zdCB2ID0gZC5vbl92cG4gPyAnIDxzcGFuIGNsYXNzPSJ2cG5vbiI+8J+UkiBWUE4g2LTYutmR2KfZhDwvc3Bhbj4nIDogZC5oYXNfdnBuID8gJyA8c3BhbiBjbGFzcz0ibXV0ZWQiPsK3IFZQTiDZhdi32YHZijwvc3Bhbj4nIDogJyc7CiAgcmV0dXJuIGA8c21hbGwgY2xhc3M9IndoZXJlIj7wn5ONICR7ZmxhZyhkLmNvdW50cnkpfSAke2VzYyhuKX0ke2QuY2l0eSA/ICcgwrcgJyArIGVzYyhkLmNpdHkpIDogJyd9JHt2fTwvc21hbGw+YDsKfQpmdW5jdGlvbiB3YXRjaGluZyhkKSB7CiAgaWYgKCFkLm5vd190IHx8ICFkLm5vd190aXRsZSkgcmV0dXJuICcnOwogIGNvbnN0IHdoYXQgPSBgJHtLSU5EW2Qubm93X2tpbmRdIHx8ICfilrYnfSAke2VzYyhkLm5vd190aXRsZSl9JHtkLm5vd19wbGF5bGlzdCA/ICcgPHNwYW4gY2xhc3M9Im11dGVkIj7CtyAnICsgZXNjKGQubm93X3BsYXlsaXN0KSArICc8L3NwYW4+JyA6ICcnfWA7CiAgcmV0dXJuIGlzV2F0Y2hpbmcoZCkgPyBgPHNtYWxsIGNsYXNzPSJub3dvbiI+PHNwYW4gY2xhc3M9Im9ubGluZSI+PC9zcGFuPtmK2LTYp9mH2K8g2KfZhNii2YY6ICR7d2hhdH08L3NtYWxsPmAgOiBgPHNtYWxsIGNsYXNzPSJub3dvZmYiPtii2K7YsSDZhdi02KfZh9iv2KkgKNmC2KjZhCAke2FnbyhkLm5vd190KX0pOiAke3doYXR9PC9zbWFsbD5gOwp9Cgphc3luYyBmdW5jdGlvbiBpbml0KCkgewogIGNvbnN0IHMgPSBhd2FpdCBhcGkoJ3N0YXRlJyk7CiAgcGxheWxpc3RzID0gcy5wbGF5bGlzdHMgfHwgW107CiAgY29uc3Qgb3B0cyA9IHBsYXlsaXN0cy5tYXAoKHApID0+IGA8b3B0aW9uIHZhbHVlPSIke2VzYyhwKX0iPiR7ZXNjKHApfTwvb3B0aW9uPmApLmpvaW4oJycpOwogICQoJ3BsJykuaW5uZXJIVE1MID0gb3B0czsgJCgneHBsJykuaW5uZXJIVE1MID0gb3B0czsKICBpZiAocy5zaWduZWQpIHJldHVybiBzaG93KCk7CiAgJCgnbG9naW4nKS5jbGFzc0xpc3QucmVtb3ZlKCdoaWRlJyk7CiAgaWYgKHMuc2V0dXApIHsgJCgnbHQnKS50ZXh0Q29udGVudCA9ICfYo9mI2YQg2YXYsdipOiDYp9iu2KrYp9ixINmD2YTZhdipINiz2LEg2YTZhNil2K/Yp9ix2KknOyAkKCdsaCcpLnRleHRDb250ZW50ID0gJzgg2KPYrdix2YEg2LnZhNmJINin2YTYo9mC2YQuINmH2KfZiiDYp9mE2YPZhNmF2Kkg2KjYqtiv2K7ZhNmDINi52YTZiSDYp9mE2YXZiNmC2Lkg2YXZhiDYo9mKINis2YfYp9iyLic7ICQoJ3B3JykuYXV0b2NvbXBsZXRlID0gJ25ldy1wYXNzd29yZCc7IH0KICAkKCdwdycpLmZvY3VzKCk7Cn0KJCgnZ28nKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ2xvZ2luJywgeyBwYXNzd29yZDogJCgncHcnKS52YWx1ZSwgc2V0dXA6IG5ldyBVUkxTZWFyY2hQYXJhbXMobG9jYXRpb24uc2VhcmNoKS5nZXQoJ3NldHVwJykgfHwgJycgfSk7CiAgaWYgKHIub2spIHsgJCgncHcnKS52YWx1ZSA9ICcnOyBzaG93KCk7IH0gZWxzZSAkKCdsbScpLnRleHRDb250ZW50ID0gci5lcnJvciB8fCAn2K7Yt9ijJzsKfTsKJCgncHcnKS5vbmtleWRvd24gPSAoZSkgPT4geyBpZiAoZS5rZXkgPT09ICdFbnRlcicpICQoJ2dvJykuY2xpY2soKTsgfTsKJCgnb3V0Jykub25jbGljayA9IGFzeW5jICgpID0+IHsgYXdhaXQgYXBpKCdsb2dvdXQnLCB7fSk7IGxvY2F0aW9uLnJlbG9hZCgpOyB9OwoKZnVuY3Rpb24gc2hvdygpIHsgJCgnbG9naW4nKS5jbGFzc0xpc3QuYWRkKCdoaWRlJyk7ICQoJ2FwcCcpLmNsYXNzTGlzdC5yZW1vdmUoJ2hpZGUnKTsgbG9hZCgpOyB9Cgpjb25zdCBWSUVXUyA9IHsgZGFzaDogWyfZhNmI2K3YqSDYp9mE2KrYrdmD2YUnLCAn2YbYuNix2Kkg2LPYsdmK2LnYqSDYudmE2Ykg2YPZhCDYp9mE2KPYrNmH2LLYqSddLCBkZXZzOiBbJ9in2YTYo9is2YfYstipJywgJ9mD2YQg2KfZhNiy2KjYp9mK2YYg4oCUINin2LbYuti3INi52YTZiSDYo9mKINis2YfYp9iyINmE2KrYudiv2YrZhNmHJ10sIHByb21vOiBbJ1Byb21vIGNvZGVzJywgJ9mD2YQg2YPZiNivINio2YrYtNiq2LrZhCDZhdix2Kkg2YjYrdiv2Kkg2LnZhNmJINis2YfYp9iyINmI2KfYrdivJ10sIHBheTogWyfYp9mE2K/Zgdi5JywgJ9in2YTZhNmKINio2LHYpyDYp9mE2K/Yp9im2LHYqSDYqNmK2K/Zgdi5IOKAlCDZiNin2YTZhNmKINis2YjZkdin2YfYpyDYqNmK2KfYrtivIFByb21vIGNvZGUnXSwgaGVscDogWyfYt9ix2YrZgtipINin2YTYp9iz2KrYrtiv2KfZhScsICfYrti32YjYp9iqINiz2LHZiti52KknXSwgZXBnOiBbJ9in2YTYr9mE2YrZhCAoRVBHKScsICfZg9mEINmF2LXYp9iv2LEg2KfZhNiv2YTZitmEINmI2YPZhCDZgtmG2KfYqTog2LTYutmR2KfZhCDZiNmE2Kcg2YjYp9mC2YHYjCDZiNi02Ygg2LnZhNmK2YfYpyDZh9iz2YcnXSB9OwpsZXQgY3VyVmlldyA9ICdkYXNoJzsKZnVuY3Rpb24gdmlldyh2KSB7CiAgY3VyVmlldyA9IHY7CiAgZG9jdW1lbnQucXVlcnlTZWxlY3RvckFsbCgnLm5hdltkYXRhLXZdJykuZm9yRWFjaCgobikgPT4gbi5jbGFzc0xpc3QudG9nZ2xlKCdvbicsIG4uZGF0YXNldC52ID09PSB2KSk7CiAgY29uc3Qgb24gPSBkb2N1bWVudC5xdWVyeVNlbGVjdG9yKCcubmF2Lm9uJyk7IGlmIChvbiAmJiBvbi5zY3JvbGxJbnRvVmlldyAmJiBpbm5lcldpZHRoIDw9IDgyMCkgb24uc2Nyb2xsSW50b1ZpZXcoeyBpbmxpbmU6ICdjZW50ZXInLCBibG9jazogJ25lYXJlc3QnIH0pOwogIE9iamVjdC5rZXlzKFZJRVdTKS5mb3JFYWNoKChrKSA9PiAkKCd2LScgKyBrKS5jbGFzc0xpc3QudG9nZ2xlKCdoaWRlJywgayAhPT0gdikpOwogICQoJ3Z0JykudGV4dENvbnRlbnQgPSBWSUVXU1t2XVswXTsgJCgndnMnKS50ZXh0Q29udGVudCA9IFZJRVdTW3ZdWzFdOwogIGlmICh2ID09PSAncHJvbW8nKSBsb2FkUHJvbW9zKCk7CiAgaWYgKHYgPT09ICdwYXknKSBsb2FkUGF5KCk7CiAgaWYgKHYgPT09ICdlcGcnKSBsb2FkRXBnKCk7Cn0KLy8gLS0tLS0tLS0tLSB0aGUgZ3VpZGUgbW9uaXRvciAob3duZXIsIDggRGVjIDIwMjYpOiByZWFkIGZyb20gdGhlIGVwZy1zdGF0dXMgYnJhbmNoLCBtYWRlIGV2ZXJ5IDMwIG1pbnV0ZXMgLS0tLS0tLS0tLQpjb25zdCBFUEdfUkFXID0gJ2h0dHBzOi8vcmF3LmdpdGh1YnVzZXJjb250ZW50LmNvbS9TYXVkaTIzNzIzL1VuaWZpZWQtTUVOQS1FUEcvZXBnLXN0YXR1cy8nOwpjb25zdCBTVCA9IHsgb2s6IFsn2LTYutmR2KfZhCcsICdzLW9uJ10sIHdhcm46IFsn2KfZhtiq2KjZhycsICdzLXNvb24nXSwgZG93bjogWyfZiNin2YLZgScsICdzLWV4cCddIH07CmNvbnN0IENIX1NUID0geyBvazogWyfinJMnLCAncy1vbiddLCBub25lOiBbJ9mF2Kcg2KXZhNmH2Kcg2K/ZhNmK2YQnLCAncy1leHAnXSwgbWlzc2luZzogWyfYp9mE2K/ZhNmK2YQg2YXYtCDZiNin2LXZhCcsICdzLWV4cCddLCBlbXB0eTogWyfYp9mE2K/ZhNmK2YQg2YHYp9i22YonLCAncy1zb29uJ10gfTsKY29uc3QgSE9XID0geyB3ZWI6ICfYpdmG2Kog2KfYrtiq2LHYqtmHINmF2YYg2YfZiNmGJywgcnVsZTogJ9mC2KfYudiv2Kkg2KvYp9io2KrYqSDYqNin2YTZg9mI2K8nLCBtYXA6ICfZhdi32KfYqNmC2Kkg2KfZhNin2LPZhSAoY2hhbm5lbF9tYXApJywgYXV0bzogJ9mF2LfYp9io2YLYqSDYqtmE2YLYp9im2YrYqSDYqNin2YTYp9iz2YUg2YjYp9mE2K/ZiNmE2KknLCAnJzogJ+KAlCcgfTsKY29uc3QgaHJzID0gKGgpID0+IGggPT0gbnVsbCA/ICfigJQnIDogaCA8IDQ4ID8gYCR7TWF0aC5yb3VuZChoKX0g2LPYp9i52KlgIDogYCR7KGggLyAyNCkudG9GaXhlZCgxKX0g2YrZiNmFYDsKY29uc3QgaG0gPSAodCkgPT4gdCA/IG5ldyBEYXRlKHQgKiAxMDAwKS50b0xvY2FsZVRpbWVTdHJpbmcoJ2VuLUdCJywgeyBob3VyOiAnMi1kaWdpdCcsIG1pbnV0ZTogJzItZGlnaXQnIH0pIDogJyc7CmNvbnN0IHNwYW4gPSAoYSwgYikgPT4gYSA/IGA8c3BhbiBjbGFzcz0idG0iPiR7aG0oYSl94oCTJHtobShiKX08L3NwYW4+YCA6ICcnOwovLyBjb2x1bW5zIG9mIGEgcm93ICh0b29scy9lcGdfbW9uaXRvci5weSk6IDAgaWQgMSBuYW1lIDIgZ3JvdXAgMyBndWlkZSA0IHN0YXRlIDUgbm93IDYgbmV4dCA3IGRlc2MgOCBhaGVhZF9oIDkgZmlyc3Rfc2VlbgovLyAxMCBraW5kIDExIGtpbmRfdXBkYXRlZCAxMiBob3cgMTMgbm93X3N0YXJ0IDE0IG5vd19zdG9wIDE1IG5leHRfc3RhcnQgMTYgbmV4dF9zdG9wIDE3IG5leHRfZGVzYwpsZXQgZXBnUGwgPSAnJywgZXBnRGF0YSA9IG51bGwsIGVwZ0YgPSAnYmFkJywgZXBnU3VtID0gbnVsbCwgZXBnSWRzID0gbnVsbCwgZXBnUGVuZGluZyA9IHt9LCBlcGdDaGVja2luZyA9IDA7CmFzeW5jIGZ1bmN0aW9uIGxvYWRFcGcoKSB7CiAgbGV0IHM7CiAgdHJ5IHsgcyA9IGF3YWl0IChhd2FpdCBmZXRjaChFUEdfUkFXICsgJ3N1bW1hcnkuanNvbj90PScgKyBEYXRlLm5vdygpLCB7IGNhY2hlOiAnbm8tc3RvcmUnIH0pKS5qc29uKCk7IH0KICBjYXRjaCAoZSkgeyAkKCdlcGctc3JjJykuaW5uZXJIVE1MID0gJzx0cj48dGQgY29sc3Bhbj0iNSIgY2xhc3M9ImVtcHR5Ij7ZhdinINmC2K/YsdiqINij2YLYsdinINin2YTZgdit2LUg4oCUINis2LHZkdioINmD2YXYp9mGINi02YjZijwvdGQ+PC90cj4nOyByZXR1cm47IH0KICBjb25zdCBmcmVzaCA9IGVwZ0NoZWNraW5nICYmIHMudCAqIDEwMDAgPiBlcGdDaGVja2luZzsKICBlcGdTdW0gPSBzOwogICQoJ2VwZy10JykudGV4dENvbnRlbnQgPSAn2KLYrtixINmB2K3YtSDZgtio2YQgJyArIGFnbyhzLnQgKiAxMDAwKSArIChlcGdDaGVja2luZyAmJiAhZnJlc2ggPyAnIMK3INin2YTZgdit2LUg2KfZhNis2K/ZitivINi02LrZkdin2YTigKYnIDogJycpOwogIGlmIChmcmVzaCkgeyBlcGdDaGVja2luZyA9IDA7IHRvYXN0KCfYrtmE2LUg2KfZhNmB2K3YtSDinJMnKTsgfQogIGNvbnN0IGJhZCA9IHMuc291cmNlcy5maWx0ZXIoKHgpID0+IHguc3RhdGUgIT09ICdvaycpLmxlbmd0aDsKICBjb25zdCBtaXNzID0gcy5wbGF5bGlzdHMucmVkdWNlKChhLCBwKSA9PiBhICsgcC53aXRob3V0LCAwKSwgbncgPSBzLnBsYXlsaXN0cy5yZWR1Y2UoKGEsIHApID0+IGEgKyBwLm5ld193aXRob3V0LCAwKTsKICAkKCdlcGctc3RhdHMnKS5pbm5lckhUTUwgPSBbWyfYp9mE2KPYr9mE2KknLCBzLnNvdXJjZXMubGVuZ3RoLCAndmFyKC0tdDIpJ10sIFsn2LTYutmR2KfZhNipJywgcy5zb3VyY2VzLmxlbmd0aCAtIGJhZCwgJ3ZhcigtLWEpJ10sIFsn2KjYr9mH2Kcg2KfZhtiq2KjYp9mHJywgYmFkLCBiYWQgPyAndmFyKC0tciknIDogJ3ZhcigtLWEpJ10sCiAgICBbJ9mC2YbZiNin2Kog2KjZhNinINiv2YTZitmEJywgbWlzcywgJ3ZhcigtLXkpJ10sIFsn2KzYr9mK2K/YqSDYqNmE2Kcg2K/ZhNmK2YQnLCBudywgbncgPyAndmFyKC0tciknIDogJ3ZhcigtLWEpJ11dCiAgICAubWFwKChbbCwgbiwgY10pID0+IGA8ZGl2IGNsYXNzPSJzdGF0Ij48ZGl2IGNsYXNzPSJsIj48c3BhbiBjbGFzcz0iZG90IiBzdHlsZT0iYmFja2dyb3VuZDoke2N9Ij48L3NwYW4+JHtsfTwvZGl2PjxkaXYgY2xhc3M9Im4iPiR7bn08L2Rpdj48L2Rpdj5gKS5qb2luKCcnKTsKICAkKCdlcGctc3JjJykuaW5uZXJIVE1MID0gcy5zb3VyY2VzLm1hcCgoeCkgPT4gYDx0cj48dGQ+PGI+JHtlc2MoeC5uYW1lKX08L2I+PGJyPjxzbWFsbCBjbGFzcz0ibXV0ZWQiPiR7ZXNjKHguZmlsZSl9PC9zbWFsbD48L3RkPgogICAgPHRkPjxzcGFuIGNsYXNzPSJzdCAke1NUW3guc3RhdGVdWzFdfSI+JHtTVFt4LnN0YXRlXVswXX08L3NwYW4+PGJyPjxzbWFsbCBjbGFzcz0ibXV0ZWQiPiR7ZXNjKHgud2h5KX08L3NtYWxsPjwvdGQ+CiAgICA8dGQ+JHtocnMoeC5haGVhZF9oKX0ke3guYnVpbHQgPyBgPGJyPjxzbWFsbCBjbGFzcz0ibXV0ZWQiPiR7eC5uZXh0NDh9INio2LHZhtin2YXYrCDYqNin2YTZgCA0OCDYs9in2LnYqTwvc21hbGw+YCA6ICcnfTwvdGQ+PHRkIGNsYXNzPSJoaWRlLW0iPiR7eC5wcm9ncmFtbWVzfTwvdGQ+PHRkIGNsYXNzPSJoaWRlLW0gbXV0ZWQiPiR7eC51cGRhdGVkID8gJ9mC2KjZhCAnICsgYWdvKHgudXBkYXRlZCAqIDEwMDApIDogJ+KAlCd9PC90ZD48L3RyPmApLmpvaW4oJycpOwogICQoJ2VwZy1raW5kcycpLmlubmVySFRNTCA9IHMua2luZHMuZmlsdGVyKChrKSA9PiBrLmNoYW5uZWxzKS5tYXAoKGspID0+IGA8dHI+PHRkPjxiPiR7ZXNjKGsubmFtZSl9PC9iPiR7ay5saW5rcy5sZW5ndGggPyAnPGJyPjxzbWFsbCBjbGFzcz0ibXV0ZWQiPicgKyBrLmxpbmtzLm1hcCgobCkgPT4gYCR7ZXNjKGwubmFtZSl9OiAke2wud2l0aH0gwrcgJHtocnMobC5haGVhZF9oKX1gKS5qb2luKCcgwrcgJykgKyAnPC9zbWFsbD4nIDogJyd9PC90ZD4KICAgIDx0ZD4ke2sud2l0aH0gLyAke2suY2hhbm5lbHN9PC90ZD48dGQ+PHNwYW4gY2xhc3M9InN0ICR7U1Rbay5zdGF0ZV1bMV19Ij4ke2hycyhrLmFoZWFkX2gpfTwvc3Bhbj48L3RkPjwvdHI+YCkuam9pbignJyk7CiAgJCgnZXBnLXBscycpLmlubmVySFRNTCA9IHMucGxheWxpc3RzLmZpbHRlcigocCkgPT4gcC5jaGFubmVscykubWFwKChwKSA9PiBgPGJ1dHRvbiBjbGFzcz0iY2hpcCR7cC5wbGF5bGlzdCA9PT0gZXBnUGwgPyAnIG9uJyA6ICcnfSIgZGF0YS1wbD0iJHtlc2MocC5wbGF5bGlzdCl9Ij4ke2VzYyhwLnBsYXlsaXN0KX0gwrcgJHtwLndpdGhvdXR9INio2YTYpyDYr9mE2YrZhCR7cC5uZXdfd2l0aG91dCA/ICcgwrcgJyArIHAubmV3X3dpdGhvdXQgKyAnINis2K/Zitiv2KknIDogJyd9PC9idXR0b24+YCkuam9pbignJyk7CiAgJCgnZXBnLXBscycpLnF1ZXJ5U2VsZWN0b3JBbGwoJ1tkYXRhLXBsXScpLmZvckVhY2goKGIpID0+IGIub25jbGljayA9ICgpID0+IG9wZW5QbChiLmRhdGFzZXQucGwpKTsKICBsb2FkUGVuZGluZygpOyBsb2FkUnVucygpOwogIGlmICghZXBnUGwgfHwgZnJlc2gpIG9wZW5QbChlcGdQbCB8fCAocy5wbGF5bGlzdHMuZmluZCgocCkgPT4gcC5wbGF5bGlzdCA9PT0gJ3N0cm9uZycpIHx8IHMucGxheWxpc3RzWzBdKS5wbGF5bGlzdCk7IGVsc2UgZHJhd0VwZygpOwp9Ci8vIGd1aWRlIGNob2ljZXMgc2VudCBmcm9tIGhlcmUgdGhhdCBHaXRIdWIgaGFzIG5vdCB3cml0dGVuIHlldCAoeHRyZWFtL2VwZ193ZWJfYXBwbGllZC5qc29uIGtlZXBzIHRoZSBsYXN0IG9uZSB3cml0dGVuKQphc3luYyBmdW5jdGlvbiBsb2FkUGVuZGluZygpIHsKICB0cnkgewogICAgY29uc3QgW2UsIGFdID0gYXdhaXQgUHJvbWlzZS5hbGwoW2FwaSgnZXBnLWVkaXRzJyksIGZldGNoKCdodHRwczovL3Jhdy5naXRodWJ1c2VyY29udGVudC5jb20vU2F1ZGkyMzcyMy9VbmlmaWVkLU1FTkEtRVBHL21haW4veHRyZWFtL2VwZ193ZWJfYXBwbGllZC5qc29uP3Q9JyArIERhdGUubm93KCksIHsgY2FjaGU6ICduby1zdG9yZScgfSkudGhlbigocikgPT4gci5vayA/IHIuanNvbigpIDogeyBsYXN0OiAwIH0pLmNhdGNoKCgpID0+ICh7IGxhc3Q6IDAgfSkpXSk7CiAgICBjb25zdCBsYXN0ID0gKyhhLmxhc3QgfHwgMCksIG0gPSB7fTsKICAgIChlLmVkaXRzIHx8IFtdKS5mb3JFYWNoKCh4KSA9PiB7IGNvbnN0IGsgPSB4LnBsICsgJzonICsgeC5zaWQ7IGlmICghbVtrXSB8fCBtW2tdLmlkIDwgeC5pZCkgbVtrXSA9IHg7IH0pOwogICAgLy8gYSBjaG9pY2Ugd3JpdHRlbiB0byBHaXRIdWIgY291bnRzIGFzIHBlbmRpbmcgdW50aWwgdGhlIGd1aWRlIGNoZWNrIGFmdGVyIGl0IHNob3dzIGl0CiAgICBlcGdQZW5kaW5nID0ge307IE9iamVjdC5lbnRyaWVzKG0pLmZvckVhY2goKFtrLCB4XSkgPT4geyBpZiAoeC5pZCA+IGxhc3QgfHwgKGVwZ1N1bSAmJiB4LnQgPiBlcGdTdW0udCAqIDEwMDApKSBlcGdQZW5kaW5nW2tdID0geDsgfSk7CiAgICBkcmF3RXBnKCk7CiAgfSBjYXRjaCAoZXJyKSB7IH0KfQphc3luYyBmdW5jdGlvbiBvcGVuUGwocGwpIHsKICBlcGdQbCA9IHBsOyBkb2N1bWVudC5xdWVyeVNlbGVjdG9yQWxsKCcjZXBnLXBscyAuY2hpcCcpLmZvckVhY2goKGIpID0+IGIuY2xhc3NMaXN0LnRvZ2dsZSgnb24nLCBiLmRhdGFzZXQucGwgPT09IHBsKSk7CiAgJCgnZXBnLWNoJykuaW5uZXJIVE1MID0gJzx0cj48dGQgY29sc3Bhbj0iNCIgY2xhc3M9ImVtcHR5Ij7igKY8L3RkPjwvdHI+JzsKICB0cnkgeyBlcGdEYXRhID0gYXdhaXQgKGF3YWl0IGZldGNoKEVQR19SQVcgKyBwbCArICcuanNvbj90PScgKyBEYXRlLm5vdygpLCB7IGNhY2hlOiAnbm8tc3RvcmUnIH0pKS5qc29uKCk7IH0gY2F0Y2ggKGUpIHsgZXBnRGF0YSA9IG51bGw7IH0KICBjb25zdCBncyA9IGVwZ0RhdGEgPyBbLi4ubmV3IFNldChlcGdEYXRhLnJvd3MubWFwKChyKSA9PiByWzJdKSldIDogW10sIGN1ciA9ICQoJ2VwZy1nJykudmFsdWU7CiAgJCgnZXBnLWcnKS5pbm5lckhUTUwgPSAnPG9wdGlvbiB2YWx1ZT0iIj7Zg9mEINin2YTZhdis2YXZiNi52KfYqjwvb3B0aW9uPicgKyBncy5tYXAoKGcpID0+IGA8b3B0aW9uJHtnID09PSBjdXIgPyAnIHNlbGVjdGVkJyA6ICcnfT4ke2VzYyhnKX08L29wdGlvbj5gKS5qb2luKCcnKTsKICBkcmF3RXBnKCk7Cn0KZnVuY3Rpb24gZXBnUm93U3RhdGUocikgeyByZXR1cm4gZXBnUGVuZGluZ1tlcGdQbCArICc6JyArIHJbMF1dID8gJ3BlbmRpbmcnIDogcls0XTsgfQpmdW5jdGlvbiBkcmF3RXBnKCkgewogIGNvbnN0IEYgPSBbWydiYWQnLCAn2KjZhNinINiv2YTZitmEJ10sIFsnbmV3JywgJ9is2K/Zitiv2Kkg2KjZhNinINiv2YTZitmEJ10sIFsnbG93JywgJ9io2LHYp9mF2KzZh9inINmC2YTZitmE2KkgKNij2YLZhCDZhdmGIDI0INiz2KfYudipKSddLCBbJ3dlYicsICfYp9iu2KrYsdiq2YfYpyDZhdmGINmH2YjZhiddLCBbJ2FsbCcsICfYp9mE2YPZhCddXTsKICAkKCdlcGctZicpLmlubmVySFRNTCA9IEYubWFwKChbaywgbF0pID0+IGA8YnV0dG9uIGNsYXNzPSJjaGlwJHtlcGdGID09PSBrID8gJyBvbicgOiAnJ30iIGRhdGEtZj0iJHtrfSI+JHtsfTwvYnV0dG9uPmApLmpvaW4oJycpOwogICQoJ2VwZy1mJykucXVlcnlTZWxlY3RvckFsbCgnW2RhdGEtZl0nKS5mb3JFYWNoKChiKSA9PiBiLm9uY2xpY2sgPSAoKSA9PiB7IGVwZ0YgPSBiLmRhdGFzZXQuZjsgZHJhd0VwZygpOyB9KTsKICBpZiAoIWVwZ0RhdGEpIHsgJCgnZXBnLWNoJykuaW5uZXJIVE1MID0gJzx0cj48dGQgY29sc3Bhbj0iNCIgY2xhc3M9ImVtcHR5Ij7ZhdinINmB2Yog2KjZitin2YbYp9iqINmE2YfYp9mKINin2YTZgCBwbGF5bGlzdDwvdGQ+PC90cj4nOyByZXR1cm47IH0KICBjb25zdCBxID0gJCgnZXBnLXEnKS52YWx1ZS50cmltKCkudG9Mb3dlckNhc2UoKSwgZyA9ICQoJ2VwZy1nJykudmFsdWUsIHdlZWsgPSBEYXRlLm5vdygpIC8gMTAwMCAtIDcgKiA4NjQwMDsKICBsZXQgcm93cyA9IGVwZ0RhdGEucm93cy5maWx0ZXIoKHIpID0+IGVwZ0YgPT09ICdhbGwnIHx8IChlcGdGID09PSAnbG93JyA/IHJbNF0gPT09ICdvaycgJiYgcls4XSAhPSBudWxsICYmIHJbOF0gPCAyNAogICAgOiBlcGdGID09PSAnd2ViJyA/IHJbMTJdID09PSAnd2ViJyB8fCBlcGdQZW5kaW5nW2VwZ1BsICsgJzonICsgclswXV0gOiByWzRdICE9PSAnb2snICYmIChlcGdGID09PSAnYmFkJyB8fCByWzldID49IHdlZWspKSk7CiAgaWYgKGcpIHJvd3MgPSByb3dzLmZpbHRlcigocikgPT4gclsyXSA9PT0gZyk7CiAgaWYgKHEpIHJvd3MgPSByb3dzLmZpbHRlcigocikgPT4gKHJbMV0gKyAnICcgKyByWzJdICsgJyAnICsgclszXSArICcgJyArIHJbNV0pLnRvTG93ZXJDYXNlKCkuaW5jbHVkZXMocSkpOwogIHJvd3Muc29ydCgoYSwgYikgPT4gKGJbOV0gPj0gd2VlaykgLSAoYVs5XSA+PSB3ZWVrKSB8fCBhWzJdLmxvY2FsZUNvbXBhcmUoYlsyXSkpOwogIGNvbnN0IHNob3duID0gcm93cy5zbGljZSgwLCA0MDApOwogICQoJ2VwZy1jaCcpLmlubmVySFRNTCA9IHNob3duLmxlbmd0aCA/IHNob3duLm1hcCgocikgPT4gewogICAgY29uc3QgcGVuZCA9IGVwZ1BlbmRpbmdbZXBnUGwgKyAnOicgKyByWzBdXTsKICAgIHJldHVybiBgPHRyIGRhdGEtc2lkPSIke3JbMF19Ij48dGQ+PGI+JHtlc2MoclsxXSl9PC9iPiR7cls5XSA+PSB3ZWVrICYmIHJbNF0gIT09ICdvaycgPyAnIDxzcGFuIGNsYXNzPSJzdCBzLXNvb24iPtis2K/Zitiv2Kk8L3NwYW4+JyA6ICcnfTxzbWFsbCBjbGFzcz0ibXV0ZWQiIGRhdGEtbT4ke2VzYyhyWzJdKX08L3NtYWxsPjwvdGQ+PHRkIGNsYXNzPSJtdXRlZCBoaWRlLW0iPiR7ZXNjKHJbMl0pfTwvdGQ+CiAgICA8dGQ+JHtwZW5kID8gJzxzcGFuIGNsYXNzPSJzdCBzLXdhaXQiPuKPsyDYqNmK2KrYt9io2ZHZgjwvc3Bhbj4nIDogYDxzcGFuIGNsYXNzPSJzdCAke0NIX1NUW3JbNF1dWzFdfSI+JHtDSF9TVFtyWzRdXVswXX08L3NwYW4+YH0ke3JbM10gPyAnPGJyPjxzbWFsbCBjbGFzcz0ibXV0ZWQgY29kZSI+JyArIGVzYyhyWzNdKSArICc8L3NtYWxsPicgOiAnJ30ke3JbMTJdID09PSAnd2ViJyA/ICcgPHNwYW4gY2xhc3M9InBpbGwiPtmF2YYg2YfZiNmGPC9zcGFuPicgOiAnJ30ke3JbNF0gPT09ICdvaycgJiYgcls4XSAhPSBudWxsICYmIHJbOF0gPCAyNCA/ICc8YnI+PHNtYWxsIGNsYXNzPSJzLXNvb24iPtio2KfZgtmKICcgKyBocnMocls4XSkgKyAnPC9zbWFsbD4nIDogJyd9PGJyPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSBlY2hnIiB0eXBlPSJidXR0b24iPuKcj++4jyDYutmK2ZHYsSDYp9mE2K/ZhNmK2YQ8L2J1dHRvbj48L3RkPgogICAgPHRkPiR7cls1XSA/IHNwYW4oclsxM10sIHJbMTRdKSArICcgPGI+JyArIGVzYyhyWzVdKSArICc8L2I+JyA6ICc8c3BhbiBjbGFzcz0ibXV0ZWQiPuKAlDwvc3Bhbj4nfSR7cls2XSA/ICc8YnI+PHNtYWxsIGNsYXNzPSJtdXRlZCI+JyArIChyWzE1XSA/IGhtKHJbMTVdKSArICcgJyA6ICfYqNi52K/Zh9inOiAnKSArIGVzYyhyWzZdKSArICc8L3NtYWxsPicgOiAnJ30ke3JbN10gPyAnPGJyPjxzbWFsbCBjbGFzcz0ibXV0ZWQiPicgKyBlc2Mocls3XS5zbGljZSgwLCAxNDApKSArIChyWzddLmxlbmd0aCA+IDE0MCA/ICfigKYnIDogJycpICsgJzwvc21hbGw+JyA6ICcnfTwvdGQ+PC90cj5gOwogIH0pLmpvaW4oJycpIDogJzx0cj48dGQgY29sc3Bhbj0iNCIgY2xhc3M9ImVtcHR5Ij7ZiNmE2Kcg2YLZhtin2Kkg8J+RjDwvdGQ+PC90cj4nOwogICQoJ2VwZy1jaCcpLnF1ZXJ5U2VsZWN0b3JBbGwoJ3RyW2RhdGEtc2lkXScpLmZvckVhY2goKHRyKSA9PiB0ci5vbmNsaWNrID0gKCkgPT4gb3BlbkNoYW4oK3RyLmRhdGFzZXQuc2lkKSk7CiAgJCgnZXBnLW1vcmUnKS50ZXh0Q29udGVudCA9IHJvd3MubGVuZ3RoID4gc2hvd24ubGVuZ3RoID8gYNio2YrYqNmK2ZHZhiDYo9mI2YQgJHtzaG93bi5sZW5ndGh9INmF2YYgJHtyb3dzLmxlbmd0aH0g4oCUINin2LPYqti52YXZhCDYp9mE2KjYrdirINij2Ygg2KfZhNmF2KzZhdmI2LnYqWAgOiBgJHtyb3dzLmxlbmd0aH0g2YLZhtin2KlgOwp9CiQoJ2VwZy1xJykub25pbnB1dCA9ICgpID0+IGRyYXdFcGcoKTsKJCgnZXBnLWcnKS5vbmNoYW5nZSA9ICgpID0+IGRyYXdFcGcoKTsKJCgnZXBnLWNoZWNrJykub25jbGljayA9IGFzeW5jICgpID0+IHsKICBjb25zdCByID0gYXdhaXQgYXBpKCdlcGctY2hlY2snLCB7fSk7CiAgaWYgKCFyLm9rKSByZXR1cm4gdG9hc3QoJ9mF2Kcg2LLYqNi3IOKAlCDYrNix2ZHYqCDZg9mF2KfZhiDZhdix2KknKTsKICBlcGdDaGVja2luZyA9IERhdGUubm93KCk7IHRvYXN0KCfYt9mE2KjYqiDZgdit2LUg2KzYr9mK2K8g4oCUINin2YTZhtiq2YrYrNipINiu2YTYp9mEINiv2YLZitmC2Kkg2KPZiCDYq9mG2KrZitmGJyk7CiAgJCgnZXBnLXQnKS50ZXh0Q29udGVudCArPSAnIMK3INin2YTZgdit2LUg2KfZhNis2K/ZitivINi02LrZkdin2YTigKYnOwp9OwovLyB0aGUgYnVpbGRzIGJlaGluZCB0aGUgZ3VpZGVzLCBzdGFydGVkIGFuZCBmb2xsb3dlZCBmcm9tIGhlcmUgKG93bmVyLCA4IERlYyAyMDI2OiAibm90IHRocm91Z2ggR2l0SHViLCBhbmQgbW9yZQovLyBpbmZvcm1hdGlvbiIpOiBHaXRIdWIncyBwdWJsaWMgbGlzdCBvZiBydW5zLCByZWFkIHN0cmFpZ2h0IGZyb20gdGhlIHBhZ2UKY29uc3QgUlVOUyA9IFtbJ3VwZGF0ZV9hbGxfZXBnLnltbCcsICfYqNmG2KfYoSDZg9mEINin2YTYo9iv2YTYqSddLCBbJ3VwZGF0ZV9hcmdvbl9lcGcueW1sJywgJ9iq2K3Yr9mK2Ksg2KfZhNmC2YbZiNin2KonXSwgWydlcGdfbW9uaXRvci55bWwnLCAn2YHYrdi1INin2YTYo9iv2YTYqSddLCBbJ2VwZ19hcHBseS55bWwnLCAn2KrYutmK2YrYsSDYr9mE2YrZhCDZgtmG2KfYqSddXTsKbGV0IHJ1bkFza2VkID0ge307CmxldCBydW5zQXQgPSAwOwphc3luYyBmdW5jdGlvbiBsb2FkUnVucyhmb3JjZSkgewogIGlmICghZm9yY2UgJiYgRGF0ZS5ub3coKSAtIHJ1bnNBdCA8IDYwMDAwKSByZXR1cm47CiAgcnVuc0F0ID0gRGF0ZS5ub3coKTsKICAvLyBvbmUgcmVxdWVzdCBmb3IgYWxsIGZvdXIgKEdpdEh1YiBhbnN3ZXJzIGEgcGFnZSA2MCB0aW1lcyBhbiBob3VyIHdpdGhvdXQgYSBsb2dpbikKICBsZXQgYWxsID0gW107CiAgdHJ5IHsgYWxsID0gKGF3YWl0IChhd2FpdCBmZXRjaCgnaHR0cHM6Ly9hcGkuZ2l0aHViLmNvbS9yZXBvcy9TYXVkaTIzNzIzL1VuaWZpZWQtTUVOQS1FUEcvYWN0aW9ucy9ydW5zP3Blcl9wYWdlPTYwJywgeyBjYWNoZTogJ25vLXN0b3JlJyB9KSkuanNvbigpKS53b3JrZmxvd19ydW5zIHx8IFtdOyB9IGNhdGNoIChlKSB7IH0KICBpZiAoIWFsbC5sZW5ndGggJiYgJCgnZXBnLXJ1bnMnKS5jaGlsZHJlbi5sZW5ndGgpIHJldHVybjsKICBjb25zdCByb3dzID0gUlVOUy5tYXAoKFt3ZiwgbmFtZV0pID0+IFt3ZiwgbmFtZSwgYWxsLmZpbmQoKHIpID0+IChyLnBhdGggfHwgJycpLmVuZHNXaXRoKCcvJyArIHdmKSldKTsKICAkKCdlcGctcnVucycpLmlubmVySFRNTCA9IHJvd3MubWFwKChbd2YsIG5hbWUsIHJdKSA9PiB7CiAgICBjb25zdCBhc2tlZCA9IHJ1bkFza2VkW3dmXSAmJiAoIXIgfHwgRGF0ZS5wYXJzZShyLmNyZWF0ZWRfYXQpIDwgcnVuQXNrZWRbd2ZdIC0gNjAwMDApOwogICAgbGV0IHN0ID0gJzxzcGFuIGNsYXNzPSJtdXRlZCI+4oCUPC9zcGFuPicsIHRvb2sgPSAnJzsKICAgIGlmIChhc2tlZCkgc3QgPSAnPHNwYW4gY2xhc3M9InN0IHMtd2FpdCI+4o+zINi32YTYqNiq2Ycg4oCUINio2YrYqNmE2ZHYtCDYrtmE2KfZhCAzMCDYq9in2YbZitipPC9zcGFuPic7CiAgICBlbHNlIGlmIChyKSB7CiAgICAgIGNvbnN0IHQwID0gRGF0ZS5wYXJzZShyLnJ1bl9zdGFydGVkX2F0IHx8IHIuY3JlYXRlZF9hdCksIHQxID0gci5zdGF0dXMgPT09ICdjb21wbGV0ZWQnID8gRGF0ZS5wYXJzZShyLnVwZGF0ZWRfYXQpIDogRGF0ZS5ub3coKTsKICAgICAgdG9vayA9IE1hdGgubWF4KDEsIE1hdGgucm91bmQoKHQxIC0gdDApIC8gNjAwMDApKSArICcg2K/ZgtmK2YLYqSc7CiAgICAgIHN0ID0gci5zdGF0dXMgIT09ICdjb21wbGV0ZWQnID8gYDxzcGFuIGNsYXNzPSJzdCBzLXdhaXQiPuKPsyDYtNi62ZHYp9mEINmH2LPZhzwvc3Bhbj5gCiAgICAgICAgOiByLmNvbmNsdXNpb24gPT09ICdzdWNjZXNzJyA/ICc8c3BhbiBjbGFzcz0ic3Qgcy1vbiI+4pyTINiu2YTYtSDYqtmF2KfZhTwvc3Bhbj4nCiAgICAgICAgOiByLmNvbmNsdXNpb24gPT09ICdjYW5jZWxsZWQnID8gJzxzcGFuIGNsYXNzPSJzdCBzLW9mZiI+2KPZj9mE2LrZijwvc3Bhbj4nIDogJzxzcGFuIGNsYXNzPSJzdCBzLWV4cCI+4pyXINmF2Kcg2LLYqNi3PC9zcGFuPic7CiAgICB9CiAgICByZXR1cm4gYDx0cj48dGQ+PGI+JHtuYW1lfTwvYj48L3RkPjx0ZD4ke3N0fTwvdGQ+PHRkIGNsYXNzPSJoaWRlLW0gbXV0ZWQiPiR7ciA/ICfZgtio2YQgJyArIGFnbyhEYXRlLnBhcnNlKHIucnVuX3N0YXJ0ZWRfYXQgfHwgci5jcmVhdGVkX2F0KSkgOiAn4oCUJ308L3RkPjx0ZCBjbGFzcz0iaGlkZS1tIG11dGVkIj4ke3Rvb2t9PC90ZD48L3RyPmA7CiAgfSkuam9pbignJyk7Cn0KZG9jdW1lbnQucXVlcnlTZWxlY3RvckFsbCgnW2RhdGEtcnVuXScpLmZvckVhY2goKGIpID0+IGIub25jbGljayA9IGFzeW5jICgpID0+IHsKICBjb25zdCB3aGF0ID0gYi5kYXRhc2V0LnJ1biwgd2YgPSB3aGF0ID09PSAnYWxsJyA/ICd1cGRhdGVfYWxsX2VwZy55bWwnIDogJ3VwZGF0ZV9hcmdvbl9lcGcueW1sJzsKICBpZiAoIWNvbmZpcm0od2hhdCA9PT0gJ2FsbCcgPyAn2KPYqNmG2Yog2YPZhCDYp9mE2KPYr9mE2Kkg2YXZhiDYrNiv2YrYr9ifICgxMOKAkzIwINiv2YLZitmC2KkpJyA6ICfYo9it2K/ZkdirINij2K/ZhNipINin2YTZgtmG2YjYp9iqINio2YPZhCDYp9mE2YAgcGxheWxpc3Rz2J8gKDXigJMxMCDYr9mC2KfYptmCKScpKSByZXR1cm47CiAgY29uc3QgciA9IGF3YWl0IGFwaSgnZXBnLXJ1bicsIHsgd2hhdCB9KTsKICBpZiAoIXIub2spIHJldHVybiB0b2FzdCgn2YXYpyDYstio2Lcg4oCUINis2LHZkdioINmD2YXYp9mGINmF2LHYqScpOwogIHJ1bkFza2VkW3dmXSA9IERhdGUubm93KCk7IHRvYXN0KCfYqtmF2KfZhSDigJQg2KjZitio2YTZkdi0INiu2YTYp9mEIDMwINir2KfZhtmK2KnYjCDZiNio2KrYtNmI2YEg2K3Yp9mE2KrZhyDZh9mI2YYnKTsgbG9hZFJ1bnModHJ1ZSk7Cn0pOwpzZXRJbnRlcnZhbCgoKSA9PiB7IGlmICghJCgndi1lcGcnKS5jbGFzc0xpc3QuY29udGFpbnMoJ2hpZGUnKSAmJiAhZG9jdW1lbnQuaGlkZGVuKSBsb2FkUnVucyh0cnVlKTsgfSwgOTAwMDApOwovLyBhIGNoZWNrIGFza2VkIGZvciwgb3IgYSBjaG9pY2UgYmVpbmcgd3JpdHRlbjogbG9vayBhZ2FpbiBldmVyeSAzMCBzZWNvbmRzIHdoaWxlIHRoZSBFUEcgcGFnZSBpcyBvcGVuCnNldEludGVydmFsKCgpID0+IHsgaWYgKCEkKCd2LWVwZycpLmNsYXNzTGlzdC5jb250YWlucygnaGlkZScpICYmIChlcGdDaGVja2luZyB8fCBPYmplY3Qua2V5cyhlcGdQZW5kaW5nKS5sZW5ndGgpKSBsb2FkRXBnKCk7IH0sIDMwMDAwKTsKLy8gLS0tLS0tLS0tLSBvbmUgY2hhbm5lbDogdGhlIHdob2xlIHByb2dyYW1tZSwgd2hlcmUgaXRzIGd1aWRlIGNvbWVzIGZyb20sIGFuZCBjaGFuZ2luZyBpdCAtLS0tLS0tLS0tCmxldCBlY2hhbiA9IG51bGwsIGVwaWNrID0gbnVsbDsKZnVuY3Rpb24gY291bnRyeShyKSB7CiAgLy8gdGhlIGNoYW5uZWwncyBjb3VudHJ5LCBmcm9tIGl0cyBndWlkZSBpZCAoIi5hZSIsICJQbGF5bGlzdC5BRTHigKYiKSBvciBpdHMgZ3JvdXAgKCJBUnwiLCAi8J+HpvCfh6oiKQogIGNvbnN0IGlkID0gclszXSB8fCAnJzsKICBsZXQgbSA9IGlkLm1hdGNoKC9cLihbYS16XXsyfSkkL2kpIHx8IGlkLm1hdGNoKC9QbGF5bGlzdFwuKFtBLVpdezJ9KVxkLykgfHwgaWQubWF0Y2goL15bYS16XTooW0EtWl17Mn0pXGQvKTsKICBpZiAobSkgcmV0dXJuIG1bMV0udG9Mb3dlckNhc2UoKTsKICBjb25zdCBmbCA9IFsuLi4oclsyXSB8fCAnJyldLmZpbHRlcigoYykgPT4gYy5jb2RlUG9pbnRBdCgwKSA+PSAweDFGMUU2ICYmIGMuY29kZVBvaW50QXQoMCkgPD0gMHgxRjFGRikubWFwKChjKSA9PiBTdHJpbmcuZnJvbUNoYXJDb2RlKGMuY29kZVBvaW50QXQoMCkgLSAweDFGMUU2ICsgOTcpKS5qb2luKCcnKTsKICBpZiAoZmwubGVuZ3RoID49IDIpIHJldHVybiBmbC5zbGljZSgwLCAyKTsKICBtID0gKHJbMl0gfHwgJycpLm1hdGNoKC9eXHMqKFtBLVpdezJ9KVxzKlt8Ol0vKTsgcmV0dXJuIG0gPyBtWzFdLnRvTG93ZXJDYXNlKCkgOiAnJzsKfQpjb25zdCBjbGVhbk5hbWUgPSAobikgPT4gbi5yZXBsYWNlKC9eW15BLVphLXrYgC3bvzAtOV0rLywgJycpLnJlcGxhY2UoL15ccypbQS1aXXsyLDR9XHMqW3w6XVxzKi8sICcnKS5yZXBsYWNlKC9cYihVSER8RkhEfEhEfFNEfEhFVkN8NEt8OEt8UkFXfEgyNjUpXGIvZ2ksICcnKS5yZXBsYWNlKC9b4bSsLeG1m+KBsC3igbldKy9nLCAnJykudHJpbSgpOwphc3luYyBmdW5jdGlvbiBvcGVuQ2hhbihzaWQpIHsKICBjb25zdCByID0gZXBnRGF0YSAmJiBlcGdEYXRhLnJvd3MuZmluZCgoeCkgPT4geFswXSA9PT0gc2lkKTsgaWYgKCFyKSByZXR1cm47CiAgZWNoYW4gPSByOyBlcGljayA9IG51bGw7CiAgY29uc3Qga2luZHMgPSAoZXBnSWRzICYmIGVwZ0lkcy5uYW1lcykgfHwge30sIHBlbmQgPSBlcGdQZW5kaW5nW2VwZ1BsICsgJzonICsgc2lkXTsKICAkKCdldCcpLnRleHRDb250ZW50ID0gclsxXTsgJCgnZXN1YicpLmlubmVySFRNTCA9IGAke2VzYyhyWzJdKX0gwrcgJHtlc2MoZXBnUGwpfSDCtyA8c3BhbiBjbGFzcz0iY29kZSI+JHtyWzBdfTwvc3Bhbj5gOwogICQoJ2Vib2R5JykuaW5uZXJIVE1MID0gYAogICAgPGRpdiBjbGFzcz0ic2VjIj48aDM+8J+TuiDZh9iz2Yc8L2gzPiR7cls1XSA/IGA8ZGl2IGNsYXNzPSJwcm9nIj4ke3NwYW4oclsxM10sIHJbMTRdKX08Yj4ke2VzYyhyWzVdKX08L2I+JHtyWzddID8gJzxwPicgKyBlc2Mocls3XSkgKyAnPC9wPicgOiAnPHAgY2xhc3M9Im11dGVkIj7ZhdinINmB2Yog2YjYtdmBINmE2YfYp9ivINin2YTYqNix2YbYp9mF2Kw8L3A+J308L2Rpdj5gIDogJzxwIGNsYXNzPSJtdXRlZCI+2YXYpyDZgdmKINio2LHZhtin2YXYrCDZh9iz2Yc8L3A+J30KICAgICAgJHtyWzZdID8gYDxoMyBzdHlsZT0ibWFyZ2luLXRvcDoxNHB4Ij7ij60g2KjYudiv2YfYpzwvaDM+PGRpdiBjbGFzcz0icHJvZyI+JHtzcGFuKHJbMTVdLCByWzE2XSl9PGI+JHtlc2Mocls2XSl9PC9iPiR7clsxN10gPyAnPHA+JyArIGVzYyhyWzE3XSkgKyAnPC9wPicgOiAnJ308L2Rpdj5gIDogJyd9PC9kaXY+CiAgICA8ZGl2IGNsYXNzPSJzZWMiPjxoMz7wn5SOINmF2YYg2YjZitmGINis2KfZiiDYr9mE2YrZhNmH2Kc8L2gzPjxkaXYgY2xhc3M9Imt2Ij4KICAgICAgPHNwYW4+2KfZhNit2KfZhNipPC9zcGFuPjxzcGFuPiR7cGVuZCA/ICc8c3BhbiBjbGFzcz0ic3Qgcy13YWl0Ij7ij7Mg2KjZitiq2LfYqNmR2YI6ICcgKyBlc2MocGVuZC5lcGcgPT09ICctJyA/ICfYqNiv2YjZhiDYr9mE2YrZhCcgOiBwZW5kLmVwZyB8fCAn2LHYrNmI2Lkg2YTZhNiq2YTZgtin2KbZiicpICsgJzwvc3Bhbj4nIDogYDxzcGFuIGNsYXNzPSJzdCAke0NIX1NUW3JbNF1dWzFdfSI+JHtDSF9TVFtyWzRdXVswXX08L3NwYW4+YH08L3NwYW4+CiAgICAgIDxzcGFuPtin2YTYr9mE2YrZhDwvc3Bhbj48c3BhbiBjbGFzcz0iY29kZSIgc3R5bGU9IndoaXRlLXNwYWNlOm5vcm1hbDt3b3JkLWJyZWFrOmJyZWFrLWFsbCI+JHtlc2MoclszXSB8fCAn4oCUJyl9PC9zcGFuPgogICAgICA8c3Bhbj7Yp9mE2YXYtdiv2LE8L3NwYW4+PHNwYW4+JHtlc2MoKGVwZ1N1bSAmJiBlcGdTdW0ua2luZHMuZmluZCgoaykgPT4gay5raW5kID09PSByWzEwXSkgfHwge30pLm5hbWUgfHwgclsxMF0gfHwgJ+KAlCcpfTwvc3Bhbj4KICAgICAgPHNwYW4+2YPZitmBINin2YbYrtiq2KfYsTwvc3Bhbj48c3Bhbj4ke0hPV1tyWzEyXSB8fCAnJ119PC9zcGFuPgogICAgICA8c3Bhbj7Yotiu2LEg2KrYrdiv2YrYqyDZhNmE2YXYtdiv2LE8L3NwYW4+PHNwYW4+JHtyWzExXSA/ICfZgtio2YQgJyArIGFnbyhyWzExXSAqIDEwMDApIDogJ+KAlCd9PC9zcGFuPgogICAgICA8c3Bhbj7ZhNmI2YrZhiDZiNin2LXZhDwvc3Bhbj48c3Bhbj4ke2hycyhyWzhdKX08L3NwYW4+PC9kaXY+PC9kaXY+CiAgICA8ZGl2IGNsYXNzPSJzZWMiPjxoMz7inI/vuI8g2LrZitmR2LEg2KfZhNiv2YTZitmEPC9oMz4KICAgICAgPHAgY2xhc3M9Im11dGVkIiBzdHlsZT0iZm9udC1zaXplOjEyLjVweDttYXJnaW46NHB4IDAgMCI+2KfYqNit2Ksg2KjYp9iz2YUg2KfZhNmC2YbYp9ipICjYpdmG2KzZhNmK2LLZiikuINmG2YHYsyDYp9mE2K/ZiNmE2Kkg2KjYqti32YTYuSDYo9mI2YQuINio2YrYqtiz2KzZkdmEINi52YTZiSBHaXRIdWIg2YTYrdin2YTZh9iMINmI2KjYudivINio2YbYp9ihINin2YTYr9mE2YrZhCAo2K/Zgtin2KbZgikg2KjZitmI2LXZhCDZhNmE2KrYt9io2YrZgi48L3A+CiAgICAgIDxkaXYgY2xhc3M9ImdyaWQyIj48ZGl2PjxsYWJlbD7YqNit2Ks8L2xhYmVsPjxpbnB1dCBpZD0iZXEiIHZhbHVlPSIke2VzYyhjbGVhbk5hbWUoclsxXSkpfSI+PC9kaXY+PGRpdj48bGFiZWw+2KfZhNiv2YjZhNipICjYrdix2YHZitmG2Iwg2YHYp9i22YogPSDYp9mE2YPZhCk8L2xhYmVsPjxpbnB1dCBpZD0iZWMiIHZhbHVlPSIke2VzYyhjb3VudHJ5KHIpKX0iIG1heGxlbmd0aD0iMiIgc3R5bGU9InRleHQtdHJhbnNmb3JtOmxvd2VyY2FzZSI+PC9kaXY+PC9kaXY+CiAgICAgIDxkaXYgY2xhc3M9InBpY2siIGlkPSJlbGlzdCI+PGRpdiBjbGFzcz0iZW1wdHkiPuKApjwvZGl2PjwvZGl2PgogICAgICA8ZGl2IGNsYXNzPSJtc2ciIGlkPSJlbXNnIj48L2Rpdj4KICAgICAgPGRpdiBzdHlsZT0iZGlzcGxheTpmbGV4O2dhcDo4cHg7ZmxleC13cmFwOndyYXA7bWFyZ2luLXRvcDo2cHgiPjxidXR0b24gY2xhc3M9ImJ0biBzbSIgaWQ9ImVzYXZlIiBkaXNhYmxlZD7Yp9it2YHYuCDYp9mE2K/ZhNmK2YQg2KfZhNmF2K7Yqtin2LE8L2J1dHRvbj4KICAgICAgICA8YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGlkPSJlbm9uZSI+2KjYr9mI2YYg2K/ZhNmK2YQ8L2J1dHRvbj4ke3JbMTJdID09PSAnd2ViJyA/ICc8YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGlkPSJlYXV0byI+2LHYrNmR2LnZhyDYqtmE2YLYp9im2Yo8L2J1dHRvbj4nIDogJyd9PC9kaXY+PC9kaXY+YDsKICAkKCdlc2NyaW0nKS5jbGFzc0xpc3QuYWRkKCdvcGVuJyk7ICQoJ2VkcmF3ZXInKS5jbGFzc0xpc3QuYWRkKCdvcGVuJyk7CiAgJCgnZXEnKS5vbmlucHV0ID0gJCgnZWMnKS5vbmlucHV0ID0gZHJhd1BpY2s7CiAgJCgnZXNhdmUnKS5vbmNsaWNrID0gKCkgPT4gZXBpY2sgJiYgc2VuZENob2ljZShlcGljayk7CiAgJCgnZW5vbmUnKS5vbmNsaWNrID0gKCkgPT4gc2VuZENob2ljZSgnLScpOwogIGlmICgkKCdlYXV0bycpKSAkKCdlYXV0bycpLm9uY2xpY2sgPSAoKSA9PiBzZW5kQ2hvaWNlKCcnKTsKICBpZiAoIWVwZ0lkcykgeyB0cnkgeyBlcGdJZHMgPSBhd2FpdCAoYXdhaXQgZmV0Y2goRVBHX1JBVyArICdpZHMuanNvbj90PScgKyBEYXRlLm5vdygpLCB7IGNhY2hlOiAnbm8tc3RvcmUnIH0pKS5qc29uKCk7IH0gY2F0Y2ggKGUpIHsgZXBnSWRzID0geyBpZHM6IHt9LCBuYW1lczoge30gfTsgfSB9CiAgZHJhd1BpY2soKTsKfQpmdW5jdGlvbiBkcmF3UGljaygpIHsKICBpZiAoIWVwZ0lkcyB8fCAhJCgnZWxpc3QnKSkgcmV0dXJuOwogIGNvbnN0IHRva3MgPSAkKCdlcScpLnZhbHVlLnRvTG93ZXJDYXNlKCkucmVwbGFjZSgvW15hLXowLTnYgC3bvyBdKy9nLCAnICcpLnNwbGl0KC9ccysvKS5maWx0ZXIoKHQpID0+IHQubGVuZ3RoID4gMSk7CiAgY29uc3QgY2MgPSAkKCdlYycpLnZhbHVlLnRyaW0oKS50b0xvd2VyQ2FzZSgpLCBuYW1lcyA9IGVwZ0lkcy5uYW1lcyB8fCB7fSwgb3V0ID0gW107CiAgT2JqZWN0LmVudHJpZXMoZXBnSWRzLmlkcyB8fCB7fSkuZm9yRWFjaCgoW2ssIGxpc3RdKSA9PiBsaXN0LmZvckVhY2goKFtpZCwgaF0pID0+IHsKICAgIGNvbnN0IGxvdyA9IGlkLnRvTG93ZXJDYXNlKCkucmVwbGFjZSgvW15hLXowLTldKy9nLCAnICcpOwogICAgaWYgKHRva3MubGVuZ3RoICYmICF0b2tzLmV2ZXJ5KCh0KSA9PiBsb3cuaW5jbHVkZXModCkpKSByZXR1cm47CiAgICBjb25zdCBzYW1lID0gY2MgJiYgKGxvdy5lbmRzV2l0aCgnICcgKyBjYykgfHwgbmV3IFJlZ0V4cCgnXFxiJyArIGNjICsgJ1xcZCcpLnRlc3QobG93KSB8fCBuZXcgUmVnRXhwKCdeJyArIGNjICsgJ1xcZCcpLnRlc3QobG93LnNwbGl0KCcgJykucG9wKCkgfHwgJycpKTsKICAgIG91dC5wdXNoKHsgdjogKGsgPT09ICd1JyA/ICcnIDogayArICc6JykgKyBpZCwgaWQsIGssIGgsIHNhbWUgfSk7CiAgfSkpOwogIG91dC5zb3J0KChhLCBiKSA9PiAoYi5zYW1lIC0gYS5zYW1lKSB8fCAoJ3VvcmFsJy5pbmRleE9mKGEuaykgLSAndW9yYWwnLmluZGV4T2YoYi5rKSkgfHwgYi5oIC0gYS5oKTsKICBjb25zdCB0b3AgPSBvdXQuc2xpY2UoMCwgODApOwogICQoJ2VsaXN0JykuaW5uZXJIVE1MID0gdG9wLmxlbmd0aCA/IHRvcC5tYXAoKG8pID0+IGA8YnV0dG9uIGRhdGEtdj0iJHtlc2Moby52KX0iIGNsYXNzPSIke2VwaWNrID09PSBvLnYgPyAnb24nIDogJyd9Ij48c3BhbiBjbGFzcz0iY29kZSI+JHtlc2Moby5pZCl9PC9zcGFuPjxzbWFsbCBjbGFzcz0ibXV0ZWQiIHN0eWxlPSJ3aGl0ZS1zcGFjZTpub3dyYXAiPiR7ZXNjKG5hbWVzW28ua10gfHwgby5rKX0gwrcgJHtocnMoby5oKX0ke28uc2FtZSA/ICcgwrcg4pyTINmG2YHYsyDYp9mE2K/ZiNmE2KknIDogJyd9PC9zbWFsbD48L2J1dHRvbj5gKS5qb2luKCcnKQogICAgOiAnPGRpdiBjbGFzcz0iZW1wdHkiPtmF2Kcg2YTZgtmK2Kog4oCUINis2LHZkdioINmD2YTZhdipINir2KfZhtmK2Kkg2KPZiCDZgdi22ZHZiiDYp9mE2K/ZiNmE2Kk8L2Rpdj4nOwogICQoJ2VsaXN0JykucXVlcnlTZWxlY3RvckFsbCgnW2RhdGEtdl0nKS5mb3JFYWNoKChiKSA9PiBiLm9uY2xpY2sgPSAoKSA9PiB7IGVwaWNrID0gYi5kYXRhc2V0LnY7ICQoJ2VzYXZlJykuZGlzYWJsZWQgPSBmYWxzZTsgJCgnZW1zZycpLmNsYXNzTmFtZSA9ICdtc2cgb2snOyAkKCdlbXNnJykudGV4dENvbnRlbnQgPSAn2KfYrtiq2LHYqjogJyArIGVwaWNrOyBkcmF3UGljaygpOyB9KTsKfQphc3luYyBmdW5jdGlvbiBzZW5kQ2hvaWNlKHYpIHsKICBpZiAoIWVjaGFuKSByZXR1cm47CiAgY29uc3QgciA9IGF3YWl0IGFwaSgnZXBnLWVkaXQnLCB7IHBsOiBlcGdQbCwgc2lkOiBlY2hhblswXSwgZXBnOiB2LCBuYW1lOiBlY2hhblsxXSB9KTsKICBpZiAoIXIub2spIHsgJCgnZW1zZycpLmNsYXNzTmFtZSA9ICdtc2cgYmFkJzsgJCgnZW1zZycpLnRleHRDb250ZW50ID0gci5lcnJvciB8fCAn2YXYpyDYstio2LcnOyByZXR1cm47IH0KICBlcGdQZW5kaW5nW2VwZ1BsICsgJzonICsgZWNoYW5bMF1dID0geyBpZDogci5pZCwgZXBnOiB2LCB0OiBEYXRlLm5vdygpIH07CiAgdG9hc3QodiA9PT0gJy0nID8gJ9iq2YXYp9mFOiDYqNiv2YjZhiDYr9mE2YrZhCDigJQg2KjZitiq2LfYqNmR2YIg2K7ZhNin2YQg2K/Zgtin2KbZgicgOiB2ID8gJ9iq2YXYp9mFIOKAlCDYqNmK2KrYt9io2ZHZgiDYudmE2YkgR2l0SHViINmI2KjZitmI2LXZhCDZhNmE2KrYt9io2YrZgiDYrtmE2KfZhCDYr9mC2KfYptmCJyA6ICfYsdis2Lkg2KrZhNmC2KfYptmKIOKAlCDYqNmK2KrYt9io2ZHZgiDYrtmE2KfZhCDYr9mC2KfYptmCJyk7CiAgY2xvc2VFQ2hhbigpOyBkcmF3RXBnKCk7Cn0KZnVuY3Rpb24gY2xvc2VFQ2hhbigpIHsgJCgnZXNjcmltJykuY2xhc3NMaXN0LnJlbW92ZSgnb3BlbicpOyAkKCdlZHJhd2VyJykuY2xhc3NMaXN0LnJlbW92ZSgnb3BlbicpOyBlY2hhbiA9IG51bGw7IH0KJCgnZXgyJykub25jbGljayA9ICQoJ2VzY3JpbScpLm9uY2xpY2sgPSBjbG9zZUVDaGFuOwovLyB0aGUgQW5kcm9pZCBhZG1pbiBhcHAgKG93bmVyLCA4IERlYyAyMDI2OiAiY29tcGF0aWJsZSB3aXRoIHRoZSBwaG9uZSwgd2l0aG91dCBhbnkgaXNzdWUiKTogaXRzIEJhY2sga2V5IGNsb3NlcyB3aGF0IGlzCi8vIG9wZW4gZmlyc3QsIHRoZW4gZ29lcyBiYWNrIHRvIHRoZSBkYXNoYm9hcmQsIGFuZCBvbmx5IHRoZW4gbGVhdmVzOyBwdWxsLXRvLXJlZnJlc2ggaXMgb2ZmIHdoaWxlIGEgcGFuZWwgaXMgb3Blbgp3aW5kb3cuc2F1ZGlCYWNrID0gKCkgPT4gewogIGlmICgkKCdlZHJhd2VyJykuY2xhc3NMaXN0LmNvbnRhaW5zKCdvcGVuJykpIHsgY2xvc2VFQ2hhbigpOyByZXR1cm4gdHJ1ZTsgfQogIGlmICgkKCdkcmF3ZXInKS5jbGFzc0xpc3QuY29udGFpbnMoJ29wZW4nKSkgeyBjbG9zZURyYXdlcigpOyByZXR1cm4gdHJ1ZTsgfQogIGlmIChjdXJWaWV3ICE9PSAnZGFzaCcgJiYgISQoJ2FwcCcpLmNsYXNzTGlzdC5jb250YWlucygnaGlkZScpKSB7IHZpZXcoJ2Rhc2gnKTsgc2Nyb2xsVG8oMCwgMCk7IHJldHVybiB0cnVlOyB9CiAgcmV0dXJuIGZhbHNlOwp9Owpjb25zdCBwdWxsT2JzID0gbmV3IE11dGF0aW9uT2JzZXJ2ZXIoKCkgPT4geyB0cnkgeyB3aW5kb3cuU2F1ZGlBcHAgJiYgU2F1ZGlBcHAuc2V0UHVsbCghJCgnZWRyYXdlcicpLmNsYXNzTGlzdC5jb250YWlucygnb3BlbicpICYmICEkKCdkcmF3ZXInKS5jbGFzc0xpc3QuY29udGFpbnMoJ29wZW4nKSk7IH0gY2F0Y2ggKGUpIHsgfSB9KTsKWydkcmF3ZXInLCAnZWRyYXdlciddLmZvckVhY2goKGlkKSA9PiBwdWxsT2JzLm9ic2VydmUoJChpZCksIHsgYXR0cmlidXRlczogdHJ1ZSwgYXR0cmlidXRlRmlsdGVyOiBbJ2NsYXNzJ10gfSkpOwovLyAtLS0tLS0tLS0tIHBheW1lbnQgLS0tLS0tLS0tLQphc3luYyBmdW5jdGlvbiBsb2FkUGF5KCkgewogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ3BheScpOwogICQoJ3BheS1wcmljZScpLnZhbHVlID0gci5wcmljZSB8fCAnJzsgJCgncGF5LWxpbmsnKS52YWx1ZSA9IHIubGluayB8fCAnJzsgJCgncGF5LW9uJykuY2xhc3NMaXN0LnRvZ2dsZSgnb24nLCAhIXIub24pOwogICQoJ3BheS1zdCcpLnRleHRDb250ZW50ID0gKHIub24gPyAn2LTYutmR2KfZhCcgOiAn2YXYt9mB2YonKSArIChyLmxpbmsgPyAnIMK3IFZlbm1vIEAnICsgci5saW5rLnJlcGxhY2UoL15ALywgJycpIDogJycpOwp9CiQoJ3BheS1vbicpLm9uY2xpY2sgPSAoKSA9PiAkKCdwYXktb24nKS5jbGFzc0xpc3QudG9nZ2xlKCdvbicpOwokKCdwYXktc2F2ZScpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgY29uc3QgciA9IGF3YWl0IGFwaSgncGF5JywgeyBwcmljZTogJCgncGF5LXByaWNlJykudmFsdWUudHJpbSgpLCBsaW5rOiAkKCdwYXktbGluaycpLnZhbHVlLnRyaW0oKSwgb246ICQoJ3BheS1vbicpLmNsYXNzTGlzdC5jb250YWlucygnb24nKSB9KTsKICAkKCdwYXktbXNnJykudGV4dENvbnRlbnQgPSByLm9rID8gJ9in2YbYrdmB2Lgg4pyTJyA6IChyLmVycm9yIHx8ICfYrti32KMnKTsgbG9hZFBheSgpOwp9OwovLyAtLS0tLS0tLS0tIHByb21vIGNvZGVzOiBvbmUgdXNlLCBvbmUgZGV2aWNlIC0tLS0tLS0tLS0KY29uc3QgcGNvZGUgPSAoYykgPT4gYy5yZXBsYWNlKC8oLns0fSkoLns0fSkvLCAnJDEtJDInKTsKYXN5bmMgZnVuY3Rpb24gbG9hZFByb21vcygpIHsKICBjb25zdCByID0gYXdhaXQgYXBpKCdwcm9tb3MnKTsgY29uc3QgbGlzdCA9IHIucHJvbW9zIHx8IFtdOwogIGNvbnN0IGZyZWUgPSBsaXN0LmZpbHRlcigocCkgPT4gIXAudXNlZF9ieSkubGVuZ3RoOwogICQoJ3Byb21vLW4nKS50ZXh0Q29udGVudCA9IGAke2ZyZWV9INis2KfZh9iyIMK3ICR7bGlzdC5sZW5ndGggLSBmcmVlfSDZhdiz2KrYudmF2YRgOwogICQoJ3B0YicpLmlubmVySFRNTCA9IGxpc3QubGVuZ3RoID8gbGlzdC5tYXAoKHApID0+IHsKICAgIGNvbnN0IGQgPSBwLnVzZWRfYnkgPyBkZXZzLmZpbmQoKHgpID0+IHguY29kZSA9PT0gcC51c2VkX2J5KSA6IG51bGw7CiAgICBjb25zdCBzdCA9IHAudXNlZF9ieSA/IGA8c3BhbiBjbGFzcz0ic3Qgcy1vZmYiPtmF2LPYqti52YXZhCDCtyAke2VzYyhkPy5uYW1lIHx8IHByZXR0eShwLnVzZWRfYnkpKX0gwrcg2YLYqNmEICR7YWdvKHAudXNlZF9hdCl9PC9zcGFuPmAgOiAnPHNwYW4gY2xhc3M9InN0IHMtb24iPtis2KfZh9iyPC9zcGFuPic7CiAgICByZXR1cm4gYDx0cj48dGQ+PHNwYW4gY2xhc3M9ImNvZGUiPiR7ZXNjKHBjb2RlKHAuY29kZSkpfTwvc3Bhbj48L3RkPjx0ZD4ke2VzYyhwLm5vdGUgfHwgJycpfTwvdGQ+PHRkPiR7c3R9PC90ZD4KICAgICAgPHRkIHN0eWxlPSJ0ZXh0LWFsaWduOmxlZnQiPiR7cC51c2VkX2J5ID8gJycgOiBgPGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBkYXRhLWNwPSIke2VzYyhwY29kZShwLmNvZGUpKX0iPtmG2LPYrjwvYnV0dG9uPiBgfTxidXR0b24gY2xhc3M9ImJ0biByZWQgc20iIGRhdGEtcGQ9IiR7ZXNjKHAuY29kZSl9Ij7Yrdiw2YE8L2J1dHRvbj48L3RkPjwvdHI+YDsKICB9KS5qb2luKCcnKSA6ICc8dHI+PHRkIGNvbHNwYW49IjQiIGNsYXNzPSJlbXB0eSI+2YXYpyDZgdmKINij2YPZiNin2K8g4oCUINij2LXYr9ixINij2YjZhCDZg9mI2K8g2YXZhiDZgdmI2YI8L3RkPjwvdHI+JzsKICAkKCdwdGInKS5xdWVyeVNlbGVjdG9yQWxsKCdbZGF0YS1jcF0nKS5mb3JFYWNoKChiKSA9PiBiLm9uY2xpY2sgPSAoKSA9PiB7IG5hdmlnYXRvci5jbGlwYm9hcmQ/LndyaXRlVGV4dChiLmRhdGFzZXQuY3ApOyB0b2FzdCgn2KfZhtiq2LPYrjogJyArIGIuZGF0YXNldC5jcCk7IH0pOwogICQoJ3B0YicpLnF1ZXJ5U2VsZWN0b3JBbGwoJ1tkYXRhLXBkXScpLmZvckVhY2goKGIpID0+IGIub25jbGljayA9IGFzeW5jICgpID0+IHsgaWYgKCFjb25maXJtKCfYrdiw2YEg2KfZhNmD2YjYr9ifJykpIHJldHVybjsgYXdhaXQgYXBpKCdwcm9tb19kZWxldGUnLCB7IGNvZGU6IGIuZGF0YXNldC5wZCB9KTsgbG9hZFByb21vcygpOyB9KTsKfQokKCdwZ2VuJykub25jbGljayA9IGFzeW5jICgpID0+IHsKICBjb25zdCByID0gYXdhaXQgYXBpKCdwcm9tbycsIHsgbjogKyQoJ3Bjb3VudCcpLnZhbHVlLCBub3RlOiAkKCdwbm90ZScpLnZhbHVlLnRyaW0oKSB9KTsKICBpZiAoci5vaykgeyAkKCdwbm90ZScpLnZhbHVlID0gJyc7IHRvYXN0KCfYqtmFINil2LXYr9in2LEgJyArIChyLmNvZGVzIHx8IFtdKS5sZW5ndGggKyAnINmD2YjYrycpOyBsb2FkUHJvbW9zKCk7IH0gZWxzZSB0b2FzdChyLmVycm9yIHx8ICfYrti32KMnKTsKfTsKZG9jdW1lbnQucXVlcnlTZWxlY3RvckFsbCgnLm5hdltkYXRhLXZdJykuZm9yRWFjaCgobikgPT4gbi5vbmNsaWNrID0gKCkgPT4gdmlldyhuLmRhdGFzZXQudikpOwoKYXN5bmMgZnVuY3Rpb24gbG9hZCgpIHsKICBjb25zdCByID0gYXdhaXQgYXBpKCdkZXZpY2VzJyk7CiAgaWYgKHIub2sgPT09IGZhbHNlICYmIHIuZXJyb3IpIHsgbG9jYXRpb24ucmVsb2FkKCk7IHJldHVybjsgfQogIGRldnMgPSByLmRldmljZXMgfHwgW107CiAgcmVuZGVyU3RhdHMoKTsgcmVuZGVyVGFibGUoKTsgcmVuZGVyQXR0bigpOwogIGxvYWRIZWFsdGgoKTsKfQphc3luYyBmdW5jdGlvbiBsb2FkSGVhbHRoKCkgewogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ2hlYWx0aCcpOwogIGNvbnN0IGggPSByLmhlYWx0aCB8fCBbXTsKICAkKCdobC1uJykudGV4dENvbnRlbnQgPSBoLmxlbmd0aCA/IGAke2gubGVuZ3RofSDYqtmC2LHZitixYCA6ICcnOwogICQoJ2hsJykuaW5uZXJIVE1MID0gaC5sZW5ndGggPyBoLm1hcCgoeCkgPT4gYDx0cj48dGQ+PHNwYW4gY2xhc3M9InN0ICR7eC5raW5kID09PSAnb2ZmLWFpcicgPyAncy1vbicgOiB4LmtpbmQgPT09ICdmcmVlemUnID8gJ3Mtc29vbicgOiAncy1vZmYnfSI+JHt4LmtpbmQgPT09ICdvZmYtYWlyJyA/ICfZgtmG2KfYqSDYs9mI2K/YpyDYudmG2K8g2KfZhNmF2LLZiNivJyA6IHgua2luZCA9PT0gJ2ZyZWV6ZScgPyAn2LnZhNmR2YLYqiDYp9mE2LTYp9i02KknIDogJ9iq2LPZg9mR2LEg2KjYrti32KMnfTwvc3Bhbj48L3RkPgogICAgPHRkPiR7ZXNjKHgubmFtZSB8fCBwcmV0dHkoeC5jb2RlKSl9PGJyPjxzbWFsbCBjbGFzcz0ibXV0ZWQiPiR7ZXNjKHgudmVyKX0gwrcg2YLYqNmEICR7YWdvKHgudCl9PC9zbWFsbD48L3RkPgogICAgPHRkPjxkZXRhaWxzPjxzdW1tYXJ5IGNsYXNzPSJtdXRlZCI+2KfZhNiq2YHYp9i12YrZhDwvc3VtbWFyeT48cHJlIGRpcj0ibHRyIiBzdHlsZT0id2hpdGUtc3BhY2U6cHJlLXdyYXA7Zm9udC1zaXplOjExcHg7bWF4LWhlaWdodDoyNjBweDtvdmVyZmxvdzphdXRvIj4ke2VzYyh4LmluZm8pfTwvcHJlPjwvZGV0YWlscz48L3RkPjwvdHI+YCkuam9pbignJykKICAgIDogJzx0cj48dGQgY2xhc3M9Im11dGVkIj7inJMg2YjZhNinINi52LfZhCDYudmE2Ykg2KPZiiDYrNmH2KfYsjwvdGQ+PC90cj4nOwp9CiQoJ2hsLWNscicpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7IGlmICghY29uZmlybSgn2YXYs9itINmD2YQg2KfZhNiq2YLYp9ix2YrYsdifJykpIHJldHVybjsgYXdhaXQgYXBpKCdoZWFsdGgvY2xlYXInLCB7fSk7IGxvYWRIZWFsdGgoKTsgfTsKJCgncmVmcmVzaCcpLm9uY2xpY2sgPSAoKSA9PiB7IGlmICgvU0FVREkxQWRtaW4vLnRlc3QobmF2aWdhdG9yLnVzZXJBZ2VudCkpIHJldHVybiBsb2NhdGlvbi5yZWxvYWQoKTsgUHJvbWlzZS5hbGwoW2xvYWQoKSwgY3VyVmlldyA9PT0gJ2VwZycgPyBsb2FkRXBnKCkgOiBudWxsXSkudGhlbigoKSA9PiB0b2FzdCgn2KrZhSDYp9mE2KrYrdiv2YrYqycpKTsgfTsKCmZ1bmN0aW9uIGNvdW50cygpIHsKICBjb25zdCBjID0geyBhbGw6IGRldnMubGVuZ3RoLCBvbjogMCwgd2FpdDogMCwgc29vbjogMCwgZXhwOiAwLCBvZmY6IDAsIG9ubGluZTogMCwgd2F0Y2g6IDAgfTsKICBkZXZzLmZvckVhY2goKGQpID0+IHsgY1tzdGF0ZShkKS5rXSsrOyBpZiAoaXNPbmxpbmUoZCkpIGMub25saW5lKys7IGlmIChpc1dhdGNoaW5nKGQpKSBjLndhdGNoKys7IH0pOwogIHJldHVybiBjOwp9CmZ1bmN0aW9uIHJlbmRlclN0YXRzKCkgewogIGNvbnN0IGMgPSBjb3VudHMoKTsKICBjb25zdCBTID0gW1snYWxsJywgJ9mD2YQg2KfZhNij2KzZh9iy2KknLCBjLmFsbCwgJ3ZhcigtLXQyKSddLCBbJ29ubGluZScsICfZhdiq2LXZhCDYp9mE2KLZhicsIGMub25saW5lLCAndmFyKC0tYSknXSwgWyd3YXRjaCcsICfZiti02KfZh9ivINin2YTYotmGJywgYy53YXRjaCwgJ3ZhcigtLWEpJ10sIFsnb24nLCAn2LTYutmR2KfZhCcsIGMub24gKyBjLnNvb24sICd2YXIoLS1hKSddLAogICAgWyd3YWl0JywgJ9io2KfZhtiq2LjYp9ixINin2YTYqtmB2LnZitmEJywgYy53YWl0LCAndmFyKC0tYiknXSwgWydzb29uJywgJ9mK2YbYqtmH2Yog2K7ZhNin2YQgNyDYo9mK2KfZhScsIGMuc29vbiwgJ3ZhcigtLXkpJ10sIFsnZXhwJywgJ9mF2YbYqtmH2YonLCBjLmV4cCwgJ3ZhcigtLXIpJ10sIFsnb2ZmJywgJ9mF2YjZgtmI2YEnLCBjLm9mZiwgJ3ZhcigtLXQzKSddXTsKICAkKCdzdGF0cycpLmlubmVySFRNTCA9IFMubWFwKChbaywgbCwgbiwgY29sXSkgPT4gYDxkaXYgY2xhc3M9InN0YXQiIGRhdGEtZj0iJHtrfSI+PGRpdiBjbGFzcz0ibCI+PHNwYW4gY2xhc3M9ImRvdCIgc3R5bGU9ImJhY2tncm91bmQ6JHtjb2x9Ij48L3NwYW4+JHtsfTwvZGl2PjxkaXYgY2xhc3M9Im4iPiR7bn08L2Rpdj48L2Rpdj5gKS5qb2luKCcnKTsKICBkb2N1bWVudC5xdWVyeVNlbGVjdG9yQWxsKCcuc3RhdCcpLmZvckVhY2goKHMpID0+IHMub25jbGljayA9ICgpID0+IHsgZmlsdGVyID0gcy5kYXRhc2V0LmY7IHZpZXcoJ2RldnMnKTsgcmVuZGVyVGFibGUoKTsgfSk7CiAgY29uc3QgRiA9IFtbJ2FsbCcsICfYp9mE2YPZhCddLCBbJ29ubGluZScsICfZhdiq2LXZhCDYp9mE2KLZhiddLCBbJ3dhdGNoJywgJ9mK2LTYp9mH2K8g2KfZhNii2YYnXSwgWydvbicsICfYtNi62ZHYp9mEJ10sIFsnd2FpdCcsICfYqNin2YbYqti42KfYsSDYp9mE2KrZgdi52YrZhCddLCBbJ3Nvb24nLCAn2YrZhtiq2YfZiiDZgtix2YrYqNin2YsnXSwgWydleHAnLCAn2YXZhtiq2YfZiiddLCBbJ29mZicsICfZhdmI2YLZiNmBJ11dOwogICQoJ2NoaXBzJykuaW5uZXJIVE1MID0gRi5tYXAoKFtrLCBsXSkgPT4gYDxidXR0b24gY2xhc3M9ImNoaXAke2ZpbHRlciA9PT0gayA/ICcgb24nIDogJyd9IiBkYXRhLWY9IiR7a30iPiR7bH0gPHNwYW4gY2xhc3M9InBpbGwiPiR7ayA9PT0gJ29uJyA/IGMub24gKyBjLnNvb24gOiBjW2tdfTwvc3Bhbj48L2J1dHRvbj5gKS5qb2luKCcnKTsKICBkb2N1bWVudC5xdWVyeVNlbGVjdG9yQWxsKCcuY2hpcCcpLmZvckVhY2goKGIpID0+IGIub25jbGljayA9ICgpID0+IHsgZmlsdGVyID0gYi5kYXRhc2V0LmY7IHJlbmRlclN0YXRzKCk7IHJlbmRlclRhYmxlKCk7IH0pOwp9Ci8vIHdoZXJlIGEgY29kZSB0aGF0IGlzIHN0aWxsIHdhaXRpbmcgY2FtZSBmcm9tOiB0aGUgc2l0ZSB0aGF0IG9wZW5lZCBpdCwgdGhlIG5ldHdvcmsgY29tcGFueSBhbmQgdGhlIGJyb3dzZXIKZnVuY3Rpb24gc3JjTGluZShkKSB7CiAgY29uc3QgeCA9IGQuc3JjOyBpZiAoIXgpIHJldHVybiAnJzsKICBjb25zdCB1YSA9IHgudWEgfHwgJycsIGJvdCA9IC9ib3R8Y3Jhd2x8c3BpZGVyfHByZXZpZXd8ZmFjZWJvb2tleHRlcm5hbHx3aGF0c2FwcHx0ZWxlZ3JhbXxzbGFja3xkaXNjb3JkfGN1cmx8cHl0aG9ufGdvLWh0dHB8aGVhZGxlc3N8c2Nhbi9pLnRlc3QodWEpOwogIGNvbnN0IGJyID0gL2lQaG9uZS8udGVzdCh1YSkgPyAnaVBob25lIFNhZmFyaScgOiAvaVBhZC8udGVzdCh1YSkgPyAnaVBhZCcgOiAvQW5kcm9pZC8udGVzdCh1YSkgPyAnQW5kcm9pZCcgOiAvV2luZG93cy8udGVzdCh1YSkgPyAnV2luZG93cycgOiAvTWFjaW50b3NoLy50ZXN0KHVhKSA/ICdNYWMnIDogL0xpbnV4Ly50ZXN0KHVhKSA/ICdMaW51eCcgOiB1YS5zbGljZSgwLCA0MCk7CiAgcmV0dXJuIGA8c21hbGwgc3R5bGU9ImRpc3BsYXk6YmxvY2s7Y29sb3I6JHtib3QgPyAnI2Y4NzE3MScgOiAnIzk0YTNiOCd9Ij7wn5SOICR7ZXNjKHguc2l0ZSB8fCAnPycpfSDCtyAke2VzYyh4Lm9yZyB8fCAnPycpfSR7eC5hc24gPyAnIChBUycgKyB4LmFzbiArICcpJyA6ICcnfSDCtyAke2VzYyhicil9JHtib3QgPyAnIMK3INix2YjYqNmI2KonIDogJyd9PC9zbWFsbD5gOwp9CmZ1bmN0aW9uIHJvdyhkKSB7CiAgY29uc3QgcyA9IHN0YXRlKGQpOwogIGNvbnN0IHBscyA9IChkLnBsYXlsaXN0ID8gYDxzcGFuIGNsYXNzPSJ0YWciPiR7ZXNjKGQucGxheWxpc3QpfTwvc3Bhbj5gIDogJzxzcGFuIGNsYXNzPSJtdXRlZCI+4oCUPC9zcGFuPicpICsgKGQuZXh0cmFzIHx8IFtdKS5tYXAoKHgpID0+IGA8c3BhbiBjbGFzcz0idGFnIj4rICR7ZXNjKHgpfTwvc3Bhbj5gKS5qb2luKCcnKTsKICByZXR1cm4gYDx0ciBkYXRhLWM9IiR7ZXNjKGQuY29kZSl9Ij48dGQ+PHNwYW4gY2xhc3M9ImNvZGUiPiR7cHJldHR5KGVzYyhkLmNvZGUpKX08L3NwYW4+PC90ZD4KICAgIDx0ZCBjbGFzcz0id2hvIj48Yj4ke2QubmFtZSA/IGVzYyhkLm5hbWUpIDogJzxzcGFuIGNsYXNzPSJtdXRlZCI+2KjYr9mI2YYg2KfYs9mFPC9zcGFuPid9PC9iPjxzbWFsbD4ke2VzYyhkLm1vZGVsIHx8ICcnKX08L3NtYWxsPiR7d2hlcmUoZCl9JHt3YXRjaGluZyhkKX0ke3NyY0xpbmUoZCl9PC90ZD4KICAgIDx0ZD4ke3Bsc30ke2QudG9rID8gKGQucHJpdl9zZWVuICYmIERhdGUubm93KCkgLSBkLnByaXZfc2VlbiA8IDg2NDAwMDAwID8gJzxzcGFuIGNsYXNzPSJ0YWciIHN0eWxlPSJjb2xvcjojMjJjNTVlIj7wn5SSINi02LrZkdin2YQg2LnZhNmJINin2YTYsdin2KjYtyDYp9mE2K7Yp9i1IOKckzwvc3Bhbj4nIDogJzxzcGFuIGNsYXNzPSJ0YWciPvCflJIg2K7Yp9i1IMK3INmE2LPYpyDZhdinINin2LPYqti52YXZhNmHPC9zcGFuPicpIDogJyd9JHtkLmhhc192cG4gPyAnPHNwYW4gY2xhc3M9InRhZyI+8J+boSBWUE48L3NwYW4+JyA6ICcnfSR7ZC5oYXNfY2FtcyA/ICc8c3BhbiBjbGFzcz0idGFnIj7wn4+gINmD2KfZhdmK2LHYp9iqPC9zcGFuPicgOiAnJ30ke2QucHJvbW8gPyAnPHNwYW4gY2xhc3M9InRhZyI+JyArIChkLnByb21vLnN0YXJ0c1dpdGgoJ1BBSUQnKSA/ICfwn5KzINiv2YHYuScgOiAn8J+OnyAnICsgZXNjKGQucHJvbW8ucmVwbGFjZSgvKC57NH0pKC57NH0pLywgJyQxLSQyJykpKSArICc8L3NwYW4+JyA6ICcnfTwvdGQ+PHRkPjxzcGFuIGNsYXNzPSJzdCBzLSR7cy5rfSI+JHtpc09ubGluZShkKSA/ICc8c3BhbiBjbGFzcz0ib25saW5lIj48L3NwYW4+JyA6ICcnfSR7cy50fTwvc3Bhbj48L3RkPgogICAgPHRkIGNsYXNzPSJoaWRlLW0gbXV0ZWQiPiR7YWdvKGQuc2Vlbil9PC90ZD48dGQgY2xhc3M9ImhpZGUtbSBtdXRlZCI+JHtkYXkoZC5leHBpcmVzKSB8fCAn4oCUJ308L3RkPjwvdHI+YDsKfQpmdW5jdGlvbiBiaW5kUm93cyh0YikgeyB0Yi5xdWVyeVNlbGVjdG9yQWxsKCd0cltkYXRhLWNdJykuZm9yRWFjaCgodHIpID0+IHRyLm9uY2xpY2sgPSAoKSA9PiBvcGVuRHJhd2VyKHRyLmRhdGFzZXQuYykpOyB9CmZ1bmN0aW9uIHJlbmRlclRhYmxlKCkgewogIGNvbnN0IHEgPSAkKCdxJykudmFsdWUudHJpbSgpLnRvTG93ZXJDYXNlKCkucmVwbGFjZSgvXHMvZywgJycpOwogIGNvbnN0IGxpc3QgPSBkZXZzLmZpbHRlcigoZCkgPT4gewogICAgY29uc3QgayA9IHN0YXRlKGQpLms7CiAgICBpZiAoZmlsdGVyID09PSAnd2F0Y2gnID8gIWlzV2F0Y2hpbmcoZCkgOiBmaWx0ZXIgPT09ICdvbmxpbmUnID8gIWlzT25saW5lKGQpIDogZmlsdGVyID09PSAnb24nID8gIShrID09PSAnb24nIHx8IGsgPT09ICdzb29uJykgOiBmaWx0ZXIgIT09ICdhbGwnICYmIGsgIT09IGZpbHRlcikgcmV0dXJuIGZhbHNlOwogICAgaWYgKCFxKSByZXR1cm4gdHJ1ZTsKICAgIHJldHVybiBbZC5jb2RlLCBkLm5hbWUsIGQucGxheWxpc3QsIGQubW9kZWwsIGQubm93X3RpdGxlLCAuLi4oZC5leHRyYXMgfHwgW10pXS5zb21lKCh2KSA9PiBTdHJpbmcodiB8fCAnJykudG9Mb3dlckNhc2UoKS5yZXBsYWNlKC9ccy9nLCAnJykuaW5jbHVkZXMocSkpOwogIH0pOwogIC8vIGRldmljZXMgb2Ygb25lIGdyb3VwICh0aGUgZmllbGQgItin2YTZhdis2YXZiNi52KkiKSBhcmUgc2hvd24gdG9nZXRoZXI6IHRoZXkgc2hhcmUgZmF2b3JpdGVzIGFuZCBjb250aW51ZSB3YXRjaGluZwogIGNvbnN0IGdycCA9IG5ldyBNYXAoKSwgbG9vc2UgPSBbXTsKICBsaXN0LmZvckVhY2goKGQpID0+IHsgY29uc3QgayA9IFN0cmluZyhkLmdycCB8fCAnJykudHJpbSgpLnRvTG93ZXJDYXNlKCk7IGlmICghaykgbG9vc2UucHVzaChkKTsgZWxzZSB7IGlmICghZ3JwLmhhcyhrKSkgZ3JwLnNldChrLCBbXSk7IGdycC5nZXQoaykucHVzaChkKTsgfSB9KTsKICBjb25zdCBwYXJ0cyA9IFtdOwogIFsuLi5ncnAuZW50cmllcygpXS5zb3J0KChhLCBiKSA9PiBhWzBdLmxvY2FsZUNvbXBhcmUoYlswXSkpLmZvckVhY2goKFtrLCBkc10pID0+IHsKICAgIHBhcnRzLnB1c2goYDx0ciBjbGFzcz0iZ3JwIj48dGQgY29sc3Bhbj0iNiI+8J+RpSAke2VzYyhkc1swXS5ncnApfSA8c21hbGwgY2xhc3M9Im11dGVkIj7CtyAke2RzLmxlbmd0aH0gJHtkcy5sZW5ndGggPiAxID8gJ9ij2KzZh9iy2Kkgwrcg2KfZhNmF2YHYttmE2Kkg2YjYpdmD2YXYp9mEINin2YTZhdi02KfZh9iv2Kkg2YXYqtiy2KfZhdmG2Kkg2KjZitmG2YfZhScgOiAn2KzZh9in2LInfTwvc21hbGw+PC90ZD48L3RyPmAgKyBkcy5tYXAocm93KS5qb2luKCcnKSk7CiAgfSk7CiAgaWYgKGxvb3NlLmxlbmd0aCkgcGFydHMucHVzaCgoZ3JwLnNpemUgPyBgPHRyIGNsYXNzPSJncnAiPjx0ZCBjb2xzcGFuPSI2Ij7YqNiv2YjZhiDZhdis2YXZiNi52KkgPHNtYWxsIGNsYXNzPSJtdXRlZCI+wrcg2YXYpyDYqNiq2KrYstin2YXZhiAo2K3YtyDZhdis2YXZiNi52Kkg2KjYrtin2YbYqSAi2KfZhNmF2KzZhdmI2LnYqSIpPC9zbWFsbD48L3RkPjwvdHI+YCA6ICcnKSArIGxvb3NlLm1hcChyb3cpLmpvaW4oJycpKTsKICAkKCd0YicpLmlubmVySFRNTCA9IGxpc3QubGVuZ3RoID8gcGFydHMuam9pbignJykgOiBgPHRyPjx0ZCBjb2xzcGFuPSI2IiBjbGFzcz0iZW1wdHkiPtmF2Kcg2YHZiiDYo9is2YfYstipINmH2YjZhjwvdGQ+PC90cj5gOwogIGJpbmRSb3dzKCQoJ3RiJykpOwp9CiQoJ3EnKS5vbmlucHV0ID0gcmVuZGVyVGFibGU7CmZ1bmN0aW9uIHJlbmRlckF0dG4oKSB7CiAgY29uc3Qgb3JkZXIgPSB7IHdhaXQ6IDAsIHNvb246IDEsIGV4cDogMiB9OwogIGNvbnN0IGxpc3QgPSBkZXZzLmZpbHRlcigoZCkgPT4gc3RhdGUoZCkuayBpbiBvcmRlcikuc29ydCgoYSwgYikgPT4gb3JkZXJbc3RhdGUoYSkua10gLSBvcmRlcltzdGF0ZShiKS5rXSk7CiAgJCgnYXR0bi1uJykudGV4dENvbnRlbnQgPSBsaXN0Lmxlbmd0aCA/IGAke2xpc3QubGVuZ3RofSDYrNmH2KfYsmAgOiAnJzsKICAkKCdhdHRuJykuaW5uZXJIVE1MID0gbGlzdC5sZW5ndGggPyBsaXN0Lm1hcChyb3cpLmpvaW4oJycpIDogYDx0cj48dGQgY2xhc3M9ImVtcHR5Ij7Zg9mEINi02Yog2KrZhdin2YUg4pyTIOKAlCDZhdinINmB2Yog2KPYrNmH2LLYqSDYqNin2YbYqti42KfYsSDYo9mIINmF2YbYqtmH2YrYqTwvdGQ+PC90cj5gOwogIGJpbmRSb3dzKCQoJ2F0dG4nKSk7Cn0KCi8vIC0tLS0tLS0tLS0gZHJhd2VyIC0tLS0tLS0tLS0KZnVuY3Rpb24gb3BlbkRyYXdlcihjb2RlKSB7CiAgZWRpdGluZyA9IGNvZGUgPyBkZXZzLmZpbmQoKHgpID0+IHguY29kZSA9PT0gY29kZSkgOiBudWxsOwogIGNvbnN0IGQgPSBlZGl0aW5nIHx8IHt9OwogICQoJ2R0JykudGV4dENvbnRlbnQgPSBlZGl0aW5nID8gKGQubmFtZSB8fCAn2KzZh9in2LIgJyArIHByZXR0eShkLmNvZGUpKSA6ICfYrNmH2KfYsiDYrNiv2YrYryc7CiAgJCgnZHN1YicpLmlubmVySFRNTCA9IGVkaXRpbmcgPyBgPHNwYW4gY2xhc3M9ImNvZGUiPiR7cHJldHR5KGVzYyhkLmNvZGUpKX08L3NwYW4+IMK3ICR7ZXNjKGQubW9kZWwgfHwgJycpfSDCtyDYotiu2LEg2LjZh9mI2LEgJHthZ28oZC5zZWVuKX0ke3dhdGNoaW5nKGQpID8gJzxicj4nICsgd2F0Y2hpbmcoZCkgOiAnJ31gIDogJ9in2YPYqtioINin2YTZg9mI2K8g2KfZhNmE2Yog2LjYp9mH2LEg2LnZhNmJINi02KfYtNipINin2YTYstio2YjZhic7CiAgJCgnY29kZScpLnZhbHVlID0gZC5jb2RlID8gcHJldHR5KGQuY29kZSkgOiAnJzsgJCgnY29kZScpLmRpc2FibGVkID0gZmFsc2U7CiAgJCgnbmFtZScpLnZhbHVlID0gZC5uYW1lIHx8ICcnOyAkKCd3bmFtZScpLnZhbHVlID0gZC53ZWxjb21lIHx8ICcnOyAkKCdncnAnKS52YWx1ZSA9IGQuZ3JwIHx8ICcnOyAkKCdwbCcpLnZhbHVlID0gZC5wbGF5bGlzdCB8fCBwbGF5bGlzdHNbMF0gfHwgJyc7CiAgJCgndScpLnZhbHVlID0gJyc7ICQoJ3AnKS52YWx1ZSA9ICcnOyAkKCdleCcpLnZhbHVlID0gZGF5KGQuZXhwaXJlcyk7CiAgJCgnbGhpbnQnKS50ZXh0Q29udGVudCA9IGQuaGFzX2xvZ2luID8gJ9in2YTZitmI2LLYsSDZhdit2YHZiNi4INmI2YXYtNmB2ZHYsS4g2KfZg9iq2Kgg2YrZiNiy2LEg2YjYqNin2LPZiNmI2LHYryDYrNiv2KfYryDYqNizINil2LDYpyDYqNiv2YMg2KrYutmK2ZHYsdmH2YUuJyA6ICfYp9mD2KrYqCDYp9mE2YrZiNiy2LEg2YjYp9mE2KjYp9iz2YjZiNix2K8g2KrYqNi5INin2YTZgCBwbGF5bGlzdC4nOwogICQoJ2FjdCcpLmNsYXNzTGlzdC50b2dnbGUoJ29uJywgZWRpdGluZyA/ICEhZC5hY3RpdmUgOiB0cnVlKTsKICAkKCdkZWwnKS5jbGFzc0xpc3QudG9nZ2xlKCdoaWRlJywgIWVkaXRpbmcpOyAkKCd4c2VjJykuY2xhc3NMaXN0LnRvZ2dsZSgnaGlkZScsICFlZGl0aW5nKTsgJCgndnNlYycpLmNsYXNzTGlzdC50b2dnbGUoJ2hpZGUnLCAhZWRpdGluZyk7ICQoJ2NzZWMnKS5jbGFzc0xpc3QudG9nZ2xlKCdoaWRlJywgIWVkaXRpbmcpOyBjZHJhdyhkLmhhc19jYW1zKTsKICAkKCd2Y29uZicpLnZhbHVlID0gJyc7IHZkcmF3KGQuaGFzX3Zwbik7ICQoJ2xzZWMnKS5jbGFzc0xpc3QudG9nZ2xlKCdoaWRlJywgIWVkaXRpbmcgfHwgIVBSSVZBVEVfTElOS1MpOyBsZHJhdyhkLnRvayk7CiAgcmVuZGVyRXh0cmFzKCk7ICQoJ3NtJykudGV4dENvbnRlbnQgPSAnJzsKICAkKCdzY3JpbScpLmNsYXNzTGlzdC5hZGQoJ29wZW4nKTsgJCgnZHJhd2VyJykuY2xhc3NMaXN0LmFkZCgnb3BlbicpOwogIHNldFRpbWVvdXQoKCkgPT4gKGVkaXRpbmcgPyAkKCduYW1lJykgOiAkKCdjb2RlJykpLmZvY3VzKCksIDI1MCk7Cn0KZnVuY3Rpb24gY2xvc2VEcmF3ZXIoKSB7ICQoJ3NjcmltJykuY2xhc3NMaXN0LnJlbW92ZSgnb3BlbicpOyAkKCdkcmF3ZXInKS5jbGFzc0xpc3QucmVtb3ZlKCdvcGVuJyk7IGVkaXRpbmcgPSBudWxsOyB9CiQoJ2FkZCcpLm9uY2xpY2sgPSAoKSA9PiBvcGVuRHJhd2VyKG51bGwpOwokKCdkeCcpLm9uY2xpY2sgPSAkKCdjYW5jZWwnKS5vbmNsaWNrID0gJCgnc2NyaW0nKS5vbmNsaWNrID0gY2xvc2VEcmF3ZXI7CmRvY3VtZW50LmFkZEV2ZW50TGlzdGVuZXIoJ2tleWRvd24nLCAoZSkgPT4geyBpZiAoZS5rZXkgPT09ICdFc2NhcGUnKSB7IGNsb3NlRHJhd2VyKCk7IGNsb3NlRUNoYW4oKTsgfSB9KTsKJCgnYWN0Jykub25jbGljayA9ICgpID0+ICQoJ2FjdCcpLmNsYXNzTGlzdC50b2dnbGUoJ29uJyk7CmRvY3VtZW50LnF1ZXJ5U2VsZWN0b3JBbGwoJ1tkYXRhLWFkZF0nKS5mb3JFYWNoKChiKSA9PiBiLm9uY2xpY2sgPSAoKSA9PiB7CiAgY29uc3QgbiA9ICtiLmRhdGFzZXQuYWRkOwogIGlmICghbikgeyAkKCdleCcpLnZhbHVlID0gJyc7IHJldHVybjsgfQogIGNvbnN0IGN1ciA9ICQoJ2V4JykudmFsdWUgPyBEYXRlLnBhcnNlKCQoJ2V4JykudmFsdWUpIDogMDsKICAkKCdleCcpLnZhbHVlID0gZGF5KE1hdGgubWF4KGN1ciwgRGF0ZS5ub3coKSkgKyBuICogREFZKTsKfSk7CmZ1bmN0aW9uIHJlbmRlckV4dHJhcygpIHsKICBjb25zdCB4cyA9IGVkaXRpbmc/LmV4dHJhcyB8fCBbXTsKICAkKCd4bGlzdCcpLmlubmVySFRNTCA9IHhzLmxlbmd0aCA/IHhzLm1hcCgoeCkgPT4gYDxkaXYgY2xhc3M9InhsIj48c3BhbiBjbGFzcz0idGFnIj4ke2VzYyh4KX08L3NwYW4+PGJ1dHRvbiBjbGFzcz0iYnRuIHJlZCBzbSIgZGF0YS14PSIke2VzYyh4KX0iPti02YrZhDwvYnV0dG9uPjwvZGl2PmApLmpvaW4oJycpIDogJzxkaXYgY2xhc3M9Im11dGVkIiBzdHlsZT0iZm9udC1zaXplOjEzcHgiPtmF2Kcg2YHZiiBwbGF5bGlzdHMg2KXYttin2YHZitipLjwvZGl2Pic7CiAgJCgneGxpc3QnKS5xdWVyeVNlbGVjdG9yQWxsKCdbZGF0YS14XScpLmZvckVhY2goKGIpID0+IGIub25jbGljayA9IGFzeW5jICgpID0+IHsKICAgIGlmICghY29uZmlybShg2LTZitmEICR7Yi5kYXRhc2V0Lnh9INmF2YYg2YfYsNinINin2YTYrNmH2KfYstifYCkpIHJldHVybjsKICAgIGF3YWl0IGFwaSgnZXh0cmEnLCB7IGNvZGU6IGVkaXRpbmcuY29kZSwgcGxheWxpc3Q6IGIuZGF0YXNldC54LCByZW1vdmU6IHRydWUgfSk7CiAgICBhd2FpdCByZWxvYWRFZGl0aW5nKCk7IHRvYXN0KCfYp9mG2LTYp9mE2KonKTsKICB9KTsKfQphc3luYyBmdW5jdGlvbiByZWxvYWRFZGl0aW5nKCkgeyBjb25zdCBjID0gZWRpdGluZz8uY29kZTsgYXdhaXQgbG9hZCgpOyBpZiAoYykgeyBlZGl0aW5nID0gZGV2cy5maW5kKCh4KSA9PiB4LmNvZGUgPT09IGMpOyByZW5kZXJFeHRyYXMoKTsgfSB9CiQoJ3hhZGQnKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGlmICghZWRpdGluZykgcmV0dXJuOwogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ2V4dHJhJywgeyBjb2RlOiBlZGl0aW5nLmNvZGUsIHBsYXlsaXN0OiAkKCd4cGwnKS52YWx1ZSwgdXNlcjogJCgneHUnKS52YWx1ZSwgcGFzczogJCgneHAnKS52YWx1ZSB9KTsKICBpZiAoci5vaykgeyAkKCd4dScpLnZhbHVlID0gJyc7ICQoJ3hwJykudmFsdWUgPSAnJzsgYXdhaXQgcmVsb2FkRWRpdGluZygpOyB0b2FzdCgn2KfZhti22KfZgdiqIOKckyDigJQg2K7ZhNmKINin2YTYstio2YjZhiDZitmD2KjYsyBSZWxvYWQnKTsgfQogIGVsc2UgJCgnc20nKS5pbm5lckhUTUwgPSBgPHNwYW4gY2xhc3M9ImJhZCI+JHtlc2Moci5lcnJvcil9PC9zcGFuPmA7Cn07Ci8vIHNob3duIG9uY2UgdGhlIFRWIGFwcCB0aGF0IHJlYWRzIGEgcHJpdmF0ZSBsaW5rICgxLjAuMjEwKSBpcyBvdXQ6IGJlZm9yZSBpdCwgdGhlIGFwcCB3b3VsZCBsb3NlIGl0cyBndWlkZQpjb25zdCBQUklWQVRFX0xJTktTID0gdHJ1ZTsKaWYgKFBSSVZBVEVfTElOS1MpICQoJ2xhbGwnKS5jbGFzc0xpc3QucmVtb3ZlKCdoaWRlJyk7Ci8vIHRoZSBhZG1pbiBhcHAgKG93bmVyLCA4IERlYyAyMDI2OiAid2h5IG5vIHJlZnJlc2ggYnV0dG9uIGluIHRoZSBhZG1pbiBhcHAiKTog4p+zIHJlbG9hZHMgZXZlcnl0aGluZyB0aGVyZSwgYW5kIGEgbmV3ZXIKLy8gcHVibGlzaGVkIGFwcCBzaG93cyBpdHMgb3duIGJ1dHRvbgpjb25zdCBJTl9BUFAgPSAvU0FVREkxQWRtaW4vLnRlc3QobmF2aWdhdG9yLnVzZXJBZ2VudCk7CmlmIChJTl9BUFAgJiYgd2luZG93LlNhdWRpQXBwICYmIFNhdWRpQXBwLnZlcnNpb24pIHsKICBmZXRjaCgnaHR0cHM6Ly9hcGkuZ2l0aHViLmNvbS9yZXBvcy9TYXVkaTIzNzIzL1VuaWZpZWQtTUVOQS1FUEcvcmVsZWFzZXMvdGFncy9zYXVkaS1hZG1pbicsIHsgY2FjaGU6ICduby1zdG9yZScgfSkudGhlbigocikgPT4gci5qc29uKCkpLnRoZW4oKGopID0+IHsKICAgIGNvbnN0IG0gPSBTdHJpbmcoai5ib2R5IHx8ICcnKS5tYXRjaCgvdmVyc2lvbkNvZGU9KFxkKykvKTsKICAgIGlmIChtICYmICttWzFdID4gU2F1ZGlBcHAudmVyc2lvbigpKSAkKCdhcHBuZXcnKS5jbGFzc0xpc3QucmVtb3ZlKCdoaWRlJyk7CiAgfSkuY2F0Y2goKCkgPT4geyB9KTsKfQovLyBhIHByaXZhdGUgbGluayBmb3IgdGhlIGRldmljZSAob3duZXIsIDggRGVjIDIwMjYpOiBtYWRlLCByZW5ld2VkIG9yIHRha2VuIG9mZiB3aXRoIG9uZSBjbGljawpjb25zdCBsZHJhdyA9ICh0b2spID0+IHsKICBjb25zdCBwcyA9IGVkaXRpbmcgJiYgZWRpdGluZy5wcml2X3NlZW47CiAgJCgnbHN0YXRlJykuaW5uZXJIVE1MID0gdG9rID8gKHBzICYmIERhdGUubm93KCkgLSBwcyA8IDg2NDAwMDAwID8gYDxzcGFuIGNsYXNzPSJvayI+8J+UkiDYtNi62ZHYp9mEINi52YTZiSDYp9mE2LHYp9io2Lcg2KfZhNiu2KfYtSDinJM8L3NwYW4+IDxzcGFuIGNsYXNzPSJtdXRlZCI+2KLYrtixINmF2LHYqSAke25ldyBEYXRlKHBzKS50b0xvY2FsZVN0cmluZygpfTwvc3Bhbj48YnI+YCA6ICc8c3BhbiBjbGFzcz0ibXV0ZWQiPvCflJIg2LnZhtiv2Ycg2LHYp9io2Lcg2K7Yp9i12Iwg2KjYsyDZhNiz2Kcg2YXYpyDYp9iz2KrYudmF2YTZhyAo2KjZitiz2KrYudmF2YTZhyDZhNmF2Kcg2YrZg9mI2YYg2KrYt9io2YrZgtmHIDEuMC4yMjYg2KPZiCDYo9it2K/YqyDZiNmK2YHYqtit2YcpPC9zcGFuPjxicj4nKSArIGA8c3BhbiBjbGFzcz0ib2siPtin2YTYsdin2KjYtzo8L3NwYW4+PGJyPjxzcGFuIGNsYXNzPSJjb2RlIiBzdHlsZT0id2hpdGUtc3BhY2U6bm9ybWFsO3dvcmQtYnJlYWs6YnJlYWstYWxsO2ZvbnQtc2l6ZToxMnB4Ij4ke2VzYyhsb2NhdGlvbi5vcmlnaW4pfS9yLyR7ZXNjKHRvayl9L+KApjwvc3Bhbj5gCiAgICA6ICc8c3BhbiBjbGFzcz0ibXV0ZWQiPtio2YrYs9iq2LnZhdmEINin2YTYsdin2KjYtyDYp9mE2LnYp9mFPC9zcGFuPic7CiAgJCgnbG9mZicpLmNsYXNzTGlzdC50b2dnbGUoJ2hpZGUnLCAhdG9rKTsgJCgnbG5ldycpLnRleHRDb250ZW50ID0gdG9rID8gJ9ix2KfYqNi3INis2K/ZitivICjZitiz2YPZkdixINin2YTZgtiv2YrZhSknIDogJ9in2LnZhdmE2Ycg2LHYp9io2Lcg2K7Yp9i1JzsKfTsKJCgnbG5ldycpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgaWYgKCFlZGl0aW5nKSByZXR1cm47CiAgaWYgKGVkaXRpbmcudG9rICYmICFjb25maXJtKCfYsdin2KjYtyDYrNiv2YrYr9ifINin2YTZgtiv2YrZhSDYqNmK2YjZgtmBINmB2YjYsdin2YvYjCDZiNin2YTYrNmH2KfYsiDYqNmK2KfYrtivINin2YTYrNiv2YrYryDYo9mI2YQg2YXYpyDZitmB2KrYrSDYp9mE2KrYt9io2YrZgi4nKSkgcmV0dXJuOwogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ2xpbmsnLCB7IGNvZGU6IGVkaXRpbmcuY29kZSwgYWN0aW9uOiAnbmV3JyB9KTsKICBpZiAoIXIub2spIHJldHVybiB0b2FzdChyLmVycm9yIHx8ICfZhdinINiy2KjYtycpOwogIGF3YWl0IHJlbG9hZEVkaXRpbmcoKTsgbGRyYXcoZWRpdGluZyAmJiBlZGl0aW5nLnRvayk7IHRvYXN0KCfYqtmF2KfZhSDwn5SSIOKAlCDYrtmE2Yog2KfZhNiy2KjZiNmGINmK2YPYqNizIFJlbG9hZCDYo9mIINmK2YHYqtitINin2YTYqti32KjZitmCINmF2YYg2KzYr9mK2K8nKTsKfTsKJCgnbG9mZicpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgaWYgKCFlZGl0aW5nIHx8ICFjb25maXJtKCfYqtix2KzZkdi5INmH2LDYpyDYp9mE2KzZh9in2LIg2YTZhNix2KfYqNi3INin2YTYudin2YXYnycpKSByZXR1cm47CiAgY29uc3QgciA9IGF3YWl0IGFwaSgnbGluaycsIHsgY29kZTogZWRpdGluZy5jb2RlLCBhY3Rpb246ICdvZmYnIH0pOwogIGlmICghci5vaykgcmV0dXJuIHRvYXN0KHIuZXJyb3IgfHwgJ9mF2Kcg2LLYqNi3Jyk7CiAgYXdhaXQgcmVsb2FkRWRpdGluZygpOyBsZHJhdyhlZGl0aW5nICYmIGVkaXRpbmcudG9rKTsgdG9hc3QoJ9ix2KzYuSDZhNmE2LHYp9io2Lcg2KfZhNi52KfZhScpOwp9OwokKCdsYWxsJykub25jbGljayA9IGFzeW5jICgpID0+IHsKICBjb25zdCBsZWZ0ID0gZGV2cy5maWx0ZXIoKGQpID0+ICFkLnRvaykubGVuZ3RoOwogIGlmICghbGVmdCkgcmV0dXJuIHRvYXN0KCfZg9mEINin2YTYo9is2YfYstipINi52YbYr9mH2Kcg2LHYp9io2Lcg2K7Yp9i1IOKckycpOwogIGlmICghY29uZmlybShg2KPYudmF2YQg2LHYp9io2Lcg2K7Yp9i1INmE2YAgJHtsZWZ0fSDYrNmH2KfYstifINmD2YQg2KzZh9in2LIg2KjZitin2K7YryDYsdin2KjYt9mHINmE2YXYpyDZitmD2YjZhiDYqti32KjZitmC2YcgMS4wLjIyNiDYo9mIINij2K3Yr9irICjYqNmK2KrYrdiv2ZHYqyDZhNit2KfZhNmHKdiMINmI2YXYpyDYqNmK2LbZiti5INi52YbYr9mHINmI2YTYpyDYpdi02Yo6INin2YTZhdmB2LbZhNipINmI2KrZg9mF2YTYqSDYp9mE2YXYtNin2YfYr9ipINmI2KfZhNiv2YTZitmEINio2YrYttmE2ZHZiNinLmApKSByZXR1cm47CiAgY29uc3QgciA9IGF3YWl0IGFwaSgnbGluaycsIHsgY29kZTogJ2FsbCcsIGFjdGlvbjogJ25ldycgfSk7CiAgaWYgKCFyLm9rKSByZXR1cm4gdG9hc3Qoci5lcnJvciB8fCAn2YXYpyDYstio2LcnKTsKICBhd2FpdCBsb2FkKCk7IHRvYXN0KGDYqtmF2KfZhSDwn5SSIOKAlCAke09iamVjdC5rZXlzKHIuZG9uZSB8fCB7fSkubGVuZ3RofSDYrNmH2KfYsiDYtdin2LEg2KXZhNmH2YUg2LHZiNin2KjYtyDYrtin2LXYqWApOwp9OwovLyBQcm90b24gb25seSAob3duZXIsIDExIE5vdiAyMDI2KTogcGFzdGUgdGhlIGRldmljZSdzIG93biBQcm90b24gV2lyZUd1YXJkIGZpbGUsIG9yIHRha2UgaXQgb2ZmCmNvbnN0IHZkcmF3ID0gKG9uKSA9PiB7CiAgJCgndnN0YXRlJykuaW5uZXJIVE1MID0gb24gPyAnPHNwYW4gY2xhc3M9Im9rIj7wn5uhINmH2LDYpyDYp9mE2KzZh9in2LIg2LnZhtiv2YcgVlBOIOKAlCDYqNmK2LjZh9ix2YTZhyDYstixIFZQTiBPTi9PRkY8L3NwYW4+JyA6ICc8c3BhbiBjbGFzcz0ibXV0ZWQiPtmF2Kcg2YHZiiBWUE4g2YTZh9iw2Kcg2KfZhNis2YfYp9iyICjZhdinINio2YrYuNmH2LHZhNmHINij2Yog2K7Zitin2LEgVlBOKTwvc3Bhbj4nOwogICQoJ3ZkZWwnKS5jbGFzc0xpc3QudG9nZ2xlKCdoaWRlJywgIW9uKTsKfTsKJCgndndhcnAnKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGlmICghZWRpdGluZykgcmV0dXJuOwogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ3ZwbicsIHsgY29kZTogZWRpdGluZy5jb2RlLCBjb25mOiAnV0FSUCcgfSk7CiAgaWYgKHIub2spIHsgYXdhaXQgcmVsb2FkRWRpdGluZygpOyB2ZHJhdyhlZGl0aW5nLmhhc192cG4pOyB0b2FzdCgnV0FSUCDYp9mG2K3Zgdi4IOKAlCDYrtmE2Yog2KfZhNiy2KjZiNmGINmK2LPZg9mR2LEg2KfZhNiq2LfYqNmK2YIg2YjZitmB2KrYrdmHJyk7IH0KICBlbHNlICQoJ3NtJykuaW5uZXJIVE1MID0gYDxzcGFuIGNsYXNzPSJiYWQiPiR7ZXNjKHIuZXJyb3IpfTwvc3Bhbj5gOwp9OwokKCd2c2F2ZScpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgaWYgKCFlZGl0aW5nKSByZXR1cm47CiAgY29uc3QgciA9IGF3YWl0IGFwaSgndnBuJywgeyBjb2RlOiBlZGl0aW5nLmNvZGUsIGNvbmY6ICQoJ3Zjb25mJykudmFsdWUgfSk7CiAgaWYgKHIub2spIHsgJCgndmNvbmYnKS52YWx1ZSA9ICcnOyBhd2FpdCByZWxvYWRFZGl0aW5nKCk7IHZkcmF3KGVkaXRpbmcuaGFzX3Zwbik7IHRvYXN0KCdWUE4g2KfZhtit2YHYuCDigJQg2K7ZhNmKINin2YTYstio2YjZhiDZitmD2KjYsyBSZWxvYWQnKTsgfQogIGVsc2UgJCgnc20nKS5pbm5lckhUTUwgPSBgPHNwYW4gY2xhc3M9ImJhZCI+JHtlc2Moci5lcnJvcil9PC9zcGFuPmA7Cn07CmNvbnN0IGNkcmF3ID0gKG9uKSA9PiB7CiAgJCgnY3N0YXRlJykuaW5uZXJIVE1MID0gb24gPyAnPHNwYW4gY2xhc3M9Im9rIj7wn4+gINmH2LDYpyDYp9mE2KzZh9in2LIg2LnZhtiv2Ycg2YPYp9mF2YrYsdin2Kog4oCUINio2YrYuNmH2LHZhNmHINiy2LEgTGl2ZSBIb21lPC9zcGFuPiA8c3BhbiBjbGFzcz0ibXV0ZWQiPijZgdin2LbZiiA9INio2YrYttmEINiy2Yog2YXYpyDZh9mI2Jsg2KfZhNio2KfYs9mI2LHYryDYqNmK2YbZg9iq2Kgg2KjYsyDYpdiw2Kcg2KjYr9mDINiq2LrZitmR2LHZhyk8L3NwYW4+JyA6ICc8c3BhbiBjbGFzcz0ibXV0ZWQiPtmF2Kcg2YHZiiDZg9in2YXZitix2KfYqiDZhNmH2LDYpyDYp9mE2KzZh9in2LI8L3NwYW4+JzsKICAkKCdjZGVsJykuY2xhc3NMaXN0LnRvZ2dsZSgnaGlkZScsICFvbik7ICQoJ2NwYXNzJykudmFsdWUgPSAnJzsKfTsKJCgnY3NhdmUnKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGlmICghZWRpdGluZykgcmV0dXJuOwogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ2NhbXMnLCB7IGNvZGU6IGVkaXRpbmcuY29kZSwgaG9zdDogJCgnY2hvc3QnKS52YWx1ZSwgcnBvcnQ6ICQoJ2NycG9ydCcpLnZhbHVlLCBzbjogJCgnY3NuJykudmFsdWUsIHVzZXI6ICQoJ2N1c2VyJykudmFsdWUsIHBhc3M6ICQoJ2NwYXNzJykudmFsdWUsIGNoOiAkKCdjY2gnKS52YWx1ZSB9KTsKICBpZiAoci5vaykgeyAkKCdjaG9zdCcpLnZhbHVlID0gJyc7ICQoJ2NycG9ydCcpLnZhbHVlID0gJyc7ICQoJ2NzbicpLnZhbHVlID0gJyc7ICQoJ2N1c2VyJykudmFsdWUgPSAnJzsgJCgnY2NoJykudmFsdWUgPSAnJzsgYXdhaXQgcmVsb2FkRWRpdGluZygpOyBjZHJhdyhlZGl0aW5nLmhhc19jYW1zKTsgdG9hc3QoJ9in2YTZg9in2YXZitix2KfYqiDYp9mG2K3Zgdi42Kog4oCUINiu2YTZiiDYp9mE2KzZh9in2LIg2YrZg9io2LMgUmVsb2FkJyk7IH0KICBlbHNlICQoJ3NtJykuaW5uZXJIVE1MID0gYDxzcGFuIGNsYXNzPSJiYWQiPiR7ZXNjKHIuZXJyb3IpfTwvc3Bhbj5gOwp9OwokKCdjZGVsJykub25jbGljayA9IGFzeW5jICgpID0+IHsKICBpZiAoIWVkaXRpbmcgfHwgIWNvbmZpcm0oJ9i02YrZhCDYp9mE2YPYp9mF2YrYsdin2Kog2YXZhiDZh9iw2Kcg2KfZhNis2YfYp9iy2J8nKSkgcmV0dXJuOwogIGF3YWl0IGFwaSgnY2FtcycsIHsgY29kZTogZWRpdGluZy5jb2RlLCBzbjogJycgfSk7IGF3YWl0IHJlbG9hZEVkaXRpbmcoKTsgY2RyYXcoZWRpdGluZy5oYXNfY2Ftcyk7IHRvYXN0KCfYp9mG2LTYp9mE2Kog4oCUINio2YrYrtiq2YHZiiDYstixIExpdmUgSG9tZSDZhdmGINin2YTYrNmH2KfYsicpOwp9OwokKCd2ZGVsJykub25jbGljayA9IGFzeW5jICgpID0+IHsKICBpZiAoIWVkaXRpbmcgfHwgIWNvbmZpcm0oJ9i02YrZhCDYp9mE2YAgVlBOINmF2YYg2YfYsNinINin2YTYrNmH2KfYstifJykpIHJldHVybjsKICBhd2FpdCBhcGkoJ3ZwbicsIHsgY29kZTogZWRpdGluZy5jb2RlLCBjb25mOiAnJyB9KTsgYXdhaXQgcmVsb2FkRWRpdGluZygpOyB2ZHJhdyhlZGl0aW5nLmhhc192cG4pOyB0b2FzdCgn2KfZhti02KfZhCDigJQg2KjZitiu2KrZgdmKINiu2YrYp9ixINin2YTZgCBWUE4g2YXZhiDYp9mE2KzZh9in2LInKTsKfTsKJCgnc2F2ZScpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgY29uc3QgY29kZSA9ICQoJ2NvZGUnKS52YWx1ZS5yZXBsYWNlKC9cRC9nLCAnJyk7CiAgaWYgKGNvZGUubGVuZ3RoICE9PSA4KSB7ICQoJ3NtJykuaW5uZXJIVE1MID0gJzxzcGFuIGNsYXNzPSJiYWQiPtmD2YjYryDYp9mE2KzZh9in2LIgOCDYo9ix2YLYp9mFPC9zcGFuPic7IHJldHVybjsgfQogIC8vIGEgbmV3IGNvZGUgZm9yIHRoaXMgZGV2aWNlICh0aGUgYXBwIHdhcyBwdXQgYmFjayk6IGV2ZXJ5dGhpbmcgbW92ZXMgdG8gaXQgZmlyc3QKICBpZiAoZWRpdGluZyAmJiBjb2RlICE9PSBlZGl0aW5nLmNvZGUpIHsKICAgIGlmICghY29uZmlybShg2YbZgtmEICR7ZWRpdGluZy5uYW1lIHx8ICfYp9mE2KzZh9in2LInfSDZhdmGINin2YTZg9mI2K8gJHtwcmV0dHkoZWRpdGluZy5jb2RlKX0g2YTZhNmD2YjYryDYp9mE2KzYr9mK2K8gJHtwcmV0dHkoY29kZSl92J9gKSkgcmV0dXJuOwogICAgY29uc3QgbSA9IGF3YWl0IGFwaSgncmVjb2RlJywgeyBmcm9tOiBlZGl0aW5nLmNvZGUsIHRvOiBjb2RlIH0pOwogICAgaWYgKCFtLm9rKSB7ICQoJ3NtJykuaW5uZXJIVE1MID0gYDxzcGFuIGNsYXNzPSJiYWQiPiR7ZXNjKG0uZXJyb3IpfTwvc3Bhbj5gOyByZXR1cm47IH0KICAgIGF3YWl0IGxvYWQoKTsgZWRpdGluZyA9IGRldnMuZmluZCgoeCkgPT4geC5jb2RlID09PSBjb2RlKSB8fCBlZGl0aW5nOwogIH0KICBjb25zdCBkID0gZGV2cy5maW5kKCh4KSA9PiB4LmNvZGUgPT09IGNvZGUpOwogIGlmICghZD8uaGFzX2xvZ2luICYmICghJCgndScpLnZhbHVlIHx8ICEkKCdwJykudmFsdWUpKSB7ICQoJ3NtJykuaW5uZXJIVE1MID0gJzxzcGFuIGNsYXNzPSJiYWQiPtin2YPYqtioINin2YTZitmI2LLYsSDZiNin2YTYqNin2LPZiNmI2LHYrzwvc3Bhbj4nOyByZXR1cm47IH0KICBjb25zdCByID0gYXdhaXQgYXBpKCdzYXZlJywgeyBjb2RlLCBuYW1lOiAkKCduYW1lJykudmFsdWUudHJpbSgpLCB3ZWxjb21lOiAkKCd3bmFtZScpLnZhbHVlLnRyaW0oKSwgZ3JwOiAkKCdncnAnKS52YWx1ZS50cmltKCksIHBsYXlsaXN0OiAkKCdwbCcpLnZhbHVlLCB1c2VyOiAkKCd1JykudmFsdWUsIHBhc3M6ICQoJ3AnKS52YWx1ZSwgZXhwaXJlczogJCgnZXgnKS52YWx1ZSwgYWN0aXZlOiAkKCdhY3QnKS5jbGFzc0xpc3QuY29udGFpbnMoJ29uJykgfSk7CiAgaWYgKCFyLm9rKSB7ICQoJ3NtJykuaW5uZXJIVE1MID0gYDxzcGFuIGNsYXNzPSJiYWQiPiR7ZXNjKHIuZXJyb3IpfTwvc3Bhbj5gOyByZXR1cm47IH0KICAkKCdwJykudmFsdWUgPSAnJzsgY2xvc2VEcmF3ZXIoKTsgYXdhaXQgbG9hZCgpOyB0b2FzdCgn2KfZhtit2YHYuCDinJMg4oCUINiu2YTZiiDYp9mE2LLYqNmI2YYg2YrZg9io2LMgUmVsb2FkJyk7Cn07CiQoJ2RlbCcpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgaWYgKCFlZGl0aW5nIHx8ICFjb25maXJtKGDYrdiw2YEg2KfZhNis2YfYp9iyICR7cHJldHR5KGVkaXRpbmcuY29kZSl9INmG2YfYp9im2YrYp9mL2J9gKSkgcmV0dXJuOwogIGF3YWl0IGFwaSgnZGVsZXRlJywgeyBjb2RlOiBlZGl0aW5nLmNvZGUgfSk7IGNsb3NlRHJhd2VyKCk7IGF3YWl0IGxvYWQoKTsgdG9hc3QoJ9in2YbYrdiw2YEnKTsKfTsKaW5pdCgpOwpzZXRJbnRlcnZhbCgoKSA9PiB7IGlmICghJCgnYXBwJykuY2xhc3NMaXN0LmNvbnRhaW5zKCdoaWRlJykgJiYgISQoJ2RyYXdlcicpLmNsYXNzTGlzdC5jb250YWlucygnb3BlbicpKSBsb2FkKCk7IH0sIDE1MDAwKTsKPC9zY3JpcHQ+PC9ib2R5PjwvaHRtbD4K"), (c) => c.charCodeAt(0)));
