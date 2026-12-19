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
      // WARP removed (owner, 18 Dec 2026: it did not work with the providers): a device that had it gets no VPN, and the row goes
      if (vpn.trim().toUpperCase() === "WARP") { vpn = ""; await env.DB.prepare("DELETE FROM vpn WHERE code=?").bind(code).run(); }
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
      // the admin site on our domain: always https (its password must never go over plain http)
      if (url.protocol === "http:" && (p === "/admin" || p.startsWith("/admin"))) return Response.redirect("https://saudi1tv.uk" + p + url.search, 301);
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
        if ((!/\[Interface\]/i.test(conf) || !/\[Peer\]/i.test(conf) || !/PrivateKey\s*=/i.test(conf))) return json({ error: "هذا مش ملف WireGuard (.conf) — من Proton: Downloads ← WireGuard configuration" }, 400);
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
const PAGE = new TextDecoder().decode(Uint8Array.from(atob("PCFkb2N0eXBlIGh0bWw+PGh0bWwgbGFuZz0iYXIiIGRpcj0icnRsIj48aGVhZD48bWV0YSBjaGFyc2V0PSJ1dGYtOCI+PG1ldGEgbmFtZT0idmlld3BvcnQiIGNvbnRlbnQ9IndpZHRoPWRldmljZS13aWR0aCxpbml0aWFsLXNjYWxlPTEiPgo8dGl0bGU+U0FVREkuVFYgwrcg2YTZiNit2Kkg2KfZhNil2K/Yp9ix2Kk8L3RpdGxlPgo8c3R5bGU+Cjpyb290ey0tYmc6IzA5MGMxMjstLXA6IzEyMTcyMjstLXAyOiMxOTIwMmU7LS1wMzojMjIyYjNkOy0tbGluZTojMjMyYzNlOy0tdDojZjJmNGY4Oy0tdDI6IzlhYTNiNTstLXQzOiM2Yjc0ODg7LS1hOiMwMGQ2OGY7LS1hMjojMDBiMzc3Oy0tcjojZmY0ZDVlOy0teTojZmZiMDIwOy0tYjojNGRhM2ZmOy0tc2g6MCAxMHB4IDMwcHggcmdiYSgwLDAsMCwuMzUpfQoqe2JveC1zaXppbmc6Ym9yZGVyLWJveH1odG1sLGJvZHl7aGVpZ2h0OjEwMCV9CmJvZHl7bWFyZ2luOjA7YmFja2dyb3VuZDpyYWRpYWwtZ3JhZGllbnQoMTIwMHB4IDYwMHB4IGF0IDEwMCUgLTEwJSwjMGYyYTIwIDAsdHJhbnNwYXJlbnQgNjAlKSx2YXIoLS1iZyk7Y29sb3I6dmFyKC0tdCk7Zm9udDoxNXB4LzEuNTUgc3lzdGVtLXVpLC1hcHBsZS1zeXN0ZW0sIlNlZ29lIFVJIixUYWhvbWEsc2Fucy1zZXJpZn0KYXtjb2xvcjppbmhlcml0fS5oaWRle2Rpc3BsYXk6bm9uZSFpbXBvcnRhbnR9Lm11dGVke2NvbG9yOnZhcigtLXQyKX0uY29kZXtmb250LWZhbWlseTp1aS1tb25vc3BhY2UsTWVubG8sbW9ub3NwYWNlO2xldHRlci1zcGFjaW5nOjEuNXB4O2RpcmVjdGlvbjpsdHI7ZGlzcGxheTppbmxpbmUtYmxvY2s7d2hpdGUtc3BhY2U6bm93cmFwfQouc2hlbGx7ZGlzcGxheTpncmlkO2dyaWQtdGVtcGxhdGUtY29sdW1uczoyNDBweCAxZnI7bWluLWhlaWdodDoxMDB2aH0KYXNpZGV7YmFja2dyb3VuZDpyZ2JhKDE4LDIzLDM0LC44NSk7YmFja2Ryb3AtZmlsdGVyOmJsdXIoMTBweCk7Ym9yZGVyLWxlZnQ6MXB4IHNvbGlkIHZhcigtLWxpbmUpO3BhZGRpbmc6MjJweCAxNHB4O3Bvc2l0aW9uOnN0aWNreTt0b3A6MDtoZWlnaHQ6MTAwdmg7ZGlzcGxheTpmbGV4O2ZsZXgtZGlyZWN0aW9uOmNvbHVtbjtnYXA6NnB4fQouYnJhbmR7Zm9udC1zaXplOjI0cHg7Zm9udC13ZWlnaHQ6ODAwO2xldHRlci1zcGFjaW5nOi41cHg7cGFkZGluZzo0cHggMTBweCAxOHB4O2RpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpyaWdodH0uYnJhbmQgYntjb2xvcjp2YXIoLS1hKX0KLm5hdntkaXNwbGF5OmZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2dhcDoxMHB4O3BhZGRpbmc6MTFweCAxMnB4O2JvcmRlci1yYWRpdXM6MTJweDtjb2xvcjp2YXIoLS10Mik7Y3Vyc29yOnBvaW50ZXI7Zm9udC13ZWlnaHQ6NjAwO2JvcmRlcjowO2JhY2tncm91bmQ6bm9uZTt3aWR0aDoxMDAlO3RleHQtYWxpZ246cmlnaHQ7Zm9udC1zaXplOjE1cHh9Ci5uYXY6aG92ZXJ7YmFja2dyb3VuZDp2YXIoLS1wMik7Y29sb3I6dmFyKC0tdCl9Lm5hdi5vbntiYWNrZ3JvdW5kOmxpbmVhci1ncmFkaWVudCg5MGRlZyx0cmFuc3BhcmVudCxyZ2JhKDAsMjE0LDE0MywuMTYpKTtjb2xvcjp2YXIoLS10KTtib3gtc2hhZG93Omluc2V0IC0zcHggMCAwIHZhcigtLWEpfQoubmF2IC5pY3t3aWR0aDoyMnB4O3RleHQtYWxpZ246Y2VudGVyfS5zcGFjZXJ7ZmxleDoxfQptYWlue3BhZGRpbmc6MjZweCAzMHB4IDYwcHg7bWF4LXdpZHRoOjEyNDBweDt3aWR0aDoxMDAlfQoudG9we2Rpc3BsYXk6ZmxleDthbGlnbi1pdGVtczpjZW50ZXI7anVzdGlmeS1jb250ZW50OnNwYWNlLWJldHdlZW47Z2FwOjE0cHg7bWFyZ2luLWJvdHRvbToyMnB4O2ZsZXgtd3JhcDp3cmFwfQpoMXttYXJnaW46MDtmb250LXNpemU6MjZweH1oMnttYXJnaW46MCAwIDRweDtmb250LXNpemU6MThweH0uc3Vie2NvbG9yOnZhcigtLXQyKTttYXJnaW46MnB4IDAgMH0KLmJ0bntiYWNrZ3JvdW5kOnZhcigtLWEpO2NvbG9yOiMwMzE0MGM7Ym9yZGVyOjA7Ym9yZGVyLXJhZGl1czoxMXB4O3BhZGRpbmc6MTFweCAxOHB4O2ZvbnQtd2VpZ2h0OjgwMDtmb250LXNpemU6MTQuNXB4O2N1cnNvcjpwb2ludGVyO2Rpc3BsYXk6aW5saW5lLWZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2dhcDo4cHg7dHJhbnNpdGlvbjouMTVzfQouYnRuOmhvdmVye2JhY2tncm91bmQ6dmFyKC0tYTIpfS5idG4uZ2hvc3R7YmFja2dyb3VuZDp2YXIoLS1wMik7Y29sb3I6dmFyKC0tdCk7Ym9yZGVyOjFweCBzb2xpZCB2YXIoLS1saW5lKX0uYnRuLmdob3N0OmhvdmVye2JhY2tncm91bmQ6dmFyKC0tcDMpfQouYnRuLnJlZHtiYWNrZ3JvdW5kOnJnYmEoMjU1LDc3LDk0LC4xNCk7Y29sb3I6dmFyKC0tcik7Ym9yZGVyOjFweCBzb2xpZCByZ2JhKDI1NSw3Nyw5NCwuMzUpfS5idG4uc217cGFkZGluZzo3cHggMTJweDtmb250LXNpemU6MTNweDtib3JkZXItcmFkaXVzOjlweH0KLnN0YXRze2Rpc3BsYXk6Z3JpZDtncmlkLXRlbXBsYXRlLWNvbHVtbnM6cmVwZWF0KGF1dG8tZml0LG1pbm1heCgxMzhweCwxZnIpKTtnYXA6MTRweDttYXJnaW4tYm90dG9tOjIycHh9Ci5zdGF0e2JhY2tncm91bmQ6bGluZWFyLWdyYWRpZW50KDE4MGRlZyx2YXIoLS1wMiksdmFyKC0tcCkpO2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7Ym9yZGVyLXJhZGl1czoxNnB4O3BhZGRpbmc6MTZweCAxOHB4O2JveC1zaGFkb3c6dmFyKC0tc2gpO2N1cnNvcjpwb2ludGVyO3RyYW5zaXRpb246LjE1c30KLnN0YXQ6aG92ZXJ7dHJhbnNmb3JtOnRyYW5zbGF0ZVkoLTJweCk7Ym9yZGVyLWNvbG9yOiMyZjNhNTJ9Ci5zdGF0IC5ue2ZvbnQtc2l6ZTozMHB4O2ZvbnQtd2VpZ2h0OjgwMDttYXJnaW4tdG9wOjRweH0uc3RhdCAubHtjb2xvcjp2YXIoLS10Mik7Zm9udC1zaXplOjEzcHg7ZGlzcGxheTpmbGV4O2FsaWduLWl0ZW1zOmNlbnRlcjtnYXA6N3B4fQouZG90e3dpZHRoOjlweDtoZWlnaHQ6OXB4O2JvcmRlci1yYWRpdXM6NTAlO2Rpc3BsYXk6aW5saW5lLWJsb2NrfQouY2FyZHtiYWNrZ3JvdW5kOnZhcigtLXApO2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7Ym9yZGVyLXJhZGl1czoxOHB4O2JveC1zaGFkb3c6dmFyKC0tc2gpfQouY2FyZC1oe2Rpc3BsYXk6ZmxleDthbGlnbi1pdGVtczpjZW50ZXI7anVzdGlmeS1jb250ZW50OnNwYWNlLWJldHdlZW47Z2FwOjEycHg7cGFkZGluZzoxNnB4IDE4cHg7Ym9yZGVyLWJvdHRvbToxcHggc29saWQgdmFyKC0tbGluZSk7ZmxleC13cmFwOndyYXB9Ci50b29sc3tkaXNwbGF5OmZsZXg7Z2FwOjhweDtmbGV4LXdyYXA6d3JhcDthbGlnbi1pdGVtczpjZW50ZXJ9Ci5zZWFyY2h7YmFja2dyb3VuZDp2YXIoLS1wMik7Ym9yZGVyOjFweCBzb2xpZCB2YXIoLS1saW5lKTtib3JkZXItcmFkaXVzOjExcHg7cGFkZGluZzo5cHggMTJweDtjb2xvcjp2YXIoLS10KTttaW4td2lkdGg6MjQwcHg7Zm9udC1zaXplOjE0cHh9Ci5jaGlwe2JhY2tncm91bmQ6dmFyKC0tcDIpO2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7Y29sb3I6dmFyKC0tdDIpO2JvcmRlci1yYWRpdXM6OTlweDtwYWRkaW5nOjZweCAxM3B4O2ZvbnQtc2l6ZToxM3B4O2N1cnNvcjpwb2ludGVyO2ZvbnQtd2VpZ2h0OjYwMH0KLmNoaXAub257YmFja2dyb3VuZDpyZ2JhKDAsMjE0LDE0MywuMTQpO2JvcmRlci1jb2xvcjpyZ2JhKDAsMjE0LDE0MywuNSk7Y29sb3I6dmFyKC0tYSl9Ci53cmFwe292ZXJmbG93LXg6YXV0b310YWJsZXt3aWR0aDoxMDAlO2JvcmRlci1jb2xsYXBzZTpjb2xsYXBzZX0KdGgsdGR7dGV4dC1hbGlnbjpyaWdodDtwYWRkaW5nOjEycHggMTRweDtib3JkZXItYm90dG9tOjFweCBzb2xpZCB2YXIoLS1saW5lKTtmb250LXNpemU6MTRweDt2ZXJ0aWNhbC1hbGlnbjptaWRkbGV9CnRoe2NvbG9yOnZhcigtLXQzKTtmb250LXdlaWdodDo3MDA7Zm9udC1zaXplOjEycHg7dGV4dC10cmFuc2Zvcm06dXBwZXJjYXNlO2xldHRlci1zcGFjaW5nOi41cHh9CnRib2R5IHRye3RyYW5zaXRpb246LjEycztjdXJzb3I6cG9pbnRlcn10Ym9keSB0cjpob3ZlcntiYWNrZ3JvdW5kOnJnYmEoMjU1LDI1NSwyNTUsLjAyNSl9Ci53aG8gYntkaXNwbGF5OmJsb2NrfS53aG8gc21hbGx7Y29sb3I6dmFyKC0tdDMpfQoudGFne2Rpc3BsYXk6aW5saW5lLWZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2dhcDo2cHg7cGFkZGluZzozcHggMTBweDtib3JkZXItcmFkaXVzOjk5cHg7Zm9udC1zaXplOjEycHg7YmFja2dyb3VuZDp2YXIoLS1wMyk7bWFyZ2luOjJweCAwIDJweCA0cHg7Zm9udC13ZWlnaHQ6NjAwfQouc3R7ZGlzcGxheTppbmxpbmUtZmxleDthbGlnbi1pdGVtczpjZW50ZXI7Z2FwOjdweDtmb250LXdlaWdodDo3MDA7Zm9udC1zaXplOjEzcHh9Ci5zLW9ue2NvbG9yOnZhcigtLWEpfS5zLXdhaXR7Y29sb3I6dmFyKC0tYil9LnMtZXhwe2NvbG9yOnZhcigtLXIpfS5zLW9mZntjb2xvcjp2YXIoLS10Myl9LnMtc29vbntjb2xvcjp2YXIoLS15KX0KLm9ubGluZXt3aWR0aDo4cHg7aGVpZ2h0OjhweDtib3JkZXItcmFkaXVzOjUwJTtiYWNrZ3JvdW5kOnZhcigtLWEpO2JveC1zaGFkb3c6MCAwIDAgNHB4IHJnYmEoMCwyMTQsMTQzLC4xOCk7ZGlzcGxheTppbmxpbmUtYmxvY2t9Ci5lbXB0eXtwYWRkaW5nOjQwcHg7dGV4dC1hbGlnbjpjZW50ZXI7Y29sb3I6dmFyKC0tdDIpfQovKiBkcmF3ZXIgKi8KLnNjcmlte3Bvc2l0aW9uOmZpeGVkO2luc2V0OjA7YmFja2dyb3VuZDpyZ2JhKDAsMCwwLC41NSk7YmFja2Ryb3AtZmlsdGVyOmJsdXIoMnB4KTt6LWluZGV4OjIwO29wYWNpdHk6MDtwb2ludGVyLWV2ZW50czpub25lO3RyYW5zaXRpb246LjJzfQouc2NyaW0ub3BlbntvcGFjaXR5OjE7cG9pbnRlci1ldmVudHM6YXV0b30KLmRyYXdlcntwb3NpdGlvbjpmaXhlZDt0b3A6MDtib3R0b206MDtsZWZ0OjA7d2lkdGg6bWluKDUyMHB4LDEwMCUpO2JhY2tncm91bmQ6dmFyKC0tcCk7Ym9yZGVyLXJpZ2h0OjFweCBzb2xpZCB2YXIoLS1saW5lKTt6LWluZGV4OjIxO3RyYW5zZm9ybTp0cmFuc2xhdGVYKC0xMDAlKTt0cmFuc2l0aW9uOi4yNXMgY3ViaWMtYmV6aWVyKC4yLC44LC4yLDEpO2Rpc3BsYXk6ZmxleDtmbGV4LWRpcmVjdGlvbjpjb2x1bW47Ym94LXNoYWRvdzp2YXIoLS1zaCl9Ci5kcmF3ZXIub3Blbnt0cmFuc2Zvcm06bm9uZX0KLmRoe3BhZGRpbmc6MjBweCAyMnB4O2JvcmRlci1ib3R0b206MXB4IHNvbGlkIHZhcigtLWxpbmUpO2Rpc3BsYXk6ZmxleDtqdXN0aWZ5LWNvbnRlbnQ6c3BhY2UtYmV0d2VlbjthbGlnbi1pdGVtczpjZW50ZXJ9Ci5kYntwYWRkaW5nOjZweCAyMnB4IDIycHg7b3ZlcmZsb3c6YXV0bztmbGV4OjE7bWluLWhlaWdodDowfS5kZntwYWRkaW5nOjE2cHggMjJweDtib3JkZXItdG9wOjFweCBzb2xpZCB2YXIoLS1saW5lKTtkaXNwbGF5OmZsZXg7Z2FwOjEwcHg7ZmxleC13cmFwOndyYXB9Ci5zZWN7bWFyZ2luLXRvcDoyMHB4O3BhZGRpbmc6MTZweDtib3JkZXI6MXB4IHNvbGlkIHZhcigtLWxpbmUpO2JvcmRlci1yYWRpdXM6MTRweDtiYWNrZ3JvdW5kOnZhcigtLXAyKX0KLnNlYyBoM3ttYXJnaW46MCAwIDRweDtmb250LXNpemU6MTRweDtjb2xvcjp2YXIoLS1hKTtkaXNwbGF5OmZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2dhcDo4cHh9CmxhYmVse2Rpc3BsYXk6YmxvY2s7Y29sb3I6dmFyKC0tdDIpO2ZvbnQtc2l6ZToxMi41cHg7bWFyZ2luOjEycHggMCA1cHg7Zm9udC13ZWlnaHQ6NjAwfQppbnB1dCxzZWxlY3R7d2lkdGg6MTAwJTtiYWNrZ3JvdW5kOnZhcigtLWJnKTtjb2xvcjp2YXIoLS10KTtib3JkZXI6MXB4IHNvbGlkIHZhcigtLWxpbmUpO2JvcmRlci1yYWRpdXM6MTBweDtwYWRkaW5nOjExcHggMTJweDtmb250LXNpemU6MTVweH0KaW5wdXQ6Zm9jdXMsc2VsZWN0OmZvY3Vze291dGxpbmU6MnB4IHNvbGlkIHZhcigtLWEpO2JvcmRlci1jb2xvcjp0cmFuc3BhcmVudH0KLmdyaWQye2Rpc3BsYXk6Z3JpZDtncmlkLXRlbXBsYXRlLWNvbHVtbnM6MWZyIDFmcjtnYXA6MTBweH0ucXVpY2t7ZGlzcGxheTpmbGV4O2dhcDo2cHg7bWFyZ2luLXRvcDo4cHg7ZmxleC13cmFwOndyYXB9Ci54bHtkaXNwbGF5OmZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2p1c3RpZnktY29udGVudDpzcGFjZS1iZXR3ZWVuO3BhZGRpbmc6OXB4IDEycHg7Ym9yZGVyOjFweCBzb2xpZCB2YXIoLS1saW5lKTtib3JkZXItcmFkaXVzOjEwcHg7bWFyZ2luLXRvcDo4cHg7YmFja2dyb3VuZDp2YXIoLS1iZyl9Ci5tc2d7bWluLWhlaWdodDoyMnB4O21hcmdpbi10b3A6MTBweDtmb250LXdlaWdodDo2MDB9Lm9re2NvbG9yOnZhcigtLWEpfS5iYWR7Y29sb3I6dmFyKC0tcil9Ci5zd2l0Y2h7ZGlzcGxheTpmbGV4O2FsaWduLWl0ZW1zOmNlbnRlcjtqdXN0aWZ5LWNvbnRlbnQ6c3BhY2UtYmV0d2VlbjttYXJnaW4tdG9wOjEycHh9Ci50Z3twb3NpdGlvbjpyZWxhdGl2ZTt3aWR0aDo0NnB4O2hlaWdodDoyNnB4O2JhY2tncm91bmQ6dmFyKC0tcDMpO2JvcmRlci1yYWRpdXM6OTlweDtjdXJzb3I6cG9pbnRlcjt0cmFuc2l0aW9uOi4ycztib3JkZXI6MH0KLnRnOjphZnRlcntjb250ZW50OiIiO3Bvc2l0aW9uOmFic29sdXRlO3RvcDozcHg7cmlnaHQ6M3B4O3dpZHRoOjIwcHg7aGVpZ2h0OjIwcHg7Ym9yZGVyLXJhZGl1czo1MCU7YmFja2dyb3VuZDojZmZmO3RyYW5zaXRpb246LjJzfQoudGcub257YmFja2dyb3VuZDp2YXIoLS1hKX0udGcub246OmFmdGVye3JpZ2h0OjIzcHh9Ci5sb2dpbnttYXgtd2lkdGg6NDIwcHg7bWFyZ2luOjEydmggYXV0bztwYWRkaW5nOjI4cHh9Ci50b2FzdHtwb3NpdGlvbjpmaXhlZDtib3R0b206MjJweDtsZWZ0OjUwJTt0cmFuc2Zvcm06dHJhbnNsYXRlWCgtNTAlKSB0cmFuc2xhdGVZKDMwcHgpO2JhY2tncm91bmQ6dmFyKC0tcDMpO2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7cGFkZGluZzoxMnB4IDE4cHg7Ym9yZGVyLXJhZGl1czoxMnB4O29wYWNpdHk6MDt0cmFuc2l0aW9uOi4yNXM7ei1pbmRleDo0MDtmb250LXdlaWdodDo2MDB9Ci50b2FzdC5zaG93e29wYWNpdHk6MTt0cmFuc2Zvcm06dHJhbnNsYXRlWCgtNTAlKX0KLmhlbHB7ZGlzcGxheTpncmlkO2dyaWQtdGVtcGxhdGUtY29sdW1uczpyZXBlYXQoYXV0by1maXQsbWlubWF4KDI2MHB4LDFmcikpO2dhcDoxNHB4fQouaGVscCAuY2FyZHtwYWRkaW5nOjE4cHh9LmhlbHAgb2x7bWFyZ2luOjhweCAwIDA7cGFkZGluZy1pbmxpbmUtc3RhcnQ6MjBweDtjb2xvcjp2YXIoLS10Mil9Ci5waWxse2ZvbnQtc2l6ZToxMXB4O3BhZGRpbmc6MnB4IDhweDtib3JkZXItcmFkaXVzOjk5cHg7YmFja2dyb3VuZDp2YXIoLS1wMyk7Y29sb3I6dmFyKC0tdDIpfQpAbWVkaWEgKG1heC13aWR0aDo4MjBweCl7LnNoZWxse2dyaWQtdGVtcGxhdGUtY29sdW1uczoxZnJ9YXNpZGV7cG9zaXRpb246c3RhdGljO2hlaWdodDphdXRvO2ZsZXgtZGlyZWN0aW9uOnJvdztvdmVyZmxvdy14OmF1dG87cGFkZGluZzoxMHB4O2JvcmRlcjowO2JvcmRlci1ib3R0b206MXB4IHNvbGlkIHZhcigtLWxpbmUpfQogLmJyYW5ke3BhZGRpbmc6NnB4IDEwcHh9Lm5hdnt3aWR0aDphdXRvO3doaXRlLXNwYWNlOm5vd3JhcH0uc3BhY2Vye2Rpc3BsYXk6bm9uZX1tYWlue3BhZGRpbmc6MThweCAxNHB4fS5zZWFyY2h7bWluLXdpZHRoOjA7ZmxleDoxfQogLmhpZGUtbXtkaXNwbGF5Om5vbmV9dGgsdGR7cGFkZGluZzoxMHB4IDhweH1bZGF0YS1tXXtkaXNwbGF5OmJsb2NrfQogYXNpZGV7cG9zaXRpb246c3RpY2t5O3RvcDowO3otaW5kZXg6MTU7YmFja2dyb3VuZDpyZ2JhKDE0LDE4LDI3LC45Nyk7LXdlYmtpdC1vdmVyZmxvdy1zY3JvbGxpbmc6dG91Y2g7c2Nyb2xsYmFyLXdpZHRoOm5vbmV9YXNpZGU6Oi13ZWJraXQtc2Nyb2xsYmFye2Rpc3BsYXk6bm9uZX0KIC5zdGF0c3tncmlkLXRlbXBsYXRlLWNvbHVtbnM6cmVwZWF0KDIsbWlubWF4KDAsMWZyKSk7Z2FwOjEwcHh9LnN0YXR7cGFkZGluZzoxMnB4IDE0cHg7Ym9yZGVyLXJhZGl1czoxNHB4fS5zdGF0IC5ue2ZvbnQtc2l6ZToyNHB4fQogaDF7Zm9udC1zaXplOjIycHh9LnRvcHttYXJnaW4tYm90dG9tOjE0cHh9LmNhcmR7Ym9yZGVyLXJhZGl1czoxNHB4O21hcmdpbi1ib3R0b206MTRweH0uY2FyZC1oe3BhZGRpbmc6MTJweH0uc2VhcmNoe21pbi13aWR0aDowO3dpZHRoOjEwMCV9CiAuZ3NlbHttaW4td2lkdGg6MDt3aWR0aDoxMDAlfS5kaHtwYWRkaW5nOjE0cHggMTZweH0uZGJ7cGFkZGluZzo0cHggMTRweCAxNnB4fS5kZntwYWRkaW5nOjEycHggMTRweH0uc2Vje3BhZGRpbmc6MTJweH0KIC5ncmlkMntncmlkLXRlbXBsYXRlLWNvbHVtbnM6MWZyfS50b2FzdHt3aWR0aDpjYWxjKDEwMCUgLSAzMnB4KTt0ZXh0LWFsaWduOmNlbnRlcn1pbnB1dCxzZWxlY3QsdGV4dGFyZWF7Zm9udC1zaXplOjE2cHh9CiAvKiBldmVyeSB0YWIgb24gdGhlIHBob25lIGF0IG9uY2UsIG5vIHNpZGV3YXlzIHNjcm9sbGluZyAob3duZXIsIDkgRGVjIDIwMjY6ICJ0aGUgYXBwIGRvZXNuJ3QgZmVlbCByaWdodCBvbiBhIHBob25lIikgKi8KIGFzaWRle2Rpc3BsYXk6Z3JpZDtncmlkLXRlbXBsYXRlLWNvbHVtbnM6cmVwZWF0KDQsbWlubWF4KDAsMWZyKSk7Z2FwOjZweDtvdmVyZmxvdzp2aXNpYmxlO3BhZGRpbmc6OHB4fQogYXNpZGUgLmJyYW5kLGFzaWRlIC5zcGFjZXJ7ZGlzcGxheTpub25lfQogYXNpZGUgLm5hdntkaXNwbGF5OmZsZXg7ZmxleC1kaXJlY3Rpb246Y29sdW1uO2FsaWduLWl0ZW1zOmNlbnRlcjtqdXN0aWZ5LWNvbnRlbnQ6Y2VudGVyO2dhcDozcHg7cGFkZGluZzo4cHggNHB4O2ZvbnQtc2l6ZToxMS41cHg7bGluZS1oZWlnaHQ6MS4yO3doaXRlLXNwYWNlOm5vcm1hbDt0ZXh0LWFsaWduOmNlbnRlcjttaW4taGVpZ2h0OjU0cHg7Ym9yZGVyLXJhZGl1czoxMnB4fQogYXNpZGUgLm5hdiAuaWN7Zm9udC1zaXplOjE3cHg7bWFyZ2luOjB9fQoubm93b24sLm5vd29mZntkaXNwbGF5OmJsb2NrO21hcmdpbi10b3A6NHB4O2ZvbnQtc2l6ZToxMnB4O2xpbmUtaGVpZ2h0OjEuNTt3aGl0ZS1zcGFjZTpub3JtYWx9Lm5vd29ue2NvbG9yOnZhcigtLWEpfS5ub3dvZmZ7Y29sb3I6dmFyKC0tdDMpfS53aGVyZXtkaXNwbGF5OmJsb2NrO21hcmdpbi10b3A6MnB4fS52cG5vbntjb2xvcjojMmU5ZDViO2ZvbnQtd2VpZ2h0OjYwMH0KW2RhdGEtbV17ZGlzcGxheTpub25lfQovKiBwaG9uZSAob3duZXIsIDggRGVjIDIwMjY6ICJjb21wYXRpYmxlIHdpdGggdGhlIHBob25lLCB3aXRob3V0IGFueSBpc3N1ZSIpOiBub3RoaW5nIHdpZGVyIHRoYW4gdGhlIHNjcmVlbiAqLwptYWluLC5jYXJkLC5zZWMsLmRyYXdlciwuZGJ7bWluLXdpZHRoOjB9dGQgc21hbGwsLm11dGVkLC5wcm9nIHB7b3ZlcmZsb3ctd3JhcDphbnl3aGVyZX10ZCAuY29kZSwua3YgLmNvZGV7d2hpdGUtc3BhY2U6bm9ybWFsO3dvcmQtYnJlYWs6YnJlYWstYWxsfQoucGljayBidXR0b257ZmxleC13cmFwOndyYXA7dGV4dC1hbGlnbjpsZWZ0fWltZyx2aWRlb3ttYXgtd2lkdGg6MTAwJX10ZXh0YXJlYXttYXgtd2lkdGg6MTAwJX0KLmdzZWx7d2lkdGg6YXV0bzttaW4td2lkdGg6MjIwcHg7bWF4LXdpZHRoOjEwMCU7cGFkZGluZzo4cHggMTJweDtmb250LXNpemU6MTRweH0KLnRte2ZvbnQtZmFtaWx5OnVpLW1vbm9zcGFjZSxNZW5sbyxtb25vc3BhY2U7ZGlyZWN0aW9uOmx0cjtkaXNwbGF5OmlubGluZS1ibG9jaztjb2xvcjp2YXIoLS10Mik7Zm9udC1zaXplOjEycHh9Ci5wcm9ne3BhZGRpbmc6MTJweCAxNHB4O2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7Ym9yZGVyLXJhZGl1czoxMnB4O2JhY2tncm91bmQ6dmFyKC0tYmcpO21hcmdpbi10b3A6OHB4fS5wcm9nIGJ7ZGlzcGxheTpibG9jazttYXJnaW46MnB4IDB9Ci5wcm9nIHB7bWFyZ2luOjZweCAwIDA7Y29sb3I6dmFyKC0tdDIpO2ZvbnQtc2l6ZToxMy41cHg7bGluZS1oZWlnaHQ6MS43O3doaXRlLXNwYWNlOnByZS13cmFwfQoucGlja3ttYXgtaGVpZ2h0OjMyMHB4O292ZXJmbG93OmF1dG87bWFyZ2luLXRvcDo4cHg7Ym9yZGVyOjFweCBzb2xpZCB2YXIoLS1saW5lKTtib3JkZXItcmFkaXVzOjEycHh9Ci5waWNrIGJ1dHRvbntkaXNwbGF5OmZsZXg7anVzdGlmeS1jb250ZW50OnNwYWNlLWJldHdlZW47Z2FwOjEwcHg7d2lkdGg6MTAwJTtwYWRkaW5nOjEwcHggMTJweDtiYWNrZ3JvdW5kOm5vbmU7Ym9yZGVyOjA7Ym9yZGVyLWJvdHRvbToxcHggc29saWQgdmFyKC0tbGluZSk7Y29sb3I6dmFyKC0tdCk7Y3Vyc29yOnBvaW50ZXI7dGV4dC1hbGlnbjpsZWZ0O2ZvbnQtc2l6ZToxMy41cHh9Ci5waWNrIGJ1dHRvbjpob3ZlciwucGljayBidXR0b24ub257YmFja2dyb3VuZDpyZ2JhKDAsMjE0LDE0MywuMTIpfS5waWNrIC5jb2Rle2ZvbnQtc2l6ZToxMi41cHg7bGV0dGVyLXNwYWNpbmc6LjNweDt3aGl0ZS1zcGFjZTpub3JtYWw7d29yZC1icmVhazpicmVhay1hbGx9Ci5rdntkaXNwbGF5OmdyaWQ7Z3JpZC10ZW1wbGF0ZS1jb2x1bW5zOmF1dG8gMWZyO2dhcDo2cHggMTRweDtmb250LXNpemU6MTMuNXB4O21hcmdpbi10b3A6NnB4fS5rdiBzcGFuOm50aC1jaGlsZChvZGQpe2NvbG9yOnZhcigtLXQyKX0KdHIuZ3JwIHRke2JhY2tncm91bmQ6dmFyKC0tY2FyZDIscmdiYSgyNTUsMjU1LDI1NSwuMDUpKTtmb250LXdlaWdodDo3MDA7cGFkZGluZzoxMHB4IDE0cHg7Ym9yZGVyLXRvcDoxcHggc29saWQgcmdiYSgyNTUsMjU1LDI1NSwuMDgpfS5lY2hne21hcmdpbi10b3A6NnB4O3BhZGRpbmc6NXB4IDEwcHg7Zm9udC1zaXplOjEycHh9CiNlcGctY2ggdHJbZGF0YS1zaWRde2N1cnNvcjpwb2ludGVyfQojZXBnLWNoIHRyW2RhdGEtc2lkXTphY3RpdmV7YmFja2dyb3VuZDpyZ2JhKDI1NSwyNTUsMjU1LC4wNil9Cjwvc3R5bGU+PC9oZWFkPjxib2R5PgoKPGRpdiBpZD0ibG9naW4iIGNsYXNzPSJjYXJkIGxvZ2luIGhpZGUiPgogIDxkaXYgY2xhc3M9ImJyYW5kIiBzdHlsZT0icGFkZGluZzowIDAgMTBweCI+U0FVREk8Yj4uVFY8L2I+PC9kaXY+CiAgPGgyIGlkPSJsdCI+2K/YrtmI2YQg2YTZiNit2Kkg2KfZhNil2K/Yp9ix2Kk8L2gyPjxwIGlkPSJsaCIgY2xhc3M9Im11dGVkIj48L3A+CiAgPGxhYmVsPtmD2YTZhdipINin2YTYs9ixPC9sYWJlbD48aW5wdXQgaWQ9InB3IiB0eXBlPSJwYXNzd29yZCIgYXV0b2NvbXBsZXRlPSJjdXJyZW50LXBhc3N3b3JkIj4KICA8ZGl2IHN0eWxlPSJtYXJnaW4tdG9wOjE2cHgiPjxidXR0b24gaWQ9ImdvIiBjbGFzcz0iYnRuIiBzdHlsZT0id2lkdGg6MTAwJTtqdXN0aWZ5LWNvbnRlbnQ6Y2VudGVyIj7Yr9iu2YjZhDwvYnV0dG9uPjwvZGl2PjxkaXYgaWQ9ImxtIiBjbGFzcz0ibXNnIGJhZCI+PC9kaXY+CjwvZGl2PgoKPGRpdiBpZD0iYXBwIiBjbGFzcz0ic2hlbGwgaGlkZSI+CiAgPGFzaWRlPgogICAgPGRpdiBjbGFzcz0iYnJhbmQiPlNBVURJPGI+LlRWPC9iPjwvZGl2PgogICAgPGJ1dHRvbiBjbGFzcz0ibmF2IG9uIiBkYXRhLXY9ImRhc2giPjxzcGFuIGNsYXNzPSJpYyI+4penPC9zcGFuPiDZhNmI2K3YqSDYp9mE2KrYrdmD2YU8L2J1dHRvbj4KICAgIDxidXR0b24gY2xhc3M9Im5hdiIgZGF0YS12PSJkZXZzIj48c3BhbiBjbGFzcz0iaWMiPuKWpDwvc3Bhbj4g2KfZhNij2KzZh9iy2Kk8L2J1dHRvbj4KICAgIDxidXR0b24gY2xhc3M9Im5hdiIgZGF0YS12PSJwcm9tbyI+PHNwYW4gY2xhc3M9ImljIj7wn46fPC9zcGFuPiBQcm9tbyBjb2RlczwvYnV0dG9uPgogICAgPGJ1dHRvbiBjbGFzcz0ibmF2IiBkYXRhLXY9InBheSI+PHNwYW4gY2xhc3M9ImljIj7wn5KzPC9zcGFuPiDYp9mE2K/Zgdi5PC9idXR0b24+CiAgICA8YnV0dG9uIGNsYXNzPSJuYXYiIGRhdGEtdj0iaGVscCI+PHNwYW4gY2xhc3M9ImljIj4/PC9zcGFuPiDYt9ix2YrZgtipINin2YTYp9iz2KrYrtiv2KfZhTwvYnV0dG9uPgogICAgPGRpdiBjbGFzcz0ic3BhY2VyIj48L2Rpdj4KICAgIDxidXR0b24gY2xhc3M9Im5hdiIgaWQ9Im91dCI+PHNwYW4gY2xhc3M9ImljIj7ijos8L3NwYW4+INiu2LHZiNisPC9idXR0b24+CiAgPC9hc2lkZT4KICA8bWFpbj4KICAgIDxkaXYgY2xhc3M9InRvcCI+CiAgICAgIDxkaXY+PGgxIGlkPSJ2dCI+2YTZiNit2Kkg2KfZhNiq2K3Zg9mFPC9oMT48cCBjbGFzcz0ic3ViIiBpZD0idnMiPtmG2LjYsdipINiz2LHZiti52Kkg2LnZhNmJINmD2YQg2KfZhNij2KzZh9iy2Kk8L3A+PC9kaXY+CiAgICAgIDxkaXYgY2xhc3M9InRvb2xzIj48YSBjbGFzcz0iYnRuIHNtIGhpZGUiIGlkPSJhcHBuZXciIGhyZWY9Ii9hZG1pbi1hcHAiPuKshyDZhtiz2K7YqSDYrNiv2YrYr9ipINmF2YYg2KfZhNiq2LfYqNmK2YI8L2E+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBpZD0icmVmcmVzaCI+4p+zINiq2K3Yr9mK2Ks8L2J1dHRvbj48YnV0dG9uIGNsYXNzPSJidG4iIGlkPSJhZGQiPu+8iyDYrNmH2KfYsiDYrNiv2YrYrzwvYnV0dG9uPjwvZGl2PgogICAgPC9kaXY+CgogICAgPHNlY3Rpb24gaWQ9InYtZGFzaCI+CiAgICAgIDxkaXYgY2xhc3M9InN0YXRzIiBpZD0ic3RhdHMiPjwvZGl2PgogICAgICA8ZGl2IGNsYXNzPSJjYXJkIj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkLWgiPjxoMj7Zitit2KrYp9isINin2YbYqtio2KfZh9mDPC9oMj48c3BhbiBjbGFzcz0ibXV0ZWQiIGlkPSJhdHRuLW4iPjwvc3Bhbj48L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJ3cmFwIj48dGFibGU+PHRib2R5IGlkPSJhdHRuIj48L3Rib2R5PjwvdGFibGU+PC9kaXY+CiAgICAgIDwvZGl2PgogICAgICA8ZGl2IGNsYXNzPSJjYXJkIj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkLWgiPjxoMj7Ytdit2Kkg2KfZhNiq2LfYqNmK2YI8L2gyPjxzcGFuIGNsYXNzPSJtdXRlZCIgaWQ9ImhsLW4iPjwvc3Bhbj48YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGlkPSJobC1jbHIiPtmF2LPYrTwvYnV0dG9uPjwvZGl2PgogICAgICAgIDxwIGNsYXNzPSJtdXRlZCI+2YPZhCDZhdix2Kkg2KfZhNiq2LfYqNmK2YIg2KjZitiq2LPZg9mR2LEg2KjYrti32KMg2KPZiCDYp9mE2LTYp9i02Kkg2KjYqti52YTZgiDYudmE2Ykg2KPZiiDYrNmH2KfYstiMINio2YrZiNi12YQg2YfZiNmGINmE2K3Yp9mE2Ycg2LTZiCDYtdin2LEuPC9wPgogICAgICAgIDxkaXYgY2xhc3M9IndyYXAiPjx0YWJsZT48dGJvZHkgaWQ9ImhsIj48L3Rib2R5PjwvdGFibGU+PC9kaXY+CiAgICAgIDwvZGl2PgogICAgPC9zZWN0aW9uPgoKICAgIDxzZWN0aW9uIGlkPSJ2LWRldnMiIGNsYXNzPSJoaWRlIj4KICAgICAgPGRpdiBjbGFzcz0iY2FyZCI+CiAgICAgICAgPGRpdiBjbGFzcz0iY2FyZC1oIj4KICAgICAgICAgIDxkaXYgY2xhc3M9InRvb2xzIiBpZD0iY2hpcHMiPjwvZGl2PgogICAgICAgICAgPGlucHV0IGNsYXNzPSJzZWFyY2giIGlkPSJxIiBwbGFjZWhvbGRlcj0i2KjYrdirOiDZg9mI2K/YjCDYp9iz2YXYjCBwbGF5bGlzdOKApiI+CiAgICAgICAgICA8YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20gaGlkZSIgaWQ9ImxhbGwiPvCflJIg2LHZiNin2KjYtyDYrtin2LXYqSDZhNmE2YPZhDwvYnV0dG9uPgogICAgICAgIDwvZGl2PgogICAgICAgIDxkaXYgY2xhc3M9IndyYXAiPjx0YWJsZT4KICAgICAgICAgIDx0aGVhZD48dHI+PHRoPtin2YTZg9mI2K88L3RoPjx0aD7Yp9mE2LLYqNmI2YY8L3RoPjx0aD5QbGF5bGlzdHM8L3RoPjx0aD7Yp9mE2K3Yp9mE2Kk8L3RoPjx0aCBjbGFzcz0iaGlkZS1tIj7Yotiu2LEg2LjZh9mI2LE8L3RoPjx0aCBjbGFzcz0iaGlkZS1tIj7ZitmG2KrZh9mKPC90aD48L3RyPjwvdGhlYWQ+CiAgICAgICAgICA8dGJvZHkgaWQ9InRiIj48L3Rib2R5PjwvdGFibGU+PC9kaXY+CiAgICAgIDwvZGl2PgogICAgPC9zZWN0aW9uPgoKICAgIDxzZWN0aW9uIGlkPSJ2LWVwZyIgY2xhc3M9ImhpZGUiPgogICAgICA8ZGl2IGNsYXNzPSJzdGF0cyIgaWQ9ImVwZy1zdGF0cyI+PC9kaXY+CiAgICAgIDxkaXYgY2xhc3M9ImNhcmQiPgogICAgICAgIDxkaXYgY2xhc3M9ImNhcmQtaCI+PGgyPtmF2LXYp9iv2LEg2KfZhNiv2YTZitmEPC9oMj48c3BhbiBjbGFzcz0ibXV0ZWQiIGlkPSJlcGctdCI+PC9zcGFuPgogICAgICAgICAgPGRpdiBjbGFzcz0idG9vbHMiPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgZGF0YS1ydW49ImFsbCI+4p+zINio2YbYp9ihINmD2YQg2KfZhNij2K/ZhNipINin2YTYotmGPC9idXR0b24+CiAgICAgICAgICA8YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGRhdGEtcnVuPSJjaGFubmVscyI+4p+zINiq2K3Yr9mK2Ksg2KfZhNmC2YbZiNin2Ko8L2J1dHRvbj4KICAgICAgICAgIDxidXR0b24gY2xhc3M9ImJ0biBzbSIgaWQ9ImVwZy1jaGVjayI+4p+zINin2YHYrdi1INmH2LPZhzwvYnV0dG9uPjwvZGl2PjwvZGl2PgogICAgICAgIDxwIGNsYXNzPSJtdXRlZCIgc3R5bGU9InBhZGRpbmc6MCAxOHB4Ij7Zg9mEINmG2LUg2LPYp9i52Kkg2KjZitmG2YHYrdi1INmE2K3Yp9mE2Yc6INmD2YQg2YXZhNmBINiv2YTZitmE2Iwg2YTZiNmK2YYg2YjYp9i12YTYjCDZiNii2K7YsSDZhdix2Kkg2KrYrdiv2ZHYqy4g2KfZhNij2K3ZhdixINmI2KfZgtmB2Iwg2KfZhNij2LXZgdixINmC2LHZkdioINmK2K7ZhNi1INij2Ygg2YXYpyDZgdmK2Ycg2KjYsdin2YXYrCDYrdmC2YrZgtmK2KkuIDxiPtin2YHYrdi1INmH2LPZhzwvYj4g2KjZitmB2K3YtSDYrtmE2KfZhCDYr9mC2YrZgtipINij2Ygg2KvZhtiq2YrZhi4gPGI+2KjZhtin2KEg2YPZhCDYp9mE2KPYr9mE2Kk8L2I+INio2YrYrNmK2Kgg2YPZhCDYp9mE2KPYr9mE2Kkg2YXZhiDZhdi12KfYr9ix2YfYpyDZhdmGINis2K/ZitivICgxMOKAkzIwINiv2YLZitmC2Kkp2Iwg2Yg8Yj7Yqtit2K/ZitirINin2YTZgtmG2YjYp9iqPC9iPiDYqNmK2YjYstmR2Lkg2KfZhNij2K/ZhNipINi52YTZiSDZgtmG2YjYp9iqINmD2YQg2KfZhNmAIHBsYXlsaXN0cyAoNeKAkzEwINiv2YLYp9im2YIpLiDZg9mEINil2LTZiiDZhdmGINmH2YjZhtiMINmI2K3Yp9mE2Kkg2YPZhCDZiNin2K3YryDYqtit2KouPC9wPgogICAgICAgIDxkaXYgY2xhc3M9IndyYXAiPjx0YWJsZT48dGhlYWQ+PHRyPjx0aD7Yp9mE2LTYutmE2Kk8L3RoPjx0aD7Yp9mE2K3Yp9mE2Kk8L3RoPjx0aCBjbGFzcz0iaGlkZS1tIj7YqNmE2ZHYtDwvdGg+PHRoIGNsYXNzPSJoaWRlLW0iPtij2K7YrzwvdGg+PC90cj48L3RoZWFkPjx0Ym9keSBpZD0iZXBnLXJ1bnMiPjwvdGJvZHk+PC90YWJsZT48L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJ3cmFwIj48dGFibGU+PHRoZWFkPjx0cj48dGg+2KfZhNiv2YTZitmEPC90aD48dGg+2KfZhNit2KfZhNipPC90aD48dGg+2YTZiNmK2YYg2YjYp9i12YQ8L3RoPjx0aCBjbGFzcz0iaGlkZS1tIj7YqNix2KfZhdisPC90aD48dGggY2xhc3M9ImhpZGUtbSI+2KLYrtixINiq2K3Yr9mK2Ks8L3RoPjwvdHI+PC90aGVhZD48dGJvZHkgaWQ9ImVwZy1zcmMiPjwvdGJvZHk+PC90YWJsZT48L2Rpdj4KICAgICAgPC9kaXY+CiAgICAgIDxkaXYgY2xhc3M9ImNhcmQiPgogICAgICAgIDxkaXYgY2xhc3M9ImNhcmQtaCI+PGgyPti02Ygg2KjZitmI2LXZhCDZhNmE2KrYt9io2YrZgjwvaDI+PC9kaXY+CiAgICAgICAgPGRpdiBjbGFzcz0id3JhcCI+PHRhYmxlPjx0aGVhZD48dHI+PHRoPtmG2YjYuSDYp9mE2YXYtdiv2LE8L3RoPjx0aD7ZgtmG2YjYp9iqINmB2YrZh9inINio2LHYp9mF2Kw8L3RoPjx0aD7ZhNmI2YrZhiDZiNin2LXZhDwvdGg+PC90cj48L3RoZWFkPjx0Ym9keSBpZD0iZXBnLWtpbmRzIj48L3Rib2R5PjwvdGFibGU+PC9kaXY+CiAgICAgIDwvZGl2PgogICAgICA8ZGl2IGNsYXNzPSJjYXJkIj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkLWgiPjxkaXYgY2xhc3M9InRvb2xzIiBpZD0iZXBnLXBscyI+PC9kaXY+CiAgICAgICAgICA8aW5wdXQgY2xhc3M9InNlYXJjaCIgaWQ9ImVwZy1xIiBwbGFjZWhvbGRlcj0i2KfYqNit2Ksg2LnZhiDZgtmG2KfYqdiMINmF2KzZhdmI2LnYqSDYo9mIINiv2YTZitmE4oCmIj48L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJ0b29scyIgc3R5bGU9InBhZGRpbmc6MTBweCAxOHB4IiBpZD0iZXBnLWYiPjwvZGl2PgogICAgICAgIDxkaXYgY2xhc3M9InRvb2xzIiBzdHlsZT0icGFkZGluZzowIDE4cHggMTBweCI+PHNlbGVjdCBpZD0iZXBnLWciIGNsYXNzPSJnc2VsIj48b3B0aW9uIHZhbHVlPSIiPtmD2YQg2KfZhNmF2KzZhdmI2LnYp9iqPC9vcHRpb24+PC9zZWxlY3Q+PC9kaXY+CiAgICAgICAgPHAgY2xhc3M9Im11dGVkIiBzdHlsZT0icGFkZGluZzowIDE4cHggOHB4O2ZvbnQtc2l6ZToxMi41cHgiPtin2LbYuti3IDxiPuKcj++4jyDYutmK2ZHYsSDYp9mE2K/ZhNmK2YQ8L2I+INij2Ygg2LnZhNmJINij2Yog2YLZhtin2Kk6INio2KrYtNmI2YEg2KfZhNio2LHZhtin2YXYrCDZg9in2YXZhCDZhdi5INin2YTZiNmC2Kog2YjYp9mE2YjYtdmB2Iwg2YjZhdmGINmI2YrZhiDYrNin2Yog2K/ZhNmK2YTZh9in2Iwg2YjYqNiq2YLYr9ixINiq2LrZitmR2LEg2K/ZhNmK2YTZh9inINmF2YYg2YfZiNmGIOKAlCDYqNmK2KrYt9io2ZHZgiDYudmE2YkgR2l0SHViINmE2K3Yp9mE2Ycg2K7ZhNin2YQg2K/Zgtin2KbZgi48L3A+CiAgICAgICAgPGRpdiBjbGFzcz0id3JhcCI+PHRhYmxlPjx0aGVhZD48dHI+PHRoPtin2YTZgtmG2KfYqTwvdGg+PHRoIGNsYXNzPSJoaWRlLW0iPtin2YTZhdis2YXZiNi52Kk8L3RoPjx0aD7Yp9mE2K/ZhNmK2YQ8L3RoPjx0aD7Zh9iz2YcgLyDYqNi52K/Zh9inPC90aD48L3RyPjwvdGhlYWQ+PHRib2R5IGlkPSJlcGctY2giPjwvdGJvZHk+PC90YWJsZT48L2Rpdj4KICAgICAgICA8cCBjbGFzcz0ibXV0ZWQiIHN0eWxlPSJwYWRkaW5nOjhweCAxOHB4IiBpZD0iZXBnLW1vcmUiPjwvcD4KICAgICAgPC9kaXY+CiAgICA8L3NlY3Rpb24+CgogICAgPHNlY3Rpb24gaWQ9InYtcHJvbW8iIGNsYXNzPSJoaWRlIj4KICAgICAgPGRpdiBjbGFzcz0iY2FyZCI+CiAgICAgICAgPGRpdiBjbGFzcz0iY2FyZC1oIj48aDI+2YPZiNivINis2K/ZitivPC9oMj48c3BhbiBjbGFzcz0ibXV0ZWQiIGlkPSJwcm9tby1uIj48L3NwYW4+PC9kaXY+CiAgICAgICAgPGRpdiBzdHlsZT0icGFkZGluZzoxNHB4IDE4cHg7ZGlzcGxheTpmbGV4O2dhcDoxMHB4O2ZsZXgtd3JhcDp3cmFwO2FsaWduLWl0ZW1zOmVuZCI+CiAgICAgICAgICA8ZGl2PjxsYWJlbD7ZhNmF2YrZhtifICjZhdmE2KfYrdi42Kkg2KXZhNmDKTwvbGFiZWw+PGlucHV0IGlkPSJwbm90ZSIgcGxhY2Vob2xkZXI9ItmF2KvZhNin2Ys6INij2KjZiCDYo9it2YXYryI+PC9kaXY+CiAgICAgICAgICA8ZGl2PjxsYWJlbD7Yp9mE2LnYr9ivPC9sYWJlbD48c2VsZWN0IGlkPSJwY291bnQiPjxvcHRpb24+MTwvb3B0aW9uPjxvcHRpb24+Mzwvb3B0aW9uPjxvcHRpb24+NTwvb3B0aW9uPjxvcHRpb24+MTA8L29wdGlvbj48L3NlbGVjdD48L2Rpdj4KICAgICAgICAgIDxidXR0b24gY2xhc3M9ImJ0biIgaWQ9InBnZW4iPu+8iyDYo9i12K/YsTwvYnV0dG9uPgogICAgICAgIDwvZGl2PgogICAgICAgIDxkaXYgY2xhc3M9IndyYXAiPjx0YWJsZT4KICAgICAgICAgIDx0aGVhZD48dHI+PHRoPtin2YTZg9mI2K88L3RoPjx0aD7ZhNmF2YrZhjwvdGg+PHRoPtin2YTYrdin2YTYqTwvdGg+PHRoPjwvdGg+PC90cj48L3RoZWFkPgogICAgICAgICAgPHRib2R5IGlkPSJwdGIiPjwvdGJvZHk+PC90YWJsZT48L2Rpdj4KICAgICAgPC9kaXY+CiAgICA8L3NlY3Rpb24+CgogICAgPHNlY3Rpb24gaWQ9InYtcGF5IiBjbGFzcz0iaGlkZSI+CiAgICAgIDxkaXYgY2xhc3M9ImNhcmQiPgogICAgICAgIDxkaXYgY2xhc3M9ImNhcmQtaCI+PGgyPtin2YTYr9mB2Lkg2K/Yp9iu2YQg2KfZhNiq2LfYqNmK2YI8L2gyPjxzcGFuIGNsYXNzPSJtdXRlZCIgaWQ9InBheS1zdCI+PC9zcGFuPjwvZGl2PgogICAgICAgIDxkaXYgc3R5bGU9InBhZGRpbmc6MTRweCAxOHB4O21heC13aWR0aDo2NDBweCI+CiAgICAgICAgICA8cCBjbGFzcz0ibXV0ZWQiIHN0eWxlPSJmb250LXNpemU6MTMuNXB4O2xpbmUtaGVpZ2h0OjEuOCI+2KfZhNmE2Yog2YXYpyDYudmG2K/ZhyBQcm9tbyBjb2RlINio2YrYtNmI2YEg2LnZhNmJINi02KfYtNipINin2YTYqtmB2LnZitmEINiy2LEgwqtCdXkgYWNjZXNzwrsg2YXYuSBRUi4g2KjZitmB2KrYrSDZhdmGINiq2YTZgdmI2YbZhyDYtdmB2K3YqSDZgdmK2YfYpyDZg9mI2K8g2KzZh9in2LLZhyDZiNin2YTYs9i52LEg2YjYstixIDxiPlBheSB3aXRoIFZlbm1vPC9iPtiMINmI2KfZhNmF2KjZhNi6INmI2KfZhNmF2YTYp9it2LjYqSAo2YPZiNivINin2YTYrNmH2KfYsikg2YXYudio2ZHZitmK2YYg2YTYrdin2YTZh9mFLiDZhNmF2Kcg2KrZiNi12YTZgyDYp9mE2K/Zgdi52Kkg2LnZhNmJIFZlbm1v2Iwg2KfZhNmF2YTYp9it2LjYqSDZgdmK2YfYpyDZg9mI2K8g2KfZhNis2YfYp9iyOiDZgdi52ZHZhNmHINmF2YYgwqvYp9mE2KPYrNmH2LLYqcK7INiy2Yog2KfZhNi52KfYr9ipLjwvcD4KICAgICAgICAgIDxsYWJlbD7Yp9mE2LPYudixINin2YTZhNmKINio2YrYuNmH2LEg2YTZhNiy2KjZiNmGICjYsdmC2YUg2KjYp9mE2K/ZiNmE2KfYsSk8L2xhYmVsPjxpbnB1dCBpZD0icGF5LXByaWNlIiBwbGFjZWhvbGRlcj0iMjUwIiBzdHlsZT0iZGlyZWN0aW9uOmx0cjt0ZXh0LWFsaWduOmxlZnQiPgogICAgICAgICAgPGxhYmVsPtin2LPZhSDYp9mE2YXYs9iq2K7Yr9mFINi52YTZiSBWZW5tbyAo2KjYr9mI2YYgQCk8L2xhYmVsPjxpbnB1dCBpZD0icGF5LWxpbmsiIHBsYWNlaG9sZGVyPSJTYWlmLVNhdWRpIiBzdHlsZT0iZGlyZWN0aW9uOmx0cjt0ZXh0LWFsaWduOmxlZnQiPgogICAgICAgICAgPGRpdiBjbGFzcz0ic3dpdGNoIj48c3Bhbj7Yp9mE2K/Zgdi5INi02LrZkdin2YQ8L3NwYW4+PGJ1dHRvbiBjbGFzcz0idGciIGlkPSJwYXktb24iIHR5cGU9ImJ1dHRvbiI+PC9idXR0b24+PC9kaXY+CiAgICAgICAgICA8ZGl2IHN0eWxlPSJtYXJnaW4tdG9wOjEycHgiPjxidXR0b24gY2xhc3M9ImJ0biIgaWQ9InBheS1zYXZlIj7YrdmB2Lg8L2J1dHRvbj4gPHNwYW4gY2xhc3M9Im11dGVkIiBpZD0icGF5LW1zZyI+PC9zcGFuPjwvZGl2PgogICAgICAgIDwvZGl2PgogICAgICA8L2Rpdj4KICAgIDwvc2VjdGlvbj4KCiAgICA8c2VjdGlvbiBpZD0idi1oZWxwIiBjbGFzcz0iaGlkZSI+CiAgICAgIDxkaXYgY2xhc3M9ImhlbHAiPgogICAgICAgIDxkaXYgY2xhc3M9ImNhcmQiPjxoMj7Ystio2YjZhiDYrNiv2YrYrzwvaDI+PG9sPjxsaT7Yp9mE2LLYqNmI2YYg2YrZhtiy2ZHZhCBTQVVESS5UVjog2KjYqti32KjZitmCIDxiPkRvd25sb2FkZXI8L2I+INio2YrZg9iq2Kgg2KfZhNix2YLZhSA8YiBzdHlsZT0iZm9udC1zaXplOjEuMjVlbTtsZXR0ZXItc3BhY2luZzoxcHgiPjM1MDcxNDU8L2I+IOKGkCBHbyAo2KPZiCDYp9mE2LHYp9io2LcgPGI+c2F1ZGkxdHYudWsvYXBrPC9iPikg4oCUINiv2KfZitmF2KfZiyDYotiu2LEg2YbYs9iu2KkuINmE2YTYotmK2YHZiNmGOiA8Yj5odHRwOi8vc2F1ZGkxdHYudWs8L2I+IMK3INi12YHYrdipINin2YTYqti52YTZitmF2KfYqjogPGI+c2F1ZGkxdHYudWsvZ2V0PC9iPjwvbGk+PGxpPtio2YrYt9mE2Lkg2LnZhNmJINi02KfYtNiq2Ycg2YPZiNivINmF2YYgOCDYo9ix2YLYp9mFLjwvbGk+PGxpPtmH2YjZhjog77yLINis2YfYp9iyINis2K/ZitivIOKGkCDYp9mD2KrYqCDYp9mE2YPZiNivINmI2KfZhNin2LPZhSDZiNin2YTZgCBwbGF5bGlzdCDZiNin2YTZitmI2LLYsS48L2xpPjxsaT7Yp9mE2LLYqNmI2YYg2YrZg9io2LMgUmVsb2FkIOKAlCDYrtmE2LUuPC9saT48L29sPjwvZGl2PgogICAgICAgIDxkaXYgY2xhc3M9ImNhcmQiPjxoMj7Yo9mD2KvYsSDZhdmGIHBsYXlsaXN0PC9oMj48b2w+PGxpPtin2YHYqtitINin2YTYrNmH2KfYsiDihpAg2YLYs9mFIMKrUGxheWxpc3RzINil2LbYp9mB2YrYqcK7LjwvbGk+PGxpPtin2K7Yqtin2LEg2KfZhNmAIHBsYXlsaXN0INmI2KfZg9iq2Kgg2KfZhNmK2YjYstixINmI2KfZhNio2KfYs9mI2YjYsdivIOKGkCDYo9i22YEuPC9saT48bGk+2KfZhNiy2KjZiNmGINio2YrYrtiq2KfYsSDYqNmK2YbZh9mFINmF2YYgwqtQbGF5bGlzdHPCuyDYqNin2YTYqti32KjZitmCLjwvbGk+PC9vbD48L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkIj48aDI+2KrYrNiv2YrYryDZiNil2YrZgtin2YE8L2gyPjxvbD48bGk+2KfZgdiq2K0g2KfZhNis2YfYp9iyIOKGkCDYo9iy2LHYp9ixICszMCAvICs5MCAvICszNjUg2YrZiNmFLjwvbGk+PGxpPsKr2KfZhNis2YfYp9iyINi02LrZkdin2YTCuyDYqti32YHZitmHINio2YrZiNmC2YEg2KfZhNiu2K/ZhdipINmB2YjYsdin2Ysg2LnZhtivINin2YTYstio2YjZhi48L2xpPjxsaT7Yp9mE2KPYrNmH2LLYqSDYp9mE2YTZiiDYqNiq2YbYqtmH2Yog2K7ZhNin2YQgNyDYo9mK2KfZhSDYqNiq2LfZhNi5INio2KfZhNij2LXZgdixLjwvbGk+PC9vbD48L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkIj48aDI+2KfZhNij2YXYp9mGPC9oMj48b2w+PGxpPtin2YTZitmI2LLYsSDZiNin2YTYqNin2LPZiNmI2LHYryDZhdit2YHZiNi42YrZhiDZhdi02YHZkdix2YrZhi48L2xpPjxsaT7Yp9mE2KjYp9iz2YjZiNix2K8g2YXYpyDYqNmK2LHYrNi5INmK2LjZh9ixINmH2YjZhiDYo9io2K/Yp9mLIOKAlCDYp9iq2LHZg9mHINmB2KfYttmKINmE2YrYqNmC2Ykg2KfZhNmC2K/ZitmFLjwvbGk+PGxpPtix2KfYqNi3INin2YTYqti32KjZitmCOiA8c3BhbiBjbGFzcz0iY29kZSI+c2F1ZGkxLjFzYWlmc2F1ZGkud29ya2Vycy5kZXYvYXBrPC9zcGFuPjwvbGk+PC9vbD48L2Rpdj4KICAgICAgPC9kaXY+CiAgICA8L3NlY3Rpb24+CiAgPC9tYWluPgo8L2Rpdj4KCjxkaXYgY2xhc3M9InNjcmltIiBpZD0iZXNjcmltIj48L2Rpdj4KPGRpdiBjbGFzcz0iZHJhd2VyIiBpZD0iZWRyYXdlciI+CiAgPGRpdiBjbGFzcz0iZGgiPjxkaXY+PGgyIGlkPSJldCI+PC9oMj48ZGl2IGNsYXNzPSJtdXRlZCIgaWQ9ImVzdWIiPjwvZGl2PjwvZGl2PjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgaWQ9ImV4MiI+4pyVPC9idXR0b24+PC9kaXY+CiAgPGRpdiBjbGFzcz0iZGIiIGlkPSJlYm9keSI+PC9kaXY+CjwvZGl2Pgo8ZGl2IGNsYXNzPSJzY3JpbSIgaWQ9InNjcmltIj48L2Rpdj4KPGRpdiBjbGFzcz0iZHJhd2VyIiBpZD0iZHJhd2VyIj4KICA8ZGl2IGNsYXNzPSJkaCI+PGRpdj48aDIgaWQ9ImR0Ij7YrNmH2KfYsiDYrNiv2YrYrzwvaDI+PGRpdiBjbGFzcz0ibXV0ZWQiIGlkPSJkc3ViIj48L2Rpdj48L2Rpdj48YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGlkPSJkeCI+4pyVPC9idXR0b24+PC9kaXY+CiAgPGRpdiBjbGFzcz0iZGIiPgogICAgPGRpdiBjbGFzcz0ic2VjIj4KICAgICAgPGgzPuKRoCDYp9mE2KzZh9in2LIg2YjYp9mE2LLYqNmI2YY8L2gzPgogICAgICA8bGFiZWw+2YPZiNivINin2YTYrNmH2KfYsiAoOCDYo9ix2YLYp9mFINmF2YYg2LTYp9i02Kkg2KfZhNiy2KjZiNmGKTwvbGFiZWw+PGlucHV0IGlkPSJjb2RlIiBpbnB1dG1vZGU9Im51bWVyaWMiIG1heGxlbmd0aD0iOSIgcGxhY2Vob2xkZXI9IjEyMzQgNTY3OCIgY2xhc3M9ImNvZGUiIHN0eWxlPSJ0ZXh0LWFsaWduOnJpZ2h0Ij4KICAgICAgPGxhYmVsPtin2LPZhSDYp9mE2LLYqNmI2YY8L2xhYmVsPjxpbnB1dCBpZD0ibmFtZSIgcGxhY2Vob2xkZXI9ItmF2KvZhNin2Ys6INij2KjZiCDYo9it2YXYryI+ICAgICAgIDxsYWJlbD7Yp9mE2YXYrNmF2YjYudipICjYp9mE2KPYrNmH2LLYqSDYqNmG2YHYsyDYp9mE2YXYrNmF2YjYudipINio2KrYqtiy2KfZhdmGINmF2YHYttmE2KrZh9inINmI2KXZg9mF2KfZhCDYp9mE2YXYtNin2YfYr9ipKTwvbGFiZWw+PGlucHV0IGlkPSJncnAiIHBsYWNlaG9sZGVyPSLZhdir2YTYp9mLOiBTYWlmIiBtYXhsZW5ndGg9IjQwIj4gICAgICAgPGxhYmVsPtin2YTYp9iz2YUg2LnZhNmJINi02KfYtNipINin2YTYqtix2K3ZitioIChXZWxjb21lIOKApik8L2xhYmVsPjxpbnB1dCBpZD0id25hbWUiIHBsYWNlaG9sZGVyPSLZhdir2YTYp9mLOiBMYWl0aCIgbWF4bGVuZ3RoPSIzMCI+CiAgICAgIDxkaXYgY2xhc3M9InN3aXRjaCI+PHNwYW4+2KfZhNis2YfYp9iyINi02LrZkdin2YQ8L3NwYW4+PGJ1dHRvbiBjbGFzcz0idGcgb24iIGlkPSJhY3QiIHR5cGU9ImJ1dHRvbiI+PC9idXR0b24+PC9kaXY+CiAgICA8L2Rpdj4KICAgIDxkaXYgY2xhc3M9InNlYyI+CiAgICAgIDxoMz7ikaEg2KfZhNmAIFBsYXlsaXN0INin2YTYo9iz2KfYs9mK2Kk8L2gzPgogICAgICA8bGFiZWw+UGxheWxpc3Q8L2xhYmVsPjxzZWxlY3QgaWQ9InBsIj48L3NlbGVjdD4KICAgICAgPGRpdiBjbGFzcz0iZ3JpZDIiPgogICAgICAgIDxkaXY+PGxhYmVsPtin2YTZitmI2LLYsTwvbGFiZWw+PGlucHV0IGlkPSJ1IiBhdXRvY29tcGxldGU9Im9mZiI+PC9kaXY+CiAgICAgICAgPGRpdj48bGFiZWw+2KfZhNio2KfYs9mI2YjYsdivPC9sYWJlbD48aW5wdXQgaWQ9InAiIHR5cGU9InBhc3N3b3JkIiBhdXRvY29tcGxldGU9Im5ldy1wYXNzd29yZCI+PC9kaXY+CiAgICAgIDwvZGl2PgogICAgICA8ZGl2IGNsYXNzPSJtdXRlZCIgaWQ9ImxoaW50IiBzdHlsZT0iZm9udC1zaXplOjEyLjVweDttYXJnaW4tdG9wOjZweCI+PC9kaXY+CiAgICA8L2Rpdj4KICAgIDxkaXYgY2xhc3M9InNlYyI+CiAgICAgIDxoMz7ikaIg2KfZhNin2LTYqtix2KfZgzwvaDM+CiAgICAgIDxsYWJlbD7ZitmG2KrZh9mKINio2KrYp9ix2YrYriAo2YHYp9i22YogPSDYqNiv2YjZhiDYp9mG2KrZh9in2KEpPC9sYWJlbD48aW5wdXQgaWQ9ImV4IiB0eXBlPSJkYXRlIj4KICAgICAgPGRpdiBjbGFzcz0icXVpY2siPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgZGF0YS1hZGQ9IjMwIj4rMzAg2YrZiNmFPC9idXR0b24+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBkYXRhLWFkZD0iOTAiPis5MCDZitmI2YU8L2J1dHRvbj48YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGRhdGEtYWRkPSIxODAiPis2INi02YfZiNixPC9idXR0b24+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBkYXRhLWFkZD0iMzY1Ij4r2LPZhtipPC9idXR0b24+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBkYXRhLWFkZD0iMCI+2KjYr9mI2YYg2KfZhtiq2YfYp9ihPC9idXR0b24+PC9kaXY+CiAgICA8L2Rpdj4KICAgIDxkaXYgY2xhc3M9InNlYyIgaWQ9InhzZWMiPgogICAgICA8aDM+4pGjIFBsYXlsaXN0cyDYpdi22KfZgdmK2Kk8L2gzPgogICAgICA8ZGl2IGlkPSJ4bGlzdCI+PC9kaXY+CiAgICAgIDxkaXYgY2xhc3M9ImdyaWQyIiBzdHlsZT0ibWFyZ2luLXRvcDo2cHgiPjxkaXY+PGxhYmVsPlBsYXlsaXN0PC9sYWJlbD48c2VsZWN0IGlkPSJ4cGwiPjwvc2VsZWN0PjwvZGl2PjxkaXY+PC9kaXY+CiAgICAgICAgPGRpdj48bGFiZWw+2KfZhNmK2YjYstixPC9sYWJlbD48aW5wdXQgaWQ9Inh1IiBhdXRvY29tcGxldGU9Im9mZiI+PC9kaXY+PGRpdj48bGFiZWw+2KfZhNio2KfYs9mI2YjYsdivPC9sYWJlbD48aW5wdXQgaWQ9InhwIiB0eXBlPSJwYXNzd29yZCIgYXV0b2NvbXBsZXRlPSJuZXctcGFzc3dvcmQiPjwvZGl2PjwvZGl2PgogICAgICA8ZGl2IHN0eWxlPSJtYXJnaW4tdG9wOjEwcHgiPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgaWQ9InhhZGQiPu+8iyDYo9i22YEgcGxheWxpc3Q8L2J1dHRvbj48L2Rpdj4KICAgIDwvZGl2PgogICAgPGRpdiBjbGFzcz0ic2VjIGhpZGUiIGlkPSJsc2VjIj4KICAgICAgPGgzPvCflJIg2KfZhNix2KfYqNi3INin2YTYrtin2LU8L2gzPgogICAgICA8ZGl2IGNsYXNzPSJtdXRlZCIgc3R5bGU9ImZvbnQtc2l6ZToxMi41cHg7bGluZS1oZWlnaHQ6MS43Ij7Ysdin2KjYtyDZhNmH2LDYpyDYp9mE2KzZh9in2LIg2YTYrdin2YTZhyDYqNiv2YQg2KfZhNix2KfYqNi3INin2YTYudin2YUuIDxiPtix2KfYqNi3INis2K/ZitivPC9iPiDYqNmK2LPZg9mR2LEg2KfZhNmC2K/ZitmFINmB2YjYsdin2YvYjCDZiNin2YTYqti32KjZitmCINi52YbYryDYp9mE2LLYqNmI2YYg2KjZitin2K7YryDYp9mE2KzYr9mK2K8g2YTYrdin2YTZhyAo2KPZiNmEINmF2Kcg2YrZgdiq2K0g2KPZiCDZitmD2KjYsyBSZWxvYWQpLiDYp9mE2LHYp9io2Lcg2KfZhNi52KfZhSDYqNmK2LbZhCDYtNi62ZHYp9mEINmE2YTYo9is2YfYstipINin2YTYq9in2YbZitipLjwvZGl2PgogICAgICA8ZGl2IGlkPSJsc3RhdGUiIHN0eWxlPSJtYXJnaW4tdG9wOjhweDtmb250LXNpemU6MTNweCI+PC9kaXY+CiAgICAgIDxkaXYgc3R5bGU9Im1hcmdpbi10b3A6OHB4O2Rpc3BsYXk6ZmxleDtnYXA6MTBweDtmbGV4LXdyYXA6d3JhcCI+PGJ1dHRvbiBjbGFzcz0iYnRuIHNtIiBpZD0ibG5ldyI+2LHYp9io2Lcg2K7Yp9i1INis2K/ZitivPC9idXR0b24+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBpZD0ibG9mZiI+2LHYrNmR2LnZhyDZhNmE2LHYp9io2Lcg2KfZhNi52KfZhTwvYnV0dG9uPjwvZGl2PgogICAgPC9kaXY+CiAgICA8ZGl2IGNsYXNzPSJzZWMiIGlkPSJ2c2VjIj4KICAgICAgPGgzPuKRpCBWUE48L2gzPgogICAgICA8ZGl2IGNsYXNzPSJtdXRlZCIgc3R5bGU9ImZvbnQtc2l6ZToxMi41cHg7bWFyZ2luLWJvdHRvbTo0cHgiPtmF2YTZgSBXaXJlR3VhcmQgKFByb3RvbiDYo9mIINi62YrYsdmHKTo8L2Rpdj4KICAgICAgPGRpdiBjbGFzcz0ibXV0ZWQiIHN0eWxlPSJmb250LXNpemU6MTIuNXB4O2xpbmUtaGVpZ2h0OjEuNyI+2YTZg9mEINis2YfYp9iyINit2LPYp9ioIFByb3RvbiDZhdis2KfZhtmKINiu2KfYtSDZgdmK2Yc6IDxiPmFjY291bnQucHJvdG9udnBuLmNvbTwvYj4g4oaQIERvd25sb2FkcyDihpAgPGI+V2lyZUd1YXJkIGNvbmZpZ3VyYXRpb248L2I+IOKGkCBQbGF0Zm9ybTogQW5kcm9pZCDihpAg2LPZitix2YHYsSDZhdis2KfZhtmKIChGcmVlKSDihpAgQ3JlYXRlIOKGkCBEb3dubG9hZC4g2KfZgdiq2K0g2KfZhNmF2YTZgSAo4oCOLmNvbmYpINmI2KfZhNi12YIg2YPZhCDYp9mE2YTZiiDZgdmK2Ycg2YfZiNmGLiDYp9mE2KPYrNmH2LLYqSDYp9mE2YTZiiDZhdinINil2YTZh9inIFZQTiDZh9mI2YYg2YXYpyDYqNmK2LjZh9ix2YTZh9inINiu2YrYp9ixIFZQTiDYo9io2K/Yp9mLLjwvZGl2PgogICAgICA8ZGl2IGlkPSJ2c3RhdGUiIHN0eWxlPSJtYXJnaW4tdG9wOjhweDtmb250LXNpemU6MTNweCI+PC9kaXY+CiAgICAgIDx0ZXh0YXJlYSBpZD0idmNvbmYiIHJvd3M9IjciIHNwZWxsY2hlY2s9ImZhbHNlIiBwbGFjZWhvbGRlcj0iW0ludGVyZmFjZV0mIzEwO1ByaXZhdGVLZXkgPSDigKYmIzEwO0FkZHJlc3MgPSAxMC4yLjAuMi8zMiYjMTA7JiMxMDtbUGVlcl0mIzEwO1B1YmxpY0tleSA9IOKApiYjMTA7RW5kcG9pbnQgPSDigKY6NTE4MjAiIHN0eWxlPSJ3aWR0aDoxMDAlO21hcmdpbi10b3A6OHB4O2RpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpsZWZ0O2ZvbnQtZmFtaWx5Om1vbm9zcGFjZTtmb250LXNpemU6MTJweCI+PC90ZXh0YXJlYT4KICAgICAgPGRpdiBzdHlsZT0ibWFyZ2luLXRvcDo4cHg7ZGlzcGxheTpmbGV4O2dhcDoxMHB4Ij4KICAgICAgICA8YnV0dG9uIGNsYXNzPSJidG4gc20iIGlkPSJ2c2F2ZSI+2K3Zgdi4INin2YTZgCBWUE48L2J1dHRvbj4KICAgICAgICA8YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGlkPSJ2ZGVsIj7YtNmK2YQg2KfZhNmAIFZQTjwvYnV0dG9uPgogICAgICA8L2Rpdj4KICAgIDwvZGl2PgogICAgPGRpdiBjbGFzcz0ic2VjIiBpZD0iY3NlYyI+CiAgICAgIDxoMz7wn4+gINmD2KfZhdmK2LHYp9iqINin2YTYqNmK2KogKExpdmUgSG9tZSk8L2gzPgogICAgICA8ZGl2IGNsYXNzPSJtdXRlZCIgc3R5bGU9ImZvbnQtc2l6ZToxMi41cHg7bGluZS1oZWlnaHQ6MS43Ij7YrNmH2KfYsiDYp9mE2KrYs9is2YrZhCAoTlZSKSDYqtio2LkgRGFodWEuIDxiPtin2YTYo9mB2LbZhCDZiNin2YTYo9ir2KjYqjog2KfZhNi52YbZiNin2YYg2KfZhNmF2KjYp9i02LE8L2I+ICjZhti32KfZgiBERE5TINij2YggSVAg2KfZhNi52KfZhSkg2YXYuSDYqtit2YjZitmEINmF2YbZgdiwIDU1NCDYqNin2YTYsdin2YjYqtixIOKAlCDYqNmK2LTYqti62YQg2KjYtNmD2YTZhtinINin2YTZg9in2YXZhCDYqNiv2YjZhiDYo9mKINiz2YrYsdmB2LEg2YjYs9mK2LcuINil2LDYpyDZhdinINmB2Yog2LnZhtmI2KfZhiDZhdio2KfYtNix2Iwg2KjZitis2LHZkdioINi52YYg2LfYsdmK2YIg2LPYrdin2KjYqSBEYWh1YSDYqNin2YTYsdmC2YUg2KfZhNiq2LPZhNiz2YTZiiAoU04pLiDYp9mE2KPYrNmH2LLYqSDYp9mE2YTZiiDZhdinINil2YTZh9inINmD2KfZhdmK2LHYp9iqINmH2YjZhiDZhdinINio2YrYuNmH2LHZhNmH2Kcg2LLYsSBMaXZlIEhvbWUuINmF2Kcg2YHZiiDYqtiz2KzZitmEOiDYqNirINmF2KjYp9i02LEg2KjYsy48L2Rpdj4KICAgICAgPGRpdiBpZD0iY3N0YXRlIiBzdHlsZT0ibWFyZ2luLXRvcDo4cHg7Zm9udC1zaXplOjEzcHgiPjwvZGl2PgogICAgICA8ZGl2IHN0eWxlPSJkaXNwbGF5OmdyaWQ7Z3JpZC10ZW1wbGF0ZS1jb2x1bW5zOjFmciAxZnI7Z2FwOjhweDttYXJnaW4tdG9wOjhweCI+CiAgICAgICAgPGlucHV0IGlkPSJjaG9zdCIgcGxhY2Vob2xkZXI9Itin2YTYudmG2YjYp9mGINin2YTZhdio2KfYtNixOiBERE5TINij2YggSVAgKNin2YTYo9mB2LbZhCkiIHN0eWxlPSJkaXJlY3Rpb246bHRyO3RleHQtYWxpZ246bGVmdCI+CiAgICAgICAgPGlucHV0IGlkPSJjcnBvcnQiIHR5cGU9Im51bWJlciIgbWluPSIxIiBtYXg9IjY1NTM1IiBwbGFjZWhvbGRlcj0i2YXZhtmB2LAgUlRTUCAoNTU0KSIgc3R5bGU9ImRpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpsZWZ0Ij4KICAgICAgICA8aW5wdXQgaWQ9ImNzbiIgcGxhY2Vob2xkZXI9Itij2Ygg2KfZhNix2YLZhSDYp9mE2KrYs9mE2LPZhNmKIFNOICjYs9it2KfYqNipKSIgc3R5bGU9ImRpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpsZWZ0Ij4KICAgICAgICA8aW5wdXQgaWQ9ImNjaCIgdHlwZT0ibnVtYmVyIiBtaW49IjEiIG1heD0iNjQiIHBsYWNlaG9sZGVyPSLYudiv2K8g2KfZhNmD2KfZhdmK2LHYp9iqIiBzdHlsZT0iZGlyZWN0aW9uOmx0cjt0ZXh0LWFsaWduOmxlZnQiPgogICAgICAgIDxpbnB1dCBpZD0iY3VzZXIiIHBsYWNlaG9sZGVyPSLYp9iz2YUg2KfZhNmF2LPYqtiu2K/ZhSAoYWRtaW4pIiBhdXRvY29tcGxldGU9Im9mZiIgc3R5bGU9ImRpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpsZWZ0Ij4KICAgICAgICA8aW5wdXQgaWQ9ImNwYXNzIiB0eXBlPSJwYXNzd29yZCIgcGxhY2Vob2xkZXI9Itio2KfYs9mI2LHYryDYp9mE2YAgTlZSIiBhdXRvY29tcGxldGU9Im5ldy1wYXNzd29yZCIgc3R5bGU9ImRpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpsZWZ0Ij4KICAgICAgPC9kaXY+CiAgICAgIDxkaXYgc3R5bGU9Im1hcmdpbi10b3A6OHB4O2Rpc3BsYXk6ZmxleDtnYXA6MTBweCI+CiAgICAgICAgPGJ1dHRvbiBjbGFzcz0iYnRuIHNtIiBpZD0iY3NhdmUiPtit2YHYuCDYp9mE2YPYp9mF2YrYsdin2Ko8L2J1dHRvbj4KICAgICAgICA8YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGlkPSJjZGVsIj7YtNmK2YQg2KfZhNmD2KfZhdmK2LHYp9iqPC9idXR0b24+CiAgICAgIDwvZGl2PgogICAgPC9kaXY+CiAgICA8ZGl2IGNsYXNzPSJtc2ciIGlkPSJzbSI+PC9kaXY+CiAgPC9kaXY+CiAgPGRpdiBjbGFzcz0iZGYiPjxidXR0b24gY2xhc3M9ImJ0biIgaWQ9InNhdmUiPtit2YHYuDwvYnV0dG9uPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCIgaWQ9ImNhbmNlbCI+2KXZhNi62KfYoTwvYnV0dG9uPjxzcGFuIGNsYXNzPSJzcGFjZXIiIHN0eWxlPSJmbGV4OjEiPjwvc3Bhbj48YnV0dG9uIGNsYXNzPSJidG4gcmVkIGhpZGUiIGlkPSJkZWwiPtit2LDZgSDYp9mE2KzZh9in2LI8L2J1dHRvbj48L2Rpdj4KPC9kaXY+CjxkaXYgY2xhc3M9InRvYXN0IiBpZD0idG9hc3QiPjwvZGl2PgoKPHNjcmlwdD4KY29uc3QgJCA9IChpZCkgPT4gZG9jdW1lbnQuZ2V0RWxlbWVudEJ5SWQoaWQpOwpjb25zdCBhcGkgPSAocCwgYikgPT4geyBjb25zdCBhYyA9IG5ldyBBYm9ydENvbnRyb2xsZXIoKSwgdCA9IHNldFRpbWVvdXQoKCkgPT4gYWMuYWJvcnQoKSwgMjAwMDApOwogIHJldHVybiBmZXRjaCgnL2FkbWluL2FwaS8nICsgcCwgYiA/IHsgbWV0aG9kOiAnUE9TVCcsIGhlYWRlcnM6IHsgJ0NvbnRlbnQtVHlwZSc6ICdhcHBsaWNhdGlvbi9qc29uJyB9LCBib2R5OiBKU09OLnN0cmluZ2lmeShiKSwgY3JlZGVudGlhbHM6ICdzYW1lLW9yaWdpbicsIGNhY2hlOiAnbm8tc3RvcmUnLCBzaWduYWw6IGFjLnNpZ25hbCB9IDogeyBjcmVkZW50aWFsczogJ3NhbWUtb3JpZ2luJywgY2FjaGU6ICduby1zdG9yZScsIHNpZ25hbDogYWMuc2lnbmFsIH0pCiAgLnRoZW4oYXN5bmMgKHIpID0+ICh7IG9rOiByLm9rLCAuLi4oYXdhaXQgci5qc29uKCkuY2F0Y2goKCkgPT4gKHt9KSkpIH0pKQogIC5jYXRjaCgoKSA9PiAoeyBvazogZmFsc2UsIGVycm9yOiAn2YXYpyDZiNi12YQg2YTZhNiz2YrYsdmB2LEg4oCUINis2LHZkdioINmF2LHYqSDYq9in2YbZitipJyB9KSkuZmluYWxseSgoKSA9PiBjbGVhclRpbWVvdXQodCkpOyB9Owpjb25zdCBlc2MgPSAocykgPT4gU3RyaW5nKHMgPz8gJycpLnJlcGxhY2UoL1smPD4iJ10vZywgKGMpID0+ICh7ICcmJzogJyZhbXA7JywgJzwnOiAnJmx0OycsICc+JzogJyZndDsnLCAnIic6ICcmcXVvdDsnLCAiJyI6ICcmIzM5OycgfVtjXSkpOwpjb25zdCBEQVkgPSA4NjQwMDAwMDsKY29uc3QgYWdvID0gKHQpID0+IHsgaWYgKCF0KSByZXR1cm4gJ+KAlCc7IGNvbnN0IG0gPSBNYXRoLnJvdW5kKChEYXRlLm5vdygpIC0gdCkgLyA2MDAwMCk7IHJldHVybiBtIDwgMSA/ICfYp9mE2KLZhicgOiBtIDwgNjAgPyBgJHttfSDYr9mC2YrZgtipYCA6IG0gPCAxNDQwID8gYCR7TWF0aC5yb3VuZChtIC8gNjApfSDYs9in2LnYqWAgOiBgJHtNYXRoLnJvdW5kKG0gLyAxNDQwKX0g2YrZiNmFYDsgfTsKY29uc3QgZGF5ID0gKHQpID0+IHQgPyBuZXcgRGF0ZSh0KS50b0lTT1N0cmluZygpLnNsaWNlKDAsIDEwKSA6ICcnOwpjb25zdCBwcmV0dHkgPSAoYykgPT4gYy5yZXBsYWNlKC8oXGR7NH0pKFxkezR9KS8sICckMSAkMicpOwpsZXQgZGV2cyA9IFtdLCBwbGF5bGlzdHMgPSBbXSwgZmlsdGVyID0gJ2FsbCcsIGVkaXRpbmcgPSBudWxsOwoKZnVuY3Rpb24gdG9hc3QodCkgeyBjb25zdCBlID0gJCgndG9hc3QnKTsgZS50ZXh0Q29udGVudCA9IHQ7IGUuY2xhc3NMaXN0LmFkZCgnc2hvdycpOyBjbGVhclRpbWVvdXQoZS5fdCk7IGUuX3QgPSBzZXRUaW1lb3V0KCgpID0+IGUuY2xhc3NMaXN0LnJlbW92ZSgnc2hvdycpLCAyNjAwKTsgfQoKZnVuY3Rpb24gc3RhdGUoZCkgewogIGNvbnN0IG5vdyA9IERhdGUubm93KCk7CiAgaWYgKCFkLmFjdGl2ZSkgcmV0dXJuIHsgazogJ29mZicsIHQ6ICfZhdmI2YLZiNmBJyB9OwogIGlmIChkLmV4cGlyZXMgJiYgZC5leHBpcmVzIDwgbm93KSByZXR1cm4geyBrOiAnZXhwJywgdDogJ9mF2YbYqtmH2YonIH07CiAgaWYgKCFkLmhhc19sb2dpbiB8fCAhZC5wbGF5bGlzdCkgcmV0dXJuIHsgazogJ3dhaXQnLCB0OiAn2KjYp9mG2KrYuNin2LEg2KfZhNiq2YHYudmK2YQnIH07CiAgaWYgKGQuZXhwaXJlcyAmJiBkLmV4cGlyZXMgLSBub3cgPCA3ICogREFZKSByZXR1cm4geyBrOiAnc29vbicsIHQ6IGDZitmG2KrZh9mKINiu2YTYp9mEICR7TWF0aC5tYXgoMSwgTWF0aC5jZWlsKChkLmV4cGlyZXMgLSBub3cpIC8gREFZKSl9INmK2YjZhWAgfTsKICByZXR1cm4geyBrOiAnb24nLCB0OiAn2LTYutmR2KfZhCcgfTsKfQovLyBjb25uZWN0ZWQgPSB0aGUgYXBwJ3Mgb3duIHNpZ24gaW4gdGhlIGxhc3QgMyBtaW51dGVzICgxNyBEZWMgMjAyNjogb3RoZXIgY2FsbHMgbWFkZSBhIFRWIHRoYXQgd2FzIG9mZiBsb29rIG9uKQpjb25zdCBpc09ubGluZSA9IChkKSA9PiBkLnBpbmdfdCAhPSBudWxsID8gKGQucGluZ190ID4gMCAmJiBEYXRlLm5vdygpIC0gZC5waW5nX3QgPCAzICogNjAwMDApIDogKGQuc2VlbiAmJiBEYXRlLm5vdygpIC0gZC5zZWVuIDwgMyAqIDYwMDAwKTsgICAvLyB0aGUgYXBwIHNheXMgaXQgaXMgb3BlbiBldmVyeSBtaW51dGUgKDUgRGVjIDIwMjYpCi8vIHdoYXQgdGhlIGRldmljZSBpcyB3YXRjaGluZyBub3cgKHRvbGQgYnkgdGhlIGFwcCBldmVyeSAxMDAgcykgb3Igd2F0Y2hlZCBsYXN0CmNvbnN0IEtJTkQgPSB7IGxpdmU6ICfwn5O6JywgbW92aWU6ICfwn46sJywgc2VyaWVzOiAn8J+OnicsIHJlY29yZGluZzogJ+KPuicsIHZpZGVvOiAn4pa2JyB9Owpjb25zdCBpc1dhdGNoaW5nID0gKGQpID0+IGQubm93X3QgJiYgRGF0ZS5ub3coKSAtIGQubm93X3QgPCAyICogNjAwMDA7ICAgLy8gd2hhdCBwbGF5cyBpcyBzYWlkIGV2ZXJ5IDQ1IHMKLy8gd2hlcmUgdGhlIGRldmljZSBpcyBub3csIGZyb20gaXRzIGludGVybmV0OiBmbGFnICsgY291bnRyeSArIGNpdHksIGFuZCDwn5SSIHdoZW4gaXQgY29tZXMgdGhyb3VnaCBvdXIgVlBOCmNvbnN0IGZsYWcgPSAoYykgPT4gYyAmJiBjLmxlbmd0aCA9PT0gMiA/IFN0cmluZy5mcm9tQ29kZVBvaW50KC4uLlsuLi5jLnRvVXBwZXJDYXNlKCldLm1hcCgoeCkgPT4gMTI3Mzk3ICsgeC5jaGFyQ29kZUF0KDApKSkgOiAnJzsKZnVuY3Rpb24gd2hlcmUoZCkgewogIGlmICghZC5jb3VudHJ5KSByZXR1cm4gJyc7CiAgbGV0IG4gPSBkLmNvdW50cnk7IHRyeSB7IG4gPSBuZXcgSW50bC5EaXNwbGF5TmFtZXMoWydhciddLCB7IHR5cGU6ICdyZWdpb24nIH0pLm9mKGQuY291bnRyeSkgfHwgZC5jb3VudHJ5OyB9IGNhdGNoIChlKSB7fQogIGNvbnN0IHYgPSBkLm9uX3ZwbiA/ICcgPHNwYW4gY2xhc3M9InZwbm9uIj7wn5SSIFZQTiDYtNi62ZHYp9mEPC9zcGFuPicgOiBkLmhhc192cG4gPyAnIDxzcGFuIGNsYXNzPSJtdXRlZCI+wrcgVlBOINmF2LfZgdmKPC9zcGFuPicgOiAnJzsKICByZXR1cm4gYDxzbWFsbCBjbGFzcz0id2hlcmUiPvCfk40gJHtmbGFnKGQuY291bnRyeSl9ICR7ZXNjKG4pfSR7ZC5jaXR5ID8gJyDCtyAnICsgZXNjKGQuY2l0eSkgOiAnJ30ke3Z9PC9zbWFsbD5gOwp9CmZ1bmN0aW9uIHdhdGNoaW5nKGQpIHsKICBpZiAoIWQubm93X3QgfHwgIWQubm93X3RpdGxlKSByZXR1cm4gJyc7CiAgY29uc3Qgd2hhdCA9IGAke0tJTkRbZC5ub3dfa2luZF0gfHwgJ+KWtid9ICR7ZXNjKGQubm93X3RpdGxlKX0ke2Qubm93X3BsYXlsaXN0ID8gJyA8c3BhbiBjbGFzcz0ibXV0ZWQiPsK3ICcgKyBlc2MoZC5ub3dfcGxheWxpc3QpICsgJzwvc3Bhbj4nIDogJyd9YDsKICByZXR1cm4gaXNXYXRjaGluZyhkKSA/IGA8c21hbGwgY2xhc3M9Im5vd29uIj48c3BhbiBjbGFzcz0ib25saW5lIj48L3NwYW4+2YrYtNin2YfYryDYp9mE2KLZhjogJHt3aGF0fTwvc21hbGw+YCA6IGA8c21hbGwgY2xhc3M9Im5vd29mZiI+2KLYrtixINmF2LTYp9mH2K/YqSAo2YLYqNmEICR7YWdvKGQubm93X3QpfSk6ICR7d2hhdH08L3NtYWxsPmA7Cn0KCmFzeW5jIGZ1bmN0aW9uIGluaXQoKSB7CiAgY29uc3QgcyA9IGF3YWl0IGFwaSgnc3RhdGUnKTsKICBwbGF5bGlzdHMgPSBzLnBsYXlsaXN0cyB8fCBbXTsKICBjb25zdCBvcHRzID0gcGxheWxpc3RzLm1hcCgocCkgPT4gYDxvcHRpb24gdmFsdWU9IiR7ZXNjKHApfSI+JHtlc2MocCl9PC9vcHRpb24+YCkuam9pbignJyk7CiAgJCgncGwnKS5pbm5lckhUTUwgPSBvcHRzOyAkKCd4cGwnKS5pbm5lckhUTUwgPSBvcHRzOwogIGlmIChzLnNpZ25lZCkgcmV0dXJuIHNob3coKTsKICAkKCdsb2dpbicpLmNsYXNzTGlzdC5yZW1vdmUoJ2hpZGUnKTsKICBpZiAocy5zZXR1cCkgeyAkKCdsdCcpLnRleHRDb250ZW50ID0gJ9ij2YjZhCDZhdix2Kk6INin2K7Yqtin2LEg2YPZhNmF2Kkg2LPYsSDZhNmE2KXYr9in2LHYqSc7ICQoJ2xoJykudGV4dENvbnRlbnQgPSAnOCDYo9it2LHZgSDYudmE2Ykg2KfZhNij2YLZhC4g2YfYp9mKINin2YTZg9mE2YXYqSDYqNiq2K/YrtmE2YMg2LnZhNmJINin2YTZhdmI2YLYuSDZhdmGINij2Yog2KzZh9in2LIuJzsgJCgncHcnKS5hdXRvY29tcGxldGUgPSAnbmV3LXBhc3N3b3JkJzsgfQogICQoJ3B3JykuZm9jdXMoKTsKfQokKCdnbycpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgY29uc3QgciA9IGF3YWl0IGFwaSgnbG9naW4nLCB7IHBhc3N3b3JkOiAkKCdwdycpLnZhbHVlLCBzZXR1cDogbmV3IFVSTFNlYXJjaFBhcmFtcyhsb2NhdGlvbi5zZWFyY2gpLmdldCgnc2V0dXAnKSB8fCAnJyB9KTsKICBpZiAoci5vaykgeyAkKCdwdycpLnZhbHVlID0gJyc7IHNob3coKTsgfSBlbHNlICQoJ2xtJykudGV4dENvbnRlbnQgPSByLmVycm9yIHx8ICfYrti32KMnOwp9OwokKCdwdycpLm9ua2V5ZG93biA9IChlKSA9PiB7IGlmIChlLmtleSA9PT0gJ0VudGVyJykgJCgnZ28nKS5jbGljaygpOyB9OwokKCdvdXQnKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4geyBhd2FpdCBhcGkoJ2xvZ291dCcsIHt9KTsgbG9jYXRpb24ucmVsb2FkKCk7IH07CgpmdW5jdGlvbiBzaG93KCkgeyAkKCdsb2dpbicpLmNsYXNzTGlzdC5hZGQoJ2hpZGUnKTsgJCgnYXBwJykuY2xhc3NMaXN0LnJlbW92ZSgnaGlkZScpOyBsb2FkKCk7IH0KCmNvbnN0IFZJRVdTID0geyBkYXNoOiBbJ9mE2YjYrdipINin2YTYqtit2YPZhScsICfZhti42LHYqSDYs9ix2YrYudipINi52YTZiSDZg9mEINin2YTYo9is2YfYstipJ10sIGRldnM6IFsn2KfZhNij2KzZh9iy2KknLCAn2YPZhCDYp9mE2LLYqNin2YrZhiDigJQg2KfYtti62Lcg2LnZhNmJINij2Yog2KzZh9in2LIg2YTYqti52K/ZitmE2YcnXSwgcHJvbW86IFsnUHJvbW8gY29kZXMnLCAn2YPZhCDZg9mI2K8g2KjZiti02KrYutmEINmF2LHYqSDZiNit2K/YqSDYudmE2Ykg2KzZh9in2LIg2YjYp9it2K8nXSwgcGF5OiBbJ9in2YTYr9mB2LknLCAn2KfZhNmE2Yog2KjYsdinINin2YTYr9in2KbYsdipINio2YrYr9mB2Lkg4oCUINmI2KfZhNmE2Yog2KzZiNmR2KfZh9inINio2YrYp9iu2K8gUHJvbW8gY29kZSddLCBoZWxwOiBbJ9i32LHZitmC2Kkg2KfZhNin2LPYqtiu2K/Yp9mFJywgJ9iu2LfZiNin2Kog2LPYsdmK2LnYqSddLCBlcGc6IFsn2KfZhNiv2YTZitmEIChFUEcpJywgJ9mD2YQg2YXYtdin2K/YsSDYp9mE2K/ZhNmK2YQg2YjZg9mEINmC2YbYp9ipOiDYtNi62ZHYp9mEINmI2YTYpyDZiNin2YLZgdiMINmI2LTZiCDYudmE2YrZh9inINmH2LPZhyddIH07CmxldCBjdXJWaWV3ID0gJ2Rhc2gnOwpmdW5jdGlvbiB2aWV3KHYpIHsKICBjdXJWaWV3ID0gdjsKICBkb2N1bWVudC5xdWVyeVNlbGVjdG9yQWxsKCcubmF2W2RhdGEtdl0nKS5mb3JFYWNoKChuKSA9PiBuLmNsYXNzTGlzdC50b2dnbGUoJ29uJywgbi5kYXRhc2V0LnYgPT09IHYpKTsKICBjb25zdCBvbiA9IGRvY3VtZW50LnF1ZXJ5U2VsZWN0b3IoJy5uYXYub24nKTsgaWYgKG9uICYmIG9uLnNjcm9sbEludG9WaWV3ICYmIGlubmVyV2lkdGggPD0gODIwKSBvbi5zY3JvbGxJbnRvVmlldyh7IGlubGluZTogJ2NlbnRlcicsIGJsb2NrOiAnbmVhcmVzdCcgfSk7CiAgT2JqZWN0LmtleXMoVklFV1MpLmZvckVhY2goKGspID0+ICQoJ3YtJyArIGspLmNsYXNzTGlzdC50b2dnbGUoJ2hpZGUnLCBrICE9PSB2KSk7CiAgJCgndnQnKS50ZXh0Q29udGVudCA9IFZJRVdTW3ZdWzBdOyAkKCd2cycpLnRleHRDb250ZW50ID0gVklFV1Nbdl1bMV07CiAgaWYgKHYgPT09ICdwcm9tbycpIGxvYWRQcm9tb3MoKTsKICBpZiAodiA9PT0gJ3BheScpIGxvYWRQYXkoKTsKICBpZiAodiA9PT0gJ2VwZycpIGxvYWRFcGcoKTsKfQovLyAtLS0tLS0tLS0tIHRoZSBndWlkZSBtb25pdG9yIChvd25lciwgOCBEZWMgMjAyNik6IHJlYWQgZnJvbSB0aGUgZXBnLXN0YXR1cyBicmFuY2gsIG1hZGUgZXZlcnkgMzAgbWludXRlcyAtLS0tLS0tLS0tCmNvbnN0IEVQR19SQVcgPSAnaHR0cHM6Ly9yYXcuZ2l0aHVidXNlcmNvbnRlbnQuY29tL1NhdWRpMjM3MjMvVW5pZmllZC1NRU5BLUVQRy9lcGctc3RhdHVzLyc7CmNvbnN0IFNUID0geyBvazogWyfYtNi62ZHYp9mEJywgJ3Mtb24nXSwgd2FybjogWyfYp9mG2KrYqNmHJywgJ3Mtc29vbiddLCBkb3duOiBbJ9mI2KfZgtmBJywgJ3MtZXhwJ10gfTsKY29uc3QgQ0hfU1QgPSB7IG9rOiBbJ+KckycsICdzLW9uJ10sIG5vbmU6IFsn2YXYpyDYpdmE2YfYpyDYr9mE2YrZhCcsICdzLWV4cCddLCBtaXNzaW5nOiBbJ9in2YTYr9mE2YrZhCDZhdi0INmI2KfYtdmEJywgJ3MtZXhwJ10sIGVtcHR5OiBbJ9in2YTYr9mE2YrZhCDZgdin2LbZiicsICdzLXNvb24nXSB9Owpjb25zdCBIT1cgPSB7IHdlYjogJ9il2YbYqiDYp9iu2KrYsdiq2Ycg2YXZhiDZh9mI2YYnLCBydWxlOiAn2YLYp9i52K/YqSDYq9in2KjYqtipINio2KfZhNmD2YjYrycsIG1hcDogJ9mF2LfYp9io2YLYqSDYp9mE2KfYs9mFIChjaGFubmVsX21hcCknLCBhdXRvOiAn2YXYt9in2KjZgtipINiq2YTZgtin2KbZitipINio2KfZhNin2LPZhSDZiNin2YTYr9mI2YTYqScsICcnOiAn4oCUJyB9Owpjb25zdCBocnMgPSAoaCkgPT4gaCA9PSBudWxsID8gJ+KAlCcgOiBoIDwgNDggPyBgJHtNYXRoLnJvdW5kKGgpfSDYs9in2LnYqWAgOiBgJHsoaCAvIDI0KS50b0ZpeGVkKDEpfSDZitmI2YVgOwpjb25zdCBobSA9ICh0KSA9PiB0ID8gbmV3IERhdGUodCAqIDEwMDApLnRvTG9jYWxlVGltZVN0cmluZygnZW4tR0InLCB7IGhvdXI6ICcyLWRpZ2l0JywgbWludXRlOiAnMi1kaWdpdCcgfSkgOiAnJzsKY29uc3Qgc3BhbiA9IChhLCBiKSA9PiBhID8gYDxzcGFuIGNsYXNzPSJ0bSI+JHtobShhKX3igJMke2htKGIpfTwvc3Bhbj5gIDogJyc7Ci8vIGNvbHVtbnMgb2YgYSByb3cgKHRvb2xzL2VwZ19tb25pdG9yLnB5KTogMCBpZCAxIG5hbWUgMiBncm91cCAzIGd1aWRlIDQgc3RhdGUgNSBub3cgNiBuZXh0IDcgZGVzYyA4IGFoZWFkX2ggOSBmaXJzdF9zZWVuCi8vIDEwIGtpbmQgMTEga2luZF91cGRhdGVkIDEyIGhvdyAxMyBub3dfc3RhcnQgMTQgbm93X3N0b3AgMTUgbmV4dF9zdGFydCAxNiBuZXh0X3N0b3AgMTcgbmV4dF9kZXNjCmxldCBlcGdQbCA9ICcnLCBlcGdEYXRhID0gbnVsbCwgZXBnRiA9ICdiYWQnLCBlcGdTdW0gPSBudWxsLCBlcGdJZHMgPSBudWxsLCBlcGdQZW5kaW5nID0ge30sIGVwZ0NoZWNraW5nID0gMDsKYXN5bmMgZnVuY3Rpb24gbG9hZEVwZygpIHsKICBsZXQgczsKICB0cnkgeyBzID0gYXdhaXQgKGF3YWl0IGZldGNoKEVQR19SQVcgKyAnc3VtbWFyeS5qc29uP3Q9JyArIERhdGUubm93KCksIHsgY2FjaGU6ICduby1zdG9yZScgfSkpLmpzb24oKTsgfQogIGNhdGNoIChlKSB7ICQoJ2VwZy1zcmMnKS5pbm5lckhUTUwgPSAnPHRyPjx0ZCBjb2xzcGFuPSI1IiBjbGFzcz0iZW1wdHkiPtmF2Kcg2YLYr9ix2Kog2KPZgtix2Kcg2KfZhNmB2K3YtSDigJQg2KzYsdmR2Kgg2YPZhdin2YYg2LTZiNmKPC90ZD48L3RyPic7IHJldHVybjsgfQogIGNvbnN0IGZyZXNoID0gZXBnQ2hlY2tpbmcgJiYgcy50ICogMTAwMCA+IGVwZ0NoZWNraW5nOwogIGVwZ1N1bSA9IHM7CiAgJCgnZXBnLXQnKS50ZXh0Q29udGVudCA9ICfYotiu2LEg2YHYrdi1INmC2KjZhCAnICsgYWdvKHMudCAqIDEwMDApICsgKGVwZ0NoZWNraW5nICYmICFmcmVzaCA/ICcgwrcg2KfZhNmB2K3YtSDYp9mE2KzYr9mK2K8g2LTYutmR2KfZhOKApicgOiAnJyk7CiAgaWYgKGZyZXNoKSB7IGVwZ0NoZWNraW5nID0gMDsgdG9hc3QoJ9iu2YTYtSDYp9mE2YHYrdi1IOKckycpOyB9CiAgY29uc3QgYmFkID0gcy5zb3VyY2VzLmZpbHRlcigoeCkgPT4geC5zdGF0ZSAhPT0gJ29rJykubGVuZ3RoOwogIGNvbnN0IG1pc3MgPSBzLnBsYXlsaXN0cy5yZWR1Y2UoKGEsIHApID0+IGEgKyBwLndpdGhvdXQsIDApLCBudyA9IHMucGxheWxpc3RzLnJlZHVjZSgoYSwgcCkgPT4gYSArIHAubmV3X3dpdGhvdXQsIDApOwogICQoJ2VwZy1zdGF0cycpLmlubmVySFRNTCA9IFtbJ9in2YTYo9iv2YTYqScsIHMuc291cmNlcy5sZW5ndGgsICd2YXIoLS10MiknXSwgWyfYtNi62ZHYp9mE2KknLCBzLnNvdXJjZXMubGVuZ3RoIC0gYmFkLCAndmFyKC0tYSknXSwgWyfYqNiv2YfYpyDYp9mG2KrYqNin2YcnLCBiYWQsIGJhZCA/ICd2YXIoLS1yKScgOiAndmFyKC0tYSknXSwKICAgIFsn2YLZhtmI2KfYqiDYqNmE2Kcg2K/ZhNmK2YQnLCBtaXNzLCAndmFyKC0teSknXSwgWyfYrNiv2YrYr9ipINio2YTYpyDYr9mE2YrZhCcsIG53LCBudyA/ICd2YXIoLS1yKScgOiAndmFyKC0tYSknXV0KICAgIC5tYXAoKFtsLCBuLCBjXSkgPT4gYDxkaXYgY2xhc3M9InN0YXQiPjxkaXYgY2xhc3M9ImwiPjxzcGFuIGNsYXNzPSJkb3QiIHN0eWxlPSJiYWNrZ3JvdW5kOiR7Y30iPjwvc3Bhbj4ke2x9PC9kaXY+PGRpdiBjbGFzcz0ibiI+JHtufTwvZGl2PjwvZGl2PmApLmpvaW4oJycpOwogICQoJ2VwZy1zcmMnKS5pbm5lckhUTUwgPSBzLnNvdXJjZXMubWFwKCh4KSA9PiBgPHRyPjx0ZD48Yj4ke2VzYyh4Lm5hbWUpfTwvYj48YnI+PHNtYWxsIGNsYXNzPSJtdXRlZCI+JHtlc2MoeC5maWxlKX08L3NtYWxsPjwvdGQ+CiAgICA8dGQ+PHNwYW4gY2xhc3M9InN0ICR7U1RbeC5zdGF0ZV1bMV19Ij4ke1NUW3guc3RhdGVdWzBdfTwvc3Bhbj48YnI+PHNtYWxsIGNsYXNzPSJtdXRlZCI+JHtlc2MoeC53aHkpfTwvc21hbGw+PC90ZD4KICAgIDx0ZD4ke2hycyh4LmFoZWFkX2gpfSR7eC5idWlsdCA/IGA8YnI+PHNtYWxsIGNsYXNzPSJtdXRlZCI+JHt4Lm5leHQ0OH0g2KjYsdmG2KfZhdisINio2KfZhNmAIDQ4INiz2KfYudipPC9zbWFsbD5gIDogJyd9PC90ZD48dGQgY2xhc3M9ImhpZGUtbSI+JHt4LnByb2dyYW1tZXN9PC90ZD48dGQgY2xhc3M9ImhpZGUtbSBtdXRlZCI+JHt4LnVwZGF0ZWQgPyAn2YLYqNmEICcgKyBhZ28oeC51cGRhdGVkICogMTAwMCkgOiAn4oCUJ308L3RkPjwvdHI+YCkuam9pbignJyk7CiAgJCgnZXBnLWtpbmRzJykuaW5uZXJIVE1MID0gcy5raW5kcy5maWx0ZXIoKGspID0+IGsuY2hhbm5lbHMpLm1hcCgoaykgPT4gYDx0cj48dGQ+PGI+JHtlc2Moay5uYW1lKX08L2I+JHtrLmxpbmtzLmxlbmd0aCA/ICc8YnI+PHNtYWxsIGNsYXNzPSJtdXRlZCI+JyArIGsubGlua3MubWFwKChsKSA9PiBgJHtlc2MobC5uYW1lKX06ICR7bC53aXRofSDCtyAke2hycyhsLmFoZWFkX2gpfWApLmpvaW4oJyDCtyAnKSArICc8L3NtYWxsPicgOiAnJ308L3RkPgogICAgPHRkPiR7ay53aXRofSAvICR7ay5jaGFubmVsc308L3RkPjx0ZD48c3BhbiBjbGFzcz0ic3QgJHtTVFtrLnN0YXRlXVsxXX0iPiR7aHJzKGsuYWhlYWRfaCl9PC9zcGFuPjwvdGQ+PC90cj5gKS5qb2luKCcnKTsKICAkKCdlcGctcGxzJykuaW5uZXJIVE1MID0gcy5wbGF5bGlzdHMuZmlsdGVyKChwKSA9PiBwLmNoYW5uZWxzKS5tYXAoKHApID0+IGA8YnV0dG9uIGNsYXNzPSJjaGlwJHtwLnBsYXlsaXN0ID09PSBlcGdQbCA/ICcgb24nIDogJyd9IiBkYXRhLXBsPSIke2VzYyhwLnBsYXlsaXN0KX0iPiR7ZXNjKHAucGxheWxpc3QpfSDCtyAke3Aud2l0aG91dH0g2KjZhNinINiv2YTZitmEJHtwLm5ld193aXRob3V0ID8gJyDCtyAnICsgcC5uZXdfd2l0aG91dCArICcg2KzYr9mK2K/YqScgOiAnJ308L2J1dHRvbj5gKS5qb2luKCcnKTsKICAkKCdlcGctcGxzJykucXVlcnlTZWxlY3RvckFsbCgnW2RhdGEtcGxdJykuZm9yRWFjaCgoYikgPT4gYi5vbmNsaWNrID0gKCkgPT4gb3BlblBsKGIuZGF0YXNldC5wbCkpOwogIGxvYWRQZW5kaW5nKCk7IGxvYWRSdW5zKCk7CiAgaWYgKCFlcGdQbCB8fCBmcmVzaCkgb3BlblBsKGVwZ1BsIHx8IChzLnBsYXlsaXN0cy5maW5kKChwKSA9PiBwLnBsYXlsaXN0ID09PSAnc3Ryb25nJykgfHwgcy5wbGF5bGlzdHNbMF0pLnBsYXlsaXN0KTsgZWxzZSBkcmF3RXBnKCk7Cn0KLy8gZ3VpZGUgY2hvaWNlcyBzZW50IGZyb20gaGVyZSB0aGF0IEdpdEh1YiBoYXMgbm90IHdyaXR0ZW4geWV0ICh4dHJlYW0vZXBnX3dlYl9hcHBsaWVkLmpzb24ga2VlcHMgdGhlIGxhc3Qgb25lIHdyaXR0ZW4pCmFzeW5jIGZ1bmN0aW9uIGxvYWRQZW5kaW5nKCkgewogIHRyeSB7CiAgICBjb25zdCBbZSwgYV0gPSBhd2FpdCBQcm9taXNlLmFsbChbYXBpKCdlcGctZWRpdHMnKSwgZmV0Y2goJ2h0dHBzOi8vcmF3LmdpdGh1YnVzZXJjb250ZW50LmNvbS9TYXVkaTIzNzIzL1VuaWZpZWQtTUVOQS1FUEcvbWFpbi94dHJlYW0vZXBnX3dlYl9hcHBsaWVkLmpzb24/dD0nICsgRGF0ZS5ub3coKSwgeyBjYWNoZTogJ25vLXN0b3JlJyB9KS50aGVuKChyKSA9PiByLm9rID8gci5qc29uKCkgOiB7IGxhc3Q6IDAgfSkuY2F0Y2goKCkgPT4gKHsgbGFzdDogMCB9KSldKTsKICAgIGNvbnN0IGxhc3QgPSArKGEubGFzdCB8fCAwKSwgbSA9IHt9OwogICAgKGUuZWRpdHMgfHwgW10pLmZvckVhY2goKHgpID0+IHsgY29uc3QgayA9IHgucGwgKyAnOicgKyB4LnNpZDsgaWYgKCFtW2tdIHx8IG1ba10uaWQgPCB4LmlkKSBtW2tdID0geDsgfSk7CiAgICAvLyBhIGNob2ljZSB3cml0dGVuIHRvIEdpdEh1YiBjb3VudHMgYXMgcGVuZGluZyB1bnRpbCB0aGUgZ3VpZGUgY2hlY2sgYWZ0ZXIgaXQgc2hvd3MgaXQKICAgIGVwZ1BlbmRpbmcgPSB7fTsgT2JqZWN0LmVudHJpZXMobSkuZm9yRWFjaCgoW2ssIHhdKSA9PiB7IGlmICh4LmlkID4gbGFzdCB8fCAoZXBnU3VtICYmIHgudCA+IGVwZ1N1bS50ICogMTAwMCkpIGVwZ1BlbmRpbmdba10gPSB4OyB9KTsKICAgIGRyYXdFcGcoKTsKICB9IGNhdGNoIChlcnIpIHsgfQp9CmFzeW5jIGZ1bmN0aW9uIG9wZW5QbChwbCkgewogIGVwZ1BsID0gcGw7IGRvY3VtZW50LnF1ZXJ5U2VsZWN0b3JBbGwoJyNlcGctcGxzIC5jaGlwJykuZm9yRWFjaCgoYikgPT4gYi5jbGFzc0xpc3QudG9nZ2xlKCdvbicsIGIuZGF0YXNldC5wbCA9PT0gcGwpKTsKICAkKCdlcGctY2gnKS5pbm5lckhUTUwgPSAnPHRyPjx0ZCBjb2xzcGFuPSI0IiBjbGFzcz0iZW1wdHkiPuKApjwvdGQ+PC90cj4nOwogIHRyeSB7IGVwZ0RhdGEgPSBhd2FpdCAoYXdhaXQgZmV0Y2goRVBHX1JBVyArIHBsICsgJy5qc29uP3Q9JyArIERhdGUubm93KCksIHsgY2FjaGU6ICduby1zdG9yZScgfSkpLmpzb24oKTsgfSBjYXRjaCAoZSkgeyBlcGdEYXRhID0gbnVsbDsgfQogIGNvbnN0IGdzID0gZXBnRGF0YSA/IFsuLi5uZXcgU2V0KGVwZ0RhdGEucm93cy5tYXAoKHIpID0+IHJbMl0pKV0gOiBbXSwgY3VyID0gJCgnZXBnLWcnKS52YWx1ZTsKICAkKCdlcGctZycpLmlubmVySFRNTCA9ICc8b3B0aW9uIHZhbHVlPSIiPtmD2YQg2KfZhNmF2KzZhdmI2LnYp9iqPC9vcHRpb24+JyArIGdzLm1hcCgoZykgPT4gYDxvcHRpb24ke2cgPT09IGN1ciA/ICcgc2VsZWN0ZWQnIDogJyd9PiR7ZXNjKGcpfTwvb3B0aW9uPmApLmpvaW4oJycpOwogIGRyYXdFcGcoKTsKfQpmdW5jdGlvbiBlcGdSb3dTdGF0ZShyKSB7IHJldHVybiBlcGdQZW5kaW5nW2VwZ1BsICsgJzonICsgclswXV0gPyAncGVuZGluZycgOiByWzRdOyB9CmZ1bmN0aW9uIGRyYXdFcGcoKSB7CiAgY29uc3QgRiA9IFtbJ2JhZCcsICfYqNmE2Kcg2K/ZhNmK2YQnXSwgWyduZXcnLCAn2KzYr9mK2K/YqSDYqNmE2Kcg2K/ZhNmK2YQnXSwgWydsb3cnLCAn2KjYsdin2YXYrNmH2Kcg2YLZhNmK2YTYqSAo2KPZgtmEINmF2YYgMjQg2LPYp9i52KkpJ10sIFsnd2ViJywgJ9in2K7Yqtix2KrZh9inINmF2YYg2YfZiNmGJ10sIFsnYWxsJywgJ9in2YTZg9mEJ11dOwogICQoJ2VwZy1mJykuaW5uZXJIVE1MID0gRi5tYXAoKFtrLCBsXSkgPT4gYDxidXR0b24gY2xhc3M9ImNoaXAke2VwZ0YgPT09IGsgPyAnIG9uJyA6ICcnfSIgZGF0YS1mPSIke2t9Ij4ke2x9PC9idXR0b24+YCkuam9pbignJyk7CiAgJCgnZXBnLWYnKS5xdWVyeVNlbGVjdG9yQWxsKCdbZGF0YS1mXScpLmZvckVhY2goKGIpID0+IGIub25jbGljayA9ICgpID0+IHsgZXBnRiA9IGIuZGF0YXNldC5mOyBkcmF3RXBnKCk7IH0pOwogIGlmICghZXBnRGF0YSkgeyAkKCdlcGctY2gnKS5pbm5lckhUTUwgPSAnPHRyPjx0ZCBjb2xzcGFuPSI0IiBjbGFzcz0iZW1wdHkiPtmF2Kcg2YHZiiDYqNmK2KfZhtin2Kog2YTZh9in2Yog2KfZhNmAIHBsYXlsaXN0PC90ZD48L3RyPic7IHJldHVybjsgfQogIGNvbnN0IHEgPSAkKCdlcGctcScpLnZhbHVlLnRyaW0oKS50b0xvd2VyQ2FzZSgpLCBnID0gJCgnZXBnLWcnKS52YWx1ZSwgd2VlayA9IERhdGUubm93KCkgLyAxMDAwIC0gNyAqIDg2NDAwOwogIGxldCByb3dzID0gZXBnRGF0YS5yb3dzLmZpbHRlcigocikgPT4gZXBnRiA9PT0gJ2FsbCcgfHwgKGVwZ0YgPT09ICdsb3cnID8gcls0XSA9PT0gJ29rJyAmJiByWzhdICE9IG51bGwgJiYgcls4XSA8IDI0CiAgICA6IGVwZ0YgPT09ICd3ZWInID8gclsxMl0gPT09ICd3ZWInIHx8IGVwZ1BlbmRpbmdbZXBnUGwgKyAnOicgKyByWzBdXSA6IHJbNF0gIT09ICdvaycgJiYgKGVwZ0YgPT09ICdiYWQnIHx8IHJbOV0gPj0gd2VlaykpKTsKICBpZiAoZykgcm93cyA9IHJvd3MuZmlsdGVyKChyKSA9PiByWzJdID09PSBnKTsKICBpZiAocSkgcm93cyA9IHJvd3MuZmlsdGVyKChyKSA9PiAoclsxXSArICcgJyArIHJbMl0gKyAnICcgKyByWzNdICsgJyAnICsgcls1XSkudG9Mb3dlckNhc2UoKS5pbmNsdWRlcyhxKSk7CiAgcm93cy5zb3J0KChhLCBiKSA9PiAoYls5XSA+PSB3ZWVrKSAtIChhWzldID49IHdlZWspIHx8IGFbMl0ubG9jYWxlQ29tcGFyZShiWzJdKSk7CiAgY29uc3Qgc2hvd24gPSByb3dzLnNsaWNlKDAsIDQwMCk7CiAgJCgnZXBnLWNoJykuaW5uZXJIVE1MID0gc2hvd24ubGVuZ3RoID8gc2hvd24ubWFwKChyKSA9PiB7CiAgICBjb25zdCBwZW5kID0gZXBnUGVuZGluZ1tlcGdQbCArICc6JyArIHJbMF1dOwogICAgcmV0dXJuIGA8dHIgZGF0YS1zaWQ9IiR7clswXX0iPjx0ZD48Yj4ke2VzYyhyWzFdKX08L2I+JHtyWzldID49IHdlZWsgJiYgcls0XSAhPT0gJ29rJyA/ICcgPHNwYW4gY2xhc3M9InN0IHMtc29vbiI+2KzYr9mK2K/YqTwvc3Bhbj4nIDogJyd9PHNtYWxsIGNsYXNzPSJtdXRlZCIgZGF0YS1tPiR7ZXNjKHJbMl0pfTwvc21hbGw+PC90ZD48dGQgY2xhc3M9Im11dGVkIGhpZGUtbSI+JHtlc2MoclsyXSl9PC90ZD4KICAgIDx0ZD4ke3BlbmQgPyAnPHNwYW4gY2xhc3M9InN0IHMtd2FpdCI+4o+zINio2YrYqti32KjZkdmCPC9zcGFuPicgOiBgPHNwYW4gY2xhc3M9InN0ICR7Q0hfU1Rbcls0XV1bMV19Ij4ke0NIX1NUW3JbNF1dWzBdfTwvc3Bhbj5gfSR7clszXSA/ICc8YnI+PHNtYWxsIGNsYXNzPSJtdXRlZCBjb2RlIj4nICsgZXNjKHJbM10pICsgJzwvc21hbGw+JyA6ICcnfSR7clsxMl0gPT09ICd3ZWInID8gJyA8c3BhbiBjbGFzcz0icGlsbCI+2YXZhiDZh9mI2YY8L3NwYW4+JyA6ICcnfSR7cls0XSA9PT0gJ29rJyAmJiByWzhdICE9IG51bGwgJiYgcls4XSA8IDI0ID8gJzxicj48c21hbGwgY2xhc3M9InMtc29vbiI+2KjYp9mC2YogJyArIGhycyhyWzhdKSArICc8L3NtYWxsPicgOiAnJ308YnI+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIGVjaGciIHR5cGU9ImJ1dHRvbiI+4pyP77iPINi62YrZkdixINin2YTYr9mE2YrZhDwvYnV0dG9uPjwvdGQ+CiAgICA8dGQ+JHtyWzVdID8gc3BhbihyWzEzXSwgclsxNF0pICsgJyA8Yj4nICsgZXNjKHJbNV0pICsgJzwvYj4nIDogJzxzcGFuIGNsYXNzPSJtdXRlZCI+4oCUPC9zcGFuPid9JHtyWzZdID8gJzxicj48c21hbGwgY2xhc3M9Im11dGVkIj4nICsgKHJbMTVdID8gaG0oclsxNV0pICsgJyAnIDogJ9io2LnYr9mH2Kc6ICcpICsgZXNjKHJbNl0pICsgJzwvc21hbGw+JyA6ICcnfSR7cls3XSA/ICc8YnI+PHNtYWxsIGNsYXNzPSJtdXRlZCI+JyArIGVzYyhyWzddLnNsaWNlKDAsIDE0MCkpICsgKHJbN10ubGVuZ3RoID4gMTQwID8gJ+KApicgOiAnJykgKyAnPC9zbWFsbD4nIDogJyd9PC90ZD48L3RyPmA7CiAgfSkuam9pbignJykgOiAnPHRyPjx0ZCBjb2xzcGFuPSI0IiBjbGFzcz0iZW1wdHkiPtmI2YTYpyDZgtmG2KfYqSDwn5GMPC90ZD48L3RyPic7CiAgJCgnZXBnLWNoJykucXVlcnlTZWxlY3RvckFsbCgndHJbZGF0YS1zaWRdJykuZm9yRWFjaCgodHIpID0+IHRyLm9uY2xpY2sgPSAoKSA9PiBvcGVuQ2hhbigrdHIuZGF0YXNldC5zaWQpKTsKICAkKCdlcGctbW9yZScpLnRleHRDb250ZW50ID0gcm93cy5sZW5ndGggPiBzaG93bi5sZW5ndGggPyBg2KjZitio2YrZkdmGINij2YjZhCAke3Nob3duLmxlbmd0aH0g2YXZhiAke3Jvd3MubGVuZ3RofSDigJQg2KfYs9iq2LnZhdmEINin2YTYqNit2Ksg2KPZiCDYp9mE2YXYrNmF2YjYudipYCA6IGAke3Jvd3MubGVuZ3RofSDZgtmG2KfYqWA7Cn0KJCgnZXBnLXEnKS5vbmlucHV0ID0gKCkgPT4gZHJhd0VwZygpOwokKCdlcGctZycpLm9uY2hhbmdlID0gKCkgPT4gZHJhd0VwZygpOwokKCdlcGctY2hlY2snKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ2VwZy1jaGVjaycsIHt9KTsKICBpZiAoIXIub2spIHJldHVybiB0b2FzdCgn2YXYpyDYstio2Lcg4oCUINis2LHZkdioINmD2YXYp9mGINmF2LHYqScpOwogIGVwZ0NoZWNraW5nID0gRGF0ZS5ub3coKTsgdG9hc3QoJ9i32YTYqNiqINmB2K3YtSDYrNiv2YrYryDigJQg2KfZhNmG2KrZitis2Kkg2K7ZhNin2YQg2K/ZgtmK2YLYqSDYo9mIINir2YbYqtmK2YYnKTsKICAkKCdlcGctdCcpLnRleHRDb250ZW50ICs9ICcgwrcg2KfZhNmB2K3YtSDYp9mE2KzYr9mK2K8g2LTYutmR2KfZhOKApic7Cn07Ci8vIHRoZSBidWlsZHMgYmVoaW5kIHRoZSBndWlkZXMsIHN0YXJ0ZWQgYW5kIGZvbGxvd2VkIGZyb20gaGVyZSAob3duZXIsIDggRGVjIDIwMjY6ICJub3QgdGhyb3VnaCBHaXRIdWIsIGFuZCBtb3JlCi8vIGluZm9ybWF0aW9uIik6IEdpdEh1YidzIHB1YmxpYyBsaXN0IG9mIHJ1bnMsIHJlYWQgc3RyYWlnaHQgZnJvbSB0aGUgcGFnZQpjb25zdCBSVU5TID0gW1sndXBkYXRlX2FsbF9lcGcueW1sJywgJ9io2YbYp9ihINmD2YQg2KfZhNij2K/ZhNipJ10sIFsndXBkYXRlX2FyZ29uX2VwZy55bWwnLCAn2KrYrdiv2YrYqyDYp9mE2YLZhtmI2KfYqiddLCBbJ2VwZ19tb25pdG9yLnltbCcsICfZgdit2LUg2KfZhNij2K/ZhNipJ10sIFsnZXBnX2FwcGx5LnltbCcsICfYqti62YrZitixINiv2YTZitmEINmC2YbYp9ipJ11dOwpsZXQgcnVuQXNrZWQgPSB7fTsKbGV0IHJ1bnNBdCA9IDA7CmFzeW5jIGZ1bmN0aW9uIGxvYWRSdW5zKGZvcmNlKSB7CiAgaWYgKCFmb3JjZSAmJiBEYXRlLm5vdygpIC0gcnVuc0F0IDwgNjAwMDApIHJldHVybjsKICBydW5zQXQgPSBEYXRlLm5vdygpOwogIC8vIG9uZSByZXF1ZXN0IGZvciBhbGwgZm91ciAoR2l0SHViIGFuc3dlcnMgYSBwYWdlIDYwIHRpbWVzIGFuIGhvdXIgd2l0aG91dCBhIGxvZ2luKQogIGxldCBhbGwgPSBbXTsKICB0cnkgeyBhbGwgPSAoYXdhaXQgKGF3YWl0IGZldGNoKCdodHRwczovL2FwaS5naXRodWIuY29tL3JlcG9zL1NhdWRpMjM3MjMvVW5pZmllZC1NRU5BLUVQRy9hY3Rpb25zL3J1bnM/cGVyX3BhZ2U9NjAnLCB7IGNhY2hlOiAnbm8tc3RvcmUnIH0pKS5qc29uKCkpLndvcmtmbG93X3J1bnMgfHwgW107IH0gY2F0Y2ggKGUpIHsgfQogIGlmICghYWxsLmxlbmd0aCAmJiAkKCdlcGctcnVucycpLmNoaWxkcmVuLmxlbmd0aCkgcmV0dXJuOwogIGNvbnN0IHJvd3MgPSBSVU5TLm1hcCgoW3dmLCBuYW1lXSkgPT4gW3dmLCBuYW1lLCBhbGwuZmluZCgocikgPT4gKHIucGF0aCB8fCAnJykuZW5kc1dpdGgoJy8nICsgd2YpKV0pOwogICQoJ2VwZy1ydW5zJykuaW5uZXJIVE1MID0gcm93cy5tYXAoKFt3ZiwgbmFtZSwgcl0pID0+IHsKICAgIGNvbnN0IGFza2VkID0gcnVuQXNrZWRbd2ZdICYmICghciB8fCBEYXRlLnBhcnNlKHIuY3JlYXRlZF9hdCkgPCBydW5Bc2tlZFt3Zl0gLSA2MDAwMCk7CiAgICBsZXQgc3QgPSAnPHNwYW4gY2xhc3M9Im11dGVkIj7igJQ8L3NwYW4+JywgdG9vayA9ICcnOwogICAgaWYgKGFza2VkKSBzdCA9ICc8c3BhbiBjbGFzcz0ic3Qgcy13YWl0Ij7ij7Mg2LfZhNio2KrZhyDigJQg2KjZitio2YTZkdi0INiu2YTYp9mEIDMwINir2KfZhtmK2Kk8L3NwYW4+JzsKICAgIGVsc2UgaWYgKHIpIHsKICAgICAgY29uc3QgdDAgPSBEYXRlLnBhcnNlKHIucnVuX3N0YXJ0ZWRfYXQgfHwgci5jcmVhdGVkX2F0KSwgdDEgPSByLnN0YXR1cyA9PT0gJ2NvbXBsZXRlZCcgPyBEYXRlLnBhcnNlKHIudXBkYXRlZF9hdCkgOiBEYXRlLm5vdygpOwogICAgICB0b29rID0gTWF0aC5tYXgoMSwgTWF0aC5yb3VuZCgodDEgLSB0MCkgLyA2MDAwMCkpICsgJyDYr9mC2YrZgtipJzsKICAgICAgc3QgPSByLnN0YXR1cyAhPT0gJ2NvbXBsZXRlZCcgPyBgPHNwYW4gY2xhc3M9InN0IHMtd2FpdCI+4o+zINi02LrZkdin2YQg2YfYs9mHPC9zcGFuPmAKICAgICAgICA6IHIuY29uY2x1c2lvbiA9PT0gJ3N1Y2Nlc3MnID8gJzxzcGFuIGNsYXNzPSJzdCBzLW9uIj7inJMg2K7ZhNi1INiq2YXYp9mFPC9zcGFuPicKICAgICAgICA6IHIuY29uY2x1c2lvbiA9PT0gJ2NhbmNlbGxlZCcgPyAnPHNwYW4gY2xhc3M9InN0IHMtb2ZmIj7Yo9mP2YTYutmKPC9zcGFuPicgOiAnPHNwYW4gY2xhc3M9InN0IHMtZXhwIj7inJcg2YXYpyDYstio2Lc8L3NwYW4+JzsKICAgIH0KICAgIHJldHVybiBgPHRyPjx0ZD48Yj4ke25hbWV9PC9iPjwvdGQ+PHRkPiR7c3R9PC90ZD48dGQgY2xhc3M9ImhpZGUtbSBtdXRlZCI+JHtyID8gJ9mC2KjZhCAnICsgYWdvKERhdGUucGFyc2Uoci5ydW5fc3RhcnRlZF9hdCB8fCByLmNyZWF0ZWRfYXQpKSA6ICfigJQnfTwvdGQ+PHRkIGNsYXNzPSJoaWRlLW0gbXV0ZWQiPiR7dG9va308L3RkPjwvdHI+YDsKICB9KS5qb2luKCcnKTsKfQpkb2N1bWVudC5xdWVyeVNlbGVjdG9yQWxsKCdbZGF0YS1ydW5dJykuZm9yRWFjaCgoYikgPT4gYi5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGNvbnN0IHdoYXQgPSBiLmRhdGFzZXQucnVuLCB3ZiA9IHdoYXQgPT09ICdhbGwnID8gJ3VwZGF0ZV9hbGxfZXBnLnltbCcgOiAndXBkYXRlX2FyZ29uX2VwZy55bWwnOwogIGlmICghY29uZmlybSh3aGF0ID09PSAnYWxsJyA/ICfYo9io2YbZiiDZg9mEINin2YTYo9iv2YTYqSDZhdmGINis2K/Zitiv2J8gKDEw4oCTMjAg2K/ZgtmK2YLYqSknIDogJ9ij2K3Yr9mR2Ksg2KPYr9mE2Kkg2KfZhNmC2YbZiNin2Kog2KjZg9mEINin2YTZgCBwbGF5bGlzdHPYnyAoNeKAkzEwINiv2YLYp9im2YIpJykpIHJldHVybjsKICBjb25zdCByID0gYXdhaXQgYXBpKCdlcGctcnVuJywgeyB3aGF0IH0pOwogIGlmICghci5vaykgcmV0dXJuIHRvYXN0KCfZhdinINiy2KjYtyDigJQg2KzYsdmR2Kgg2YPZhdin2YYg2YXYsdipJyk7CiAgcnVuQXNrZWRbd2ZdID0gRGF0ZS5ub3coKTsgdG9hc3QoJ9iq2YXYp9mFIOKAlCDYqNmK2KjZhNmR2LQg2K7ZhNin2YQgMzAg2KvYp9mG2YrYqdiMINmI2KjYqti02YjZgSDYrdin2YTYqtmHINmH2YjZhicpOyBsb2FkUnVucyh0cnVlKTsKfSk7CnNldEludGVydmFsKCgpID0+IHsgaWYgKCEkKCd2LWVwZycpLmNsYXNzTGlzdC5jb250YWlucygnaGlkZScpICYmICFkb2N1bWVudC5oaWRkZW4pIGxvYWRSdW5zKHRydWUpOyB9LCA5MDAwMCk7Ci8vIGEgY2hlY2sgYXNrZWQgZm9yLCBvciBhIGNob2ljZSBiZWluZyB3cml0dGVuOiBsb29rIGFnYWluIGV2ZXJ5IDMwIHNlY29uZHMgd2hpbGUgdGhlIEVQRyBwYWdlIGlzIG9wZW4Kc2V0SW50ZXJ2YWwoKCkgPT4geyBpZiAoISQoJ3YtZXBnJykuY2xhc3NMaXN0LmNvbnRhaW5zKCdoaWRlJykgJiYgKGVwZ0NoZWNraW5nIHx8IE9iamVjdC5rZXlzKGVwZ1BlbmRpbmcpLmxlbmd0aCkpIGxvYWRFcGcoKTsgfSwgMzAwMDApOwovLyAtLS0tLS0tLS0tIG9uZSBjaGFubmVsOiB0aGUgd2hvbGUgcHJvZ3JhbW1lLCB3aGVyZSBpdHMgZ3VpZGUgY29tZXMgZnJvbSwgYW5kIGNoYW5naW5nIGl0IC0tLS0tLS0tLS0KbGV0IGVjaGFuID0gbnVsbCwgZXBpY2sgPSBudWxsOwpmdW5jdGlvbiBjb3VudHJ5KHIpIHsKICAvLyB0aGUgY2hhbm5lbCdzIGNvdW50cnksIGZyb20gaXRzIGd1aWRlIGlkICgiLmFlIiwgIlBsYXlsaXN0LkFFMeKApiIpIG9yIGl0cyBncm91cCAoIkFSfCIsICLwn4em8J+HqiIpCiAgY29uc3QgaWQgPSByWzNdIHx8ICcnOwogIGxldCBtID0gaWQubWF0Y2goL1wuKFthLXpdezJ9KSQvaSkgfHwgaWQubWF0Y2goL1BsYXlsaXN0XC4oW0EtWl17Mn0pXGQvKSB8fCBpZC5tYXRjaCgvXlthLXpdOihbQS1aXXsyfSlcZC8pOwogIGlmIChtKSByZXR1cm4gbVsxXS50b0xvd2VyQ2FzZSgpOwogIGNvbnN0IGZsID0gWy4uLihyWzJdIHx8ICcnKV0uZmlsdGVyKChjKSA9PiBjLmNvZGVQb2ludEF0KDApID49IDB4MUYxRTYgJiYgYy5jb2RlUG9pbnRBdCgwKSA8PSAweDFGMUZGKS5tYXAoKGMpID0+IFN0cmluZy5mcm9tQ2hhckNvZGUoYy5jb2RlUG9pbnRBdCgwKSAtIDB4MUYxRTYgKyA5NykpLmpvaW4oJycpOwogIGlmIChmbC5sZW5ndGggPj0gMikgcmV0dXJuIGZsLnNsaWNlKDAsIDIpOwogIG0gPSAoclsyXSB8fCAnJykubWF0Y2goL15ccyooW0EtWl17Mn0pXHMqW3w6XS8pOyByZXR1cm4gbSA/IG1bMV0udG9Mb3dlckNhc2UoKSA6ICcnOwp9CmNvbnN0IGNsZWFuTmFtZSA9IChuKSA9PiBuLnJlcGxhY2UoL15bXkEtWmEtetiALdu/MC05XSsvLCAnJykucmVwbGFjZSgvXlxzKltBLVpdezIsNH1ccypbfDpdXHMqLywgJycpLnJlcGxhY2UoL1xiKFVIRHxGSER8SER8U0R8SEVWQ3w0S3w4S3xSQVd8SDI2NSlcYi9naSwgJycpLnJlcGxhY2UoL1vhtKwt4bWb4oGwLeKBuV0rL2csICcnKS50cmltKCk7CmFzeW5jIGZ1bmN0aW9uIG9wZW5DaGFuKHNpZCkgewogIGNvbnN0IHIgPSBlcGdEYXRhICYmIGVwZ0RhdGEucm93cy5maW5kKCh4KSA9PiB4WzBdID09PSBzaWQpOyBpZiAoIXIpIHJldHVybjsKICBlY2hhbiA9IHI7IGVwaWNrID0gbnVsbDsKICBjb25zdCBraW5kcyA9IChlcGdJZHMgJiYgZXBnSWRzLm5hbWVzKSB8fCB7fSwgcGVuZCA9IGVwZ1BlbmRpbmdbZXBnUGwgKyAnOicgKyBzaWRdOwogICQoJ2V0JykudGV4dENvbnRlbnQgPSByWzFdOyAkKCdlc3ViJykuaW5uZXJIVE1MID0gYCR7ZXNjKHJbMl0pfSDCtyAke2VzYyhlcGdQbCl9IMK3IDxzcGFuIGNsYXNzPSJjb2RlIj4ke3JbMF19PC9zcGFuPmA7CiAgJCgnZWJvZHknKS5pbm5lckhUTUwgPSBgCiAgICA8ZGl2IGNsYXNzPSJzZWMiPjxoMz7wn5O6INmH2LPZhzwvaDM+JHtyWzVdID8gYDxkaXYgY2xhc3M9InByb2ciPiR7c3BhbihyWzEzXSwgclsxNF0pfTxiPiR7ZXNjKHJbNV0pfTwvYj4ke3JbN10gPyAnPHA+JyArIGVzYyhyWzddKSArICc8L3A+JyA6ICc8cCBjbGFzcz0ibXV0ZWQiPtmF2Kcg2YHZiiDZiNi12YEg2YTZh9in2K8g2KfZhNio2LHZhtin2YXYrDwvcD4nfTwvZGl2PmAgOiAnPHAgY2xhc3M9Im11dGVkIj7ZhdinINmB2Yog2KjYsdmG2KfZhdisINmH2LPZhzwvcD4nfQogICAgICAke3JbNl0gPyBgPGgzIHN0eWxlPSJtYXJnaW4tdG9wOjE0cHgiPuKPrSDYqNi52K/Zh9inPC9oMz48ZGl2IGNsYXNzPSJwcm9nIj4ke3NwYW4oclsxNV0sIHJbMTZdKX08Yj4ke2VzYyhyWzZdKX08L2I+JHtyWzE3XSA/ICc8cD4nICsgZXNjKHJbMTddKSArICc8L3A+JyA6ICcnfTwvZGl2PmAgOiAnJ308L2Rpdj4KICAgIDxkaXYgY2xhc3M9InNlYyI+PGgzPvCflI4g2YXZhiDZiNmK2YYg2KzYp9mKINiv2YTZitmE2YfYpzwvaDM+PGRpdiBjbGFzcz0ia3YiPgogICAgICA8c3Bhbj7Yp9mE2K3Yp9mE2Kk8L3NwYW4+PHNwYW4+JHtwZW5kID8gJzxzcGFuIGNsYXNzPSJzdCBzLXdhaXQiPuKPsyDYqNmK2KrYt9io2ZHZgjogJyArIGVzYyhwZW5kLmVwZyA9PT0gJy0nID8gJ9io2K/ZiNmGINiv2YTZitmEJyA6IHBlbmQuZXBnIHx8ICfYsdis2YjYuSDZhNmE2KrZhNmC2KfYptmKJykgKyAnPC9zcGFuPicgOiBgPHNwYW4gY2xhc3M9InN0ICR7Q0hfU1Rbcls0XV1bMV19Ij4ke0NIX1NUW3JbNF1dWzBdfTwvc3Bhbj5gfTwvc3Bhbj4KICAgICAgPHNwYW4+2KfZhNiv2YTZitmEPC9zcGFuPjxzcGFuIGNsYXNzPSJjb2RlIiBzdHlsZT0id2hpdGUtc3BhY2U6bm9ybWFsO3dvcmQtYnJlYWs6YnJlYWstYWxsIj4ke2VzYyhyWzNdIHx8ICfigJQnKX08L3NwYW4+CiAgICAgIDxzcGFuPtin2YTZhdi12K/YsTwvc3Bhbj48c3Bhbj4ke2VzYygoZXBnU3VtICYmIGVwZ1N1bS5raW5kcy5maW5kKChrKSA9PiBrLmtpbmQgPT09IHJbMTBdKSB8fCB7fSkubmFtZSB8fCByWzEwXSB8fCAn4oCUJyl9PC9zcGFuPgogICAgICA8c3Bhbj7Zg9mK2YEg2KfZhtiu2KrYp9ixPC9zcGFuPjxzcGFuPiR7SE9XW3JbMTJdIHx8ICcnXX08L3NwYW4+CiAgICAgIDxzcGFuPtii2K7YsSDYqtit2K/ZitirINmE2YTZhdi12K/YsTwvc3Bhbj48c3Bhbj4ke3JbMTFdID8gJ9mC2KjZhCAnICsgYWdvKHJbMTFdICogMTAwMCkgOiAn4oCUJ308L3NwYW4+CiAgICAgIDxzcGFuPtmE2YjZitmGINmI2KfYtdmEPC9zcGFuPjxzcGFuPiR7aHJzKHJbOF0pfTwvc3Bhbj48L2Rpdj48L2Rpdj4KICAgIDxkaXYgY2xhc3M9InNlYyI+PGgzPuKcj++4jyDYutmK2ZHYsSDYp9mE2K/ZhNmK2YQ8L2gzPgogICAgICA8cCBjbGFzcz0ibXV0ZWQiIHN0eWxlPSJmb250LXNpemU6MTIuNXB4O21hcmdpbjo0cHggMCAwIj7Yp9io2K3YqyDYqNin2LPZhSDYp9mE2YLZhtin2KkgKNil2YbYrNmE2YrYstmKKS4g2YbZgdizINin2YTYr9mI2YTYqSDYqNiq2LfZhNi5INij2YjZhC4g2KjZitiq2LPYrNmR2YQg2LnZhNmJIEdpdEh1YiDZhNit2KfZhNmH2Iwg2YjYqNi52K8g2KjZhtin2KEg2KfZhNiv2YTZitmEICjYr9mC2KfYptmCKSDYqNmK2YjYtdmEINmE2YTYqti32KjZitmCLjwvcD4KICAgICAgPGRpdiBjbGFzcz0iZ3JpZDIiPjxkaXY+PGxhYmVsPtio2K3YqzwvbGFiZWw+PGlucHV0IGlkPSJlcSIgdmFsdWU9IiR7ZXNjKGNsZWFuTmFtZShyWzFdKSl9Ij48L2Rpdj48ZGl2PjxsYWJlbD7Yp9mE2K/ZiNmE2KkgKNit2LHZgdmK2YbYjCDZgdin2LbZiiA9INin2YTZg9mEKTwvbGFiZWw+PGlucHV0IGlkPSJlYyIgdmFsdWU9IiR7ZXNjKGNvdW50cnkocikpfSIgbWF4bGVuZ3RoPSIyIiBzdHlsZT0idGV4dC10cmFuc2Zvcm06bG93ZXJjYXNlIj48L2Rpdj48L2Rpdj4KICAgICAgPGRpdiBjbGFzcz0icGljayIgaWQ9ImVsaXN0Ij48ZGl2IGNsYXNzPSJlbXB0eSI+4oCmPC9kaXY+PC9kaXY+CiAgICAgIDxkaXYgY2xhc3M9Im1zZyIgaWQ9ImVtc2ciPjwvZGl2PgogICAgICA8ZGl2IHN0eWxlPSJkaXNwbGF5OmZsZXg7Z2FwOjhweDtmbGV4LXdyYXA6d3JhcDttYXJnaW4tdG9wOjZweCI+PGJ1dHRvbiBjbGFzcz0iYnRuIHNtIiBpZD0iZXNhdmUiIGRpc2FibGVkPtin2K3Zgdi4INin2YTYr9mE2YrZhCDYp9mE2YXYrtiq2KfYsTwvYnV0dG9uPgogICAgICAgIDxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgaWQ9ImVub25lIj7YqNiv2YjZhiDYr9mE2YrZhDwvYnV0dG9uPiR7clsxMl0gPT09ICd3ZWInID8gJzxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgaWQ9ImVhdXRvIj7Ysdis2ZHYudmHINiq2YTZgtin2KbZijwvYnV0dG9uPicgOiAnJ308L2Rpdj48L2Rpdj5gOwogICQoJ2VzY3JpbScpLmNsYXNzTGlzdC5hZGQoJ29wZW4nKTsgJCgnZWRyYXdlcicpLmNsYXNzTGlzdC5hZGQoJ29wZW4nKTsKICAkKCdlcScpLm9uaW5wdXQgPSAkKCdlYycpLm9uaW5wdXQgPSBkcmF3UGljazsKICAkKCdlc2F2ZScpLm9uY2xpY2sgPSAoKSA9PiBlcGljayAmJiBzZW5kQ2hvaWNlKGVwaWNrKTsKICAkKCdlbm9uZScpLm9uY2xpY2sgPSAoKSA9PiBzZW5kQ2hvaWNlKCctJyk7CiAgaWYgKCQoJ2VhdXRvJykpICQoJ2VhdXRvJykub25jbGljayA9ICgpID0+IHNlbmRDaG9pY2UoJycpOwogIGlmICghZXBnSWRzKSB7IHRyeSB7IGVwZ0lkcyA9IGF3YWl0IChhd2FpdCBmZXRjaChFUEdfUkFXICsgJ2lkcy5qc29uP3Q9JyArIERhdGUubm93KCksIHsgY2FjaGU6ICduby1zdG9yZScgfSkpLmpzb24oKTsgfSBjYXRjaCAoZSkgeyBlcGdJZHMgPSB7IGlkczoge30sIG5hbWVzOiB7fSB9OyB9IH0KICBkcmF3UGljaygpOwp9CmZ1bmN0aW9uIGRyYXdQaWNrKCkgewogIGlmICghZXBnSWRzIHx8ICEkKCdlbGlzdCcpKSByZXR1cm47CiAgY29uc3QgdG9rcyA9ICQoJ2VxJykudmFsdWUudG9Mb3dlckNhc2UoKS5yZXBsYWNlKC9bXmEtejAtOdiALdu/IF0rL2csICcgJykuc3BsaXQoL1xzKy8pLmZpbHRlcigodCkgPT4gdC5sZW5ndGggPiAxKTsKICBjb25zdCBjYyA9ICQoJ2VjJykudmFsdWUudHJpbSgpLnRvTG93ZXJDYXNlKCksIG5hbWVzID0gZXBnSWRzLm5hbWVzIHx8IHt9LCBvdXQgPSBbXTsKICBPYmplY3QuZW50cmllcyhlcGdJZHMuaWRzIHx8IHt9KS5mb3JFYWNoKChbaywgbGlzdF0pID0+IGxpc3QuZm9yRWFjaCgoW2lkLCBoXSkgPT4gewogICAgY29uc3QgbG93ID0gaWQudG9Mb3dlckNhc2UoKS5yZXBsYWNlKC9bXmEtejAtOV0rL2csICcgJyk7CiAgICBpZiAodG9rcy5sZW5ndGggJiYgIXRva3MuZXZlcnkoKHQpID0+IGxvdy5pbmNsdWRlcyh0KSkpIHJldHVybjsKICAgIGNvbnN0IHNhbWUgPSBjYyAmJiAobG93LmVuZHNXaXRoKCcgJyArIGNjKSB8fCBuZXcgUmVnRXhwKCdcXGInICsgY2MgKyAnXFxkJykudGVzdChsb3cpIHx8IG5ldyBSZWdFeHAoJ14nICsgY2MgKyAnXFxkJykudGVzdChsb3cuc3BsaXQoJyAnKS5wb3AoKSB8fCAnJykpOwogICAgb3V0LnB1c2goeyB2OiAoayA9PT0gJ3UnID8gJycgOiBrICsgJzonKSArIGlkLCBpZCwgaywgaCwgc2FtZSB9KTsKICB9KSk7CiAgb3V0LnNvcnQoKGEsIGIpID0+IChiLnNhbWUgLSBhLnNhbWUpIHx8ICgndW9yYWwnLmluZGV4T2YoYS5rKSAtICd1b3JhbCcuaW5kZXhPZihiLmspKSB8fCBiLmggLSBhLmgpOwogIGNvbnN0IHRvcCA9IG91dC5zbGljZSgwLCA4MCk7CiAgJCgnZWxpc3QnKS5pbm5lckhUTUwgPSB0b3AubGVuZ3RoID8gdG9wLm1hcCgobykgPT4gYDxidXR0b24gZGF0YS12PSIke2VzYyhvLnYpfSIgY2xhc3M9IiR7ZXBpY2sgPT09IG8udiA/ICdvbicgOiAnJ30iPjxzcGFuIGNsYXNzPSJjb2RlIj4ke2VzYyhvLmlkKX08L3NwYW4+PHNtYWxsIGNsYXNzPSJtdXRlZCIgc3R5bGU9IndoaXRlLXNwYWNlOm5vd3JhcCI+JHtlc2MobmFtZXNbby5rXSB8fCBvLmspfSDCtyAke2hycyhvLmgpfSR7by5zYW1lID8gJyDCtyDinJMg2YbZgdizINin2YTYr9mI2YTYqScgOiAnJ308L3NtYWxsPjwvYnV0dG9uPmApLmpvaW4oJycpCiAgICA6ICc8ZGl2IGNsYXNzPSJlbXB0eSI+2YXYpyDZhNmC2YrYqiDigJQg2KzYsdmR2Kgg2YPZhNmF2Kkg2KvYp9mG2YrYqSDYo9mIINmB2LbZkdmKINin2YTYr9mI2YTYqTwvZGl2Pic7CiAgJCgnZWxpc3QnKS5xdWVyeVNlbGVjdG9yQWxsKCdbZGF0YS12XScpLmZvckVhY2goKGIpID0+IGIub25jbGljayA9ICgpID0+IHsgZXBpY2sgPSBiLmRhdGFzZXQudjsgJCgnZXNhdmUnKS5kaXNhYmxlZCA9IGZhbHNlOyAkKCdlbXNnJykuY2xhc3NOYW1lID0gJ21zZyBvayc7ICQoJ2Vtc2cnKS50ZXh0Q29udGVudCA9ICfYp9iu2KrYsdiqOiAnICsgZXBpY2s7IGRyYXdQaWNrKCk7IH0pOwp9CmFzeW5jIGZ1bmN0aW9uIHNlbmRDaG9pY2UodikgewogIGlmICghZWNoYW4pIHJldHVybjsKICBjb25zdCByID0gYXdhaXQgYXBpKCdlcGctZWRpdCcsIHsgcGw6IGVwZ1BsLCBzaWQ6IGVjaGFuWzBdLCBlcGc6IHYsIG5hbWU6IGVjaGFuWzFdIH0pOwogIGlmICghci5vaykgeyAkKCdlbXNnJykuY2xhc3NOYW1lID0gJ21zZyBiYWQnOyAkKCdlbXNnJykudGV4dENvbnRlbnQgPSByLmVycm9yIHx8ICfZhdinINiy2KjYtyc7IHJldHVybjsgfQogIGVwZ1BlbmRpbmdbZXBnUGwgKyAnOicgKyBlY2hhblswXV0gPSB7IGlkOiByLmlkLCBlcGc6IHYsIHQ6IERhdGUubm93KCkgfTsKICB0b2FzdCh2ID09PSAnLScgPyAn2KrZhdin2YU6INio2K/ZiNmGINiv2YTZitmEIOKAlCDYqNmK2KrYt9io2ZHZgiDYrtmE2KfZhCDYr9mC2KfYptmCJyA6IHYgPyAn2KrZhdin2YUg4oCUINio2YrYqti32KjZkdmCINi52YTZiSBHaXRIdWIg2YjYqNmK2YjYtdmEINmE2YTYqti32KjZitmCINiu2YTYp9mEINiv2YLYp9im2YInIDogJ9ix2KzYuSDYqtmE2YLYp9im2Yog4oCUINio2YrYqti32KjZkdmCINiu2YTYp9mEINiv2YLYp9im2YInKTsKICBjbG9zZUVDaGFuKCk7IGRyYXdFcGcoKTsKfQpmdW5jdGlvbiBjbG9zZUVDaGFuKCkgeyAkKCdlc2NyaW0nKS5jbGFzc0xpc3QucmVtb3ZlKCdvcGVuJyk7ICQoJ2VkcmF3ZXInKS5jbGFzc0xpc3QucmVtb3ZlKCdvcGVuJyk7IGVjaGFuID0gbnVsbDsgfQokKCdleDInKS5vbmNsaWNrID0gJCgnZXNjcmltJykub25jbGljayA9IGNsb3NlRUNoYW47Ci8vIHRoZSBBbmRyb2lkIGFkbWluIGFwcCAob3duZXIsIDggRGVjIDIwMjY6ICJjb21wYXRpYmxlIHdpdGggdGhlIHBob25lLCB3aXRob3V0IGFueSBpc3N1ZSIpOiBpdHMgQmFjayBrZXkgY2xvc2VzIHdoYXQgaXMKLy8gb3BlbiBmaXJzdCwgdGhlbiBnb2VzIGJhY2sgdG8gdGhlIGRhc2hib2FyZCwgYW5kIG9ubHkgdGhlbiBsZWF2ZXM7IHB1bGwtdG8tcmVmcmVzaCBpcyBvZmYgd2hpbGUgYSBwYW5lbCBpcyBvcGVuCndpbmRvdy5zYXVkaUJhY2sgPSAoKSA9PiB7CiAgaWYgKCQoJ2VkcmF3ZXInKS5jbGFzc0xpc3QuY29udGFpbnMoJ29wZW4nKSkgeyBjbG9zZUVDaGFuKCk7IHJldHVybiB0cnVlOyB9CiAgaWYgKCQoJ2RyYXdlcicpLmNsYXNzTGlzdC5jb250YWlucygnb3BlbicpKSB7IGNsb3NlRHJhd2VyKCk7IHJldHVybiB0cnVlOyB9CiAgaWYgKGN1clZpZXcgIT09ICdkYXNoJyAmJiAhJCgnYXBwJykuY2xhc3NMaXN0LmNvbnRhaW5zKCdoaWRlJykpIHsgdmlldygnZGFzaCcpOyBzY3JvbGxUbygwLCAwKTsgcmV0dXJuIHRydWU7IH0KICByZXR1cm4gZmFsc2U7Cn07CmNvbnN0IHB1bGxPYnMgPSBuZXcgTXV0YXRpb25PYnNlcnZlcigoKSA9PiB7IHRyeSB7IHdpbmRvdy5TYXVkaUFwcCAmJiBTYXVkaUFwcC5zZXRQdWxsKCEkKCdlZHJhd2VyJykuY2xhc3NMaXN0LmNvbnRhaW5zKCdvcGVuJykgJiYgISQoJ2RyYXdlcicpLmNsYXNzTGlzdC5jb250YWlucygnb3BlbicpKTsgfSBjYXRjaCAoZSkgeyB9IH0pOwpbJ2RyYXdlcicsICdlZHJhd2VyJ10uZm9yRWFjaCgoaWQpID0+IHB1bGxPYnMub2JzZXJ2ZSgkKGlkKSwgeyBhdHRyaWJ1dGVzOiB0cnVlLCBhdHRyaWJ1dGVGaWx0ZXI6IFsnY2xhc3MnXSB9KSk7Ci8vIC0tLS0tLS0tLS0gcGF5bWVudCAtLS0tLS0tLS0tCmFzeW5jIGZ1bmN0aW9uIGxvYWRQYXkoKSB7CiAgY29uc3QgciA9IGF3YWl0IGFwaSgncGF5Jyk7CiAgJCgncGF5LXByaWNlJykudmFsdWUgPSByLnByaWNlIHx8ICcnOyAkKCdwYXktbGluaycpLnZhbHVlID0gci5saW5rIHx8ICcnOyAkKCdwYXktb24nKS5jbGFzc0xpc3QudG9nZ2xlKCdvbicsICEhci5vbik7CiAgJCgncGF5LXN0JykudGV4dENvbnRlbnQgPSAoci5vbiA/ICfYtNi62ZHYp9mEJyA6ICfZhdi32YHZiicpICsgKHIubGluayA/ICcgwrcgVmVubW8gQCcgKyByLmxpbmsucmVwbGFjZSgvXkAvLCAnJykgOiAnJyk7Cn0KJCgncGF5LW9uJykub25jbGljayA9ICgpID0+ICQoJ3BheS1vbicpLmNsYXNzTGlzdC50b2dnbGUoJ29uJyk7CiQoJ3BheS1zYXZlJykub25jbGljayA9IGFzeW5jICgpID0+IHsKICBjb25zdCByID0gYXdhaXQgYXBpKCdwYXknLCB7IHByaWNlOiAkKCdwYXktcHJpY2UnKS52YWx1ZS50cmltKCksIGxpbms6ICQoJ3BheS1saW5rJykudmFsdWUudHJpbSgpLCBvbjogJCgncGF5LW9uJykuY2xhc3NMaXN0LmNvbnRhaW5zKCdvbicpIH0pOwogICQoJ3BheS1tc2cnKS50ZXh0Q29udGVudCA9IHIub2sgPyAn2KfZhtit2YHYuCDinJMnIDogKHIuZXJyb3IgfHwgJ9iu2LfYoycpOyBsb2FkUGF5KCk7Cn07Ci8vIC0tLS0tLS0tLS0gcHJvbW8gY29kZXM6IG9uZSB1c2UsIG9uZSBkZXZpY2UgLS0tLS0tLS0tLQpjb25zdCBwY29kZSA9IChjKSA9PiBjLnJlcGxhY2UoLyguezR9KSguezR9KS8sICckMS0kMicpOwphc3luYyBmdW5jdGlvbiBsb2FkUHJvbW9zKCkgewogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ3Byb21vcycpOyBjb25zdCBsaXN0ID0gci5wcm9tb3MgfHwgW107CiAgY29uc3QgZnJlZSA9IGxpc3QuZmlsdGVyKChwKSA9PiAhcC51c2VkX2J5KS5sZW5ndGg7CiAgJCgncHJvbW8tbicpLnRleHRDb250ZW50ID0gYCR7ZnJlZX0g2KzYp9mH2LIgwrcgJHtsaXN0Lmxlbmd0aCAtIGZyZWV9INmF2LPYqti52YXZhGA7CiAgJCgncHRiJykuaW5uZXJIVE1MID0gbGlzdC5sZW5ndGggPyBsaXN0Lm1hcCgocCkgPT4gewogICAgY29uc3QgZCA9IHAudXNlZF9ieSA/IGRldnMuZmluZCgoeCkgPT4geC5jb2RlID09PSBwLnVzZWRfYnkpIDogbnVsbDsKICAgIGNvbnN0IHN0ID0gcC51c2VkX2J5ID8gYDxzcGFuIGNsYXNzPSJzdCBzLW9mZiI+2YXYs9iq2LnZhdmEIMK3ICR7ZXNjKGQ/Lm5hbWUgfHwgcHJldHR5KHAudXNlZF9ieSkpfSDCtyDZgtio2YQgJHthZ28ocC51c2VkX2F0KX08L3NwYW4+YCA6ICc8c3BhbiBjbGFzcz0ic3Qgcy1vbiI+2KzYp9mH2LI8L3NwYW4+JzsKICAgIHJldHVybiBgPHRyPjx0ZD48c3BhbiBjbGFzcz0iY29kZSI+JHtlc2MocGNvZGUocC5jb2RlKSl9PC9zcGFuPjwvdGQ+PHRkPiR7ZXNjKHAubm90ZSB8fCAnJyl9PC90ZD48dGQ+JHtzdH08L3RkPgogICAgICA8dGQgc3R5bGU9InRleHQtYWxpZ246bGVmdCI+JHtwLnVzZWRfYnkgPyAnJyA6IGA8YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGRhdGEtY3A9IiR7ZXNjKHBjb2RlKHAuY29kZSkpfSI+2YbYs9iuPC9idXR0b24+IGB9PGJ1dHRvbiBjbGFzcz0iYnRuIHJlZCBzbSIgZGF0YS1wZD0iJHtlc2MocC5jb2RlKX0iPtit2LDZgTwvYnV0dG9uPjwvdGQ+PC90cj5gOwogIH0pLmpvaW4oJycpIDogJzx0cj48dGQgY29sc3Bhbj0iNCIgY2xhc3M9ImVtcHR5Ij7ZhdinINmB2Yog2KPZg9mI2KfYryDigJQg2KPYtdiv2LEg2KPZiNmEINmD2YjYryDZhdmGINmB2YjZgjwvdGQ+PC90cj4nOwogICQoJ3B0YicpLnF1ZXJ5U2VsZWN0b3JBbGwoJ1tkYXRhLWNwXScpLmZvckVhY2goKGIpID0+IGIub25jbGljayA9ICgpID0+IHsgbmF2aWdhdG9yLmNsaXBib2FyZD8ud3JpdGVUZXh0KGIuZGF0YXNldC5jcCk7IHRvYXN0KCfYp9mG2KrYs9iuOiAnICsgYi5kYXRhc2V0LmNwKTsgfSk7CiAgJCgncHRiJykucXVlcnlTZWxlY3RvckFsbCgnW2RhdGEtcGRdJykuZm9yRWFjaCgoYikgPT4gYi5vbmNsaWNrID0gYXN5bmMgKCkgPT4geyBpZiAoIWNvbmZpcm0oJ9it2LDZgSDYp9mE2YPZiNiv2J8nKSkgcmV0dXJuOyBhd2FpdCBhcGkoJ3Byb21vX2RlbGV0ZScsIHsgY29kZTogYi5kYXRhc2V0LnBkIH0pOyBsb2FkUHJvbW9zKCk7IH0pOwp9CiQoJ3BnZW4nKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ3Byb21vJywgeyBuOiArJCgncGNvdW50JykudmFsdWUsIG5vdGU6ICQoJ3Bub3RlJykudmFsdWUudHJpbSgpIH0pOwogIGlmIChyLm9rKSB7ICQoJ3Bub3RlJykudmFsdWUgPSAnJzsgdG9hc3QoJ9iq2YUg2KXYtdiv2KfYsSAnICsgKHIuY29kZXMgfHwgW10pLmxlbmd0aCArICcg2YPZiNivJyk7IGxvYWRQcm9tb3MoKTsgfSBlbHNlIHRvYXN0KHIuZXJyb3IgfHwgJ9iu2LfYoycpOwp9Owpkb2N1bWVudC5xdWVyeVNlbGVjdG9yQWxsKCcubmF2W2RhdGEtdl0nKS5mb3JFYWNoKChuKSA9PiBuLm9uY2xpY2sgPSAoKSA9PiB2aWV3KG4uZGF0YXNldC52KSk7Cgphc3luYyBmdW5jdGlvbiBsb2FkKCkgewogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ2RldmljZXMnKTsKICBpZiAoci5vayA9PT0gZmFsc2UgJiYgci5lcnJvcikgeyBsb2NhdGlvbi5yZWxvYWQoKTsgcmV0dXJuOyB9CiAgZGV2cyA9IHIuZGV2aWNlcyB8fCBbXTsKICByZW5kZXJTdGF0cygpOyByZW5kZXJUYWJsZSgpOyByZW5kZXJBdHRuKCk7CiAgbG9hZEhlYWx0aCgpOwp9CmFzeW5jIGZ1bmN0aW9uIGxvYWRIZWFsdGgoKSB7CiAgY29uc3QgciA9IGF3YWl0IGFwaSgnaGVhbHRoJyk7CiAgY29uc3QgaCA9IHIuaGVhbHRoIHx8IFtdOwogICQoJ2hsLW4nKS50ZXh0Q29udGVudCA9IGgubGVuZ3RoID8gYCR7aC5sZW5ndGh9INiq2YLYsdmK2LFgIDogJyc7CiAgJCgnaGwnKS5pbm5lckhUTUwgPSBoLmxlbmd0aCA/IGgubWFwKCh4KSA9PiBgPHRyPjx0ZD48c3BhbiBjbGFzcz0ic3QgJHt4LmtpbmQgPT09ICdvZmYtYWlyJyA/ICdzLW9uJyA6IHgua2luZCA9PT0gJ2ZyZWV6ZScgPyAncy1zb29uJyA6ICdzLW9mZid9Ij4ke3gua2luZCA9PT0gJ29mZi1haXInID8gJ9mC2YbYp9ipINiz2YjYr9inINi52YbYryDYp9mE2YXYstmI2K8nIDogeC5raW5kID09PSAnZnJlZXplJyA/ICfYudmE2ZHZgtiqINin2YTYtNin2LTYqScgOiAn2KrYs9mD2ZHYsSDYqNiu2LfYoyd9PC9zcGFuPjwvdGQ+CiAgICA8dGQ+JHtlc2MoeC5uYW1lIHx8IHByZXR0eSh4LmNvZGUpKX08YnI+PHNtYWxsIGNsYXNzPSJtdXRlZCI+JHtlc2MoeC52ZXIpfSDCtyDZgtio2YQgJHthZ28oeC50KX08L3NtYWxsPjwvdGQ+CiAgICA8dGQ+PGRldGFpbHM+PHN1bW1hcnkgY2xhc3M9Im11dGVkIj7Yp9mE2KrZgdin2LXZitmEPC9zdW1tYXJ5PjxwcmUgZGlyPSJsdHIiIHN0eWxlPSJ3aGl0ZS1zcGFjZTpwcmUtd3JhcDtmb250LXNpemU6MTFweDttYXgtaGVpZ2h0OjI2MHB4O292ZXJmbG93OmF1dG8iPiR7ZXNjKHguaW5mbyl9PC9wcmU+PC9kZXRhaWxzPjwvdGQ+PC90cj5gKS5qb2luKCcnKQogICAgOiAnPHRyPjx0ZCBjbGFzcz0ibXV0ZWQiPuKckyDZiNmE2Kcg2LnYt9mEINi52YTZiSDYo9mKINis2YfYp9iyPC90ZD48L3RyPic7Cn0KJCgnaGwtY2xyJykub25jbGljayA9IGFzeW5jICgpID0+IHsgaWYgKCFjb25maXJtKCfZhdiz2K0g2YPZhCDYp9mE2KrZgtin2LHZitix2J8nKSkgcmV0dXJuOyBhd2FpdCBhcGkoJ2hlYWx0aC9jbGVhcicsIHt9KTsgbG9hZEhlYWx0aCgpOyB9OwokKCdyZWZyZXNoJykub25jbGljayA9ICgpID0+IHsgaWYgKC9TQVVESTFBZG1pbi8udGVzdChuYXZpZ2F0b3IudXNlckFnZW50KSkgcmV0dXJuIGxvY2F0aW9uLnJlbG9hZCgpOyBQcm9taXNlLmFsbChbbG9hZCgpLCBjdXJWaWV3ID09PSAnZXBnJyA/IGxvYWRFcGcoKSA6IG51bGxdKS50aGVuKCgpID0+IHRvYXN0KCfYqtmFINin2YTYqtit2K/ZitirJykpOyB9OwoKZnVuY3Rpb24gY291bnRzKCkgewogIGNvbnN0IGMgPSB7IGFsbDogZGV2cy5sZW5ndGgsIG9uOiAwLCB3YWl0OiAwLCBzb29uOiAwLCBleHA6IDAsIG9mZjogMCwgb25saW5lOiAwLCB3YXRjaDogMCB9OwogIGRldnMuZm9yRWFjaCgoZCkgPT4geyBjW3N0YXRlKGQpLmtdKys7IGlmIChpc09ubGluZShkKSkgYy5vbmxpbmUrKzsgaWYgKGlzV2F0Y2hpbmcoZCkpIGMud2F0Y2grKzsgfSk7CiAgcmV0dXJuIGM7Cn0KZnVuY3Rpb24gcmVuZGVyU3RhdHMoKSB7CiAgY29uc3QgYyA9IGNvdW50cygpOwogIGNvbnN0IFMgPSBbWydhbGwnLCAn2YPZhCDYp9mE2KPYrNmH2LLYqScsIGMuYWxsLCAndmFyKC0tdDIpJ10sIFsnb25saW5lJywgJ9mF2KrYtdmEINin2YTYotmGJywgYy5vbmxpbmUsICd2YXIoLS1hKSddLCBbJ3dhdGNoJywgJ9mK2LTYp9mH2K8g2KfZhNii2YYnLCBjLndhdGNoLCAndmFyKC0tYSknXSwgWydvbicsICfYtNi62ZHYp9mEJywgYy5vbiArIGMuc29vbiwgJ3ZhcigtLWEpJ10sCiAgICBbJ3dhaXQnLCAn2KjYp9mG2KrYuNin2LEg2KfZhNiq2YHYudmK2YQnLCBjLndhaXQsICd2YXIoLS1iKSddLCBbJ3Nvb24nLCAn2YrZhtiq2YfZiiDYrtmE2KfZhCA3INij2YrYp9mFJywgYy5zb29uLCAndmFyKC0teSknXSwgWydleHAnLCAn2YXZhtiq2YfZiicsIGMuZXhwLCAndmFyKC0tciknXSwgWydvZmYnLCAn2YXZiNmC2YjZgScsIGMub2ZmLCAndmFyKC0tdDMpJ11dOwogICQoJ3N0YXRzJykuaW5uZXJIVE1MID0gUy5tYXAoKFtrLCBsLCBuLCBjb2xdKSA9PiBgPGRpdiBjbGFzcz0ic3RhdCIgZGF0YS1mPSIke2t9Ij48ZGl2IGNsYXNzPSJsIj48c3BhbiBjbGFzcz0iZG90IiBzdHlsZT0iYmFja2dyb3VuZDoke2NvbH0iPjwvc3Bhbj4ke2x9PC9kaXY+PGRpdiBjbGFzcz0ibiI+JHtufTwvZGl2PjwvZGl2PmApLmpvaW4oJycpOwogIGRvY3VtZW50LnF1ZXJ5U2VsZWN0b3JBbGwoJy5zdGF0JykuZm9yRWFjaCgocykgPT4gcy5vbmNsaWNrID0gKCkgPT4geyBmaWx0ZXIgPSBzLmRhdGFzZXQuZjsgdmlldygnZGV2cycpOyByZW5kZXJUYWJsZSgpOyB9KTsKICBjb25zdCBGID0gW1snYWxsJywgJ9in2YTZg9mEJ10sIFsnb25saW5lJywgJ9mF2KrYtdmEINin2YTYotmGJ10sIFsnd2F0Y2gnLCAn2YrYtNin2YfYryDYp9mE2KLZhiddLCBbJ29uJywgJ9i02LrZkdin2YQnXSwgWyd3YWl0JywgJ9io2KfZhtiq2LjYp9ixINin2YTYqtmB2LnZitmEJ10sIFsnc29vbicsICfZitmG2KrZh9mKINmC2LHZitio2KfZiyddLCBbJ2V4cCcsICfZhdmG2KrZh9mKJ10sIFsnb2ZmJywgJ9mF2YjZgtmI2YEnXV07CiAgJCgnY2hpcHMnKS5pbm5lckhUTUwgPSBGLm1hcCgoW2ssIGxdKSA9PiBgPGJ1dHRvbiBjbGFzcz0iY2hpcCR7ZmlsdGVyID09PSBrID8gJyBvbicgOiAnJ30iIGRhdGEtZj0iJHtrfSI+JHtsfSA8c3BhbiBjbGFzcz0icGlsbCI+JHtrID09PSAnb24nID8gYy5vbiArIGMuc29vbiA6IGNba119PC9zcGFuPjwvYnV0dG9uPmApLmpvaW4oJycpOwogIGRvY3VtZW50LnF1ZXJ5U2VsZWN0b3JBbGwoJy5jaGlwJykuZm9yRWFjaCgoYikgPT4gYi5vbmNsaWNrID0gKCkgPT4geyBmaWx0ZXIgPSBiLmRhdGFzZXQuZjsgcmVuZGVyU3RhdHMoKTsgcmVuZGVyVGFibGUoKTsgfSk7Cn0KLy8gd2hlcmUgYSBjb2RlIHRoYXQgaXMgc3RpbGwgd2FpdGluZyBjYW1lIGZyb206IHRoZSBzaXRlIHRoYXQgb3BlbmVkIGl0LCB0aGUgbmV0d29yayBjb21wYW55IGFuZCB0aGUgYnJvd3NlcgpmdW5jdGlvbiBzcmNMaW5lKGQpIHsKICBjb25zdCB4ID0gZC5zcmM7IGlmICgheCkgcmV0dXJuICcnOwogIGNvbnN0IHVhID0geC51YSB8fCAnJywgYm90ID0gL2JvdHxjcmF3bHxzcGlkZXJ8cHJldmlld3xmYWNlYm9va2V4dGVybmFsfHdoYXRzYXBwfHRlbGVncmFtfHNsYWNrfGRpc2NvcmR8Y3VybHxweXRob258Z28taHR0cHxoZWFkbGVzc3xzY2FuL2kudGVzdCh1YSk7CiAgY29uc3QgYnIgPSAvaVBob25lLy50ZXN0KHVhKSA/ICdpUGhvbmUgU2FmYXJpJyA6IC9pUGFkLy50ZXN0KHVhKSA/ICdpUGFkJyA6IC9BbmRyb2lkLy50ZXN0KHVhKSA/ICdBbmRyb2lkJyA6IC9XaW5kb3dzLy50ZXN0KHVhKSA/ICdXaW5kb3dzJyA6IC9NYWNpbnRvc2gvLnRlc3QodWEpID8gJ01hYycgOiAvTGludXgvLnRlc3QodWEpID8gJ0xpbnV4JyA6IHVhLnNsaWNlKDAsIDQwKTsKICByZXR1cm4gYDxzbWFsbCBzdHlsZT0iZGlzcGxheTpibG9jaztjb2xvcjoke2JvdCA/ICcjZjg3MTcxJyA6ICcjOTRhM2I4J30iPvCflI4gJHtlc2MoeC5zaXRlIHx8ICc/Jyl9IMK3ICR7ZXNjKHgub3JnIHx8ICc/Jyl9JHt4LmFzbiA/ICcgKEFTJyArIHguYXNuICsgJyknIDogJyd9IMK3ICR7ZXNjKGJyKX0ke2JvdCA/ICcgwrcg2LHZiNio2YjYqicgOiAnJ308L3NtYWxsPmA7Cn0KZnVuY3Rpb24gcm93KGQpIHsKICBjb25zdCBzID0gc3RhdGUoZCk7CiAgY29uc3QgcGxzID0gKGQucGxheWxpc3QgPyBgPHNwYW4gY2xhc3M9InRhZyI+JHtlc2MoZC5wbGF5bGlzdCl9PC9zcGFuPmAgOiAnPHNwYW4gY2xhc3M9Im11dGVkIj7igJQ8L3NwYW4+JykgKyAoZC5leHRyYXMgfHwgW10pLm1hcCgoeCkgPT4gYDxzcGFuIGNsYXNzPSJ0YWciPisgJHtlc2MoeCl9PC9zcGFuPmApLmpvaW4oJycpOwogIHJldHVybiBgPHRyIGRhdGEtYz0iJHtlc2MoZC5jb2RlKX0iPjx0ZD48c3BhbiBjbGFzcz0iY29kZSI+JHtwcmV0dHkoZXNjKGQuY29kZSkpfTwvc3Bhbj48L3RkPgogICAgPHRkIGNsYXNzPSJ3aG8iPjxiPiR7ZC5uYW1lID8gZXNjKGQubmFtZSkgOiAnPHNwYW4gY2xhc3M9Im11dGVkIj7YqNiv2YjZhiDYp9iz2YU8L3NwYW4+J308L2I+PHNtYWxsPiR7ZXNjKGQubW9kZWwgfHwgJycpfTwvc21hbGw+JHt3aGVyZShkKX0ke3dhdGNoaW5nKGQpfSR7c3JjTGluZShkKX08L3RkPgogICAgPHRkPiR7cGxzfSR7ZC50b2sgPyAoZC5wcml2X3NlZW4gJiYgRGF0ZS5ub3coKSAtIGQucHJpdl9zZWVuIDwgODY0MDAwMDAgPyAnPHNwYW4gY2xhc3M9InRhZyIgc3R5bGU9ImNvbG9yOiMyMmM1NWUiPvCflJIg2LTYutmR2KfZhCDYudmE2Ykg2KfZhNix2KfYqNi3INin2YTYrtin2LUg4pyTPC9zcGFuPicgOiAnPHNwYW4gY2xhc3M9InRhZyI+8J+UkiDYrtin2LUgwrcg2YTYs9inINmF2Kcg2KfYs9iq2LnZhdmE2Yc8L3NwYW4+JykgOiAnJ30ke2QuaGFzX3ZwbiA/ICc8c3BhbiBjbGFzcz0idGFnIj7wn5uhIFZQTjwvc3Bhbj4nIDogJyd9JHtkLmhhc19jYW1zID8gJzxzcGFuIGNsYXNzPSJ0YWciPvCfj6Ag2YPYp9mF2YrYsdin2Ko8L3NwYW4+JyA6ICcnfSR7ZC5wcm9tbyA/ICc8c3BhbiBjbGFzcz0idGFnIj4nICsgKGQucHJvbW8uc3RhcnRzV2l0aCgnUEFJRCcpID8gJ/CfkrMg2K/Zgdi5JyA6ICfwn46fICcgKyBlc2MoZC5wcm9tby5yZXBsYWNlKC8oLns0fSkoLns0fSkvLCAnJDEtJDInKSkpICsgJzwvc3Bhbj4nIDogJyd9PC90ZD48dGQ+PHNwYW4gY2xhc3M9InN0IHMtJHtzLmt9Ij4ke2lzT25saW5lKGQpID8gJzxzcGFuIGNsYXNzPSJvbmxpbmUiPjwvc3Bhbj4nIDogJyd9JHtzLnR9PC9zcGFuPjwvdGQ+CiAgICA8dGQgY2xhc3M9ImhpZGUtbSBtdXRlZCI+JHthZ28oZC5zZWVuKX08L3RkPjx0ZCBjbGFzcz0iaGlkZS1tIG11dGVkIj4ke2RheShkLmV4cGlyZXMpIHx8ICfigJQnfTwvdGQ+PC90cj5gOwp9CmZ1bmN0aW9uIGJpbmRSb3dzKHRiKSB7IHRiLnF1ZXJ5U2VsZWN0b3JBbGwoJ3RyW2RhdGEtY10nKS5mb3JFYWNoKCh0cikgPT4gdHIub25jbGljayA9ICgpID0+IG9wZW5EcmF3ZXIodHIuZGF0YXNldC5jKSk7IH0KZnVuY3Rpb24gcmVuZGVyVGFibGUoKSB7CiAgY29uc3QgcSA9ICQoJ3EnKS52YWx1ZS50cmltKCkudG9Mb3dlckNhc2UoKS5yZXBsYWNlKC9ccy9nLCAnJyk7CiAgY29uc3QgbGlzdCA9IGRldnMuZmlsdGVyKChkKSA9PiB7CiAgICBjb25zdCBrID0gc3RhdGUoZCkuazsKICAgIGlmIChmaWx0ZXIgPT09ICd3YXRjaCcgPyAhaXNXYXRjaGluZyhkKSA6IGZpbHRlciA9PT0gJ29ubGluZScgPyAhaXNPbmxpbmUoZCkgOiBmaWx0ZXIgPT09ICdvbicgPyAhKGsgPT09ICdvbicgfHwgayA9PT0gJ3Nvb24nKSA6IGZpbHRlciAhPT0gJ2FsbCcgJiYgayAhPT0gZmlsdGVyKSByZXR1cm4gZmFsc2U7CiAgICBpZiAoIXEpIHJldHVybiB0cnVlOwogICAgcmV0dXJuIFtkLmNvZGUsIGQubmFtZSwgZC5wbGF5bGlzdCwgZC5tb2RlbCwgZC5ub3dfdGl0bGUsIC4uLihkLmV4dHJhcyB8fCBbXSldLnNvbWUoKHYpID0+IFN0cmluZyh2IHx8ICcnKS50b0xvd2VyQ2FzZSgpLnJlcGxhY2UoL1xzL2csICcnKS5pbmNsdWRlcyhxKSk7CiAgfSk7CiAgLy8gZGV2aWNlcyBvZiBvbmUgZ3JvdXAgKHRoZSBmaWVsZCAi2KfZhNmF2KzZhdmI2LnYqSIpIGFyZSBzaG93biB0b2dldGhlcjogdGhleSBzaGFyZSBmYXZvcml0ZXMgYW5kIGNvbnRpbnVlIHdhdGNoaW5nCiAgY29uc3QgZ3JwID0gbmV3IE1hcCgpLCBsb29zZSA9IFtdOwogIGxpc3QuZm9yRWFjaCgoZCkgPT4geyBjb25zdCBrID0gU3RyaW5nKGQuZ3JwIHx8ICcnKS50cmltKCkudG9Mb3dlckNhc2UoKTsgaWYgKCFrKSBsb29zZS5wdXNoKGQpOyBlbHNlIHsgaWYgKCFncnAuaGFzKGspKSBncnAuc2V0KGssIFtdKTsgZ3JwLmdldChrKS5wdXNoKGQpOyB9IH0pOwogIGNvbnN0IHBhcnRzID0gW107CiAgLy8gYSBncm91cCBzaG93cyBhcyBvbmUgbGluZSAob3duZXIsIDE4IERlYyAyMDI2KTogYSB0YXAgb3BlbnMgaXRzIGRldmljZXM7IG9wZW4gZ3JvdXBzIGFyZSByZW1lbWJlcmVkOyBhIHNlYXJjaCBvcGVucyBhbGwKICBbLi4uZ3JwLmVudHJpZXMoKV0uc29ydCgoYSwgYikgPT4gYVswXS5sb2NhbGVDb21wYXJlKGJbMF0pKS5mb3JFYWNoKChbaywgZHNdKSA9PiB7CiAgICBjb25zdCBvcGVuID0gISFxIHx8IG9wZW5HcnAuaGFzKGspLCBvbiA9IGRzLmZpbHRlcihpc09ubGluZSkubGVuZ3RoOwogICAgcGFydHMucHVzaChgPHRyIGNsYXNzPSJncnAiIGRhdGEtZz0iJHtlc2Moayl9IiBzdHlsZT0iY3Vyc29yOnBvaW50ZXIiPjx0ZCBjb2xzcGFuPSI2Ij48c3BhbiBzdHlsZT0iZGlzcGxheTppbmxpbmUtYmxvY2s7d2lkdGg6MTZweCI+JHtvcGVuID8gJ+KWvicgOiAn4pa4J308L3NwYW4+IPCfkaUgPGI+JHtlc2MoZHNbMF0uZ3JwKX08L2I+IDxzbWFsbCBjbGFzcz0ibXV0ZWQiPsK3ICR7ZHMubGVuZ3RofSAke2RzLmxlbmd0aCA+IDEgPyAn2KPYrNmH2LLYqScgOiAn2KzZh9in2LInfSR7b24gPyAnIMK3IDxzcGFuIHN0eWxlPSJjb2xvcjojMjJjNTVlIj7il48gJyArIG9uICsgJyDZhdiq2LXZhDwvc3Bhbj4nIDogJyd9PC9zbWFsbD48L3RkPjwvdHI+YCArIChvcGVuID8gZHMubWFwKHJvdykuam9pbignJykgOiAnJykpOwogIH0pOwogIGlmIChsb29zZS5sZW5ndGgpIHBhcnRzLnB1c2goKGdycC5zaXplID8gYDx0ciBjbGFzcz0iZ3JwIj48dGQgY29sc3Bhbj0iNiI+2KjYr9mI2YYg2YXYrNmF2YjYudipIDxzbWFsbCBjbGFzcz0ibXV0ZWQiPsK3INmF2Kcg2KjYqtiq2LLYp9mF2YYgKNit2Lcg2YXYrNmF2YjYudipINio2K7Yp9mG2KkgItin2YTZhdis2YXZiNi52KkiKTwvc21hbGw+PC90ZD48L3RyPmAgOiAnJykgKyBsb29zZS5tYXAocm93KS5qb2luKCcnKSk7CiAgJCgndGInKS5pbm5lckhUTUwgPSBsaXN0Lmxlbmd0aCA/IHBhcnRzLmpvaW4oJycpIDogYDx0cj48dGQgY29sc3Bhbj0iNiIgY2xhc3M9ImVtcHR5Ij7ZhdinINmB2Yog2KPYrNmH2LLYqSDZh9mI2YY8L3RkPjwvdHI+YDsKICBiaW5kUm93cygkKCd0YicpKTsKICAkKCd0YicpLnF1ZXJ5U2VsZWN0b3JBbGwoJ3RyW2RhdGEtZ10nKS5mb3JFYWNoKCh0cikgPT4gdHIub25jbGljayA9ICgpID0+IHsKICAgIGNvbnN0IGsgPSB0ci5kYXRhc2V0Lmc7IG9wZW5HcnAuaGFzKGspID8gb3BlbkdycC5kZWxldGUoaykgOiBvcGVuR3JwLmFkZChrKTsKICAgIHRyeSB7IGxvY2FsU3RvcmFnZS5zZXRJdGVtKCdvcGVuX2dycCcsIEpTT04uc3RyaW5naWZ5KFsuLi5vcGVuR3JwXSkpOyB9IGNhdGNoIChlKSB7fQogICAgcmVuZGVyVGFibGUoKTsKICB9KTsKfQpsZXQgb3BlbkdycCA9IG5ldyBTZXQoKTsKdHJ5IHsgb3BlbkdycCA9IG5ldyBTZXQoSlNPTi5wYXJzZShsb2NhbFN0b3JhZ2UuZ2V0SXRlbSgnb3Blbl9ncnAnKSB8fCAnW10nKSk7IH0gY2F0Y2ggKGUpIHt9CiQoJ3EnKS5vbmlucHV0ID0gcmVuZGVyVGFibGU7CmZ1bmN0aW9uIHJlbmRlckF0dG4oKSB7CiAgY29uc3Qgb3JkZXIgPSB7IHdhaXQ6IDAsIHNvb246IDEsIGV4cDogMiB9OwogIGNvbnN0IGxpc3QgPSBkZXZzLmZpbHRlcigoZCkgPT4gc3RhdGUoZCkuayBpbiBvcmRlcikuc29ydCgoYSwgYikgPT4gb3JkZXJbc3RhdGUoYSkua10gLSBvcmRlcltzdGF0ZShiKS5rXSk7CiAgJCgnYXR0bi1uJykudGV4dENvbnRlbnQgPSBsaXN0Lmxlbmd0aCA/IGAke2xpc3QubGVuZ3RofSDYrNmH2KfYsmAgOiAnJzsKICAkKCdhdHRuJykuaW5uZXJIVE1MID0gbGlzdC5sZW5ndGggPyBsaXN0Lm1hcChyb3cpLmpvaW4oJycpIDogYDx0cj48dGQgY2xhc3M9ImVtcHR5Ij7Zg9mEINi02Yog2KrZhdin2YUg4pyTIOKAlCDZhdinINmB2Yog2KPYrNmH2LLYqSDYqNin2YbYqti42KfYsSDYo9mIINmF2YbYqtmH2YrYqTwvdGQ+PC90cj5gOwogIGJpbmRSb3dzKCQoJ2F0dG4nKSk7Cn0KCi8vIC0tLS0tLS0tLS0gZHJhd2VyIC0tLS0tLS0tLS0KZnVuY3Rpb24gb3BlbkRyYXdlcihjb2RlKSB7CiAgZWRpdGluZyA9IGNvZGUgPyBkZXZzLmZpbmQoKHgpID0+IHguY29kZSA9PT0gY29kZSkgOiBudWxsOwogIGNvbnN0IGQgPSBlZGl0aW5nIHx8IHt9OwogICQoJ2R0JykudGV4dENvbnRlbnQgPSBlZGl0aW5nID8gKGQubmFtZSB8fCAn2KzZh9in2LIgJyArIHByZXR0eShkLmNvZGUpKSA6ICfYrNmH2KfYsiDYrNiv2YrYryc7CiAgJCgnZHN1YicpLmlubmVySFRNTCA9IGVkaXRpbmcgPyBgPHNwYW4gY2xhc3M9ImNvZGUiPiR7cHJldHR5KGVzYyhkLmNvZGUpKX08L3NwYW4+IMK3ICR7ZXNjKGQubW9kZWwgfHwgJycpfSDCtyDYotiu2LEg2LjZh9mI2LEgJHthZ28oZC5zZWVuKX0ke3dhdGNoaW5nKGQpID8gJzxicj4nICsgd2F0Y2hpbmcoZCkgOiAnJ31gIDogJ9in2YPYqtioINin2YTZg9mI2K8g2KfZhNmE2Yog2LjYp9mH2LEg2LnZhNmJINi02KfYtNipINin2YTYstio2YjZhic7CiAgJCgnY29kZScpLnZhbHVlID0gZC5jb2RlID8gcHJldHR5KGQuY29kZSkgOiAnJzsgJCgnY29kZScpLmRpc2FibGVkID0gZmFsc2U7CiAgJCgnbmFtZScpLnZhbHVlID0gZC5uYW1lIHx8ICcnOyAkKCd3bmFtZScpLnZhbHVlID0gZC53ZWxjb21lIHx8ICcnOyAkKCdncnAnKS52YWx1ZSA9IGQuZ3JwIHx8ICcnOyAkKCdwbCcpLnZhbHVlID0gZC5wbGF5bGlzdCB8fCBwbGF5bGlzdHNbMF0gfHwgJyc7CiAgJCgndScpLnZhbHVlID0gJyc7ICQoJ3AnKS52YWx1ZSA9ICcnOyAkKCdleCcpLnZhbHVlID0gZGF5KGQuZXhwaXJlcyk7CiAgJCgnbGhpbnQnKS50ZXh0Q29udGVudCA9IGQuaGFzX2xvZ2luID8gJ9in2YTZitmI2LLYsSDZhdit2YHZiNi4INmI2YXYtNmB2ZHYsS4g2KfZg9iq2Kgg2YrZiNiy2LEg2YjYqNin2LPZiNmI2LHYryDYrNiv2KfYryDYqNizINil2LDYpyDYqNiv2YMg2KrYutmK2ZHYsdmH2YUuJyA6ICfYp9mD2KrYqCDYp9mE2YrZiNiy2LEg2YjYp9mE2KjYp9iz2YjZiNix2K8g2KrYqNi5INin2YTZgCBwbGF5bGlzdC4nOwogICQoJ2FjdCcpLmNsYXNzTGlzdC50b2dnbGUoJ29uJywgZWRpdGluZyA/ICEhZC5hY3RpdmUgOiB0cnVlKTsKICAkKCdkZWwnKS5jbGFzc0xpc3QudG9nZ2xlKCdoaWRlJywgIWVkaXRpbmcpOyAkKCd4c2VjJykuY2xhc3NMaXN0LnRvZ2dsZSgnaGlkZScsICFlZGl0aW5nKTsgJCgndnNlYycpLmNsYXNzTGlzdC50b2dnbGUoJ2hpZGUnLCAhZWRpdGluZyk7ICQoJ2NzZWMnKS5jbGFzc0xpc3QudG9nZ2xlKCdoaWRlJywgIWVkaXRpbmcpOyBjZHJhdyhkLmhhc19jYW1zKTsKICAkKCd2Y29uZicpLnZhbHVlID0gJyc7IHZkcmF3KGQuaGFzX3Zwbik7ICQoJ2xzZWMnKS5jbGFzc0xpc3QudG9nZ2xlKCdoaWRlJywgIWVkaXRpbmcgfHwgIVBSSVZBVEVfTElOS1MpOyBsZHJhdyhkLnRvayk7CiAgcmVuZGVyRXh0cmFzKCk7ICQoJ3NtJykudGV4dENvbnRlbnQgPSAnJzsKICAkKCdzY3JpbScpLmNsYXNzTGlzdC5hZGQoJ29wZW4nKTsgJCgnZHJhd2VyJykuY2xhc3NMaXN0LmFkZCgnb3BlbicpOwogIHNldFRpbWVvdXQoKCkgPT4gKGVkaXRpbmcgPyAkKCduYW1lJykgOiAkKCdjb2RlJykpLmZvY3VzKCksIDI1MCk7Cn0KZnVuY3Rpb24gY2xvc2VEcmF3ZXIoKSB7ICQoJ3NjcmltJykuY2xhc3NMaXN0LnJlbW92ZSgnb3BlbicpOyAkKCdkcmF3ZXInKS5jbGFzc0xpc3QucmVtb3ZlKCdvcGVuJyk7IGVkaXRpbmcgPSBudWxsOyB9CiQoJ2FkZCcpLm9uY2xpY2sgPSAoKSA9PiBvcGVuRHJhd2VyKG51bGwpOwokKCdkeCcpLm9uY2xpY2sgPSAkKCdjYW5jZWwnKS5vbmNsaWNrID0gJCgnc2NyaW0nKS5vbmNsaWNrID0gY2xvc2VEcmF3ZXI7CmRvY3VtZW50LmFkZEV2ZW50TGlzdGVuZXIoJ2tleWRvd24nLCAoZSkgPT4geyBpZiAoZS5rZXkgPT09ICdFc2NhcGUnKSB7IGNsb3NlRHJhd2VyKCk7IGNsb3NlRUNoYW4oKTsgfSB9KTsKJCgnYWN0Jykub25jbGljayA9ICgpID0+ICQoJ2FjdCcpLmNsYXNzTGlzdC50b2dnbGUoJ29uJyk7CmRvY3VtZW50LnF1ZXJ5U2VsZWN0b3JBbGwoJ1tkYXRhLWFkZF0nKS5mb3JFYWNoKChiKSA9PiBiLm9uY2xpY2sgPSAoKSA9PiB7CiAgY29uc3QgbiA9ICtiLmRhdGFzZXQuYWRkOwogIGlmICghbikgeyAkKCdleCcpLnZhbHVlID0gJyc7IHJldHVybjsgfQogIGNvbnN0IGN1ciA9ICQoJ2V4JykudmFsdWUgPyBEYXRlLnBhcnNlKCQoJ2V4JykudmFsdWUpIDogMDsKICAkKCdleCcpLnZhbHVlID0gZGF5KE1hdGgubWF4KGN1ciwgRGF0ZS5ub3coKSkgKyBuICogREFZKTsKfSk7CmZ1bmN0aW9uIHJlbmRlckV4dHJhcygpIHsKICBjb25zdCB4cyA9IGVkaXRpbmc/LmV4dHJhcyB8fCBbXTsKICAkKCd4bGlzdCcpLmlubmVySFRNTCA9IHhzLmxlbmd0aCA/IHhzLm1hcCgoeCkgPT4gYDxkaXYgY2xhc3M9InhsIj48c3BhbiBjbGFzcz0idGFnIj4ke2VzYyh4KX08L3NwYW4+PGJ1dHRvbiBjbGFzcz0iYnRuIHJlZCBzbSIgZGF0YS14PSIke2VzYyh4KX0iPti02YrZhDwvYnV0dG9uPjwvZGl2PmApLmpvaW4oJycpIDogJzxkaXYgY2xhc3M9Im11dGVkIiBzdHlsZT0iZm9udC1zaXplOjEzcHgiPtmF2Kcg2YHZiiBwbGF5bGlzdHMg2KXYttin2YHZitipLjwvZGl2Pic7CiAgJCgneGxpc3QnKS5xdWVyeVNlbGVjdG9yQWxsKCdbZGF0YS14XScpLmZvckVhY2goKGIpID0+IGIub25jbGljayA9IGFzeW5jICgpID0+IHsKICAgIGlmICghY29uZmlybShg2LTZitmEICR7Yi5kYXRhc2V0Lnh9INmF2YYg2YfYsNinINin2YTYrNmH2KfYstifYCkpIHJldHVybjsKICAgIGF3YWl0IGFwaSgnZXh0cmEnLCB7IGNvZGU6IGVkaXRpbmcuY29kZSwgcGxheWxpc3Q6IGIuZGF0YXNldC54LCByZW1vdmU6IHRydWUgfSk7CiAgICBhd2FpdCByZWxvYWRFZGl0aW5nKCk7IHRvYXN0KCfYp9mG2LTYp9mE2KonKTsKICB9KTsKfQphc3luYyBmdW5jdGlvbiByZWxvYWRFZGl0aW5nKCkgeyBjb25zdCBjID0gZWRpdGluZz8uY29kZTsgYXdhaXQgbG9hZCgpOyBpZiAoYykgeyBlZGl0aW5nID0gZGV2cy5maW5kKCh4KSA9PiB4LmNvZGUgPT09IGMpOyByZW5kZXJFeHRyYXMoKTsgfSB9CiQoJ3hhZGQnKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGlmICghZWRpdGluZykgcmV0dXJuOwogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ2V4dHJhJywgeyBjb2RlOiBlZGl0aW5nLmNvZGUsIHBsYXlsaXN0OiAkKCd4cGwnKS52YWx1ZSwgdXNlcjogJCgneHUnKS52YWx1ZSwgcGFzczogJCgneHAnKS52YWx1ZSB9KTsKICBpZiAoci5vaykgeyAkKCd4dScpLnZhbHVlID0gJyc7ICQoJ3hwJykudmFsdWUgPSAnJzsgYXdhaXQgcmVsb2FkRWRpdGluZygpOyB0b2FzdCgn2KfZhti22KfZgdiqIOKckyDigJQg2K7ZhNmKINin2YTYstio2YjZhiDZitmD2KjYsyBSZWxvYWQnKTsgfQogIGVsc2UgJCgnc20nKS5pbm5lckhUTUwgPSBgPHNwYW4gY2xhc3M9ImJhZCI+JHtlc2Moci5lcnJvcil9PC9zcGFuPmA7Cn07Ci8vIHNob3duIG9uY2UgdGhlIFRWIGFwcCB0aGF0IHJlYWRzIGEgcHJpdmF0ZSBsaW5rICgxLjAuMjEwKSBpcyBvdXQ6IGJlZm9yZSBpdCwgdGhlIGFwcCB3b3VsZCBsb3NlIGl0cyBndWlkZQpjb25zdCBQUklWQVRFX0xJTktTID0gdHJ1ZTsKaWYgKFBSSVZBVEVfTElOS1MpICQoJ2xhbGwnKS5jbGFzc0xpc3QucmVtb3ZlKCdoaWRlJyk7Ci8vIHRoZSBhZG1pbiBhcHAgKG93bmVyLCA4IERlYyAyMDI2OiAid2h5IG5vIHJlZnJlc2ggYnV0dG9uIGluIHRoZSBhZG1pbiBhcHAiKTog4p+zIHJlbG9hZHMgZXZlcnl0aGluZyB0aGVyZSwgYW5kIGEgbmV3ZXIKLy8gcHVibGlzaGVkIGFwcCBzaG93cyBpdHMgb3duIGJ1dHRvbgpjb25zdCBJTl9BUFAgPSAvU0FVREkxQWRtaW4vLnRlc3QobmF2aWdhdG9yLnVzZXJBZ2VudCk7CmlmIChJTl9BUFAgJiYgd2luZG93LlNhdWRpQXBwICYmIFNhdWRpQXBwLnZlcnNpb24pIHsKICBmZXRjaCgnaHR0cHM6Ly9hcGkuZ2l0aHViLmNvbS9yZXBvcy9TYXVkaTIzNzIzL1VuaWZpZWQtTUVOQS1FUEcvcmVsZWFzZXMvdGFncy9zYXVkaS1hZG1pbicsIHsgY2FjaGU6ICduby1zdG9yZScgfSkudGhlbigocikgPT4gci5qc29uKCkpLnRoZW4oKGopID0+IHsKICAgIGNvbnN0IG0gPSBTdHJpbmcoai5ib2R5IHx8ICcnKS5tYXRjaCgvdmVyc2lvbkNvZGU9KFxkKykvKTsKICAgIGlmIChtICYmICttWzFdID4gU2F1ZGlBcHAudmVyc2lvbigpKSAkKCdhcHBuZXcnKS5jbGFzc0xpc3QucmVtb3ZlKCdoaWRlJyk7CiAgfSkuY2F0Y2goKCkgPT4geyB9KTsKfQovLyBhIHByaXZhdGUgbGluayBmb3IgdGhlIGRldmljZSAob3duZXIsIDggRGVjIDIwMjYpOiBtYWRlLCByZW5ld2VkIG9yIHRha2VuIG9mZiB3aXRoIG9uZSBjbGljawpjb25zdCBsZHJhdyA9ICh0b2spID0+IHsKICBjb25zdCBwcyA9IGVkaXRpbmcgJiYgZWRpdGluZy5wcml2X3NlZW47CiAgJCgnbHN0YXRlJykuaW5uZXJIVE1MID0gdG9rID8gKHBzICYmIERhdGUubm93KCkgLSBwcyA8IDg2NDAwMDAwID8gYDxzcGFuIGNsYXNzPSJvayI+8J+UkiDYtNi62ZHYp9mEINi52YTZiSDYp9mE2LHYp9io2Lcg2KfZhNiu2KfYtSDinJM8L3NwYW4+IDxzcGFuIGNsYXNzPSJtdXRlZCI+2KLYrtixINmF2LHYqSAke25ldyBEYXRlKHBzKS50b0xvY2FsZVN0cmluZygpfTwvc3Bhbj48YnI+YCA6ICc8c3BhbiBjbGFzcz0ibXV0ZWQiPvCflJIg2LnZhtiv2Ycg2LHYp9io2Lcg2K7Yp9i12Iwg2KjYsyDZhNiz2Kcg2YXYpyDYp9iz2KrYudmF2YTZhyAo2KjZitiz2KrYudmF2YTZhyDZhNmF2Kcg2YrZg9mI2YYg2KrYt9io2YrZgtmHIDEuMC4yMjYg2KPZiCDYo9it2K/YqyDZiNmK2YHYqtit2YcpPC9zcGFuPjxicj4nKSArIGA8c3BhbiBjbGFzcz0ib2siPtin2YTYsdin2KjYtzo8L3NwYW4+PGJyPjxzcGFuIGNsYXNzPSJjb2RlIiBzdHlsZT0id2hpdGUtc3BhY2U6bm9ybWFsO3dvcmQtYnJlYWs6YnJlYWstYWxsO2ZvbnQtc2l6ZToxMnB4Ij4ke2VzYyhsb2NhdGlvbi5vcmlnaW4pfS9yLyR7ZXNjKHRvayl9L+KApjwvc3Bhbj5gCiAgICA6ICc8c3BhbiBjbGFzcz0ibXV0ZWQiPtio2YrYs9iq2LnZhdmEINin2YTYsdin2KjYtyDYp9mE2LnYp9mFPC9zcGFuPic7CiAgJCgnbG9mZicpLmNsYXNzTGlzdC50b2dnbGUoJ2hpZGUnLCAhdG9rKTsgJCgnbG5ldycpLnRleHRDb250ZW50ID0gdG9rID8gJ9ix2KfYqNi3INis2K/ZitivICjZitiz2YPZkdixINin2YTZgtiv2YrZhSknIDogJ9in2LnZhdmE2Ycg2LHYp9io2Lcg2K7Yp9i1JzsKfTsKJCgnbG5ldycpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgaWYgKCFlZGl0aW5nKSByZXR1cm47CiAgaWYgKGVkaXRpbmcudG9rICYmICFjb25maXJtKCfYsdin2KjYtyDYrNiv2YrYr9ifINin2YTZgtiv2YrZhSDYqNmK2YjZgtmBINmB2YjYsdin2YvYjCDZiNin2YTYrNmH2KfYsiDYqNmK2KfYrtivINin2YTYrNiv2YrYryDYo9mI2YQg2YXYpyDZitmB2KrYrSDYp9mE2KrYt9io2YrZgi4nKSkgcmV0dXJuOwogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ2xpbmsnLCB7IGNvZGU6IGVkaXRpbmcuY29kZSwgYWN0aW9uOiAnbmV3JyB9KTsKICBpZiAoIXIub2spIHJldHVybiB0b2FzdChyLmVycm9yIHx8ICfZhdinINiy2KjYtycpOwogIGF3YWl0IHJlbG9hZEVkaXRpbmcoKTsgbGRyYXcoZWRpdGluZyAmJiBlZGl0aW5nLnRvayk7IHRvYXN0KCfYqtmF2KfZhSDwn5SSIOKAlCDYrtmE2Yog2KfZhNiy2KjZiNmGINmK2YPYqNizIFJlbG9hZCDYo9mIINmK2YHYqtitINin2YTYqti32KjZitmCINmF2YYg2KzYr9mK2K8nKTsKfTsKJCgnbG9mZicpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgaWYgKCFlZGl0aW5nIHx8ICFjb25maXJtKCfYqtix2KzZkdi5INmH2LDYpyDYp9mE2KzZh9in2LIg2YTZhNix2KfYqNi3INin2YTYudin2YXYnycpKSByZXR1cm47CiAgY29uc3QgciA9IGF3YWl0IGFwaSgnbGluaycsIHsgY29kZTogZWRpdGluZy5jb2RlLCBhY3Rpb246ICdvZmYnIH0pOwogIGlmICghci5vaykgcmV0dXJuIHRvYXN0KHIuZXJyb3IgfHwgJ9mF2Kcg2LLYqNi3Jyk7CiAgYXdhaXQgcmVsb2FkRWRpdGluZygpOyBsZHJhdyhlZGl0aW5nICYmIGVkaXRpbmcudG9rKTsgdG9hc3QoJ9ix2KzYuSDZhNmE2LHYp9io2Lcg2KfZhNi52KfZhScpOwp9OwokKCdsYWxsJykub25jbGljayA9IGFzeW5jICgpID0+IHsKICBjb25zdCBsZWZ0ID0gZGV2cy5maWx0ZXIoKGQpID0+ICFkLnRvaykubGVuZ3RoOwogIGlmICghbGVmdCkgcmV0dXJuIHRvYXN0KCfZg9mEINin2YTYo9is2YfYstipINi52YbYr9mH2Kcg2LHYp9io2Lcg2K7Yp9i1IOKckycpOwogIGlmICghY29uZmlybShg2KPYudmF2YQg2LHYp9io2Lcg2K7Yp9i1INmE2YAgJHtsZWZ0fSDYrNmH2KfYstifINmD2YQg2KzZh9in2LIg2KjZitin2K7YryDYsdin2KjYt9mHINmE2YXYpyDZitmD2YjZhiDYqti32KjZitmC2YcgMS4wLjIyNiDYo9mIINij2K3Yr9irICjYqNmK2KrYrdiv2ZHYqyDZhNit2KfZhNmHKdiMINmI2YXYpyDYqNmK2LbZiti5INi52YbYr9mHINmI2YTYpyDYpdi02Yo6INin2YTZhdmB2LbZhNipINmI2KrZg9mF2YTYqSDYp9mE2YXYtNin2YfYr9ipINmI2KfZhNiv2YTZitmEINio2YrYttmE2ZHZiNinLmApKSByZXR1cm47CiAgY29uc3QgciA9IGF3YWl0IGFwaSgnbGluaycsIHsgY29kZTogJ2FsbCcsIGFjdGlvbjogJ25ldycgfSk7CiAgaWYgKCFyLm9rKSByZXR1cm4gdG9hc3Qoci5lcnJvciB8fCAn2YXYpyDYstio2LcnKTsKICBhd2FpdCBsb2FkKCk7IHRvYXN0KGDYqtmF2KfZhSDwn5SSIOKAlCAke09iamVjdC5rZXlzKHIuZG9uZSB8fCB7fSkubGVuZ3RofSDYrNmH2KfYsiDYtdin2LEg2KXZhNmH2YUg2LHZiNin2KjYtyDYrtin2LXYqWApOwp9OwovLyBQcm90b24gb25seSAob3duZXIsIDExIE5vdiAyMDI2KTogcGFzdGUgdGhlIGRldmljZSdzIG93biBQcm90b24gV2lyZUd1YXJkIGZpbGUsIG9yIHRha2UgaXQgb2ZmCmNvbnN0IHZkcmF3ID0gKG9uKSA9PiB7CiAgJCgndnN0YXRlJykuaW5uZXJIVE1MID0gb24gPyAnPHNwYW4gY2xhc3M9Im9rIj7wn5uhINmH2LDYpyDYp9mE2KzZh9in2LIg2LnZhtiv2YcgVlBOIOKAlCDYqNmK2LjZh9ix2YTZhyDYstixIFZQTiBPTi9PRkY8L3NwYW4+JyA6ICc8c3BhbiBjbGFzcz0ibXV0ZWQiPtmF2Kcg2YHZiiBWUE4g2YTZh9iw2Kcg2KfZhNis2YfYp9iyICjZhdinINio2YrYuNmH2LHZhNmHINij2Yog2K7Zitin2LEgVlBOKTwvc3Bhbj4nOwogICQoJ3ZkZWwnKS5jbGFzc0xpc3QudG9nZ2xlKCdoaWRlJywgIW9uKTsKfTsKJCgndnNhdmUnKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGlmICghZWRpdGluZykgcmV0dXJuOwogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ3ZwbicsIHsgY29kZTogZWRpdGluZy5jb2RlLCBjb25mOiAkKCd2Y29uZicpLnZhbHVlIH0pOwogIGlmIChyLm9rKSB7ICQoJ3Zjb25mJykudmFsdWUgPSAnJzsgYXdhaXQgcmVsb2FkRWRpdGluZygpOyB2ZHJhdyhlZGl0aW5nLmhhc192cG4pOyB0b2FzdCgnVlBOINin2YbYrdmB2Lgg4oCUINiu2YTZiiDYp9mE2LLYqNmI2YYg2YrZg9io2LMgUmVsb2FkJyk7IH0KICBlbHNlICQoJ3NtJykuaW5uZXJIVE1MID0gYDxzcGFuIGNsYXNzPSJiYWQiPiR7ZXNjKHIuZXJyb3IpfTwvc3Bhbj5gOwp9Owpjb25zdCBjZHJhdyA9IChvbikgPT4gewogICQoJ2NzdGF0ZScpLmlubmVySFRNTCA9IG9uID8gJzxzcGFuIGNsYXNzPSJvayI+8J+PoCDZh9iw2Kcg2KfZhNis2YfYp9iyINi52YbYr9mHINmD2KfZhdmK2LHYp9iqIOKAlCDYqNmK2LjZh9ix2YTZhyDYstixIExpdmUgSG9tZTwvc3Bhbj4gPHNwYW4gY2xhc3M9Im11dGVkIj4o2YHYp9i22YogPSDYqNmK2LbZhCDYstmKINmF2Kcg2YfZiNibINin2YTYqNin2LPZiNix2K8g2KjZitmG2YPYqtioINio2LMg2KXYsNinINio2K/ZgyDYqti62YrZkdix2YcpPC9zcGFuPicgOiAnPHNwYW4gY2xhc3M9Im11dGVkIj7ZhdinINmB2Yog2YPYp9mF2YrYsdin2Kog2YTZh9iw2Kcg2KfZhNis2YfYp9iyPC9zcGFuPic7CiAgJCgnY2RlbCcpLmNsYXNzTGlzdC50b2dnbGUoJ2hpZGUnLCAhb24pOyAkKCdjcGFzcycpLnZhbHVlID0gJyc7Cn07CiQoJ2NzYXZlJykub25jbGljayA9IGFzeW5jICgpID0+IHsKICBpZiAoIWVkaXRpbmcpIHJldHVybjsKICBjb25zdCByID0gYXdhaXQgYXBpKCdjYW1zJywgeyBjb2RlOiBlZGl0aW5nLmNvZGUsIGhvc3Q6ICQoJ2Nob3N0JykudmFsdWUsIHJwb3J0OiAkKCdjcnBvcnQnKS52YWx1ZSwgc246ICQoJ2NzbicpLnZhbHVlLCB1c2VyOiAkKCdjdXNlcicpLnZhbHVlLCBwYXNzOiAkKCdjcGFzcycpLnZhbHVlLCBjaDogJCgnY2NoJykudmFsdWUgfSk7CiAgaWYgKHIub2spIHsgJCgnY2hvc3QnKS52YWx1ZSA9ICcnOyAkKCdjcnBvcnQnKS52YWx1ZSA9ICcnOyAkKCdjc24nKS52YWx1ZSA9ICcnOyAkKCdjdXNlcicpLnZhbHVlID0gJyc7ICQoJ2NjaCcpLnZhbHVlID0gJyc7IGF3YWl0IHJlbG9hZEVkaXRpbmcoKTsgY2RyYXcoZWRpdGluZy5oYXNfY2Ftcyk7IHRvYXN0KCfYp9mE2YPYp9mF2YrYsdin2Kog2KfZhtit2YHYuNiqIOKAlCDYrtmE2Yog2KfZhNis2YfYp9iyINmK2YPYqNizIFJlbG9hZCcpOyB9CiAgZWxzZSAkKCdzbScpLmlubmVySFRNTCA9IGA8c3BhbiBjbGFzcz0iYmFkIj4ke2VzYyhyLmVycm9yKX08L3NwYW4+YDsKfTsKJCgnY2RlbCcpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgaWYgKCFlZGl0aW5nIHx8ICFjb25maXJtKCfYtNmK2YQg2KfZhNmD2KfZhdmK2LHYp9iqINmF2YYg2YfYsNinINin2YTYrNmH2KfYstifJykpIHJldHVybjsKICBhd2FpdCBhcGkoJ2NhbXMnLCB7IGNvZGU6IGVkaXRpbmcuY29kZSwgc246ICcnIH0pOyBhd2FpdCByZWxvYWRFZGl0aW5nKCk7IGNkcmF3KGVkaXRpbmcuaGFzX2NhbXMpOyB0b2FzdCgn2KfZhti02KfZhNiqIOKAlCDYqNmK2K7YqtmB2Yog2LLYsSBMaXZlIEhvbWUg2YXZhiDYp9mE2KzZh9in2LInKTsKfTsKJCgndmRlbCcpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgaWYgKCFlZGl0aW5nIHx8ICFjb25maXJtKCfYtNmK2YQg2KfZhNmAIFZQTiDZhdmGINmH2LDYpyDYp9mE2KzZh9in2LLYnycpKSByZXR1cm47CiAgYXdhaXQgYXBpKCd2cG4nLCB7IGNvZGU6IGVkaXRpbmcuY29kZSwgY29uZjogJycgfSk7IGF3YWl0IHJlbG9hZEVkaXRpbmcoKTsgdmRyYXcoZWRpdGluZy5oYXNfdnBuKTsgdG9hc3QoJ9in2YbYtNin2YQg4oCUINio2YrYrtiq2YHZiiDYrtmK2KfYsSDYp9mE2YAgVlBOINmF2YYg2KfZhNis2YfYp9iyJyk7Cn07CiQoJ3NhdmUnKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGNvbnN0IGIgPSAkKCdzYXZlJyk7IGlmIChiLmRpc2FibGVkKSByZXR1cm47CiAgYi5kaXNhYmxlZCA9IHRydWU7IGNvbnN0IGJ0ID0gYi50ZXh0Q29udGVudDsgYi50ZXh0Q29udGVudCA9ICfYrNin2LHZiiDYp9mE2K3Zgdi44oCmJzsgJCgnc20nKS50ZXh0Q29udGVudCA9ICcnOwogIHRyeSB7IGF3YWl0IHNhdmVEZXYoKTsgfSBmaW5hbGx5IHsgYi5kaXNhYmxlZCA9IGZhbHNlOyBiLnRleHRDb250ZW50ID0gYnQ7IH0KfTsKYXN5bmMgZnVuY3Rpb24gc2F2ZURldigpIHsKICBjb25zdCBjb2RlID0gJCgnY29kZScpLnZhbHVlLnJlcGxhY2UoL1xEL2csICcnKTsKICBpZiAoY29kZS5sZW5ndGggIT09IDgpIHsgJCgnc20nKS5pbm5lckhUTUwgPSAnPHNwYW4gY2xhc3M9ImJhZCI+2YPZiNivINin2YTYrNmH2KfYsiA4INij2LHZgtin2YU8L3NwYW4+JzsgcmV0dXJuOyB9CiAgLy8gYSBuZXcgY29kZSBmb3IgdGhpcyBkZXZpY2UgKHRoZSBhcHAgd2FzIHB1dCBiYWNrKTogZXZlcnl0aGluZyBtb3ZlcyB0byBpdCBmaXJzdAogIGlmIChlZGl0aW5nICYmIGNvZGUgIT09IGVkaXRpbmcuY29kZSkgewogICAgaWYgKCFjb25maXJtKGDZhtmC2YQgJHtlZGl0aW5nLm5hbWUgfHwgJ9in2YTYrNmH2KfYsid9INmF2YYg2KfZhNmD2YjYryAke3ByZXR0eShlZGl0aW5nLmNvZGUpfSDZhNmE2YPZiNivINin2YTYrNiv2YrYryAke3ByZXR0eShjb2RlKX3Yn2ApKSByZXR1cm47CiAgICBjb25zdCBtID0gYXdhaXQgYXBpKCdyZWNvZGUnLCB7IGZyb206IGVkaXRpbmcuY29kZSwgdG86IGNvZGUgfSk7CiAgICBpZiAoIW0ub2spIHsgJCgnc20nKS5pbm5lckhUTUwgPSBgPHNwYW4gY2xhc3M9ImJhZCI+JHtlc2MobS5lcnJvcil9PC9zcGFuPmA7IHJldHVybjsgfQogICAgYXdhaXQgbG9hZCgpOyBlZGl0aW5nID0gZGV2cy5maW5kKCh4KSA9PiB4LmNvZGUgPT09IGNvZGUpIHx8IGVkaXRpbmc7CiAgfQogIGNvbnN0IGQgPSBkZXZzLmZpbmQoKHgpID0+IHguY29kZSA9PT0gY29kZSk7CiAgaWYgKCFkPy5oYXNfbG9naW4gJiYgKCEkKCd1JykudmFsdWUgfHwgISQoJ3AnKS52YWx1ZSkpIHsgJCgnc20nKS5pbm5lckhUTUwgPSAnPHNwYW4gY2xhc3M9ImJhZCI+2KfZg9iq2Kgg2KfZhNmK2YjYstixINmI2KfZhNio2KfYs9mI2YjYsdivPC9zcGFuPic7IHJldHVybjsgfQogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ3NhdmUnLCB7IGNvZGUsIG5hbWU6ICQoJ25hbWUnKS52YWx1ZS50cmltKCksIHdlbGNvbWU6ICQoJ3duYW1lJykudmFsdWUudHJpbSgpLCBncnA6ICQoJ2dycCcpLnZhbHVlLnRyaW0oKSwgcGxheWxpc3Q6ICQoJ3BsJykudmFsdWUsIHVzZXI6ICQoJ3UnKS52YWx1ZSwgcGFzczogJCgncCcpLnZhbHVlLCBleHBpcmVzOiAkKCdleCcpLnZhbHVlLCBhY3RpdmU6ICQoJ2FjdCcpLmNsYXNzTGlzdC5jb250YWlucygnb24nKSB9KTsKICBpZiAoIXIub2spIHsgJCgnc20nKS5pbm5lckhUTUwgPSBgPHNwYW4gY2xhc3M9ImJhZCI+JHtlc2Moci5lcnJvcil9PC9zcGFuPmA7IHJldHVybjsgfQogICQoJ3AnKS52YWx1ZSA9ICcnOyBjbG9zZURyYXdlcigpOyB0b2FzdCgn2KfZhtit2YHYuCDinJMg4oCUINiu2YTZiiDYp9mE2LLYqNmI2YYg2YrZg9io2LMgUmVsb2FkJyk7IGxvYWQoKTsKfQokKCdkZWwnKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGlmICghZWRpdGluZyB8fCAhY29uZmlybShg2K3YsNmBINin2YTYrNmH2KfYsiAke3ByZXR0eShlZGl0aW5nLmNvZGUpfSDZhtmH2KfYptmK2KfZi9ifYCkpIHJldHVybjsKICBhd2FpdCBhcGkoJ2RlbGV0ZScsIHsgY29kZTogZWRpdGluZy5jb2RlIH0pOyBjbG9zZURyYXdlcigpOyBhd2FpdCBsb2FkKCk7IHRvYXN0KCfYp9mG2K3YsNmBJyk7Cn07CmluaXQoKTsKc2V0SW50ZXJ2YWwoKCkgPT4geyBpZiAoISQoJ2FwcCcpLmNsYXNzTGlzdC5jb250YWlucygnaGlkZScpICYmICEkKCdkcmF3ZXInKS5jbGFzc0xpc3QuY29udGFpbnMoJ29wZW4nKSkgbG9hZCgpOyB9LCAxNTAwMCk7Cjwvc2NyaXB0PjwvYm9keT48L2h0bWw+Cg=="), (c) => c.charCodeAt(0)));
