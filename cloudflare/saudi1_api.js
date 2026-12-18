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

let grpDone = false, tokDone = false, privSeenDone = false, relayDone = false, pingDone = false;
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
// ---- Surfshark (owner, 17 Dec 2026: "like Nanomid", one subscription for every device) ----
// The WireGuard keys are made here from the worker's own secret (key i = HMAC(ENC_KEY, "surfshark-i")): their
// private halves never leave the worker; the public halves (/api/ss-pubs) were added once to the Surfshark account
// (Manual setup -> WireGuard -> "I have a key pair"). A device gets a free key and the admin site picks its country;
// /api/device builds the config with a server of that country from Surfshark's public server list.
const SS_SLOTS = 30;
const SS_PKCS8 = [0x30,0x2e,0x02,0x01,0x00,0x30,0x05,0x06,0x03,0x2b,0x65,0x6e,0x04,0x22,0x04,0x20];
async function ssPriv(env, i) {
  const k = await crypto.subtle.importKey("raw", ub64(env.ENC_KEY), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const b = new Uint8Array(await crypto.subtle.sign("HMAC", k, new TextEncoder().encode("surfshark-" + i)));
  b[0] &= 248; b[31] &= 127; b[31] |= 64;
  return b;
}
const stdB64 = (u8) => btoa(String.fromCharCode(...u8));
async function ssPub(env, i) {
  const pk = await crypto.subtle.importKey("pkcs8", new Uint8Array([...SS_PKCS8, ...(await ssPriv(env, i))]), { name: "X25519" }, true, ["deriveBits"]);
  const j = await crypto.subtle.exportKey("jwk", pk);
  return j.x.replace(/-/g, "+").replace(/_/g, "/") + "=".repeat((4 - j.x.length % 4) % 4);
}
async function ssServers() {
  const c = caches.default, k = new Request("https://ss.cache/clusters");
  let r = await c.match(k);
  if (!r) {
    const f = await fetch("https://api.surfshark.com/v4/server/clusters/generic", { headers: { "User-Agent": "Mozilla/5.0" } });
    if (!f.ok) return [];
    r = new Response(await f.text(), { headers: { "Cache-Control": "max-age=21600", "Content-Type": "application/json" } });
    await c.put(k, r.clone());
  }
  try { return (await r.json()).filter((x) => x.pubKey && x.connectionName && x.countryCode); } catch (e) { return []; }
}
async function ssConf(env, code, cc) {
  const row = await env.DB.prepare("SELECT slot FROM ss WHERE code=?").bind(code).first();
  if (!row) return "";
  const list = (await ssServers()).filter((x) => x.countryCode.toUpperCase() === cc.toUpperCase())
    .sort((a, b) => a.connectionName.localeCompare(b.connectionName));
  if (!list.length) return "";
  const srv = list[Number(code) % list.length];   // the same server for the same device (no reconnects)
  return "[Interface]\nPrivateKey = " + stdB64(await ssPriv(env, row.slot)) + "\nAddress = 10.14.0.2/16\nDNS = 162.252.172.57, 149.154.159.92\n\n" +
    "[Peer]\nPublicKey = " + srv.pubKey + "\nAllowedIPs = 0.0.0.0/0\nEndpoint = " + srv.connectionName + ":51820\nPersistentKeepalive = 25\n";
}
async function ssTake(env, code) {
  if (await env.DB.prepare("SELECT slot FROM ss WHERE code=?").bind(code).first()) return true;
  const used = new Set(((await env.DB.prepare("SELECT slot FROM ss").all()).results || []).map((r) => r.slot));
  for (let i = 0; i < SS_SLOTS; i++) if (!used.has(i)) { await env.DB.prepare("INSERT INTO ss (code, slot) VALUES (?,?)").bind(code, i).run(); return true; }
  return false;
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
    if (p === "/api/ss-pubs") {
      const out = [];
      for (let i = 0; i < SS_SLOTS; i++) out.push(await ssPub(env, i));
      return json({ pubs: out });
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
      if (/^SS:[A-Z]{2}$/.test(vpn)) { try { vpn = await ssConf(env, code, vpn.slice(3)); } catch (err) { vpn = ""; } }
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
        const r = await env.DB.prepare("SELECT code, created, seen, model, name, grp, playlist, expires, active, login IS NOT NULL AS has_login, tok, priv_seen, relay, ping_t FROM devices ORDER BY seen DESC").all();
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
        const nw = await env.DB.prepare("SELECT code, t, playlist, kind, title FROM now").all();
        const nb = {};
        for (const n of nw.results || []) nb[n.code] = n;
        return json({ devices: (r.results || []).map((d) => ({ ...d, extras: by[d.code] || [], has_vpn: hv.has(d.code), has_cams: hc.has(d.code), promo: pb[d.code] || "",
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
      if (p === "/admin/api/ss-countries") {
        const seen = {};
        for (const x of await ssServers()) seen[x.countryCode.toUpperCase()] = x.country;
        return json({ countries: Object.entries(seen).map(([cc, name]) => ({ cc, name })).sort((a, b) => a.name.localeCompare(b.name)) });
      }
      // Surfshark for one device ({code, cc}) or for every active device ({all:true, cc}); cc "" takes it off
      if (p === "/admin/api/ss" && req.method === "POST") {
        const b = await req.json();
        const cc = String(b.cc || "").toUpperCase().replace(/[^A-Z]/g, "").slice(0, 2);
        const codes = b.all ? ((await env.DB.prepare("SELECT code FROM devices WHERE active=1 AND login IS NOT NULL").all()).results || []).map((r) => r.code)
          : [String(b.code || "").replace(/\D/g, "")];
        let done = 0, full = 0;
        for (const code of codes) {
          if (!cc) {
            await env.DB.prepare("DELETE FROM ss WHERE code=?").bind(code).run();
            await env.DB.prepare("DELETE FROM vpn WHERE code=?").bind(code).run(); done++; continue;
          }
          if (!(await ssTake(env, code))) { full++; continue; }
          await env.DB.prepare("INSERT OR REPLACE INTO vpn (code, conf) VALUES (?,?)").bind(code, await seal(env, { conf: "SS:" + cc })).run(); done++;
        }
        return json({ ok: true, done, full });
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
const PAGE = new TextDecoder().decode(Uint8Array.from(atob("PCFkb2N0eXBlIGh0bWw+PGh0bWwgbGFuZz0iYXIiIGRpcj0icnRsIj48aGVhZD48bWV0YSBjaGFyc2V0PSJ1dGYtOCI+PG1ldGEgbmFtZT0idmlld3BvcnQiIGNvbnRlbnQ9IndpZHRoPWRldmljZS13aWR0aCxpbml0aWFsLXNjYWxlPTEiPgo8dGl0bGU+U0FVREkuVFYgwrcg2YTZiNit2Kkg2KfZhNil2K/Yp9ix2Kk8L3RpdGxlPgo8c3R5bGU+Cjpyb290ey0tYmc6IzA5MGMxMjstLXA6IzEyMTcyMjstLXAyOiMxOTIwMmU7LS1wMzojMjIyYjNkOy0tbGluZTojMjMyYzNlOy0tdDojZjJmNGY4Oy0tdDI6IzlhYTNiNTstLXQzOiM2Yjc0ODg7LS1hOiMwMGQ2OGY7LS1hMjojMDBiMzc3Oy0tcjojZmY0ZDVlOy0teTojZmZiMDIwOy0tYjojNGRhM2ZmOy0tc2g6MCAxMHB4IDMwcHggcmdiYSgwLDAsMCwuMzUpfQoqe2JveC1zaXppbmc6Ym9yZGVyLWJveH1odG1sLGJvZHl7aGVpZ2h0OjEwMCV9CmJvZHl7bWFyZ2luOjA7YmFja2dyb3VuZDpyYWRpYWwtZ3JhZGllbnQoMTIwMHB4IDYwMHB4IGF0IDEwMCUgLTEwJSwjMGYyYTIwIDAsdHJhbnNwYXJlbnQgNjAlKSx2YXIoLS1iZyk7Y29sb3I6dmFyKC0tdCk7Zm9udDoxNXB4LzEuNTUgc3lzdGVtLXVpLC1hcHBsZS1zeXN0ZW0sIlNlZ29lIFVJIixUYWhvbWEsc2Fucy1zZXJpZn0KYXtjb2xvcjppbmhlcml0fS5oaWRle2Rpc3BsYXk6bm9uZSFpbXBvcnRhbnR9Lm11dGVke2NvbG9yOnZhcigtLXQyKX0uY29kZXtmb250LWZhbWlseTp1aS1tb25vc3BhY2UsTWVubG8sbW9ub3NwYWNlO2xldHRlci1zcGFjaW5nOjEuNXB4O2RpcmVjdGlvbjpsdHI7ZGlzcGxheTppbmxpbmUtYmxvY2s7d2hpdGUtc3BhY2U6bm93cmFwfQouc2hlbGx7ZGlzcGxheTpncmlkO2dyaWQtdGVtcGxhdGUtY29sdW1uczoyNDBweCAxZnI7bWluLWhlaWdodDoxMDB2aH0KYXNpZGV7YmFja2dyb3VuZDpyZ2JhKDE4LDIzLDM0LC44NSk7YmFja2Ryb3AtZmlsdGVyOmJsdXIoMTBweCk7Ym9yZGVyLWxlZnQ6MXB4IHNvbGlkIHZhcigtLWxpbmUpO3BhZGRpbmc6MjJweCAxNHB4O3Bvc2l0aW9uOnN0aWNreTt0b3A6MDtoZWlnaHQ6MTAwdmg7ZGlzcGxheTpmbGV4O2ZsZXgtZGlyZWN0aW9uOmNvbHVtbjtnYXA6NnB4fQouYnJhbmR7Zm9udC1zaXplOjI0cHg7Zm9udC13ZWlnaHQ6ODAwO2xldHRlci1zcGFjaW5nOi41cHg7cGFkZGluZzo0cHggMTBweCAxOHB4O2RpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpyaWdodH0uYnJhbmQgYntjb2xvcjp2YXIoLS1hKX0KLm5hdntkaXNwbGF5OmZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2dhcDoxMHB4O3BhZGRpbmc6MTFweCAxMnB4O2JvcmRlci1yYWRpdXM6MTJweDtjb2xvcjp2YXIoLS10Mik7Y3Vyc29yOnBvaW50ZXI7Zm9udC13ZWlnaHQ6NjAwO2JvcmRlcjowO2JhY2tncm91bmQ6bm9uZTt3aWR0aDoxMDAlO3RleHQtYWxpZ246cmlnaHQ7Zm9udC1zaXplOjE1cHh9Ci5uYXY6aG92ZXJ7YmFja2dyb3VuZDp2YXIoLS1wMik7Y29sb3I6dmFyKC0tdCl9Lm5hdi5vbntiYWNrZ3JvdW5kOmxpbmVhci1ncmFkaWVudCg5MGRlZyx0cmFuc3BhcmVudCxyZ2JhKDAsMjE0LDE0MywuMTYpKTtjb2xvcjp2YXIoLS10KTtib3gtc2hhZG93Omluc2V0IC0zcHggMCAwIHZhcigtLWEpfQoubmF2IC5pY3t3aWR0aDoyMnB4O3RleHQtYWxpZ246Y2VudGVyfS5zcGFjZXJ7ZmxleDoxfQptYWlue3BhZGRpbmc6MjZweCAzMHB4IDYwcHg7bWF4LXdpZHRoOjEyNDBweDt3aWR0aDoxMDAlfQoudG9we2Rpc3BsYXk6ZmxleDthbGlnbi1pdGVtczpjZW50ZXI7anVzdGlmeS1jb250ZW50OnNwYWNlLWJldHdlZW47Z2FwOjE0cHg7bWFyZ2luLWJvdHRvbToyMnB4O2ZsZXgtd3JhcDp3cmFwfQpoMXttYXJnaW46MDtmb250LXNpemU6MjZweH1oMnttYXJnaW46MCAwIDRweDtmb250LXNpemU6MThweH0uc3Vie2NvbG9yOnZhcigtLXQyKTttYXJnaW46MnB4IDAgMH0KLmJ0bntiYWNrZ3JvdW5kOnZhcigtLWEpO2NvbG9yOiMwMzE0MGM7Ym9yZGVyOjA7Ym9yZGVyLXJhZGl1czoxMXB4O3BhZGRpbmc6MTFweCAxOHB4O2ZvbnQtd2VpZ2h0OjgwMDtmb250LXNpemU6MTQuNXB4O2N1cnNvcjpwb2ludGVyO2Rpc3BsYXk6aW5saW5lLWZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2dhcDo4cHg7dHJhbnNpdGlvbjouMTVzfQouYnRuOmhvdmVye2JhY2tncm91bmQ6dmFyKC0tYTIpfS5idG4uZ2hvc3R7YmFja2dyb3VuZDp2YXIoLS1wMik7Y29sb3I6dmFyKC0tdCk7Ym9yZGVyOjFweCBzb2xpZCB2YXIoLS1saW5lKX0uYnRuLmdob3N0OmhvdmVye2JhY2tncm91bmQ6dmFyKC0tcDMpfQouYnRuLnJlZHtiYWNrZ3JvdW5kOnJnYmEoMjU1LDc3LDk0LC4xNCk7Y29sb3I6dmFyKC0tcik7Ym9yZGVyOjFweCBzb2xpZCByZ2JhKDI1NSw3Nyw5NCwuMzUpfS5idG4uc217cGFkZGluZzo3cHggMTJweDtmb250LXNpemU6MTNweDtib3JkZXItcmFkaXVzOjlweH0KLnN0YXRze2Rpc3BsYXk6Z3JpZDtncmlkLXRlbXBsYXRlLWNvbHVtbnM6cmVwZWF0KGF1dG8tZml0LG1pbm1heCgxMzhweCwxZnIpKTtnYXA6MTRweDttYXJnaW4tYm90dG9tOjIycHh9Ci5zdGF0e2JhY2tncm91bmQ6bGluZWFyLWdyYWRpZW50KDE4MGRlZyx2YXIoLS1wMiksdmFyKC0tcCkpO2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7Ym9yZGVyLXJhZGl1czoxNnB4O3BhZGRpbmc6MTZweCAxOHB4O2JveC1zaGFkb3c6dmFyKC0tc2gpO2N1cnNvcjpwb2ludGVyO3RyYW5zaXRpb246LjE1c30KLnN0YXQ6aG92ZXJ7dHJhbnNmb3JtOnRyYW5zbGF0ZVkoLTJweCk7Ym9yZGVyLWNvbG9yOiMyZjNhNTJ9Ci5zdGF0IC5ue2ZvbnQtc2l6ZTozMHB4O2ZvbnQtd2VpZ2h0OjgwMDttYXJnaW4tdG9wOjRweH0uc3RhdCAubHtjb2xvcjp2YXIoLS10Mik7Zm9udC1zaXplOjEzcHg7ZGlzcGxheTpmbGV4O2FsaWduLWl0ZW1zOmNlbnRlcjtnYXA6N3B4fQouZG90e3dpZHRoOjlweDtoZWlnaHQ6OXB4O2JvcmRlci1yYWRpdXM6NTAlO2Rpc3BsYXk6aW5saW5lLWJsb2NrfQouY2FyZHtiYWNrZ3JvdW5kOnZhcigtLXApO2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7Ym9yZGVyLXJhZGl1czoxOHB4O2JveC1zaGFkb3c6dmFyKC0tc2gpfQouY2FyZC1oe2Rpc3BsYXk6ZmxleDthbGlnbi1pdGVtczpjZW50ZXI7anVzdGlmeS1jb250ZW50OnNwYWNlLWJldHdlZW47Z2FwOjEycHg7cGFkZGluZzoxNnB4IDE4cHg7Ym9yZGVyLWJvdHRvbToxcHggc29saWQgdmFyKC0tbGluZSk7ZmxleC13cmFwOndyYXB9Ci50b29sc3tkaXNwbGF5OmZsZXg7Z2FwOjhweDtmbGV4LXdyYXA6d3JhcDthbGlnbi1pdGVtczpjZW50ZXJ9Ci5zZWFyY2h7YmFja2dyb3VuZDp2YXIoLS1wMik7Ym9yZGVyOjFweCBzb2xpZCB2YXIoLS1saW5lKTtib3JkZXItcmFkaXVzOjExcHg7cGFkZGluZzo5cHggMTJweDtjb2xvcjp2YXIoLS10KTttaW4td2lkdGg6MjQwcHg7Zm9udC1zaXplOjE0cHh9Ci5jaGlwe2JhY2tncm91bmQ6dmFyKC0tcDIpO2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7Y29sb3I6dmFyKC0tdDIpO2JvcmRlci1yYWRpdXM6OTlweDtwYWRkaW5nOjZweCAxM3B4O2ZvbnQtc2l6ZToxM3B4O2N1cnNvcjpwb2ludGVyO2ZvbnQtd2VpZ2h0OjYwMH0KLmNoaXAub257YmFja2dyb3VuZDpyZ2JhKDAsMjE0LDE0MywuMTQpO2JvcmRlci1jb2xvcjpyZ2JhKDAsMjE0LDE0MywuNSk7Y29sb3I6dmFyKC0tYSl9Ci53cmFwe292ZXJmbG93LXg6YXV0b310YWJsZXt3aWR0aDoxMDAlO2JvcmRlci1jb2xsYXBzZTpjb2xsYXBzZX0KdGgsdGR7dGV4dC1hbGlnbjpyaWdodDtwYWRkaW5nOjEycHggMTRweDtib3JkZXItYm90dG9tOjFweCBzb2xpZCB2YXIoLS1saW5lKTtmb250LXNpemU6MTRweDt2ZXJ0aWNhbC1hbGlnbjptaWRkbGV9CnRoe2NvbG9yOnZhcigtLXQzKTtmb250LXdlaWdodDo3MDA7Zm9udC1zaXplOjEycHg7dGV4dC10cmFuc2Zvcm06dXBwZXJjYXNlO2xldHRlci1zcGFjaW5nOi41cHh9CnRib2R5IHRye3RyYW5zaXRpb246LjEycztjdXJzb3I6cG9pbnRlcn10Ym9keSB0cjpob3ZlcntiYWNrZ3JvdW5kOnJnYmEoMjU1LDI1NSwyNTUsLjAyNSl9Ci53aG8gYntkaXNwbGF5OmJsb2NrfS53aG8gc21hbGx7Y29sb3I6dmFyKC0tdDMpfQoudGFne2Rpc3BsYXk6aW5saW5lLWZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2dhcDo2cHg7cGFkZGluZzozcHggMTBweDtib3JkZXItcmFkaXVzOjk5cHg7Zm9udC1zaXplOjEycHg7YmFja2dyb3VuZDp2YXIoLS1wMyk7bWFyZ2luOjJweCAwIDJweCA0cHg7Zm9udC13ZWlnaHQ6NjAwfQouc3R7ZGlzcGxheTppbmxpbmUtZmxleDthbGlnbi1pdGVtczpjZW50ZXI7Z2FwOjdweDtmb250LXdlaWdodDo3MDA7Zm9udC1zaXplOjEzcHh9Ci5zLW9ue2NvbG9yOnZhcigtLWEpfS5zLXdhaXR7Y29sb3I6dmFyKC0tYil9LnMtZXhwe2NvbG9yOnZhcigtLXIpfS5zLW9mZntjb2xvcjp2YXIoLS10Myl9LnMtc29vbntjb2xvcjp2YXIoLS15KX0KLm9ubGluZXt3aWR0aDo4cHg7aGVpZ2h0OjhweDtib3JkZXItcmFkaXVzOjUwJTtiYWNrZ3JvdW5kOnZhcigtLWEpO2JveC1zaGFkb3c6MCAwIDAgNHB4IHJnYmEoMCwyMTQsMTQzLC4xOCk7ZGlzcGxheTppbmxpbmUtYmxvY2t9Ci5lbXB0eXtwYWRkaW5nOjQwcHg7dGV4dC1hbGlnbjpjZW50ZXI7Y29sb3I6dmFyKC0tdDIpfQovKiBkcmF3ZXIgKi8KLnNjcmlte3Bvc2l0aW9uOmZpeGVkO2luc2V0OjA7YmFja2dyb3VuZDpyZ2JhKDAsMCwwLC41NSk7YmFja2Ryb3AtZmlsdGVyOmJsdXIoMnB4KTt6LWluZGV4OjIwO29wYWNpdHk6MDtwb2ludGVyLWV2ZW50czpub25lO3RyYW5zaXRpb246LjJzfQouc2NyaW0ub3BlbntvcGFjaXR5OjE7cG9pbnRlci1ldmVudHM6YXV0b30KLmRyYXdlcntwb3NpdGlvbjpmaXhlZDt0b3A6MDtib3R0b206MDtsZWZ0OjA7d2lkdGg6bWluKDUyMHB4LDEwMCUpO2JhY2tncm91bmQ6dmFyKC0tcCk7Ym9yZGVyLXJpZ2h0OjFweCBzb2xpZCB2YXIoLS1saW5lKTt6LWluZGV4OjIxO3RyYW5zZm9ybTp0cmFuc2xhdGVYKC0xMDAlKTt0cmFuc2l0aW9uOi4yNXMgY3ViaWMtYmV6aWVyKC4yLC44LC4yLDEpO2Rpc3BsYXk6ZmxleDtmbGV4LWRpcmVjdGlvbjpjb2x1bW47Ym94LXNoYWRvdzp2YXIoLS1zaCl9Ci5kcmF3ZXIub3Blbnt0cmFuc2Zvcm06bm9uZX0KLmRoe3BhZGRpbmc6MjBweCAyMnB4O2JvcmRlci1ib3R0b206MXB4IHNvbGlkIHZhcigtLWxpbmUpO2Rpc3BsYXk6ZmxleDtqdXN0aWZ5LWNvbnRlbnQ6c3BhY2UtYmV0d2VlbjthbGlnbi1pdGVtczpjZW50ZXJ9Ci5kYntwYWRkaW5nOjZweCAyMnB4IDIycHg7b3ZlcmZsb3c6YXV0bztmbGV4OjE7bWluLWhlaWdodDowfS5kZntwYWRkaW5nOjE2cHggMjJweDtib3JkZXItdG9wOjFweCBzb2xpZCB2YXIoLS1saW5lKTtkaXNwbGF5OmZsZXg7Z2FwOjEwcHg7ZmxleC13cmFwOndyYXB9Ci5zZWN7bWFyZ2luLXRvcDoyMHB4O3BhZGRpbmc6MTZweDtib3JkZXI6MXB4IHNvbGlkIHZhcigtLWxpbmUpO2JvcmRlci1yYWRpdXM6MTRweDtiYWNrZ3JvdW5kOnZhcigtLXAyKX0KLnNlYyBoM3ttYXJnaW46MCAwIDRweDtmb250LXNpemU6MTRweDtjb2xvcjp2YXIoLS1hKTtkaXNwbGF5OmZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2dhcDo4cHh9CmxhYmVse2Rpc3BsYXk6YmxvY2s7Y29sb3I6dmFyKC0tdDIpO2ZvbnQtc2l6ZToxMi41cHg7bWFyZ2luOjEycHggMCA1cHg7Zm9udC13ZWlnaHQ6NjAwfQppbnB1dCxzZWxlY3R7d2lkdGg6MTAwJTtiYWNrZ3JvdW5kOnZhcigtLWJnKTtjb2xvcjp2YXIoLS10KTtib3JkZXI6MXB4IHNvbGlkIHZhcigtLWxpbmUpO2JvcmRlci1yYWRpdXM6MTBweDtwYWRkaW5nOjExcHggMTJweDtmb250LXNpemU6MTVweH0KaW5wdXQ6Zm9jdXMsc2VsZWN0OmZvY3Vze291dGxpbmU6MnB4IHNvbGlkIHZhcigtLWEpO2JvcmRlci1jb2xvcjp0cmFuc3BhcmVudH0KLmdyaWQye2Rpc3BsYXk6Z3JpZDtncmlkLXRlbXBsYXRlLWNvbHVtbnM6MWZyIDFmcjtnYXA6MTBweH0ucXVpY2t7ZGlzcGxheTpmbGV4O2dhcDo2cHg7bWFyZ2luLXRvcDo4cHg7ZmxleC13cmFwOndyYXB9Ci54bHtkaXNwbGF5OmZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2p1c3RpZnktY29udGVudDpzcGFjZS1iZXR3ZWVuO3BhZGRpbmc6OXB4IDEycHg7Ym9yZGVyOjFweCBzb2xpZCB2YXIoLS1saW5lKTtib3JkZXItcmFkaXVzOjEwcHg7bWFyZ2luLXRvcDo4cHg7YmFja2dyb3VuZDp2YXIoLS1iZyl9Ci5tc2d7bWluLWhlaWdodDoyMnB4O21hcmdpbi10b3A6MTBweDtmb250LXdlaWdodDo2MDB9Lm9re2NvbG9yOnZhcigtLWEpfS5iYWR7Y29sb3I6dmFyKC0tcil9Ci5zd2l0Y2h7ZGlzcGxheTpmbGV4O2FsaWduLWl0ZW1zOmNlbnRlcjtqdXN0aWZ5LWNvbnRlbnQ6c3BhY2UtYmV0d2VlbjttYXJnaW4tdG9wOjEycHh9Ci50Z3twb3NpdGlvbjpyZWxhdGl2ZTt3aWR0aDo0NnB4O2hlaWdodDoyNnB4O2JhY2tncm91bmQ6dmFyKC0tcDMpO2JvcmRlci1yYWRpdXM6OTlweDtjdXJzb3I6cG9pbnRlcjt0cmFuc2l0aW9uOi4ycztib3JkZXI6MH0KLnRnOjphZnRlcntjb250ZW50OiIiO3Bvc2l0aW9uOmFic29sdXRlO3RvcDozcHg7cmlnaHQ6M3B4O3dpZHRoOjIwcHg7aGVpZ2h0OjIwcHg7Ym9yZGVyLXJhZGl1czo1MCU7YmFja2dyb3VuZDojZmZmO3RyYW5zaXRpb246LjJzfQoudGcub257YmFja2dyb3VuZDp2YXIoLS1hKX0udGcub246OmFmdGVye3JpZ2h0OjIzcHh9Ci5sb2dpbnttYXgtd2lkdGg6NDIwcHg7bWFyZ2luOjEydmggYXV0bztwYWRkaW5nOjI4cHh9Ci50b2FzdHtwb3NpdGlvbjpmaXhlZDtib3R0b206MjJweDtsZWZ0OjUwJTt0cmFuc2Zvcm06dHJhbnNsYXRlWCgtNTAlKSB0cmFuc2xhdGVZKDMwcHgpO2JhY2tncm91bmQ6dmFyKC0tcDMpO2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7cGFkZGluZzoxMnB4IDE4cHg7Ym9yZGVyLXJhZGl1czoxMnB4O29wYWNpdHk6MDt0cmFuc2l0aW9uOi4yNXM7ei1pbmRleDo0MDtmb250LXdlaWdodDo2MDB9Ci50b2FzdC5zaG93e29wYWNpdHk6MTt0cmFuc2Zvcm06dHJhbnNsYXRlWCgtNTAlKX0KLmhlbHB7ZGlzcGxheTpncmlkO2dyaWQtdGVtcGxhdGUtY29sdW1uczpyZXBlYXQoYXV0by1maXQsbWlubWF4KDI2MHB4LDFmcikpO2dhcDoxNHB4fQouaGVscCAuY2FyZHtwYWRkaW5nOjE4cHh9LmhlbHAgb2x7bWFyZ2luOjhweCAwIDA7cGFkZGluZy1pbmxpbmUtc3RhcnQ6MjBweDtjb2xvcjp2YXIoLS10Mil9Ci5waWxse2ZvbnQtc2l6ZToxMXB4O3BhZGRpbmc6MnB4IDhweDtib3JkZXItcmFkaXVzOjk5cHg7YmFja2dyb3VuZDp2YXIoLS1wMyk7Y29sb3I6dmFyKC0tdDIpfQpAbWVkaWEgKG1heC13aWR0aDo4MjBweCl7LnNoZWxse2dyaWQtdGVtcGxhdGUtY29sdW1uczoxZnJ9YXNpZGV7cG9zaXRpb246c3RhdGljO2hlaWdodDphdXRvO2ZsZXgtZGlyZWN0aW9uOnJvdztvdmVyZmxvdy14OmF1dG87cGFkZGluZzoxMHB4O2JvcmRlcjowO2JvcmRlci1ib3R0b206MXB4IHNvbGlkIHZhcigtLWxpbmUpfQogLmJyYW5ke3BhZGRpbmc6NnB4IDEwcHh9Lm5hdnt3aWR0aDphdXRvO3doaXRlLXNwYWNlOm5vd3JhcH0uc3BhY2Vye2Rpc3BsYXk6bm9uZX1tYWlue3BhZGRpbmc6MThweCAxNHB4fS5zZWFyY2h7bWluLXdpZHRoOjA7ZmxleDoxfQogLmhpZGUtbXtkaXNwbGF5Om5vbmV9dGgsdGR7cGFkZGluZzoxMHB4IDhweH1bZGF0YS1tXXtkaXNwbGF5OmJsb2NrfQogYXNpZGV7cG9zaXRpb246c3RpY2t5O3RvcDowO3otaW5kZXg6MTU7YmFja2dyb3VuZDpyZ2JhKDE0LDE4LDI3LC45Nyk7LXdlYmtpdC1vdmVyZmxvdy1zY3JvbGxpbmc6dG91Y2g7c2Nyb2xsYmFyLXdpZHRoOm5vbmV9YXNpZGU6Oi13ZWJraXQtc2Nyb2xsYmFye2Rpc3BsYXk6bm9uZX0KIC5zdGF0c3tncmlkLXRlbXBsYXRlLWNvbHVtbnM6cmVwZWF0KDIsbWlubWF4KDAsMWZyKSk7Z2FwOjEwcHh9LnN0YXR7cGFkZGluZzoxMnB4IDE0cHg7Ym9yZGVyLXJhZGl1czoxNHB4fS5zdGF0IC5ue2ZvbnQtc2l6ZToyNHB4fQogaDF7Zm9udC1zaXplOjIycHh9LnRvcHttYXJnaW4tYm90dG9tOjE0cHh9LmNhcmR7Ym9yZGVyLXJhZGl1czoxNHB4O21hcmdpbi1ib3R0b206MTRweH0uY2FyZC1oe3BhZGRpbmc6MTJweH0uc2VhcmNoe21pbi13aWR0aDowO3dpZHRoOjEwMCV9CiAuZ3NlbHttaW4td2lkdGg6MDt3aWR0aDoxMDAlfS5kaHtwYWRkaW5nOjE0cHggMTZweH0uZGJ7cGFkZGluZzo0cHggMTRweCAxNnB4fS5kZntwYWRkaW5nOjEycHggMTRweH0uc2Vje3BhZGRpbmc6MTJweH0KIC5ncmlkMntncmlkLXRlbXBsYXRlLWNvbHVtbnM6MWZyfS50b2FzdHt3aWR0aDpjYWxjKDEwMCUgLSAzMnB4KTt0ZXh0LWFsaWduOmNlbnRlcn1pbnB1dCxzZWxlY3QsdGV4dGFyZWF7Zm9udC1zaXplOjE2cHh9CiAvKiBldmVyeSB0YWIgb24gdGhlIHBob25lIGF0IG9uY2UsIG5vIHNpZGV3YXlzIHNjcm9sbGluZyAob3duZXIsIDkgRGVjIDIwMjY6ICJ0aGUgYXBwIGRvZXNuJ3QgZmVlbCByaWdodCBvbiBhIHBob25lIikgKi8KIGFzaWRle2Rpc3BsYXk6Z3JpZDtncmlkLXRlbXBsYXRlLWNvbHVtbnM6cmVwZWF0KDQsbWlubWF4KDAsMWZyKSk7Z2FwOjZweDtvdmVyZmxvdzp2aXNpYmxlO3BhZGRpbmc6OHB4fQogYXNpZGUgLmJyYW5kLGFzaWRlIC5zcGFjZXJ7ZGlzcGxheTpub25lfQogYXNpZGUgLm5hdntkaXNwbGF5OmZsZXg7ZmxleC1kaXJlY3Rpb246Y29sdW1uO2FsaWduLWl0ZW1zOmNlbnRlcjtqdXN0aWZ5LWNvbnRlbnQ6Y2VudGVyO2dhcDozcHg7cGFkZGluZzo4cHggNHB4O2ZvbnQtc2l6ZToxMS41cHg7bGluZS1oZWlnaHQ6MS4yO3doaXRlLXNwYWNlOm5vcm1hbDt0ZXh0LWFsaWduOmNlbnRlcjttaW4taGVpZ2h0OjU0cHg7Ym9yZGVyLXJhZGl1czoxMnB4fQogYXNpZGUgLm5hdiAuaWN7Zm9udC1zaXplOjE3cHg7bWFyZ2luOjB9fQoubm93b24sLm5vd29mZntkaXNwbGF5OmJsb2NrO21hcmdpbi10b3A6NHB4O2ZvbnQtc2l6ZToxMnB4O2xpbmUtaGVpZ2h0OjEuNTt3aGl0ZS1zcGFjZTpub3JtYWx9Lm5vd29ue2NvbG9yOnZhcigtLWEpfS5ub3dvZmZ7Y29sb3I6dmFyKC0tdDMpfS53aGVyZXtkaXNwbGF5OmJsb2NrO21hcmdpbi10b3A6MnB4fS52cG5vbntjb2xvcjojMmU5ZDViO2ZvbnQtd2VpZ2h0OjYwMH0KW2RhdGEtbV17ZGlzcGxheTpub25lfQovKiBwaG9uZSAob3duZXIsIDggRGVjIDIwMjY6ICJjb21wYXRpYmxlIHdpdGggdGhlIHBob25lLCB3aXRob3V0IGFueSBpc3N1ZSIpOiBub3RoaW5nIHdpZGVyIHRoYW4gdGhlIHNjcmVlbiAqLwptYWluLC5jYXJkLC5zZWMsLmRyYXdlciwuZGJ7bWluLXdpZHRoOjB9dGQgc21hbGwsLm11dGVkLC5wcm9nIHB7b3ZlcmZsb3ctd3JhcDphbnl3aGVyZX10ZCAuY29kZSwua3YgLmNvZGV7d2hpdGUtc3BhY2U6bm9ybWFsO3dvcmQtYnJlYWs6YnJlYWstYWxsfQoucGljayBidXR0b257ZmxleC13cmFwOndyYXA7dGV4dC1hbGlnbjpsZWZ0fWltZyx2aWRlb3ttYXgtd2lkdGg6MTAwJX10ZXh0YXJlYXttYXgtd2lkdGg6MTAwJX0KLmdzZWx7d2lkdGg6YXV0bzttaW4td2lkdGg6MjIwcHg7bWF4LXdpZHRoOjEwMCU7cGFkZGluZzo4cHggMTJweDtmb250LXNpemU6MTRweH0KLnRte2ZvbnQtZmFtaWx5OnVpLW1vbm9zcGFjZSxNZW5sbyxtb25vc3BhY2U7ZGlyZWN0aW9uOmx0cjtkaXNwbGF5OmlubGluZS1ibG9jaztjb2xvcjp2YXIoLS10Mik7Zm9udC1zaXplOjEycHh9Ci5wcm9ne3BhZGRpbmc6MTJweCAxNHB4O2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7Ym9yZGVyLXJhZGl1czoxMnB4O2JhY2tncm91bmQ6dmFyKC0tYmcpO21hcmdpbi10b3A6OHB4fS5wcm9nIGJ7ZGlzcGxheTpibG9jazttYXJnaW46MnB4IDB9Ci5wcm9nIHB7bWFyZ2luOjZweCAwIDA7Y29sb3I6dmFyKC0tdDIpO2ZvbnQtc2l6ZToxMy41cHg7bGluZS1oZWlnaHQ6MS43O3doaXRlLXNwYWNlOnByZS13cmFwfQoucGlja3ttYXgtaGVpZ2h0OjMyMHB4O292ZXJmbG93OmF1dG87bWFyZ2luLXRvcDo4cHg7Ym9yZGVyOjFweCBzb2xpZCB2YXIoLS1saW5lKTtib3JkZXItcmFkaXVzOjEycHh9Ci5waWNrIGJ1dHRvbntkaXNwbGF5OmZsZXg7anVzdGlmeS1jb250ZW50OnNwYWNlLWJldHdlZW47Z2FwOjEwcHg7d2lkdGg6MTAwJTtwYWRkaW5nOjEwcHggMTJweDtiYWNrZ3JvdW5kOm5vbmU7Ym9yZGVyOjA7Ym9yZGVyLWJvdHRvbToxcHggc29saWQgdmFyKC0tbGluZSk7Y29sb3I6dmFyKC0tdCk7Y3Vyc29yOnBvaW50ZXI7dGV4dC1hbGlnbjpsZWZ0O2ZvbnQtc2l6ZToxMy41cHh9Ci5waWNrIGJ1dHRvbjpob3ZlciwucGljayBidXR0b24ub257YmFja2dyb3VuZDpyZ2JhKDAsMjE0LDE0MywuMTIpfS5waWNrIC5jb2Rle2ZvbnQtc2l6ZToxMi41cHg7bGV0dGVyLXNwYWNpbmc6LjNweDt3aGl0ZS1zcGFjZTpub3JtYWw7d29yZC1icmVhazpicmVhay1hbGx9Ci5rdntkaXNwbGF5OmdyaWQ7Z3JpZC10ZW1wbGF0ZS1jb2x1bW5zOmF1dG8gMWZyO2dhcDo2cHggMTRweDtmb250LXNpemU6MTMuNXB4O21hcmdpbi10b3A6NnB4fS5rdiBzcGFuOm50aC1jaGlsZChvZGQpe2NvbG9yOnZhcigtLXQyKX0KdHIuZ3JwIHRke2JhY2tncm91bmQ6dmFyKC0tY2FyZDIscmdiYSgyNTUsMjU1LDI1NSwuMDUpKTtmb250LXdlaWdodDo3MDA7cGFkZGluZzoxMHB4IDE0cHg7Ym9yZGVyLXRvcDoxcHggc29saWQgcmdiYSgyNTUsMjU1LDI1NSwuMDgpfS5lY2hne21hcmdpbi10b3A6NnB4O3BhZGRpbmc6NXB4IDEwcHg7Zm9udC1zaXplOjEycHh9CiNlcGctY2ggdHJbZGF0YS1zaWRde2N1cnNvcjpwb2ludGVyfQojZXBnLWNoIHRyW2RhdGEtc2lkXTphY3RpdmV7YmFja2dyb3VuZDpyZ2JhKDI1NSwyNTUsMjU1LC4wNil9Cjwvc3R5bGU+PC9oZWFkPjxib2R5PgoKPGRpdiBpZD0ibG9naW4iIGNsYXNzPSJjYXJkIGxvZ2luIGhpZGUiPgogIDxkaXYgY2xhc3M9ImJyYW5kIiBzdHlsZT0icGFkZGluZzowIDAgMTBweCI+U0FVREk8Yj4uVFY8L2I+PC9kaXY+CiAgPGgyIGlkPSJsdCI+2K/YrtmI2YQg2YTZiNit2Kkg2KfZhNil2K/Yp9ix2Kk8L2gyPjxwIGlkPSJsaCIgY2xhc3M9Im11dGVkIj48L3A+CiAgPGxhYmVsPtmD2YTZhdipINin2YTYs9ixPC9sYWJlbD48aW5wdXQgaWQ9InB3IiB0eXBlPSJwYXNzd29yZCIgYXV0b2NvbXBsZXRlPSJjdXJyZW50LXBhc3N3b3JkIj4KICA8ZGl2IHN0eWxlPSJtYXJnaW4tdG9wOjE2cHgiPjxidXR0b24gaWQ9ImdvIiBjbGFzcz0iYnRuIiBzdHlsZT0id2lkdGg6MTAwJTtqdXN0aWZ5LWNvbnRlbnQ6Y2VudGVyIj7Yr9iu2YjZhDwvYnV0dG9uPjwvZGl2PjxkaXYgaWQ9ImxtIiBjbGFzcz0ibXNnIGJhZCI+PC9kaXY+CjwvZGl2PgoKPGRpdiBpZD0iYXBwIiBjbGFzcz0ic2hlbGwgaGlkZSI+CiAgPGFzaWRlPgogICAgPGRpdiBjbGFzcz0iYnJhbmQiPlNBVURJPGI+LlRWPC9iPjwvZGl2PgogICAgPGJ1dHRvbiBjbGFzcz0ibmF2IG9uIiBkYXRhLXY9ImRhc2giPjxzcGFuIGNsYXNzPSJpYyI+4penPC9zcGFuPiDZhNmI2K3YqSDYp9mE2KrYrdmD2YU8L2J1dHRvbj4KICAgIDxidXR0b24gY2xhc3M9Im5hdiIgZGF0YS12PSJkZXZzIj48c3BhbiBjbGFzcz0iaWMiPuKWpDwvc3Bhbj4g2KfZhNij2KzZh9iy2Kk8L2J1dHRvbj4KICAgIDxidXR0b24gY2xhc3M9Im5hdiIgZGF0YS12PSJlcGciPjxzcGFuIGNsYXNzPSJpYyI+8J+ToTwvc3Bhbj4g2KfZhNiv2YTZitmEIChFUEcpPC9idXR0b24+CiAgICA8YnV0dG9uIGNsYXNzPSJuYXYiIGRhdGEtdj0icHJvbW8iPjxzcGFuIGNsYXNzPSJpYyI+8J+Onzwvc3Bhbj4gUHJvbW8gY29kZXM8L2J1dHRvbj4KICAgIDxidXR0b24gY2xhc3M9Im5hdiIgZGF0YS12PSJwYXkiPjxzcGFuIGNsYXNzPSJpYyI+8J+Sszwvc3Bhbj4g2KfZhNiv2YHYuTwvYnV0dG9uPgogICAgPGJ1dHRvbiBjbGFzcz0ibmF2IiBkYXRhLXY9ImhlbHAiPjxzcGFuIGNsYXNzPSJpYyI+Pzwvc3Bhbj4g2LfYsdmK2YLYqSDYp9mE2KfYs9iq2K7Yr9in2YU8L2J1dHRvbj4KICAgIDxkaXYgY2xhc3M9InNwYWNlciI+PC9kaXY+CiAgICA8YnV0dG9uIGNsYXNzPSJuYXYiIGlkPSJvdXQiPjxzcGFuIGNsYXNzPSJpYyI+4o6LPC9zcGFuPiDYrtix2YjYrDwvYnV0dG9uPgogIDwvYXNpZGU+CiAgPG1haW4+CiAgICA8ZGl2IGNsYXNzPSJ0b3AiPgogICAgICA8ZGl2PjxoMSBpZD0idnQiPtmE2YjYrdipINin2YTYqtit2YPZhTwvaDE+PHAgY2xhc3M9InN1YiIgaWQ9InZzIj7Zhti42LHYqSDYs9ix2YrYudipINi52YTZiSDZg9mEINin2YTYo9is2YfYstipPC9wPjwvZGl2PgogICAgICA8ZGl2IGNsYXNzPSJ0b29scyI+PGEgY2xhc3M9ImJ0biBzbSBoaWRlIiBpZD0iYXBwbmV3IiBocmVmPSIvYWRtaW4tYXBwIj7irIcg2YbYs9iu2Kkg2KzYr9mK2K/YqSDZhdmGINin2YTYqti32KjZitmCPC9hPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgaWQ9InJlZnJlc2giPuKfsyDYqtit2K/ZitirPC9idXR0b24+PGJ1dHRvbiBjbGFzcz0iYnRuIiBpZD0iYWRkIj7vvIsg2KzZh9in2LIg2KzYr9mK2K88L2J1dHRvbj48L2Rpdj4KICAgIDwvZGl2PgoKICAgIDxzZWN0aW9uIGlkPSJ2LWRhc2giPgogICAgICA8ZGl2IGNsYXNzPSJzdGF0cyIgaWQ9InN0YXRzIj48L2Rpdj4KICAgICAgPGRpdiBjbGFzcz0iY2FyZCI+CiAgICAgICAgPGRpdiBjbGFzcz0iY2FyZC1oIj48aDI+2YrYrdiq2KfYrCDYp9mG2KrYqNin2YfZgzwvaDI+PHNwYW4gY2xhc3M9Im11dGVkIiBpZD0iYXR0bi1uIj48L3NwYW4+PC9kaXY+CiAgICAgICAgPGRpdiBjbGFzcz0id3JhcCI+PHRhYmxlPjx0Ym9keSBpZD0iYXR0biI+PC90Ym9keT48L3RhYmxlPjwvZGl2PgogICAgICA8L2Rpdj4KICAgICAgPGRpdiBjbGFzcz0iY2FyZCI+CiAgICAgICAgPGRpdiBjbGFzcz0iY2FyZC1oIj48aDI+2LXYrdipINin2YTYqti32KjZitmCPC9oMj48c3BhbiBjbGFzcz0ibXV0ZWQiIGlkPSJobC1uIj48L3NwYW4+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBpZD0iaGwtY2xyIj7Zhdiz2K08L2J1dHRvbj48L2Rpdj4KICAgICAgICA8cCBjbGFzcz0ibXV0ZWQiPtmD2YQg2YXYsdipINin2YTYqti32KjZitmCINio2YrYqtiz2YPZkdixINio2K7Yt9ijINij2Ygg2KfZhNi02KfYtNipINio2KrYudmE2YIg2LnZhNmJINij2Yog2KzZh9in2LLYjCDYqNmK2YjYtdmEINmH2YjZhiDZhNit2KfZhNmHINi02Ygg2LXYp9ixLjwvcD4KICAgICAgICA8ZGl2IGNsYXNzPSJ3cmFwIj48dGFibGU+PHRib2R5IGlkPSJobCI+PC90Ym9keT48L3RhYmxlPjwvZGl2PgogICAgICA8L2Rpdj4KICAgIDwvc2VjdGlvbj4KCiAgICA8c2VjdGlvbiBpZD0idi1kZXZzIiBjbGFzcz0iaGlkZSI+CiAgICAgIDxkaXYgY2xhc3M9ImNhcmQiPgogICAgICAgIDxkaXYgY2xhc3M9ImNhcmQtaCI+CiAgICAgICAgICA8ZGl2IGNsYXNzPSJ0b29scyIgaWQ9ImNoaXBzIj48L2Rpdj4KICAgICAgICAgIDxpbnB1dCBjbGFzcz0ic2VhcmNoIiBpZD0icSIgcGxhY2Vob2xkZXI9Itio2K3Yqzog2YPZiNiv2Iwg2KfYs9mF2IwgcGxheWxpc3TigKYiPgogICAgICAgICAgPGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIGhpZGUiIGlkPSJsYWxsIj7wn5SSINix2YjYp9io2Lcg2K7Yp9i12Kkg2YTZhNmD2YQ8L2J1dHRvbj4KICAgICAgICA8L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJ3cmFwIj48dGFibGU+CiAgICAgICAgICA8dGhlYWQ+PHRyPjx0aD7Yp9mE2YPZiNivPC90aD48dGg+2KfZhNiy2KjZiNmGPC90aD48dGg+UGxheWxpc3RzPC90aD48dGg+2KfZhNit2KfZhNipPC90aD48dGggY2xhc3M9ImhpZGUtbSI+2KLYrtixINi42YfZiNixPC90aD48dGggY2xhc3M9ImhpZGUtbSI+2YrZhtiq2YfZijwvdGg+PC90cj48L3RoZWFkPgogICAgICAgICAgPHRib2R5IGlkPSJ0YiI+PC90Ym9keT48L3RhYmxlPjwvZGl2PgogICAgICA8L2Rpdj4KICAgIDwvc2VjdGlvbj4KCiAgICA8c2VjdGlvbiBpZD0idi1lcGciIGNsYXNzPSJoaWRlIj4KICAgICAgPGRpdiBjbGFzcz0ic3RhdHMiIGlkPSJlcGctc3RhdHMiPjwvZGl2PgogICAgICA8ZGl2IGNsYXNzPSJjYXJkIj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkLWgiPjxoMj7Zhdi12KfYr9ixINin2YTYr9mE2YrZhDwvaDI+PHNwYW4gY2xhc3M9Im11dGVkIiBpZD0iZXBnLXQiPjwvc3Bhbj4KICAgICAgICAgIDxkaXYgY2xhc3M9InRvb2xzIj48YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGRhdGEtcnVuPSJhbGwiPuKfsyDYqNmG2KfYoSDZg9mEINin2YTYo9iv2YTYqSDYp9mE2KLZhjwvYnV0dG9uPgogICAgICAgICAgPGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBkYXRhLXJ1bj0iY2hhbm5lbHMiPuKfsyDYqtit2K/ZitirINin2YTZgtmG2YjYp9iqPC9idXR0b24+CiAgICAgICAgICA8YnV0dG9uIGNsYXNzPSJidG4gc20iIGlkPSJlcGctY2hlY2siPuKfsyDYp9mB2K3YtSDZh9iz2Yc8L2J1dHRvbj48L2Rpdj48L2Rpdj4KICAgICAgICA8cCBjbGFzcz0ibXV0ZWQiIHN0eWxlPSJwYWRkaW5nOjAgMThweCI+2YPZhCDZhti1INiz2KfYudipINio2YrZhtmB2K3YtSDZhNit2KfZhNmHOiDZg9mEINmF2YTZgSDYr9mE2YrZhNiMINmE2YjZitmGINmI2KfYtdmE2Iwg2YjYotiu2LEg2YXYsdipINiq2K3Yr9mR2KsuINin2YTYo9it2YXYsSDZiNin2YLZgdiMINin2YTYo9i12YHYsSDZgtix2ZHYqCDZitiu2YTYtSDYo9mIINmF2Kcg2YHZitmHINio2LHYp9mF2Kwg2K3ZgtmK2YLZitipLiA8Yj7Yp9mB2K3YtSDZh9iz2Yc8L2I+INio2YrZgdit2LUg2K7ZhNin2YQg2K/ZgtmK2YLYqSDYo9mIINir2YbYqtmK2YYuIDxiPtio2YbYp9ihINmD2YQg2KfZhNij2K/ZhNipPC9iPiDYqNmK2KzZitioINmD2YQg2KfZhNij2K/ZhNipINmF2YYg2YXYtdin2K/YsdmH2Kcg2YXZhiDYrNiv2YrYryAoMTDigJMyMCDYr9mC2YrZgtipKdiMINmIPGI+2KrYrdiv2YrYqyDYp9mE2YLZhtmI2KfYqjwvYj4g2KjZitmI2LLZkdi5INin2YTYo9iv2YTYqSDYudmE2Ykg2YLZhtmI2KfYqiDZg9mEINin2YTZgCBwbGF5bGlzdHMgKDXigJMxMCDYr9mC2KfYptmCKS4g2YPZhCDYpdi02Yog2YXZhiDZh9mI2YbYjCDZiNit2KfZhNipINmD2YQg2YjYp9it2K8g2KrYrdiqLjwvcD4KICAgICAgICA8ZGl2IGNsYXNzPSJ3cmFwIj48dGFibGU+PHRoZWFkPjx0cj48dGg+2KfZhNi02LrZhNipPC90aD48dGg+2KfZhNit2KfZhNipPC90aD48dGggY2xhc3M9ImhpZGUtbSI+2KjZhNmR2LQ8L3RoPjx0aCBjbGFzcz0iaGlkZS1tIj7Yo9iu2K88L3RoPjwvdHI+PC90aGVhZD48dGJvZHkgaWQ9ImVwZy1ydW5zIj48L3Rib2R5PjwvdGFibGU+PC9kaXY+CiAgICAgICAgPGRpdiBjbGFzcz0id3JhcCI+PHRhYmxlPjx0aGVhZD48dHI+PHRoPtin2YTYr9mE2YrZhDwvdGg+PHRoPtin2YTYrdin2YTYqTwvdGg+PHRoPtmE2YjZitmGINmI2KfYtdmEPC90aD48dGggY2xhc3M9ImhpZGUtbSI+2KjYsdin2YXYrDwvdGg+PHRoIGNsYXNzPSJoaWRlLW0iPtii2K7YsSDYqtit2K/ZitirPC90aD48L3RyPjwvdGhlYWQ+PHRib2R5IGlkPSJlcGctc3JjIj48L3Rib2R5PjwvdGFibGU+PC9kaXY+CiAgICAgIDwvZGl2PgogICAgICA8ZGl2IGNsYXNzPSJjYXJkIj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkLWgiPjxoMj7YtNmIINio2YrZiNi12YQg2YTZhNiq2LfYqNmK2YI8L2gyPjwvZGl2PgogICAgICAgIDxkaXYgY2xhc3M9IndyYXAiPjx0YWJsZT48dGhlYWQ+PHRyPjx0aD7ZhtmI2Lkg2KfZhNmF2LXYr9ixPC90aD48dGg+2YLZhtmI2KfYqiDZgdmK2YfYpyDYqNix2KfZhdisPC90aD48dGg+2YTZiNmK2YYg2YjYp9i12YQ8L3RoPjwvdHI+PC90aGVhZD48dGJvZHkgaWQ9ImVwZy1raW5kcyI+PC90Ym9keT48L3RhYmxlPjwvZGl2PgogICAgICA8L2Rpdj4KICAgICAgPGRpdiBjbGFzcz0iY2FyZCI+CiAgICAgICAgPGRpdiBjbGFzcz0iY2FyZC1oIj48ZGl2IGNsYXNzPSJ0b29scyIgaWQ9ImVwZy1wbHMiPjwvZGl2PgogICAgICAgICAgPGlucHV0IGNsYXNzPSJzZWFyY2giIGlkPSJlcGctcSIgcGxhY2Vob2xkZXI9Itin2KjYrdirINi52YYg2YLZhtin2KnYjCDZhdis2YXZiNi52Kkg2KPZiCDYr9mE2YrZhOKApiI+PC9kaXY+CiAgICAgICAgPGRpdiBjbGFzcz0idG9vbHMiIHN0eWxlPSJwYWRkaW5nOjEwcHggMThweCIgaWQ9ImVwZy1mIj48L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJ0b29scyIgc3R5bGU9InBhZGRpbmc6MCAxOHB4IDEwcHgiPjxzZWxlY3QgaWQ9ImVwZy1nIiBjbGFzcz0iZ3NlbCI+PG9wdGlvbiB2YWx1ZT0iIj7Zg9mEINin2YTZhdis2YXZiNi52KfYqjwvb3B0aW9uPjwvc2VsZWN0PjwvZGl2PgogICAgICAgIDxwIGNsYXNzPSJtdXRlZCIgc3R5bGU9InBhZGRpbmc6MCAxOHB4IDhweDtmb250LXNpemU6MTIuNXB4Ij7Yp9i22LrYtyA8Yj7inI/vuI8g2LrZitmR2LEg2KfZhNiv2YTZitmEPC9iPiDYo9mIINi52YTZiSDYo9mKINmC2YbYp9ipOiDYqNiq2LTZiNmBINin2YTYqNix2YbYp9mF2Kwg2YPYp9mF2YQg2YXYuSDYp9mE2YjZgtiqINmI2KfZhNmI2LXZgdiMINmI2YXZhiDZiNmK2YYg2KzYp9mKINiv2YTZitmE2YfYp9iMINmI2KjYqtmC2K/YsSDYqti62YrZkdixINiv2YTZitmE2YfYpyDZhdmGINmH2YjZhiDigJQg2KjZitiq2LfYqNmR2YIg2LnZhNmJIEdpdEh1YiDZhNit2KfZhNmHINiu2YTYp9mEINiv2YLYp9im2YIuPC9wPgogICAgICAgIDxkaXYgY2xhc3M9IndyYXAiPjx0YWJsZT48dGhlYWQ+PHRyPjx0aD7Yp9mE2YLZhtin2Kk8L3RoPjx0aCBjbGFzcz0iaGlkZS1tIj7Yp9mE2YXYrNmF2YjYudipPC90aD48dGg+2KfZhNiv2YTZitmEPC90aD48dGg+2YfYs9mHIC8g2KjYudiv2YfYpzwvdGg+PC90cj48L3RoZWFkPjx0Ym9keSBpZD0iZXBnLWNoIj48L3Rib2R5PjwvdGFibGU+PC9kaXY+CiAgICAgICAgPHAgY2xhc3M9Im11dGVkIiBzdHlsZT0icGFkZGluZzo4cHggMThweCIgaWQ9ImVwZy1tb3JlIj48L3A+CiAgICAgIDwvZGl2PgogICAgPC9zZWN0aW9uPgoKICAgIDxzZWN0aW9uIGlkPSJ2LXByb21vIiBjbGFzcz0iaGlkZSI+CiAgICAgIDxkaXYgY2xhc3M9ImNhcmQiPgogICAgICAgIDxkaXYgY2xhc3M9ImNhcmQtaCI+PGgyPtmD2YjYryDYrNiv2YrYrzwvaDI+PHNwYW4gY2xhc3M9Im11dGVkIiBpZD0icHJvbW8tbiI+PC9zcGFuPjwvZGl2PgogICAgICAgIDxkaXYgc3R5bGU9InBhZGRpbmc6MTRweCAxOHB4O2Rpc3BsYXk6ZmxleDtnYXA6MTBweDtmbGV4LXdyYXA6d3JhcDthbGlnbi1pdGVtczplbmQiPgogICAgICAgICAgPGRpdj48bGFiZWw+2YTZhdmK2YbYnyAo2YXZhNin2K3YuNipINil2YTZgyk8L2xhYmVsPjxpbnB1dCBpZD0icG5vdGUiIHBsYWNlaG9sZGVyPSLZhdir2YTYp9mLOiDYo9io2Ygg2KPYrdmF2K8iPjwvZGl2PgogICAgICAgICAgPGRpdj48bGFiZWw+2KfZhNi52K/YrzwvbGFiZWw+PHNlbGVjdCBpZD0icGNvdW50Ij48b3B0aW9uPjE8L29wdGlvbj48b3B0aW9uPjM8L29wdGlvbj48b3B0aW9uPjU8L29wdGlvbj48b3B0aW9uPjEwPC9vcHRpb24+PC9zZWxlY3Q+PC9kaXY+CiAgICAgICAgICA8YnV0dG9uIGNsYXNzPSJidG4iIGlkPSJwZ2VuIj7vvIsg2KPYtdiv2LE8L2J1dHRvbj4KICAgICAgICA8L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJ3cmFwIj48dGFibGU+CiAgICAgICAgICA8dGhlYWQ+PHRyPjx0aD7Yp9mE2YPZiNivPC90aD48dGg+2YTZhdmK2YY8L3RoPjx0aD7Yp9mE2K3Yp9mE2Kk8L3RoPjx0aD48L3RoPjwvdHI+PC90aGVhZD4KICAgICAgICAgIDx0Ym9keSBpZD0icHRiIj48L3Rib2R5PjwvdGFibGU+PC9kaXY+CiAgICAgIDwvZGl2PgogICAgPC9zZWN0aW9uPgoKICAgIDxzZWN0aW9uIGlkPSJ2LXBheSIgY2xhc3M9ImhpZGUiPgogICAgICA8ZGl2IGNsYXNzPSJjYXJkIj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkLWgiPjxoMj7Yp9mE2K/Zgdi5INiv2KfYrtmEINin2YTYqti32KjZitmCPC9oMj48c3BhbiBjbGFzcz0ibXV0ZWQiIGlkPSJwYXktc3QiPjwvc3Bhbj48L2Rpdj4KICAgICAgICA8ZGl2IHN0eWxlPSJwYWRkaW5nOjE0cHggMThweDttYXgtd2lkdGg6NjQwcHgiPgogICAgICAgICAgPHAgY2xhc3M9Im11dGVkIiBzdHlsZT0iZm9udC1zaXplOjEzLjVweDtsaW5lLWhlaWdodDoxLjgiPtin2YTZhNmKINmF2Kcg2LnZhtiv2YcgUHJvbW8gY29kZSDYqNmK2LTZiNmBINi52YTZiSDYtNin2LTYqSDYp9mE2KrZgdi52YrZhCDYstixIMKrQnV5IGFjY2Vzc8K7INmF2LkgUVIuINio2YrZgdiq2K0g2YXZhiDYqtmE2YHZiNmG2Ycg2LXZgdit2Kkg2YHZitmH2Kcg2YPZiNivINis2YfYp9iy2Ycg2YjYp9mE2LPYudixINmI2LLYsSA8Yj5QYXkgd2l0aCBWZW5tbzwvYj7YjCDZiNin2YTZhdio2YTYuiDZiNin2YTZhdmE2KfYrdi42KkgKNmD2YjYryDYp9mE2KzZh9in2LIpINmF2LnYqNmR2YrZitmGINmE2K3Yp9mE2YfZhS4g2YTZhdinINiq2YjYtdmE2YMg2KfZhNiv2YHYudipINi52YTZiSBWZW5tb9iMINin2YTZhdmE2KfYrdi42Kkg2YHZitmH2Kcg2YPZiNivINin2YTYrNmH2KfYsjog2YHYudmR2YTZhyDZhdmGIMKr2KfZhNij2KzZh9iy2KnCuyDYstmKINin2YTYudin2K/YqS48L3A+CiAgICAgICAgICA8bGFiZWw+2KfZhNiz2LnYsSDYp9mE2YTZiiDYqNmK2LjZh9ixINmE2YTYstio2YjZhiAo2LHZgtmFINio2KfZhNiv2YjZhNin2LEpPC9sYWJlbD48aW5wdXQgaWQ9InBheS1wcmljZSIgcGxhY2Vob2xkZXI9IjI1MCIgc3R5bGU9ImRpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpsZWZ0Ij4KICAgICAgICAgIDxsYWJlbD7Yp9iz2YUg2KfZhNmF2LPYqtiu2K/ZhSDYudmE2YkgVmVubW8gKNio2K/ZiNmGIEApPC9sYWJlbD48aW5wdXQgaWQ9InBheS1saW5rIiBwbGFjZWhvbGRlcj0iU2FpZi1TYXVkaSIgc3R5bGU9ImRpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpsZWZ0Ij4KICAgICAgICAgIDxkaXYgY2xhc3M9InN3aXRjaCI+PHNwYW4+2KfZhNiv2YHYuSDYtNi62ZHYp9mEPC9zcGFuPjxidXR0b24gY2xhc3M9InRnIiBpZD0icGF5LW9uIiB0eXBlPSJidXR0b24iPjwvYnV0dG9uPjwvZGl2PgogICAgICAgICAgPGRpdiBzdHlsZT0ibWFyZ2luLXRvcDoxMnB4Ij48YnV0dG9uIGNsYXNzPSJidG4iIGlkPSJwYXktc2F2ZSI+2K3Zgdi4PC9idXR0b24+IDxzcGFuIGNsYXNzPSJtdXRlZCIgaWQ9InBheS1tc2ciPjwvc3Bhbj48L2Rpdj4KICAgICAgICA8L2Rpdj4KICAgICAgPC9kaXY+CiAgICA8L3NlY3Rpb24+CgogICAgPHNlY3Rpb24gaWQ9InYtaGVscCIgY2xhc3M9ImhpZGUiPgogICAgICA8ZGl2IGNsYXNzPSJoZWxwIj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkIj48aDI+2LLYqNmI2YYg2KzYr9mK2K88L2gyPjxvbD48bGk+2KfZhNiy2KjZiNmGINmK2YbYstmR2YQgU0FVREkuVFYg2YXZhiBEb3dubG9hZGVyINmI2YrZgdiq2K3Zhy48L2xpPjxsaT7YqNmK2LfZhNi5INi52YTZiSDYtNin2LTYqtmHINmD2YjYryDZhdmGIDgg2KPYsdmC2KfZhS48L2xpPjxsaT7Zh9mI2YY6IO+8iyDYrNmH2KfYsiDYrNiv2YrYryDihpAg2KfZg9iq2Kgg2KfZhNmD2YjYryDZiNin2YTYp9iz2YUg2YjYp9mE2YAgcGxheWxpc3Qg2YjYp9mE2YrZiNiy2LEuPC9saT48bGk+2KfZhNiy2KjZiNmGINmK2YPYqNizIFJlbG9hZCDigJQg2K7ZhNi1LjwvbGk+PC9vbD48L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkIj48aDI+2KPZg9ir2LEg2YXZhiBwbGF5bGlzdDwvaDI+PG9sPjxsaT7Yp9mB2KrYrSDYp9mE2KzZh9in2LIg4oaQINmC2LPZhSDCq1BsYXlsaXN0cyDYpdi22KfZgdmK2KnCuy48L2xpPjxsaT7Yp9iu2KrYp9ixINin2YTZgCBwbGF5bGlzdCDZiNin2YPYqtioINin2YTZitmI2LLYsSDZiNin2YTYqNin2LPZiNmI2LHYryDihpAg2KPYttmBLjwvbGk+PGxpPtin2YTYstio2YjZhiDYqNmK2K7Yqtin2LEg2KjZitmG2YfZhSDZhdmGIMKrUGxheWxpc3Rzwrsg2KjYp9mE2KrYt9io2YrZgi48L2xpPjwvb2w+PC9kaXY+CiAgICAgICAgPGRpdiBjbGFzcz0iY2FyZCI+PGgyPtiq2KzYr9mK2K8g2YjYpdmK2YLYp9mBPC9oMj48b2w+PGxpPtin2YHYqtitINin2YTYrNmH2KfYsiDihpAg2KPYstix2KfYsSArMzAgLyArOTAgLyArMzY1INmK2YjZhS48L2xpPjxsaT7Cq9in2YTYrNmH2KfYsiDYtNi62ZHYp9mEwrsg2KrYt9mB2YrZhyDYqNmK2YjZgtmBINin2YTYrtiv2YXYqSDZgdmI2LHYp9mLINi52YbYryDYp9mE2LLYqNmI2YYuPC9saT48bGk+2KfZhNij2KzZh9iy2Kkg2KfZhNmE2Yog2KjYqtmG2KrZh9mKINiu2YTYp9mEIDcg2KPZitin2YUg2KjYqti32YTYuSDYqNin2YTYo9i12YHYsS48L2xpPjwvb2w+PC9kaXY+CiAgICAgICAgPGRpdiBjbGFzcz0iY2FyZCI+PGgyPtin2YTYo9mF2KfZhjwvaDI+PG9sPjxsaT7Yp9mE2YrZiNiy2LEg2YjYp9mE2KjYp9iz2YjZiNix2K8g2YXYrdmB2YjYuNmK2YYg2YXYtNmB2ZHYsdmK2YYuPC9saT48bGk+2KfZhNio2KfYs9mI2YjYsdivINmF2Kcg2KjZitix2KzYuSDZiti42YfYsSDZh9mI2YYg2KPYqNiv2KfZiyDigJQg2KfYqtix2YPZhyDZgdin2LbZiiDZhNmK2KjZgtmJINin2YTZgtiv2YrZhS48L2xpPjxsaT7Ysdin2KjYtyDYp9mE2KrYt9io2YrZgjogPHNwYW4gY2xhc3M9ImNvZGUiPnNhdWRpMS4xc2FpZnNhdWRpLndvcmtlcnMuZGV2L2Fwazwvc3Bhbj48L2xpPjwvb2w+PC9kaXY+CiAgICAgIDwvZGl2PgogICAgPC9zZWN0aW9uPgogIDwvbWFpbj4KPC9kaXY+Cgo8ZGl2IGNsYXNzPSJzY3JpbSIgaWQ9ImVzY3JpbSI+PC9kaXY+CjxkaXYgY2xhc3M9ImRyYXdlciIgaWQ9ImVkcmF3ZXIiPgogIDxkaXYgY2xhc3M9ImRoIj48ZGl2PjxoMiBpZD0iZXQiPjwvaDI+PGRpdiBjbGFzcz0ibXV0ZWQiIGlkPSJlc3ViIj48L2Rpdj48L2Rpdj48YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGlkPSJleDIiPuKclTwvYnV0dG9uPjwvZGl2PgogIDxkaXYgY2xhc3M9ImRiIiBpZD0iZWJvZHkiPjwvZGl2Pgo8L2Rpdj4KPGRpdiBjbGFzcz0ic2NyaW0iIGlkPSJzY3JpbSI+PC9kaXY+CjxkaXYgY2xhc3M9ImRyYXdlciIgaWQ9ImRyYXdlciI+CiAgPGRpdiBjbGFzcz0iZGgiPjxkaXY+PGgyIGlkPSJkdCI+2KzZh9in2LIg2KzYr9mK2K88L2gyPjxkaXYgY2xhc3M9Im11dGVkIiBpZD0iZHN1YiI+PC9kaXY+PC9kaXY+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBpZD0iZHgiPuKclTwvYnV0dG9uPjwvZGl2PgogIDxkaXYgY2xhc3M9ImRiIj4KICAgIDxkaXYgY2xhc3M9InNlYyI+CiAgICAgIDxoMz7ikaAg2KfZhNis2YfYp9iyINmI2KfZhNiy2KjZiNmGPC9oMz4KICAgICAgPGxhYmVsPtmD2YjYryDYp9mE2KzZh9in2LIgKDgg2KPYsdmC2KfZhSDZhdmGINi02KfYtNipINin2YTYstio2YjZhik8L2xhYmVsPjxpbnB1dCBpZD0iY29kZSIgaW5wdXRtb2RlPSJudW1lcmljIiBtYXhsZW5ndGg9IjkiIHBsYWNlaG9sZGVyPSIxMjM0IDU2NzgiIGNsYXNzPSJjb2RlIiBzdHlsZT0idGV4dC1hbGlnbjpyaWdodCI+CiAgICAgIDxsYWJlbD7Yp9iz2YUg2KfZhNiy2KjZiNmGPC9sYWJlbD48aW5wdXQgaWQ9Im5hbWUiIHBsYWNlaG9sZGVyPSLZhdir2YTYp9mLOiDYo9io2Ygg2KPYrdmF2K8iPiAgICAgICA8bGFiZWw+2KfZhNmF2KzZhdmI2LnYqSAo2KfZhNij2KzZh9iy2Kkg2KjZhtmB2LMg2KfZhNmF2KzZhdmI2LnYqSDYqNiq2KrYstin2YXZhiDZhdmB2LbZhNiq2YfYpyDZiNil2YPZhdin2YQg2KfZhNmF2LTYp9mH2K/YqSk8L2xhYmVsPjxpbnB1dCBpZD0iZ3JwIiBwbGFjZWhvbGRlcj0i2YXYq9mE2KfZizogU2FpZiIgbWF4bGVuZ3RoPSI0MCI+ICAgICAgIDxsYWJlbD7Yp9mE2KfYs9mFINi52YTZiSDYtNin2LTYqSDYp9mE2KrYsdit2YrYqCAoV2VsY29tZSDigKYpPC9sYWJlbD48aW5wdXQgaWQ9InduYW1lIiBwbGFjZWhvbGRlcj0i2YXYq9mE2KfZizogTGFpdGgiIG1heGxlbmd0aD0iMzAiPgogICAgICA8ZGl2IGNsYXNzPSJzd2l0Y2giPjxzcGFuPtin2YTYrNmH2KfYsiDYtNi62ZHYp9mEPC9zcGFuPjxidXR0b24gY2xhc3M9InRnIG9uIiBpZD0iYWN0IiB0eXBlPSJidXR0b24iPjwvYnV0dG9uPjwvZGl2PgogICAgPC9kaXY+CiAgICA8ZGl2IGNsYXNzPSJzZWMiPgogICAgICA8aDM+4pGhINin2YTZgCBQbGF5bGlzdCDYp9mE2KPYs9in2LPZitipPC9oMz4KICAgICAgPGxhYmVsPlBsYXlsaXN0PC9sYWJlbD48c2VsZWN0IGlkPSJwbCI+PC9zZWxlY3Q+CiAgICAgIDxkaXYgY2xhc3M9ImdyaWQyIj4KICAgICAgICA8ZGl2PjxsYWJlbD7Yp9mE2YrZiNiy2LE8L2xhYmVsPjxpbnB1dCBpZD0idSIgYXV0b2NvbXBsZXRlPSJvZmYiPjwvZGl2PgogICAgICAgIDxkaXY+PGxhYmVsPtin2YTYqNin2LPZiNmI2LHYrzwvbGFiZWw+PGlucHV0IGlkPSJwIiB0eXBlPSJwYXNzd29yZCIgYXV0b2NvbXBsZXRlPSJuZXctcGFzc3dvcmQiPjwvZGl2PgogICAgICA8L2Rpdj4KICAgICAgPGRpdiBjbGFzcz0ibXV0ZWQiIGlkPSJsaGludCIgc3R5bGU9ImZvbnQtc2l6ZToxMi41cHg7bWFyZ2luLXRvcDo2cHgiPjwvZGl2PgogICAgPC9kaXY+CiAgICA8ZGl2IGNsYXNzPSJzZWMiPgogICAgICA8aDM+4pGiINin2YTYp9i02KrYsdin2YM8L2gzPgogICAgICA8bGFiZWw+2YrZhtiq2YfZiiDYqNiq2KfYsdmK2K4gKNmB2KfYttmKID0g2KjYr9mI2YYg2KfZhtiq2YfYp9ihKTwvbGFiZWw+PGlucHV0IGlkPSJleCIgdHlwZT0iZGF0ZSI+CiAgICAgIDxkaXYgY2xhc3M9InF1aWNrIj48YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGRhdGEtYWRkPSIzMCI+KzMwINmK2YjZhTwvYnV0dG9uPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgZGF0YS1hZGQ9IjkwIj4rOTAg2YrZiNmFPC9idXR0b24+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBkYXRhLWFkZD0iMTgwIj4rNiDYtNmH2YjYsTwvYnV0dG9uPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgZGF0YS1hZGQ9IjM2NSI+K9iz2YbYqTwvYnV0dG9uPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgZGF0YS1hZGQ9IjAiPtio2K/ZiNmGINin2YbYqtmH2KfYoTwvYnV0dG9uPjwvZGl2PgogICAgPC9kaXY+CiAgICA8ZGl2IGNsYXNzPSJzZWMiIGlkPSJ4c2VjIj4KICAgICAgPGgzPuKRoyBQbGF5bGlzdHMg2KXYttin2YHZitipPC9oMz4KICAgICAgPGRpdiBpZD0ieGxpc3QiPjwvZGl2PgogICAgICA8ZGl2IGNsYXNzPSJncmlkMiIgc3R5bGU9Im1hcmdpbi10b3A6NnB4Ij48ZGl2PjxsYWJlbD5QbGF5bGlzdDwvbGFiZWw+PHNlbGVjdCBpZD0ieHBsIj48L3NlbGVjdD48L2Rpdj48ZGl2PjwvZGl2PgogICAgICAgIDxkaXY+PGxhYmVsPtin2YTZitmI2LLYsTwvbGFiZWw+PGlucHV0IGlkPSJ4dSIgYXV0b2NvbXBsZXRlPSJvZmYiPjwvZGl2PjxkaXY+PGxhYmVsPtin2YTYqNin2LPZiNmI2LHYrzwvbGFiZWw+PGlucHV0IGlkPSJ4cCIgdHlwZT0icGFzc3dvcmQiIGF1dG9jb21wbGV0ZT0ibmV3LXBhc3N3b3JkIj48L2Rpdj48L2Rpdj4KICAgICAgPGRpdiBzdHlsZT0ibWFyZ2luLXRvcDoxMHB4Ij48YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGlkPSJ4YWRkIj7vvIsg2KPYttmBIHBsYXlsaXN0PC9idXR0b24+PC9kaXY+CiAgICA8L2Rpdj4KICAgIDxkaXYgY2xhc3M9InNlYyBoaWRlIiBpZD0ibHNlYyI+CiAgICAgIDxoMz7wn5SSINin2YTYsdin2KjYtyDYp9mE2K7Yp9i1PC9oMz4KICAgICAgPGRpdiBjbGFzcz0ibXV0ZWQiIHN0eWxlPSJmb250LXNpemU6MTIuNXB4O2xpbmUtaGVpZ2h0OjEuNyI+2LHYp9io2Lcg2YTZh9iw2Kcg2KfZhNis2YfYp9iyINmE2K3Yp9mE2Ycg2KjYr9mEINin2YTYsdin2KjYtyDYp9mE2LnYp9mFLiA8Yj7Ysdin2KjYtyDYrNiv2YrYrzwvYj4g2KjZitiz2YPZkdixINin2YTZgtiv2YrZhSDZgdmI2LHYp9mL2Iwg2YjYp9mE2KrYt9io2YrZgiDYudmG2K8g2KfZhNiy2KjZiNmGINio2YrYp9iu2K8g2KfZhNis2K/ZitivINmE2K3Yp9mE2YcgKNij2YjZhCDZhdinINmK2YHYqtitINij2Ygg2YrZg9io2LMgUmVsb2FkKS4g2KfZhNix2KfYqNi3INin2YTYudin2YUg2KjZiti22YQg2LTYutmR2KfZhCDZhNmE2KPYrNmH2LLYqSDYp9mE2KvYp9mG2YrYqS48L2Rpdj4KICAgICAgPGRpdiBpZD0ibHN0YXRlIiBzdHlsZT0ibWFyZ2luLXRvcDo4cHg7Zm9udC1zaXplOjEzcHgiPjwvZGl2PgogICAgICA8ZGl2IHN0eWxlPSJtYXJnaW4tdG9wOjhweDtkaXNwbGF5OmZsZXg7Z2FwOjEwcHg7ZmxleC13cmFwOndyYXAiPjxidXR0b24gY2xhc3M9ImJ0biBzbSIgaWQ9ImxuZXciPtix2KfYqNi3INiu2KfYtSDYrNiv2YrYrzwvYnV0dG9uPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgaWQ9ImxvZmYiPtix2KzZkdi52Ycg2YTZhNix2KfYqNi3INin2YTYudin2YU8L2J1dHRvbj48L2Rpdj4KICAgIDwvZGl2PgogICAgPGRpdiBjbGFzcz0ic2VjIiBpZD0idnNlYyI+CiAgICAgIDxoMz7ikaQgVlBOPC9oMz4KICAgICAgPGRpdiBzdHlsZT0ibWFyZ2luOjZweCAwIDEwcHg7cGFkZGluZzoxMHB4O2JvcmRlcjoxcHggc29saWQgIzJhM2E1Yztib3JkZXItcmFkaXVzOjEycHgiPgogICAgICAgIDxkaXYgc3R5bGU9ImZvbnQtd2VpZ2h0OjYwMDttYXJnaW4tYm90dG9tOjZweCI+8J+miCBTdXJmc2hhcmsg4oCUINin2K7Yqtin2LEg2KfZhNio2YTYrzwvZGl2PgogICAgICAgIDxkaXYgc3R5bGU9ImRpc3BsYXk6ZmxleDtnYXA6OHB4O2ZsZXgtd3JhcDp3cmFwO2FsaWduLWl0ZW1zOmNlbnRlciI+CiAgICAgICAgICA8c2VsZWN0IGlkPSJzc2NjIiBzdHlsZT0ibWluLXdpZHRoOjE4MHB4Ij48b3B0aW9uIHZhbHVlPSIiPuKApiDYqNmK2K3ZhdmR2YQg2KfZhNio2YTYp9ivPC9vcHRpb24+PC9zZWxlY3Q+CiAgICAgICAgICA8YnV0dG9uIGNsYXNzPSJidG4gc20iIGlkPSJzc29uZSI+2LTYutmR2YQg2YTZh9in2YTYrNmH2KfYsjwvYnV0dG9uPgogICAgICAgICAgPGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBpZD0ic3NhbGwiPti02LrZkdmEINmE2YPZhCDYp9mE2KPYrNmH2LLYqTwvYnV0dG9uPgogICAgICAgICAgPGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBpZD0ic3NvZmYiPti02YrZhNmHINmF2YYg2YPZhCDYp9mE2KPYrNmH2LLYqTwvYnV0dG9uPgogICAgICAgIDwvZGl2PgogICAgICAgIDxkaXYgY2xhc3M9Im11dGVkIiBzdHlsZT0iZm9udC1zaXplOjEycHg7bWFyZ2luLXRvcDo2cHgiPtmD2YQg2KzZh9in2LIg2KXZhNmHINmF2YHYqtin2K3Zh9iMINmI2KfZhNiq2LfYqNmK2YIg2KjZiti02LrZkdmEINin2YTZgCBWUE4g2YTYrdin2YTZhy4g2KjYudivINin2YTYqti62YrZitixOiDYp9mE2LLYqNmI2YYg2YrYs9mD2ZHYsSDYp9mE2KrYt9io2YrZgiDZiNmK2YHYqtit2YcuPC9kaXY+CiAgICAgIDwvZGl2PgogICAgICA8ZGl2IHN0eWxlPSJtYXJnaW46NnB4IDAgMTBweDtkaXNwbGF5OmZsZXg7Z2FwOjEwcHg7YWxpZ24taXRlbXM6Y2VudGVyO2ZsZXgtd3JhcDp3cmFwIj4KICAgICAgICA8YnV0dG9uIGNsYXNzPSJidG4gc20iIGlkPSJ2d2FycCI+8J+boSDYtNi62ZHZhCBXQVJQICjZhdis2KfZhtmKIMK3INiq2YTZgtin2KbZiik8L2J1dHRvbj4KICAgICAgICA8c3BhbiBjbGFzcz0ibXV0ZWQiIHN0eWxlPSJmb250LXNpemU6MTIuNXB4Ij7YqNmD2KjYs9ipOiDYp9mE2KrYt9io2YrZgiDYqNmK2LnZhdmEINmE2YfYp9mE2KzZh9in2LIgVlBOINmF2KzYp9mG2Yog2YXZhiBDbG91ZGZsYXJlINmE2K3Yp9mE2Ycg4oCUINio2K/ZiNmGINmF2YTZgdin2Ko8L3NwYW4+CiAgICAgIDwvZGl2PgogICAgICA8ZGl2IGNsYXNzPSJtdXRlZCIgc3R5bGU9ImZvbnQtc2l6ZToxMi41cHg7bWFyZ2luLWJvdHRvbTo0cHgiPtij2Ygg2YXZhNmBIFdpcmVHdWFyZCAoUHJvdG9uINij2Ygg2LrZitix2YcpOjwvZGl2PgogICAgICA8ZGl2IGNsYXNzPSJtdXRlZCIgc3R5bGU9ImZvbnQtc2l6ZToxMi41cHg7bGluZS1oZWlnaHQ6MS43Ij7ZhNmD2YQg2KzZh9in2LIg2K3Ys9in2KggUHJvdG9uINmF2KzYp9mG2Yog2K7Yp9i1INmB2YrZhzogPGI+YWNjb3VudC5wcm90b252cG4uY29tPC9iPiDihpAgRG93bmxvYWRzIOKGkCA8Yj5XaXJlR3VhcmQgY29uZmlndXJhdGlvbjwvYj4g4oaQIFBsYXRmb3JtOiBBbmRyb2lkIOKGkCDYs9mK2LHZgdixINmF2KzYp9mG2YogKEZyZWUpIOKGkCBDcmVhdGUg4oaQIERvd25sb2FkLiDYp9mB2KrYrSDYp9mE2YXZhNmBICjigI4uY29uZikg2YjYp9mE2LXZgiDZg9mEINin2YTZhNmKINmB2YrZhyDZh9mI2YYuINin2YTYo9is2YfYstipINin2YTZhNmKINmF2Kcg2KXZhNmH2KcgVlBOINmH2YjZhiDZhdinINio2YrYuNmH2LHZhNmH2Kcg2K7Zitin2LEgVlBOINij2KjYr9in2YsuPC9kaXY+CiAgICAgIDxkaXYgaWQ9InZzdGF0ZSIgc3R5bGU9Im1hcmdpbi10b3A6OHB4O2ZvbnQtc2l6ZToxM3B4Ij48L2Rpdj4KICAgICAgPHRleHRhcmVhIGlkPSJ2Y29uZiIgcm93cz0iNyIgc3BlbGxjaGVjaz0iZmFsc2UiIHBsYWNlaG9sZGVyPSJbSW50ZXJmYWNlXSYjMTA7UHJpdmF0ZUtleSA9IOKApiYjMTA7QWRkcmVzcyA9IDEwLjIuMC4yLzMyJiMxMDsmIzEwO1tQZWVyXSYjMTA7UHVibGljS2V5ID0g4oCmJiMxMDtFbmRwb2ludCA9IOKApjo1MTgyMCIgc3R5bGU9IndpZHRoOjEwMCU7bWFyZ2luLXRvcDo4cHg7ZGlyZWN0aW9uOmx0cjt0ZXh0LWFsaWduOmxlZnQ7Zm9udC1mYW1pbHk6bW9ub3NwYWNlO2ZvbnQtc2l6ZToxMnB4Ij48L3RleHRhcmVhPgogICAgICA8ZGl2IHN0eWxlPSJtYXJnaW4tdG9wOjhweDtkaXNwbGF5OmZsZXg7Z2FwOjEwcHgiPgogICAgICAgIDxidXR0b24gY2xhc3M9ImJ0biBzbSIgaWQ9InZzYXZlIj7YrdmB2Lgg2KfZhNmAIFZQTjwvYnV0dG9uPgogICAgICAgIDxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgaWQ9InZkZWwiPti02YrZhCDYp9mE2YAgVlBOPC9idXR0b24+CiAgICAgIDwvZGl2PgogICAgPC9kaXY+CiAgICA8ZGl2IGNsYXNzPSJzZWMiIGlkPSJjc2VjIj4KICAgICAgPGgzPvCfj6Ag2YPYp9mF2YrYsdin2Kog2KfZhNio2YrYqiAoTGl2ZSBIb21lKTwvaDM+CiAgICAgIDxkaXYgY2xhc3M9Im11dGVkIiBzdHlsZT0iZm9udC1zaXplOjEyLjVweDtsaW5lLWhlaWdodDoxLjciPtis2YfYp9iyINin2YTYqtiz2KzZitmEIChOVlIpINiq2KjYuSBEYWh1YS4gPGI+2KfZhNij2YHYttmEINmI2KfZhNij2KvYqNiqOiDYp9mE2LnZhtmI2KfZhiDYp9mE2YXYqNin2LTYsTwvYj4gKNmG2LfYp9mCIERETlMg2KPZiCBJUCDYp9mE2LnYp9mFKSDZhdi5INiq2K3ZiNmK2YQg2YXZhtmB2LAgNTU0INio2KfZhNix2KfZiNiq2LEg4oCUINio2YrYtNiq2LrZhCDYqNi02YPZhNmG2Kcg2KfZhNmD2KfZhdmEINio2K/ZiNmGINij2Yog2LPZitix2YHYsSDZiNiz2YrYty4g2KXYsNinINmF2Kcg2YHZiiDYudmG2YjYp9mGINmF2KjYp9i02LHYjCDYqNmK2KzYsdmR2Kgg2LnZhiDYt9ix2YrZgiDYs9it2KfYqNipIERhaHVhINio2KfZhNix2YLZhSDYp9mE2KrYs9mE2LPZhNmKIChTTikuINin2YTYo9is2YfYstipINin2YTZhNmKINmF2Kcg2KXZhNmH2Kcg2YPYp9mF2YrYsdin2Kog2YfZiNmGINmF2Kcg2KjZiti42YfYsdmE2YfYpyDYstixIExpdmUgSG9tZS4g2YXYpyDZgdmKINiq2LPYrNmK2YQ6INio2Ksg2YXYqNin2LTYsSDYqNizLjwvZGl2PgogICAgICA8ZGl2IGlkPSJjc3RhdGUiIHN0eWxlPSJtYXJnaW4tdG9wOjhweDtmb250LXNpemU6MTNweCI+PC9kaXY+CiAgICAgIDxkaXYgc3R5bGU9ImRpc3BsYXk6Z3JpZDtncmlkLXRlbXBsYXRlLWNvbHVtbnM6MWZyIDFmcjtnYXA6OHB4O21hcmdpbi10b3A6OHB4Ij4KICAgICAgICA8aW5wdXQgaWQ9ImNob3N0IiBwbGFjZWhvbGRlcj0i2KfZhNi52YbZiNin2YYg2KfZhNmF2KjYp9i02LE6IERETlMg2KPZiCBJUCAo2KfZhNij2YHYttmEKSIgc3R5bGU9ImRpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpsZWZ0Ij4KICAgICAgICA8aW5wdXQgaWQ9ImNycG9ydCIgdHlwZT0ibnVtYmVyIiBtaW49IjEiIG1heD0iNjU1MzUiIHBsYWNlaG9sZGVyPSLZhdmG2YHYsCBSVFNQICg1NTQpIiBzdHlsZT0iZGlyZWN0aW9uOmx0cjt0ZXh0LWFsaWduOmxlZnQiPgogICAgICAgIDxpbnB1dCBpZD0iY3NuIiBwbGFjZWhvbGRlcj0i2KPZiCDYp9mE2LHZgtmFINin2YTYqtiz2YTYs9mE2YogU04gKNiz2K3Yp9io2KkpIiBzdHlsZT0iZGlyZWN0aW9uOmx0cjt0ZXh0LWFsaWduOmxlZnQiPgogICAgICAgIDxpbnB1dCBpZD0iY2NoIiB0eXBlPSJudW1iZXIiIG1pbj0iMSIgbWF4PSI2NCIgcGxhY2Vob2xkZXI9Iti52K/YryDYp9mE2YPYp9mF2YrYsdin2KoiIHN0eWxlPSJkaXJlY3Rpb246bHRyO3RleHQtYWxpZ246bGVmdCI+CiAgICAgICAgPGlucHV0IGlkPSJjdXNlciIgcGxhY2Vob2xkZXI9Itin2LPZhSDYp9mE2YXYs9iq2K7Yr9mFIChhZG1pbikiIGF1dG9jb21wbGV0ZT0ib2ZmIiBzdHlsZT0iZGlyZWN0aW9uOmx0cjt0ZXh0LWFsaWduOmxlZnQiPgogICAgICAgIDxpbnB1dCBpZD0iY3Bhc3MiIHR5cGU9InBhc3N3b3JkIiBwbGFjZWhvbGRlcj0i2KjYp9iz2YjYsdivINin2YTZgCBOVlIiIGF1dG9jb21wbGV0ZT0ibmV3LXBhc3N3b3JkIiBzdHlsZT0iZGlyZWN0aW9uOmx0cjt0ZXh0LWFsaWduOmxlZnQiPgogICAgICA8L2Rpdj4KICAgICAgPGRpdiBzdHlsZT0ibWFyZ2luLXRvcDo4cHg7ZGlzcGxheTpmbGV4O2dhcDoxMHB4Ij4KICAgICAgICA8YnV0dG9uIGNsYXNzPSJidG4gc20iIGlkPSJjc2F2ZSI+2K3Zgdi4INin2YTZg9in2YXZitix2KfYqjwvYnV0dG9uPgogICAgICAgIDxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgaWQ9ImNkZWwiPti02YrZhCDYp9mE2YPYp9mF2YrYsdin2Ko8L2J1dHRvbj4KICAgICAgPC9kaXY+CiAgICA8L2Rpdj4KICAgIDxkaXYgY2xhc3M9Im1zZyIgaWQ9InNtIj48L2Rpdj4KICA8L2Rpdj4KICA8ZGl2IGNsYXNzPSJkZiI+PGJ1dHRvbiBjbGFzcz0iYnRuIiBpZD0ic2F2ZSI+2K3Zgdi4PC9idXR0b24+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IiBpZD0iY2FuY2VsIj7YpdmE2LrYp9ihPC9idXR0b24+PHNwYW4gY2xhc3M9InNwYWNlciIgc3R5bGU9ImZsZXg6MSI+PC9zcGFuPjxidXR0b24gY2xhc3M9ImJ0biByZWQgaGlkZSIgaWQ9ImRlbCI+2K3YsNmBINin2YTYrNmH2KfYsjwvYnV0dG9uPjwvZGl2Pgo8L2Rpdj4KPGRpdiBjbGFzcz0idG9hc3QiIGlkPSJ0b2FzdCI+PC9kaXY+Cgo8c2NyaXB0Pgpjb25zdCAkID0gKGlkKSA9PiBkb2N1bWVudC5nZXRFbGVtZW50QnlJZChpZCk7CmNvbnN0IGFwaSA9IChwLCBiKSA9PiBmZXRjaCgnL2FkbWluL2FwaS8nICsgcCwgYiA/IHsgbWV0aG9kOiAnUE9TVCcsIGhlYWRlcnM6IHsgJ0NvbnRlbnQtVHlwZSc6ICdhcHBsaWNhdGlvbi9qc29uJyB9LCBib2R5OiBKU09OLnN0cmluZ2lmeShiKSwgY3JlZGVudGlhbHM6ICdzYW1lLW9yaWdpbicgfSA6IHsgY3JlZGVudGlhbHM6ICdzYW1lLW9yaWdpbicgfSkKICAudGhlbihhc3luYyAocikgPT4gKHsgb2s6IHIub2ssIC4uLihhd2FpdCByLmpzb24oKS5jYXRjaCgoKSA9PiAoe30pKSkgfSkpOwpjb25zdCBlc2MgPSAocykgPT4gU3RyaW5nKHMgPz8gJycpLnJlcGxhY2UoL1smPD4iJ10vZywgKGMpID0+ICh7ICcmJzogJyZhbXA7JywgJzwnOiAnJmx0OycsICc+JzogJyZndDsnLCAnIic6ICcmcXVvdDsnLCAiJyI6ICcmIzM5OycgfVtjXSkpOwpjb25zdCBEQVkgPSA4NjQwMDAwMDsKY29uc3QgYWdvID0gKHQpID0+IHsgaWYgKCF0KSByZXR1cm4gJ+KAlCc7IGNvbnN0IG0gPSBNYXRoLnJvdW5kKChEYXRlLm5vdygpIC0gdCkgLyA2MDAwMCk7IHJldHVybiBtIDwgMSA/ICfYp9mE2KLZhicgOiBtIDwgNjAgPyBgJHttfSDYr9mC2YrZgtipYCA6IG0gPCAxNDQwID8gYCR7TWF0aC5yb3VuZChtIC8gNjApfSDYs9in2LnYqWAgOiBgJHtNYXRoLnJvdW5kKG0gLyAxNDQwKX0g2YrZiNmFYDsgfTsKY29uc3QgZGF5ID0gKHQpID0+IHQgPyBuZXcgRGF0ZSh0KS50b0lTT1N0cmluZygpLnNsaWNlKDAsIDEwKSA6ICcnOwpjb25zdCBwcmV0dHkgPSAoYykgPT4gYy5yZXBsYWNlKC8oXGR7NH0pKFxkezR9KS8sICckMSAkMicpOwpsZXQgZGV2cyA9IFtdLCBwbGF5bGlzdHMgPSBbXSwgZmlsdGVyID0gJ2FsbCcsIGVkaXRpbmcgPSBudWxsOwoKZnVuY3Rpb24gdG9hc3QodCkgeyBjb25zdCBlID0gJCgndG9hc3QnKTsgZS50ZXh0Q29udGVudCA9IHQ7IGUuY2xhc3NMaXN0LmFkZCgnc2hvdycpOyBjbGVhclRpbWVvdXQoZS5fdCk7IGUuX3QgPSBzZXRUaW1lb3V0KCgpID0+IGUuY2xhc3NMaXN0LnJlbW92ZSgnc2hvdycpLCAyNjAwKTsgfQoKZnVuY3Rpb24gc3RhdGUoZCkgewogIGNvbnN0IG5vdyA9IERhdGUubm93KCk7CiAgaWYgKCFkLmFjdGl2ZSkgcmV0dXJuIHsgazogJ29mZicsIHQ6ICfZhdmI2YLZiNmBJyB9OwogIGlmIChkLmV4cGlyZXMgJiYgZC5leHBpcmVzIDwgbm93KSByZXR1cm4geyBrOiAnZXhwJywgdDogJ9mF2YbYqtmH2YonIH07CiAgaWYgKCFkLmhhc19sb2dpbiB8fCAhZC5wbGF5bGlzdCkgcmV0dXJuIHsgazogJ3dhaXQnLCB0OiAn2KjYp9mG2KrYuNin2LEg2KfZhNiq2YHYudmK2YQnIH07CiAgaWYgKGQuZXhwaXJlcyAmJiBkLmV4cGlyZXMgLSBub3cgPCA3ICogREFZKSByZXR1cm4geyBrOiAnc29vbicsIHQ6IGDZitmG2KrZh9mKINiu2YTYp9mEICR7TWF0aC5tYXgoMSwgTWF0aC5jZWlsKChkLmV4cGlyZXMgLSBub3cpIC8gREFZKSl9INmK2YjZhWAgfTsKICByZXR1cm4geyBrOiAnb24nLCB0OiAn2LTYutmR2KfZhCcgfTsKfQovLyBjb25uZWN0ZWQgPSB0aGUgYXBwJ3Mgb3duIHNpZ24gaW4gdGhlIGxhc3QgMyBtaW51dGVzICgxNyBEZWMgMjAyNjogb3RoZXIgY2FsbHMgbWFkZSBhIFRWIHRoYXQgd2FzIG9mZiBsb29rIG9uKQpjb25zdCBpc09ubGluZSA9IChkKSA9PiBkLnBpbmdfdCAhPSBudWxsID8gKGQucGluZ190ID4gMCAmJiBEYXRlLm5vdygpIC0gZC5waW5nX3QgPCAzICogNjAwMDApIDogKGQuc2VlbiAmJiBEYXRlLm5vdygpIC0gZC5zZWVuIDwgMyAqIDYwMDAwKTsgICAvLyB0aGUgYXBwIHNheXMgaXQgaXMgb3BlbiBldmVyeSBtaW51dGUgKDUgRGVjIDIwMjYpCi8vIHdoYXQgdGhlIGRldmljZSBpcyB3YXRjaGluZyBub3cgKHRvbGQgYnkgdGhlIGFwcCBldmVyeSAxMDAgcykgb3Igd2F0Y2hlZCBsYXN0CmNvbnN0IEtJTkQgPSB7IGxpdmU6ICfwn5O6JywgbW92aWU6ICfwn46sJywgc2VyaWVzOiAn8J+OnicsIHJlY29yZGluZzogJ+KPuicsIHZpZGVvOiAn4pa2JyB9Owpjb25zdCBpc1dhdGNoaW5nID0gKGQpID0+IGQubm93X3QgJiYgRGF0ZS5ub3coKSAtIGQubm93X3QgPCAyICogNjAwMDA7ICAgLy8gd2hhdCBwbGF5cyBpcyBzYWlkIGV2ZXJ5IDQ1IHMKLy8gd2hlcmUgdGhlIGRldmljZSBpcyBub3csIGZyb20gaXRzIGludGVybmV0OiBmbGFnICsgY291bnRyeSArIGNpdHksIGFuZCDwn5SSIHdoZW4gaXQgY29tZXMgdGhyb3VnaCBvdXIgVlBOCmNvbnN0IGZsYWcgPSAoYykgPT4gYyAmJiBjLmxlbmd0aCA9PT0gMiA/IFN0cmluZy5mcm9tQ29kZVBvaW50KC4uLlsuLi5jLnRvVXBwZXJDYXNlKCldLm1hcCgoeCkgPT4gMTI3Mzk3ICsgeC5jaGFyQ29kZUF0KDApKSkgOiAnJzsKZnVuY3Rpb24gd2hlcmUoZCkgewogIGlmICghZC5jb3VudHJ5KSByZXR1cm4gJyc7CiAgbGV0IG4gPSBkLmNvdW50cnk7IHRyeSB7IG4gPSBuZXcgSW50bC5EaXNwbGF5TmFtZXMoWydhciddLCB7IHR5cGU6ICdyZWdpb24nIH0pLm9mKGQuY291bnRyeSkgfHwgZC5jb3VudHJ5OyB9IGNhdGNoIChlKSB7fQogIGNvbnN0IHYgPSBkLm9uX3ZwbiA/ICcgPHNwYW4gY2xhc3M9InZwbm9uIj7wn5SSIFZQTiDYtNi62ZHYp9mEIChQcm90b24pPC9zcGFuPicgOiBkLmhhc192cG4gPyAnIDxzcGFuIGNsYXNzPSJtdXRlZCI+wrcgVlBOINmF2LfZgdmKPC9zcGFuPicgOiAnJzsKICByZXR1cm4gYDxzbWFsbCBjbGFzcz0id2hlcmUiPvCfk40gJHtmbGFnKGQuY291bnRyeSl9ICR7ZXNjKG4pfSR7ZC5jaXR5ID8gJyDCtyAnICsgZXNjKGQuY2l0eSkgOiAnJ30ke3Z9PC9zbWFsbD5gOwp9CmZ1bmN0aW9uIHdhdGNoaW5nKGQpIHsKICBpZiAoIWQubm93X3QgfHwgIWQubm93X3RpdGxlKSByZXR1cm4gJyc7CiAgY29uc3Qgd2hhdCA9IGAke0tJTkRbZC5ub3dfa2luZF0gfHwgJ+KWtid9ICR7ZXNjKGQubm93X3RpdGxlKX0ke2Qubm93X3BsYXlsaXN0ID8gJyA8c3BhbiBjbGFzcz0ibXV0ZWQiPsK3ICcgKyBlc2MoZC5ub3dfcGxheWxpc3QpICsgJzwvc3Bhbj4nIDogJyd9YDsKICByZXR1cm4gaXNXYXRjaGluZyhkKSA/IGA8c21hbGwgY2xhc3M9Im5vd29uIj48c3BhbiBjbGFzcz0ib25saW5lIj48L3NwYW4+2YrYtNin2YfYryDYp9mE2KLZhjogJHt3aGF0fTwvc21hbGw+YCA6IGA8c21hbGwgY2xhc3M9Im5vd29mZiI+2KLYrtixINmF2LTYp9mH2K/YqSAo2YLYqNmEICR7YWdvKGQubm93X3QpfSk6ICR7d2hhdH08L3NtYWxsPmA7Cn0KCmFzeW5jIGZ1bmN0aW9uIGluaXQoKSB7CiAgY29uc3QgcyA9IGF3YWl0IGFwaSgnc3RhdGUnKTsKICBwbGF5bGlzdHMgPSBzLnBsYXlsaXN0cyB8fCBbXTsKICBjb25zdCBvcHRzID0gcGxheWxpc3RzLm1hcCgocCkgPT4gYDxvcHRpb24gdmFsdWU9IiR7ZXNjKHApfSI+JHtlc2MocCl9PC9vcHRpb24+YCkuam9pbignJyk7CiAgJCgncGwnKS5pbm5lckhUTUwgPSBvcHRzOyAkKCd4cGwnKS5pbm5lckhUTUwgPSBvcHRzOwogIGlmIChzLnNpZ25lZCkgcmV0dXJuIHNob3coKTsKICAkKCdsb2dpbicpLmNsYXNzTGlzdC5yZW1vdmUoJ2hpZGUnKTsKICBpZiAocy5zZXR1cCkgeyAkKCdsdCcpLnRleHRDb250ZW50ID0gJ9ij2YjZhCDZhdix2Kk6INin2K7Yqtin2LEg2YPZhNmF2Kkg2LPYsSDZhNmE2KXYr9in2LHYqSc7ICQoJ2xoJykudGV4dENvbnRlbnQgPSAnOCDYo9it2LHZgSDYudmE2Ykg2KfZhNij2YLZhC4g2YfYp9mKINin2YTZg9mE2YXYqSDYqNiq2K/YrtmE2YMg2LnZhNmJINin2YTZhdmI2YLYuSDZhdmGINij2Yog2KzZh9in2LIuJzsgJCgncHcnKS5hdXRvY29tcGxldGUgPSAnbmV3LXBhc3N3b3JkJzsgfQogICQoJ3B3JykuZm9jdXMoKTsKfQokKCdnbycpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgY29uc3QgciA9IGF3YWl0IGFwaSgnbG9naW4nLCB7IHBhc3N3b3JkOiAkKCdwdycpLnZhbHVlLCBzZXR1cDogbmV3IFVSTFNlYXJjaFBhcmFtcyhsb2NhdGlvbi5zZWFyY2gpLmdldCgnc2V0dXAnKSB8fCAnJyB9KTsKICBpZiAoci5vaykgeyAkKCdwdycpLnZhbHVlID0gJyc7IHNob3coKTsgfSBlbHNlICQoJ2xtJykudGV4dENvbnRlbnQgPSByLmVycm9yIHx8ICfYrti32KMnOwp9OwokKCdwdycpLm9ua2V5ZG93biA9IChlKSA9PiB7IGlmIChlLmtleSA9PT0gJ0VudGVyJykgJCgnZ28nKS5jbGljaygpOyB9OwokKCdvdXQnKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4geyBhd2FpdCBhcGkoJ2xvZ291dCcsIHt9KTsgbG9jYXRpb24ucmVsb2FkKCk7IH07CgpmdW5jdGlvbiBzaG93KCkgeyAkKCdsb2dpbicpLmNsYXNzTGlzdC5hZGQoJ2hpZGUnKTsgJCgnYXBwJykuY2xhc3NMaXN0LnJlbW92ZSgnaGlkZScpOyBsb2FkKCk7IH0KCmNvbnN0IFZJRVdTID0geyBkYXNoOiBbJ9mE2YjYrdipINin2YTYqtit2YPZhScsICfZhti42LHYqSDYs9ix2YrYudipINi52YTZiSDZg9mEINin2YTYo9is2YfYstipJ10sIGRldnM6IFsn2KfZhNij2KzZh9iy2KknLCAn2YPZhCDYp9mE2LLYqNin2YrZhiDigJQg2KfYtti62Lcg2LnZhNmJINij2Yog2KzZh9in2LIg2YTYqti52K/ZitmE2YcnXSwgcHJvbW86IFsnUHJvbW8gY29kZXMnLCAn2YPZhCDZg9mI2K8g2KjZiti02KrYutmEINmF2LHYqSDZiNit2K/YqSDYudmE2Ykg2KzZh9in2LIg2YjYp9it2K8nXSwgcGF5OiBbJ9in2YTYr9mB2LknLCAn2KfZhNmE2Yog2KjYsdinINin2YTYr9in2KbYsdipINio2YrYr9mB2Lkg4oCUINmI2KfZhNmE2Yog2KzZiNmR2KfZh9inINio2YrYp9iu2K8gUHJvbW8gY29kZSddLCBoZWxwOiBbJ9i32LHZitmC2Kkg2KfZhNin2LPYqtiu2K/Yp9mFJywgJ9iu2LfZiNin2Kog2LPYsdmK2LnYqSddLCBlcGc6IFsn2KfZhNiv2YTZitmEIChFUEcpJywgJ9mD2YQg2YXYtdin2K/YsSDYp9mE2K/ZhNmK2YQg2YjZg9mEINmC2YbYp9ipOiDYtNi62ZHYp9mEINmI2YTYpyDZiNin2YLZgdiMINmI2LTZiCDYudmE2YrZh9inINmH2LPZhyddIH07CmxldCBjdXJWaWV3ID0gJ2Rhc2gnOwpmdW5jdGlvbiB2aWV3KHYpIHsKICBjdXJWaWV3ID0gdjsKICBkb2N1bWVudC5xdWVyeVNlbGVjdG9yQWxsKCcubmF2W2RhdGEtdl0nKS5mb3JFYWNoKChuKSA9PiBuLmNsYXNzTGlzdC50b2dnbGUoJ29uJywgbi5kYXRhc2V0LnYgPT09IHYpKTsKICBjb25zdCBvbiA9IGRvY3VtZW50LnF1ZXJ5U2VsZWN0b3IoJy5uYXYub24nKTsgaWYgKG9uICYmIG9uLnNjcm9sbEludG9WaWV3ICYmIGlubmVyV2lkdGggPD0gODIwKSBvbi5zY3JvbGxJbnRvVmlldyh7IGlubGluZTogJ2NlbnRlcicsIGJsb2NrOiAnbmVhcmVzdCcgfSk7CiAgT2JqZWN0LmtleXMoVklFV1MpLmZvckVhY2goKGspID0+ICQoJ3YtJyArIGspLmNsYXNzTGlzdC50b2dnbGUoJ2hpZGUnLCBrICE9PSB2KSk7CiAgJCgndnQnKS50ZXh0Q29udGVudCA9IFZJRVdTW3ZdWzBdOyAkKCd2cycpLnRleHRDb250ZW50ID0gVklFV1Nbdl1bMV07CiAgaWYgKHYgPT09ICdwcm9tbycpIGxvYWRQcm9tb3MoKTsKICBpZiAodiA9PT0gJ3BheScpIGxvYWRQYXkoKTsKICBpZiAodiA9PT0gJ2VwZycpIGxvYWRFcGcoKTsKfQovLyAtLS0tLS0tLS0tIHRoZSBndWlkZSBtb25pdG9yIChvd25lciwgOCBEZWMgMjAyNik6IHJlYWQgZnJvbSB0aGUgZXBnLXN0YXR1cyBicmFuY2gsIG1hZGUgZXZlcnkgMzAgbWludXRlcyAtLS0tLS0tLS0tCmNvbnN0IEVQR19SQVcgPSAnaHR0cHM6Ly9yYXcuZ2l0aHVidXNlcmNvbnRlbnQuY29tL1NhdWRpMjM3MjMvVW5pZmllZC1NRU5BLUVQRy9lcGctc3RhdHVzLyc7CmNvbnN0IFNUID0geyBvazogWyfYtNi62ZHYp9mEJywgJ3Mtb24nXSwgd2FybjogWyfYp9mG2KrYqNmHJywgJ3Mtc29vbiddLCBkb3duOiBbJ9mI2KfZgtmBJywgJ3MtZXhwJ10gfTsKY29uc3QgQ0hfU1QgPSB7IG9rOiBbJ+KckycsICdzLW9uJ10sIG5vbmU6IFsn2YXYpyDYpdmE2YfYpyDYr9mE2YrZhCcsICdzLWV4cCddLCBtaXNzaW5nOiBbJ9in2YTYr9mE2YrZhCDZhdi0INmI2KfYtdmEJywgJ3MtZXhwJ10sIGVtcHR5OiBbJ9in2YTYr9mE2YrZhCDZgdin2LbZiicsICdzLXNvb24nXSB9Owpjb25zdCBIT1cgPSB7IHdlYjogJ9il2YbYqiDYp9iu2KrYsdiq2Ycg2YXZhiDZh9mI2YYnLCBydWxlOiAn2YLYp9i52K/YqSDYq9in2KjYqtipINio2KfZhNmD2YjYrycsIG1hcDogJ9mF2LfYp9io2YLYqSDYp9mE2KfYs9mFIChjaGFubmVsX21hcCknLCBhdXRvOiAn2YXYt9in2KjZgtipINiq2YTZgtin2KbZitipINio2KfZhNin2LPZhSDZiNin2YTYr9mI2YTYqScsICcnOiAn4oCUJyB9Owpjb25zdCBocnMgPSAoaCkgPT4gaCA9PSBudWxsID8gJ+KAlCcgOiBoIDwgNDggPyBgJHtNYXRoLnJvdW5kKGgpfSDYs9in2LnYqWAgOiBgJHsoaCAvIDI0KS50b0ZpeGVkKDEpfSDZitmI2YVgOwpjb25zdCBobSA9ICh0KSA9PiB0ID8gbmV3IERhdGUodCAqIDEwMDApLnRvTG9jYWxlVGltZVN0cmluZygnZW4tR0InLCB7IGhvdXI6ICcyLWRpZ2l0JywgbWludXRlOiAnMi1kaWdpdCcgfSkgOiAnJzsKY29uc3Qgc3BhbiA9IChhLCBiKSA9PiBhID8gYDxzcGFuIGNsYXNzPSJ0bSI+JHtobShhKX3igJMke2htKGIpfTwvc3Bhbj5gIDogJyc7Ci8vIGNvbHVtbnMgb2YgYSByb3cgKHRvb2xzL2VwZ19tb25pdG9yLnB5KTogMCBpZCAxIG5hbWUgMiBncm91cCAzIGd1aWRlIDQgc3RhdGUgNSBub3cgNiBuZXh0IDcgZGVzYyA4IGFoZWFkX2ggOSBmaXJzdF9zZWVuCi8vIDEwIGtpbmQgMTEga2luZF91cGRhdGVkIDEyIGhvdyAxMyBub3dfc3RhcnQgMTQgbm93X3N0b3AgMTUgbmV4dF9zdGFydCAxNiBuZXh0X3N0b3AgMTcgbmV4dF9kZXNjCmxldCBlcGdQbCA9ICcnLCBlcGdEYXRhID0gbnVsbCwgZXBnRiA9ICdiYWQnLCBlcGdTdW0gPSBudWxsLCBlcGdJZHMgPSBudWxsLCBlcGdQZW5kaW5nID0ge30sIGVwZ0NoZWNraW5nID0gMDsKYXN5bmMgZnVuY3Rpb24gbG9hZEVwZygpIHsKICBsZXQgczsKICB0cnkgeyBzID0gYXdhaXQgKGF3YWl0IGZldGNoKEVQR19SQVcgKyAnc3VtbWFyeS5qc29uP3Q9JyArIERhdGUubm93KCksIHsgY2FjaGU6ICduby1zdG9yZScgfSkpLmpzb24oKTsgfQogIGNhdGNoIChlKSB7ICQoJ2VwZy1zcmMnKS5pbm5lckhUTUwgPSAnPHRyPjx0ZCBjb2xzcGFuPSI1IiBjbGFzcz0iZW1wdHkiPtmF2Kcg2YLYr9ix2Kog2KPZgtix2Kcg2KfZhNmB2K3YtSDigJQg2KzYsdmR2Kgg2YPZhdin2YYg2LTZiNmKPC90ZD48L3RyPic7IHJldHVybjsgfQogIGNvbnN0IGZyZXNoID0gZXBnQ2hlY2tpbmcgJiYgcy50ICogMTAwMCA+IGVwZ0NoZWNraW5nOwogIGVwZ1N1bSA9IHM7CiAgJCgnZXBnLXQnKS50ZXh0Q29udGVudCA9ICfYotiu2LEg2YHYrdi1INmC2KjZhCAnICsgYWdvKHMudCAqIDEwMDApICsgKGVwZ0NoZWNraW5nICYmICFmcmVzaCA/ICcgwrcg2KfZhNmB2K3YtSDYp9mE2KzYr9mK2K8g2LTYutmR2KfZhOKApicgOiAnJyk7CiAgaWYgKGZyZXNoKSB7IGVwZ0NoZWNraW5nID0gMDsgdG9hc3QoJ9iu2YTYtSDYp9mE2YHYrdi1IOKckycpOyB9CiAgY29uc3QgYmFkID0gcy5zb3VyY2VzLmZpbHRlcigoeCkgPT4geC5zdGF0ZSAhPT0gJ29rJykubGVuZ3RoOwogIGNvbnN0IG1pc3MgPSBzLnBsYXlsaXN0cy5yZWR1Y2UoKGEsIHApID0+IGEgKyBwLndpdGhvdXQsIDApLCBudyA9IHMucGxheWxpc3RzLnJlZHVjZSgoYSwgcCkgPT4gYSArIHAubmV3X3dpdGhvdXQsIDApOwogICQoJ2VwZy1zdGF0cycpLmlubmVySFRNTCA9IFtbJ9in2YTYo9iv2YTYqScsIHMuc291cmNlcy5sZW5ndGgsICd2YXIoLS10MiknXSwgWyfYtNi62ZHYp9mE2KknLCBzLnNvdXJjZXMubGVuZ3RoIC0gYmFkLCAndmFyKC0tYSknXSwgWyfYqNiv2YfYpyDYp9mG2KrYqNin2YcnLCBiYWQsIGJhZCA/ICd2YXIoLS1yKScgOiAndmFyKC0tYSknXSwKICAgIFsn2YLZhtmI2KfYqiDYqNmE2Kcg2K/ZhNmK2YQnLCBtaXNzLCAndmFyKC0teSknXSwgWyfYrNiv2YrYr9ipINio2YTYpyDYr9mE2YrZhCcsIG53LCBudyA/ICd2YXIoLS1yKScgOiAndmFyKC0tYSknXV0KICAgIC5tYXAoKFtsLCBuLCBjXSkgPT4gYDxkaXYgY2xhc3M9InN0YXQiPjxkaXYgY2xhc3M9ImwiPjxzcGFuIGNsYXNzPSJkb3QiIHN0eWxlPSJiYWNrZ3JvdW5kOiR7Y30iPjwvc3Bhbj4ke2x9PC9kaXY+PGRpdiBjbGFzcz0ibiI+JHtufTwvZGl2PjwvZGl2PmApLmpvaW4oJycpOwogICQoJ2VwZy1zcmMnKS5pbm5lckhUTUwgPSBzLnNvdXJjZXMubWFwKCh4KSA9PiBgPHRyPjx0ZD48Yj4ke2VzYyh4Lm5hbWUpfTwvYj48YnI+PHNtYWxsIGNsYXNzPSJtdXRlZCI+JHtlc2MoeC5maWxlKX08L3NtYWxsPjwvdGQ+CiAgICA8dGQ+PHNwYW4gY2xhc3M9InN0ICR7U1RbeC5zdGF0ZV1bMV19Ij4ke1NUW3guc3RhdGVdWzBdfTwvc3Bhbj48YnI+PHNtYWxsIGNsYXNzPSJtdXRlZCI+JHtlc2MoeC53aHkpfTwvc21hbGw+PC90ZD4KICAgIDx0ZD4ke2hycyh4LmFoZWFkX2gpfSR7eC5idWlsdCA/IGA8YnI+PHNtYWxsIGNsYXNzPSJtdXRlZCI+JHt4Lm5leHQ0OH0g2KjYsdmG2KfZhdisINio2KfZhNmAIDQ4INiz2KfYudipPC9zbWFsbD5gIDogJyd9PC90ZD48dGQgY2xhc3M9ImhpZGUtbSI+JHt4LnByb2dyYW1tZXN9PC90ZD48dGQgY2xhc3M9ImhpZGUtbSBtdXRlZCI+JHt4LnVwZGF0ZWQgPyAn2YLYqNmEICcgKyBhZ28oeC51cGRhdGVkICogMTAwMCkgOiAn4oCUJ308L3RkPjwvdHI+YCkuam9pbignJyk7CiAgJCgnZXBnLWtpbmRzJykuaW5uZXJIVE1MID0gcy5raW5kcy5maWx0ZXIoKGspID0+IGsuY2hhbm5lbHMpLm1hcCgoaykgPT4gYDx0cj48dGQ+PGI+JHtlc2Moay5uYW1lKX08L2I+JHtrLmxpbmtzLmxlbmd0aCA/ICc8YnI+PHNtYWxsIGNsYXNzPSJtdXRlZCI+JyArIGsubGlua3MubWFwKChsKSA9PiBgJHtlc2MobC5uYW1lKX06ICR7bC53aXRofSDCtyAke2hycyhsLmFoZWFkX2gpfWApLmpvaW4oJyDCtyAnKSArICc8L3NtYWxsPicgOiAnJ308L3RkPgogICAgPHRkPiR7ay53aXRofSAvICR7ay5jaGFubmVsc308L3RkPjx0ZD48c3BhbiBjbGFzcz0ic3QgJHtTVFtrLnN0YXRlXVsxXX0iPiR7aHJzKGsuYWhlYWRfaCl9PC9zcGFuPjwvdGQ+PC90cj5gKS5qb2luKCcnKTsKICAkKCdlcGctcGxzJykuaW5uZXJIVE1MID0gcy5wbGF5bGlzdHMuZmlsdGVyKChwKSA9PiBwLmNoYW5uZWxzKS5tYXAoKHApID0+IGA8YnV0dG9uIGNsYXNzPSJjaGlwJHtwLnBsYXlsaXN0ID09PSBlcGdQbCA/ICcgb24nIDogJyd9IiBkYXRhLXBsPSIke2VzYyhwLnBsYXlsaXN0KX0iPiR7ZXNjKHAucGxheWxpc3QpfSDCtyAke3Aud2l0aG91dH0g2KjZhNinINiv2YTZitmEJHtwLm5ld193aXRob3V0ID8gJyDCtyAnICsgcC5uZXdfd2l0aG91dCArICcg2KzYr9mK2K/YqScgOiAnJ308L2J1dHRvbj5gKS5qb2luKCcnKTsKICAkKCdlcGctcGxzJykucXVlcnlTZWxlY3RvckFsbCgnW2RhdGEtcGxdJykuZm9yRWFjaCgoYikgPT4gYi5vbmNsaWNrID0gKCkgPT4gb3BlblBsKGIuZGF0YXNldC5wbCkpOwogIGxvYWRQZW5kaW5nKCk7IGxvYWRSdW5zKCk7CiAgaWYgKCFlcGdQbCB8fCBmcmVzaCkgb3BlblBsKGVwZ1BsIHx8IChzLnBsYXlsaXN0cy5maW5kKChwKSA9PiBwLnBsYXlsaXN0ID09PSAnc3Ryb25nJykgfHwgcy5wbGF5bGlzdHNbMF0pLnBsYXlsaXN0KTsgZWxzZSBkcmF3RXBnKCk7Cn0KLy8gZ3VpZGUgY2hvaWNlcyBzZW50IGZyb20gaGVyZSB0aGF0IEdpdEh1YiBoYXMgbm90IHdyaXR0ZW4geWV0ICh4dHJlYW0vZXBnX3dlYl9hcHBsaWVkLmpzb24ga2VlcHMgdGhlIGxhc3Qgb25lIHdyaXR0ZW4pCmFzeW5jIGZ1bmN0aW9uIGxvYWRQZW5kaW5nKCkgewogIHRyeSB7CiAgICBjb25zdCBbZSwgYV0gPSBhd2FpdCBQcm9taXNlLmFsbChbYXBpKCdlcGctZWRpdHMnKSwgZmV0Y2goJ2h0dHBzOi8vcmF3LmdpdGh1YnVzZXJjb250ZW50LmNvbS9TYXVkaTIzNzIzL1VuaWZpZWQtTUVOQS1FUEcvbWFpbi94dHJlYW0vZXBnX3dlYl9hcHBsaWVkLmpzb24/dD0nICsgRGF0ZS5ub3coKSwgeyBjYWNoZTogJ25vLXN0b3JlJyB9KS50aGVuKChyKSA9PiByLm9rID8gci5qc29uKCkgOiB7IGxhc3Q6IDAgfSkuY2F0Y2goKCkgPT4gKHsgbGFzdDogMCB9KSldKTsKICAgIGNvbnN0IGxhc3QgPSArKGEubGFzdCB8fCAwKSwgbSA9IHt9OwogICAgKGUuZWRpdHMgfHwgW10pLmZvckVhY2goKHgpID0+IHsgY29uc3QgayA9IHgucGwgKyAnOicgKyB4LnNpZDsgaWYgKCFtW2tdIHx8IG1ba10uaWQgPCB4LmlkKSBtW2tdID0geDsgfSk7CiAgICAvLyBhIGNob2ljZSB3cml0dGVuIHRvIEdpdEh1YiBjb3VudHMgYXMgcGVuZGluZyB1bnRpbCB0aGUgZ3VpZGUgY2hlY2sgYWZ0ZXIgaXQgc2hvd3MgaXQKICAgIGVwZ1BlbmRpbmcgPSB7fTsgT2JqZWN0LmVudHJpZXMobSkuZm9yRWFjaCgoW2ssIHhdKSA9PiB7IGlmICh4LmlkID4gbGFzdCB8fCAoZXBnU3VtICYmIHgudCA+IGVwZ1N1bS50ICogMTAwMCkpIGVwZ1BlbmRpbmdba10gPSB4OyB9KTsKICAgIGRyYXdFcGcoKTsKICB9IGNhdGNoIChlcnIpIHsgfQp9CmFzeW5jIGZ1bmN0aW9uIG9wZW5QbChwbCkgewogIGVwZ1BsID0gcGw7IGRvY3VtZW50LnF1ZXJ5U2VsZWN0b3JBbGwoJyNlcGctcGxzIC5jaGlwJykuZm9yRWFjaCgoYikgPT4gYi5jbGFzc0xpc3QudG9nZ2xlKCdvbicsIGIuZGF0YXNldC5wbCA9PT0gcGwpKTsKICAkKCdlcGctY2gnKS5pbm5lckhUTUwgPSAnPHRyPjx0ZCBjb2xzcGFuPSI0IiBjbGFzcz0iZW1wdHkiPuKApjwvdGQ+PC90cj4nOwogIHRyeSB7IGVwZ0RhdGEgPSBhd2FpdCAoYXdhaXQgZmV0Y2goRVBHX1JBVyArIHBsICsgJy5qc29uP3Q9JyArIERhdGUubm93KCksIHsgY2FjaGU6ICduby1zdG9yZScgfSkpLmpzb24oKTsgfSBjYXRjaCAoZSkgeyBlcGdEYXRhID0gbnVsbDsgfQogIGNvbnN0IGdzID0gZXBnRGF0YSA/IFsuLi5uZXcgU2V0KGVwZ0RhdGEucm93cy5tYXAoKHIpID0+IHJbMl0pKV0gOiBbXSwgY3VyID0gJCgnZXBnLWcnKS52YWx1ZTsKICAkKCdlcGctZycpLmlubmVySFRNTCA9ICc8b3B0aW9uIHZhbHVlPSIiPtmD2YQg2KfZhNmF2KzZhdmI2LnYp9iqPC9vcHRpb24+JyArIGdzLm1hcCgoZykgPT4gYDxvcHRpb24ke2cgPT09IGN1ciA/ICcgc2VsZWN0ZWQnIDogJyd9PiR7ZXNjKGcpfTwvb3B0aW9uPmApLmpvaW4oJycpOwogIGRyYXdFcGcoKTsKfQpmdW5jdGlvbiBlcGdSb3dTdGF0ZShyKSB7IHJldHVybiBlcGdQZW5kaW5nW2VwZ1BsICsgJzonICsgclswXV0gPyAncGVuZGluZycgOiByWzRdOyB9CmZ1bmN0aW9uIGRyYXdFcGcoKSB7CiAgY29uc3QgRiA9IFtbJ2JhZCcsICfYqNmE2Kcg2K/ZhNmK2YQnXSwgWyduZXcnLCAn2KzYr9mK2K/YqSDYqNmE2Kcg2K/ZhNmK2YQnXSwgWydsb3cnLCAn2KjYsdin2YXYrNmH2Kcg2YLZhNmK2YTYqSAo2KPZgtmEINmF2YYgMjQg2LPYp9i52KkpJ10sIFsnd2ViJywgJ9in2K7Yqtix2KrZh9inINmF2YYg2YfZiNmGJ10sIFsnYWxsJywgJ9in2YTZg9mEJ11dOwogICQoJ2VwZy1mJykuaW5uZXJIVE1MID0gRi5tYXAoKFtrLCBsXSkgPT4gYDxidXR0b24gY2xhc3M9ImNoaXAke2VwZ0YgPT09IGsgPyAnIG9uJyA6ICcnfSIgZGF0YS1mPSIke2t9Ij4ke2x9PC9idXR0b24+YCkuam9pbignJyk7CiAgJCgnZXBnLWYnKS5xdWVyeVNlbGVjdG9yQWxsKCdbZGF0YS1mXScpLmZvckVhY2goKGIpID0+IGIub25jbGljayA9ICgpID0+IHsgZXBnRiA9IGIuZGF0YXNldC5mOyBkcmF3RXBnKCk7IH0pOwogIGlmICghZXBnRGF0YSkgeyAkKCdlcGctY2gnKS5pbm5lckhUTUwgPSAnPHRyPjx0ZCBjb2xzcGFuPSI0IiBjbGFzcz0iZW1wdHkiPtmF2Kcg2YHZiiDYqNmK2KfZhtin2Kog2YTZh9in2Yog2KfZhNmAIHBsYXlsaXN0PC90ZD48L3RyPic7IHJldHVybjsgfQogIGNvbnN0IHEgPSAkKCdlcGctcScpLnZhbHVlLnRyaW0oKS50b0xvd2VyQ2FzZSgpLCBnID0gJCgnZXBnLWcnKS52YWx1ZSwgd2VlayA9IERhdGUubm93KCkgLyAxMDAwIC0gNyAqIDg2NDAwOwogIGxldCByb3dzID0gZXBnRGF0YS5yb3dzLmZpbHRlcigocikgPT4gZXBnRiA9PT0gJ2FsbCcgfHwgKGVwZ0YgPT09ICdsb3cnID8gcls0XSA9PT0gJ29rJyAmJiByWzhdICE9IG51bGwgJiYgcls4XSA8IDI0CiAgICA6IGVwZ0YgPT09ICd3ZWInID8gclsxMl0gPT09ICd3ZWInIHx8IGVwZ1BlbmRpbmdbZXBnUGwgKyAnOicgKyByWzBdXSA6IHJbNF0gIT09ICdvaycgJiYgKGVwZ0YgPT09ICdiYWQnIHx8IHJbOV0gPj0gd2VlaykpKTsKICBpZiAoZykgcm93cyA9IHJvd3MuZmlsdGVyKChyKSA9PiByWzJdID09PSBnKTsKICBpZiAocSkgcm93cyA9IHJvd3MuZmlsdGVyKChyKSA9PiAoclsxXSArICcgJyArIHJbMl0gKyAnICcgKyByWzNdICsgJyAnICsgcls1XSkudG9Mb3dlckNhc2UoKS5pbmNsdWRlcyhxKSk7CiAgcm93cy5zb3J0KChhLCBiKSA9PiAoYls5XSA+PSB3ZWVrKSAtIChhWzldID49IHdlZWspIHx8IGFbMl0ubG9jYWxlQ29tcGFyZShiWzJdKSk7CiAgY29uc3Qgc2hvd24gPSByb3dzLnNsaWNlKDAsIDQwMCk7CiAgJCgnZXBnLWNoJykuaW5uZXJIVE1MID0gc2hvd24ubGVuZ3RoID8gc2hvd24ubWFwKChyKSA9PiB7CiAgICBjb25zdCBwZW5kID0gZXBnUGVuZGluZ1tlcGdQbCArICc6JyArIHJbMF1dOwogICAgcmV0dXJuIGA8dHIgZGF0YS1zaWQ9IiR7clswXX0iPjx0ZD48Yj4ke2VzYyhyWzFdKX08L2I+JHtyWzldID49IHdlZWsgJiYgcls0XSAhPT0gJ29rJyA/ICcgPHNwYW4gY2xhc3M9InN0IHMtc29vbiI+2KzYr9mK2K/YqTwvc3Bhbj4nIDogJyd9PHNtYWxsIGNsYXNzPSJtdXRlZCIgZGF0YS1tPiR7ZXNjKHJbMl0pfTwvc21hbGw+PC90ZD48dGQgY2xhc3M9Im11dGVkIGhpZGUtbSI+JHtlc2MoclsyXSl9PC90ZD4KICAgIDx0ZD4ke3BlbmQgPyAnPHNwYW4gY2xhc3M9InN0IHMtd2FpdCI+4o+zINio2YrYqti32KjZkdmCPC9zcGFuPicgOiBgPHNwYW4gY2xhc3M9InN0ICR7Q0hfU1Rbcls0XV1bMV19Ij4ke0NIX1NUW3JbNF1dWzBdfTwvc3Bhbj5gfSR7clszXSA/ICc8YnI+PHNtYWxsIGNsYXNzPSJtdXRlZCBjb2RlIj4nICsgZXNjKHJbM10pICsgJzwvc21hbGw+JyA6ICcnfSR7clsxMl0gPT09ICd3ZWInID8gJyA8c3BhbiBjbGFzcz0icGlsbCI+2YXZhiDZh9mI2YY8L3NwYW4+JyA6ICcnfSR7cls0XSA9PT0gJ29rJyAmJiByWzhdICE9IG51bGwgJiYgcls4XSA8IDI0ID8gJzxicj48c21hbGwgY2xhc3M9InMtc29vbiI+2KjYp9mC2YogJyArIGhycyhyWzhdKSArICc8L3NtYWxsPicgOiAnJ308YnI+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIGVjaGciIHR5cGU9ImJ1dHRvbiI+4pyP77iPINi62YrZkdixINin2YTYr9mE2YrZhDwvYnV0dG9uPjwvdGQ+CiAgICA8dGQ+JHtyWzVdID8gc3BhbihyWzEzXSwgclsxNF0pICsgJyA8Yj4nICsgZXNjKHJbNV0pICsgJzwvYj4nIDogJzxzcGFuIGNsYXNzPSJtdXRlZCI+4oCUPC9zcGFuPid9JHtyWzZdID8gJzxicj48c21hbGwgY2xhc3M9Im11dGVkIj4nICsgKHJbMTVdID8gaG0oclsxNV0pICsgJyAnIDogJ9io2LnYr9mH2Kc6ICcpICsgZXNjKHJbNl0pICsgJzwvc21hbGw+JyA6ICcnfSR7cls3XSA/ICc8YnI+PHNtYWxsIGNsYXNzPSJtdXRlZCI+JyArIGVzYyhyWzddLnNsaWNlKDAsIDE0MCkpICsgKHJbN10ubGVuZ3RoID4gMTQwID8gJ+KApicgOiAnJykgKyAnPC9zbWFsbD4nIDogJyd9PC90ZD48L3RyPmA7CiAgfSkuam9pbignJykgOiAnPHRyPjx0ZCBjb2xzcGFuPSI0IiBjbGFzcz0iZW1wdHkiPtmI2YTYpyDZgtmG2KfYqSDwn5GMPC90ZD48L3RyPic7CiAgJCgnZXBnLWNoJykucXVlcnlTZWxlY3RvckFsbCgndHJbZGF0YS1zaWRdJykuZm9yRWFjaCgodHIpID0+IHRyLm9uY2xpY2sgPSAoKSA9PiBvcGVuQ2hhbigrdHIuZGF0YXNldC5zaWQpKTsKICAkKCdlcGctbW9yZScpLnRleHRDb250ZW50ID0gcm93cy5sZW5ndGggPiBzaG93bi5sZW5ndGggPyBg2KjZitio2YrZkdmGINij2YjZhCAke3Nob3duLmxlbmd0aH0g2YXZhiAke3Jvd3MubGVuZ3RofSDigJQg2KfYs9iq2LnZhdmEINin2YTYqNit2Ksg2KPZiCDYp9mE2YXYrNmF2YjYudipYCA6IGAke3Jvd3MubGVuZ3RofSDZgtmG2KfYqWA7Cn0KJCgnZXBnLXEnKS5vbmlucHV0ID0gKCkgPT4gZHJhd0VwZygpOwokKCdlcGctZycpLm9uY2hhbmdlID0gKCkgPT4gZHJhd0VwZygpOwokKCdlcGctY2hlY2snKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ2VwZy1jaGVjaycsIHt9KTsKICBpZiAoIXIub2spIHJldHVybiB0b2FzdCgn2YXYpyDYstio2Lcg4oCUINis2LHZkdioINmD2YXYp9mGINmF2LHYqScpOwogIGVwZ0NoZWNraW5nID0gRGF0ZS5ub3coKTsgdG9hc3QoJ9i32YTYqNiqINmB2K3YtSDYrNiv2YrYryDigJQg2KfZhNmG2KrZitis2Kkg2K7ZhNin2YQg2K/ZgtmK2YLYqSDYo9mIINir2YbYqtmK2YYnKTsKICAkKCdlcGctdCcpLnRleHRDb250ZW50ICs9ICcgwrcg2KfZhNmB2K3YtSDYp9mE2KzYr9mK2K8g2LTYutmR2KfZhOKApic7Cn07Ci8vIHRoZSBidWlsZHMgYmVoaW5kIHRoZSBndWlkZXMsIHN0YXJ0ZWQgYW5kIGZvbGxvd2VkIGZyb20gaGVyZSAob3duZXIsIDggRGVjIDIwMjY6ICJub3QgdGhyb3VnaCBHaXRIdWIsIGFuZCBtb3JlCi8vIGluZm9ybWF0aW9uIik6IEdpdEh1YidzIHB1YmxpYyBsaXN0IG9mIHJ1bnMsIHJlYWQgc3RyYWlnaHQgZnJvbSB0aGUgcGFnZQpjb25zdCBSVU5TID0gW1sndXBkYXRlX2FsbF9lcGcueW1sJywgJ9io2YbYp9ihINmD2YQg2KfZhNij2K/ZhNipJ10sIFsndXBkYXRlX2FyZ29uX2VwZy55bWwnLCAn2KrYrdiv2YrYqyDYp9mE2YLZhtmI2KfYqiddLCBbJ2VwZ19tb25pdG9yLnltbCcsICfZgdit2LUg2KfZhNij2K/ZhNipJ10sIFsnZXBnX2FwcGx5LnltbCcsICfYqti62YrZitixINiv2YTZitmEINmC2YbYp9ipJ11dOwpsZXQgcnVuQXNrZWQgPSB7fTsKbGV0IHJ1bnNBdCA9IDA7CmFzeW5jIGZ1bmN0aW9uIGxvYWRSdW5zKGZvcmNlKSB7CiAgaWYgKCFmb3JjZSAmJiBEYXRlLm5vdygpIC0gcnVuc0F0IDwgNjAwMDApIHJldHVybjsKICBydW5zQXQgPSBEYXRlLm5vdygpOwogIC8vIG9uZSByZXF1ZXN0IGZvciBhbGwgZm91ciAoR2l0SHViIGFuc3dlcnMgYSBwYWdlIDYwIHRpbWVzIGFuIGhvdXIgd2l0aG91dCBhIGxvZ2luKQogIGxldCBhbGwgPSBbXTsKICB0cnkgeyBhbGwgPSAoYXdhaXQgKGF3YWl0IGZldGNoKCdodHRwczovL2FwaS5naXRodWIuY29tL3JlcG9zL1NhdWRpMjM3MjMvVW5pZmllZC1NRU5BLUVQRy9hY3Rpb25zL3J1bnM/cGVyX3BhZ2U9NjAnLCB7IGNhY2hlOiAnbm8tc3RvcmUnIH0pKS5qc29uKCkpLndvcmtmbG93X3J1bnMgfHwgW107IH0gY2F0Y2ggKGUpIHsgfQogIGlmICghYWxsLmxlbmd0aCAmJiAkKCdlcGctcnVucycpLmNoaWxkcmVuLmxlbmd0aCkgcmV0dXJuOwogIGNvbnN0IHJvd3MgPSBSVU5TLm1hcCgoW3dmLCBuYW1lXSkgPT4gW3dmLCBuYW1lLCBhbGwuZmluZCgocikgPT4gKHIucGF0aCB8fCAnJykuZW5kc1dpdGgoJy8nICsgd2YpKV0pOwogICQoJ2VwZy1ydW5zJykuaW5uZXJIVE1MID0gcm93cy5tYXAoKFt3ZiwgbmFtZSwgcl0pID0+IHsKICAgIGNvbnN0IGFza2VkID0gcnVuQXNrZWRbd2ZdICYmICghciB8fCBEYXRlLnBhcnNlKHIuY3JlYXRlZF9hdCkgPCBydW5Bc2tlZFt3Zl0gLSA2MDAwMCk7CiAgICBsZXQgc3QgPSAnPHNwYW4gY2xhc3M9Im11dGVkIj7igJQ8L3NwYW4+JywgdG9vayA9ICcnOwogICAgaWYgKGFza2VkKSBzdCA9ICc8c3BhbiBjbGFzcz0ic3Qgcy13YWl0Ij7ij7Mg2LfZhNio2KrZhyDigJQg2KjZitio2YTZkdi0INiu2YTYp9mEIDMwINir2KfZhtmK2Kk8L3NwYW4+JzsKICAgIGVsc2UgaWYgKHIpIHsKICAgICAgY29uc3QgdDAgPSBEYXRlLnBhcnNlKHIucnVuX3N0YXJ0ZWRfYXQgfHwgci5jcmVhdGVkX2F0KSwgdDEgPSByLnN0YXR1cyA9PT0gJ2NvbXBsZXRlZCcgPyBEYXRlLnBhcnNlKHIudXBkYXRlZF9hdCkgOiBEYXRlLm5vdygpOwogICAgICB0b29rID0gTWF0aC5tYXgoMSwgTWF0aC5yb3VuZCgodDEgLSB0MCkgLyA2MDAwMCkpICsgJyDYr9mC2YrZgtipJzsKICAgICAgc3QgPSByLnN0YXR1cyAhPT0gJ2NvbXBsZXRlZCcgPyBgPHNwYW4gY2xhc3M9InN0IHMtd2FpdCI+4o+zINi02LrZkdin2YQg2YfYs9mHPC9zcGFuPmAKICAgICAgICA6IHIuY29uY2x1c2lvbiA9PT0gJ3N1Y2Nlc3MnID8gJzxzcGFuIGNsYXNzPSJzdCBzLW9uIj7inJMg2K7ZhNi1INiq2YXYp9mFPC9zcGFuPicKICAgICAgICA6IHIuY29uY2x1c2lvbiA9PT0gJ2NhbmNlbGxlZCcgPyAnPHNwYW4gY2xhc3M9InN0IHMtb2ZmIj7Yo9mP2YTYutmKPC9zcGFuPicgOiAnPHNwYW4gY2xhc3M9InN0IHMtZXhwIj7inJcg2YXYpyDYstio2Lc8L3NwYW4+JzsKICAgIH0KICAgIHJldHVybiBgPHRyPjx0ZD48Yj4ke25hbWV9PC9iPjwvdGQ+PHRkPiR7c3R9PC90ZD48dGQgY2xhc3M9ImhpZGUtbSBtdXRlZCI+JHtyID8gJ9mC2KjZhCAnICsgYWdvKERhdGUucGFyc2Uoci5ydW5fc3RhcnRlZF9hdCB8fCByLmNyZWF0ZWRfYXQpKSA6ICfigJQnfTwvdGQ+PHRkIGNsYXNzPSJoaWRlLW0gbXV0ZWQiPiR7dG9va308L3RkPjwvdHI+YDsKICB9KS5qb2luKCcnKTsKfQpkb2N1bWVudC5xdWVyeVNlbGVjdG9yQWxsKCdbZGF0YS1ydW5dJykuZm9yRWFjaCgoYikgPT4gYi5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGNvbnN0IHdoYXQgPSBiLmRhdGFzZXQucnVuLCB3ZiA9IHdoYXQgPT09ICdhbGwnID8gJ3VwZGF0ZV9hbGxfZXBnLnltbCcgOiAndXBkYXRlX2FyZ29uX2VwZy55bWwnOwogIGlmICghY29uZmlybSh3aGF0ID09PSAnYWxsJyA/ICfYo9io2YbZiiDZg9mEINin2YTYo9iv2YTYqSDZhdmGINis2K/Zitiv2J8gKDEw4oCTMjAg2K/ZgtmK2YLYqSknIDogJ9ij2K3Yr9mR2Ksg2KPYr9mE2Kkg2KfZhNmC2YbZiNin2Kog2KjZg9mEINin2YTZgCBwbGF5bGlzdHPYnyAoNeKAkzEwINiv2YLYp9im2YIpJykpIHJldHVybjsKICBjb25zdCByID0gYXdhaXQgYXBpKCdlcGctcnVuJywgeyB3aGF0IH0pOwogIGlmICghci5vaykgcmV0dXJuIHRvYXN0KCfZhdinINiy2KjYtyDigJQg2KzYsdmR2Kgg2YPZhdin2YYg2YXYsdipJyk7CiAgcnVuQXNrZWRbd2ZdID0gRGF0ZS5ub3coKTsgdG9hc3QoJ9iq2YXYp9mFIOKAlCDYqNmK2KjZhNmR2LQg2K7ZhNin2YQgMzAg2KvYp9mG2YrYqdiMINmI2KjYqti02YjZgSDYrdin2YTYqtmHINmH2YjZhicpOyBsb2FkUnVucyh0cnVlKTsKfSk7CnNldEludGVydmFsKCgpID0+IHsgaWYgKCEkKCd2LWVwZycpLmNsYXNzTGlzdC5jb250YWlucygnaGlkZScpICYmICFkb2N1bWVudC5oaWRkZW4pIGxvYWRSdW5zKHRydWUpOyB9LCA5MDAwMCk7Ci8vIGEgY2hlY2sgYXNrZWQgZm9yLCBvciBhIGNob2ljZSBiZWluZyB3cml0dGVuOiBsb29rIGFnYWluIGV2ZXJ5IDMwIHNlY29uZHMgd2hpbGUgdGhlIEVQRyBwYWdlIGlzIG9wZW4Kc2V0SW50ZXJ2YWwoKCkgPT4geyBpZiAoISQoJ3YtZXBnJykuY2xhc3NMaXN0LmNvbnRhaW5zKCdoaWRlJykgJiYgKGVwZ0NoZWNraW5nIHx8IE9iamVjdC5rZXlzKGVwZ1BlbmRpbmcpLmxlbmd0aCkpIGxvYWRFcGcoKTsgfSwgMzAwMDApOwovLyAtLS0tLS0tLS0tIG9uZSBjaGFubmVsOiB0aGUgd2hvbGUgcHJvZ3JhbW1lLCB3aGVyZSBpdHMgZ3VpZGUgY29tZXMgZnJvbSwgYW5kIGNoYW5naW5nIGl0IC0tLS0tLS0tLS0KbGV0IGVjaGFuID0gbnVsbCwgZXBpY2sgPSBudWxsOwpmdW5jdGlvbiBjb3VudHJ5KHIpIHsKICAvLyB0aGUgY2hhbm5lbCdzIGNvdW50cnksIGZyb20gaXRzIGd1aWRlIGlkICgiLmFlIiwgIlBsYXlsaXN0LkFFMeKApiIpIG9yIGl0cyBncm91cCAoIkFSfCIsICLwn4em8J+HqiIpCiAgY29uc3QgaWQgPSByWzNdIHx8ICcnOwogIGxldCBtID0gaWQubWF0Y2goL1wuKFthLXpdezJ9KSQvaSkgfHwgaWQubWF0Y2goL1BsYXlsaXN0XC4oW0EtWl17Mn0pXGQvKSB8fCBpZC5tYXRjaCgvXlthLXpdOihbQS1aXXsyfSlcZC8pOwogIGlmIChtKSByZXR1cm4gbVsxXS50b0xvd2VyQ2FzZSgpOwogIGNvbnN0IGZsID0gWy4uLihyWzJdIHx8ICcnKV0uZmlsdGVyKChjKSA9PiBjLmNvZGVQb2ludEF0KDApID49IDB4MUYxRTYgJiYgYy5jb2RlUG9pbnRBdCgwKSA8PSAweDFGMUZGKS5tYXAoKGMpID0+IFN0cmluZy5mcm9tQ2hhckNvZGUoYy5jb2RlUG9pbnRBdCgwKSAtIDB4MUYxRTYgKyA5NykpLmpvaW4oJycpOwogIGlmIChmbC5sZW5ndGggPj0gMikgcmV0dXJuIGZsLnNsaWNlKDAsIDIpOwogIG0gPSAoclsyXSB8fCAnJykubWF0Y2goL15ccyooW0EtWl17Mn0pXHMqW3w6XS8pOyByZXR1cm4gbSA/IG1bMV0udG9Mb3dlckNhc2UoKSA6ICcnOwp9CmNvbnN0IGNsZWFuTmFtZSA9IChuKSA9PiBuLnJlcGxhY2UoL15bXkEtWmEtetiALdu/MC05XSsvLCAnJykucmVwbGFjZSgvXlxzKltBLVpdezIsNH1ccypbfDpdXHMqLywgJycpLnJlcGxhY2UoL1xiKFVIRHxGSER8SER8U0R8SEVWQ3w0S3w4S3xSQVd8SDI2NSlcYi9naSwgJycpLnJlcGxhY2UoL1vhtKwt4bWb4oGwLeKBuV0rL2csICcnKS50cmltKCk7CmFzeW5jIGZ1bmN0aW9uIG9wZW5DaGFuKHNpZCkgewogIGNvbnN0IHIgPSBlcGdEYXRhICYmIGVwZ0RhdGEucm93cy5maW5kKCh4KSA9PiB4WzBdID09PSBzaWQpOyBpZiAoIXIpIHJldHVybjsKICBlY2hhbiA9IHI7IGVwaWNrID0gbnVsbDsKICBjb25zdCBraW5kcyA9IChlcGdJZHMgJiYgZXBnSWRzLm5hbWVzKSB8fCB7fSwgcGVuZCA9IGVwZ1BlbmRpbmdbZXBnUGwgKyAnOicgKyBzaWRdOwogICQoJ2V0JykudGV4dENvbnRlbnQgPSByWzFdOyAkKCdlc3ViJykuaW5uZXJIVE1MID0gYCR7ZXNjKHJbMl0pfSDCtyAke2VzYyhlcGdQbCl9IMK3IDxzcGFuIGNsYXNzPSJjb2RlIj4ke3JbMF19PC9zcGFuPmA7CiAgJCgnZWJvZHknKS5pbm5lckhUTUwgPSBgCiAgICA8ZGl2IGNsYXNzPSJzZWMiPjxoMz7wn5O6INmH2LPZhzwvaDM+JHtyWzVdID8gYDxkaXYgY2xhc3M9InByb2ciPiR7c3BhbihyWzEzXSwgclsxNF0pfTxiPiR7ZXNjKHJbNV0pfTwvYj4ke3JbN10gPyAnPHA+JyArIGVzYyhyWzddKSArICc8L3A+JyA6ICc8cCBjbGFzcz0ibXV0ZWQiPtmF2Kcg2YHZiiDZiNi12YEg2YTZh9in2K8g2KfZhNio2LHZhtin2YXYrDwvcD4nfTwvZGl2PmAgOiAnPHAgY2xhc3M9Im11dGVkIj7ZhdinINmB2Yog2KjYsdmG2KfZhdisINmH2LPZhzwvcD4nfQogICAgICAke3JbNl0gPyBgPGgzIHN0eWxlPSJtYXJnaW4tdG9wOjE0cHgiPuKPrSDYqNi52K/Zh9inPC9oMz48ZGl2IGNsYXNzPSJwcm9nIj4ke3NwYW4oclsxNV0sIHJbMTZdKX08Yj4ke2VzYyhyWzZdKX08L2I+JHtyWzE3XSA/ICc8cD4nICsgZXNjKHJbMTddKSArICc8L3A+JyA6ICcnfTwvZGl2PmAgOiAnJ308L2Rpdj4KICAgIDxkaXYgY2xhc3M9InNlYyI+PGgzPvCflI4g2YXZhiDZiNmK2YYg2KzYp9mKINiv2YTZitmE2YfYpzwvaDM+PGRpdiBjbGFzcz0ia3YiPgogICAgICA8c3Bhbj7Yp9mE2K3Yp9mE2Kk8L3NwYW4+PHNwYW4+JHtwZW5kID8gJzxzcGFuIGNsYXNzPSJzdCBzLXdhaXQiPuKPsyDYqNmK2KrYt9io2ZHZgjogJyArIGVzYyhwZW5kLmVwZyA9PT0gJy0nID8gJ9io2K/ZiNmGINiv2YTZitmEJyA6IHBlbmQuZXBnIHx8ICfYsdis2YjYuSDZhNmE2KrZhNmC2KfYptmKJykgKyAnPC9zcGFuPicgOiBgPHNwYW4gY2xhc3M9InN0ICR7Q0hfU1Rbcls0XV1bMV19Ij4ke0NIX1NUW3JbNF1dWzBdfTwvc3Bhbj5gfTwvc3Bhbj4KICAgICAgPHNwYW4+2KfZhNiv2YTZitmEPC9zcGFuPjxzcGFuIGNsYXNzPSJjb2RlIiBzdHlsZT0id2hpdGUtc3BhY2U6bm9ybWFsO3dvcmQtYnJlYWs6YnJlYWstYWxsIj4ke2VzYyhyWzNdIHx8ICfigJQnKX08L3NwYW4+CiAgICAgIDxzcGFuPtin2YTZhdi12K/YsTwvc3Bhbj48c3Bhbj4ke2VzYygoZXBnU3VtICYmIGVwZ1N1bS5raW5kcy5maW5kKChrKSA9PiBrLmtpbmQgPT09IHJbMTBdKSB8fCB7fSkubmFtZSB8fCByWzEwXSB8fCAn4oCUJyl9PC9zcGFuPgogICAgICA8c3Bhbj7Zg9mK2YEg2KfZhtiu2KrYp9ixPC9zcGFuPjxzcGFuPiR7SE9XW3JbMTJdIHx8ICcnXX08L3NwYW4+CiAgICAgIDxzcGFuPtii2K7YsSDYqtit2K/ZitirINmE2YTZhdi12K/YsTwvc3Bhbj48c3Bhbj4ke3JbMTFdID8gJ9mC2KjZhCAnICsgYWdvKHJbMTFdICogMTAwMCkgOiAn4oCUJ308L3NwYW4+CiAgICAgIDxzcGFuPtmE2YjZitmGINmI2KfYtdmEPC9zcGFuPjxzcGFuPiR7aHJzKHJbOF0pfTwvc3Bhbj48L2Rpdj48L2Rpdj4KICAgIDxkaXYgY2xhc3M9InNlYyI+PGgzPuKcj++4jyDYutmK2ZHYsSDYp9mE2K/ZhNmK2YQ8L2gzPgogICAgICA8cCBjbGFzcz0ibXV0ZWQiIHN0eWxlPSJmb250LXNpemU6MTIuNXB4O21hcmdpbjo0cHggMCAwIj7Yp9io2K3YqyDYqNin2LPZhSDYp9mE2YLZhtin2KkgKNil2YbYrNmE2YrYstmKKS4g2YbZgdizINin2YTYr9mI2YTYqSDYqNiq2LfZhNi5INij2YjZhC4g2KjZitiq2LPYrNmR2YQg2LnZhNmJIEdpdEh1YiDZhNit2KfZhNmH2Iwg2YjYqNi52K8g2KjZhtin2KEg2KfZhNiv2YTZitmEICjYr9mC2KfYptmCKSDYqNmK2YjYtdmEINmE2YTYqti32KjZitmCLjwvcD4KICAgICAgPGRpdiBjbGFzcz0iZ3JpZDIiPjxkaXY+PGxhYmVsPtio2K3YqzwvbGFiZWw+PGlucHV0IGlkPSJlcSIgdmFsdWU9IiR7ZXNjKGNsZWFuTmFtZShyWzFdKSl9Ij48L2Rpdj48ZGl2PjxsYWJlbD7Yp9mE2K/ZiNmE2KkgKNit2LHZgdmK2YbYjCDZgdin2LbZiiA9INin2YTZg9mEKTwvbGFiZWw+PGlucHV0IGlkPSJlYyIgdmFsdWU9IiR7ZXNjKGNvdW50cnkocikpfSIgbWF4bGVuZ3RoPSIyIiBzdHlsZT0idGV4dC10cmFuc2Zvcm06bG93ZXJjYXNlIj48L2Rpdj48L2Rpdj4KICAgICAgPGRpdiBjbGFzcz0icGljayIgaWQ9ImVsaXN0Ij48ZGl2IGNsYXNzPSJlbXB0eSI+4oCmPC9kaXY+PC9kaXY+CiAgICAgIDxkaXYgY2xhc3M9Im1zZyIgaWQ9ImVtc2ciPjwvZGl2PgogICAgICA8ZGl2IHN0eWxlPSJkaXNwbGF5OmZsZXg7Z2FwOjhweDtmbGV4LXdyYXA6d3JhcDttYXJnaW4tdG9wOjZweCI+PGJ1dHRvbiBjbGFzcz0iYnRuIHNtIiBpZD0iZXNhdmUiIGRpc2FibGVkPtin2K3Zgdi4INin2YTYr9mE2YrZhCDYp9mE2YXYrtiq2KfYsTwvYnV0dG9uPgogICAgICAgIDxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgaWQ9ImVub25lIj7YqNiv2YjZhiDYr9mE2YrZhDwvYnV0dG9uPiR7clsxMl0gPT09ICd3ZWInID8gJzxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgaWQ9ImVhdXRvIj7Ysdis2ZHYudmHINiq2YTZgtin2KbZijwvYnV0dG9uPicgOiAnJ308L2Rpdj48L2Rpdj5gOwogICQoJ2VzY3JpbScpLmNsYXNzTGlzdC5hZGQoJ29wZW4nKTsgJCgnZWRyYXdlcicpLmNsYXNzTGlzdC5hZGQoJ29wZW4nKTsKICAkKCdlcScpLm9uaW5wdXQgPSAkKCdlYycpLm9uaW5wdXQgPSBkcmF3UGljazsKICAkKCdlc2F2ZScpLm9uY2xpY2sgPSAoKSA9PiBlcGljayAmJiBzZW5kQ2hvaWNlKGVwaWNrKTsKICAkKCdlbm9uZScpLm9uY2xpY2sgPSAoKSA9PiBzZW5kQ2hvaWNlKCctJyk7CiAgaWYgKCQoJ2VhdXRvJykpICQoJ2VhdXRvJykub25jbGljayA9ICgpID0+IHNlbmRDaG9pY2UoJycpOwogIGlmICghZXBnSWRzKSB7IHRyeSB7IGVwZ0lkcyA9IGF3YWl0IChhd2FpdCBmZXRjaChFUEdfUkFXICsgJ2lkcy5qc29uP3Q9JyArIERhdGUubm93KCksIHsgY2FjaGU6ICduby1zdG9yZScgfSkpLmpzb24oKTsgfSBjYXRjaCAoZSkgeyBlcGdJZHMgPSB7IGlkczoge30sIG5hbWVzOiB7fSB9OyB9IH0KICBkcmF3UGljaygpOwp9CmZ1bmN0aW9uIGRyYXdQaWNrKCkgewogIGlmICghZXBnSWRzIHx8ICEkKCdlbGlzdCcpKSByZXR1cm47CiAgY29uc3QgdG9rcyA9ICQoJ2VxJykudmFsdWUudG9Mb3dlckNhc2UoKS5yZXBsYWNlKC9bXmEtejAtOdiALdu/IF0rL2csICcgJykuc3BsaXQoL1xzKy8pLmZpbHRlcigodCkgPT4gdC5sZW5ndGggPiAxKTsKICBjb25zdCBjYyA9ICQoJ2VjJykudmFsdWUudHJpbSgpLnRvTG93ZXJDYXNlKCksIG5hbWVzID0gZXBnSWRzLm5hbWVzIHx8IHt9LCBvdXQgPSBbXTsKICBPYmplY3QuZW50cmllcyhlcGdJZHMuaWRzIHx8IHt9KS5mb3JFYWNoKChbaywgbGlzdF0pID0+IGxpc3QuZm9yRWFjaCgoW2lkLCBoXSkgPT4gewogICAgY29uc3QgbG93ID0gaWQudG9Mb3dlckNhc2UoKS5yZXBsYWNlKC9bXmEtejAtOV0rL2csICcgJyk7CiAgICBpZiAodG9rcy5sZW5ndGggJiYgIXRva3MuZXZlcnkoKHQpID0+IGxvdy5pbmNsdWRlcyh0KSkpIHJldHVybjsKICAgIGNvbnN0IHNhbWUgPSBjYyAmJiAobG93LmVuZHNXaXRoKCcgJyArIGNjKSB8fCBuZXcgUmVnRXhwKCdcXGInICsgY2MgKyAnXFxkJykudGVzdChsb3cpIHx8IG5ldyBSZWdFeHAoJ14nICsgY2MgKyAnXFxkJykudGVzdChsb3cuc3BsaXQoJyAnKS5wb3AoKSB8fCAnJykpOwogICAgb3V0LnB1c2goeyB2OiAoayA9PT0gJ3UnID8gJycgOiBrICsgJzonKSArIGlkLCBpZCwgaywgaCwgc2FtZSB9KTsKICB9KSk7CiAgb3V0LnNvcnQoKGEsIGIpID0+IChiLnNhbWUgLSBhLnNhbWUpIHx8ICgndW9yYWwnLmluZGV4T2YoYS5rKSAtICd1b3JhbCcuaW5kZXhPZihiLmspKSB8fCBiLmggLSBhLmgpOwogIGNvbnN0IHRvcCA9IG91dC5zbGljZSgwLCA4MCk7CiAgJCgnZWxpc3QnKS5pbm5lckhUTUwgPSB0b3AubGVuZ3RoID8gdG9wLm1hcCgobykgPT4gYDxidXR0b24gZGF0YS12PSIke2VzYyhvLnYpfSIgY2xhc3M9IiR7ZXBpY2sgPT09IG8udiA/ICdvbicgOiAnJ30iPjxzcGFuIGNsYXNzPSJjb2RlIj4ke2VzYyhvLmlkKX08L3NwYW4+PHNtYWxsIGNsYXNzPSJtdXRlZCIgc3R5bGU9IndoaXRlLXNwYWNlOm5vd3JhcCI+JHtlc2MobmFtZXNbby5rXSB8fCBvLmspfSDCtyAke2hycyhvLmgpfSR7by5zYW1lID8gJyDCtyDinJMg2YbZgdizINin2YTYr9mI2YTYqScgOiAnJ308L3NtYWxsPjwvYnV0dG9uPmApLmpvaW4oJycpCiAgICA6ICc8ZGl2IGNsYXNzPSJlbXB0eSI+2YXYpyDZhNmC2YrYqiDigJQg2KzYsdmR2Kgg2YPZhNmF2Kkg2KvYp9mG2YrYqSDYo9mIINmB2LbZkdmKINin2YTYr9mI2YTYqTwvZGl2Pic7CiAgJCgnZWxpc3QnKS5xdWVyeVNlbGVjdG9yQWxsKCdbZGF0YS12XScpLmZvckVhY2goKGIpID0+IGIub25jbGljayA9ICgpID0+IHsgZXBpY2sgPSBiLmRhdGFzZXQudjsgJCgnZXNhdmUnKS5kaXNhYmxlZCA9IGZhbHNlOyAkKCdlbXNnJykuY2xhc3NOYW1lID0gJ21zZyBvayc7ICQoJ2Vtc2cnKS50ZXh0Q29udGVudCA9ICfYp9iu2KrYsdiqOiAnICsgZXBpY2s7IGRyYXdQaWNrKCk7IH0pOwp9CmFzeW5jIGZ1bmN0aW9uIHNlbmRDaG9pY2UodikgewogIGlmICghZWNoYW4pIHJldHVybjsKICBjb25zdCByID0gYXdhaXQgYXBpKCdlcGctZWRpdCcsIHsgcGw6IGVwZ1BsLCBzaWQ6IGVjaGFuWzBdLCBlcGc6IHYsIG5hbWU6IGVjaGFuWzFdIH0pOwogIGlmICghci5vaykgeyAkKCdlbXNnJykuY2xhc3NOYW1lID0gJ21zZyBiYWQnOyAkKCdlbXNnJykudGV4dENvbnRlbnQgPSByLmVycm9yIHx8ICfZhdinINiy2KjYtyc7IHJldHVybjsgfQogIGVwZ1BlbmRpbmdbZXBnUGwgKyAnOicgKyBlY2hhblswXV0gPSB7IGlkOiByLmlkLCBlcGc6IHYsIHQ6IERhdGUubm93KCkgfTsKICB0b2FzdCh2ID09PSAnLScgPyAn2KrZhdin2YU6INio2K/ZiNmGINiv2YTZitmEIOKAlCDYqNmK2KrYt9io2ZHZgiDYrtmE2KfZhCDYr9mC2KfYptmCJyA6IHYgPyAn2KrZhdin2YUg4oCUINio2YrYqti32KjZkdmCINi52YTZiSBHaXRIdWIg2YjYqNmK2YjYtdmEINmE2YTYqti32KjZitmCINiu2YTYp9mEINiv2YLYp9im2YInIDogJ9ix2KzYuSDYqtmE2YLYp9im2Yog4oCUINio2YrYqti32KjZkdmCINiu2YTYp9mEINiv2YLYp9im2YInKTsKICBjbG9zZUVDaGFuKCk7IGRyYXdFcGcoKTsKfQpmdW5jdGlvbiBjbG9zZUVDaGFuKCkgeyAkKCdlc2NyaW0nKS5jbGFzc0xpc3QucmVtb3ZlKCdvcGVuJyk7ICQoJ2VkcmF3ZXInKS5jbGFzc0xpc3QucmVtb3ZlKCdvcGVuJyk7IGVjaGFuID0gbnVsbDsgfQokKCdleDInKS5vbmNsaWNrID0gJCgnZXNjcmltJykub25jbGljayA9IGNsb3NlRUNoYW47Ci8vIHRoZSBBbmRyb2lkIGFkbWluIGFwcCAob3duZXIsIDggRGVjIDIwMjY6ICJjb21wYXRpYmxlIHdpdGggdGhlIHBob25lLCB3aXRob3V0IGFueSBpc3N1ZSIpOiBpdHMgQmFjayBrZXkgY2xvc2VzIHdoYXQgaXMKLy8gb3BlbiBmaXJzdCwgdGhlbiBnb2VzIGJhY2sgdG8gdGhlIGRhc2hib2FyZCwgYW5kIG9ubHkgdGhlbiBsZWF2ZXM7IHB1bGwtdG8tcmVmcmVzaCBpcyBvZmYgd2hpbGUgYSBwYW5lbCBpcyBvcGVuCndpbmRvdy5zYXVkaUJhY2sgPSAoKSA9PiB7CiAgaWYgKCQoJ2VkcmF3ZXInKS5jbGFzc0xpc3QuY29udGFpbnMoJ29wZW4nKSkgeyBjbG9zZUVDaGFuKCk7IHJldHVybiB0cnVlOyB9CiAgaWYgKCQoJ2RyYXdlcicpLmNsYXNzTGlzdC5jb250YWlucygnb3BlbicpKSB7IGNsb3NlRHJhd2VyKCk7IHJldHVybiB0cnVlOyB9CiAgaWYgKGN1clZpZXcgIT09ICdkYXNoJyAmJiAhJCgnYXBwJykuY2xhc3NMaXN0LmNvbnRhaW5zKCdoaWRlJykpIHsgdmlldygnZGFzaCcpOyBzY3JvbGxUbygwLCAwKTsgcmV0dXJuIHRydWU7IH0KICByZXR1cm4gZmFsc2U7Cn07CmNvbnN0IHB1bGxPYnMgPSBuZXcgTXV0YXRpb25PYnNlcnZlcigoKSA9PiB7IHRyeSB7IHdpbmRvdy5TYXVkaUFwcCAmJiBTYXVkaUFwcC5zZXRQdWxsKCEkKCdlZHJhd2VyJykuY2xhc3NMaXN0LmNvbnRhaW5zKCdvcGVuJykgJiYgISQoJ2RyYXdlcicpLmNsYXNzTGlzdC5jb250YWlucygnb3BlbicpKTsgfSBjYXRjaCAoZSkgeyB9IH0pOwpbJ2RyYXdlcicsICdlZHJhd2VyJ10uZm9yRWFjaCgoaWQpID0+IHB1bGxPYnMub2JzZXJ2ZSgkKGlkKSwgeyBhdHRyaWJ1dGVzOiB0cnVlLCBhdHRyaWJ1dGVGaWx0ZXI6IFsnY2xhc3MnXSB9KSk7Ci8vIC0tLS0tLS0tLS0gcGF5bWVudCAtLS0tLS0tLS0tCmFzeW5jIGZ1bmN0aW9uIGxvYWRQYXkoKSB7CiAgY29uc3QgciA9IGF3YWl0IGFwaSgncGF5Jyk7CiAgJCgncGF5LXByaWNlJykudmFsdWUgPSByLnByaWNlIHx8ICcnOyAkKCdwYXktbGluaycpLnZhbHVlID0gci5saW5rIHx8ICcnOyAkKCdwYXktb24nKS5jbGFzc0xpc3QudG9nZ2xlKCdvbicsICEhci5vbik7CiAgJCgncGF5LXN0JykudGV4dENvbnRlbnQgPSAoci5vbiA/ICfYtNi62ZHYp9mEJyA6ICfZhdi32YHZiicpICsgKHIubGluayA/ICcgwrcgVmVubW8gQCcgKyByLmxpbmsucmVwbGFjZSgvXkAvLCAnJykgOiAnJyk7Cn0KJCgncGF5LW9uJykub25jbGljayA9ICgpID0+ICQoJ3BheS1vbicpLmNsYXNzTGlzdC50b2dnbGUoJ29uJyk7CiQoJ3BheS1zYXZlJykub25jbGljayA9IGFzeW5jICgpID0+IHsKICBjb25zdCByID0gYXdhaXQgYXBpKCdwYXknLCB7IHByaWNlOiAkKCdwYXktcHJpY2UnKS52YWx1ZS50cmltKCksIGxpbms6ICQoJ3BheS1saW5rJykudmFsdWUudHJpbSgpLCBvbjogJCgncGF5LW9uJykuY2xhc3NMaXN0LmNvbnRhaW5zKCdvbicpIH0pOwogICQoJ3BheS1tc2cnKS50ZXh0Q29udGVudCA9IHIub2sgPyAn2KfZhtit2YHYuCDinJMnIDogKHIuZXJyb3IgfHwgJ9iu2LfYoycpOyBsb2FkUGF5KCk7Cn07Ci8vIC0tLS0tLS0tLS0gcHJvbW8gY29kZXM6IG9uZSB1c2UsIG9uZSBkZXZpY2UgLS0tLS0tLS0tLQpjb25zdCBwY29kZSA9IChjKSA9PiBjLnJlcGxhY2UoLyguezR9KSguezR9KS8sICckMS0kMicpOwphc3luYyBmdW5jdGlvbiBsb2FkUHJvbW9zKCkgewogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ3Byb21vcycpOyBjb25zdCBsaXN0ID0gci5wcm9tb3MgfHwgW107CiAgY29uc3QgZnJlZSA9IGxpc3QuZmlsdGVyKChwKSA9PiAhcC51c2VkX2J5KS5sZW5ndGg7CiAgJCgncHJvbW8tbicpLnRleHRDb250ZW50ID0gYCR7ZnJlZX0g2KzYp9mH2LIgwrcgJHtsaXN0Lmxlbmd0aCAtIGZyZWV9INmF2LPYqti52YXZhGA7CiAgJCgncHRiJykuaW5uZXJIVE1MID0gbGlzdC5sZW5ndGggPyBsaXN0Lm1hcCgocCkgPT4gewogICAgY29uc3QgZCA9IHAudXNlZF9ieSA/IGRldnMuZmluZCgoeCkgPT4geC5jb2RlID09PSBwLnVzZWRfYnkpIDogbnVsbDsKICAgIGNvbnN0IHN0ID0gcC51c2VkX2J5ID8gYDxzcGFuIGNsYXNzPSJzdCBzLW9mZiI+2YXYs9iq2LnZhdmEIMK3ICR7ZXNjKGQ/Lm5hbWUgfHwgcHJldHR5KHAudXNlZF9ieSkpfSDCtyDZgtio2YQgJHthZ28ocC51c2VkX2F0KX08L3NwYW4+YCA6ICc8c3BhbiBjbGFzcz0ic3Qgcy1vbiI+2KzYp9mH2LI8L3NwYW4+JzsKICAgIHJldHVybiBgPHRyPjx0ZD48c3BhbiBjbGFzcz0iY29kZSI+JHtlc2MocGNvZGUocC5jb2RlKSl9PC9zcGFuPjwvdGQ+PHRkPiR7ZXNjKHAubm90ZSB8fCAnJyl9PC90ZD48dGQ+JHtzdH08L3RkPgogICAgICA8dGQgc3R5bGU9InRleHQtYWxpZ246bGVmdCI+JHtwLnVzZWRfYnkgPyAnJyA6IGA8YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGRhdGEtY3A9IiR7ZXNjKHBjb2RlKHAuY29kZSkpfSI+2YbYs9iuPC9idXR0b24+IGB9PGJ1dHRvbiBjbGFzcz0iYnRuIHJlZCBzbSIgZGF0YS1wZD0iJHtlc2MocC5jb2RlKX0iPtit2LDZgTwvYnV0dG9uPjwvdGQ+PC90cj5gOwogIH0pLmpvaW4oJycpIDogJzx0cj48dGQgY29sc3Bhbj0iNCIgY2xhc3M9ImVtcHR5Ij7ZhdinINmB2Yog2KPZg9mI2KfYryDigJQg2KPYtdiv2LEg2KPZiNmEINmD2YjYryDZhdmGINmB2YjZgjwvdGQ+PC90cj4nOwogICQoJ3B0YicpLnF1ZXJ5U2VsZWN0b3JBbGwoJ1tkYXRhLWNwXScpLmZvckVhY2goKGIpID0+IGIub25jbGljayA9ICgpID0+IHsgbmF2aWdhdG9yLmNsaXBib2FyZD8ud3JpdGVUZXh0KGIuZGF0YXNldC5jcCk7IHRvYXN0KCfYp9mG2KrYs9iuOiAnICsgYi5kYXRhc2V0LmNwKTsgfSk7CiAgJCgncHRiJykucXVlcnlTZWxlY3RvckFsbCgnW2RhdGEtcGRdJykuZm9yRWFjaCgoYikgPT4gYi5vbmNsaWNrID0gYXN5bmMgKCkgPT4geyBpZiAoIWNvbmZpcm0oJ9it2LDZgSDYp9mE2YPZiNiv2J8nKSkgcmV0dXJuOyBhd2FpdCBhcGkoJ3Byb21vX2RlbGV0ZScsIHsgY29kZTogYi5kYXRhc2V0LnBkIH0pOyBsb2FkUHJvbW9zKCk7IH0pOwp9CiQoJ3BnZW4nKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ3Byb21vJywgeyBuOiArJCgncGNvdW50JykudmFsdWUsIG5vdGU6ICQoJ3Bub3RlJykudmFsdWUudHJpbSgpIH0pOwogIGlmIChyLm9rKSB7ICQoJ3Bub3RlJykudmFsdWUgPSAnJzsgdG9hc3QoJ9iq2YUg2KXYtdiv2KfYsSAnICsgKHIuY29kZXMgfHwgW10pLmxlbmd0aCArICcg2YPZiNivJyk7IGxvYWRQcm9tb3MoKTsgfSBlbHNlIHRvYXN0KHIuZXJyb3IgfHwgJ9iu2LfYoycpOwp9Owpkb2N1bWVudC5xdWVyeVNlbGVjdG9yQWxsKCcubmF2W2RhdGEtdl0nKS5mb3JFYWNoKChuKSA9PiBuLm9uY2xpY2sgPSAoKSA9PiB2aWV3KG4uZGF0YXNldC52KSk7Cgphc3luYyBmdW5jdGlvbiBsb2FkKCkgewogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ2RldmljZXMnKTsKICBpZiAoci5vayA9PT0gZmFsc2UgJiYgci5lcnJvcikgeyBsb2NhdGlvbi5yZWxvYWQoKTsgcmV0dXJuOyB9CiAgZGV2cyA9IHIuZGV2aWNlcyB8fCBbXTsKICByZW5kZXJTdGF0cygpOyByZW5kZXJUYWJsZSgpOyByZW5kZXJBdHRuKCk7CiAgbG9hZEhlYWx0aCgpOwp9CmFzeW5jIGZ1bmN0aW9uIGxvYWRIZWFsdGgoKSB7CiAgY29uc3QgciA9IGF3YWl0IGFwaSgnaGVhbHRoJyk7CiAgY29uc3QgaCA9IHIuaGVhbHRoIHx8IFtdOwogICQoJ2hsLW4nKS50ZXh0Q29udGVudCA9IGgubGVuZ3RoID8gYCR7aC5sZW5ndGh9INiq2YLYsdmK2LFgIDogJyc7CiAgJCgnaGwnKS5pbm5lckhUTUwgPSBoLmxlbmd0aCA/IGgubWFwKCh4KSA9PiBgPHRyPjx0ZD48c3BhbiBjbGFzcz0ic3QgJHt4LmtpbmQgPT09ICdvZmYtYWlyJyA/ICdzLW9uJyA6IHgua2luZCA9PT0gJ2ZyZWV6ZScgPyAncy1zb29uJyA6ICdzLW9mZid9Ij4ke3gua2luZCA9PT0gJ29mZi1haXInID8gJ9mC2YbYp9ipINiz2YjYr9inINi52YbYryDYp9mE2YXYstmI2K8nIDogeC5raW5kID09PSAnZnJlZXplJyA/ICfYudmE2ZHZgtiqINin2YTYtNin2LTYqScgOiAn2KrYs9mD2ZHYsSDYqNiu2LfYoyd9PC9zcGFuPjwvdGQ+CiAgICA8dGQ+JHtlc2MoeC5uYW1lIHx8IHByZXR0eSh4LmNvZGUpKX08YnI+PHNtYWxsIGNsYXNzPSJtdXRlZCI+JHtlc2MoeC52ZXIpfSDCtyDZgtio2YQgJHthZ28oeC50KX08L3NtYWxsPjwvdGQ+CiAgICA8dGQ+PGRldGFpbHM+PHN1bW1hcnkgY2xhc3M9Im11dGVkIj7Yp9mE2KrZgdin2LXZitmEPC9zdW1tYXJ5PjxwcmUgZGlyPSJsdHIiIHN0eWxlPSJ3aGl0ZS1zcGFjZTpwcmUtd3JhcDtmb250LXNpemU6MTFweDttYXgtaGVpZ2h0OjI2MHB4O292ZXJmbG93OmF1dG8iPiR7ZXNjKHguaW5mbyl9PC9wcmU+PC9kZXRhaWxzPjwvdGQ+PC90cj5gKS5qb2luKCcnKQogICAgOiAnPHRyPjx0ZCBjbGFzcz0ibXV0ZWQiPuKckyDZiNmE2Kcg2LnYt9mEINi52YTZiSDYo9mKINis2YfYp9iyPC90ZD48L3RyPic7Cn0KJCgnaGwtY2xyJykub25jbGljayA9IGFzeW5jICgpID0+IHsgaWYgKCFjb25maXJtKCfZhdiz2K0g2YPZhCDYp9mE2KrZgtin2LHZitix2J8nKSkgcmV0dXJuOyBhd2FpdCBhcGkoJ2hlYWx0aC9jbGVhcicsIHt9KTsgbG9hZEhlYWx0aCgpOyB9OwokKCdyZWZyZXNoJykub25jbGljayA9ICgpID0+IHsgaWYgKC9TQVVESTFBZG1pbi8udGVzdChuYXZpZ2F0b3IudXNlckFnZW50KSkgcmV0dXJuIGxvY2F0aW9uLnJlbG9hZCgpOyBQcm9taXNlLmFsbChbbG9hZCgpLCBjdXJWaWV3ID09PSAnZXBnJyA/IGxvYWRFcGcoKSA6IG51bGxdKS50aGVuKCgpID0+IHRvYXN0KCfYqtmFINin2YTYqtit2K/ZitirJykpOyB9OwoKZnVuY3Rpb24gY291bnRzKCkgewogIGNvbnN0IGMgPSB7IGFsbDogZGV2cy5sZW5ndGgsIG9uOiAwLCB3YWl0OiAwLCBzb29uOiAwLCBleHA6IDAsIG9mZjogMCwgb25saW5lOiAwLCB3YXRjaDogMCB9OwogIGRldnMuZm9yRWFjaCgoZCkgPT4geyBjW3N0YXRlKGQpLmtdKys7IGlmIChpc09ubGluZShkKSkgYy5vbmxpbmUrKzsgaWYgKGlzV2F0Y2hpbmcoZCkpIGMud2F0Y2grKzsgfSk7CiAgcmV0dXJuIGM7Cn0KZnVuY3Rpb24gcmVuZGVyU3RhdHMoKSB7CiAgY29uc3QgYyA9IGNvdW50cygpOwogIGNvbnN0IFMgPSBbWydhbGwnLCAn2YPZhCDYp9mE2KPYrNmH2LLYqScsIGMuYWxsLCAndmFyKC0tdDIpJ10sIFsnb25saW5lJywgJ9mF2KrYtdmEINin2YTYotmGJywgYy5vbmxpbmUsICd2YXIoLS1hKSddLCBbJ3dhdGNoJywgJ9mK2LTYp9mH2K8g2KfZhNii2YYnLCBjLndhdGNoLCAndmFyKC0tYSknXSwgWydvbicsICfYtNi62ZHYp9mEJywgYy5vbiArIGMuc29vbiwgJ3ZhcigtLWEpJ10sCiAgICBbJ3dhaXQnLCAn2KjYp9mG2KrYuNin2LEg2KfZhNiq2YHYudmK2YQnLCBjLndhaXQsICd2YXIoLS1iKSddLCBbJ3Nvb24nLCAn2YrZhtiq2YfZiiDYrtmE2KfZhCA3INij2YrYp9mFJywgYy5zb29uLCAndmFyKC0teSknXSwgWydleHAnLCAn2YXZhtiq2YfZiicsIGMuZXhwLCAndmFyKC0tciknXSwgWydvZmYnLCAn2YXZiNmC2YjZgScsIGMub2ZmLCAndmFyKC0tdDMpJ11dOwogICQoJ3N0YXRzJykuaW5uZXJIVE1MID0gUy5tYXAoKFtrLCBsLCBuLCBjb2xdKSA9PiBgPGRpdiBjbGFzcz0ic3RhdCIgZGF0YS1mPSIke2t9Ij48ZGl2IGNsYXNzPSJsIj48c3BhbiBjbGFzcz0iZG90IiBzdHlsZT0iYmFja2dyb3VuZDoke2NvbH0iPjwvc3Bhbj4ke2x9PC9kaXY+PGRpdiBjbGFzcz0ibiI+JHtufTwvZGl2PjwvZGl2PmApLmpvaW4oJycpOwogIGRvY3VtZW50LnF1ZXJ5U2VsZWN0b3JBbGwoJy5zdGF0JykuZm9yRWFjaCgocykgPT4gcy5vbmNsaWNrID0gKCkgPT4geyBmaWx0ZXIgPSBzLmRhdGFzZXQuZjsgdmlldygnZGV2cycpOyByZW5kZXJUYWJsZSgpOyB9KTsKICBjb25zdCBGID0gW1snYWxsJywgJ9in2YTZg9mEJ10sIFsnb25saW5lJywgJ9mF2KrYtdmEINin2YTYotmGJ10sIFsnd2F0Y2gnLCAn2YrYtNin2YfYryDYp9mE2KLZhiddLCBbJ29uJywgJ9i02LrZkdin2YQnXSwgWyd3YWl0JywgJ9io2KfZhtiq2LjYp9ixINin2YTYqtmB2LnZitmEJ10sIFsnc29vbicsICfZitmG2KrZh9mKINmC2LHZitio2KfZiyddLCBbJ2V4cCcsICfZhdmG2KrZh9mKJ10sIFsnb2ZmJywgJ9mF2YjZgtmI2YEnXV07CiAgJCgnY2hpcHMnKS5pbm5lckhUTUwgPSBGLm1hcCgoW2ssIGxdKSA9PiBgPGJ1dHRvbiBjbGFzcz0iY2hpcCR7ZmlsdGVyID09PSBrID8gJyBvbicgOiAnJ30iIGRhdGEtZj0iJHtrfSI+JHtsfSA8c3BhbiBjbGFzcz0icGlsbCI+JHtrID09PSAnb24nID8gYy5vbiArIGMuc29vbiA6IGNba119PC9zcGFuPjwvYnV0dG9uPmApLmpvaW4oJycpOwogIGRvY3VtZW50LnF1ZXJ5U2VsZWN0b3JBbGwoJy5jaGlwJykuZm9yRWFjaCgoYikgPT4gYi5vbmNsaWNrID0gKCkgPT4geyBmaWx0ZXIgPSBiLmRhdGFzZXQuZjsgcmVuZGVyU3RhdHMoKTsgcmVuZGVyVGFibGUoKTsgfSk7Cn0KZnVuY3Rpb24gcm93KGQpIHsKICBjb25zdCBzID0gc3RhdGUoZCk7CiAgY29uc3QgcGxzID0gKGQucGxheWxpc3QgPyBgPHNwYW4gY2xhc3M9InRhZyI+JHtlc2MoZC5wbGF5bGlzdCl9PC9zcGFuPmAgOiAnPHNwYW4gY2xhc3M9Im11dGVkIj7igJQ8L3NwYW4+JykgKyAoZC5leHRyYXMgfHwgW10pLm1hcCgoeCkgPT4gYDxzcGFuIGNsYXNzPSJ0YWciPisgJHtlc2MoeCl9PC9zcGFuPmApLmpvaW4oJycpOwogIHJldHVybiBgPHRyIGRhdGEtYz0iJHtlc2MoZC5jb2RlKX0iPjx0ZD48c3BhbiBjbGFzcz0iY29kZSI+JHtwcmV0dHkoZXNjKGQuY29kZSkpfTwvc3Bhbj48L3RkPgogICAgPHRkIGNsYXNzPSJ3aG8iPjxiPiR7ZC5uYW1lID8gZXNjKGQubmFtZSkgOiAnPHNwYW4gY2xhc3M9Im11dGVkIj7YqNiv2YjZhiDYp9iz2YU8L3NwYW4+J308L2I+PHNtYWxsPiR7ZXNjKGQubW9kZWwgfHwgJycpfTwvc21hbGw+JHt3aGVyZShkKX0ke3dhdGNoaW5nKGQpfTwvdGQ+CiAgICA8dGQ+JHtwbHN9JHtkLnRvayA/IChkLnByaXZfc2VlbiAmJiBEYXRlLm5vdygpIC0gZC5wcml2X3NlZW4gPCA4NjQwMDAwMCA/ICc8c3BhbiBjbGFzcz0idGFnIiBzdHlsZT0iY29sb3I6IzIyYzU1ZSI+8J+UkiDYtNi62ZHYp9mEINi52YTZiSDYp9mE2LHYp9io2Lcg2KfZhNiu2KfYtSDinJM8L3NwYW4+JyA6ICc8c3BhbiBjbGFzcz0idGFnIj7wn5SSINiu2KfYtSDCtyDZhNiz2Kcg2YXYpyDYp9iz2KrYudmF2YTZhzwvc3Bhbj4nKSA6ICcnfSR7ZC5oYXNfdnBuID8gJzxzcGFuIGNsYXNzPSJ0YWciPvCfm6EgVlBOPC9zcGFuPicgOiAnJ30ke2QuaGFzX2NhbXMgPyAnPHNwYW4gY2xhc3M9InRhZyI+8J+PoCDZg9in2YXZitix2KfYqjwvc3Bhbj4nIDogJyd9JHtkLnByb21vID8gJzxzcGFuIGNsYXNzPSJ0YWciPicgKyAoZC5wcm9tby5zdGFydHNXaXRoKCdQQUlEJykgPyAn8J+SsyDYr9mB2LknIDogJ/Cfjp8gJyArIGVzYyhkLnByb21vLnJlcGxhY2UoLyguezR9KSguezR9KS8sICckMS0kMicpKSkgKyAnPC9zcGFuPicgOiAnJ308L3RkPjx0ZD48c3BhbiBjbGFzcz0ic3Qgcy0ke3Mua30iPiR7aXNPbmxpbmUoZCkgPyAnPHNwYW4gY2xhc3M9Im9ubGluZSI+PC9zcGFuPicgOiAnJ30ke3MudH08L3NwYW4+PC90ZD4KICAgIDx0ZCBjbGFzcz0iaGlkZS1tIG11dGVkIj4ke2FnbyhkLnNlZW4pfTwvdGQ+PHRkIGNsYXNzPSJoaWRlLW0gbXV0ZWQiPiR7ZGF5KGQuZXhwaXJlcykgfHwgJ+KAlCd9PC90ZD48L3RyPmA7Cn0KZnVuY3Rpb24gYmluZFJvd3ModGIpIHsgdGIucXVlcnlTZWxlY3RvckFsbCgndHJbZGF0YS1jXScpLmZvckVhY2goKHRyKSA9PiB0ci5vbmNsaWNrID0gKCkgPT4gb3BlbkRyYXdlcih0ci5kYXRhc2V0LmMpKTsgfQpmdW5jdGlvbiByZW5kZXJUYWJsZSgpIHsKICBjb25zdCBxID0gJCgncScpLnZhbHVlLnRyaW0oKS50b0xvd2VyQ2FzZSgpLnJlcGxhY2UoL1xzL2csICcnKTsKICBjb25zdCBsaXN0ID0gZGV2cy5maWx0ZXIoKGQpID0+IHsKICAgIGNvbnN0IGsgPSBzdGF0ZShkKS5rOwogICAgaWYgKGZpbHRlciA9PT0gJ3dhdGNoJyA/ICFpc1dhdGNoaW5nKGQpIDogZmlsdGVyID09PSAnb25saW5lJyA/ICFpc09ubGluZShkKSA6IGZpbHRlciA9PT0gJ29uJyA/ICEoayA9PT0gJ29uJyB8fCBrID09PSAnc29vbicpIDogZmlsdGVyICE9PSAnYWxsJyAmJiBrICE9PSBmaWx0ZXIpIHJldHVybiBmYWxzZTsKICAgIGlmICghcSkgcmV0dXJuIHRydWU7CiAgICByZXR1cm4gW2QuY29kZSwgZC5uYW1lLCBkLnBsYXlsaXN0LCBkLm1vZGVsLCBkLm5vd190aXRsZSwgLi4uKGQuZXh0cmFzIHx8IFtdKV0uc29tZSgodikgPT4gU3RyaW5nKHYgfHwgJycpLnRvTG93ZXJDYXNlKCkucmVwbGFjZSgvXHMvZywgJycpLmluY2x1ZGVzKHEpKTsKICB9KTsKICAvLyBkZXZpY2VzIG9mIG9uZSBncm91cCAodGhlIGZpZWxkICLYp9mE2YXYrNmF2YjYudipIikgYXJlIHNob3duIHRvZ2V0aGVyOiB0aGV5IHNoYXJlIGZhdm9yaXRlcyBhbmQgY29udGludWUgd2F0Y2hpbmcKICBjb25zdCBncnAgPSBuZXcgTWFwKCksIGxvb3NlID0gW107CiAgbGlzdC5mb3JFYWNoKChkKSA9PiB7IGNvbnN0IGsgPSBTdHJpbmcoZC5ncnAgfHwgJycpLnRyaW0oKS50b0xvd2VyQ2FzZSgpOyBpZiAoIWspIGxvb3NlLnB1c2goZCk7IGVsc2UgeyBpZiAoIWdycC5oYXMoaykpIGdycC5zZXQoaywgW10pOyBncnAuZ2V0KGspLnB1c2goZCk7IH0gfSk7CiAgY29uc3QgcGFydHMgPSBbXTsKICBbLi4uZ3JwLmVudHJpZXMoKV0uc29ydCgoYSwgYikgPT4gYVswXS5sb2NhbGVDb21wYXJlKGJbMF0pKS5mb3JFYWNoKChbaywgZHNdKSA9PiB7CiAgICBwYXJ0cy5wdXNoKGA8dHIgY2xhc3M9ImdycCI+PHRkIGNvbHNwYW49IjYiPvCfkaUgJHtlc2MoZHNbMF0uZ3JwKX0gPHNtYWxsIGNsYXNzPSJtdXRlZCI+wrcgJHtkcy5sZW5ndGh9ICR7ZHMubGVuZ3RoID4gMSA/ICfYo9is2YfYstipIMK3INin2YTZhdmB2LbZhNipINmI2KXZg9mF2KfZhCDYp9mE2YXYtNin2YfYr9ipINmF2KrYstin2YXZhtipINio2YrZhtmH2YUnIDogJ9is2YfYp9iyJ308L3NtYWxsPjwvdGQ+PC90cj5gICsgZHMubWFwKHJvdykuam9pbignJykpOwogIH0pOwogIGlmIChsb29zZS5sZW5ndGgpIHBhcnRzLnB1c2goKGdycC5zaXplID8gYDx0ciBjbGFzcz0iZ3JwIj48dGQgY29sc3Bhbj0iNiI+2KjYr9mI2YYg2YXYrNmF2YjYudipIDxzbWFsbCBjbGFzcz0ibXV0ZWQiPsK3INmF2Kcg2KjYqtiq2LLYp9mF2YYgKNit2Lcg2YXYrNmF2YjYudipINio2K7Yp9mG2KkgItin2YTZhdis2YXZiNi52KkiKTwvc21hbGw+PC90ZD48L3RyPmAgOiAnJykgKyBsb29zZS5tYXAocm93KS5qb2luKCcnKSk7CiAgJCgndGInKS5pbm5lckhUTUwgPSBsaXN0Lmxlbmd0aCA/IHBhcnRzLmpvaW4oJycpIDogYDx0cj48dGQgY29sc3Bhbj0iNiIgY2xhc3M9ImVtcHR5Ij7ZhdinINmB2Yog2KPYrNmH2LLYqSDZh9mI2YY8L3RkPjwvdHI+YDsKICBiaW5kUm93cygkKCd0YicpKTsKfQokKCdxJykub25pbnB1dCA9IHJlbmRlclRhYmxlOwpmdW5jdGlvbiByZW5kZXJBdHRuKCkgewogIGNvbnN0IG9yZGVyID0geyB3YWl0OiAwLCBzb29uOiAxLCBleHA6IDIgfTsKICBjb25zdCBsaXN0ID0gZGV2cy5maWx0ZXIoKGQpID0+IHN0YXRlKGQpLmsgaW4gb3JkZXIpLnNvcnQoKGEsIGIpID0+IG9yZGVyW3N0YXRlKGEpLmtdIC0gb3JkZXJbc3RhdGUoYikua10pOwogICQoJ2F0dG4tbicpLnRleHRDb250ZW50ID0gbGlzdC5sZW5ndGggPyBgJHtsaXN0Lmxlbmd0aH0g2KzZh9in2LJgIDogJyc7CiAgJCgnYXR0bicpLmlubmVySFRNTCA9IGxpc3QubGVuZ3RoID8gbGlzdC5tYXAocm93KS5qb2luKCcnKSA6IGA8dHI+PHRkIGNsYXNzPSJlbXB0eSI+2YPZhCDYtNmKINiq2YXYp9mFIOKckyDigJQg2YXYpyDZgdmKINij2KzZh9iy2Kkg2KjYp9mG2KrYuNin2LEg2KPZiCDZhdmG2KrZh9mK2Kk8L3RkPjwvdHI+YDsKICBiaW5kUm93cygkKCdhdHRuJykpOwp9CgovLyAtLS0tLS0tLS0tIGRyYXdlciAtLS0tLS0tLS0tCmZ1bmN0aW9uIG9wZW5EcmF3ZXIoY29kZSkgewogIGVkaXRpbmcgPSBjb2RlID8gZGV2cy5maW5kKCh4KSA9PiB4LmNvZGUgPT09IGNvZGUpIDogbnVsbDsKICBjb25zdCBkID0gZWRpdGluZyB8fCB7fTsKICAkKCdkdCcpLnRleHRDb250ZW50ID0gZWRpdGluZyA/IChkLm5hbWUgfHwgJ9is2YfYp9iyICcgKyBwcmV0dHkoZC5jb2RlKSkgOiAn2KzZh9in2LIg2KzYr9mK2K8nOwogICQoJ2RzdWInKS5pbm5lckhUTUwgPSBlZGl0aW5nID8gYDxzcGFuIGNsYXNzPSJjb2RlIj4ke3ByZXR0eShlc2MoZC5jb2RlKSl9PC9zcGFuPiDCtyAke2VzYyhkLm1vZGVsIHx8ICcnKX0gwrcg2KLYrtixINi42YfZiNixICR7YWdvKGQuc2Vlbil9JHt3YXRjaGluZyhkKSA/ICc8YnI+JyArIHdhdGNoaW5nKGQpIDogJyd9YCA6ICfYp9mD2KrYqCDYp9mE2YPZiNivINin2YTZhNmKINi42KfZh9ixINi52YTZiSDYtNin2LTYqSDYp9mE2LLYqNmI2YYnOwogICQoJ2NvZGUnKS52YWx1ZSA9IGQuY29kZSA/IHByZXR0eShkLmNvZGUpIDogJyc7ICQoJ2NvZGUnKS5kaXNhYmxlZCA9IGZhbHNlOwogICQoJ25hbWUnKS52YWx1ZSA9IGQubmFtZSB8fCAnJzsgJCgnd25hbWUnKS52YWx1ZSA9IGQud2VsY29tZSB8fCAnJzsgJCgnZ3JwJykudmFsdWUgPSBkLmdycCB8fCAnJzsgJCgncGwnKS52YWx1ZSA9IGQucGxheWxpc3QgfHwgcGxheWxpc3RzWzBdIHx8ICcnOwogICQoJ3UnKS52YWx1ZSA9ICcnOyAkKCdwJykudmFsdWUgPSAnJzsgJCgnZXgnKS52YWx1ZSA9IGRheShkLmV4cGlyZXMpOwogICQoJ2xoaW50JykudGV4dENvbnRlbnQgPSBkLmhhc19sb2dpbiA/ICfYp9mE2YrZiNiy2LEg2YXYrdmB2YjYuCDZiNmF2LTZgdmR2LEuINin2YPYqtioINmK2YjYstixINmI2KjYp9iz2YjZiNix2K8g2KzYr9in2K8g2KjYsyDYpdiw2Kcg2KjYr9mDINiq2LrZitmR2LHZh9mFLicgOiAn2KfZg9iq2Kgg2KfZhNmK2YjYstixINmI2KfZhNio2KfYs9mI2YjYsdivINiq2KjYuSDYp9mE2YAgcGxheWxpc3QuJzsKICAkKCdhY3QnKS5jbGFzc0xpc3QudG9nZ2xlKCdvbicsIGVkaXRpbmcgPyAhIWQuYWN0aXZlIDogdHJ1ZSk7CiAgJCgnZGVsJykuY2xhc3NMaXN0LnRvZ2dsZSgnaGlkZScsICFlZGl0aW5nKTsgJCgneHNlYycpLmNsYXNzTGlzdC50b2dnbGUoJ2hpZGUnLCAhZWRpdGluZyk7ICQoJ3ZzZWMnKS5jbGFzc0xpc3QudG9nZ2xlKCdoaWRlJywgIWVkaXRpbmcpOyAkKCdjc2VjJykuY2xhc3NMaXN0LnRvZ2dsZSgnaGlkZScsICFlZGl0aW5nKTsgY2RyYXcoZC5oYXNfY2Ftcyk7CiAgJCgndmNvbmYnKS52YWx1ZSA9ICcnOyB2ZHJhdyhkLmhhc192cG4pOyAkKCdsc2VjJykuY2xhc3NMaXN0LnRvZ2dsZSgnaGlkZScsICFlZGl0aW5nIHx8ICFQUklWQVRFX0xJTktTKTsgbGRyYXcoZC50b2spOwogIHJlbmRlckV4dHJhcygpOyAkKCdzbScpLnRleHRDb250ZW50ID0gJyc7CiAgJCgnc2NyaW0nKS5jbGFzc0xpc3QuYWRkKCdvcGVuJyk7ICQoJ2RyYXdlcicpLmNsYXNzTGlzdC5hZGQoJ29wZW4nKTsKICBzZXRUaW1lb3V0KCgpID0+IChlZGl0aW5nID8gJCgnbmFtZScpIDogJCgnY29kZScpKS5mb2N1cygpLCAyNTApOwp9CmZ1bmN0aW9uIGNsb3NlRHJhd2VyKCkgeyAkKCdzY3JpbScpLmNsYXNzTGlzdC5yZW1vdmUoJ29wZW4nKTsgJCgnZHJhd2VyJykuY2xhc3NMaXN0LnJlbW92ZSgnb3BlbicpOyBlZGl0aW5nID0gbnVsbDsgfQokKCdhZGQnKS5vbmNsaWNrID0gKCkgPT4gb3BlbkRyYXdlcihudWxsKTsKJCgnZHgnKS5vbmNsaWNrID0gJCgnY2FuY2VsJykub25jbGljayA9ICQoJ3NjcmltJykub25jbGljayA9IGNsb3NlRHJhd2VyOwpkb2N1bWVudC5hZGRFdmVudExpc3RlbmVyKCdrZXlkb3duJywgKGUpID0+IHsgaWYgKGUua2V5ID09PSAnRXNjYXBlJykgeyBjbG9zZURyYXdlcigpOyBjbG9zZUVDaGFuKCk7IH0gfSk7CiQoJ2FjdCcpLm9uY2xpY2sgPSAoKSA9PiAkKCdhY3QnKS5jbGFzc0xpc3QudG9nZ2xlKCdvbicpOwpkb2N1bWVudC5xdWVyeVNlbGVjdG9yQWxsKCdbZGF0YS1hZGRdJykuZm9yRWFjaCgoYikgPT4gYi5vbmNsaWNrID0gKCkgPT4gewogIGNvbnN0IG4gPSArYi5kYXRhc2V0LmFkZDsKICBpZiAoIW4pIHsgJCgnZXgnKS52YWx1ZSA9ICcnOyByZXR1cm47IH0KICBjb25zdCBjdXIgPSAkKCdleCcpLnZhbHVlID8gRGF0ZS5wYXJzZSgkKCdleCcpLnZhbHVlKSA6IDA7CiAgJCgnZXgnKS52YWx1ZSA9IGRheShNYXRoLm1heChjdXIsIERhdGUubm93KCkpICsgbiAqIERBWSk7Cn0pOwpmdW5jdGlvbiByZW5kZXJFeHRyYXMoKSB7CiAgY29uc3QgeHMgPSBlZGl0aW5nPy5leHRyYXMgfHwgW107CiAgJCgneGxpc3QnKS5pbm5lckhUTUwgPSB4cy5sZW5ndGggPyB4cy5tYXAoKHgpID0+IGA8ZGl2IGNsYXNzPSJ4bCI+PHNwYW4gY2xhc3M9InRhZyI+JHtlc2MoeCl9PC9zcGFuPjxidXR0b24gY2xhc3M9ImJ0biByZWQgc20iIGRhdGEteD0iJHtlc2MoeCl9Ij7YtNmK2YQ8L2J1dHRvbj48L2Rpdj5gKS5qb2luKCcnKSA6ICc8ZGl2IGNsYXNzPSJtdXRlZCIgc3R5bGU9ImZvbnQtc2l6ZToxM3B4Ij7ZhdinINmB2YogcGxheWxpc3RzINil2LbYp9mB2YrYqS48L2Rpdj4nOwogICQoJ3hsaXN0JykucXVlcnlTZWxlY3RvckFsbCgnW2RhdGEteF0nKS5mb3JFYWNoKChiKSA9PiBiLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgICBpZiAoIWNvbmZpcm0oYNi02YrZhCAke2IuZGF0YXNldC54fSDZhdmGINmH2LDYpyDYp9mE2KzZh9in2LLYn2ApKSByZXR1cm47CiAgICBhd2FpdCBhcGkoJ2V4dHJhJywgeyBjb2RlOiBlZGl0aW5nLmNvZGUsIHBsYXlsaXN0OiBiLmRhdGFzZXQueCwgcmVtb3ZlOiB0cnVlIH0pOwogICAgYXdhaXQgcmVsb2FkRWRpdGluZygpOyB0b2FzdCgn2KfZhti02KfZhNiqJyk7CiAgfSk7Cn0KYXN5bmMgZnVuY3Rpb24gcmVsb2FkRWRpdGluZygpIHsgY29uc3QgYyA9IGVkaXRpbmc/LmNvZGU7IGF3YWl0IGxvYWQoKTsgaWYgKGMpIHsgZWRpdGluZyA9IGRldnMuZmluZCgoeCkgPT4geC5jb2RlID09PSBjKTsgcmVuZGVyRXh0cmFzKCk7IH0gfQokKCd4YWRkJykub25jbGljayA9IGFzeW5jICgpID0+IHsKICBpZiAoIWVkaXRpbmcpIHJldHVybjsKICBjb25zdCByID0gYXdhaXQgYXBpKCdleHRyYScsIHsgY29kZTogZWRpdGluZy5jb2RlLCBwbGF5bGlzdDogJCgneHBsJykudmFsdWUsIHVzZXI6ICQoJ3h1JykudmFsdWUsIHBhc3M6ICQoJ3hwJykudmFsdWUgfSk7CiAgaWYgKHIub2spIHsgJCgneHUnKS52YWx1ZSA9ICcnOyAkKCd4cCcpLnZhbHVlID0gJyc7IGF3YWl0IHJlbG9hZEVkaXRpbmcoKTsgdG9hc3QoJ9in2YbYttin2YHYqiDinJMg4oCUINiu2YTZiiDYp9mE2LLYqNmI2YYg2YrZg9io2LMgUmVsb2FkJyk7IH0KICBlbHNlICQoJ3NtJykuaW5uZXJIVE1MID0gYDxzcGFuIGNsYXNzPSJiYWQiPiR7ZXNjKHIuZXJyb3IpfTwvc3Bhbj5gOwp9OwovLyBzaG93biBvbmNlIHRoZSBUViBhcHAgdGhhdCByZWFkcyBhIHByaXZhdGUgbGluayAoMS4wLjIxMCkgaXMgb3V0OiBiZWZvcmUgaXQsIHRoZSBhcHAgd291bGQgbG9zZSBpdHMgZ3VpZGUKY29uc3QgUFJJVkFURV9MSU5LUyA9IHRydWU7CmlmIChQUklWQVRFX0xJTktTKSAkKCdsYWxsJykuY2xhc3NMaXN0LnJlbW92ZSgnaGlkZScpOwovLyB0aGUgYWRtaW4gYXBwIChvd25lciwgOCBEZWMgMjAyNjogIndoeSBubyByZWZyZXNoIGJ1dHRvbiBpbiB0aGUgYWRtaW4gYXBwIik6IOKfsyByZWxvYWRzIGV2ZXJ5dGhpbmcgdGhlcmUsIGFuZCBhIG5ld2VyCi8vIHB1Ymxpc2hlZCBhcHAgc2hvd3MgaXRzIG93biBidXR0b24KY29uc3QgSU5fQVBQID0gL1NBVURJMUFkbWluLy50ZXN0KG5hdmlnYXRvci51c2VyQWdlbnQpOwppZiAoSU5fQVBQICYmIHdpbmRvdy5TYXVkaUFwcCAmJiBTYXVkaUFwcC52ZXJzaW9uKSB7CiAgZmV0Y2goJ2h0dHBzOi8vYXBpLmdpdGh1Yi5jb20vcmVwb3MvU2F1ZGkyMzcyMy9VbmlmaWVkLU1FTkEtRVBHL3JlbGVhc2VzL3RhZ3Mvc2F1ZGktYWRtaW4nLCB7IGNhY2hlOiAnbm8tc3RvcmUnIH0pLnRoZW4oKHIpID0+IHIuanNvbigpKS50aGVuKChqKSA9PiB7CiAgICBjb25zdCBtID0gU3RyaW5nKGouYm9keSB8fCAnJykubWF0Y2goL3ZlcnNpb25Db2RlPShcZCspLyk7CiAgICBpZiAobSAmJiArbVsxXSA+IFNhdWRpQXBwLnZlcnNpb24oKSkgJCgnYXBwbmV3JykuY2xhc3NMaXN0LnJlbW92ZSgnaGlkZScpOwogIH0pLmNhdGNoKCgpID0+IHsgfSk7Cn0KLy8gYSBwcml2YXRlIGxpbmsgZm9yIHRoZSBkZXZpY2UgKG93bmVyLCA4IERlYyAyMDI2KTogbWFkZSwgcmVuZXdlZCBvciB0YWtlbiBvZmYgd2l0aCBvbmUgY2xpY2sKY29uc3QgbGRyYXcgPSAodG9rKSA9PiB7CiAgY29uc3QgcHMgPSBlZGl0aW5nICYmIGVkaXRpbmcucHJpdl9zZWVuOwogICQoJ2xzdGF0ZScpLmlubmVySFRNTCA9IHRvayA/IChwcyAmJiBEYXRlLm5vdygpIC0gcHMgPCA4NjQwMDAwMCA/IGA8c3BhbiBjbGFzcz0ib2siPvCflJIg2LTYutmR2KfZhCDYudmE2Ykg2KfZhNix2KfYqNi3INin2YTYrtin2LUg4pyTPC9zcGFuPiA8c3BhbiBjbGFzcz0ibXV0ZWQiPtii2K7YsSDZhdix2KkgJHtuZXcgRGF0ZShwcykudG9Mb2NhbGVTdHJpbmcoKX08L3NwYW4+PGJyPmAgOiAnPHNwYW4gY2xhc3M9Im11dGVkIj7wn5SSINi52YbYr9mHINix2KfYqNi3INiu2KfYtdiMINio2LMg2YTYs9inINmF2Kcg2KfYs9iq2LnZhdmE2YcgKNio2YrYs9iq2LnZhdmE2Ycg2YTZhdinINmK2YPZiNmGINiq2LfYqNmK2YLZhyAxLjAuMjI2INij2Ygg2KPYrdiv2Ksg2YjZitmB2KrYrdmHKTwvc3Bhbj48YnI+JykgKyBgPHNwYW4gY2xhc3M9Im9rIj7Yp9mE2LHYp9io2Lc6PC9zcGFuPjxicj48c3BhbiBjbGFzcz0iY29kZSIgc3R5bGU9IndoaXRlLXNwYWNlOm5vcm1hbDt3b3JkLWJyZWFrOmJyZWFrLWFsbDtmb250LXNpemU6MTJweCI+JHtlc2MobG9jYXRpb24ub3JpZ2luKX0vci8ke2VzYyh0b2spfS/igKY8L3NwYW4+YAogICAgOiAnPHNwYW4gY2xhc3M9Im11dGVkIj7YqNmK2LPYqti52YXZhCDYp9mE2LHYp9io2Lcg2KfZhNi52KfZhTwvc3Bhbj4nOwogICQoJ2xvZmYnKS5jbGFzc0xpc3QudG9nZ2xlKCdoaWRlJywgIXRvayk7ICQoJ2xuZXcnKS50ZXh0Q29udGVudCA9IHRvayA/ICfYsdin2KjYtyDYrNiv2YrYryAo2YrYs9mD2ZHYsSDYp9mE2YLYr9mK2YUpJyA6ICfYp9i52YXZhNmHINix2KfYqNi3INiu2KfYtSc7Cn07CiQoJ2xuZXcnKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGlmICghZWRpdGluZykgcmV0dXJuOwogIGlmIChlZGl0aW5nLnRvayAmJiAhY29uZmlybSgn2LHYp9io2Lcg2KzYr9mK2K/YnyDYp9mE2YLYr9mK2YUg2KjZitmI2YLZgSDZgdmI2LHYp9mL2Iwg2YjYp9mE2KzZh9in2LIg2KjZitin2K7YryDYp9mE2KzYr9mK2K8g2KPZiNmEINmF2Kcg2YrZgdiq2K0g2KfZhNiq2LfYqNmK2YIuJykpIHJldHVybjsKICBjb25zdCByID0gYXdhaXQgYXBpKCdsaW5rJywgeyBjb2RlOiBlZGl0aW5nLmNvZGUsIGFjdGlvbjogJ25ldycgfSk7CiAgaWYgKCFyLm9rKSByZXR1cm4gdG9hc3Qoci5lcnJvciB8fCAn2YXYpyDYstio2LcnKTsKICBhd2FpdCByZWxvYWRFZGl0aW5nKCk7IGxkcmF3KGVkaXRpbmcgJiYgZWRpdGluZy50b2spOyB0b2FzdCgn2KrZhdin2YUg8J+UkiDigJQg2K7ZhNmKINin2YTYstio2YjZhiDZitmD2KjYsyBSZWxvYWQg2KPZiCDZitmB2KrYrSDYp9mE2KrYt9io2YrZgiDZhdmGINis2K/ZitivJyk7Cn07CiQoJ2xvZmYnKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGlmICghZWRpdGluZyB8fCAhY29uZmlybSgn2KrYsdis2ZHYuSDZh9iw2Kcg2KfZhNis2YfYp9iyINmE2YTYsdin2KjYtyDYp9mE2LnYp9mF2J8nKSkgcmV0dXJuOwogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ2xpbmsnLCB7IGNvZGU6IGVkaXRpbmcuY29kZSwgYWN0aW9uOiAnb2ZmJyB9KTsKICBpZiAoIXIub2spIHJldHVybiB0b2FzdChyLmVycm9yIHx8ICfZhdinINiy2KjYtycpOwogIGF3YWl0IHJlbG9hZEVkaXRpbmcoKTsgbGRyYXcoZWRpdGluZyAmJiBlZGl0aW5nLnRvayk7IHRvYXN0KCfYsdis2Lkg2YTZhNix2KfYqNi3INin2YTYudin2YUnKTsKfTsKJCgnbGFsbCcpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgY29uc3QgbGVmdCA9IGRldnMuZmlsdGVyKChkKSA9PiAhZC50b2spLmxlbmd0aDsKICBpZiAoIWxlZnQpIHJldHVybiB0b2FzdCgn2YPZhCDYp9mE2KPYrNmH2LLYqSDYudmG2K/Zh9inINix2KfYqNi3INiu2KfYtSDinJMnKTsKICBpZiAoIWNvbmZpcm0oYNij2LnZhdmEINix2KfYqNi3INiu2KfYtSDZhNmAICR7bGVmdH0g2KzZh9in2LLYnyDZg9mEINis2YfYp9iyINio2YrYp9iu2K8g2LHYp9io2LfZhyDZhNmF2Kcg2YrZg9mI2YYg2KrYt9io2YrZgtmHIDEuMC4yMjYg2KPZiCDYo9it2K/YqyAo2KjZitiq2K3Yr9mR2Ksg2YTYrdin2YTZhynYjCDZiNmF2Kcg2KjZiti22YrYuSDYudmG2K/ZhyDZiNmE2Kcg2KXYtNmKOiDYp9mE2YXZgdi22YTYqSDZiNiq2YPZhdmE2Kkg2KfZhNmF2LTYp9mH2K/YqSDZiNin2YTYr9mE2YrZhCDYqNmK2LbZhNmR2YjYpy5gKSkgcmV0dXJuOwogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ2xpbmsnLCB7IGNvZGU6ICdhbGwnLCBhY3Rpb246ICduZXcnIH0pOwogIGlmICghci5vaykgcmV0dXJuIHRvYXN0KHIuZXJyb3IgfHwgJ9mF2Kcg2LLYqNi3Jyk7CiAgYXdhaXQgbG9hZCgpOyB0b2FzdChg2KrZhdin2YUg8J+UkiDigJQgJHtPYmplY3Qua2V5cyhyLmRvbmUgfHwge30pLmxlbmd0aH0g2KzZh9in2LIg2LXYp9ixINil2YTZh9mFINix2YjYp9io2Lcg2K7Yp9i12KlgKTsKfTsKLy8gUHJvdG9uIG9ubHkgKG93bmVyLCAxMSBOb3YgMjAyNik6IHBhc3RlIHRoZSBkZXZpY2UncyBvd24gUHJvdG9uIFdpcmVHdWFyZCBmaWxlLCBvciB0YWtlIGl0IG9mZgpjb25zdCB2ZHJhdyA9IChvbikgPT4gewogIHNzTG9hZCgpOwogICQoJ3ZzdGF0ZScpLmlubmVySFRNTCA9IG9uID8gJzxzcGFuIGNsYXNzPSJvayI+8J+boSDZh9iw2Kcg2KfZhNis2YfYp9iyINi52YbYr9mHIFZQTiDigJQg2KjZiti42YfYsdmE2Ycg2LLYsSBWUE4gT04vT0ZGPC9zcGFuPicgOiAnPHNwYW4gY2xhc3M9Im11dGVkIj7ZhdinINmB2YogVlBOINmE2YfYsNinINin2YTYrNmH2KfYsiAo2YXYpyDYqNmK2LjZh9ix2YTZhyDYo9mKINiu2YrYp9ixIFZQTik8L3NwYW4+JzsKICAkKCd2ZGVsJykuY2xhc3NMaXN0LnRvZ2dsZSgnaGlkZScsICFvbik7Cn07CmxldCBzc0xvYWRlZCA9IGZhbHNlOwpjb25zdCBzc0xvYWQgPSBhc3luYyAoKSA9PiB7CiAgaWYgKHNzTG9hZGVkKSByZXR1cm47CiAgY29uc3QgciA9IGF3YWl0IGFwaSgnc3MtY291bnRyaWVzJyk7CiAgaWYgKCFyIHx8ICFyLmNvdW50cmllcykgcmV0dXJuOwogIHNzTG9hZGVkID0gdHJ1ZTsKICAkKCdzc2NjJykuaW5uZXJIVE1MID0gci5jb3VudHJpZXMubWFwKChjKSA9PiBgPG9wdGlvbiB2YWx1ZT0iJHtlc2MoYy5jYyl9Ij4ke2VzYyhjLm5hbWUpfTwvb3B0aW9uPmApLmpvaW4oJycpOwogICQoJ3NzY2MnKS52YWx1ZSA9ICdUUic7Cn07CmNvbnN0IHNzU2VuZCA9IGFzeW5jIChib2R5LCBtc2cpID0+IHsKICBjb25zdCByID0gYXdhaXQgYXBpKCdzcycsIGJvZHkpOwogIGlmIChyICYmIHIub2spIHsgaWYgKGVkaXRpbmcpIHsgYXdhaXQgcmVsb2FkRWRpdGluZygpOyB2ZHJhdyhlZGl0aW5nLmhhc192cG4pOyB9IHRvYXN0KG1zZyArIChyLmZ1bGwgPyBgIOKAlCAke3IuZnVsbH0g2KzZh9in2LIg2YXYpyDYttmEINil2YTZhyDZhdmB2KrYp9itYCA6ICcnKSk7IH0KICBlbHNlICQoJ3NtJykuaW5uZXJIVE1MID0gYDxzcGFuIGNsYXNzPSJiYWQiPiR7ZXNjKChyICYmIHIuZXJyb3IpIHx8ICfYtdin2LEg2K7Yt9ijJyl9PC9zcGFuPmA7Cn07CiQoJ3Nzb25lJykub25jbGljayA9ICgpID0+IHsgaWYgKGVkaXRpbmcpIHNzU2VuZCh7IGNvZGU6IGVkaXRpbmcuY29kZSwgY2M6ICQoJ3NzY2MnKS52YWx1ZSB9LCAnU3VyZnNoYXJrINin2YbYrdmB2Lgg2YTZh9in2YTYrNmH2KfYsicpOyB9OwokKCdzc2FsbCcpLm9uY2xpY2sgPSAoKSA9PiB7IGlmIChjb25maXJtKCfYqti02LrZitmEIFN1cmZzaGFyayAoJyArICQoJ3NzY2MnKS5zZWxlY3RlZE9wdGlvbnNbMF0udGV4dCArICcpINmE2YPZhCDYp9mE2KPYrNmH2LLYqdifJykpIHNzU2VuZCh7IGFsbDogdHJ1ZSwgY2M6ICQoJ3NzY2MnKS52YWx1ZSB9LCAnU3VyZnNoYXJrINin2YbYrdmB2Lgg2YTZg9mEINin2YTYo9is2YfYstipJyk7IH07CiQoJ3Nzb2ZmJykub25jbGljayA9ICgpID0+IHsgaWYgKGNvbmZpcm0oJ9i02YrZhCBTdXJmc2hhcmsg2YXZhiDZg9mEINin2YTYo9is2YfYstip2J8nKSkgc3NTZW5kKHsgYWxsOiB0cnVlLCBjYzogJycgfSwgJ9in2YbYtNin2YQgU3VyZnNoYXJrINmF2YYg2YPZhCDYp9mE2KPYrNmH2LLYqScpOyB9OwokKCd2d2FycCcpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgaWYgKCFlZGl0aW5nKSByZXR1cm47CiAgY29uc3QgciA9IGF3YWl0IGFwaSgndnBuJywgeyBjb2RlOiBlZGl0aW5nLmNvZGUsIGNvbmY6ICdXQVJQJyB9KTsKICBpZiAoci5vaykgeyBhd2FpdCByZWxvYWRFZGl0aW5nKCk7IHZkcmF3KGVkaXRpbmcuaGFzX3Zwbik7IHRvYXN0KCdXQVJQINin2YbYrdmB2Lgg4oCUINiu2YTZiiDYp9mE2LLYqNmI2YYg2YrYs9mD2ZHYsSDYp9mE2KrYt9io2YrZgiDZiNmK2YHYqtit2YcnKTsgfQogIGVsc2UgJCgnc20nKS5pbm5lckhUTUwgPSBgPHNwYW4gY2xhc3M9ImJhZCI+JHtlc2Moci5lcnJvcil9PC9zcGFuPmA7Cn07CiQoJ3ZzYXZlJykub25jbGljayA9IGFzeW5jICgpID0+IHsKICBpZiAoIWVkaXRpbmcpIHJldHVybjsKICBjb25zdCByID0gYXdhaXQgYXBpKCd2cG4nLCB7IGNvZGU6IGVkaXRpbmcuY29kZSwgY29uZjogJCgndmNvbmYnKS52YWx1ZSB9KTsKICBpZiAoci5vaykgeyAkKCd2Y29uZicpLnZhbHVlID0gJyc7IGF3YWl0IHJlbG9hZEVkaXRpbmcoKTsgdmRyYXcoZWRpdGluZy5oYXNfdnBuKTsgdG9hc3QoJ1ZQTiDYp9mG2K3Zgdi4IOKAlCDYrtmE2Yog2KfZhNiy2KjZiNmGINmK2YPYqNizIFJlbG9hZCcpOyB9CiAgZWxzZSAkKCdzbScpLmlubmVySFRNTCA9IGA8c3BhbiBjbGFzcz0iYmFkIj4ke2VzYyhyLmVycm9yKX08L3NwYW4+YDsKfTsKY29uc3QgY2RyYXcgPSAob24pID0+IHsKICAkKCdjc3RhdGUnKS5pbm5lckhUTUwgPSBvbiA/ICc8c3BhbiBjbGFzcz0ib2siPvCfj6Ag2YfYsNinINin2YTYrNmH2KfYsiDYudmG2K/ZhyDZg9in2YXZitix2KfYqiDigJQg2KjZiti42YfYsdmE2Ycg2LLYsSBMaXZlIEhvbWU8L3NwYW4+IDxzcGFuIGNsYXNzPSJtdXRlZCI+KNmB2KfYttmKID0g2KjZiti22YQg2LLZiiDZhdinINmH2YjYmyDYp9mE2KjYp9iz2YjYsdivINio2YrZhtmD2KrYqCDYqNizINil2LDYpyDYqNiv2YMg2KrYutmK2ZHYsdmHKTwvc3Bhbj4nIDogJzxzcGFuIGNsYXNzPSJtdXRlZCI+2YXYpyDZgdmKINmD2KfZhdmK2LHYp9iqINmE2YfYsNinINin2YTYrNmH2KfYsjwvc3Bhbj4nOwogICQoJ2NkZWwnKS5jbGFzc0xpc3QudG9nZ2xlKCdoaWRlJywgIW9uKTsgJCgnY3Bhc3MnKS52YWx1ZSA9ICcnOwp9OwokKCdjc2F2ZScpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgaWYgKCFlZGl0aW5nKSByZXR1cm47CiAgY29uc3QgciA9IGF3YWl0IGFwaSgnY2FtcycsIHsgY29kZTogZWRpdGluZy5jb2RlLCBob3N0OiAkKCdjaG9zdCcpLnZhbHVlLCBycG9ydDogJCgnY3Jwb3J0JykudmFsdWUsIHNuOiAkKCdjc24nKS52YWx1ZSwgdXNlcjogJCgnY3VzZXInKS52YWx1ZSwgcGFzczogJCgnY3Bhc3MnKS52YWx1ZSwgY2g6ICQoJ2NjaCcpLnZhbHVlIH0pOwogIGlmIChyLm9rKSB7ICQoJ2Nob3N0JykudmFsdWUgPSAnJzsgJCgnY3Jwb3J0JykudmFsdWUgPSAnJzsgJCgnY3NuJykudmFsdWUgPSAnJzsgJCgnY3VzZXInKS52YWx1ZSA9ICcnOyAkKCdjY2gnKS52YWx1ZSA9ICcnOyBhd2FpdCByZWxvYWRFZGl0aW5nKCk7IGNkcmF3KGVkaXRpbmcuaGFzX2NhbXMpOyB0b2FzdCgn2KfZhNmD2KfZhdmK2LHYp9iqINin2YbYrdmB2LjYqiDigJQg2K7ZhNmKINin2YTYrNmH2KfYsiDZitmD2KjYsyBSZWxvYWQnKTsgfQogIGVsc2UgJCgnc20nKS5pbm5lckhUTUwgPSBgPHNwYW4gY2xhc3M9ImJhZCI+JHtlc2Moci5lcnJvcil9PC9zcGFuPmA7Cn07CiQoJ2NkZWwnKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGlmICghZWRpdGluZyB8fCAhY29uZmlybSgn2LTZitmEINin2YTZg9in2YXZitix2KfYqiDZhdmGINmH2LDYpyDYp9mE2KzZh9in2LLYnycpKSByZXR1cm47CiAgYXdhaXQgYXBpKCdjYW1zJywgeyBjb2RlOiBlZGl0aW5nLmNvZGUsIHNuOiAnJyB9KTsgYXdhaXQgcmVsb2FkRWRpdGluZygpOyBjZHJhdyhlZGl0aW5nLmhhc19jYW1zKTsgdG9hc3QoJ9in2YbYtNin2YTYqiDigJQg2KjZitiu2KrZgdmKINiy2LEgTGl2ZSBIb21lINmF2YYg2KfZhNis2YfYp9iyJyk7Cn07CiQoJ3ZkZWwnKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGlmICghZWRpdGluZyB8fCAhY29uZmlybSgn2LTZitmEINin2YTZgCBWUE4g2YXZhiDZh9iw2Kcg2KfZhNis2YfYp9iy2J8nKSkgcmV0dXJuOwogIGF3YWl0IGFwaSgndnBuJywgeyBjb2RlOiBlZGl0aW5nLmNvZGUsIGNvbmY6ICcnIH0pOyBhd2FpdCByZWxvYWRFZGl0aW5nKCk7IHZkcmF3KGVkaXRpbmcuaGFzX3Zwbik7IHRvYXN0KCfYp9mG2LTYp9mEIOKAlCDYqNmK2K7YqtmB2Yog2K7Zitin2LEg2KfZhNmAIFZQTiDZhdmGINin2YTYrNmH2KfYsicpOwp9OwokKCdzYXZlJykub25jbGljayA9IGFzeW5jICgpID0+IHsKICBjb25zdCBjb2RlID0gJCgnY29kZScpLnZhbHVlLnJlcGxhY2UoL1xEL2csICcnKTsKICBpZiAoY29kZS5sZW5ndGggIT09IDgpIHsgJCgnc20nKS5pbm5lckhUTUwgPSAnPHNwYW4gY2xhc3M9ImJhZCI+2YPZiNivINin2YTYrNmH2KfYsiA4INij2LHZgtin2YU8L3NwYW4+JzsgcmV0dXJuOyB9CiAgLy8gYSBuZXcgY29kZSBmb3IgdGhpcyBkZXZpY2UgKHRoZSBhcHAgd2FzIHB1dCBiYWNrKTogZXZlcnl0aGluZyBtb3ZlcyB0byBpdCBmaXJzdAogIGlmIChlZGl0aW5nICYmIGNvZGUgIT09IGVkaXRpbmcuY29kZSkgewogICAgaWYgKCFjb25maXJtKGDZhtmC2YQgJHtlZGl0aW5nLm5hbWUgfHwgJ9in2YTYrNmH2KfYsid9INmF2YYg2KfZhNmD2YjYryAke3ByZXR0eShlZGl0aW5nLmNvZGUpfSDZhNmE2YPZiNivINin2YTYrNiv2YrYryAke3ByZXR0eShjb2RlKX3Yn2ApKSByZXR1cm47CiAgICBjb25zdCBtID0gYXdhaXQgYXBpKCdyZWNvZGUnLCB7IGZyb206IGVkaXRpbmcuY29kZSwgdG86IGNvZGUgfSk7CiAgICBpZiAoIW0ub2spIHsgJCgnc20nKS5pbm5lckhUTUwgPSBgPHNwYW4gY2xhc3M9ImJhZCI+JHtlc2MobS5lcnJvcil9PC9zcGFuPmA7IHJldHVybjsgfQogICAgYXdhaXQgbG9hZCgpOyBlZGl0aW5nID0gZGV2cy5maW5kKCh4KSA9PiB4LmNvZGUgPT09IGNvZGUpIHx8IGVkaXRpbmc7CiAgfQogIGNvbnN0IGQgPSBkZXZzLmZpbmQoKHgpID0+IHguY29kZSA9PT0gY29kZSk7CiAgaWYgKCFkPy5oYXNfbG9naW4gJiYgKCEkKCd1JykudmFsdWUgfHwgISQoJ3AnKS52YWx1ZSkpIHsgJCgnc20nKS5pbm5lckhUTUwgPSAnPHNwYW4gY2xhc3M9ImJhZCI+2KfZg9iq2Kgg2KfZhNmK2YjYstixINmI2KfZhNio2KfYs9mI2YjYsdivPC9zcGFuPic7IHJldHVybjsgfQogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ3NhdmUnLCB7IGNvZGUsIG5hbWU6ICQoJ25hbWUnKS52YWx1ZS50cmltKCksIHdlbGNvbWU6ICQoJ3duYW1lJykudmFsdWUudHJpbSgpLCBncnA6ICQoJ2dycCcpLnZhbHVlLnRyaW0oKSwgcGxheWxpc3Q6ICQoJ3BsJykudmFsdWUsIHVzZXI6ICQoJ3UnKS52YWx1ZSwgcGFzczogJCgncCcpLnZhbHVlLCBleHBpcmVzOiAkKCdleCcpLnZhbHVlLCBhY3RpdmU6ICQoJ2FjdCcpLmNsYXNzTGlzdC5jb250YWlucygnb24nKSB9KTsKICBpZiAoIXIub2spIHsgJCgnc20nKS5pbm5lckhUTUwgPSBgPHNwYW4gY2xhc3M9ImJhZCI+JHtlc2Moci5lcnJvcil9PC9zcGFuPmA7IHJldHVybjsgfQogICQoJ3AnKS52YWx1ZSA9ICcnOyBjbG9zZURyYXdlcigpOyBhd2FpdCBsb2FkKCk7IHRvYXN0KCfYp9mG2K3Zgdi4IOKckyDigJQg2K7ZhNmKINin2YTYstio2YjZhiDZitmD2KjYsyBSZWxvYWQnKTsKfTsKJCgnZGVsJykub25jbGljayA9IGFzeW5jICgpID0+IHsKICBpZiAoIWVkaXRpbmcgfHwgIWNvbmZpcm0oYNit2LDZgSDYp9mE2KzZh9in2LIgJHtwcmV0dHkoZWRpdGluZy5jb2RlKX0g2YbZh9in2KbZitin2YvYn2ApKSByZXR1cm47CiAgYXdhaXQgYXBpKCdkZWxldGUnLCB7IGNvZGU6IGVkaXRpbmcuY29kZSB9KTsgY2xvc2VEcmF3ZXIoKTsgYXdhaXQgbG9hZCgpOyB0b2FzdCgn2KfZhtit2LDZgScpOwp9Owppbml0KCk7CnNldEludGVydmFsKCgpID0+IHsgaWYgKCEkKCdhcHAnKS5jbGFzc0xpc3QuY29udGFpbnMoJ2hpZGUnKSAmJiAhJCgnZHJhd2VyJykuY2xhc3NMaXN0LmNvbnRhaW5zKCdvcGVuJykpIGxvYWQoKTsgfSwgMTUwMDApOwo8L3NjcmlwdD48L2JvZHk+PC9odG1sPgo="), (c) => c.charCodeAt(0)));
