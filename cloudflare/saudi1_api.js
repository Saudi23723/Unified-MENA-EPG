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
const CATS_T = {};   // when each playlist's list of groups was last kept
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
    // one code for each device for ever (owner, 24 Dec 2026): the device's own mark (a hash of its Android id) and
    // the code it was opened with, so the app put back after a removal gets that code again
    db.prepare("CREATE TABLE IF NOT EXISTS hw (hw TEXT PRIMARY KEY, code TEXT)"),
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

// ---- typing from the phone (owner, 30 Dec 2026) ----
// The TV shows a code of six letters, as a QR too; the phone opens saudi1tv.uk/t/<code>, and what is written there stands in the
// TV's box at once. It lives ten minutes, and only the TV that asked for it can read it (its own secret). For searching and for
// names: the page itself says that no password belongs here.
const TYPE_MS = 600000, TYPE_ABC = "23456789abcdefghjkmnpqrstuvwxyz";
let typeDone = false;
async function typing(req, env, url, p) {
  const db = env.DB, now = Date.now(), rnd = (n) => [...crypto.getRandomValues(new Uint8Array(n))].map((x) => TYPE_ABC[x % TYPE_ABC.length]).join("");
  if (!typeDone) { await db.prepare("CREATE TABLE IF NOT EXISTS typing (k TEXT PRIMARY KEY, s TEXT, code TEXT, v TEXT, n INTEGER, e INTEGER, t INTEGER)").run(); typeDone = true; }
  if (p === "/api/type" && req.method === "POST") {   // the TV asks for a code
    const b = await req.json().catch(() => ({})), code = String(b.code || "").replace(/\D/g, "");
    const d = code.length === 8 ? await db.prepare("SELECT code FROM devices WHERE code=?").bind(code).first() : null;
    if (!d) return json({ error: "no device" }, 404);
    const k = rnd(6), s = rnd(20), u = "https://saudi1tv.uk/t/" + k;
    await db.batch([db.prepare("DELETE FROM typing WHERE t<? OR code=?").bind(now - TYPE_MS, code), db.prepare("INSERT INTO typing (k, s, code, v, n, e, t) VALUES (?,?,?,?,0,0,?)").bind(k, s, code, String(b.v || "").slice(0, 200), now)]);
    return json({ k, s, u, qr: qr(u) });
  }
  if (p === "/api/type") {   // the TV reads what is written; "off": its box is closed, the code ends
    const k = url.searchParams.get("k") || "", s = url.searchParams.get("s") || "";
    if (url.searchParams.get("off")) { await db.prepare("DELETE FROM typing WHERE k=? AND s=?").bind(k, s).run(); return json({ ok: true }); }
    const r = await db.prepare("SELECT v, n, e FROM typing WHERE k=? AND s=? AND t>?").bind(k, s, now - TYPE_MS).first();
    return r ? json({ v: r.v, n: r.n, e: r.e }) : json({ error: "ended" }, 404);
  }
  const k = p.slice(3).replace(/\/$/, "").toLowerCase(), good = /^[2-9a-z]{6}$/.test(k), r = good ? await db.prepare("SELECT v FROM typing WHERE k=? AND t>?").bind(k, now - TYPE_MS).first() : null;
  if (req.method === "POST") {   // the phone writes
    if (!r) return json({ error: "ended" }, 404);
    const b = await req.json().catch(() => ({}));
    await db.prepare("UPDATE typing SET v=?, e=?, n=n+1 WHERE k=?").bind(String(b.v || "").replace(/[\u0000-\u001f]/g, " ").slice(0, 200), b.e ? 1 : 0, k).run();
    return json({ ok: true });
  }
  return new Response(TYPE_PAGE.replace("/*LIVE*/", r ? "1" : "0").replace("/*WAS*/", r ? JSON.stringify(r.v || "").replace(/</g, "\\u003c") : '""'), { headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store", "X-Robots-Tag": "noindex, nofollow", "Referrer-Policy": "no-referrer" } });
}
const TYPE_PAGE = `<!doctype html><html lang="ar"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover"><title>SAUDI.TV</title><style>
*{box-sizing:border-box}body{margin:0;min-height:100vh;background:#0B1222;color:#fff;font-family:-apple-system,"Segoe UI",Roboto,"Noto Sans Arabic",sans-serif;padding:28px 20px calc(28px + env(safe-area-inset-bottom))}main{max-width:520px;margin:0 auto}h1{font-size:26px;letter-spacing:.06em;margin:0 0 22px}h1 b{color:#00D68F}p{font-size:17px;line-height:1.55;color:#AEB8CA;margin:0 0 16px}
input{width:100%;font-size:22px;padding:17px 18px;border-radius:16px;border:2px solid rgba(255,255,255,.16);background:#16284A;color:#fff;outline:none}input:focus{border-color:#00D68F}button{width:100%;margin-top:14px;font-size:19px;font-weight:700;padding:17px;border:0;border-radius:16px;background:#00D68F;color:#06131F}button.no{background:rgba(255,255,255,.1);color:#fff}small{display:block;margin-top:20px;font-size:14px;line-height:1.55;color:#5E6880}#off{display:none}
.ended #on{display:none}.ended #off{display:block}</style></head><body><main dir="rtl"><h1 dir="ltr">SAUDI<b>.TV</b></h1><div id="on"><p id="a"></p><input id="i" dir="auto" autocomplete="off" autocapitalize="off" spellcheck="false" enterkeyhint="search"><button id="go"></button><button id="no" class="no"></button><small id="n"></small></div><div id="off"><p id="z"></p></div></main><script>
var L=/*LIVE*/,W=/*WAS*/,ar=/^ar/i.test(navigator.language||"ar"),$=function(i){return document.getElementById(i)},T=ar?["اكتب هنا، ويظهر على التلفزيون مباشرة.","تم، ابحث على التلفزيون","مسح","للبحث والأسماء فقط. لا تكتب كلمة سر هنا. تنتهي الصفحة بعد 10 دقائق.","انتهى هذا الرمز. افتح مربع الكتابة على التلفزيون مرة ثانية وامسح الرمز الجديد.","تم ✓"]:["Type here, it shows on the TV at once.","Done, search on the TV","Clear","Only for searching and names. Never type a password here. This page ends after 10 minutes.","This code has ended. Open the box on the TV again and scan the new code.","Done ✓"];
if(!ar){document.querySelector("main").dir="ltr";document.documentElement.lang="en"}$("a").textContent=T[0];$("go").textContent=T[1];$("no").textContent=T[2];$("n").textContent=T[3];$("z").textContent=T[4];
var i=$("i"),t=0,busy=0,more=0;i.value=W;function end(){document.body.className="ended"}if(!L)end();
function send(e){clearTimeout(t);if(busy){more=e?2:Math.max(more,1);return}busy=1;fetch(location.pathname,{method:"POST",body:JSON.stringify({v:i.value,e:e?1:0})}).then(function(r){if(r.status===404)end();busy=0;if(more){var q=more===2;more=0;send(q)}else if(e){$("go").textContent=T[5];setTimeout(function(){$("go").textContent=T[1]},1600)}}).catch(function(){busy=0;setTimeout(function(){send(e)},1500)})}
i.oninput=function(){clearTimeout(t);t=setTimeout(function(){send(0)},180)};i.onkeydown=function(e){if(e.key==="Enter"){e.preventDefault();i.blur();send(1)}};$("go").onclick=function(){i.blur();send(1)};$("no").onclick=function(){i.value="";i.focus();send(0)};if(L)setTimeout(function(){i.focus()},300);
</script></body></html>`;
/** a QR code (version 3, level M: up to 42 letters) as 29 lines of 0 and 1, for the TV to draw */
function qr(text) {
  const N = 29, D = 44, E = 26, by = [...new TextEncoder().encode(text)]; if (by.length > 42) throw new Error("too long");
  let bits = "0100" + by.length.toString(2).padStart(8, "0") + by.map((b) => b.toString(2).padStart(8, "0")).join(""); bits += "0".repeat(Math.min(4, D * 8 - bits.length)); while (bits.length % 8) bits += "0";
  const data = bits.match(/.{8}/g).map((b) => parseInt(b, 2)); for (let i = 0; data.length < D; i++) data.push(i % 2 ? 17 : 236);
  const ex = [], lg = []; for (let i = 0, x = 1; i < 255; i++) { ex[i] = x; lg[x] = i; x <<= 1; if (x > 255) x ^= 285; } const mul = (a, b) => (a && b ? ex[(lg[a] + lg[b]) % 255] : 0);
  let g = [1]; for (let i = 0; i < E; i++) { const n = Array(g.length + 1).fill(0); g.forEach((c, j) => { n[j] ^= c; n[j + 1] ^= mul(c, ex[i]); }); g = n; }
  const r = data.concat(Array(E).fill(0)); for (let i = 0; i < D; i++) { const c = r[i]; if (c) g.forEach((q, j) => { r[i + j] ^= mul(q, c); }); }
  const all = data.concat(r.slice(D)).map((b) => b.toString(2).padStart(8, "0")).join("") + "0000000";
  const m = Array.from({ length: N }, () => Array(N).fill(0)), f = Array.from({ length: N }, () => Array(N).fill(false)), set = (y, x, v) => { if (y >= 0 && x >= 0 && y < N && x < N) { m[y][x] = v ? 1 : 0; f[y][x] = true; } };
  for (const [y, x] of [[0, 0], [0, N - 7], [N - 7, 0]]) for (let i = -1; i < 8; i++) for (let j = -1; j < 8; j++) set(y + i, x + j, i >= 0 && i < 7 && j >= 0 && j < 7 && (i === 0 || i === 6 || j === 0 || j === 6 || (i > 1 && i < 5 && j > 1 && j < 5)));
  for (let i = -2; i < 3; i++) for (let j = -2; j < 3; j++) set(22 + i, 22 + j, Math.max(Math.abs(i), Math.abs(j)) !== 1);
  for (let i = 8; i < N - 8; i++) { set(6, i, i % 2 === 0); set(i, 6, i % 2 === 0); }
  for (let i = 0; i < 9; i++) { if (!f[8][i]) set(8, i, 0); if (!f[i][8]) set(i, 8, 0); if (i < 8) { set(8, N - 1 - i, 0); set(N - 1 - i, 8, 0); } } set(N - 8, 8, 1);
  let k = 0; for (let x = N - 1, up = true; x > 0; x -= 2, up = !up) { if (x === 6) x--; for (let i = 0; i < N; i++) { const y = up ? N - 1 - i : i; for (const c of [x, x - 1]) if (!f[y][c]) m[y][c] = Number(all[k++] || 0); } }
  const MASK = [(y, x) => (y + x) % 2, (y) => y % 2, (y, x) => x % 3, (y, x) => (y + x) % 3, (y, x) => (Math.floor(y / 2) + Math.floor(x / 3)) % 2, (y, x) => ((y * x) % 2) + ((y * x) % 3), (y, x) => (((y * x) % 2) + ((y * x) % 3)) % 2, (y, x) => (((y + x) % 2) + ((y * x) % 3)) % 2];
  let best = null, low = 1e9;
  MASK.forEach((fn, id) => {
    const q = m.map((l, y) => l.map((v, x) => (f[y][x] ? v : v ^ (fn(y, x) === 0 ? 1 : 0))));
    let c = id << 10; for (let i = 4; i >= 0; i--) if (c & (1 << (i + 10))) c ^= 1335 << i; const w = ((id << 10) | c) ^ 21522, bit = (i) => (w >> i) & 1;
    for (let i = 0; i < 15; i++) { if (i < 6) q[i][8] = bit(i); else if (i < 8) q[i + 1][8] = bit(i); else q[N - 15 + i][8] = bit(i); if (i < 8) q[8][N - 1 - i] = bit(i); else if (i < 9) q[8][7] = bit(i); else q[8][14 - i] = bit(i); } q[N - 8][8] = 1;
    let p = 0, dark = 0; for (let y = 0; y < N; y++) for (let x = 0; x < N; x++) { dark += q[y][x]; if (x && y && q[y][x] === q[y - 1][x] && q[y][x] === q[y][x - 1] && q[y][x] === q[y - 1][x - 1]) p += 3; }
    for (const get of [(a, b) => q[a][b], (a, b) => q[b][a]]) for (let a = 0; a < N; a++) { let run = 1; for (let b = 1; b <= N; b++) { if (b < N && get(a, b) === get(a, b - 1)) run++; else { if (run > 4) p += run - 2; run = 1; } } }
    p += Math.floor(Math.abs(dark / (N * N) - 0.5) * 20) * 10; if (p < low) { low = p; best = q; }
  });
  return best.map((l) => l.join(""));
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
    if (p === "/api/type" || p.startsWith("/t/")) return typing(req, env, url, p);   // asked every second: before the rest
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
      // a relay that GitHub refuses for a while answers with an empty list of groups (24 Dec 2026: every group "Other"):
      // the last good one is kept here and given instead; an empty list of channels is said as "not now"
      const act = req.method === "GET" && /\/player_api\.php$/.test(m[3] || "") ? url.searchParams.get("action") : "";
      if (act === "get_live_categories") {
        const t = await r.text(), key = "cats_" + m[2];
        const good = (x) => { try { return JSON.parse(x).some((c) => c.category_name && !/^(9001|91\d\d)$/.test(String(c.category_id))); } catch (e) { return false; } };
        for (const k of ["content-length", "content-encoding"]) out.delete(k);
        if (r.ok && good(t)) {
          if (!(CATS_T[key] > Date.now() - 3600000)) { CATS_T[key] = Date.now(); await env.DB.prepare("INSERT OR REPLACE INTO admin (k,v) VALUES (?,?)").bind(key, t).run(); }
          return new Response(t, { status: 200, headers: out });
        }
        const kept = await env.DB.prepare("SELECT v FROM admin WHERE k=?").bind(key).first();
        out.set("Cache-Control", "no-store"); out.set("Content-Type", J["Content-Type"]);
        return kept ? new Response(kept.v, { status: 200, headers: out }) : new Response("not now", { status: 503, headers: out });
      }
      if (act === "get_live_streams" && !url.searchParams.get("category_id") && r.ok && Number(r.headers.get("content-length") || 99) < 50) return new Response("not now", { status: 503, headers: { "Access-Control-Allow-Origin": "*" } });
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
      const hw = (url.searchParams.get("hw") || "").match(/^[a-f0-9]{32}$/)?.[0] || "";
      const own = hw ? await env.DB.prepare("SELECT h.code FROM hw h JOIN devices d ON d.code=h.code WHERE h.hw=? AND d.login IS NOT NULL").bind(hw).first() : null;
      if (own && own.code !== code) {
        // the app was removed and put back on a device we know: its own code again (never over a code already opened)
        const me = await env.DB.prepare("SELECT login FROM devices WHERE code=?").bind(code).first();
        if (!me || !me.login) {
          await env.DB.prepare("DELETE FROM devices WHERE code=? AND login IS NULL").bind(code).run();
          return json({ status: "moved", code: own.code });
        }
      }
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
      if (hw && d.login && (!own || own.code !== code)) await env.DB.prepare("INSERT OR REPLACE INTO hw (hw, code) VALUES (?,?)").bind(hw, code).run();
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
      // all items in one statement (owner, 24 Dec 2026: favorites did not travel): the free plan allows 50 queries per
      // request, so one query per item refused the whole request of a device with more than that waiting
      const rows = [];
      for (const it of items) {
        const k = String(it.k || "").slice(0, 300);
        if (!k) continue;
        const t = Math.min(Number(it.t) || 0, now + 60000);   // a device clock far ahead cannot win for ever
        const v = it.v === null || it.v === undefined ? null : String(it.v);
        if (v && v.length > 200000) continue;   // never cut: half an item is a broken one
        rows.push([k, t, v]);
      }
      const put = (part) => env.DB.prepare("INSERT INTO sync_kv (name, k, t, v, at) SELECT ?1, json_extract(value,'$[0]'), json_extract(value,'$[1]'), json_extract(value,'$[2]'), ?2 FROM json_each(?3) WHERE true ON CONFLICT(name, k) DO UPDATE SET t=excluded.t, v=excluded.v, at=excluded.at WHERE excluded.t > sync_kv.t")
        .bind(nm, now, JSON.stringify(part)).run();
      let part = [], size = 0;
      for (const r of rows) {
        const n = r[0].length + (r[2] || "").length;
        if (part.length && size + n > 400000) { await put(part); part = []; size = 0; }
        part.push(r); size += n;
      }
      if (part.length) await put(part);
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
      const types = { html: "text/html; charset=utf-8", json: "application/manifest+json", png: "image/png", js: "text/javascript", mp4: "video/mp4", jpg: "image/jpeg" };
      const ext = f.split(".").pop();
      if (!/^[a-z0-9_-]+\.[a-z0-9]+$/.test(f) || !types[ext]) return new Response("not found", { status: 404 });
      // the welcome film of the TV app (owner, 28 Dec 2026): a TV's player asks for a film piece by piece
      if (ext === "mp4") {
        const h = {}, rg = req.headers.get("Range"); if (rg) h.Range = rg;
        const m = await fetch("https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/main/ios/" + f + url.search, { headers: h, cf: { cacheTtl: 86400, cacheEverything: true } });
        if (!m.ok) return new Response("not found", { status: 404 });
        const o = new Headers({ "Content-Type": "video/mp4", "Accept-Ranges": "bytes", "Cache-Control": "public, max-age=86400", "Access-Control-Allow-Origin": "*", "X-Robots-Tag": "noindex, nofollow" });
        for (const k of ["content-length", "content-range", "etag"]) if (m.headers.get(k)) o.set(k, m.headers.get(k));
        return new Response(m.body, { status: m.status, headers: o });
      }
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
        if (!/^\d{8}$/.test(code)) return json({error:"رمز الجهاز غير صالح"},400);
        if (b.remove === true) {
          await env.DB.prepare("DELETE FROM cams WHERE code=?").bind(code).run();
          return json({ ok: true });
        }
        const old = await env.DB.prepare("SELECT conf FROM cams WHERE code=?").bind(code).first();
        const prev = old ? await open(env, old.conf) : {};
        const mode = b.mode || (b.host ? "direct" : "cloud");
        const keep = mode === "keep";
        if (!["keep","cloud","direct"].includes(mode) || (keep && !old))
          return json({error:"اختر طريقة الاتصال"},400);
        const sn = keep ? prev.sn || "" : mode === "cloud" ? String(b.sn || "")
          .replace(/[\s\p{Cf}]/gu,"").replace(/[٠-٩۰-۹]/g, d => String(d.charCodeAt(0) & 15)).replace(/[a-z]/g, c => c.toUpperCase()) : "";
        const host = keep ? prev.host || "" : mode === "direct" ? String(b.host || "").trim() : "";
        if (!keep && mode === "cloud" && !/^[A-Z0-9]{8,32}$/.test(sn)) return json({error:"راجع الرقم التسلسلي SN"},400);
        if (!keep && mode === "direct" && !/^[A-Za-z0-9.-]{3,80}$/.test(host)) return json({error:"أدخل IP أو اسم المضيف فقط"},400);
        const ch = Number(b.ch || prev.ch || 4);
        const rport = Number(keep ? prev.rport || 554 : host && b.rport || 554);
        if (!Number.isInteger(ch) || ch < 1 || ch > 64 || !Number.isInteger(rport) || rport < 1 || rport > 65535)
          return json({error:"راجع عدد القنوات ومنفذ RTSP"},400);
        const user = String(b.user || "").trim() || prev.user || "admin";
        const same = user === prev.user && (keep || (host ? host === prev.host && rport === prev.rport : !prev.host && sn === prev.sn && prev.cloud !== "amcrest"));
        const conf = {sn,host,user,ch,rport,pass:String(b.pass || "") || (same ? prev.pass : ""),
          cloud:keep ? prev.cloud || "easy4ip" : "easy4ip", wport:keep || host === prev.host ? prev.wport || 80 : 80};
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
const PAGE = new TextDecoder().decode(Uint8Array.from(atob("PCFkb2N0eXBlIGh0bWw+PGh0bWwgbGFuZz0iYXIiIGRpcj0icnRsIj48aGVhZD48bWV0YSBjaGFyc2V0PSJ1dGYtOCI+PG1ldGEgbmFtZT0idmlld3BvcnQiIGNvbnRlbnQ9IndpZHRoPWRldmljZS13aWR0aCxpbml0aWFsLXNjYWxlPTEiPgo8dGl0bGU+U0FVREkuVFYgwrcg2YTZiNit2Kkg2KfZhNil2K/Yp9ix2Kk8L3RpdGxlPgo8c3R5bGU+Cjpyb290ey0tYmc6IzA5MGMxMjstLXA6IzEyMTcyMjstLXAyOiMxOTIwMmU7LS1wMzojMjIyYjNkOy0tbGluZTojMjMyYzNlOy0tdDojZjJmNGY4Oy0tdDI6IzlhYTNiNTstLXQzOiM2Yjc0ODg7LS1hOiMwMGQ2OGY7LS1hMjojMDBiMzc3Oy0tcjojZmY0ZDVlOy0teTojZmZiMDIwOy0tYjojNGRhM2ZmOy0tc2g6MCAxMHB4IDMwcHggcmdiYSgwLDAsMCwuMzUpfQoqe2JveC1zaXppbmc6Ym9yZGVyLWJveH1odG1sLGJvZHl7aGVpZ2h0OjEwMCV9CmJvZHl7bWFyZ2luOjA7YmFja2dyb3VuZDpyYWRpYWwtZ3JhZGllbnQoMTIwMHB4IDYwMHB4IGF0IDEwMCUgLTEwJSwjMGYyYTIwIDAsdHJhbnNwYXJlbnQgNjAlKSx2YXIoLS1iZyk7Y29sb3I6dmFyKC0tdCk7Zm9udDoxNXB4LzEuNTUgc3lzdGVtLXVpLC1hcHBsZS1zeXN0ZW0sIlNlZ29lIFVJIixUYWhvbWEsc2Fucy1zZXJpZn0KYXtjb2xvcjppbmhlcml0fS5oaWRle2Rpc3BsYXk6bm9uZSFpbXBvcnRhbnR9Lm11dGVke2NvbG9yOnZhcigtLXQyKX0uY29kZXtmb250LWZhbWlseTp1aS1tb25vc3BhY2UsTWVubG8sbW9ub3NwYWNlO2xldHRlci1zcGFjaW5nOjEuNXB4O2RpcmVjdGlvbjpsdHI7ZGlzcGxheTppbmxpbmUtYmxvY2s7d2hpdGUtc3BhY2U6bm93cmFwfQouc2hlbGx7ZGlzcGxheTpncmlkO2dyaWQtdGVtcGxhdGUtY29sdW1uczoyNDBweCAxZnI7bWluLWhlaWdodDoxMDB2aH0KYXNpZGV7YmFja2dyb3VuZDpyZ2JhKDE4LDIzLDM0LC44NSk7YmFja2Ryb3AtZmlsdGVyOmJsdXIoMTBweCk7Ym9yZGVyLWxlZnQ6MXB4IHNvbGlkIHZhcigtLWxpbmUpO3BhZGRpbmc6MjJweCAxNHB4O3Bvc2l0aW9uOnN0aWNreTt0b3A6MDtoZWlnaHQ6MTAwdmg7ZGlzcGxheTpmbGV4O2ZsZXgtZGlyZWN0aW9uOmNvbHVtbjtnYXA6NnB4fQouYnJhbmR7Zm9udC1zaXplOjI0cHg7Zm9udC13ZWlnaHQ6ODAwO2xldHRlci1zcGFjaW5nOi41cHg7cGFkZGluZzo0cHggMTBweCAxOHB4O2RpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpyaWdodH0uYnJhbmQgYntjb2xvcjp2YXIoLS1hKX0KLm5hdntkaXNwbGF5OmZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2dhcDoxMHB4O3BhZGRpbmc6MTFweCAxMnB4O2JvcmRlci1yYWRpdXM6MTJweDtjb2xvcjp2YXIoLS10Mik7Y3Vyc29yOnBvaW50ZXI7Zm9udC13ZWlnaHQ6NjAwO2JvcmRlcjowO2JhY2tncm91bmQ6bm9uZTt3aWR0aDoxMDAlO3RleHQtYWxpZ246cmlnaHQ7Zm9udC1zaXplOjE1cHh9Ci5uYXY6aG92ZXJ7YmFja2dyb3VuZDp2YXIoLS1wMik7Y29sb3I6dmFyKC0tdCl9Lm5hdi5vbntiYWNrZ3JvdW5kOmxpbmVhci1ncmFkaWVudCg5MGRlZyx0cmFuc3BhcmVudCxyZ2JhKDAsMjE0LDE0MywuMTYpKTtjb2xvcjp2YXIoLS10KTtib3gtc2hhZG93Omluc2V0IC0zcHggMCAwIHZhcigtLWEpfQoubmF2IC5pY3t3aWR0aDoyMnB4O3RleHQtYWxpZ246Y2VudGVyfS5zcGFjZXJ7ZmxleDoxfQptYWlue3BhZGRpbmc6MjZweCAzMHB4IDYwcHg7bWF4LXdpZHRoOjEyNDBweDt3aWR0aDoxMDAlfQoudG9we2Rpc3BsYXk6ZmxleDthbGlnbi1pdGVtczpjZW50ZXI7anVzdGlmeS1jb250ZW50OnNwYWNlLWJldHdlZW47Z2FwOjE0cHg7bWFyZ2luLWJvdHRvbToyMnB4O2ZsZXgtd3JhcDp3cmFwfQpoMXttYXJnaW46MDtmb250LXNpemU6MjZweH1oMnttYXJnaW46MCAwIDRweDtmb250LXNpemU6MThweH0uc3Vie2NvbG9yOnZhcigtLXQyKTttYXJnaW46MnB4IDAgMH0KLmJ0bntiYWNrZ3JvdW5kOnZhcigtLWEpO2NvbG9yOiMwMzE0MGM7Ym9yZGVyOjA7Ym9yZGVyLXJhZGl1czoxMXB4O3BhZGRpbmc6MTFweCAxOHB4O2ZvbnQtd2VpZ2h0OjgwMDtmb250LXNpemU6MTQuNXB4O2N1cnNvcjpwb2ludGVyO2Rpc3BsYXk6aW5saW5lLWZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2dhcDo4cHg7dHJhbnNpdGlvbjouMTVzfQouYnRuOmhvdmVye2JhY2tncm91bmQ6dmFyKC0tYTIpfS5idG4uZ2hvc3R7YmFja2dyb3VuZDp2YXIoLS1wMik7Y29sb3I6dmFyKC0tdCk7Ym9yZGVyOjFweCBzb2xpZCB2YXIoLS1saW5lKX0uYnRuLmdob3N0OmhvdmVye2JhY2tncm91bmQ6dmFyKC0tcDMpfQouYnRuLnJlZHtiYWNrZ3JvdW5kOnJnYmEoMjU1LDc3LDk0LC4xNCk7Y29sb3I6dmFyKC0tcik7Ym9yZGVyOjFweCBzb2xpZCByZ2JhKDI1NSw3Nyw5NCwuMzUpfS5idG4uc217cGFkZGluZzo3cHggMTJweDtmb250LXNpemU6MTNweDtib3JkZXItcmFkaXVzOjlweH0KLnN0YXRze2Rpc3BsYXk6Z3JpZDtncmlkLXRlbXBsYXRlLWNvbHVtbnM6cmVwZWF0KGF1dG8tZml0LG1pbm1heCgxMzhweCwxZnIpKTtnYXA6MTRweDttYXJnaW4tYm90dG9tOjIycHh9Ci5zdGF0e2JhY2tncm91bmQ6bGluZWFyLWdyYWRpZW50KDE4MGRlZyx2YXIoLS1wMiksdmFyKC0tcCkpO2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7Ym9yZGVyLXJhZGl1czoxNnB4O3BhZGRpbmc6MTZweCAxOHB4O2JveC1zaGFkb3c6dmFyKC0tc2gpO2N1cnNvcjpwb2ludGVyO3RyYW5zaXRpb246LjE1c30KLnN0YXQ6aG92ZXJ7dHJhbnNmb3JtOnRyYW5zbGF0ZVkoLTJweCk7Ym9yZGVyLWNvbG9yOiMyZjNhNTJ9Ci5zdGF0IC5ue2ZvbnQtc2l6ZTozMHB4O2ZvbnQtd2VpZ2h0OjgwMDttYXJnaW4tdG9wOjRweH0uc3RhdCAubHtjb2xvcjp2YXIoLS10Mik7Zm9udC1zaXplOjEzcHg7ZGlzcGxheTpmbGV4O2FsaWduLWl0ZW1zOmNlbnRlcjtnYXA6N3B4fQouZG90e3dpZHRoOjlweDtoZWlnaHQ6OXB4O2JvcmRlci1yYWRpdXM6NTAlO2Rpc3BsYXk6aW5saW5lLWJsb2NrfQouY2FyZHtiYWNrZ3JvdW5kOnZhcigtLXApO2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7Ym9yZGVyLXJhZGl1czoxOHB4O2JveC1zaGFkb3c6dmFyKC0tc2gpfQouY2FyZC1oe2Rpc3BsYXk6ZmxleDthbGlnbi1pdGVtczpjZW50ZXI7anVzdGlmeS1jb250ZW50OnNwYWNlLWJldHdlZW47Z2FwOjEycHg7cGFkZGluZzoxNnB4IDE4cHg7Ym9yZGVyLWJvdHRvbToxcHggc29saWQgdmFyKC0tbGluZSk7ZmxleC13cmFwOndyYXB9Ci50b29sc3tkaXNwbGF5OmZsZXg7Z2FwOjhweDtmbGV4LXdyYXA6d3JhcDthbGlnbi1pdGVtczpjZW50ZXJ9Ci5zZWFyY2h7YmFja2dyb3VuZDp2YXIoLS1wMik7Ym9yZGVyOjFweCBzb2xpZCB2YXIoLS1saW5lKTtib3JkZXItcmFkaXVzOjExcHg7cGFkZGluZzo5cHggMTJweDtjb2xvcjp2YXIoLS10KTttaW4td2lkdGg6MjQwcHg7Zm9udC1zaXplOjE0cHh9Ci5jaGlwe2JhY2tncm91bmQ6dmFyKC0tcDIpO2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7Y29sb3I6dmFyKC0tdDIpO2JvcmRlci1yYWRpdXM6OTlweDtwYWRkaW5nOjZweCAxM3B4O2ZvbnQtc2l6ZToxM3B4O2N1cnNvcjpwb2ludGVyO2ZvbnQtd2VpZ2h0OjYwMH0KLmNoaXAub257YmFja2dyb3VuZDpyZ2JhKDAsMjE0LDE0MywuMTQpO2JvcmRlci1jb2xvcjpyZ2JhKDAsMjE0LDE0MywuNSk7Y29sb3I6dmFyKC0tYSl9Ci53cmFwe292ZXJmbG93LXg6YXV0b310YWJsZXt3aWR0aDoxMDAlO2JvcmRlci1jb2xsYXBzZTpjb2xsYXBzZX0KdGgsdGR7dGV4dC1hbGlnbjpyaWdodDtwYWRkaW5nOjEycHggMTRweDtib3JkZXItYm90dG9tOjFweCBzb2xpZCB2YXIoLS1saW5lKTtmb250LXNpemU6MTRweDt2ZXJ0aWNhbC1hbGlnbjptaWRkbGV9CnRoe2NvbG9yOnZhcigtLXQzKTtmb250LXdlaWdodDo3MDA7Zm9udC1zaXplOjEycHg7dGV4dC10cmFuc2Zvcm06dXBwZXJjYXNlO2xldHRlci1zcGFjaW5nOi41cHh9CnRib2R5IHRye3RyYW5zaXRpb246LjEycztjdXJzb3I6cG9pbnRlcn10Ym9keSB0cjpob3ZlcntiYWNrZ3JvdW5kOnJnYmEoMjU1LDI1NSwyNTUsLjAyNSl9Ci53aG8gYntkaXNwbGF5OmJsb2NrfS53aG8gc21hbGx7Y29sb3I6dmFyKC0tdDMpfQoudGFne2Rpc3BsYXk6aW5saW5lLWZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2dhcDo2cHg7cGFkZGluZzozcHggMTBweDtib3JkZXItcmFkaXVzOjk5cHg7Zm9udC1zaXplOjEycHg7YmFja2dyb3VuZDp2YXIoLS1wMyk7bWFyZ2luOjJweCAwIDJweCA0cHg7Zm9udC13ZWlnaHQ6NjAwfQouc3R7ZGlzcGxheTppbmxpbmUtZmxleDthbGlnbi1pdGVtczpjZW50ZXI7Z2FwOjdweDtmb250LXdlaWdodDo3MDA7Zm9udC1zaXplOjEzcHh9Ci5zLW9ue2NvbG9yOnZhcigtLWEpfS5zLXdhaXR7Y29sb3I6dmFyKC0tYil9LnMtZXhwe2NvbG9yOnZhcigtLXIpfS5zLW9mZntjb2xvcjp2YXIoLS10Myl9LnMtc29vbntjb2xvcjp2YXIoLS15KX0KLm9ubGluZXt3aWR0aDo4cHg7aGVpZ2h0OjhweDtib3JkZXItcmFkaXVzOjUwJTtiYWNrZ3JvdW5kOnZhcigtLWEpO2JveC1zaGFkb3c6MCAwIDAgNHB4IHJnYmEoMCwyMTQsMTQzLC4xOCk7ZGlzcGxheTppbmxpbmUtYmxvY2t9Ci5lbXB0eXtwYWRkaW5nOjQwcHg7dGV4dC1hbGlnbjpjZW50ZXI7Y29sb3I6dmFyKC0tdDIpfQovKiBkcmF3ZXIgKi8KLnNjcmlte3Bvc2l0aW9uOmZpeGVkO2luc2V0OjA7YmFja2dyb3VuZDpyZ2JhKDAsMCwwLC41NSk7YmFja2Ryb3AtZmlsdGVyOmJsdXIoMnB4KTt6LWluZGV4OjIwO29wYWNpdHk6MDtwb2ludGVyLWV2ZW50czpub25lO3RyYW5zaXRpb246LjJzfQouc2NyaW0ub3BlbntvcGFjaXR5OjE7cG9pbnRlci1ldmVudHM6YXV0b30KLmRyYXdlcntwb3NpdGlvbjpmaXhlZDt0b3A6MDtib3R0b206MDtsZWZ0OjA7d2lkdGg6bWluKDUyMHB4LDEwMCUpO2JhY2tncm91bmQ6dmFyKC0tcCk7Ym9yZGVyLXJpZ2h0OjFweCBzb2xpZCB2YXIoLS1saW5lKTt6LWluZGV4OjIxO3RyYW5zZm9ybTp0cmFuc2xhdGVYKC0xMDAlKTt0cmFuc2l0aW9uOi4yNXMgY3ViaWMtYmV6aWVyKC4yLC44LC4yLDEpO2Rpc3BsYXk6ZmxleDtmbGV4LWRpcmVjdGlvbjpjb2x1bW47Ym94LXNoYWRvdzp2YXIoLS1zaCl9Ci5kcmF3ZXIub3Blbnt0cmFuc2Zvcm06bm9uZX0KLmRoe3BhZGRpbmc6MjBweCAyMnB4O2JvcmRlci1ib3R0b206MXB4IHNvbGlkIHZhcigtLWxpbmUpO2Rpc3BsYXk6ZmxleDtqdXN0aWZ5LWNvbnRlbnQ6c3BhY2UtYmV0d2VlbjthbGlnbi1pdGVtczpjZW50ZXJ9Ci5kYntwYWRkaW5nOjZweCAyMnB4IDIycHg7b3ZlcmZsb3c6YXV0bztmbGV4OjE7bWluLWhlaWdodDowfS5kZntwYWRkaW5nOjE2cHggMjJweDtib3JkZXItdG9wOjFweCBzb2xpZCB2YXIoLS1saW5lKTtkaXNwbGF5OmZsZXg7Z2FwOjEwcHg7ZmxleC13cmFwOndyYXB9Ci5zZWN7bWFyZ2luLXRvcDoyMHB4O3BhZGRpbmc6MTZweDtib3JkZXI6MXB4IHNvbGlkIHZhcigtLWxpbmUpO2JvcmRlci1yYWRpdXM6MTRweDtiYWNrZ3JvdW5kOnZhcigtLXAyKX0KLnNlYyBoM3ttYXJnaW46MCAwIDRweDtmb250LXNpemU6MTRweDtjb2xvcjp2YXIoLS1hKTtkaXNwbGF5OmZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2dhcDo4cHh9CmxhYmVse2Rpc3BsYXk6YmxvY2s7Y29sb3I6dmFyKC0tdDIpO2ZvbnQtc2l6ZToxMi41cHg7bWFyZ2luOjEycHggMCA1cHg7Zm9udC13ZWlnaHQ6NjAwfQppbnB1dCxzZWxlY3R7d2lkdGg6MTAwJTtiYWNrZ3JvdW5kOnZhcigtLWJnKTtjb2xvcjp2YXIoLS10KTtib3JkZXI6MXB4IHNvbGlkIHZhcigtLWxpbmUpO2JvcmRlci1yYWRpdXM6MTBweDtwYWRkaW5nOjExcHggMTJweDtmb250LXNpemU6MTVweH0KaW5wdXQ6Zm9jdXMsc2VsZWN0OmZvY3Vze291dGxpbmU6MnB4IHNvbGlkIHZhcigtLWEpO2JvcmRlci1jb2xvcjp0cmFuc3BhcmVudH0KLmdyaWQye2Rpc3BsYXk6Z3JpZDtncmlkLXRlbXBsYXRlLWNvbHVtbnM6MWZyIDFmcjtnYXA6MTBweH0ucXVpY2t7ZGlzcGxheTpmbGV4O2dhcDo2cHg7bWFyZ2luLXRvcDo4cHg7ZmxleC13cmFwOndyYXB9Ci54bHtkaXNwbGF5OmZsZXg7YWxpZ24taXRlbXM6Y2VudGVyO2p1c3RpZnktY29udGVudDpzcGFjZS1iZXR3ZWVuO3BhZGRpbmc6OXB4IDEycHg7Ym9yZGVyOjFweCBzb2xpZCB2YXIoLS1saW5lKTtib3JkZXItcmFkaXVzOjEwcHg7bWFyZ2luLXRvcDo4cHg7YmFja2dyb3VuZDp2YXIoLS1iZyl9Ci5tc2d7bWluLWhlaWdodDoyMnB4O21hcmdpbi10b3A6MTBweDtmb250LXdlaWdodDo2MDB9Lm9re2NvbG9yOnZhcigtLWEpfS5iYWR7Y29sb3I6dmFyKC0tcil9Ci5zd2l0Y2h7ZGlzcGxheTpmbGV4O2FsaWduLWl0ZW1zOmNlbnRlcjtqdXN0aWZ5LWNvbnRlbnQ6c3BhY2UtYmV0d2VlbjttYXJnaW4tdG9wOjEycHh9Ci50Z3twb3NpdGlvbjpyZWxhdGl2ZTt3aWR0aDo0NnB4O2hlaWdodDoyNnB4O2JhY2tncm91bmQ6dmFyKC0tcDMpO2JvcmRlci1yYWRpdXM6OTlweDtjdXJzb3I6cG9pbnRlcjt0cmFuc2l0aW9uOi4ycztib3JkZXI6MH0KLnRnOjphZnRlcntjb250ZW50OiIiO3Bvc2l0aW9uOmFic29sdXRlO3RvcDozcHg7cmlnaHQ6M3B4O3dpZHRoOjIwcHg7aGVpZ2h0OjIwcHg7Ym9yZGVyLXJhZGl1czo1MCU7YmFja2dyb3VuZDojZmZmO3RyYW5zaXRpb246LjJzfQoudGcub257YmFja2dyb3VuZDp2YXIoLS1hKX0udGcub246OmFmdGVye3JpZ2h0OjIzcHh9Ci5sb2dpbnttYXgtd2lkdGg6NDIwcHg7bWFyZ2luOjEydmggYXV0bztwYWRkaW5nOjI4cHh9Ci50b2FzdHtwb3NpdGlvbjpmaXhlZDtib3R0b206MjJweDtsZWZ0OjUwJTt0cmFuc2Zvcm06dHJhbnNsYXRlWCgtNTAlKSB0cmFuc2xhdGVZKDMwcHgpO2JhY2tncm91bmQ6dmFyKC0tcDMpO2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7cGFkZGluZzoxMnB4IDE4cHg7Ym9yZGVyLXJhZGl1czoxMnB4O29wYWNpdHk6MDt0cmFuc2l0aW9uOi4yNXM7ei1pbmRleDo0MDtmb250LXdlaWdodDo2MDB9Ci50b2FzdC5zaG93e29wYWNpdHk6MTt0cmFuc2Zvcm06dHJhbnNsYXRlWCgtNTAlKX0KLmhlbHB7ZGlzcGxheTpncmlkO2dyaWQtdGVtcGxhdGUtY29sdW1uczpyZXBlYXQoYXV0by1maXQsbWlubWF4KDI2MHB4LDFmcikpO2dhcDoxNHB4fQouaGVscCAuY2FyZHtwYWRkaW5nOjE4cHh9LmhlbHAgb2x7bWFyZ2luOjhweCAwIDA7cGFkZGluZy1pbmxpbmUtc3RhcnQ6MjBweDtjb2xvcjp2YXIoLS10Mil9Ci5waWxse2ZvbnQtc2l6ZToxMXB4O3BhZGRpbmc6MnB4IDhweDtib3JkZXItcmFkaXVzOjk5cHg7YmFja2dyb3VuZDp2YXIoLS1wMyk7Y29sb3I6dmFyKC0tdDIpfQpAbWVkaWEgKG1heC13aWR0aDo4MjBweCl7LnNoZWxse2dyaWQtdGVtcGxhdGUtY29sdW1uczoxZnJ9YXNpZGV7cG9zaXRpb246c3RhdGljO2hlaWdodDphdXRvO2ZsZXgtZGlyZWN0aW9uOnJvdztvdmVyZmxvdy14OmF1dG87cGFkZGluZzoxMHB4O2JvcmRlcjowO2JvcmRlci1ib3R0b206MXB4IHNvbGlkIHZhcigtLWxpbmUpfQogLmJyYW5ke3BhZGRpbmc6NnB4IDEwcHh9Lm5hdnt3aWR0aDphdXRvO3doaXRlLXNwYWNlOm5vd3JhcH0uc3BhY2Vye2Rpc3BsYXk6bm9uZX1tYWlue3BhZGRpbmc6MThweCAxNHB4fS5zZWFyY2h7bWluLXdpZHRoOjA7ZmxleDoxfQogLmhpZGUtbXtkaXNwbGF5Om5vbmV9dGgsdGR7cGFkZGluZzoxMHB4IDhweH1bZGF0YS1tXXtkaXNwbGF5OmJsb2NrfQogYXNpZGV7cG9zaXRpb246c3RpY2t5O3RvcDowO3otaW5kZXg6MTU7YmFja2dyb3VuZDpyZ2JhKDE0LDE4LDI3LC45Nyk7LXdlYmtpdC1vdmVyZmxvdy1zY3JvbGxpbmc6dG91Y2g7c2Nyb2xsYmFyLXdpZHRoOm5vbmV9YXNpZGU6Oi13ZWJraXQtc2Nyb2xsYmFye2Rpc3BsYXk6bm9uZX0KIC5zdGF0c3tncmlkLXRlbXBsYXRlLWNvbHVtbnM6cmVwZWF0KDIsbWlubWF4KDAsMWZyKSk7Z2FwOjEwcHh9LnN0YXR7cGFkZGluZzoxMnB4IDE0cHg7Ym9yZGVyLXJhZGl1czoxNHB4fS5zdGF0IC5ue2ZvbnQtc2l6ZToyNHB4fQogaDF7Zm9udC1zaXplOjIycHh9LnRvcHttYXJnaW4tYm90dG9tOjE0cHh9LmNhcmR7Ym9yZGVyLXJhZGl1czoxNHB4O21hcmdpbi1ib3R0b206MTRweH0uY2FyZC1oe3BhZGRpbmc6MTJweH0uc2VhcmNoe21pbi13aWR0aDowO3dpZHRoOjEwMCV9CiAuZ3NlbHttaW4td2lkdGg6MDt3aWR0aDoxMDAlfS5kaHtwYWRkaW5nOjE0cHggMTZweH0uZGJ7cGFkZGluZzo0cHggMTRweCAxNnB4fS5kZntwYWRkaW5nOjEycHggMTRweH0uc2Vje3BhZGRpbmc6MTJweH0KIC5ncmlkMntncmlkLXRlbXBsYXRlLWNvbHVtbnM6MWZyfS50b2FzdHt3aWR0aDpjYWxjKDEwMCUgLSAzMnB4KTt0ZXh0LWFsaWduOmNlbnRlcn1pbnB1dCxzZWxlY3QsdGV4dGFyZWF7Zm9udC1zaXplOjE2cHh9CiAvKiBldmVyeSB0YWIgb24gdGhlIHBob25lIGF0IG9uY2UsIG5vIHNpZGV3YXlzIHNjcm9sbGluZyAob3duZXIsIDkgRGVjIDIwMjY6ICJ0aGUgYXBwIGRvZXNuJ3QgZmVlbCByaWdodCBvbiBhIHBob25lIikgKi8KIGFzaWRle2Rpc3BsYXk6Z3JpZDtncmlkLXRlbXBsYXRlLWNvbHVtbnM6cmVwZWF0KDQsbWlubWF4KDAsMWZyKSk7Z2FwOjZweDtvdmVyZmxvdzp2aXNpYmxlO3BhZGRpbmc6OHB4fQogYXNpZGUgLmJyYW5kLGFzaWRlIC5zcGFjZXJ7ZGlzcGxheTpub25lfQogYXNpZGUgLm5hdntkaXNwbGF5OmZsZXg7ZmxleC1kaXJlY3Rpb246Y29sdW1uO2FsaWduLWl0ZW1zOmNlbnRlcjtqdXN0aWZ5LWNvbnRlbnQ6Y2VudGVyO2dhcDozcHg7cGFkZGluZzo4cHggNHB4O2ZvbnQtc2l6ZToxMS41cHg7bGluZS1oZWlnaHQ6MS4yO3doaXRlLXNwYWNlOm5vcm1hbDt0ZXh0LWFsaWduOmNlbnRlcjttaW4taGVpZ2h0OjU0cHg7Ym9yZGVyLXJhZGl1czoxMnB4fQogYXNpZGUgLm5hdiAuaWN7Zm9udC1zaXplOjE3cHg7bWFyZ2luOjB9fQoubm93b24sLm5vd29mZntkaXNwbGF5OmJsb2NrO21hcmdpbi10b3A6NHB4O2ZvbnQtc2l6ZToxMnB4O2xpbmUtaGVpZ2h0OjEuNTt3aGl0ZS1zcGFjZTpub3JtYWx9Lm5vd29ue2NvbG9yOnZhcigtLWEpfS5ub3dvZmZ7Y29sb3I6dmFyKC0tdDMpfS53aGVyZXtkaXNwbGF5OmJsb2NrO21hcmdpbi10b3A6MnB4fS52cG5vbntjb2xvcjojMmU5ZDViO2ZvbnQtd2VpZ2h0OjYwMH0KW2RhdGEtbV17ZGlzcGxheTpub25lfQovKiBwaG9uZSAob3duZXIsIDggRGVjIDIwMjY6ICJjb21wYXRpYmxlIHdpdGggdGhlIHBob25lLCB3aXRob3V0IGFueSBpc3N1ZSIpOiBub3RoaW5nIHdpZGVyIHRoYW4gdGhlIHNjcmVlbiAqLwptYWluLC5jYXJkLC5zZWMsLmRyYXdlciwuZGJ7bWluLXdpZHRoOjB9dGQgc21hbGwsLm11dGVkLC5wcm9nIHB7b3ZlcmZsb3ctd3JhcDphbnl3aGVyZX10ZCAuY29kZSwua3YgLmNvZGV7d2hpdGUtc3BhY2U6bm9ybWFsO3dvcmQtYnJlYWs6YnJlYWstYWxsfQoucGljayBidXR0b257ZmxleC13cmFwOndyYXA7dGV4dC1hbGlnbjpsZWZ0fWltZyx2aWRlb3ttYXgtd2lkdGg6MTAwJX10ZXh0YXJlYXttYXgtd2lkdGg6MTAwJX0KLmdzZWx7d2lkdGg6YXV0bzttaW4td2lkdGg6MjIwcHg7bWF4LXdpZHRoOjEwMCU7cGFkZGluZzo4cHggMTJweDtmb250LXNpemU6MTRweH0KLnRte2ZvbnQtZmFtaWx5OnVpLW1vbm9zcGFjZSxNZW5sbyxtb25vc3BhY2U7ZGlyZWN0aW9uOmx0cjtkaXNwbGF5OmlubGluZS1ibG9jaztjb2xvcjp2YXIoLS10Mik7Zm9udC1zaXplOjEycHh9Ci5wcm9ne3BhZGRpbmc6MTJweCAxNHB4O2JvcmRlcjoxcHggc29saWQgdmFyKC0tbGluZSk7Ym9yZGVyLXJhZGl1czoxMnB4O2JhY2tncm91bmQ6dmFyKC0tYmcpO21hcmdpbi10b3A6OHB4fS5wcm9nIGJ7ZGlzcGxheTpibG9jazttYXJnaW46MnB4IDB9Ci5wcm9nIHB7bWFyZ2luOjZweCAwIDA7Y29sb3I6dmFyKC0tdDIpO2ZvbnQtc2l6ZToxMy41cHg7bGluZS1oZWlnaHQ6MS43O3doaXRlLXNwYWNlOnByZS13cmFwfQoucGlja3ttYXgtaGVpZ2h0OjMyMHB4O292ZXJmbG93OmF1dG87bWFyZ2luLXRvcDo4cHg7Ym9yZGVyOjFweCBzb2xpZCB2YXIoLS1saW5lKTtib3JkZXItcmFkaXVzOjEycHh9Ci5waWNrIGJ1dHRvbntkaXNwbGF5OmZsZXg7anVzdGlmeS1jb250ZW50OnNwYWNlLWJldHdlZW47Z2FwOjEwcHg7d2lkdGg6MTAwJTtwYWRkaW5nOjEwcHggMTJweDtiYWNrZ3JvdW5kOm5vbmU7Ym9yZGVyOjA7Ym9yZGVyLWJvdHRvbToxcHggc29saWQgdmFyKC0tbGluZSk7Y29sb3I6dmFyKC0tdCk7Y3Vyc29yOnBvaW50ZXI7dGV4dC1hbGlnbjpsZWZ0O2ZvbnQtc2l6ZToxMy41cHh9Ci5waWNrIGJ1dHRvbjpob3ZlciwucGljayBidXR0b24ub257YmFja2dyb3VuZDpyZ2JhKDAsMjE0LDE0MywuMTIpfS5waWNrIC5jb2Rle2ZvbnQtc2l6ZToxMi41cHg7bGV0dGVyLXNwYWNpbmc6LjNweDt3aGl0ZS1zcGFjZTpub3JtYWw7d29yZC1icmVhazpicmVhay1hbGx9Ci5rdntkaXNwbGF5OmdyaWQ7Z3JpZC10ZW1wbGF0ZS1jb2x1bW5zOmF1dG8gMWZyO2dhcDo2cHggMTRweDtmb250LXNpemU6MTMuNXB4O21hcmdpbi10b3A6NnB4fS5rdiBzcGFuOm50aC1jaGlsZChvZGQpe2NvbG9yOnZhcigtLXQyKX0KdHIuZ3JwIHRke2JhY2tncm91bmQ6dmFyKC0tY2FyZDIscmdiYSgyNTUsMjU1LDI1NSwuMDUpKTtmb250LXdlaWdodDo3MDA7cGFkZGluZzoxMHB4IDE0cHg7Ym9yZGVyLXRvcDoxcHggc29saWQgcmdiYSgyNTUsMjU1LDI1NSwuMDgpfS5lY2hne21hcmdpbi10b3A6NnB4O3BhZGRpbmc6NXB4IDEwcHg7Zm9udC1zaXplOjEycHh9CiNlcGctY2ggdHJbZGF0YS1zaWRde2N1cnNvcjpwb2ludGVyfQojZXBnLWNoIHRyW2RhdGEtc2lkXTphY3RpdmV7YmFja2dyb3VuZDpyZ2JhKDI1NSwyNTUsMjU1LC4wNil9Cjwvc3R5bGU+PC9oZWFkPjxib2R5PgoKPGRpdiBpZD0ibG9naW4iIGNsYXNzPSJjYXJkIGxvZ2luIGhpZGUiPgogIDxkaXYgY2xhc3M9ImJyYW5kIiBzdHlsZT0icGFkZGluZzowIDAgMTBweCI+U0FVREk8Yj4uVFY8L2I+PC9kaXY+CiAgPGgyIGlkPSJsdCI+2K/YrtmI2YQg2YTZiNit2Kkg2KfZhNil2K/Yp9ix2Kk8L2gyPjxwIGlkPSJsaCIgY2xhc3M9Im11dGVkIj48L3A+CiAgPGxhYmVsPtmD2YTZhdipINin2YTYs9ixPC9sYWJlbD48aW5wdXQgaWQ9InB3IiB0eXBlPSJwYXNzd29yZCIgYXV0b2NvbXBsZXRlPSJjdXJyZW50LXBhc3N3b3JkIj4KICA8ZGl2IHN0eWxlPSJtYXJnaW4tdG9wOjE2cHgiPjxidXR0b24gaWQ9ImdvIiBjbGFzcz0iYnRuIiBzdHlsZT0id2lkdGg6MTAwJTtqdXN0aWZ5LWNvbnRlbnQ6Y2VudGVyIj7Yr9iu2YjZhDwvYnV0dG9uPjwvZGl2PjxkaXYgaWQ9ImxtIiBjbGFzcz0ibXNnIGJhZCI+PC9kaXY+CjwvZGl2PgoKPGRpdiBpZD0iYXBwIiBjbGFzcz0ic2hlbGwgaGlkZSI+CiAgPGFzaWRlPgogICAgPGRpdiBjbGFzcz0iYnJhbmQiPlNBVURJPGI+LlRWPC9iPjwvZGl2PgogICAgPGJ1dHRvbiBjbGFzcz0ibmF2IG9uIiBkYXRhLXY9ImRhc2giPjxzcGFuIGNsYXNzPSJpYyI+4penPC9zcGFuPiDZhNmI2K3YqSDYp9mE2KrYrdmD2YU8L2J1dHRvbj4KICAgIDxidXR0b24gY2xhc3M9Im5hdiIgZGF0YS12PSJkZXZzIj48c3BhbiBjbGFzcz0iaWMiPuKWpDwvc3Bhbj4g2KfZhNij2KzZh9iy2Kk8L2J1dHRvbj4KICAgIDxidXR0b24gY2xhc3M9Im5hdiIgZGF0YS12PSJwcm9tbyI+PHNwYW4gY2xhc3M9ImljIj7wn46fPC9zcGFuPiBQcm9tbyBjb2RlczwvYnV0dG9uPgogICAgPGJ1dHRvbiBjbGFzcz0ibmF2IiBkYXRhLXY9InBheSI+PHNwYW4gY2xhc3M9ImljIj7wn5KzPC9zcGFuPiDYp9mE2K/Zgdi5PC9idXR0b24+CiAgICA8YnV0dG9uIGNsYXNzPSJuYXYiIGRhdGEtdj0iaGVscCI+PHNwYW4gY2xhc3M9ImljIj4/PC9zcGFuPiDYt9ix2YrZgtipINin2YTYp9iz2KrYrtiv2KfZhTwvYnV0dG9uPgogICAgPGRpdiBjbGFzcz0ic3BhY2VyIj48L2Rpdj4KICAgIDxidXR0b24gY2xhc3M9Im5hdiIgaWQ9Im91dCI+PHNwYW4gY2xhc3M9ImljIj7ijos8L3NwYW4+INiu2LHZiNisPC9idXR0b24+CiAgPC9hc2lkZT4KICA8bWFpbj4KICAgIDxkaXYgY2xhc3M9InRvcCI+CiAgICAgIDxkaXY+PGgxIGlkPSJ2dCI+2YTZiNit2Kkg2KfZhNiq2K3Zg9mFPC9oMT48cCBjbGFzcz0ic3ViIiBpZD0idnMiPtmG2LjYsdipINiz2LHZiti52Kkg2LnZhNmJINmD2YQg2KfZhNij2KzZh9iy2Kk8L3A+PC9kaXY+CiAgICAgIDxkaXYgY2xhc3M9InRvb2xzIj48YSBjbGFzcz0iYnRuIHNtIGhpZGUiIGlkPSJhcHBuZXciIGhyZWY9Ii9hZG1pbi1hcHAiPuKshyDZhtiz2K7YqSDYrNiv2YrYr9ipINmF2YYg2KfZhNiq2LfYqNmK2YI8L2E+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBpZD0icmVmcmVzaCI+4p+zINiq2K3Yr9mK2Ks8L2J1dHRvbj48YnV0dG9uIGNsYXNzPSJidG4iIGlkPSJhZGQiPu+8iyDYrNmH2KfYsiDYrNiv2YrYrzwvYnV0dG9uPjwvZGl2PgogICAgPC9kaXY+CgogICAgPHNlY3Rpb24gaWQ9InYtZGFzaCI+CiAgICAgIDxkaXYgY2xhc3M9InN0YXRzIiBpZD0ic3RhdHMiPjwvZGl2PgogICAgICA8ZGl2IGNsYXNzPSJjYXJkIj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkLWgiPjxoMj7Zitit2KrYp9isINin2YbYqtio2KfZh9mDPC9oMj48c3BhbiBjbGFzcz0ibXV0ZWQiIGlkPSJhdHRuLW4iPjwvc3Bhbj48L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJ3cmFwIj48dGFibGU+PHRib2R5IGlkPSJhdHRuIj48L3Rib2R5PjwvdGFibGU+PC9kaXY+CiAgICAgIDwvZGl2PgogICAgICA8ZGl2IGNsYXNzPSJjYXJkIj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkLWgiPjxoMj7Ytdit2Kkg2KfZhNiq2LfYqNmK2YI8L2gyPjxzcGFuIGNsYXNzPSJtdXRlZCIgaWQ9ImhsLW4iPjwvc3Bhbj48YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGlkPSJobC1jbHIiPtmF2LPYrTwvYnV0dG9uPjwvZGl2PgogICAgICAgIDxwIGNsYXNzPSJtdXRlZCI+2YPZhCDZhdix2Kkg2KfZhNiq2LfYqNmK2YIg2KjZitiq2LPZg9mR2LEg2KjYrti32KMg2KPZiCDYp9mE2LTYp9i02Kkg2KjYqti52YTZgiDYudmE2Ykg2KPZiiDYrNmH2KfYstiMINio2YrZiNi12YQg2YfZiNmGINmE2K3Yp9mE2Ycg2LTZiCDYtdin2LEuPC9wPgogICAgICAgIDxkaXYgY2xhc3M9IndyYXAiPjx0YWJsZT48dGJvZHkgaWQ9ImhsIj48L3Rib2R5PjwvdGFibGU+PC9kaXY+CiAgICAgIDwvZGl2PgogICAgPC9zZWN0aW9uPgoKICAgIDxzZWN0aW9uIGlkPSJ2LWRldnMiIGNsYXNzPSJoaWRlIj4KICAgICAgPGRpdiBjbGFzcz0iY2FyZCI+CiAgICAgICAgPGRpdiBjbGFzcz0iY2FyZC1oIj4KICAgICAgICAgIDxkaXYgY2xhc3M9InRvb2xzIiBpZD0iY2hpcHMiPjwvZGl2PgogICAgICAgICAgPGlucHV0IGNsYXNzPSJzZWFyY2giIGlkPSJxIiBwbGFjZWhvbGRlcj0i2KjYrdirOiDZg9mI2K/YjCDYp9iz2YXYjCBwbGF5bGlzdOKApiI+CiAgICAgICAgICA8YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20gaGlkZSIgaWQ9ImxhbGwiPvCflJIg2LHZiNin2KjYtyDYrtin2LXYqSDZhNmE2YPZhDwvYnV0dG9uPgogICAgICAgIDwvZGl2PgogICAgICAgIDxkaXYgY2xhc3M9IndyYXAiPjx0YWJsZT4KICAgICAgICAgIDx0aGVhZD48dHI+PHRoPtin2YTZg9mI2K88L3RoPjx0aD7Yp9mE2LLYqNmI2YY8L3RoPjx0aD5QbGF5bGlzdHM8L3RoPjx0aD7Yp9mE2K3Yp9mE2Kk8L3RoPjx0aCBjbGFzcz0iaGlkZS1tIj7Yotiu2LEg2LjZh9mI2LE8L3RoPjx0aCBjbGFzcz0iaGlkZS1tIj7ZitmG2KrZh9mKPC90aD48L3RyPjwvdGhlYWQ+CiAgICAgICAgICA8dGJvZHkgaWQ9InRiIj48L3Rib2R5PjwvdGFibGU+PC9kaXY+CiAgICAgIDwvZGl2PgogICAgPC9zZWN0aW9uPgoKICAgIDxzZWN0aW9uIGlkPSJ2LWVwZyIgY2xhc3M9ImhpZGUiPgogICAgICA8ZGl2IGNsYXNzPSJzdGF0cyIgaWQ9ImVwZy1zdGF0cyI+PC9kaXY+CiAgICAgIDxkaXYgY2xhc3M9ImNhcmQiPgogICAgICAgIDxkaXYgY2xhc3M9ImNhcmQtaCI+PGgyPtmF2LXYp9iv2LEg2KfZhNiv2YTZitmEPC9oMj48c3BhbiBjbGFzcz0ibXV0ZWQiIGlkPSJlcGctdCI+PC9zcGFuPgogICAgICAgICAgPGRpdiBjbGFzcz0idG9vbHMiPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgZGF0YS1ydW49ImFsbCI+4p+zINio2YbYp9ihINmD2YQg2KfZhNij2K/ZhNipINin2YTYotmGPC9idXR0b24+CiAgICAgICAgICA8YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGRhdGEtcnVuPSJjaGFubmVscyI+4p+zINiq2K3Yr9mK2Ksg2KfZhNmC2YbZiNin2Ko8L2J1dHRvbj4KICAgICAgICAgIDxidXR0b24gY2xhc3M9ImJ0biBzbSIgaWQ9ImVwZy1jaGVjayI+4p+zINin2YHYrdi1INmH2LPZhzwvYnV0dG9uPjwvZGl2PjwvZGl2PgogICAgICAgIDxwIGNsYXNzPSJtdXRlZCIgc3R5bGU9InBhZGRpbmc6MCAxOHB4Ij7Zg9mEINmG2LUg2LPYp9i52Kkg2KjZitmG2YHYrdi1INmE2K3Yp9mE2Yc6INmD2YQg2YXZhNmBINiv2YTZitmE2Iwg2YTZiNmK2YYg2YjYp9i12YTYjCDZiNii2K7YsSDZhdix2Kkg2KrYrdiv2ZHYqy4g2KfZhNij2K3ZhdixINmI2KfZgtmB2Iwg2KfZhNij2LXZgdixINmC2LHZkdioINmK2K7ZhNi1INij2Ygg2YXYpyDZgdmK2Ycg2KjYsdin2YXYrCDYrdmC2YrZgtmK2KkuIDxiPtin2YHYrdi1INmH2LPZhzwvYj4g2KjZitmB2K3YtSDYrtmE2KfZhCDYr9mC2YrZgtipINij2Ygg2KvZhtiq2YrZhi4gPGI+2KjZhtin2KEg2YPZhCDYp9mE2KPYr9mE2Kk8L2I+INio2YrYrNmK2Kgg2YPZhCDYp9mE2KPYr9mE2Kkg2YXZhiDZhdi12KfYr9ix2YfYpyDZhdmGINis2K/ZitivICgxMOKAkzIwINiv2YLZitmC2Kkp2Iwg2Yg8Yj7Yqtit2K/ZitirINin2YTZgtmG2YjYp9iqPC9iPiDYqNmK2YjYstmR2Lkg2KfZhNij2K/ZhNipINi52YTZiSDZgtmG2YjYp9iqINmD2YQg2KfZhNmAIHBsYXlsaXN0cyAoNeKAkzEwINiv2YLYp9im2YIpLiDZg9mEINil2LTZiiDZhdmGINmH2YjZhtiMINmI2K3Yp9mE2Kkg2YPZhCDZiNin2K3YryDYqtit2KouPC9wPgogICAgICAgIDxkaXYgY2xhc3M9IndyYXAiPjx0YWJsZT48dGhlYWQ+PHRyPjx0aD7Yp9mE2LTYutmE2Kk8L3RoPjx0aD7Yp9mE2K3Yp9mE2Kk8L3RoPjx0aCBjbGFzcz0iaGlkZS1tIj7YqNmE2ZHYtDwvdGg+PHRoIGNsYXNzPSJoaWRlLW0iPtij2K7YrzwvdGg+PC90cj48L3RoZWFkPjx0Ym9keSBpZD0iZXBnLXJ1bnMiPjwvdGJvZHk+PC90YWJsZT48L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJ3cmFwIj48dGFibGU+PHRoZWFkPjx0cj48dGg+2KfZhNiv2YTZitmEPC90aD48dGg+2KfZhNit2KfZhNipPC90aD48dGg+2YTZiNmK2YYg2YjYp9i12YQ8L3RoPjx0aCBjbGFzcz0iaGlkZS1tIj7YqNix2KfZhdisPC90aD48dGggY2xhc3M9ImhpZGUtbSI+2KLYrtixINiq2K3Yr9mK2Ks8L3RoPjwvdHI+PC90aGVhZD48dGJvZHkgaWQ9ImVwZy1zcmMiPjwvdGJvZHk+PC90YWJsZT48L2Rpdj4KICAgICAgPC9kaXY+CiAgICAgIDxkaXYgY2xhc3M9ImNhcmQiPgogICAgICAgIDxkaXYgY2xhc3M9ImNhcmQtaCI+PGgyPti02Ygg2KjZitmI2LXZhCDZhNmE2KrYt9io2YrZgjwvaDI+PC9kaXY+CiAgICAgICAgPGRpdiBjbGFzcz0id3JhcCI+PHRhYmxlPjx0aGVhZD48dHI+PHRoPtmG2YjYuSDYp9mE2YXYtdiv2LE8L3RoPjx0aD7ZgtmG2YjYp9iqINmB2YrZh9inINio2LHYp9mF2Kw8L3RoPjx0aD7ZhNmI2YrZhiDZiNin2LXZhDwvdGg+PC90cj48L3RoZWFkPjx0Ym9keSBpZD0iZXBnLWtpbmRzIj48L3Rib2R5PjwvdGFibGU+PC9kaXY+CiAgICAgIDwvZGl2PgogICAgICA8ZGl2IGNsYXNzPSJjYXJkIj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkLWgiPjxkaXYgY2xhc3M9InRvb2xzIiBpZD0iZXBnLXBscyI+PC9kaXY+CiAgICAgICAgICA8aW5wdXQgY2xhc3M9InNlYXJjaCIgaWQ9ImVwZy1xIiBwbGFjZWhvbGRlcj0i2KfYqNit2Ksg2LnZhiDZgtmG2KfYqdiMINmF2KzZhdmI2LnYqSDYo9mIINiv2YTZitmE4oCmIj48L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJ0b29scyIgc3R5bGU9InBhZGRpbmc6MTBweCAxOHB4IiBpZD0iZXBnLWYiPjwvZGl2PgogICAgICAgIDxkaXYgY2xhc3M9InRvb2xzIiBzdHlsZT0icGFkZGluZzowIDE4cHggMTBweCI+PHNlbGVjdCBpZD0iZXBnLWciIGNsYXNzPSJnc2VsIj48b3B0aW9uIHZhbHVlPSIiPtmD2YQg2KfZhNmF2KzZhdmI2LnYp9iqPC9vcHRpb24+PC9zZWxlY3Q+PC9kaXY+CiAgICAgICAgPHAgY2xhc3M9Im11dGVkIiBzdHlsZT0icGFkZGluZzowIDE4cHggOHB4O2ZvbnQtc2l6ZToxMi41cHgiPtin2LbYuti3IDxiPuKcj++4jyDYutmK2ZHYsSDYp9mE2K/ZhNmK2YQ8L2I+INij2Ygg2LnZhNmJINij2Yog2YLZhtin2Kk6INio2KrYtNmI2YEg2KfZhNio2LHZhtin2YXYrCDZg9in2YXZhCDZhdi5INin2YTZiNmC2Kog2YjYp9mE2YjYtdmB2Iwg2YjZhdmGINmI2YrZhiDYrNin2Yog2K/ZhNmK2YTZh9in2Iwg2YjYqNiq2YLYr9ixINiq2LrZitmR2LEg2K/ZhNmK2YTZh9inINmF2YYg2YfZiNmGIOKAlCDYqNmK2KrYt9io2ZHZgiDYudmE2YkgR2l0SHViINmE2K3Yp9mE2Ycg2K7ZhNin2YQg2K/Zgtin2KbZgi48L3A+CiAgICAgICAgPGRpdiBjbGFzcz0id3JhcCI+PHRhYmxlPjx0aGVhZD48dHI+PHRoPtin2YTZgtmG2KfYqTwvdGg+PHRoIGNsYXNzPSJoaWRlLW0iPtin2YTZhdis2YXZiNi52Kk8L3RoPjx0aD7Yp9mE2K/ZhNmK2YQ8L3RoPjx0aD7Zh9iz2YcgLyDYqNi52K/Zh9inPC90aD48L3RyPjwvdGhlYWQ+PHRib2R5IGlkPSJlcGctY2giPjwvdGJvZHk+PC90YWJsZT48L2Rpdj4KICAgICAgICA8cCBjbGFzcz0ibXV0ZWQiIHN0eWxlPSJwYWRkaW5nOjhweCAxOHB4IiBpZD0iZXBnLW1vcmUiPjwvcD4KICAgICAgPC9kaXY+CiAgICA8L3NlY3Rpb24+CgogICAgPHNlY3Rpb24gaWQ9InYtcHJvbW8iIGNsYXNzPSJoaWRlIj4KICAgICAgPGRpdiBjbGFzcz0iY2FyZCI+CiAgICAgICAgPGRpdiBjbGFzcz0iY2FyZC1oIj48aDI+2YPZiNivINis2K/ZitivPC9oMj48c3BhbiBjbGFzcz0ibXV0ZWQiIGlkPSJwcm9tby1uIj48L3NwYW4+PC9kaXY+CiAgICAgICAgPGRpdiBzdHlsZT0icGFkZGluZzoxNHB4IDE4cHg7ZGlzcGxheTpmbGV4O2dhcDoxMHB4O2ZsZXgtd3JhcDp3cmFwO2FsaWduLWl0ZW1zOmVuZCI+CiAgICAgICAgICA8ZGl2PjxsYWJlbD7ZhNmF2YrZhtifICjZhdmE2KfYrdi42Kkg2KXZhNmDKTwvbGFiZWw+PGlucHV0IGlkPSJwbm90ZSIgcGxhY2Vob2xkZXI9ItmF2KvZhNin2Ys6INij2KjZiCDYo9it2YXYryI+PC9kaXY+CiAgICAgICAgICA8ZGl2PjxsYWJlbD7Yp9mE2LnYr9ivPC9sYWJlbD48c2VsZWN0IGlkPSJwY291bnQiPjxvcHRpb24+MTwvb3B0aW9uPjxvcHRpb24+Mzwvb3B0aW9uPjxvcHRpb24+NTwvb3B0aW9uPjxvcHRpb24+MTA8L29wdGlvbj48L3NlbGVjdD48L2Rpdj4KICAgICAgICAgIDxidXR0b24gY2xhc3M9ImJ0biIgaWQ9InBnZW4iPu+8iyDYo9i12K/YsTwvYnV0dG9uPgogICAgICAgIDwvZGl2PgogICAgICAgIDxkaXYgY2xhc3M9IndyYXAiPjx0YWJsZT4KICAgICAgICAgIDx0aGVhZD48dHI+PHRoPtin2YTZg9mI2K88L3RoPjx0aD7ZhNmF2YrZhjwvdGg+PHRoPtin2YTYrdin2YTYqTwvdGg+PHRoPjwvdGg+PC90cj48L3RoZWFkPgogICAgICAgICAgPHRib2R5IGlkPSJwdGIiPjwvdGJvZHk+PC90YWJsZT48L2Rpdj4KICAgICAgPC9kaXY+CiAgICA8L3NlY3Rpb24+CgogICAgPHNlY3Rpb24gaWQ9InYtcGF5IiBjbGFzcz0iaGlkZSI+CiAgICAgIDxkaXYgY2xhc3M9ImNhcmQiPgogICAgICAgIDxkaXYgY2xhc3M9ImNhcmQtaCI+PGgyPtin2YTYr9mB2Lkg2K/Yp9iu2YQg2KfZhNiq2LfYqNmK2YI8L2gyPjxzcGFuIGNsYXNzPSJtdXRlZCIgaWQ9InBheS1zdCI+PC9zcGFuPjwvZGl2PgogICAgICAgIDxkaXYgc3R5bGU9InBhZGRpbmc6MTRweCAxOHB4O21heC13aWR0aDo2NDBweCI+CiAgICAgICAgICA8cCBjbGFzcz0ibXV0ZWQiIHN0eWxlPSJmb250LXNpemU6MTMuNXB4O2xpbmUtaGVpZ2h0OjEuOCI+2KfZhNmE2Yog2YXYpyDYudmG2K/ZhyBQcm9tbyBjb2RlINio2YrYtNmI2YEg2LnZhNmJINi02KfYtNipINin2YTYqtmB2LnZitmEINiy2LEgwqtCdXkgYWNjZXNzwrsg2YXYuSBRUi4g2KjZitmB2KrYrSDZhdmGINiq2YTZgdmI2YbZhyDYtdmB2K3YqSDZgdmK2YfYpyDZg9mI2K8g2KzZh9in2LLZhyDZiNin2YTYs9i52LEg2YjYstixIDxiPlBheSB3aXRoIFZlbm1vPC9iPtiMINmI2KfZhNmF2KjZhNi6INmI2KfZhNmF2YTYp9it2LjYqSAo2YPZiNivINin2YTYrNmH2KfYsikg2YXYudio2ZHZitmK2YYg2YTYrdin2YTZh9mFLiDZhNmF2Kcg2KrZiNi12YTZgyDYp9mE2K/Zgdi52Kkg2LnZhNmJIFZlbm1v2Iwg2KfZhNmF2YTYp9it2LjYqSDZgdmK2YfYpyDZg9mI2K8g2KfZhNis2YfYp9iyOiDZgdi52ZHZhNmHINmF2YYgwqvYp9mE2KPYrNmH2LLYqcK7INiy2Yog2KfZhNi52KfYr9ipLjwvcD4KICAgICAgICAgIDxsYWJlbD7Yp9mE2LPYudixINin2YTZhNmKINio2YrYuNmH2LEg2YTZhNiy2KjZiNmGICjYsdmC2YUg2KjYp9mE2K/ZiNmE2KfYsSk8L2xhYmVsPjxpbnB1dCBpZD0icGF5LXByaWNlIiBwbGFjZWhvbGRlcj0iMjUwIiBzdHlsZT0iZGlyZWN0aW9uOmx0cjt0ZXh0LWFsaWduOmxlZnQiPgogICAgICAgICAgPGxhYmVsPtin2LPZhSDYp9mE2YXYs9iq2K7Yr9mFINi52YTZiSBWZW5tbyAo2KjYr9mI2YYgQCk8L2xhYmVsPjxpbnB1dCBpZD0icGF5LWxpbmsiIHBsYWNlaG9sZGVyPSJTYWlmLVNhdWRpIiBzdHlsZT0iZGlyZWN0aW9uOmx0cjt0ZXh0LWFsaWduOmxlZnQiPgogICAgICAgICAgPGRpdiBjbGFzcz0ic3dpdGNoIj48c3Bhbj7Yp9mE2K/Zgdi5INi02LrZkdin2YQ8L3NwYW4+PGJ1dHRvbiBjbGFzcz0idGciIGlkPSJwYXktb24iIHR5cGU9ImJ1dHRvbiI+PC9idXR0b24+PC9kaXY+CiAgICAgICAgICA8ZGl2IHN0eWxlPSJtYXJnaW4tdG9wOjEycHgiPjxidXR0b24gY2xhc3M9ImJ0biIgaWQ9InBheS1zYXZlIj7YrdmB2Lg8L2J1dHRvbj4gPHNwYW4gY2xhc3M9Im11dGVkIiBpZD0icGF5LW1zZyI+PC9zcGFuPjwvZGl2PgogICAgICAgIDwvZGl2PgogICAgICA8L2Rpdj4KICAgIDwvc2VjdGlvbj4KCiAgICA8c2VjdGlvbiBpZD0idi1oZWxwIiBjbGFzcz0iaGlkZSI+CiAgICAgIDxkaXYgY2xhc3M9ImhlbHAiPgogICAgICAgIDxkaXYgY2xhc3M9ImNhcmQiPjxoMj7Ystio2YjZhiDYrNiv2YrYrzwvaDI+PG9sPjxsaT7Yp9mE2LLYqNmI2YYg2YrZhtiy2ZHZhCBTQVVESS5UVjog2KjYqti32KjZitmCIDxiPkRvd25sb2FkZXI8L2I+INio2YrZg9iq2Kgg2KfZhNix2YLZhSA8YiBzdHlsZT0iZm9udC1zaXplOjEuMjVlbTtsZXR0ZXItc3BhY2luZzoxcHgiPjM1MDcxNDU8L2I+IOKGkCBHbyAo2KPZiCDYp9mE2LHYp9io2LcgPGI+c2F1ZGkxdHYudWsvYXBrPC9iPikg4oCUINiv2KfZitmF2KfZiyDYotiu2LEg2YbYs9iu2KkuINmE2YTYotmK2YHZiNmGOiA8Yj5odHRwOi8vc2F1ZGkxdHYudWs8L2I+IMK3INi12YHYrdipINin2YTYqti52YTZitmF2KfYqjogPGI+c2F1ZGkxdHYudWsvZ2V0PC9iPjwvbGk+PGxpPtio2YrYt9mE2Lkg2LnZhNmJINi02KfYtNiq2Ycg2YPZiNivINmF2YYgOCDYo9ix2YLYp9mFLjwvbGk+PGxpPtmH2YjZhjog77yLINis2YfYp9iyINis2K/ZitivIOKGkCDYp9mD2KrYqCDYp9mE2YPZiNivINmI2KfZhNin2LPZhSDZiNin2YTZgCBwbGF5bGlzdCDZiNin2YTZitmI2LLYsS48L2xpPjxsaT7Yp9mE2LLYqNmI2YYg2YrZg9io2LMgUmVsb2FkIOKAlCDYrtmE2LUuPC9saT48L29sPjwvZGl2PgogICAgICAgIDxkaXYgY2xhc3M9ImNhcmQiPjxoMj7Yo9mD2KvYsSDZhdmGIHBsYXlsaXN0PC9oMj48b2w+PGxpPtin2YHYqtitINin2YTYrNmH2KfYsiDihpAg2YLYs9mFIMKrUGxheWxpc3RzINil2LbYp9mB2YrYqcK7LjwvbGk+PGxpPtin2K7Yqtin2LEg2KfZhNmAIHBsYXlsaXN0INmI2KfZg9iq2Kgg2KfZhNmK2YjYstixINmI2KfZhNio2KfYs9mI2YjYsdivIOKGkCDYo9i22YEuPC9saT48bGk+2KfZhNiy2KjZiNmGINio2YrYrtiq2KfYsSDYqNmK2YbZh9mFINmF2YYgwqtQbGF5bGlzdHPCuyDYqNin2YTYqti32KjZitmCLjwvbGk+PC9vbD48L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkIj48aDI+2KrYrNiv2YrYryDZiNil2YrZgtin2YE8L2gyPjxvbD48bGk+2KfZgdiq2K0g2KfZhNis2YfYp9iyIOKGkCDYo9iy2LHYp9ixICszMCAvICs5MCAvICszNjUg2YrZiNmFLjwvbGk+PGxpPsKr2KfZhNis2YfYp9iyINi02LrZkdin2YTCuyDYqti32YHZitmHINio2YrZiNmC2YEg2KfZhNiu2K/ZhdipINmB2YjYsdin2Ysg2LnZhtivINin2YTYstio2YjZhi48L2xpPjxsaT7Yp9mE2KPYrNmH2LLYqSDYp9mE2YTZiiDYqNiq2YbYqtmH2Yog2K7ZhNin2YQgNyDYo9mK2KfZhSDYqNiq2LfZhNi5INio2KfZhNij2LXZgdixLjwvbGk+PC9vbD48L2Rpdj4KICAgICAgICA8ZGl2IGNsYXNzPSJjYXJkIj48aDI+2KfZhNij2YXYp9mGPC9oMj48b2w+PGxpPtin2YTZitmI2LLYsSDZiNin2YTYqNin2LPZiNmI2LHYryDZhdit2YHZiNi42YrZhiDZhdi02YHZkdix2YrZhi48L2xpPjxsaT7Yp9mE2KjYp9iz2YjZiNix2K8g2YXYpyDYqNmK2LHYrNi5INmK2LjZh9ixINmH2YjZhiDYo9io2K/Yp9mLIOKAlCDYp9iq2LHZg9mHINmB2KfYttmKINmE2YrYqNmC2Ykg2KfZhNmC2K/ZitmFLjwvbGk+PGxpPtix2KfYqNi3INin2YTYqti32KjZitmCOiA8c3BhbiBjbGFzcz0iY29kZSI+c2F1ZGkxLjFzYWlmc2F1ZGkud29ya2Vycy5kZXYvYXBrPC9zcGFuPjwvbGk+PC9vbD48L2Rpdj4KICAgICAgPC9kaXY+CiAgICA8L3NlY3Rpb24+CiAgPC9tYWluPgo8L2Rpdj4KCjxkaXYgY2xhc3M9InNjcmltIiBpZD0iZXNjcmltIj48L2Rpdj4KPGRpdiBjbGFzcz0iZHJhd2VyIiBpZD0iZWRyYXdlciI+CiAgPGRpdiBjbGFzcz0iZGgiPjxkaXY+PGgyIGlkPSJldCI+PC9oMj48ZGl2IGNsYXNzPSJtdXRlZCIgaWQ9ImVzdWIiPjwvZGl2PjwvZGl2PjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgaWQ9ImV4MiI+4pyVPC9idXR0b24+PC9kaXY+CiAgPGRpdiBjbGFzcz0iZGIiIGlkPSJlYm9keSI+PC9kaXY+CjwvZGl2Pgo8ZGl2IGNsYXNzPSJzY3JpbSIgaWQ9InNjcmltIj48L2Rpdj4KPGRpdiBjbGFzcz0iZHJhd2VyIiBpZD0iZHJhd2VyIj4KICA8ZGl2IGNsYXNzPSJkaCI+PGRpdj48aDIgaWQ9ImR0Ij7YrNmH2KfYsiDYrNiv2YrYrzwvaDI+PGRpdiBjbGFzcz0ibXV0ZWQiIGlkPSJkc3ViIj48L2Rpdj48L2Rpdj48YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGlkPSJkeCI+4pyVPC9idXR0b24+PC9kaXY+CiAgPGRpdiBjbGFzcz0iZGIiPgogICAgPGRpdiBjbGFzcz0ic2VjIj4KICAgICAgPGgzPuKRoCDYp9mE2KzZh9in2LIg2YjYp9mE2LLYqNmI2YY8L2gzPgogICAgICA8bGFiZWw+2YPZiNivINin2YTYrNmH2KfYsiAoOCDYo9ix2YLYp9mFINmF2YYg2LTYp9i02Kkg2KfZhNiy2KjZiNmGKTwvbGFiZWw+PGlucHV0IGlkPSJjb2RlIiBpbnB1dG1vZGU9Im51bWVyaWMiIG1heGxlbmd0aD0iOSIgcGxhY2Vob2xkZXI9IjEyMzQgNTY3OCIgY2xhc3M9ImNvZGUiIHN0eWxlPSJ0ZXh0LWFsaWduOnJpZ2h0Ij4KICAgICAgPGxhYmVsPtin2LPZhSDYp9mE2LLYqNmI2YY8L2xhYmVsPjxpbnB1dCBpZD0ibmFtZSIgcGxhY2Vob2xkZXI9ItmF2KvZhNin2Ys6INij2KjZiCDYo9it2YXYryI+ICAgICAgIDxsYWJlbD7Yp9mE2YXYrNmF2YjYudipICjYp9mE2KPYrNmH2LLYqSDYqNmG2YHYsyDYp9mE2YXYrNmF2YjYudipINio2KrYqtiy2KfZhdmGINmF2YHYttmE2KrZh9inINmI2KXZg9mF2KfZhCDYp9mE2YXYtNin2YfYr9ipKTwvbGFiZWw+PGlucHV0IGlkPSJncnAiIHBsYWNlaG9sZGVyPSLZhdir2YTYp9mLOiBTYWlmIiBtYXhsZW5ndGg9IjQwIj4gICAgICAgPGxhYmVsPtin2YTYp9iz2YUg2LnZhNmJINi02KfYtNipINin2YTYqtix2K3ZitioIChXZWxjb21lIOKApik8L2xhYmVsPjxpbnB1dCBpZD0id25hbWUiIHBsYWNlaG9sZGVyPSLZhdir2YTYp9mLOiBMYWl0aCIgbWF4bGVuZ3RoPSIzMCI+CiAgICAgIDxkaXYgY2xhc3M9InN3aXRjaCI+PHNwYW4+2KfZhNis2YfYp9iyINi02LrZkdin2YQ8L3NwYW4+PGJ1dHRvbiBjbGFzcz0idGcgb24iIGlkPSJhY3QiIHR5cGU9ImJ1dHRvbiI+PC9idXR0b24+PC9kaXY+CiAgICA8L2Rpdj4KICAgIDxkaXYgY2xhc3M9InNlYyI+CiAgICAgIDxoMz7ikaEg2KfZhNmAIFBsYXlsaXN0INin2YTYo9iz2KfYs9mK2Kk8L2gzPgogICAgICA8bGFiZWw+UGxheWxpc3Q8L2xhYmVsPjxzZWxlY3QgaWQ9InBsIj48L3NlbGVjdD4KICAgICAgPGRpdiBjbGFzcz0iZ3JpZDIiPgogICAgICAgIDxkaXY+PGxhYmVsPtin2YTZitmI2LLYsTwvbGFiZWw+PGlucHV0IGlkPSJ1IiBhdXRvY29tcGxldGU9Im9mZiI+PC9kaXY+CiAgICAgICAgPGRpdj48bGFiZWw+2KfZhNio2KfYs9mI2YjYsdivPC9sYWJlbD48aW5wdXQgaWQ9InAiIHR5cGU9InBhc3N3b3JkIiBhdXRvY29tcGxldGU9Im5ldy1wYXNzd29yZCI+PC9kaXY+CiAgICAgIDwvZGl2PgogICAgICA8ZGl2IGNsYXNzPSJtdXRlZCIgaWQ9ImxoaW50IiBzdHlsZT0iZm9udC1zaXplOjEyLjVweDttYXJnaW4tdG9wOjZweCI+PC9kaXY+CiAgICA8L2Rpdj4KICAgIDxkaXYgY2xhc3M9InNlYyI+CiAgICAgIDxoMz7ikaIg2KfZhNin2LTYqtix2KfZgzwvaDM+CiAgICAgIDxsYWJlbD7ZitmG2KrZh9mKINio2KrYp9ix2YrYriAo2YHYp9i22YogPSDYqNiv2YjZhiDYp9mG2KrZh9in2KEpPC9sYWJlbD48aW5wdXQgaWQ9ImV4IiB0eXBlPSJkYXRlIj4KICAgICAgPGRpdiBjbGFzcz0icXVpY2siPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgZGF0YS1hZGQ9IjMwIj4rMzAg2YrZiNmFPC9idXR0b24+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBkYXRhLWFkZD0iOTAiPis5MCDZitmI2YU8L2J1dHRvbj48YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGRhdGEtYWRkPSIxODAiPis2INi02YfZiNixPC9idXR0b24+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBkYXRhLWFkZD0iMzY1Ij4r2LPZhtipPC9idXR0b24+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBkYXRhLWFkZD0iMCI+2KjYr9mI2YYg2KfZhtiq2YfYp9ihPC9idXR0b24+PC9kaXY+CiAgICA8L2Rpdj4KICAgIDxkaXYgY2xhc3M9InNlYyIgaWQ9InhzZWMiPgogICAgICA8aDM+4pGjIFBsYXlsaXN0cyDYpdi22KfZgdmK2Kk8L2gzPgogICAgICA8ZGl2IGlkPSJ4bGlzdCI+PC9kaXY+CiAgICAgIDxkaXYgY2xhc3M9ImdyaWQyIiBzdHlsZT0ibWFyZ2luLXRvcDo2cHgiPjxkaXY+PGxhYmVsPlBsYXlsaXN0PC9sYWJlbD48c2VsZWN0IGlkPSJ4cGwiPjwvc2VsZWN0PjwvZGl2PjxkaXY+PC9kaXY+CiAgICAgICAgPGRpdj48bGFiZWw+2KfZhNmK2YjYstixPC9sYWJlbD48aW5wdXQgaWQ9Inh1IiBhdXRvY29tcGxldGU9Im9mZiI+PC9kaXY+PGRpdj48bGFiZWw+2KfZhNio2KfYs9mI2YjYsdivPC9sYWJlbD48aW5wdXQgaWQ9InhwIiB0eXBlPSJwYXNzd29yZCIgYXV0b2NvbXBsZXRlPSJuZXctcGFzc3dvcmQiPjwvZGl2PjwvZGl2PgogICAgICA8ZGl2IHN0eWxlPSJtYXJnaW4tdG9wOjEwcHgiPjxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgaWQ9InhhZGQiPu+8iyDYo9i22YEgcGxheWxpc3Q8L2J1dHRvbj48L2Rpdj4KICAgIDwvZGl2PgogICAgPGRpdiBjbGFzcz0ic2VjIGhpZGUiIGlkPSJsc2VjIj4KICAgICAgPGgzPvCflJIg2KfZhNix2KfYqNi3INin2YTYrtin2LU8L2gzPgogICAgICA8ZGl2IGNsYXNzPSJtdXRlZCIgc3R5bGU9ImZvbnQtc2l6ZToxMi41cHg7bGluZS1oZWlnaHQ6MS43Ij7Ysdin2KjYtyDZhNmH2LDYpyDYp9mE2KzZh9in2LIg2YTYrdin2YTZhyDYqNiv2YQg2KfZhNix2KfYqNi3INin2YTYudin2YUuIDxiPtix2KfYqNi3INis2K/ZitivPC9iPiDYqNmK2LPZg9mR2LEg2KfZhNmC2K/ZitmFINmB2YjYsdin2YvYjCDZiNin2YTYqti32KjZitmCINi52YbYryDYp9mE2LLYqNmI2YYg2KjZitin2K7YryDYp9mE2KzYr9mK2K8g2YTYrdin2YTZhyAo2KPZiNmEINmF2Kcg2YrZgdiq2K0g2KPZiCDZitmD2KjYsyBSZWxvYWQpLiDYp9mE2LHYp9io2Lcg2KfZhNi52KfZhSDYqNmK2LbZhCDYtNi62ZHYp9mEINmE2YTYo9is2YfYstipINin2YTYq9in2YbZitipLjwvZGl2PgogICAgICA8ZGl2IGlkPSJsc3RhdGUiIHN0eWxlPSJtYXJnaW4tdG9wOjhweDtmb250LXNpemU6MTNweCI+PC9kaXY+CiAgICAgIDxkaXYgc3R5bGU9Im1hcmdpbi10b3A6OHB4O2Rpc3BsYXk6ZmxleDtnYXA6MTBweDtmbGV4LXdyYXA6d3JhcCI+PGJ1dHRvbiBjbGFzcz0iYnRuIHNtIiBpZD0ibG5ldyI+2LHYp9io2Lcg2K7Yp9i1INis2K/ZitivPC9idXR0b24+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBpZD0ibG9mZiI+2LHYrNmR2LnZhyDZhNmE2LHYp9io2Lcg2KfZhNi52KfZhTwvYnV0dG9uPjwvZGl2PgogICAgPC9kaXY+CiAgICA8ZGl2IGNsYXNzPSJzZWMiIGlkPSJ2c2VjIj4KICAgICAgPGgzPuKRpCBWUE48L2gzPgogICAgICA8ZGl2IGNsYXNzPSJtdXRlZCIgc3R5bGU9ImZvbnQtc2l6ZToxMi41cHg7bWFyZ2luLWJvdHRvbTo0cHgiPtmF2YTZgSBXaXJlR3VhcmQgKFByb3RvbiDYo9mIINi62YrYsdmHKTo8L2Rpdj4KICAgICAgPGRpdiBjbGFzcz0ibXV0ZWQiIHN0eWxlPSJmb250LXNpemU6MTIuNXB4O2xpbmUtaGVpZ2h0OjEuNyI+2YTZg9mEINis2YfYp9iyINit2LPYp9ioIFByb3RvbiDZhdis2KfZhtmKINiu2KfYtSDZgdmK2Yc6IDxiPmFjY291bnQucHJvdG9udnBuLmNvbTwvYj4g4oaQIERvd25sb2FkcyDihpAgPGI+V2lyZUd1YXJkIGNvbmZpZ3VyYXRpb248L2I+IOKGkCBQbGF0Zm9ybTogQW5kcm9pZCDihpAg2LPZitix2YHYsSDZhdis2KfZhtmKIChGcmVlKSDihpAgQ3JlYXRlIOKGkCBEb3dubG9hZC4g2KfZgdiq2K0g2KfZhNmF2YTZgSAo4oCOLmNvbmYpINmI2KfZhNi12YIg2YPZhCDYp9mE2YTZiiDZgdmK2Ycg2YfZiNmGLiDYp9mE2KPYrNmH2LLYqSDYp9mE2YTZiiDZhdinINil2YTZh9inIFZQTiDZh9mI2YYg2YXYpyDYqNmK2LjZh9ix2YTZh9inINiu2YrYp9ixIFZQTiDYo9io2K/Yp9mLLjwvZGl2PgogICAgICA8ZGl2IGlkPSJ2c3RhdGUiIHN0eWxlPSJtYXJnaW4tdG9wOjhweDtmb250LXNpemU6MTNweCI+PC9kaXY+CiAgICAgIDx0ZXh0YXJlYSBpZD0idmNvbmYiIHJvd3M9IjciIHNwZWxsY2hlY2s9ImZhbHNlIiBwbGFjZWhvbGRlcj0iW0ludGVyZmFjZV0mIzEwO1ByaXZhdGVLZXkgPSDigKYmIzEwO0FkZHJlc3MgPSAxMC4yLjAuMi8zMiYjMTA7JiMxMDtbUGVlcl0mIzEwO1B1YmxpY0tleSA9IOKApiYjMTA7RW5kcG9pbnQgPSDigKY6NTE4MjAiIHN0eWxlPSJ3aWR0aDoxMDAlO21hcmdpbi10b3A6OHB4O2RpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpsZWZ0O2ZvbnQtZmFtaWx5Om1vbm9zcGFjZTtmb250LXNpemU6MTJweCI+PC90ZXh0YXJlYT4KICAgICAgPGRpdiBzdHlsZT0ibWFyZ2luLXRvcDo4cHg7ZGlzcGxheTpmbGV4O2dhcDoxMHB4Ij4KICAgICAgICA8YnV0dG9uIGNsYXNzPSJidG4gc20iIGlkPSJ2c2F2ZSI+2K3Zgdi4INin2YTZgCBWUE48L2J1dHRvbj4KICAgICAgICA8YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20iIGlkPSJ2ZGVsIj7YtNmK2YQg2KfZhNmAIFZQTjwvYnV0dG9uPgogICAgICA8L2Rpdj4KICAgIDwvZGl2PgogICAgPGRpdiBjbGFzcz0ic2VjIiBpZD0iY3NlYyI+CiAgICAgIDxoMz7wn4+gINmD2KfZhdmK2LHYp9iqINin2YTYqNmK2KogKExpdmUgSG9tZSk8L2gzPgogICAgICA8bGFiZWwgZm9yPSJjbW9kZSI+2LfYsdmK2YLYqSDYp9mE2KfYqti12KfZhDwvbGFiZWw+CiAgICAgIDxzZWxlY3QgaWQ9ImNtb2RlIiBzdHlsZT0id2lkdGg6MTAwJTtwYWRkaW5nOjEwcHgiPgogICAgICAgIDxvcHRpb24gdmFsdWU9ImtlZXAiPtin2YTYp9it2KrZgdin2Lgg2KjYp9mE2KfYqti12KfZhCDYp9mE2YXYrdmB2YjYuDwvb3B0aW9uPgogICAgICAgIDxvcHRpb24gdmFsdWU9ImNsb3VkIj5EYWh1YSBDbG91ZCDCtyDYp9mE2LHZgtmFINin2YTYqtiz2YTYs9mE2Yo8L29wdGlvbj4KICAgICAgICA8b3B0aW9uIHZhbHVlPSJkaXJlY3QiPtin2KrYtdin2YQg2YXYqNin2LTYsSDCtyDYtNio2YPYqSDYrtin2LXYqTwvb3B0aW9uPgogICAgICA8L3NlbGVjdD4KICAgICAgPGRpdiBpZD0iY2d1aWRlIiBjbGFzcz0ibXV0ZWQiIHN0eWxlPSJtYXJnaW46OHB4IDA7bGluZS1oZWlnaHQ6MS42Ij48L2Rpdj4KICAgICAgPGRpdiBpZD0iY3N0YXRlIiBzdHlsZT0ibWFyZ2luLXRvcDo4cHg7Zm9udC1zaXplOjEzcHgiPjwvZGl2PgogICAgICA8ZGl2IHN0eWxlPSJkaXNwbGF5OmdyaWQ7Z3JpZC10ZW1wbGF0ZS1jb2x1bW5zOjFmciAxZnI7Z2FwOjhweDttYXJnaW4tdG9wOjhweCI+CiAgICAgICAgPGlucHV0IGlkPSJjaG9zdCIgcGxhY2Vob2xkZXI9IklQINij2Ygg2KfYs9mFINin2YTZhdi22YrZgSIgc3R5bGU9ImRpcmVjdGlvbjpsdHI7dGV4dC1hbGlnbjpsZWZ0Ij4KICAgICAgICA8aW5wdXQgaWQ9ImNycG9ydCIgdHlwZT0ibnVtYmVyIiBtaW49IjEiIG1heD0iNjU1MzUiIHBsYWNlaG9sZGVyPSLZhdmG2YHYsCBSVFNQICg1NTQpIiBzdHlsZT0iZGlyZWN0aW9uOmx0cjt0ZXh0LWFsaWduOmxlZnQiPgogICAgICAgIDxpbnB1dCBpZD0iY3NuIiBwbGFjZWhvbGRlcj0i2KfZhNix2YLZhSDYp9mE2KrYs9mE2LPZhNmKIFNOIiBzdHlsZT0iZGlyZWN0aW9uOmx0cjt0ZXh0LWFsaWduOmxlZnQiPgogICAgICAgIDxpbnB1dCBpZD0iY2NoIiB0eXBlPSJudW1iZXIiIG1pbj0iMSIgbWF4PSI2NCIgcGxhY2Vob2xkZXI9Iti52K/YryDYp9mE2YPYp9mF2YrYsdin2KoiIHN0eWxlPSJkaXJlY3Rpb246bHRyO3RleHQtYWxpZ246bGVmdCI+CiAgICAgICAgPGlucHV0IGlkPSJjdXNlciIgcGxhY2Vob2xkZXI9Itin2LPZhSDYp9mE2YXYs9iq2K7Yr9mFIChhZG1pbikiIGF1dG9jb21wbGV0ZT0ib2ZmIiBzdHlsZT0iZGlyZWN0aW9uOmx0cjt0ZXh0LWFsaWduOmxlZnQiPgogICAgICAgIDxpbnB1dCBpZD0iY3Bhc3MiIHR5cGU9InBhc3N3b3JkIiBwbGFjZWhvbGRlcj0i2YPZhNmF2Kkg2YXYsdmI2LEg2KfZhNmF2LPYrNmR2YQiIGF1dG9jb21wbGV0ZT0ibmV3LXBhc3N3b3JkIiBzdHlsZT0iZGlyZWN0aW9uOmx0cjt0ZXh0LWFsaWduOmxlZnQiPgogICAgICA8L2Rpdj4KICAgICAgPGRpdiBzdHlsZT0ibWFyZ2luLXRvcDo4cHg7ZGlzcGxheTpmbGV4O2dhcDoxMHB4Ij4KICAgICAgICA8YnV0dG9uIGNsYXNzPSJidG4gc20iIGlkPSJjc2F2ZSI+2K3Zgdi4INin2YTZg9in2YXZitix2KfYqjwvYnV0dG9uPgogICAgICAgIDxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgaWQ9ImNkZWwiPti02YrZhCDYp9mE2YPYp9mF2YrYsdin2Ko8L2J1dHRvbj4KICAgICAgPC9kaXY+CiAgICA8L2Rpdj4KICAgIDxkaXYgY2xhc3M9Im1zZyIgaWQ9InNtIj48L2Rpdj4KICA8L2Rpdj4KICA8ZGl2IGNsYXNzPSJkZiI+PGJ1dHRvbiBjbGFzcz0iYnRuIiBpZD0ic2F2ZSI+2K3Zgdi4PC9idXR0b24+PGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IiBpZD0iY2FuY2VsIj7YpdmE2LrYp9ihPC9idXR0b24+PHNwYW4gY2xhc3M9InNwYWNlciIgc3R5bGU9ImZsZXg6MSI+PC9zcGFuPjxidXR0b24gY2xhc3M9ImJ0biByZWQgaGlkZSIgaWQ9ImRlbCI+2K3YsNmBINin2YTYrNmH2KfYsjwvYnV0dG9uPjwvZGl2Pgo8L2Rpdj4KPGRpdiBjbGFzcz0idG9hc3QiIGlkPSJ0b2FzdCI+PC9kaXY+Cgo8c2NyaXB0Pgpjb25zdCAkID0gKGlkKSA9PiBkb2N1bWVudC5nZXRFbGVtZW50QnlJZChpZCk7CmNvbnN0IGFwaSA9IChwLCBiKSA9PiB7IGNvbnN0IGFjID0gbmV3IEFib3J0Q29udHJvbGxlcigpLCB0ID0gc2V0VGltZW91dCgoKSA9PiBhYy5hYm9ydCgpLCAyMDAwMCk7CiAgcmV0dXJuIGZldGNoKCcvYWRtaW4vYXBpLycgKyBwLCBiID8geyBtZXRob2Q6ICdQT1NUJywgaGVhZGVyczogeyAnQ29udGVudC1UeXBlJzogJ2FwcGxpY2F0aW9uL2pzb24nIH0sIGJvZHk6IEpTT04uc3RyaW5naWZ5KGIpLCBjcmVkZW50aWFsczogJ3NhbWUtb3JpZ2luJywgY2FjaGU6ICduby1zdG9yZScsIHNpZ25hbDogYWMuc2lnbmFsIH0gOiB7IGNyZWRlbnRpYWxzOiAnc2FtZS1vcmlnaW4nLCBjYWNoZTogJ25vLXN0b3JlJywgc2lnbmFsOiBhYy5zaWduYWwgfSkKICAudGhlbihhc3luYyAocikgPT4gKHsgb2s6IHIub2ssIC4uLihhd2FpdCByLmpzb24oKS5jYXRjaCgoKSA9PiAoe30pKSkgfSkpCiAgLmNhdGNoKCgpID0+ICh7IG9rOiBmYWxzZSwgZXJyb3I6ICfZhdinINmI2LXZhCDZhNmE2LPZitix2YHYsSDigJQg2KzYsdmR2Kgg2YXYsdipINir2KfZhtmK2KknIH0pKS5maW5hbGx5KCgpID0+IGNsZWFyVGltZW91dCh0KSk7IH07CmNvbnN0IGVzYyA9IChzKSA9PiBTdHJpbmcocyA/PyAnJykucmVwbGFjZSgvWyY8PiInXS9nLCAoYykgPT4gKHsgJyYnOiAnJmFtcDsnLCAnPCc6ICcmbHQ7JywgJz4nOiAnJmd0OycsICciJzogJyZxdW90OycsICInIjogJyYjMzk7JyB9W2NdKSk7CmNvbnN0IERBWSA9IDg2NDAwMDAwOwpjb25zdCBhZ28gPSAodCkgPT4geyBpZiAoIXQpIHJldHVybiAn4oCUJzsgY29uc3QgbSA9IE1hdGgucm91bmQoKERhdGUubm93KCkgLSB0KSAvIDYwMDAwKTsgcmV0dXJuIG0gPCAxID8gJ9in2YTYotmGJyA6IG0gPCA2MCA/IGAke219INiv2YLZitmC2KlgIDogbSA8IDE0NDAgPyBgJHtNYXRoLnJvdW5kKG0gLyA2MCl9INiz2KfYudipYCA6IGAke01hdGgucm91bmQobSAvIDE0NDApfSDZitmI2YVgOyB9Owpjb25zdCBkYXkgPSAodCkgPT4gdCA/IG5ldyBEYXRlKHQpLnRvSVNPU3RyaW5nKCkuc2xpY2UoMCwgMTApIDogJyc7CmNvbnN0IHByZXR0eSA9IChjKSA9PiBjLnJlcGxhY2UoLyhcZHs0fSkoXGR7NH0pLywgJyQxICQyJyk7CmxldCBkZXZzID0gW10sIHBsYXlsaXN0cyA9IFtdLCBmaWx0ZXIgPSAnYWxsJywgZWRpdGluZyA9IG51bGw7CgpmdW5jdGlvbiB0b2FzdCh0KSB7IGNvbnN0IGUgPSAkKCd0b2FzdCcpOyBlLnRleHRDb250ZW50ID0gdDsgZS5jbGFzc0xpc3QuYWRkKCdzaG93Jyk7IGNsZWFyVGltZW91dChlLl90KTsgZS5fdCA9IHNldFRpbWVvdXQoKCkgPT4gZS5jbGFzc0xpc3QucmVtb3ZlKCdzaG93JyksIDI2MDApOyB9CgpmdW5jdGlvbiBzdGF0ZShkKSB7CiAgY29uc3Qgbm93ID0gRGF0ZS5ub3coKTsKICBpZiAoIWQuYWN0aXZlKSByZXR1cm4geyBrOiAnb2ZmJywgdDogJ9mF2YjZgtmI2YEnIH07CiAgaWYgKGQuZXhwaXJlcyAmJiBkLmV4cGlyZXMgPCBub3cpIHJldHVybiB7IGs6ICdleHAnLCB0OiAn2YXZhtiq2YfZiicgfTsKICBpZiAoIWQuaGFzX2xvZ2luIHx8ICFkLnBsYXlsaXN0KSByZXR1cm4geyBrOiAnd2FpdCcsIHQ6ICfYqNin2YbYqti42KfYsSDYp9mE2KrZgdi52YrZhCcgfTsKICBpZiAoZC5leHBpcmVzICYmIGQuZXhwaXJlcyAtIG5vdyA8IDcgKiBEQVkpIHJldHVybiB7IGs6ICdzb29uJywgdDogYNmK2YbYqtmH2Yog2K7ZhNin2YQgJHtNYXRoLm1heCgxLCBNYXRoLmNlaWwoKGQuZXhwaXJlcyAtIG5vdykgLyBEQVkpKX0g2YrZiNmFYCB9OwogIHJldHVybiB7IGs6ICdvbicsIHQ6ICfYtNi62ZHYp9mEJyB9Owp9Ci8vIGNvbm5lY3RlZCA9IHRoZSBhcHAncyBvd24gc2lnbiBpbiB0aGUgbGFzdCAzIG1pbnV0ZXMgKDE3IERlYyAyMDI2OiBvdGhlciBjYWxscyBtYWRlIGEgVFYgdGhhdCB3YXMgb2ZmIGxvb2sgb24pCmNvbnN0IGlzT25saW5lID0gKGQpID0+IGQucGluZ190ICE9IG51bGwgPyAoZC5waW5nX3QgPiAwICYmIERhdGUubm93KCkgLSBkLnBpbmdfdCA8IDMgKiA2MDAwMCkgOiAoZC5zZWVuICYmIERhdGUubm93KCkgLSBkLnNlZW4gPCAzICogNjAwMDApOyAgIC8vIHRoZSBhcHAgc2F5cyBpdCBpcyBvcGVuIGV2ZXJ5IG1pbnV0ZSAoNSBEZWMgMjAyNikKLy8gd2hhdCB0aGUgZGV2aWNlIGlzIHdhdGNoaW5nIG5vdyAodG9sZCBieSB0aGUgYXBwIGV2ZXJ5IDEwMCBzKSBvciB3YXRjaGVkIGxhc3QKY29uc3QgS0lORCA9IHsgbGl2ZTogJ/Cfk7onLCBtb3ZpZTogJ/CfjqwnLCBzZXJpZXM6ICfwn46eJywgcmVjb3JkaW5nOiAn4o+6JywgdmlkZW86ICfilrYnIH07CmNvbnN0IGlzV2F0Y2hpbmcgPSAoZCkgPT4gZC5ub3dfdCAmJiBEYXRlLm5vdygpIC0gZC5ub3dfdCA8IDIgKiA2MDAwMDsgICAvLyB3aGF0IHBsYXlzIGlzIHNhaWQgZXZlcnkgNDUgcwovLyB3aGVyZSB0aGUgZGV2aWNlIGlzIG5vdywgZnJvbSBpdHMgaW50ZXJuZXQ6IGZsYWcgKyBjb3VudHJ5ICsgY2l0eSwgYW5kIPCflJIgd2hlbiBpdCBjb21lcyB0aHJvdWdoIG91ciBWUE4KY29uc3QgZmxhZyA9IChjKSA9PiBjICYmIGMubGVuZ3RoID09PSAyID8gU3RyaW5nLmZyb21Db2RlUG9pbnQoLi4uWy4uLmMudG9VcHBlckNhc2UoKV0ubWFwKCh4KSA9PiAxMjczOTcgKyB4LmNoYXJDb2RlQXQoMCkpKSA6ICcnOwpmdW5jdGlvbiB3aGVyZShkKSB7CiAgaWYgKCFkLmNvdW50cnkpIHJldHVybiAnJzsKICBsZXQgbiA9IGQuY291bnRyeTsgdHJ5IHsgbiA9IG5ldyBJbnRsLkRpc3BsYXlOYW1lcyhbJ2FyJ10sIHsgdHlwZTogJ3JlZ2lvbicgfSkub2YoZC5jb3VudHJ5KSB8fCBkLmNvdW50cnk7IH0gY2F0Y2ggKGUpIHt9CiAgY29uc3QgdiA9IGQub25fdnBuID8gJyA8c3BhbiBjbGFzcz0idnBub24iPvCflJIgVlBOINi02LrZkdin2YQ8L3NwYW4+JyA6IGQuaGFzX3ZwbiA/ICcgPHNwYW4gY2xhc3M9Im11dGVkIj7CtyBWUE4g2YXYt9mB2Yo8L3NwYW4+JyA6ICcnOwogIHJldHVybiBgPHNtYWxsIGNsYXNzPSJ3aGVyZSI+8J+TjSAke2ZsYWcoZC5jb3VudHJ5KX0gJHtlc2Mobil9JHtkLmNpdHkgPyAnIMK3ICcgKyBlc2MoZC5jaXR5KSA6ICcnfSR7dn08L3NtYWxsPmA7Cn0KZnVuY3Rpb24gd2F0Y2hpbmcoZCkgewogIGlmICghZC5ub3dfdCB8fCAhZC5ub3dfdGl0bGUpIHJldHVybiAnJzsKICBjb25zdCB3aGF0ID0gYCR7S0lORFtkLm5vd19raW5kXSB8fCAn4pa2J30gJHtlc2MoZC5ub3dfdGl0bGUpfSR7ZC5ub3dfcGxheWxpc3QgPyAnIDxzcGFuIGNsYXNzPSJtdXRlZCI+wrcgJyArIGVzYyhkLm5vd19wbGF5bGlzdCkgKyAnPC9zcGFuPicgOiAnJ31gOwogIHJldHVybiBpc1dhdGNoaW5nKGQpID8gYDxzbWFsbCBjbGFzcz0ibm93b24iPjxzcGFuIGNsYXNzPSJvbmxpbmUiPjwvc3Bhbj7Ziti02KfZh9ivINin2YTYotmGOiAke3doYXR9PC9zbWFsbD5gIDogYDxzbWFsbCBjbGFzcz0ibm93b2ZmIj7Yotiu2LEg2YXYtNin2YfYr9ipICjZgtio2YQgJHthZ28oZC5ub3dfdCl9KTogJHt3aGF0fTwvc21hbGw+YDsKfQoKYXN5bmMgZnVuY3Rpb24gaW5pdCgpIHsKICBjb25zdCBzID0gYXdhaXQgYXBpKCdzdGF0ZScpOwogIHBsYXlsaXN0cyA9IHMucGxheWxpc3RzIHx8IFtdOwogIGNvbnN0IG9wdHMgPSBwbGF5bGlzdHMubWFwKChwKSA9PiBgPG9wdGlvbiB2YWx1ZT0iJHtlc2MocCl9Ij4ke2VzYyhwKX08L29wdGlvbj5gKS5qb2luKCcnKTsKICAkKCdwbCcpLmlubmVySFRNTCA9IG9wdHM7ICQoJ3hwbCcpLmlubmVySFRNTCA9IG9wdHM7CiAgaWYgKHMuc2lnbmVkKSByZXR1cm4gc2hvdygpOwogICQoJ2xvZ2luJykuY2xhc3NMaXN0LnJlbW92ZSgnaGlkZScpOwogIGlmIChzLnNldHVwKSB7ICQoJ2x0JykudGV4dENvbnRlbnQgPSAn2KPZiNmEINmF2LHYqTog2KfYrtiq2KfYsSDZg9mE2YXYqSDYs9ixINmE2YTYpdiv2KfYsdipJzsgJCgnbGgnKS50ZXh0Q29udGVudCA9ICc4INij2K3YsdmBINi52YTZiSDYp9mE2KPZgtmELiDZh9in2Yog2KfZhNmD2YTZhdipINio2KrYr9iu2YTZgyDYudmE2Ykg2KfZhNmF2YjZgti5INmF2YYg2KPZiiDYrNmH2KfYsi4nOyAkKCdwdycpLmF1dG9jb21wbGV0ZSA9ICduZXctcGFzc3dvcmQnOyB9CiAgJCgncHcnKS5mb2N1cygpOwp9CiQoJ2dvJykub25jbGljayA9IGFzeW5jICgpID0+IHsKICBjb25zdCByID0gYXdhaXQgYXBpKCdsb2dpbicsIHsgcGFzc3dvcmQ6ICQoJ3B3JykudmFsdWUsIHNldHVwOiBuZXcgVVJMU2VhcmNoUGFyYW1zKGxvY2F0aW9uLnNlYXJjaCkuZ2V0KCdzZXR1cCcpIHx8ICcnIH0pOwogIGlmIChyLm9rKSB7ICQoJ3B3JykudmFsdWUgPSAnJzsgc2hvdygpOyB9IGVsc2UgJCgnbG0nKS50ZXh0Q29udGVudCA9IHIuZXJyb3IgfHwgJ9iu2LfYoyc7Cn07CiQoJ3B3Jykub25rZXlkb3duID0gKGUpID0+IHsgaWYgKGUua2V5ID09PSAnRW50ZXInKSAkKCdnbycpLmNsaWNrKCk7IH07CiQoJ291dCcpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7IGF3YWl0IGFwaSgnbG9nb3V0Jywge30pOyBsb2NhdGlvbi5yZWxvYWQoKTsgfTsKCmZ1bmN0aW9uIHNob3coKSB7ICQoJ2xvZ2luJykuY2xhc3NMaXN0LmFkZCgnaGlkZScpOyAkKCdhcHAnKS5jbGFzc0xpc3QucmVtb3ZlKCdoaWRlJyk7IGxvYWQoKTsgfQoKY29uc3QgVklFV1MgPSB7IGRhc2g6IFsn2YTZiNit2Kkg2KfZhNiq2K3Zg9mFJywgJ9mG2LjYsdipINiz2LHZiti52Kkg2LnZhNmJINmD2YQg2KfZhNij2KzZh9iy2KknXSwgZGV2czogWyfYp9mE2KPYrNmH2LLYqScsICfZg9mEINin2YTYstio2KfZitmGIOKAlCDYp9i22LrYtyDYudmE2Ykg2KPZiiDYrNmH2KfYsiDZhNiq2LnYr9mK2YTZhyddLCBwcm9tbzogWydQcm9tbyBjb2RlcycsICfZg9mEINmD2YjYryDYqNmK2LTYqti62YQg2YXYsdipINmI2K3Yr9ipINi52YTZiSDYrNmH2KfYsiDZiNin2K3YryddLCBwYXk6IFsn2KfZhNiv2YHYuScsICfYp9mE2YTZiiDYqNix2Kcg2KfZhNiv2KfYptix2Kkg2KjZitiv2YHYuSDigJQg2YjYp9mE2YTZiiDYrNmI2ZHYp9mH2Kcg2KjZitin2K7YryBQcm9tbyBjb2RlJ10sIGhlbHA6IFsn2LfYsdmK2YLYqSDYp9mE2KfYs9iq2K7Yr9in2YUnLCAn2K7Yt9mI2KfYqiDYs9ix2YrYudipJ10sIGVwZzogWyfYp9mE2K/ZhNmK2YQgKEVQRyknLCAn2YPZhCDZhdi12KfYr9ixINin2YTYr9mE2YrZhCDZiNmD2YQg2YLZhtin2Kk6INi02LrZkdin2YQg2YjZhNinINmI2KfZgtmB2Iwg2YjYtNmIINi52YTZitmH2Kcg2YfYs9mHJ10gfTsKbGV0IGN1clZpZXcgPSAnZGFzaCc7CmZ1bmN0aW9uIHZpZXcodikgewogIGN1clZpZXcgPSB2OwogIGRvY3VtZW50LnF1ZXJ5U2VsZWN0b3JBbGwoJy5uYXZbZGF0YS12XScpLmZvckVhY2goKG4pID0+IG4uY2xhc3NMaXN0LnRvZ2dsZSgnb24nLCBuLmRhdGFzZXQudiA9PT0gdikpOwogIGNvbnN0IG9uID0gZG9jdW1lbnQucXVlcnlTZWxlY3RvcignLm5hdi5vbicpOyBpZiAob24gJiYgb24uc2Nyb2xsSW50b1ZpZXcgJiYgaW5uZXJXaWR0aCA8PSA4MjApIG9uLnNjcm9sbEludG9WaWV3KHsgaW5saW5lOiAnY2VudGVyJywgYmxvY2s6ICduZWFyZXN0JyB9KTsKICBPYmplY3Qua2V5cyhWSUVXUykuZm9yRWFjaCgoaykgPT4gJCgndi0nICsgaykuY2xhc3NMaXN0LnRvZ2dsZSgnaGlkZScsIGsgIT09IHYpKTsKICAkKCd2dCcpLnRleHRDb250ZW50ID0gVklFV1Nbdl1bMF07ICQoJ3ZzJykudGV4dENvbnRlbnQgPSBWSUVXU1t2XVsxXTsKICBpZiAodiA9PT0gJ3Byb21vJykgbG9hZFByb21vcygpOwogIGlmICh2ID09PSAncGF5JykgbG9hZFBheSgpOwogIGlmICh2ID09PSAnZXBnJykgbG9hZEVwZygpOwp9Ci8vIC0tLS0tLS0tLS0gdGhlIGd1aWRlIG1vbml0b3IgKG93bmVyLCA4IERlYyAyMDI2KTogcmVhZCBmcm9tIHRoZSBlcGctc3RhdHVzIGJyYW5jaCwgbWFkZSBldmVyeSAzMCBtaW51dGVzIC0tLS0tLS0tLS0KY29uc3QgRVBHX1JBVyA9ICdodHRwczovL3Jhdy5naXRodWJ1c2VyY29udGVudC5jb20vU2F1ZGkyMzcyMy9VbmlmaWVkLU1FTkEtRVBHL2VwZy1zdGF0dXMvJzsKY29uc3QgU1QgPSB7IG9rOiBbJ9i02LrZkdin2YQnLCAncy1vbiddLCB3YXJuOiBbJ9in2YbYqtio2YcnLCAncy1zb29uJ10sIGRvd246IFsn2YjYp9mC2YEnLCAncy1leHAnXSB9Owpjb25zdCBDSF9TVCA9IHsgb2s6IFsn4pyTJywgJ3Mtb24nXSwgbm9uZTogWyfZhdinINil2YTZh9inINiv2YTZitmEJywgJ3MtZXhwJ10sIG1pc3Npbmc6IFsn2KfZhNiv2YTZitmEINmF2LQg2YjYp9i12YQnLCAncy1leHAnXSwgZW1wdHk6IFsn2KfZhNiv2YTZitmEINmB2KfYttmKJywgJ3Mtc29vbiddIH07CmNvbnN0IEhPVyA9IHsgd2ViOiAn2KXZhtiqINin2K7Yqtix2KrZhyDZhdmGINmH2YjZhicsIHJ1bGU6ICfZgtin2LnYr9ipINir2KfYqNiq2Kkg2KjYp9mE2YPZiNivJywgbWFwOiAn2YXYt9in2KjZgtipINin2YTYp9iz2YUgKGNoYW5uZWxfbWFwKScsIGF1dG86ICfZhdi32KfYqNmC2Kkg2KrZhNmC2KfYptmK2Kkg2KjYp9mE2KfYs9mFINmI2KfZhNiv2YjZhNipJywgJyc6ICfigJQnIH07CmNvbnN0IGhycyA9IChoKSA9PiBoID09IG51bGwgPyAn4oCUJyA6IGggPCA0OCA/IGAke01hdGgucm91bmQoaCl9INiz2KfYudipYCA6IGAkeyhoIC8gMjQpLnRvRml4ZWQoMSl9INmK2YjZhWA7CmNvbnN0IGhtID0gKHQpID0+IHQgPyBuZXcgRGF0ZSh0ICogMTAwMCkudG9Mb2NhbGVUaW1lU3RyaW5nKCdlbi1HQicsIHsgaG91cjogJzItZGlnaXQnLCBtaW51dGU6ICcyLWRpZ2l0JyB9KSA6ICcnOwpjb25zdCBzcGFuID0gKGEsIGIpID0+IGEgPyBgPHNwYW4gY2xhc3M9InRtIj4ke2htKGEpfeKAkyR7aG0oYil9PC9zcGFuPmAgOiAnJzsKLy8gY29sdW1ucyBvZiBhIHJvdyAodG9vbHMvZXBnX21vbml0b3IucHkpOiAwIGlkIDEgbmFtZSAyIGdyb3VwIDMgZ3VpZGUgNCBzdGF0ZSA1IG5vdyA2IG5leHQgNyBkZXNjIDggYWhlYWRfaCA5IGZpcnN0X3NlZW4KLy8gMTAga2luZCAxMSBraW5kX3VwZGF0ZWQgMTIgaG93IDEzIG5vd19zdGFydCAxNCBub3dfc3RvcCAxNSBuZXh0X3N0YXJ0IDE2IG5leHRfc3RvcCAxNyBuZXh0X2Rlc2MKbGV0IGVwZ1BsID0gJycsIGVwZ0RhdGEgPSBudWxsLCBlcGdGID0gJ2JhZCcsIGVwZ1N1bSA9IG51bGwsIGVwZ0lkcyA9IG51bGwsIGVwZ1BlbmRpbmcgPSB7fSwgZXBnQ2hlY2tpbmcgPSAwOwphc3luYyBmdW5jdGlvbiBsb2FkRXBnKCkgewogIGxldCBzOwogIHRyeSB7IHMgPSBhd2FpdCAoYXdhaXQgZmV0Y2goRVBHX1JBVyArICdzdW1tYXJ5Lmpzb24/dD0nICsgRGF0ZS5ub3coKSwgeyBjYWNoZTogJ25vLXN0b3JlJyB9KSkuanNvbigpOyB9CiAgY2F0Y2ggKGUpIHsgJCgnZXBnLXNyYycpLmlubmVySFRNTCA9ICc8dHI+PHRkIGNvbHNwYW49IjUiIGNsYXNzPSJlbXB0eSI+2YXYpyDZgtiv2LHYqiDYo9mC2LHYpyDYp9mE2YHYrdi1IOKAlCDYrNix2ZHYqCDZg9mF2KfZhiDYtNmI2Yo8L3RkPjwvdHI+JzsgcmV0dXJuOyB9CiAgY29uc3QgZnJlc2ggPSBlcGdDaGVja2luZyAmJiBzLnQgKiAxMDAwID4gZXBnQ2hlY2tpbmc7CiAgZXBnU3VtID0gczsKICAkKCdlcGctdCcpLnRleHRDb250ZW50ID0gJ9ii2K7YsSDZgdit2LUg2YLYqNmEICcgKyBhZ28ocy50ICogMTAwMCkgKyAoZXBnQ2hlY2tpbmcgJiYgIWZyZXNoID8gJyDCtyDYp9mE2YHYrdi1INin2YTYrNiv2YrYryDYtNi62ZHYp9mE4oCmJyA6ICcnKTsKICBpZiAoZnJlc2gpIHsgZXBnQ2hlY2tpbmcgPSAwOyB0b2FzdCgn2K7ZhNi1INin2YTZgdit2LUg4pyTJyk7IH0KICBjb25zdCBiYWQgPSBzLnNvdXJjZXMuZmlsdGVyKCh4KSA9PiB4LnN0YXRlICE9PSAnb2snKS5sZW5ndGg7CiAgY29uc3QgbWlzcyA9IHMucGxheWxpc3RzLnJlZHVjZSgoYSwgcCkgPT4gYSArIHAud2l0aG91dCwgMCksIG53ID0gcy5wbGF5bGlzdHMucmVkdWNlKChhLCBwKSA9PiBhICsgcC5uZXdfd2l0aG91dCwgMCk7CiAgJCgnZXBnLXN0YXRzJykuaW5uZXJIVE1MID0gW1sn2KfZhNij2K/ZhNipJywgcy5zb3VyY2VzLmxlbmd0aCwgJ3ZhcigtLXQyKSddLCBbJ9i02LrZkdin2YTYqScsIHMuc291cmNlcy5sZW5ndGggLSBiYWQsICd2YXIoLS1hKSddLCBbJ9io2K/Zh9inINin2YbYqtio2KfZhycsIGJhZCwgYmFkID8gJ3ZhcigtLXIpJyA6ICd2YXIoLS1hKSddLAogICAgWyfZgtmG2YjYp9iqINio2YTYpyDYr9mE2YrZhCcsIG1pc3MsICd2YXIoLS15KSddLCBbJ9is2K/Zitiv2Kkg2KjZhNinINiv2YTZitmEJywgbncsIG53ID8gJ3ZhcigtLXIpJyA6ICd2YXIoLS1hKSddXQogICAgLm1hcCgoW2wsIG4sIGNdKSA9PiBgPGRpdiBjbGFzcz0ic3RhdCI+PGRpdiBjbGFzcz0ibCI+PHNwYW4gY2xhc3M9ImRvdCIgc3R5bGU9ImJhY2tncm91bmQ6JHtjfSI+PC9zcGFuPiR7bH08L2Rpdj48ZGl2IGNsYXNzPSJuIj4ke259PC9kaXY+PC9kaXY+YCkuam9pbignJyk7CiAgJCgnZXBnLXNyYycpLmlubmVySFRNTCA9IHMuc291cmNlcy5tYXAoKHgpID0+IGA8dHI+PHRkPjxiPiR7ZXNjKHgubmFtZSl9PC9iPjxicj48c21hbGwgY2xhc3M9Im11dGVkIj4ke2VzYyh4LmZpbGUpfTwvc21hbGw+PC90ZD4KICAgIDx0ZD48c3BhbiBjbGFzcz0ic3QgJHtTVFt4LnN0YXRlXVsxXX0iPiR7U1RbeC5zdGF0ZV1bMF19PC9zcGFuPjxicj48c21hbGwgY2xhc3M9Im11dGVkIj4ke2VzYyh4LndoeSl9PC9zbWFsbD48L3RkPgogICAgPHRkPiR7aHJzKHguYWhlYWRfaCl9JHt4LmJ1aWx0ID8gYDxicj48c21hbGwgY2xhc3M9Im11dGVkIj4ke3gubmV4dDQ4fSDYqNix2YbYp9mF2Kwg2KjYp9mE2YAgNDgg2LPYp9i52Kk8L3NtYWxsPmAgOiAnJ308L3RkPjx0ZCBjbGFzcz0iaGlkZS1tIj4ke3gucHJvZ3JhbW1lc308L3RkPjx0ZCBjbGFzcz0iaGlkZS1tIG11dGVkIj4ke3gudXBkYXRlZCA/ICfZgtio2YQgJyArIGFnbyh4LnVwZGF0ZWQgKiAxMDAwKSA6ICfigJQnfTwvdGQ+PC90cj5gKS5qb2luKCcnKTsKICAkKCdlcGcta2luZHMnKS5pbm5lckhUTUwgPSBzLmtpbmRzLmZpbHRlcigoaykgPT4gay5jaGFubmVscykubWFwKChrKSA9PiBgPHRyPjx0ZD48Yj4ke2VzYyhrLm5hbWUpfTwvYj4ke2subGlua3MubGVuZ3RoID8gJzxicj48c21hbGwgY2xhc3M9Im11dGVkIj4nICsgay5saW5rcy5tYXAoKGwpID0+IGAke2VzYyhsLm5hbWUpfTogJHtsLndpdGh9IMK3ICR7aHJzKGwuYWhlYWRfaCl9YCkuam9pbignIMK3ICcpICsgJzwvc21hbGw+JyA6ICcnfTwvdGQ+CiAgICA8dGQ+JHtrLndpdGh9IC8gJHtrLmNoYW5uZWxzfTwvdGQ+PHRkPjxzcGFuIGNsYXNzPSJzdCAke1NUW2suc3RhdGVdWzFdfSI+JHtocnMoay5haGVhZF9oKX08L3NwYW4+PC90ZD48L3RyPmApLmpvaW4oJycpOwogICQoJ2VwZy1wbHMnKS5pbm5lckhUTUwgPSBzLnBsYXlsaXN0cy5maWx0ZXIoKHApID0+IHAuY2hhbm5lbHMpLm1hcCgocCkgPT4gYDxidXR0b24gY2xhc3M9ImNoaXAke3AucGxheWxpc3QgPT09IGVwZ1BsID8gJyBvbicgOiAnJ30iIGRhdGEtcGw9IiR7ZXNjKHAucGxheWxpc3QpfSI+JHtlc2MocC5wbGF5bGlzdCl9IMK3ICR7cC53aXRob3V0fSDYqNmE2Kcg2K/ZhNmK2YQke3AubmV3X3dpdGhvdXQgPyAnIMK3ICcgKyBwLm5ld193aXRob3V0ICsgJyDYrNiv2YrYr9ipJyA6ICcnfTwvYnV0dG9uPmApLmpvaW4oJycpOwogICQoJ2VwZy1wbHMnKS5xdWVyeVNlbGVjdG9yQWxsKCdbZGF0YS1wbF0nKS5mb3JFYWNoKChiKSA9PiBiLm9uY2xpY2sgPSAoKSA9PiBvcGVuUGwoYi5kYXRhc2V0LnBsKSk7CiAgbG9hZFBlbmRpbmcoKTsgbG9hZFJ1bnMoKTsKICBpZiAoIWVwZ1BsIHx8IGZyZXNoKSBvcGVuUGwoZXBnUGwgfHwgKHMucGxheWxpc3RzLmZpbmQoKHApID0+IHAucGxheWxpc3QgPT09ICdzdHJvbmcnKSB8fCBzLnBsYXlsaXN0c1swXSkucGxheWxpc3QpOyBlbHNlIGRyYXdFcGcoKTsKfQovLyBndWlkZSBjaG9pY2VzIHNlbnQgZnJvbSBoZXJlIHRoYXQgR2l0SHViIGhhcyBub3Qgd3JpdHRlbiB5ZXQgKHh0cmVhbS9lcGdfd2ViX2FwcGxpZWQuanNvbiBrZWVwcyB0aGUgbGFzdCBvbmUgd3JpdHRlbikKYXN5bmMgZnVuY3Rpb24gbG9hZFBlbmRpbmcoKSB7CiAgdHJ5IHsKICAgIGNvbnN0IFtlLCBhXSA9IGF3YWl0IFByb21pc2UuYWxsKFthcGkoJ2VwZy1lZGl0cycpLCBmZXRjaCgnaHR0cHM6Ly9yYXcuZ2l0aHVidXNlcmNvbnRlbnQuY29tL1NhdWRpMjM3MjMvVW5pZmllZC1NRU5BLUVQRy9tYWluL3h0cmVhbS9lcGdfd2ViX2FwcGxpZWQuanNvbj90PScgKyBEYXRlLm5vdygpLCB7IGNhY2hlOiAnbm8tc3RvcmUnIH0pLnRoZW4oKHIpID0+IHIub2sgPyByLmpzb24oKSA6IHsgbGFzdDogMCB9KS5jYXRjaCgoKSA9PiAoeyBsYXN0OiAwIH0pKV0pOwogICAgY29uc3QgbGFzdCA9ICsoYS5sYXN0IHx8IDApLCBtID0ge307CiAgICAoZS5lZGl0cyB8fCBbXSkuZm9yRWFjaCgoeCkgPT4geyBjb25zdCBrID0geC5wbCArICc6JyArIHguc2lkOyBpZiAoIW1ba10gfHwgbVtrXS5pZCA8IHguaWQpIG1ba10gPSB4OyB9KTsKICAgIC8vIGEgY2hvaWNlIHdyaXR0ZW4gdG8gR2l0SHViIGNvdW50cyBhcyBwZW5kaW5nIHVudGlsIHRoZSBndWlkZSBjaGVjayBhZnRlciBpdCBzaG93cyBpdAogICAgZXBnUGVuZGluZyA9IHt9OyBPYmplY3QuZW50cmllcyhtKS5mb3JFYWNoKChbaywgeF0pID0+IHsgaWYgKHguaWQgPiBsYXN0IHx8IChlcGdTdW0gJiYgeC50ID4gZXBnU3VtLnQgKiAxMDAwKSkgZXBnUGVuZGluZ1trXSA9IHg7IH0pOwogICAgZHJhd0VwZygpOwogIH0gY2F0Y2ggKGVycikgeyB9Cn0KYXN5bmMgZnVuY3Rpb24gb3BlblBsKHBsKSB7CiAgZXBnUGwgPSBwbDsgZG9jdW1lbnQucXVlcnlTZWxlY3RvckFsbCgnI2VwZy1wbHMgLmNoaXAnKS5mb3JFYWNoKChiKSA9PiBiLmNsYXNzTGlzdC50b2dnbGUoJ29uJywgYi5kYXRhc2V0LnBsID09PSBwbCkpOwogICQoJ2VwZy1jaCcpLmlubmVySFRNTCA9ICc8dHI+PHRkIGNvbHNwYW49IjQiIGNsYXNzPSJlbXB0eSI+4oCmPC90ZD48L3RyPic7CiAgdHJ5IHsgZXBnRGF0YSA9IGF3YWl0IChhd2FpdCBmZXRjaChFUEdfUkFXICsgcGwgKyAnLmpzb24/dD0nICsgRGF0ZS5ub3coKSwgeyBjYWNoZTogJ25vLXN0b3JlJyB9KSkuanNvbigpOyB9IGNhdGNoIChlKSB7IGVwZ0RhdGEgPSBudWxsOyB9CiAgY29uc3QgZ3MgPSBlcGdEYXRhID8gWy4uLm5ldyBTZXQoZXBnRGF0YS5yb3dzLm1hcCgocikgPT4gclsyXSkpXSA6IFtdLCBjdXIgPSAkKCdlcGctZycpLnZhbHVlOwogICQoJ2VwZy1nJykuaW5uZXJIVE1MID0gJzxvcHRpb24gdmFsdWU9IiI+2YPZhCDYp9mE2YXYrNmF2YjYudin2Ko8L29wdGlvbj4nICsgZ3MubWFwKChnKSA9PiBgPG9wdGlvbiR7ZyA9PT0gY3VyID8gJyBzZWxlY3RlZCcgOiAnJ30+JHtlc2MoZyl9PC9vcHRpb24+YCkuam9pbignJyk7CiAgZHJhd0VwZygpOwp9CmZ1bmN0aW9uIGVwZ1Jvd1N0YXRlKHIpIHsgcmV0dXJuIGVwZ1BlbmRpbmdbZXBnUGwgKyAnOicgKyByWzBdXSA/ICdwZW5kaW5nJyA6IHJbNF07IH0KZnVuY3Rpb24gZHJhd0VwZygpIHsKICBjb25zdCBGID0gW1snYmFkJywgJ9io2YTYpyDYr9mE2YrZhCddLCBbJ25ldycsICfYrNiv2YrYr9ipINio2YTYpyDYr9mE2YrZhCddLCBbJ2xvdycsICfYqNix2KfZhdis2YfYpyDZgtmE2YrZhNipICjYo9mC2YQg2YXZhiAyNCDYs9in2LnYqSknXSwgWyd3ZWInLCAn2KfYrtiq2LHYqtmH2Kcg2YXZhiDZh9mI2YYnXSwgWydhbGwnLCAn2KfZhNmD2YQnXV07CiAgJCgnZXBnLWYnKS5pbm5lckhUTUwgPSBGLm1hcCgoW2ssIGxdKSA9PiBgPGJ1dHRvbiBjbGFzcz0iY2hpcCR7ZXBnRiA9PT0gayA/ICcgb24nIDogJyd9IiBkYXRhLWY9IiR7a30iPiR7bH08L2J1dHRvbj5gKS5qb2luKCcnKTsKICAkKCdlcGctZicpLnF1ZXJ5U2VsZWN0b3JBbGwoJ1tkYXRhLWZdJykuZm9yRWFjaCgoYikgPT4gYi5vbmNsaWNrID0gKCkgPT4geyBlcGdGID0gYi5kYXRhc2V0LmY7IGRyYXdFcGcoKTsgfSk7CiAgaWYgKCFlcGdEYXRhKSB7ICQoJ2VwZy1jaCcpLmlubmVySFRNTCA9ICc8dHI+PHRkIGNvbHNwYW49IjQiIGNsYXNzPSJlbXB0eSI+2YXYpyDZgdmKINio2YrYp9mG2KfYqiDZhNmH2KfZiiDYp9mE2YAgcGxheWxpc3Q8L3RkPjwvdHI+JzsgcmV0dXJuOyB9CiAgY29uc3QgcSA9ICQoJ2VwZy1xJykudmFsdWUudHJpbSgpLnRvTG93ZXJDYXNlKCksIGcgPSAkKCdlcGctZycpLnZhbHVlLCB3ZWVrID0gRGF0ZS5ub3coKSAvIDEwMDAgLSA3ICogODY0MDA7CiAgbGV0IHJvd3MgPSBlcGdEYXRhLnJvd3MuZmlsdGVyKChyKSA9PiBlcGdGID09PSAnYWxsJyB8fCAoZXBnRiA9PT0gJ2xvdycgPyByWzRdID09PSAnb2snICYmIHJbOF0gIT0gbnVsbCAmJiByWzhdIDwgMjQKICAgIDogZXBnRiA9PT0gJ3dlYicgPyByWzEyXSA9PT0gJ3dlYicgfHwgZXBnUGVuZGluZ1tlcGdQbCArICc6JyArIHJbMF1dIDogcls0XSAhPT0gJ29rJyAmJiAoZXBnRiA9PT0gJ2JhZCcgfHwgcls5XSA+PSB3ZWVrKSkpOwogIGlmIChnKSByb3dzID0gcm93cy5maWx0ZXIoKHIpID0+IHJbMl0gPT09IGcpOwogIGlmIChxKSByb3dzID0gcm93cy5maWx0ZXIoKHIpID0+IChyWzFdICsgJyAnICsgclsyXSArICcgJyArIHJbM10gKyAnICcgKyByWzVdKS50b0xvd2VyQ2FzZSgpLmluY2x1ZGVzKHEpKTsKICByb3dzLnNvcnQoKGEsIGIpID0+IChiWzldID49IHdlZWspIC0gKGFbOV0gPj0gd2VlaykgfHwgYVsyXS5sb2NhbGVDb21wYXJlKGJbMl0pKTsKICBjb25zdCBzaG93biA9IHJvd3Muc2xpY2UoMCwgNDAwKTsKICAkKCdlcGctY2gnKS5pbm5lckhUTUwgPSBzaG93bi5sZW5ndGggPyBzaG93bi5tYXAoKHIpID0+IHsKICAgIGNvbnN0IHBlbmQgPSBlcGdQZW5kaW5nW2VwZ1BsICsgJzonICsgclswXV07CiAgICByZXR1cm4gYDx0ciBkYXRhLXNpZD0iJHtyWzBdfSI+PHRkPjxiPiR7ZXNjKHJbMV0pfTwvYj4ke3JbOV0gPj0gd2VlayAmJiByWzRdICE9PSAnb2snID8gJyA8c3BhbiBjbGFzcz0ic3Qgcy1zb29uIj7YrNiv2YrYr9ipPC9zcGFuPicgOiAnJ308c21hbGwgY2xhc3M9Im11dGVkIiBkYXRhLW0+JHtlc2MoclsyXSl9PC9zbWFsbD48L3RkPjx0ZCBjbGFzcz0ibXV0ZWQgaGlkZS1tIj4ke2VzYyhyWzJdKX08L3RkPgogICAgPHRkPiR7cGVuZCA/ICc8c3BhbiBjbGFzcz0ic3Qgcy13YWl0Ij7ij7Mg2KjZitiq2LfYqNmR2YI8L3NwYW4+JyA6IGA8c3BhbiBjbGFzcz0ic3QgJHtDSF9TVFtyWzRdXVsxXX0iPiR7Q0hfU1Rbcls0XV1bMF19PC9zcGFuPmB9JHtyWzNdID8gJzxicj48c21hbGwgY2xhc3M9Im11dGVkIGNvZGUiPicgKyBlc2MoclszXSkgKyAnPC9zbWFsbD4nIDogJyd9JHtyWzEyXSA9PT0gJ3dlYicgPyAnIDxzcGFuIGNsYXNzPSJwaWxsIj7ZhdmGINmH2YjZhjwvc3Bhbj4nIDogJyd9JHtyWzRdID09PSAnb2snICYmIHJbOF0gIT0gbnVsbCAmJiByWzhdIDwgMjQgPyAnPGJyPjxzbWFsbCBjbGFzcz0icy1zb29uIj7YqNin2YLZiiAnICsgaHJzKHJbOF0pICsgJzwvc21hbGw+JyA6ICcnfTxicj48YnV0dG9uIGNsYXNzPSJidG4gZ2hvc3Qgc20gZWNoZyIgdHlwZT0iYnV0dG9uIj7inI/vuI8g2LrZitmR2LEg2KfZhNiv2YTZitmEPC9idXR0b24+PC90ZD4KICAgIDx0ZD4ke3JbNV0gPyBzcGFuKHJbMTNdLCByWzE0XSkgKyAnIDxiPicgKyBlc2Mocls1XSkgKyAnPC9iPicgOiAnPHNwYW4gY2xhc3M9Im11dGVkIj7igJQ8L3NwYW4+J30ke3JbNl0gPyAnPGJyPjxzbWFsbCBjbGFzcz0ibXV0ZWQiPicgKyAoclsxNV0gPyBobShyWzE1XSkgKyAnICcgOiAn2KjYudiv2YfYpzogJykgKyBlc2Mocls2XSkgKyAnPC9zbWFsbD4nIDogJyd9JHtyWzddID8gJzxicj48c21hbGwgY2xhc3M9Im11dGVkIj4nICsgZXNjKHJbN10uc2xpY2UoMCwgMTQwKSkgKyAocls3XS5sZW5ndGggPiAxNDAgPyAn4oCmJyA6ICcnKSArICc8L3NtYWxsPicgOiAnJ308L3RkPjwvdHI+YDsKICB9KS5qb2luKCcnKSA6ICc8dHI+PHRkIGNvbHNwYW49IjQiIGNsYXNzPSJlbXB0eSI+2YjZhNinINmC2YbYp9ipIPCfkYw8L3RkPjwvdHI+JzsKICAkKCdlcGctY2gnKS5xdWVyeVNlbGVjdG9yQWxsKCd0cltkYXRhLXNpZF0nKS5mb3JFYWNoKCh0cikgPT4gdHIub25jbGljayA9ICgpID0+IG9wZW5DaGFuKCt0ci5kYXRhc2V0LnNpZCkpOwogICQoJ2VwZy1tb3JlJykudGV4dENvbnRlbnQgPSByb3dzLmxlbmd0aCA+IHNob3duLmxlbmd0aCA/IGDYqNmK2KjZitmR2YYg2KPZiNmEICR7c2hvd24ubGVuZ3RofSDZhdmGICR7cm93cy5sZW5ndGh9IOKAlCDYp9iz2KrYudmF2YQg2KfZhNio2K3YqyDYo9mIINin2YTZhdis2YXZiNi52KlgIDogYCR7cm93cy5sZW5ndGh9INmC2YbYp9ipYDsKfQokKCdlcGctcScpLm9uaW5wdXQgPSAoKSA9PiBkcmF3RXBnKCk7CiQoJ2VwZy1nJykub25jaGFuZ2UgPSAoKSA9PiBkcmF3RXBnKCk7CiQoJ2VwZy1jaGVjaycpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgY29uc3QgciA9IGF3YWl0IGFwaSgnZXBnLWNoZWNrJywge30pOwogIGlmICghci5vaykgcmV0dXJuIHRvYXN0KCfZhdinINiy2KjYtyDigJQg2KzYsdmR2Kgg2YPZhdin2YYg2YXYsdipJyk7CiAgZXBnQ2hlY2tpbmcgPSBEYXRlLm5vdygpOyB0b2FzdCgn2LfZhNio2Kog2YHYrdi1INis2K/ZitivIOKAlCDYp9mE2YbYqtmK2KzYqSDYrtmE2KfZhCDYr9mC2YrZgtipINij2Ygg2KvZhtiq2YrZhicpOwogICQoJ2VwZy10JykudGV4dENvbnRlbnQgKz0gJyDCtyDYp9mE2YHYrdi1INin2YTYrNiv2YrYryDYtNi62ZHYp9mE4oCmJzsKfTsKLy8gdGhlIGJ1aWxkcyBiZWhpbmQgdGhlIGd1aWRlcywgc3RhcnRlZCBhbmQgZm9sbG93ZWQgZnJvbSBoZXJlIChvd25lciwgOCBEZWMgMjAyNjogIm5vdCB0aHJvdWdoIEdpdEh1YiwgYW5kIG1vcmUKLy8gaW5mb3JtYXRpb24iKTogR2l0SHViJ3MgcHVibGljIGxpc3Qgb2YgcnVucywgcmVhZCBzdHJhaWdodCBmcm9tIHRoZSBwYWdlCmNvbnN0IFJVTlMgPSBbWyd1cGRhdGVfYWxsX2VwZy55bWwnLCAn2KjZhtin2KEg2YPZhCDYp9mE2KPYr9mE2KknXSwgWyd1cGRhdGVfYXJnb25fZXBnLnltbCcsICfYqtit2K/ZitirINin2YTZgtmG2YjYp9iqJ10sIFsnZXBnX21vbml0b3IueW1sJywgJ9mB2K3YtSDYp9mE2KPYr9mE2KknXSwgWydlcGdfYXBwbHkueW1sJywgJ9iq2LrZitmK2LEg2K/ZhNmK2YQg2YLZhtin2KknXV07CmxldCBydW5Bc2tlZCA9IHt9OwpsZXQgcnVuc0F0ID0gMDsKYXN5bmMgZnVuY3Rpb24gbG9hZFJ1bnMoZm9yY2UpIHsKICBpZiAoIWZvcmNlICYmIERhdGUubm93KCkgLSBydW5zQXQgPCA2MDAwMCkgcmV0dXJuOwogIHJ1bnNBdCA9IERhdGUubm93KCk7CiAgLy8gb25lIHJlcXVlc3QgZm9yIGFsbCBmb3VyIChHaXRIdWIgYW5zd2VycyBhIHBhZ2UgNjAgdGltZXMgYW4gaG91ciB3aXRob3V0IGEgbG9naW4pCiAgbGV0IGFsbCA9IFtdOwogIHRyeSB7IGFsbCA9IChhd2FpdCAoYXdhaXQgZmV0Y2goJ2h0dHBzOi8vYXBpLmdpdGh1Yi5jb20vcmVwb3MvU2F1ZGkyMzcyMy9VbmlmaWVkLU1FTkEtRVBHL2FjdGlvbnMvcnVucz9wZXJfcGFnZT02MCcsIHsgY2FjaGU6ICduby1zdG9yZScgfSkpLmpzb24oKSkud29ya2Zsb3dfcnVucyB8fCBbXTsgfSBjYXRjaCAoZSkgeyB9CiAgaWYgKCFhbGwubGVuZ3RoICYmICQoJ2VwZy1ydW5zJykuY2hpbGRyZW4ubGVuZ3RoKSByZXR1cm47CiAgY29uc3Qgcm93cyA9IFJVTlMubWFwKChbd2YsIG5hbWVdKSA9PiBbd2YsIG5hbWUsIGFsbC5maW5kKChyKSA9PiAoci5wYXRoIHx8ICcnKS5lbmRzV2l0aCgnLycgKyB3ZikpXSk7CiAgJCgnZXBnLXJ1bnMnKS5pbm5lckhUTUwgPSByb3dzLm1hcCgoW3dmLCBuYW1lLCByXSkgPT4gewogICAgY29uc3QgYXNrZWQgPSBydW5Bc2tlZFt3Zl0gJiYgKCFyIHx8IERhdGUucGFyc2Uoci5jcmVhdGVkX2F0KSA8IHJ1bkFza2VkW3dmXSAtIDYwMDAwKTsKICAgIGxldCBzdCA9ICc8c3BhbiBjbGFzcz0ibXV0ZWQiPuKAlDwvc3Bhbj4nLCB0b29rID0gJyc7CiAgICBpZiAoYXNrZWQpIHN0ID0gJzxzcGFuIGNsYXNzPSJzdCBzLXdhaXQiPuKPsyDYt9mE2KjYqtmHIOKAlCDYqNmK2KjZhNmR2LQg2K7ZhNin2YQgMzAg2KvYp9mG2YrYqTwvc3Bhbj4nOwogICAgZWxzZSBpZiAocikgewogICAgICBjb25zdCB0MCA9IERhdGUucGFyc2Uoci5ydW5fc3RhcnRlZF9hdCB8fCByLmNyZWF0ZWRfYXQpLCB0MSA9IHIuc3RhdHVzID09PSAnY29tcGxldGVkJyA/IERhdGUucGFyc2Uoci51cGRhdGVkX2F0KSA6IERhdGUubm93KCk7CiAgICAgIHRvb2sgPSBNYXRoLm1heCgxLCBNYXRoLnJvdW5kKCh0MSAtIHQwKSAvIDYwMDAwKSkgKyAnINiv2YLZitmC2KknOwogICAgICBzdCA9IHIuc3RhdHVzICE9PSAnY29tcGxldGVkJyA/IGA8c3BhbiBjbGFzcz0ic3Qgcy13YWl0Ij7ij7Mg2LTYutmR2KfZhCDZh9iz2Yc8L3NwYW4+YAogICAgICAgIDogci5jb25jbHVzaW9uID09PSAnc3VjY2VzcycgPyAnPHNwYW4gY2xhc3M9InN0IHMtb24iPuKckyDYrtmE2LUg2KrZhdin2YU8L3NwYW4+JwogICAgICAgIDogci5jb25jbHVzaW9uID09PSAnY2FuY2VsbGVkJyA/ICc8c3BhbiBjbGFzcz0ic3Qgcy1vZmYiPtij2Y/ZhNi62Yo8L3NwYW4+JyA6ICc8c3BhbiBjbGFzcz0ic3Qgcy1leHAiPuKclyDZhdinINiy2KjYtzwvc3Bhbj4nOwogICAgfQogICAgcmV0dXJuIGA8dHI+PHRkPjxiPiR7bmFtZX08L2I+PC90ZD48dGQ+JHtzdH08L3RkPjx0ZCBjbGFzcz0iaGlkZS1tIG11dGVkIj4ke3IgPyAn2YLYqNmEICcgKyBhZ28oRGF0ZS5wYXJzZShyLnJ1bl9zdGFydGVkX2F0IHx8IHIuY3JlYXRlZF9hdCkpIDogJ+KAlCd9PC90ZD48dGQgY2xhc3M9ImhpZGUtbSBtdXRlZCI+JHt0b29rfTwvdGQ+PC90cj5gOwogIH0pLmpvaW4oJycpOwp9CmRvY3VtZW50LnF1ZXJ5U2VsZWN0b3JBbGwoJ1tkYXRhLXJ1bl0nKS5mb3JFYWNoKChiKSA9PiBiLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgY29uc3Qgd2hhdCA9IGIuZGF0YXNldC5ydW4sIHdmID0gd2hhdCA9PT0gJ2FsbCcgPyAndXBkYXRlX2FsbF9lcGcueW1sJyA6ICd1cGRhdGVfYXJnb25fZXBnLnltbCc7CiAgaWYgKCFjb25maXJtKHdoYXQgPT09ICdhbGwnID8gJ9ij2KjZhtmKINmD2YQg2KfZhNij2K/ZhNipINmF2YYg2KzYr9mK2K/YnyAoMTDigJMyMCDYr9mC2YrZgtipKScgOiAn2KPYrdiv2ZHYqyDYo9iv2YTYqSDYp9mE2YLZhtmI2KfYqiDYqNmD2YQg2KfZhNmAIHBsYXlsaXN0c9ifICg14oCTMTAg2K/Zgtin2KbZgiknKSkgcmV0dXJuOwogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ2VwZy1ydW4nLCB7IHdoYXQgfSk7CiAgaWYgKCFyLm9rKSByZXR1cm4gdG9hc3QoJ9mF2Kcg2LLYqNi3IOKAlCDYrNix2ZHYqCDZg9mF2KfZhiDZhdix2KknKTsKICBydW5Bc2tlZFt3Zl0gPSBEYXRlLm5vdygpOyB0b2FzdCgn2KrZhdin2YUg4oCUINio2YrYqNmE2ZHYtCDYrtmE2KfZhCAzMCDYq9in2YbZitip2Iwg2YjYqNiq2LTZiNmBINit2KfZhNiq2Ycg2YfZiNmGJyk7IGxvYWRSdW5zKHRydWUpOwp9KTsKc2V0SW50ZXJ2YWwoKCkgPT4geyBpZiAoISQoJ3YtZXBnJykuY2xhc3NMaXN0LmNvbnRhaW5zKCdoaWRlJykgJiYgIWRvY3VtZW50LmhpZGRlbikgbG9hZFJ1bnModHJ1ZSk7IH0sIDkwMDAwKTsKLy8gYSBjaGVjayBhc2tlZCBmb3IsIG9yIGEgY2hvaWNlIGJlaW5nIHdyaXR0ZW46IGxvb2sgYWdhaW4gZXZlcnkgMzAgc2Vjb25kcyB3aGlsZSB0aGUgRVBHIHBhZ2UgaXMgb3BlbgpzZXRJbnRlcnZhbCgoKSA9PiB7IGlmICghJCgndi1lcGcnKS5jbGFzc0xpc3QuY29udGFpbnMoJ2hpZGUnKSAmJiAoZXBnQ2hlY2tpbmcgfHwgT2JqZWN0LmtleXMoZXBnUGVuZGluZykubGVuZ3RoKSkgbG9hZEVwZygpOyB9LCAzMDAwMCk7Ci8vIC0tLS0tLS0tLS0gb25lIGNoYW5uZWw6IHRoZSB3aG9sZSBwcm9ncmFtbWUsIHdoZXJlIGl0cyBndWlkZSBjb21lcyBmcm9tLCBhbmQgY2hhbmdpbmcgaXQgLS0tLS0tLS0tLQpsZXQgZWNoYW4gPSBudWxsLCBlcGljayA9IG51bGw7CmZ1bmN0aW9uIGNvdW50cnkocikgewogIC8vIHRoZSBjaGFubmVsJ3MgY291bnRyeSwgZnJvbSBpdHMgZ3VpZGUgaWQgKCIuYWUiLCAiUGxheWxpc3QuQUUx4oCmIikgb3IgaXRzIGdyb3VwICgiQVJ8IiwgIvCfh6bwn4eqIikKICBjb25zdCBpZCA9IHJbM10gfHwgJyc7CiAgbGV0IG0gPSBpZC5tYXRjaCgvXC4oW2Etel17Mn0pJC9pKSB8fCBpZC5tYXRjaCgvUGxheWxpc3RcLihbQS1aXXsyfSlcZC8pIHx8IGlkLm1hdGNoKC9eW2Etel06KFtBLVpdezJ9KVxkLyk7CiAgaWYgKG0pIHJldHVybiBtWzFdLnRvTG93ZXJDYXNlKCk7CiAgY29uc3QgZmwgPSBbLi4uKHJbMl0gfHwgJycpXS5maWx0ZXIoKGMpID0+IGMuY29kZVBvaW50QXQoMCkgPj0gMHgxRjFFNiAmJiBjLmNvZGVQb2ludEF0KDApIDw9IDB4MUYxRkYpLm1hcCgoYykgPT4gU3RyaW5nLmZyb21DaGFyQ29kZShjLmNvZGVQb2ludEF0KDApIC0gMHgxRjFFNiArIDk3KSkuam9pbignJyk7CiAgaWYgKGZsLmxlbmd0aCA+PSAyKSByZXR1cm4gZmwuc2xpY2UoMCwgMik7CiAgbSA9IChyWzJdIHx8ICcnKS5tYXRjaCgvXlxzKihbQS1aXXsyfSlccypbfDpdLyk7IHJldHVybiBtID8gbVsxXS50b0xvd2VyQ2FzZSgpIDogJyc7Cn0KY29uc3QgY2xlYW5OYW1lID0gKG4pID0+IG4ucmVwbGFjZSgvXlteQS1aYS162IAt278wLTldKy8sICcnKS5yZXBsYWNlKC9eXHMqW0EtWl17Miw0fVxzKlt8Ol1ccyovLCAnJykucmVwbGFjZSgvXGIoVUhEfEZIRHxIRHxTRHxIRVZDfDRLfDhLfFJBV3xIMjY1KVxiL2dpLCAnJykucmVwbGFjZSgvW+G0rC3htZvigbAt4oG5XSsvZywgJycpLnRyaW0oKTsKYXN5bmMgZnVuY3Rpb24gb3BlbkNoYW4oc2lkKSB7CiAgY29uc3QgciA9IGVwZ0RhdGEgJiYgZXBnRGF0YS5yb3dzLmZpbmQoKHgpID0+IHhbMF0gPT09IHNpZCk7IGlmICghcikgcmV0dXJuOwogIGVjaGFuID0gcjsgZXBpY2sgPSBudWxsOwogIGNvbnN0IGtpbmRzID0gKGVwZ0lkcyAmJiBlcGdJZHMubmFtZXMpIHx8IHt9LCBwZW5kID0gZXBnUGVuZGluZ1tlcGdQbCArICc6JyArIHNpZF07CiAgJCgnZXQnKS50ZXh0Q29udGVudCA9IHJbMV07ICQoJ2VzdWInKS5pbm5lckhUTUwgPSBgJHtlc2MoclsyXSl9IMK3ICR7ZXNjKGVwZ1BsKX0gwrcgPHNwYW4gY2xhc3M9ImNvZGUiPiR7clswXX08L3NwYW4+YDsKICAkKCdlYm9keScpLmlubmVySFRNTCA9IGAKICAgIDxkaXYgY2xhc3M9InNlYyI+PGgzPvCfk7og2YfYs9mHPC9oMz4ke3JbNV0gPyBgPGRpdiBjbGFzcz0icHJvZyI+JHtzcGFuKHJbMTNdLCByWzE0XSl9PGI+JHtlc2Mocls1XSl9PC9iPiR7cls3XSA/ICc8cD4nICsgZXNjKHJbN10pICsgJzwvcD4nIDogJzxwIGNsYXNzPSJtdXRlZCI+2YXYpyDZgdmKINmI2LXZgSDZhNmH2KfYryDYp9mE2KjYsdmG2KfZhdisPC9wPid9PC9kaXY+YCA6ICc8cCBjbGFzcz0ibXV0ZWQiPtmF2Kcg2YHZiiDYqNix2YbYp9mF2Kwg2YfYs9mHPC9wPid9CiAgICAgICR7cls2XSA/IGA8aDMgc3R5bGU9Im1hcmdpbi10b3A6MTRweCI+4o+tINio2LnYr9mH2Kc8L2gzPjxkaXYgY2xhc3M9InByb2ciPiR7c3BhbihyWzE1XSwgclsxNl0pfTxiPiR7ZXNjKHJbNl0pfTwvYj4ke3JbMTddID8gJzxwPicgKyBlc2MoclsxN10pICsgJzwvcD4nIDogJyd9PC9kaXY+YCA6ICcnfTwvZGl2PgogICAgPGRpdiBjbGFzcz0ic2VjIj48aDM+8J+UjiDZhdmGINmI2YrZhiDYrNin2Yog2K/ZhNmK2YTZh9inPC9oMz48ZGl2IGNsYXNzPSJrdiI+CiAgICAgIDxzcGFuPtin2YTYrdin2YTYqTwvc3Bhbj48c3Bhbj4ke3BlbmQgPyAnPHNwYW4gY2xhc3M9InN0IHMtd2FpdCI+4o+zINio2YrYqti32KjZkdmCOiAnICsgZXNjKHBlbmQuZXBnID09PSAnLScgPyAn2KjYr9mI2YYg2K/ZhNmK2YQnIDogcGVuZC5lcGcgfHwgJ9ix2KzZiNi5INmE2YTYqtmE2YLYp9im2YonKSArICc8L3NwYW4+JyA6IGA8c3BhbiBjbGFzcz0ic3QgJHtDSF9TVFtyWzRdXVsxXX0iPiR7Q0hfU1Rbcls0XV1bMF19PC9zcGFuPmB9PC9zcGFuPgogICAgICA8c3Bhbj7Yp9mE2K/ZhNmK2YQ8L3NwYW4+PHNwYW4gY2xhc3M9ImNvZGUiIHN0eWxlPSJ3aGl0ZS1zcGFjZTpub3JtYWw7d29yZC1icmVhazpicmVhay1hbGwiPiR7ZXNjKHJbM10gfHwgJ+KAlCcpfTwvc3Bhbj4KICAgICAgPHNwYW4+2KfZhNmF2LXYr9ixPC9zcGFuPjxzcGFuPiR7ZXNjKChlcGdTdW0gJiYgZXBnU3VtLmtpbmRzLmZpbmQoKGspID0+IGsua2luZCA9PT0gclsxMF0pIHx8IHt9KS5uYW1lIHx8IHJbMTBdIHx8ICfigJQnKX08L3NwYW4+CiAgICAgIDxzcGFuPtmD2YrZgSDYp9mG2K7Yqtin2LE8L3NwYW4+PHNwYW4+JHtIT1dbclsxMl0gfHwgJyddfTwvc3Bhbj4KICAgICAgPHNwYW4+2KLYrtixINiq2K3Yr9mK2Ksg2YTZhNmF2LXYr9ixPC9zcGFuPjxzcGFuPiR7clsxMV0gPyAn2YLYqNmEICcgKyBhZ28oclsxMV0gKiAxMDAwKSA6ICfigJQnfTwvc3Bhbj4KICAgICAgPHNwYW4+2YTZiNmK2YYg2YjYp9i12YQ8L3NwYW4+PHNwYW4+JHtocnMocls4XSl9PC9zcGFuPjwvZGl2PjwvZGl2PgogICAgPGRpdiBjbGFzcz0ic2VjIj48aDM+4pyP77iPINi62YrZkdixINin2YTYr9mE2YrZhDwvaDM+CiAgICAgIDxwIGNsYXNzPSJtdXRlZCIgc3R5bGU9ImZvbnQtc2l6ZToxMi41cHg7bWFyZ2luOjRweCAwIDAiPtin2KjYrdirINio2KfYs9mFINin2YTZgtmG2KfYqSAo2KXZhtis2YTZitiy2YopLiDZhtmB2LMg2KfZhNiv2YjZhNipINio2KrYt9mE2Lkg2KPZiNmELiDYqNmK2KrYs9is2ZHZhCDYudmE2YkgR2l0SHViINmE2K3Yp9mE2YfYjCDZiNio2LnYryDYqNmG2KfYoSDYp9mE2K/ZhNmK2YQgKNiv2YLYp9im2YIpINio2YrZiNi12YQg2YTZhNiq2LfYqNmK2YIuPC9wPgogICAgICA8ZGl2IGNsYXNzPSJncmlkMiI+PGRpdj48bGFiZWw+2KjYrdirPC9sYWJlbD48aW5wdXQgaWQ9ImVxIiB2YWx1ZT0iJHtlc2MoY2xlYW5OYW1lKHJbMV0pKX0iPjwvZGl2PjxkaXY+PGxhYmVsPtin2YTYr9mI2YTYqSAo2K3YsdmB2YrZhtiMINmB2KfYttmKID0g2KfZhNmD2YQpPC9sYWJlbD48aW5wdXQgaWQ9ImVjIiB2YWx1ZT0iJHtlc2MoY291bnRyeShyKSl9IiBtYXhsZW5ndGg9IjIiIHN0eWxlPSJ0ZXh0LXRyYW5zZm9ybTpsb3dlcmNhc2UiPjwvZGl2PjwvZGl2PgogICAgICA8ZGl2IGNsYXNzPSJwaWNrIiBpZD0iZWxpc3QiPjxkaXYgY2xhc3M9ImVtcHR5Ij7igKY8L2Rpdj48L2Rpdj4KICAgICAgPGRpdiBjbGFzcz0ibXNnIiBpZD0iZW1zZyI+PC9kaXY+CiAgICAgIDxkaXYgc3R5bGU9ImRpc3BsYXk6ZmxleDtnYXA6OHB4O2ZsZXgtd3JhcDp3cmFwO21hcmdpbi10b3A6NnB4Ij48YnV0dG9uIGNsYXNzPSJidG4gc20iIGlkPSJlc2F2ZSIgZGlzYWJsZWQ+2KfYrdmB2Lgg2KfZhNiv2YTZitmEINin2YTZhdiu2KrYp9ixPC9idXR0b24+CiAgICAgICAgPGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBpZD0iZW5vbmUiPtio2K/ZiNmGINiv2YTZitmEPC9idXR0b24+JHtyWzEyXSA9PT0gJ3dlYicgPyAnPGJ1dHRvbiBjbGFzcz0iYnRuIGdob3N0IHNtIiBpZD0iZWF1dG8iPtix2KzZkdi52Ycg2KrZhNmC2KfYptmKPC9idXR0b24+JyA6ICcnfTwvZGl2PjwvZGl2PmA7CiAgJCgnZXNjcmltJykuY2xhc3NMaXN0LmFkZCgnb3BlbicpOyAkKCdlZHJhd2VyJykuY2xhc3NMaXN0LmFkZCgnb3BlbicpOwogICQoJ2VxJykub25pbnB1dCA9ICQoJ2VjJykub25pbnB1dCA9IGRyYXdQaWNrOwogICQoJ2VzYXZlJykub25jbGljayA9ICgpID0+IGVwaWNrICYmIHNlbmRDaG9pY2UoZXBpY2spOwogICQoJ2Vub25lJykub25jbGljayA9ICgpID0+IHNlbmRDaG9pY2UoJy0nKTsKICBpZiAoJCgnZWF1dG8nKSkgJCgnZWF1dG8nKS5vbmNsaWNrID0gKCkgPT4gc2VuZENob2ljZSgnJyk7CiAgaWYgKCFlcGdJZHMpIHsgdHJ5IHsgZXBnSWRzID0gYXdhaXQgKGF3YWl0IGZldGNoKEVQR19SQVcgKyAnaWRzLmpzb24/dD0nICsgRGF0ZS5ub3coKSwgeyBjYWNoZTogJ25vLXN0b3JlJyB9KSkuanNvbigpOyB9IGNhdGNoIChlKSB7IGVwZ0lkcyA9IHsgaWRzOiB7fSwgbmFtZXM6IHt9IH07IH0gfQogIGRyYXdQaWNrKCk7Cn0KZnVuY3Rpb24gZHJhd1BpY2soKSB7CiAgaWYgKCFlcGdJZHMgfHwgISQoJ2VsaXN0JykpIHJldHVybjsKICBjb25zdCB0b2tzID0gJCgnZXEnKS52YWx1ZS50b0xvd2VyQ2FzZSgpLnJlcGxhY2UoL1teYS16MC052IAt278gXSsvZywgJyAnKS5zcGxpdCgvXHMrLykuZmlsdGVyKCh0KSA9PiB0Lmxlbmd0aCA+IDEpOwogIGNvbnN0IGNjID0gJCgnZWMnKS52YWx1ZS50cmltKCkudG9Mb3dlckNhc2UoKSwgbmFtZXMgPSBlcGdJZHMubmFtZXMgfHwge30sIG91dCA9IFtdOwogIE9iamVjdC5lbnRyaWVzKGVwZ0lkcy5pZHMgfHwge30pLmZvckVhY2goKFtrLCBsaXN0XSkgPT4gbGlzdC5mb3JFYWNoKChbaWQsIGhdKSA9PiB7CiAgICBjb25zdCBsb3cgPSBpZC50b0xvd2VyQ2FzZSgpLnJlcGxhY2UoL1teYS16MC05XSsvZywgJyAnKTsKICAgIGlmICh0b2tzLmxlbmd0aCAmJiAhdG9rcy5ldmVyeSgodCkgPT4gbG93LmluY2x1ZGVzKHQpKSkgcmV0dXJuOwogICAgY29uc3Qgc2FtZSA9IGNjICYmIChsb3cuZW5kc1dpdGgoJyAnICsgY2MpIHx8IG5ldyBSZWdFeHAoJ1xcYicgKyBjYyArICdcXGQnKS50ZXN0KGxvdykgfHwgbmV3IFJlZ0V4cCgnXicgKyBjYyArICdcXGQnKS50ZXN0KGxvdy5zcGxpdCgnICcpLnBvcCgpIHx8ICcnKSk7CiAgICBvdXQucHVzaCh7IHY6IChrID09PSAndScgPyAnJyA6IGsgKyAnOicpICsgaWQsIGlkLCBrLCBoLCBzYW1lIH0pOwogIH0pKTsKICBvdXQuc29ydCgoYSwgYikgPT4gKGIuc2FtZSAtIGEuc2FtZSkgfHwgKCd1b3JhbCcuaW5kZXhPZihhLmspIC0gJ3VvcmFsJy5pbmRleE9mKGIuaykpIHx8IGIuaCAtIGEuaCk7CiAgY29uc3QgdG9wID0gb3V0LnNsaWNlKDAsIDgwKTsKICAkKCdlbGlzdCcpLmlubmVySFRNTCA9IHRvcC5sZW5ndGggPyB0b3AubWFwKChvKSA9PiBgPGJ1dHRvbiBkYXRhLXY9IiR7ZXNjKG8udil9IiBjbGFzcz0iJHtlcGljayA9PT0gby52ID8gJ29uJyA6ICcnfSI+PHNwYW4gY2xhc3M9ImNvZGUiPiR7ZXNjKG8uaWQpfTwvc3Bhbj48c21hbGwgY2xhc3M9Im11dGVkIiBzdHlsZT0id2hpdGUtc3BhY2U6bm93cmFwIj4ke2VzYyhuYW1lc1tvLmtdIHx8IG8uayl9IMK3ICR7aHJzKG8uaCl9JHtvLnNhbWUgPyAnIMK3IOKckyDZhtmB2LMg2KfZhNiv2YjZhNipJyA6ICcnfTwvc21hbGw+PC9idXR0b24+YCkuam9pbignJykKICAgIDogJzxkaXYgY2xhc3M9ImVtcHR5Ij7ZhdinINmE2YLZitiqIOKAlCDYrNix2ZHYqCDZg9mE2YXYqSDYq9in2YbZitipINij2Ygg2YHYttmR2Yog2KfZhNiv2YjZhNipPC9kaXY+JzsKICAkKCdlbGlzdCcpLnF1ZXJ5U2VsZWN0b3JBbGwoJ1tkYXRhLXZdJykuZm9yRWFjaCgoYikgPT4gYi5vbmNsaWNrID0gKCkgPT4geyBlcGljayA9IGIuZGF0YXNldC52OyAkKCdlc2F2ZScpLmRpc2FibGVkID0gZmFsc2U7ICQoJ2Vtc2cnKS5jbGFzc05hbWUgPSAnbXNnIG9rJzsgJCgnZW1zZycpLnRleHRDb250ZW50ID0gJ9in2K7Yqtix2Ko6ICcgKyBlcGljazsgZHJhd1BpY2soKTsgfSk7Cn0KYXN5bmMgZnVuY3Rpb24gc2VuZENob2ljZSh2KSB7CiAgaWYgKCFlY2hhbikgcmV0dXJuOwogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ2VwZy1lZGl0JywgeyBwbDogZXBnUGwsIHNpZDogZWNoYW5bMF0sIGVwZzogdiwgbmFtZTogZWNoYW5bMV0gfSk7CiAgaWYgKCFyLm9rKSB7ICQoJ2Vtc2cnKS5jbGFzc05hbWUgPSAnbXNnIGJhZCc7ICQoJ2Vtc2cnKS50ZXh0Q29udGVudCA9IHIuZXJyb3IgfHwgJ9mF2Kcg2LLYqNi3JzsgcmV0dXJuOyB9CiAgZXBnUGVuZGluZ1tlcGdQbCArICc6JyArIGVjaGFuWzBdXSA9IHsgaWQ6IHIuaWQsIGVwZzogdiwgdDogRGF0ZS5ub3coKSB9OwogIHRvYXN0KHYgPT09ICctJyA/ICfYqtmF2KfZhTog2KjYr9mI2YYg2K/ZhNmK2YQg4oCUINio2YrYqti32KjZkdmCINiu2YTYp9mEINiv2YLYp9im2YInIDogdiA/ICfYqtmF2KfZhSDigJQg2KjZitiq2LfYqNmR2YIg2LnZhNmJIEdpdEh1YiDZiNio2YrZiNi12YQg2YTZhNiq2LfYqNmK2YIg2K7ZhNin2YQg2K/Zgtin2KbZgicgOiAn2LHYrNi5INiq2YTZgtin2KbZiiDigJQg2KjZitiq2LfYqNmR2YIg2K7ZhNin2YQg2K/Zgtin2KbZgicpOwogIGNsb3NlRUNoYW4oKTsgZHJhd0VwZygpOwp9CmZ1bmN0aW9uIGNsb3NlRUNoYW4oKSB7ICQoJ2VzY3JpbScpLmNsYXNzTGlzdC5yZW1vdmUoJ29wZW4nKTsgJCgnZWRyYXdlcicpLmNsYXNzTGlzdC5yZW1vdmUoJ29wZW4nKTsgZWNoYW4gPSBudWxsOyB9CiQoJ2V4MicpLm9uY2xpY2sgPSAkKCdlc2NyaW0nKS5vbmNsaWNrID0gY2xvc2VFQ2hhbjsKLy8gdGhlIEFuZHJvaWQgYWRtaW4gYXBwIChvd25lciwgOCBEZWMgMjAyNjogImNvbXBhdGlibGUgd2l0aCB0aGUgcGhvbmUsIHdpdGhvdXQgYW55IGlzc3VlIik6IGl0cyBCYWNrIGtleSBjbG9zZXMgd2hhdCBpcwovLyBvcGVuIGZpcnN0LCB0aGVuIGdvZXMgYmFjayB0byB0aGUgZGFzaGJvYXJkLCBhbmQgb25seSB0aGVuIGxlYXZlczsgcHVsbC10by1yZWZyZXNoIGlzIG9mZiB3aGlsZSBhIHBhbmVsIGlzIG9wZW4Kd2luZG93LnNhdWRpQmFjayA9ICgpID0+IHsKICBpZiAoJCgnZWRyYXdlcicpLmNsYXNzTGlzdC5jb250YWlucygnb3BlbicpKSB7IGNsb3NlRUNoYW4oKTsgcmV0dXJuIHRydWU7IH0KICBpZiAoJCgnZHJhd2VyJykuY2xhc3NMaXN0LmNvbnRhaW5zKCdvcGVuJykpIHsgY2xvc2VEcmF3ZXIoKTsgcmV0dXJuIHRydWU7IH0KICBpZiAoY3VyVmlldyAhPT0gJ2Rhc2gnICYmICEkKCdhcHAnKS5jbGFzc0xpc3QuY29udGFpbnMoJ2hpZGUnKSkgeyB2aWV3KCdkYXNoJyk7IHNjcm9sbFRvKDAsIDApOyByZXR1cm4gdHJ1ZTsgfQogIHJldHVybiBmYWxzZTsKfTsKY29uc3QgcHVsbE9icyA9IG5ldyBNdXRhdGlvbk9ic2VydmVyKCgpID0+IHsgdHJ5IHsgd2luZG93LlNhdWRpQXBwICYmIFNhdWRpQXBwLnNldFB1bGwoISQoJ2VkcmF3ZXInKS5jbGFzc0xpc3QuY29udGFpbnMoJ29wZW4nKSAmJiAhJCgnZHJhd2VyJykuY2xhc3NMaXN0LmNvbnRhaW5zKCdvcGVuJykpOyB9IGNhdGNoIChlKSB7IH0gfSk7ClsnZHJhd2VyJywgJ2VkcmF3ZXInXS5mb3JFYWNoKChpZCkgPT4gcHVsbE9icy5vYnNlcnZlKCQoaWQpLCB7IGF0dHJpYnV0ZXM6IHRydWUsIGF0dHJpYnV0ZUZpbHRlcjogWydjbGFzcyddIH0pKTsKLy8gLS0tLS0tLS0tLSBwYXltZW50IC0tLS0tLS0tLS0KYXN5bmMgZnVuY3Rpb24gbG9hZFBheSgpIHsKICBjb25zdCByID0gYXdhaXQgYXBpKCdwYXknKTsKICAkKCdwYXktcHJpY2UnKS52YWx1ZSA9IHIucHJpY2UgfHwgJyc7ICQoJ3BheS1saW5rJykudmFsdWUgPSByLmxpbmsgfHwgJyc7ICQoJ3BheS1vbicpLmNsYXNzTGlzdC50b2dnbGUoJ29uJywgISFyLm9uKTsKICAkKCdwYXktc3QnKS50ZXh0Q29udGVudCA9IChyLm9uID8gJ9i02LrZkdin2YQnIDogJ9mF2LfZgdmKJykgKyAoci5saW5rID8gJyDCtyBWZW5tbyBAJyArIHIubGluay5yZXBsYWNlKC9eQC8sICcnKSA6ICcnKTsKfQokKCdwYXktb24nKS5vbmNsaWNrID0gKCkgPT4gJCgncGF5LW9uJykuY2xhc3NMaXN0LnRvZ2dsZSgnb24nKTsKJCgncGF5LXNhdmUnKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ3BheScsIHsgcHJpY2U6ICQoJ3BheS1wcmljZScpLnZhbHVlLnRyaW0oKSwgbGluazogJCgncGF5LWxpbmsnKS52YWx1ZS50cmltKCksIG9uOiAkKCdwYXktb24nKS5jbGFzc0xpc3QuY29udGFpbnMoJ29uJykgfSk7CiAgJCgncGF5LW1zZycpLnRleHRDb250ZW50ID0gci5vayA/ICfYp9mG2K3Zgdi4IOKckycgOiAoci5lcnJvciB8fCAn2K7Yt9ijJyk7IGxvYWRQYXkoKTsKfTsKLy8gLS0tLS0tLS0tLSBwcm9tbyBjb2Rlczogb25lIHVzZSwgb25lIGRldmljZSAtLS0tLS0tLS0tCmNvbnN0IHBjb2RlID0gKGMpID0+IGMucmVwbGFjZSgvKC57NH0pKC57NH0pLywgJyQxLSQyJyk7CmFzeW5jIGZ1bmN0aW9uIGxvYWRQcm9tb3MoKSB7CiAgY29uc3QgciA9IGF3YWl0IGFwaSgncHJvbW9zJyk7IGNvbnN0IGxpc3QgPSByLnByb21vcyB8fCBbXTsKICBjb25zdCBmcmVlID0gbGlzdC5maWx0ZXIoKHApID0+ICFwLnVzZWRfYnkpLmxlbmd0aDsKICAkKCdwcm9tby1uJykudGV4dENvbnRlbnQgPSBgJHtmcmVlfSDYrNin2YfYsiDCtyAke2xpc3QubGVuZ3RoIC0gZnJlZX0g2YXYs9iq2LnZhdmEYDsKICAkKCdwdGInKS5pbm5lckhUTUwgPSBsaXN0Lmxlbmd0aCA/IGxpc3QubWFwKChwKSA9PiB7CiAgICBjb25zdCBkID0gcC51c2VkX2J5ID8gZGV2cy5maW5kKCh4KSA9PiB4LmNvZGUgPT09IHAudXNlZF9ieSkgOiBudWxsOwogICAgY29uc3Qgc3QgPSBwLnVzZWRfYnkgPyBgPHNwYW4gY2xhc3M9InN0IHMtb2ZmIj7Zhdiz2KrYudmF2YQgwrcgJHtlc2MoZD8ubmFtZSB8fCBwcmV0dHkocC51c2VkX2J5KSl9IMK3INmC2KjZhCAke2FnbyhwLnVzZWRfYXQpfTwvc3Bhbj5gIDogJzxzcGFuIGNsYXNzPSJzdCBzLW9uIj7YrNin2YfYsjwvc3Bhbj4nOwogICAgcmV0dXJuIGA8dHI+PHRkPjxzcGFuIGNsYXNzPSJjb2RlIj4ke2VzYyhwY29kZShwLmNvZGUpKX08L3NwYW4+PC90ZD48dGQ+JHtlc2MocC5ub3RlIHx8ICcnKX08L3RkPjx0ZD4ke3N0fTwvdGQ+CiAgICAgIDx0ZCBzdHlsZT0idGV4dC1hbGlnbjpsZWZ0Ij4ke3AudXNlZF9ieSA/ICcnIDogYDxidXR0b24gY2xhc3M9ImJ0biBnaG9zdCBzbSIgZGF0YS1jcD0iJHtlc2MocGNvZGUocC5jb2RlKSl9Ij7Zhtiz2K48L2J1dHRvbj4gYH08YnV0dG9uIGNsYXNzPSJidG4gcmVkIHNtIiBkYXRhLXBkPSIke2VzYyhwLmNvZGUpfSI+2K3YsNmBPC9idXR0b24+PC90ZD48L3RyPmA7CiAgfSkuam9pbignJykgOiAnPHRyPjx0ZCBjb2xzcGFuPSI0IiBjbGFzcz0iZW1wdHkiPtmF2Kcg2YHZiiDYo9mD2YjYp9ivIOKAlCDYo9i12K/YsSDYo9mI2YQg2YPZiNivINmF2YYg2YHZiNmCPC90ZD48L3RyPic7CiAgJCgncHRiJykucXVlcnlTZWxlY3RvckFsbCgnW2RhdGEtY3BdJykuZm9yRWFjaCgoYikgPT4gYi5vbmNsaWNrID0gKCkgPT4geyBuYXZpZ2F0b3IuY2xpcGJvYXJkPy53cml0ZVRleHQoYi5kYXRhc2V0LmNwKTsgdG9hc3QoJ9in2YbYqtiz2K46ICcgKyBiLmRhdGFzZXQuY3ApOyB9KTsKICAkKCdwdGInKS5xdWVyeVNlbGVjdG9yQWxsKCdbZGF0YS1wZF0nKS5mb3JFYWNoKChiKSA9PiBiLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7IGlmICghY29uZmlybSgn2K3YsNmBINin2YTZg9mI2K/YnycpKSByZXR1cm47IGF3YWl0IGFwaSgncHJvbW9fZGVsZXRlJywgeyBjb2RlOiBiLmRhdGFzZXQucGQgfSk7IGxvYWRQcm9tb3MoKTsgfSk7Cn0KJCgncGdlbicpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgY29uc3QgciA9IGF3YWl0IGFwaSgncHJvbW8nLCB7IG46ICskKCdwY291bnQnKS52YWx1ZSwgbm90ZTogJCgncG5vdGUnKS52YWx1ZS50cmltKCkgfSk7CiAgaWYgKHIub2spIHsgJCgncG5vdGUnKS52YWx1ZSA9ICcnOyB0b2FzdCgn2KrZhSDYpdi12K/Yp9ixICcgKyAoci5jb2RlcyB8fCBbXSkubGVuZ3RoICsgJyDZg9mI2K8nKTsgbG9hZFByb21vcygpOyB9IGVsc2UgdG9hc3Qoci5lcnJvciB8fCAn2K7Yt9ijJyk7Cn07CmRvY3VtZW50LnF1ZXJ5U2VsZWN0b3JBbGwoJy5uYXZbZGF0YS12XScpLmZvckVhY2goKG4pID0+IG4ub25jbGljayA9ICgpID0+IHZpZXcobi5kYXRhc2V0LnYpKTsKCmFzeW5jIGZ1bmN0aW9uIGxvYWQoKSB7CiAgY29uc3QgciA9IGF3YWl0IGFwaSgnZGV2aWNlcycpOwogIGlmIChyLm9rID09PSBmYWxzZSAmJiByLmVycm9yKSB7IGxvY2F0aW9uLnJlbG9hZCgpOyByZXR1cm47IH0KICBkZXZzID0gci5kZXZpY2VzIHx8IFtdOwogIHJlbmRlclN0YXRzKCk7IHJlbmRlclRhYmxlKCk7IHJlbmRlckF0dG4oKTsKICBsb2FkSGVhbHRoKCk7Cn0KYXN5bmMgZnVuY3Rpb24gbG9hZEhlYWx0aCgpIHsKICBjb25zdCByID0gYXdhaXQgYXBpKCdoZWFsdGgnKTsKICBjb25zdCBoID0gci5oZWFsdGggfHwgW107CiAgJCgnaGwtbicpLnRleHRDb250ZW50ID0gaC5sZW5ndGggPyBgJHtoLmxlbmd0aH0g2KrZgtix2YrYsWAgOiAnJzsKICAkKCdobCcpLmlubmVySFRNTCA9IGgubGVuZ3RoID8gaC5tYXAoKHgpID0+IGA8dHI+PHRkPjxzcGFuIGNsYXNzPSJzdCAke3gua2luZCA9PT0gJ29mZi1haXInID8gJ3Mtb24nIDogeC5raW5kID09PSAnZnJlZXplJyA/ICdzLXNvb24nIDogJ3Mtb2ZmJ30iPiR7eC5raW5kID09PSAnb2ZmLWFpcicgPyAn2YLZhtin2Kkg2LPZiNiv2Kcg2LnZhtivINin2YTZhdiy2YjYrycgOiB4LmtpbmQgPT09ICdmcmVlemUnID8gJ9i52YTZkdmC2Kog2KfZhNi02KfYtNipJyA6ICfYqtiz2YPZkdixINio2K7Yt9ijJ308L3NwYW4+PC90ZD4KICAgIDx0ZD4ke2VzYyh4Lm5hbWUgfHwgcHJldHR5KHguY29kZSkpfTxicj48c21hbGwgY2xhc3M9Im11dGVkIj4ke2VzYyh4LnZlcil9IMK3INmC2KjZhCAke2Fnbyh4LnQpfTwvc21hbGw+PC90ZD4KICAgIDx0ZD48ZGV0YWlscz48c3VtbWFyeSBjbGFzcz0ibXV0ZWQiPtin2YTYqtmB2KfYtdmK2YQ8L3N1bW1hcnk+PHByZSBkaXI9Imx0ciIgc3R5bGU9IndoaXRlLXNwYWNlOnByZS13cmFwO2ZvbnQtc2l6ZToxMXB4O21heC1oZWlnaHQ6MjYwcHg7b3ZlcmZsb3c6YXV0byI+JHtlc2MoeC5pbmZvKX08L3ByZT48L2RldGFpbHM+PC90ZD48L3RyPmApLmpvaW4oJycpCiAgICA6ICc8dHI+PHRkIGNsYXNzPSJtdXRlZCI+4pyTINmI2YTYpyDYudi32YQg2LnZhNmJINij2Yog2KzZh9in2LI8L3RkPjwvdHI+JzsKfQokKCdobC1jbHInKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4geyBpZiAoIWNvbmZpcm0oJ9mF2LPYrSDZg9mEINin2YTYqtmC2KfYsdmK2LHYnycpKSByZXR1cm47IGF3YWl0IGFwaSgnaGVhbHRoL2NsZWFyJywge30pOyBsb2FkSGVhbHRoKCk7IH07CiQoJ3JlZnJlc2gnKS5vbmNsaWNrID0gKCkgPT4geyBpZiAoL1NBVURJMUFkbWluLy50ZXN0KG5hdmlnYXRvci51c2VyQWdlbnQpKSByZXR1cm4gbG9jYXRpb24ucmVsb2FkKCk7IFByb21pc2UuYWxsKFtsb2FkKCksIGN1clZpZXcgPT09ICdlcGcnID8gbG9hZEVwZygpIDogbnVsbF0pLnRoZW4oKCkgPT4gdG9hc3QoJ9iq2YUg2KfZhNiq2K3Yr9mK2KsnKSk7IH07CgpmdW5jdGlvbiBjb3VudHMoKSB7CiAgY29uc3QgYyA9IHsgYWxsOiBkZXZzLmxlbmd0aCwgb246IDAsIHdhaXQ6IDAsIHNvb246IDAsIGV4cDogMCwgb2ZmOiAwLCBvbmxpbmU6IDAsIHdhdGNoOiAwIH07CiAgZGV2cy5mb3JFYWNoKChkKSA9PiB7IGNbc3RhdGUoZCkua10rKzsgaWYgKGlzT25saW5lKGQpKSBjLm9ubGluZSsrOyBpZiAoaXNXYXRjaGluZyhkKSkgYy53YXRjaCsrOyB9KTsKICByZXR1cm4gYzsKfQpmdW5jdGlvbiByZW5kZXJTdGF0cygpIHsKICBjb25zdCBjID0gY291bnRzKCk7CiAgY29uc3QgUyA9IFtbJ2FsbCcsICfZg9mEINin2YTYo9is2YfYstipJywgYy5hbGwsICd2YXIoLS10MiknXSwgWydvbmxpbmUnLCAn2YXYqti12YQg2KfZhNii2YYnLCBjLm9ubGluZSwgJ3ZhcigtLWEpJ10sIFsnd2F0Y2gnLCAn2YrYtNin2YfYryDYp9mE2KLZhicsIGMud2F0Y2gsICd2YXIoLS1hKSddLCBbJ29uJywgJ9i02LrZkdin2YQnLCBjLm9uICsgYy5zb29uLCAndmFyKC0tYSknXSwKICAgIFsnd2FpdCcsICfYqNin2YbYqti42KfYsSDYp9mE2KrZgdi52YrZhCcsIGMud2FpdCwgJ3ZhcigtLWIpJ10sIFsnc29vbicsICfZitmG2KrZh9mKINiu2YTYp9mEIDcg2KPZitin2YUnLCBjLnNvb24sICd2YXIoLS15KSddLCBbJ2V4cCcsICfZhdmG2KrZh9mKJywgYy5leHAsICd2YXIoLS1yKSddLCBbJ29mZicsICfZhdmI2YLZiNmBJywgYy5vZmYsICd2YXIoLS10MyknXV07CiAgJCgnc3RhdHMnKS5pbm5lckhUTUwgPSBTLm1hcCgoW2ssIGwsIG4sIGNvbF0pID0+IGA8ZGl2IGNsYXNzPSJzdGF0IiBkYXRhLWY9IiR7a30iPjxkaXYgY2xhc3M9ImwiPjxzcGFuIGNsYXNzPSJkb3QiIHN0eWxlPSJiYWNrZ3JvdW5kOiR7Y29sfSI+PC9zcGFuPiR7bH08L2Rpdj48ZGl2IGNsYXNzPSJuIj4ke259PC9kaXY+PC9kaXY+YCkuam9pbignJyk7CiAgZG9jdW1lbnQucXVlcnlTZWxlY3RvckFsbCgnLnN0YXQnKS5mb3JFYWNoKChzKSA9PiBzLm9uY2xpY2sgPSAoKSA9PiB7IGZpbHRlciA9IHMuZGF0YXNldC5mOyB2aWV3KCdkZXZzJyk7IHJlbmRlclRhYmxlKCk7IH0pOwogIGNvbnN0IEYgPSBbWydhbGwnLCAn2KfZhNmD2YQnXSwgWydvbmxpbmUnLCAn2YXYqti12YQg2KfZhNii2YYnXSwgWyd3YXRjaCcsICfZiti02KfZh9ivINin2YTYotmGJ10sIFsnb24nLCAn2LTYutmR2KfZhCddLCBbJ3dhaXQnLCAn2KjYp9mG2KrYuNin2LEg2KfZhNiq2YHYudmK2YQnXSwgWydzb29uJywgJ9mK2YbYqtmH2Yog2YLYsdmK2KjYp9mLJ10sIFsnZXhwJywgJ9mF2YbYqtmH2YonXSwgWydvZmYnLCAn2YXZiNmC2YjZgSddXTsKICAkKCdjaGlwcycpLmlubmVySFRNTCA9IEYubWFwKChbaywgbF0pID0+IGA8YnV0dG9uIGNsYXNzPSJjaGlwJHtmaWx0ZXIgPT09IGsgPyAnIG9uJyA6ICcnfSIgZGF0YS1mPSIke2t9Ij4ke2x9IDxzcGFuIGNsYXNzPSJwaWxsIj4ke2sgPT09ICdvbicgPyBjLm9uICsgYy5zb29uIDogY1trXX08L3NwYW4+PC9idXR0b24+YCkuam9pbignJyk7CiAgZG9jdW1lbnQucXVlcnlTZWxlY3RvckFsbCgnLmNoaXAnKS5mb3JFYWNoKChiKSA9PiBiLm9uY2xpY2sgPSAoKSA9PiB7IGZpbHRlciA9IGIuZGF0YXNldC5mOyByZW5kZXJTdGF0cygpOyByZW5kZXJUYWJsZSgpOyB9KTsKfQovLyB3aGVyZSBhIGNvZGUgdGhhdCBpcyBzdGlsbCB3YWl0aW5nIGNhbWUgZnJvbTogdGhlIHNpdGUgdGhhdCBvcGVuZWQgaXQsIHRoZSBuZXR3b3JrIGNvbXBhbnkgYW5kIHRoZSBicm93c2VyCmZ1bmN0aW9uIHNyY0xpbmUoZCkgewogIGNvbnN0IHggPSBkLnNyYzsgaWYgKCF4KSByZXR1cm4gJyc7CiAgY29uc3QgdWEgPSB4LnVhIHx8ICcnLCBib3QgPSAvYm90fGNyYXdsfHNwaWRlcnxwcmV2aWV3fGZhY2Vib29rZXh0ZXJuYWx8d2hhdHNhcHB8dGVsZWdyYW18c2xhY2t8ZGlzY29yZHxjdXJsfHB5dGhvbnxnby1odHRwfGhlYWRsZXNzfHNjYW4vaS50ZXN0KHVhKTsKICBjb25zdCBiciA9IC9pUGhvbmUvLnRlc3QodWEpID8gJ2lQaG9uZSBTYWZhcmknIDogL2lQYWQvLnRlc3QodWEpID8gJ2lQYWQnIDogL0FuZHJvaWQvLnRlc3QodWEpID8gJ0FuZHJvaWQnIDogL1dpbmRvd3MvLnRlc3QodWEpID8gJ1dpbmRvd3MnIDogL01hY2ludG9zaC8udGVzdCh1YSkgPyAnTWFjJyA6IC9MaW51eC8udGVzdCh1YSkgPyAnTGludXgnIDogdWEuc2xpY2UoMCwgNDApOwogIHJldHVybiBgPHNtYWxsIHN0eWxlPSJkaXNwbGF5OmJsb2NrO2NvbG9yOiR7Ym90ID8gJyNmODcxNzEnIDogJyM5NGEzYjgnfSI+8J+UjiAke2VzYyh4LnNpdGUgfHwgJz8nKX0gwrcgJHtlc2MoeC5vcmcgfHwgJz8nKX0ke3guYXNuID8gJyAoQVMnICsgeC5hc24gKyAnKScgOiAnJ30gwrcgJHtlc2MoYnIpfSR7Ym90ID8gJyDCtyDYsdmI2KjZiNiqJyA6ICcnfTwvc21hbGw+YDsKfQpmdW5jdGlvbiByb3coZCkgewogIGNvbnN0IHMgPSBzdGF0ZShkKTsKICBjb25zdCBwbHMgPSAoZC5wbGF5bGlzdCA/IGA8c3BhbiBjbGFzcz0idGFnIj4ke2VzYyhkLnBsYXlsaXN0KX08L3NwYW4+YCA6ICc8c3BhbiBjbGFzcz0ibXV0ZWQiPuKAlDwvc3Bhbj4nKSArIChkLmV4dHJhcyB8fCBbXSkubWFwKCh4KSA9PiBgPHNwYW4gY2xhc3M9InRhZyI+KyAke2VzYyh4KX08L3NwYW4+YCkuam9pbignJyk7CiAgcmV0dXJuIGA8dHIgZGF0YS1jPSIke2VzYyhkLmNvZGUpfSI+PHRkPjxzcGFuIGNsYXNzPSJjb2RlIj4ke3ByZXR0eShlc2MoZC5jb2RlKSl9PC9zcGFuPjwvdGQ+CiAgICA8dGQgY2xhc3M9IndobyI+PGI+JHtkLm5hbWUgPyBlc2MoZC5uYW1lKSA6ICc8c3BhbiBjbGFzcz0ibXV0ZWQiPtio2K/ZiNmGINin2LPZhTwvc3Bhbj4nfTwvYj48c21hbGw+JHtlc2MoZC5tb2RlbCB8fCAnJyl9PC9zbWFsbD4ke3doZXJlKGQpfSR7d2F0Y2hpbmcoZCl9JHtzcmNMaW5lKGQpfTwvdGQ+CiAgICA8dGQ+JHtwbHN9JHtkLnRvayA/IChkLnByaXZfc2VlbiAmJiBEYXRlLm5vdygpIC0gZC5wcml2X3NlZW4gPCA4NjQwMDAwMCA/ICc8c3BhbiBjbGFzcz0idGFnIiBzdHlsZT0iY29sb3I6IzIyYzU1ZSI+8J+UkiDYtNi62ZHYp9mEINi52YTZiSDYp9mE2LHYp9io2Lcg2KfZhNiu2KfYtSDinJM8L3NwYW4+JyA6ICc8c3BhbiBjbGFzcz0idGFnIj7wn5SSINiu2KfYtSDCtyDZhNiz2Kcg2YXYpyDYp9iz2KrYudmF2YTZhzwvc3Bhbj4nKSA6ICcnfSR7ZC5oYXNfdnBuID8gJzxzcGFuIGNsYXNzPSJ0YWciPvCfm6EgVlBOPC9zcGFuPicgOiAnJ30ke2QuaGFzX2NhbXMgPyAnPHNwYW4gY2xhc3M9InRhZyI+8J+PoCDZg9in2YXZitix2KfYqjwvc3Bhbj4nIDogJyd9JHtkLnByb21vID8gJzxzcGFuIGNsYXNzPSJ0YWciPicgKyAoZC5wcm9tby5zdGFydHNXaXRoKCdQQUlEJykgPyAn8J+SsyDYr9mB2LknIDogJ/Cfjp8gJyArIGVzYyhkLnByb21vLnJlcGxhY2UoLyguezR9KSguezR9KS8sICckMS0kMicpKSkgKyAnPC9zcGFuPicgOiAnJ308L3RkPjx0ZD48c3BhbiBjbGFzcz0ic3Qgcy0ke3Mua30iPiR7aXNPbmxpbmUoZCkgPyAnPHNwYW4gY2xhc3M9Im9ubGluZSI+PC9zcGFuPicgOiAnJ30ke3MudH08L3NwYW4+PC90ZD4KICAgIDx0ZCBjbGFzcz0iaGlkZS1tIG11dGVkIj4ke2FnbyhkLnNlZW4pfTwvdGQ+PHRkIGNsYXNzPSJoaWRlLW0gbXV0ZWQiPiR7ZGF5KGQuZXhwaXJlcykgfHwgJ+KAlCd9PC90ZD48L3RyPmA7Cn0KZnVuY3Rpb24gYmluZFJvd3ModGIpIHsgdGIucXVlcnlTZWxlY3RvckFsbCgndHJbZGF0YS1jXScpLmZvckVhY2goKHRyKSA9PiB0ci5vbmNsaWNrID0gKCkgPT4gb3BlbkRyYXdlcih0ci5kYXRhc2V0LmMpKTsgfQpmdW5jdGlvbiByZW5kZXJUYWJsZSgpIHsKICBjb25zdCBxID0gJCgncScpLnZhbHVlLnRyaW0oKS50b0xvd2VyQ2FzZSgpLnJlcGxhY2UoL1xzL2csICcnKTsKICBjb25zdCBsaXN0ID0gZGV2cy5maWx0ZXIoKGQpID0+IHsKICAgIGNvbnN0IGsgPSBzdGF0ZShkKS5rOwogICAgaWYgKGZpbHRlciA9PT0gJ3dhdGNoJyA/ICFpc1dhdGNoaW5nKGQpIDogZmlsdGVyID09PSAnb25saW5lJyA/ICFpc09ubGluZShkKSA6IGZpbHRlciA9PT0gJ29uJyA/ICEoayA9PT0gJ29uJyB8fCBrID09PSAnc29vbicpIDogZmlsdGVyICE9PSAnYWxsJyAmJiBrICE9PSBmaWx0ZXIpIHJldHVybiBmYWxzZTsKICAgIGlmICghcSkgcmV0dXJuIHRydWU7CiAgICByZXR1cm4gW2QuY29kZSwgZC5uYW1lLCBkLnBsYXlsaXN0LCBkLm1vZGVsLCBkLm5vd190aXRsZSwgLi4uKGQuZXh0cmFzIHx8IFtdKV0uc29tZSgodikgPT4gU3RyaW5nKHYgfHwgJycpLnRvTG93ZXJDYXNlKCkucmVwbGFjZSgvXHMvZywgJycpLmluY2x1ZGVzKHEpKTsKICB9KTsKICAvLyBkZXZpY2VzIG9mIG9uZSBncm91cCAodGhlIGZpZWxkICLYp9mE2YXYrNmF2YjYudipIikgYXJlIHNob3duIHRvZ2V0aGVyOiB0aGV5IHNoYXJlIGZhdm9yaXRlcyBhbmQgY29udGludWUgd2F0Y2hpbmcKICBjb25zdCBncnAgPSBuZXcgTWFwKCksIGxvb3NlID0gW107CiAgbGlzdC5mb3JFYWNoKChkKSA9PiB7IGNvbnN0IGsgPSBTdHJpbmcoZC5ncnAgfHwgJycpLnRyaW0oKS50b0xvd2VyQ2FzZSgpOyBpZiAoIWspIGxvb3NlLnB1c2goZCk7IGVsc2UgeyBpZiAoIWdycC5oYXMoaykpIGdycC5zZXQoaywgW10pOyBncnAuZ2V0KGspLnB1c2goZCk7IH0gfSk7CiAgY29uc3QgcGFydHMgPSBbXTsKICAvLyBhIGdyb3VwIHNob3dzIGFzIG9uZSBsaW5lIChvd25lciwgMTggRGVjIDIwMjYpOiBhIHRhcCBvcGVucyBpdHMgZGV2aWNlczsgb3BlbiBncm91cHMgYXJlIHJlbWVtYmVyZWQ7IGEgc2VhcmNoIG9wZW5zIGFsbAogIFsuLi5ncnAuZW50cmllcygpXS5zb3J0KChhLCBiKSA9PiBhWzBdLmxvY2FsZUNvbXBhcmUoYlswXSkpLmZvckVhY2goKFtrLCBkc10pID0+IHsKICAgIGNvbnN0IG9wZW4gPSAhIXEgfHwgb3BlbkdycC5oYXMoayksIG9uID0gZHMuZmlsdGVyKGlzT25saW5lKS5sZW5ndGg7CiAgICBwYXJ0cy5wdXNoKGA8dHIgY2xhc3M9ImdycCIgZGF0YS1nPSIke2VzYyhrKX0iIHN0eWxlPSJjdXJzb3I6cG9pbnRlciI+PHRkIGNvbHNwYW49IjYiPjxzcGFuIHN0eWxlPSJkaXNwbGF5OmlubGluZS1ibG9jazt3aWR0aDoxNnB4Ij4ke29wZW4gPyAn4pa+JyA6ICfilrgnfTwvc3Bhbj4g8J+RpSA8Yj4ke2VzYyhkc1swXS5ncnApfTwvYj4gPHNtYWxsIGNsYXNzPSJtdXRlZCI+wrcgJHtkcy5sZW5ndGh9ICR7ZHMubGVuZ3RoID4gMSA/ICfYo9is2YfYstipJyA6ICfYrNmH2KfYsid9JHtvbiA/ICcgwrcgPHNwYW4gc3R5bGU9ImNvbG9yOiMyMmM1NWUiPuKXjyAnICsgb24gKyAnINmF2KrYtdmEPC9zcGFuPicgOiAnJ308L3NtYWxsPjwvdGQ+PC90cj5gICsgKG9wZW4gPyBkcy5tYXAocm93KS5qb2luKCcnKSA6ICcnKSk7CiAgfSk7CiAgaWYgKGxvb3NlLmxlbmd0aCkgcGFydHMucHVzaCgoZ3JwLnNpemUgPyBgPHRyIGNsYXNzPSJncnAiPjx0ZCBjb2xzcGFuPSI2Ij7YqNiv2YjZhiDZhdis2YXZiNi52KkgPHNtYWxsIGNsYXNzPSJtdXRlZCI+wrcg2YXYpyDYqNiq2KrYstin2YXZhiAo2K3YtyDZhdis2YXZiNi52Kkg2KjYrtin2YbYqSAi2KfZhNmF2KzZhdmI2LnYqSIpPC9zbWFsbD48L3RkPjwvdHI+YCA6ICcnKSArIGxvb3NlLm1hcChyb3cpLmpvaW4oJycpKTsKICAkKCd0YicpLmlubmVySFRNTCA9IGxpc3QubGVuZ3RoID8gcGFydHMuam9pbignJykgOiBgPHRyPjx0ZCBjb2xzcGFuPSI2IiBjbGFzcz0iZW1wdHkiPtmF2Kcg2YHZiiDYo9is2YfYstipINmH2YjZhjwvdGQ+PC90cj5gOwogIGJpbmRSb3dzKCQoJ3RiJykpOwogICQoJ3RiJykucXVlcnlTZWxlY3RvckFsbCgndHJbZGF0YS1nXScpLmZvckVhY2goKHRyKSA9PiB0ci5vbmNsaWNrID0gKCkgPT4gewogICAgY29uc3QgayA9IHRyLmRhdGFzZXQuZzsgb3BlbkdycC5oYXMoaykgPyBvcGVuR3JwLmRlbGV0ZShrKSA6IG9wZW5HcnAuYWRkKGspOwogICAgdHJ5IHsgbG9jYWxTdG9yYWdlLnNldEl0ZW0oJ29wZW5fZ3JwJywgSlNPTi5zdHJpbmdpZnkoWy4uLm9wZW5HcnBdKSk7IH0gY2F0Y2ggKGUpIHt9CiAgICByZW5kZXJUYWJsZSgpOwogIH0pOwp9CmxldCBvcGVuR3JwID0gbmV3IFNldCgpOwp0cnkgeyBvcGVuR3JwID0gbmV3IFNldChKU09OLnBhcnNlKGxvY2FsU3RvcmFnZS5nZXRJdGVtKCdvcGVuX2dycCcpIHx8ICdbXScpKTsgfSBjYXRjaCAoZSkge30KJCgncScpLm9uaW5wdXQgPSByZW5kZXJUYWJsZTsKZnVuY3Rpb24gcmVuZGVyQXR0bigpIHsKICBjb25zdCBvcmRlciA9IHsgd2FpdDogMCwgc29vbjogMSwgZXhwOiAyIH07CiAgY29uc3QgbGlzdCA9IGRldnMuZmlsdGVyKChkKSA9PiBzdGF0ZShkKS5rIGluIG9yZGVyKS5zb3J0KChhLCBiKSA9PiBvcmRlcltzdGF0ZShhKS5rXSAtIG9yZGVyW3N0YXRlKGIpLmtdKTsKICAkKCdhdHRuLW4nKS50ZXh0Q29udGVudCA9IGxpc3QubGVuZ3RoID8gYCR7bGlzdC5sZW5ndGh9INis2YfYp9iyYCA6ICcnOwogICQoJ2F0dG4nKS5pbm5lckhUTUwgPSBsaXN0Lmxlbmd0aCA/IGxpc3QubWFwKHJvdykuam9pbignJykgOiBgPHRyPjx0ZCBjbGFzcz0iZW1wdHkiPtmD2YQg2LTZiiDYqtmF2KfZhSDinJMg4oCUINmF2Kcg2YHZiiDYo9is2YfYstipINio2KfZhtiq2LjYp9ixINij2Ygg2YXZhtiq2YfZitipPC90ZD48L3RyPmA7CiAgYmluZFJvd3MoJCgnYXR0bicpKTsKfQoKLy8gLS0tLS0tLS0tLSBkcmF3ZXIgLS0tLS0tLS0tLQpmdW5jdGlvbiBvcGVuRHJhd2VyKGNvZGUpIHsKICBlZGl0aW5nID0gY29kZSA/IGRldnMuZmluZCgoeCkgPT4geC5jb2RlID09PSBjb2RlKSA6IG51bGw7CiAgY29uc3QgZCA9IGVkaXRpbmcgfHwge307CiAgJCgnZHQnKS50ZXh0Q29udGVudCA9IGVkaXRpbmcgPyAoZC5uYW1lIHx8ICfYrNmH2KfYsiAnICsgcHJldHR5KGQuY29kZSkpIDogJ9is2YfYp9iyINis2K/ZitivJzsKICAkKCdkc3ViJykuaW5uZXJIVE1MID0gZWRpdGluZyA/IGA8c3BhbiBjbGFzcz0iY29kZSI+JHtwcmV0dHkoZXNjKGQuY29kZSkpfTwvc3Bhbj4gwrcgJHtlc2MoZC5tb2RlbCB8fCAnJyl9IMK3INii2K7YsSDYuNmH2YjYsSAke2FnbyhkLnNlZW4pfSR7d2F0Y2hpbmcoZCkgPyAnPGJyPicgKyB3YXRjaGluZyhkKSA6ICcnfWAgOiAn2KfZg9iq2Kgg2KfZhNmD2YjYryDYp9mE2YTZiiDYuNin2YfYsSDYudmE2Ykg2LTYp9i02Kkg2KfZhNiy2KjZiNmGJzsKICAkKCdjb2RlJykudmFsdWUgPSBkLmNvZGUgPyBwcmV0dHkoZC5jb2RlKSA6ICcnOyAkKCdjb2RlJykuZGlzYWJsZWQgPSBmYWxzZTsKICAkKCduYW1lJykudmFsdWUgPSBkLm5hbWUgfHwgJyc7ICQoJ3duYW1lJykudmFsdWUgPSBkLndlbGNvbWUgfHwgJyc7ICQoJ2dycCcpLnZhbHVlID0gZC5ncnAgfHwgJyc7ICQoJ3BsJykudmFsdWUgPSBkLnBsYXlsaXN0IHx8IHBsYXlsaXN0c1swXSB8fCAnJzsKICAkKCd1JykudmFsdWUgPSAnJzsgJCgncCcpLnZhbHVlID0gJyc7ICQoJ2V4JykudmFsdWUgPSBkYXkoZC5leHBpcmVzKTsKICAkKCdsaGludCcpLnRleHRDb250ZW50ID0gZC5oYXNfbG9naW4gPyAn2KfZhNmK2YjYstixINmF2K3ZgdmI2Lgg2YjZhdi02YHZkdixLiDYp9mD2KrYqCDZitmI2LLYsSDZiNio2KfYs9mI2YjYsdivINis2K/Yp9ivINio2LMg2KXYsNinINio2K/ZgyDYqti62YrZkdix2YfZhS4nIDogJ9in2YPYqtioINin2YTZitmI2LLYsSDZiNin2YTYqNin2LPZiNmI2LHYryDYqtio2Lkg2KfZhNmAIHBsYXlsaXN0Lic7CiAgJCgnYWN0JykuY2xhc3NMaXN0LnRvZ2dsZSgnb24nLCBlZGl0aW5nID8gISFkLmFjdGl2ZSA6IHRydWUpOwogICQoJ2RlbCcpLmNsYXNzTGlzdC50b2dnbGUoJ2hpZGUnLCAhZWRpdGluZyk7ICQoJ3hzZWMnKS5jbGFzc0xpc3QudG9nZ2xlKCdoaWRlJywgIWVkaXRpbmcpOyAkKCd2c2VjJykuY2xhc3NMaXN0LnRvZ2dsZSgnaGlkZScsICFlZGl0aW5nKTsgJCgnY3NlYycpLmNsYXNzTGlzdC50b2dnbGUoJ2hpZGUnLCAhZWRpdGluZyk7IGNkcmF3KGQuaGFzX2NhbXMpOwogICQoJ3Zjb25mJykudmFsdWUgPSAnJzsgdmRyYXcoZC5oYXNfdnBuKTsgJCgnbHNlYycpLmNsYXNzTGlzdC50b2dnbGUoJ2hpZGUnLCAhZWRpdGluZyB8fCAhUFJJVkFURV9MSU5LUyk7IGxkcmF3KGQudG9rKTsKICByZW5kZXJFeHRyYXMoKTsgJCgnc20nKS50ZXh0Q29udGVudCA9ICcnOwogICQoJ3NjcmltJykuY2xhc3NMaXN0LmFkZCgnb3BlbicpOyAkKCdkcmF3ZXInKS5jbGFzc0xpc3QuYWRkKCdvcGVuJyk7CiAgc2V0VGltZW91dCgoKSA9PiAoZWRpdGluZyA/ICQoJ25hbWUnKSA6ICQoJ2NvZGUnKSkuZm9jdXMoKSwgMjUwKTsKfQpmdW5jdGlvbiBjbG9zZURyYXdlcigpIHsgJCgnc2NyaW0nKS5jbGFzc0xpc3QucmVtb3ZlKCdvcGVuJyk7ICQoJ2RyYXdlcicpLmNsYXNzTGlzdC5yZW1vdmUoJ29wZW4nKTsgZWRpdGluZyA9IG51bGw7IH0KJCgnYWRkJykub25jbGljayA9ICgpID0+IG9wZW5EcmF3ZXIobnVsbCk7CiQoJ2R4Jykub25jbGljayA9ICQoJ2NhbmNlbCcpLm9uY2xpY2sgPSAkKCdzY3JpbScpLm9uY2xpY2sgPSBjbG9zZURyYXdlcjsKZG9jdW1lbnQuYWRkRXZlbnRMaXN0ZW5lcigna2V5ZG93bicsIChlKSA9PiB7IGlmIChlLmtleSA9PT0gJ0VzY2FwZScpIHsgY2xvc2VEcmF3ZXIoKTsgY2xvc2VFQ2hhbigpOyB9IH0pOwokKCdhY3QnKS5vbmNsaWNrID0gKCkgPT4gJCgnYWN0JykuY2xhc3NMaXN0LnRvZ2dsZSgnb24nKTsKZG9jdW1lbnQucXVlcnlTZWxlY3RvckFsbCgnW2RhdGEtYWRkXScpLmZvckVhY2goKGIpID0+IGIub25jbGljayA9ICgpID0+IHsKICBjb25zdCBuID0gK2IuZGF0YXNldC5hZGQ7CiAgaWYgKCFuKSB7ICQoJ2V4JykudmFsdWUgPSAnJzsgcmV0dXJuOyB9CiAgY29uc3QgY3VyID0gJCgnZXgnKS52YWx1ZSA/IERhdGUucGFyc2UoJCgnZXgnKS52YWx1ZSkgOiAwOwogICQoJ2V4JykudmFsdWUgPSBkYXkoTWF0aC5tYXgoY3VyLCBEYXRlLm5vdygpKSArIG4gKiBEQVkpOwp9KTsKZnVuY3Rpb24gcmVuZGVyRXh0cmFzKCkgewogIGNvbnN0IHhzID0gZWRpdGluZz8uZXh0cmFzIHx8IFtdOwogICQoJ3hsaXN0JykuaW5uZXJIVE1MID0geHMubGVuZ3RoID8geHMubWFwKCh4KSA9PiBgPGRpdiBjbGFzcz0ieGwiPjxzcGFuIGNsYXNzPSJ0YWciPiR7ZXNjKHgpfTwvc3Bhbj48YnV0dG9uIGNsYXNzPSJidG4gcmVkIHNtIiBkYXRhLXg9IiR7ZXNjKHgpfSI+2LTZitmEPC9idXR0b24+PC9kaXY+YCkuam9pbignJykgOiAnPGRpdiBjbGFzcz0ibXV0ZWQiIHN0eWxlPSJmb250LXNpemU6MTNweCI+2YXYpyDZgdmKIHBsYXlsaXN0cyDYpdi22KfZgdmK2KkuPC9kaXY+JzsKICAkKCd4bGlzdCcpLnF1ZXJ5U2VsZWN0b3JBbGwoJ1tkYXRhLXhdJykuZm9yRWFjaCgoYikgPT4gYi5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogICAgaWYgKCFjb25maXJtKGDYtNmK2YQgJHtiLmRhdGFzZXQueH0g2YXZhiDZh9iw2Kcg2KfZhNis2YfYp9iy2J9gKSkgcmV0dXJuOwogICAgYXdhaXQgYXBpKCdleHRyYScsIHsgY29kZTogZWRpdGluZy5jb2RlLCBwbGF5bGlzdDogYi5kYXRhc2V0LngsIHJlbW92ZTogdHJ1ZSB9KTsKICAgIGF3YWl0IHJlbG9hZEVkaXRpbmcoKTsgdG9hc3QoJ9in2YbYtNin2YTYqicpOwogIH0pOwp9CmFzeW5jIGZ1bmN0aW9uIHJlbG9hZEVkaXRpbmcoKSB7IGNvbnN0IGMgPSBlZGl0aW5nPy5jb2RlOyBhd2FpdCBsb2FkKCk7IGlmIChjKSB7IGVkaXRpbmcgPSBkZXZzLmZpbmQoKHgpID0+IHguY29kZSA9PT0gYyk7IHJlbmRlckV4dHJhcygpOyB9IH0KJCgneGFkZCcpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgaWYgKCFlZGl0aW5nKSByZXR1cm47CiAgY29uc3QgciA9IGF3YWl0IGFwaSgnZXh0cmEnLCB7IGNvZGU6IGVkaXRpbmcuY29kZSwgcGxheWxpc3Q6ICQoJ3hwbCcpLnZhbHVlLCB1c2VyOiAkKCd4dScpLnZhbHVlLCBwYXNzOiAkKCd4cCcpLnZhbHVlIH0pOwogIGlmIChyLm9rKSB7ICQoJ3h1JykudmFsdWUgPSAnJzsgJCgneHAnKS52YWx1ZSA9ICcnOyBhd2FpdCByZWxvYWRFZGl0aW5nKCk7IHRvYXN0KCfYp9mG2LbYp9mB2Kog4pyTIOKAlCDYrtmE2Yog2KfZhNiy2KjZiNmGINmK2YPYqNizIFJlbG9hZCcpOyB9CiAgZWxzZSAkKCdzbScpLmlubmVySFRNTCA9IGA8c3BhbiBjbGFzcz0iYmFkIj4ke2VzYyhyLmVycm9yKX08L3NwYW4+YDsKfTsKLy8gc2hvd24gb25jZSB0aGUgVFYgYXBwIHRoYXQgcmVhZHMgYSBwcml2YXRlIGxpbmsgKDEuMC4yMTApIGlzIG91dDogYmVmb3JlIGl0LCB0aGUgYXBwIHdvdWxkIGxvc2UgaXRzIGd1aWRlCmNvbnN0IFBSSVZBVEVfTElOS1MgPSB0cnVlOwppZiAoUFJJVkFURV9MSU5LUykgJCgnbGFsbCcpLmNsYXNzTGlzdC5yZW1vdmUoJ2hpZGUnKTsKLy8gdGhlIGFkbWluIGFwcCAob3duZXIsIDggRGVjIDIwMjY6ICJ3aHkgbm8gcmVmcmVzaCBidXR0b24gaW4gdGhlIGFkbWluIGFwcCIpOiDin7MgcmVsb2FkcyBldmVyeXRoaW5nIHRoZXJlLCBhbmQgYSBuZXdlcgovLyBwdWJsaXNoZWQgYXBwIHNob3dzIGl0cyBvd24gYnV0dG9uCmNvbnN0IElOX0FQUCA9IC9TQVVESTFBZG1pbi8udGVzdChuYXZpZ2F0b3IudXNlckFnZW50KTsKaWYgKElOX0FQUCAmJiB3aW5kb3cuU2F1ZGlBcHAgJiYgU2F1ZGlBcHAudmVyc2lvbikgewogIGZldGNoKCdodHRwczovL2FwaS5naXRodWIuY29tL3JlcG9zL1NhdWRpMjM3MjMvVW5pZmllZC1NRU5BLUVQRy9yZWxlYXNlcy90YWdzL3NhdWRpLWFkbWluJywgeyBjYWNoZTogJ25vLXN0b3JlJyB9KS50aGVuKChyKSA9PiByLmpzb24oKSkudGhlbigoaikgPT4gewogICAgY29uc3QgbSA9IFN0cmluZyhqLmJvZHkgfHwgJycpLm1hdGNoKC92ZXJzaW9uQ29kZT0oXGQrKS8pOwogICAgaWYgKG0gJiYgK21bMV0gPiBTYXVkaUFwcC52ZXJzaW9uKCkpICQoJ2FwcG5ldycpLmNsYXNzTGlzdC5yZW1vdmUoJ2hpZGUnKTsKICB9KS5jYXRjaCgoKSA9PiB7IH0pOwp9Ci8vIGEgcHJpdmF0ZSBsaW5rIGZvciB0aGUgZGV2aWNlIChvd25lciwgOCBEZWMgMjAyNik6IG1hZGUsIHJlbmV3ZWQgb3IgdGFrZW4gb2ZmIHdpdGggb25lIGNsaWNrCmNvbnN0IGxkcmF3ID0gKHRvaykgPT4gewogIGNvbnN0IHBzID0gZWRpdGluZyAmJiBlZGl0aW5nLnByaXZfc2VlbjsKICAkKCdsc3RhdGUnKS5pbm5lckhUTUwgPSB0b2sgPyAocHMgJiYgRGF0ZS5ub3coKSAtIHBzIDwgODY0MDAwMDAgPyBgPHNwYW4gY2xhc3M9Im9rIj7wn5SSINi02LrZkdin2YQg2LnZhNmJINin2YTYsdin2KjYtyDYp9mE2K7Yp9i1IOKckzwvc3Bhbj4gPHNwYW4gY2xhc3M9Im11dGVkIj7Yotiu2LEg2YXYsdipICR7bmV3IERhdGUocHMpLnRvTG9jYWxlU3RyaW5nKCl9PC9zcGFuPjxicj5gIDogJzxzcGFuIGNsYXNzPSJtdXRlZCI+8J+UkiDYudmG2K/ZhyDYsdin2KjYtyDYrtin2LXYjCDYqNizINmE2LPYpyDZhdinINin2LPYqti52YXZhNmHICjYqNmK2LPYqti52YXZhNmHINmE2YXYpyDZitmD2YjZhiDYqti32KjZitmC2YcgMS4wLjIyNiDYo9mIINij2K3Yr9irINmI2YrZgdiq2K3Zhyk8L3NwYW4+PGJyPicpICsgYDxzcGFuIGNsYXNzPSJvayI+2KfZhNix2KfYqNi3Ojwvc3Bhbj48YnI+PHNwYW4gY2xhc3M9ImNvZGUiIHN0eWxlPSJ3aGl0ZS1zcGFjZTpub3JtYWw7d29yZC1icmVhazpicmVhay1hbGw7Zm9udC1zaXplOjEycHgiPiR7ZXNjKGxvY2F0aW9uLm9yaWdpbil9L3IvJHtlc2ModG9rKX0v4oCmPC9zcGFuPmAKICAgIDogJzxzcGFuIGNsYXNzPSJtdXRlZCI+2KjZitiz2KrYudmF2YQg2KfZhNix2KfYqNi3INin2YTYudin2YU8L3NwYW4+JzsKICAkKCdsb2ZmJykuY2xhc3NMaXN0LnRvZ2dsZSgnaGlkZScsICF0b2spOyAkKCdsbmV3JykudGV4dENvbnRlbnQgPSB0b2sgPyAn2LHYp9io2Lcg2KzYr9mK2K8gKNmK2LPZg9mR2LEg2KfZhNmC2K/ZitmFKScgOiAn2KfYudmF2YTZhyDYsdin2KjYtyDYrtin2LUnOwp9OwokKCdsbmV3Jykub25jbGljayA9IGFzeW5jICgpID0+IHsKICBpZiAoIWVkaXRpbmcpIHJldHVybjsKICBpZiAoZWRpdGluZy50b2sgJiYgIWNvbmZpcm0oJ9ix2KfYqNi3INis2K/Zitiv2J8g2KfZhNmC2K/ZitmFINio2YrZiNmC2YEg2YHZiNix2KfZi9iMINmI2KfZhNis2YfYp9iyINio2YrYp9iu2K8g2KfZhNis2K/ZitivINij2YjZhCDZhdinINmK2YHYqtitINin2YTYqti32KjZitmCLicpKSByZXR1cm47CiAgY29uc3QgciA9IGF3YWl0IGFwaSgnbGluaycsIHsgY29kZTogZWRpdGluZy5jb2RlLCBhY3Rpb246ICduZXcnIH0pOwogIGlmICghci5vaykgcmV0dXJuIHRvYXN0KHIuZXJyb3IgfHwgJ9mF2Kcg2LLYqNi3Jyk7CiAgYXdhaXQgcmVsb2FkRWRpdGluZygpOyBsZHJhdyhlZGl0aW5nICYmIGVkaXRpbmcudG9rKTsgdG9hc3QoJ9iq2YXYp9mFIPCflJIg4oCUINiu2YTZiiDYp9mE2LLYqNmI2YYg2YrZg9io2LMgUmVsb2FkINij2Ygg2YrZgdiq2K0g2KfZhNiq2LfYqNmK2YIg2YXZhiDYrNiv2YrYrycpOwp9OwokKCdsb2ZmJykub25jbGljayA9IGFzeW5jICgpID0+IHsKICBpZiAoIWVkaXRpbmcgfHwgIWNvbmZpcm0oJ9iq2LHYrNmR2Lkg2YfYsNinINin2YTYrNmH2KfYsiDZhNmE2LHYp9io2Lcg2KfZhNi52KfZhdifJykpIHJldHVybjsKICBjb25zdCByID0gYXdhaXQgYXBpKCdsaW5rJywgeyBjb2RlOiBlZGl0aW5nLmNvZGUsIGFjdGlvbjogJ29mZicgfSk7CiAgaWYgKCFyLm9rKSByZXR1cm4gdG9hc3Qoci5lcnJvciB8fCAn2YXYpyDYstio2LcnKTsKICBhd2FpdCByZWxvYWRFZGl0aW5nKCk7IGxkcmF3KGVkaXRpbmcgJiYgZWRpdGluZy50b2spOyB0b2FzdCgn2LHYrNi5INmE2YTYsdin2KjYtyDYp9mE2LnYp9mFJyk7Cn07CiQoJ2xhbGwnKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGNvbnN0IGxlZnQgPSBkZXZzLmZpbHRlcigoZCkgPT4gIWQudG9rKS5sZW5ndGg7CiAgaWYgKCFsZWZ0KSByZXR1cm4gdG9hc3QoJ9mD2YQg2KfZhNij2KzZh9iy2Kkg2LnZhtiv2YfYpyDYsdin2KjYtyDYrtin2LUg4pyTJyk7CiAgaWYgKCFjb25maXJtKGDYo9i52YXZhCDYsdin2KjYtyDYrtin2LUg2YTZgCAke2xlZnR9INis2YfYp9iy2J8g2YPZhCDYrNmH2KfYsiDYqNmK2KfYrtivINix2KfYqNi32Ycg2YTZhdinINmK2YPZiNmGINiq2LfYqNmK2YLZhyAxLjAuMjI2INij2Ygg2KPYrdiv2KsgKNio2YrYqtit2K/ZkdirINmE2K3Yp9mE2Ycp2Iwg2YjZhdinINio2YrYttmK2Lkg2LnZhtiv2Ycg2YjZhNinINil2LTZijog2KfZhNmF2YHYttmE2Kkg2YjYqtmD2YXZhNipINin2YTZhdi02KfZh9iv2Kkg2YjYp9mE2K/ZhNmK2YQg2KjZiti22YTZkdmI2KcuYCkpIHJldHVybjsKICBjb25zdCByID0gYXdhaXQgYXBpKCdsaW5rJywgeyBjb2RlOiAnYWxsJywgYWN0aW9uOiAnbmV3JyB9KTsKICBpZiAoIXIub2spIHJldHVybiB0b2FzdChyLmVycm9yIHx8ICfZhdinINiy2KjYtycpOwogIGF3YWl0IGxvYWQoKTsgdG9hc3QoYNiq2YXYp9mFIPCflJIg4oCUICR7T2JqZWN0LmtleXMoci5kb25lIHx8IHt9KS5sZW5ndGh9INis2YfYp9iyINi12KfYsSDYpdmE2YfZhSDYsdmI2KfYqNi3INiu2KfYtdipYCk7Cn07Ci8vIFByb3RvbiBvbmx5IChvd25lciwgMTEgTm92IDIwMjYpOiBwYXN0ZSB0aGUgZGV2aWNlJ3Mgb3duIFByb3RvbiBXaXJlR3VhcmQgZmlsZSwgb3IgdGFrZSBpdCBvZmYKY29uc3QgdmRyYXcgPSAob24pID0+IHsKICAkKCd2c3RhdGUnKS5pbm5lckhUTUwgPSBvbiA/ICc8c3BhbiBjbGFzcz0ib2siPvCfm6Eg2YfYsNinINin2YTYrNmH2KfYsiDYudmG2K/ZhyBWUE4g4oCUINio2YrYuNmH2LHZhNmHINiy2LEgVlBOIE9OL09GRjwvc3Bhbj4nIDogJzxzcGFuIGNsYXNzPSJtdXRlZCI+2YXYpyDZgdmKIFZQTiDZhNmH2LDYpyDYp9mE2KzZh9in2LIgKNmF2Kcg2KjZiti42YfYsdmE2Ycg2KPZiiDYrtmK2KfYsSBWUE4pPC9zcGFuPic7CiAgJCgndmRlbCcpLmNsYXNzTGlzdC50b2dnbGUoJ2hpZGUnLCAhb24pOwp9OwokKCd2c2F2ZScpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgaWYgKCFlZGl0aW5nKSByZXR1cm47CiAgY29uc3QgciA9IGF3YWl0IGFwaSgndnBuJywgeyBjb2RlOiBlZGl0aW5nLmNvZGUsIGNvbmY6ICQoJ3Zjb25mJykudmFsdWUgfSk7CiAgaWYgKHIub2spIHsgJCgndmNvbmYnKS52YWx1ZSA9ICcnOyBhd2FpdCByZWxvYWRFZGl0aW5nKCk7IHZkcmF3KGVkaXRpbmcuaGFzX3Zwbik7IHRvYXN0KCdWUE4g2KfZhtit2YHYuCDigJQg2K7ZhNmKINin2YTYstio2YjZhiDZitmD2KjYsyBSZWxvYWQnKTsgfQogIGVsc2UgJCgnc20nKS5pbm5lckhUTUwgPSBgPHNwYW4gY2xhc3M9ImJhZCI+JHtlc2Moci5lcnJvcil9PC9zcGFuPmA7Cn07CmNvbnN0IGNhbU1vZGUgPSAoKSA9PiB7CiAgY29uc3QgbSA9ICQoJ2Ntb2RlJykudmFsdWU7CiAgZm9yIChjb25zdCBmaWVsZCBvZiBbJ2Nob3N0JywnY3Jwb3J0J10pICQoZmllbGQpLnN0eWxlLmRpc3BsYXkgPSBtID09PSAnZGlyZWN0JyA/ICcnIDogJ25vbmUnOwogICQoJ2NzbicpLnN0eWxlLmRpc3BsYXkgPSBtID09PSAnY2xvdWQnID8gJycgOiAnbm9uZSc7CiAgJCgnY2d1aWRlJykudGV4dENvbnRlbnQgPSBtID09PSAna2VlcCcgPyAn2LnYr9mR2YQg2LnYr9ivINin2YTZg9in2YXZitix2KfYqiDYo9mIINio2YrYp9mG2KfYqiDYp9mE2YXYs9is2ZHZhCDZgdmC2LcuINin2YTYrdmC2YjZhCDYp9mE2YHYp9ix2LrYqSDYqtio2YLZiSDZg9mF2Kcg2YfZii4nIDoKICAgIG0gPT09ICdjbG91ZCcgPyAn2KPYr9iu2YQgU04g2YjYrdiz2KfYqCDYp9mE2YXYs9is2ZHZhCDZiNi52K/YryDYp9mE2YLZhtmI2KfYqi4g2YTYpyDYqtit2KrYp9isIElQINij2YggVlBOLiDZgtivINmE2Kcg2KrYr9i52YUg2KfZhNiz2K3Yp9io2Kkg2YfYsNinINin2YTYqti32KjZitmCLicgOgogICAgJ9in2LPYqtiu2K/ZhSDYudmG2YjYp9mGINin2YTZhdiz2KzZkdmEINiv2KfYrtmEINi02KjZg9ipINmF2YjYq9mI2YLYqSDYo9mIIFZQTi4g2YTYpyDYqtmB2KrYrSDZhdmG2KfZgdiwINin2YTZhdiz2KzZkdmEINmE2YTYpdmG2KrYsdmG2KouJzsKfTsKJCgnY21vZGUnKS5vbmNoYW5nZSA9IGNhbU1vZGU7CmNvbnN0IGNkcmF3ID0gKG9uKSA9PiB7CiAgZm9yIChjb25zdCBmaWVsZCBvZiBbJ2Nob3N0JywnY3Jwb3J0JywnY3NuJywnY3VzZXInLCdjY2gnLCdjcGFzcyddKSAkKGZpZWxkKS52YWx1ZSA9ICcnOwogICQoJ2Ntb2RlJykub3B0aW9uc1swXS5kaXNhYmxlZCA9ICFvbjsKICAkKCdjbW9kZScpLnZhbHVlID0gb24gPyAna2VlcCcgOiAnY2xvdWQnOwogICQoJ2NzdGF0ZScpLnRleHRDb250ZW50ID0gb24gPyAn2YrZiNis2K8g2KfYqti12KfZhCDZhdit2YHZiNi4LiDYudmG2K8g2KrYutmK2YrYsSDYp9mE2YjYrNmH2Kkg2KPYr9iu2YQg2YPZhNmF2Kkg2KfZhNmF2LHZiNixINmF2KzYr9iv2KfZiy4nIDogJ9mK2YHYttmR2YQg2K3Ys9in2Kgg2YXYtNin2YfYr9ipINmF2K3Yr9mI2K8g2KfZhNi12YTYp9it2YrYp9iqLic7CiAgJCgnY2RlbCcpLmNsYXNzTGlzdC50b2dnbGUoJ2hpZGUnLCAhb24pOwogIGNhbU1vZGUoKTsKfTsKJCgnY3NhdmUnKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGlmICghZWRpdGluZykgcmV0dXJuOwogIGNvbnN0IG1vZGUgPSAkKCdjbW9kZScpLnZhbHVlLCBjb2RlID0gZWRpdGluZy5jb2RlOwogIGNvbnN0IGIgPSB7Y29kZSwgbW9kZSwgdXNlcjogJCgnY3VzZXInKS52YWx1ZS50cmltKCksIHBhc3M6ICQoJ2NwYXNzJykudmFsdWUsIGNoOiAkKCdjY2gnKS52YWx1ZX07CiAgaWYgKG1vZGUgPT09ICdjbG91ZCcpIGIuc24gPSAkKCdjc24nKS52YWx1ZS50cmltKCk7CiAgaWYgKG1vZGUgPT09ICdkaXJlY3QnKSB7IGIuaG9zdCA9ICQoJ2Nob3N0JykudmFsdWUudHJpbSgpOyBiLnJwb3J0ID0gJCgnY3Jwb3J0JykudmFsdWU7IH0KICBpZiAobW9kZSA9PT0gJ2tlZXAnICYmICFiLnVzZXIgJiYgIWIucGFzcyAmJiAhYi5jaCkgcmV0dXJuIHRvYXN0KCfZhNmFINiq2KrYutmK2LEg2KfZhNil2LnYr9in2K/Yp9iqJyk7CiAgY29uc3QgciA9IGF3YWl0IGFwaSgnY2FtcycsIGIpOwogIGlmICghZWRpdGluZyB8fCBlZGl0aW5nLmNvZGUgIT09IGNvZGUpIHJldHVybjsKICBpZiAoIXIub2spIHJldHVybiB0b2FzdChlc2Moci5lcnJvciB8fCAn2KrYudiw2ZHYsSDYp9mE2K3Zgdi4JykpOwogICQoJ2NwYXNzJykudmFsdWUgPSAnJzsKICBhd2FpdCByZWxvYWRFZGl0aW5nKCk7IGNkcmF3KGVkaXRpbmc/Lmhhc19jYW1zKTsgdG9hc3QoJ9iq2YUg2KfZhNit2YHYuC4g2KfYtti62LcgUmVsb2FkINi52YTZiSDYp9mE2KrZhNmB2LLZitmI2YYnKTsKfTsKJCgnY2RlbCcpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgaWYgKCFlZGl0aW5nIHx8ICFjb25maXJtKCfYtNmK2YQg2KfZhNmD2KfZhdmK2LHYp9iqINmF2YYg2YfYsNinINin2YTYrNmH2KfYstifJykpIHJldHVybjsKICBjb25zdCByID0gYXdhaXQgYXBpKCdjYW1zJywgeyBjb2RlOiBlZGl0aW5nLmNvZGUsIHJlbW92ZTogdHJ1ZSB9KTsKICBpZiAoIXIub2spIHJldHVybiB0b2FzdCgn2KrYudiw2ZHYsSDYp9mE2K3YsNmBJyk7CiAgYXdhaXQgcmVsb2FkRWRpdGluZygpOyBjZHJhdyhlZGl0aW5nPy5oYXNfY2Ftcyk7IHRvYXN0KCfYqtmFINit2LDZgSDYpdi52K/Yp9iv2KfYqiDYp9mE2YPYp9mF2YrYsdin2KonKTsKfTsKJCgndmRlbCcpLm9uY2xpY2sgPSBhc3luYyAoKSA9PiB7CiAgaWYgKCFlZGl0aW5nIHx8ICFjb25maXJtKCfYtNmK2YQg2KfZhNmAIFZQTiDZhdmGINmH2LDYpyDYp9mE2KzZh9in2LLYnycpKSByZXR1cm47CiAgYXdhaXQgYXBpKCd2cG4nLCB7IGNvZGU6IGVkaXRpbmcuY29kZSwgY29uZjogJycgfSk7IGF3YWl0IHJlbG9hZEVkaXRpbmcoKTsgdmRyYXcoZWRpdGluZy5oYXNfdnBuKTsgdG9hc3QoJ9in2YbYtNin2YQg4oCUINio2YrYrtiq2YHZiiDYrtmK2KfYsSDYp9mE2YAgVlBOINmF2YYg2KfZhNis2YfYp9iyJyk7Cn07CiQoJ3NhdmUnKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGNvbnN0IGIgPSAkKCdzYXZlJyk7IGlmIChiLmRpc2FibGVkKSByZXR1cm47CiAgYi5kaXNhYmxlZCA9IHRydWU7IGNvbnN0IGJ0ID0gYi50ZXh0Q29udGVudDsgYi50ZXh0Q29udGVudCA9ICfYrNin2LHZiiDYp9mE2K3Zgdi44oCmJzsgJCgnc20nKS50ZXh0Q29udGVudCA9ICcnOwogIHRyeSB7IGF3YWl0IHNhdmVEZXYoKTsgfSBmaW5hbGx5IHsgYi5kaXNhYmxlZCA9IGZhbHNlOyBiLnRleHRDb250ZW50ID0gYnQ7IH0KfTsKYXN5bmMgZnVuY3Rpb24gc2F2ZURldigpIHsKICBjb25zdCBjb2RlID0gJCgnY29kZScpLnZhbHVlLnJlcGxhY2UoL1xEL2csICcnKTsKICBpZiAoY29kZS5sZW5ndGggIT09IDgpIHsgJCgnc20nKS5pbm5lckhUTUwgPSAnPHNwYW4gY2xhc3M9ImJhZCI+2YPZiNivINin2YTYrNmH2KfYsiA4INij2LHZgtin2YU8L3NwYW4+JzsgcmV0dXJuOyB9CiAgLy8gYSBuZXcgY29kZSBmb3IgdGhpcyBkZXZpY2UgKHRoZSBhcHAgd2FzIHB1dCBiYWNrKTogZXZlcnl0aGluZyBtb3ZlcyB0byBpdCBmaXJzdAogIGlmIChlZGl0aW5nICYmIGNvZGUgIT09IGVkaXRpbmcuY29kZSkgewogICAgaWYgKCFjb25maXJtKGDZhtmC2YQgJHtlZGl0aW5nLm5hbWUgfHwgJ9in2YTYrNmH2KfYsid9INmF2YYg2KfZhNmD2YjYryAke3ByZXR0eShlZGl0aW5nLmNvZGUpfSDZhNmE2YPZiNivINin2YTYrNiv2YrYryAke3ByZXR0eShjb2RlKX3Yn2ApKSByZXR1cm47CiAgICBjb25zdCBtID0gYXdhaXQgYXBpKCdyZWNvZGUnLCB7IGZyb206IGVkaXRpbmcuY29kZSwgdG86IGNvZGUgfSk7CiAgICBpZiAoIW0ub2spIHsgJCgnc20nKS5pbm5lckhUTUwgPSBgPHNwYW4gY2xhc3M9ImJhZCI+JHtlc2MobS5lcnJvcil9PC9zcGFuPmA7IHJldHVybjsgfQogICAgYXdhaXQgbG9hZCgpOyBlZGl0aW5nID0gZGV2cy5maW5kKCh4KSA9PiB4LmNvZGUgPT09IGNvZGUpIHx8IGVkaXRpbmc7CiAgfQogIGNvbnN0IGQgPSBkZXZzLmZpbmQoKHgpID0+IHguY29kZSA9PT0gY29kZSk7CiAgaWYgKCFkPy5oYXNfbG9naW4gJiYgKCEkKCd1JykudmFsdWUgfHwgISQoJ3AnKS52YWx1ZSkpIHsgJCgnc20nKS5pbm5lckhUTUwgPSAnPHNwYW4gY2xhc3M9ImJhZCI+2KfZg9iq2Kgg2KfZhNmK2YjYstixINmI2KfZhNio2KfYs9mI2YjYsdivPC9zcGFuPic7IHJldHVybjsgfQogIGNvbnN0IHIgPSBhd2FpdCBhcGkoJ3NhdmUnLCB7IGNvZGUsIG5hbWU6ICQoJ25hbWUnKS52YWx1ZS50cmltKCksIHdlbGNvbWU6ICQoJ3duYW1lJykudmFsdWUudHJpbSgpLCBncnA6ICQoJ2dycCcpLnZhbHVlLnRyaW0oKSwgcGxheWxpc3Q6ICQoJ3BsJykudmFsdWUsIHVzZXI6ICQoJ3UnKS52YWx1ZSwgcGFzczogJCgncCcpLnZhbHVlLCBleHBpcmVzOiAkKCdleCcpLnZhbHVlLCBhY3RpdmU6ICQoJ2FjdCcpLmNsYXNzTGlzdC5jb250YWlucygnb24nKSB9KTsKICBpZiAoIXIub2spIHsgJCgnc20nKS5pbm5lckhUTUwgPSBgPHNwYW4gY2xhc3M9ImJhZCI+JHtlc2Moci5lcnJvcil9PC9zcGFuPmA7IHJldHVybjsgfQogICQoJ3AnKS52YWx1ZSA9ICcnOyBjbG9zZURyYXdlcigpOyB0b2FzdCgn2KfZhtit2YHYuCDinJMg4oCUINiu2YTZiiDYp9mE2LLYqNmI2YYg2YrZg9io2LMgUmVsb2FkJyk7IGxvYWQoKTsKfQokKCdkZWwnKS5vbmNsaWNrID0gYXN5bmMgKCkgPT4gewogIGlmICghZWRpdGluZyB8fCAhY29uZmlybShg2K3YsNmBINin2YTYrNmH2KfYsiAke3ByZXR0eShlZGl0aW5nLmNvZGUpfSDZhtmH2KfYptmK2KfZi9ifYCkpIHJldHVybjsKICBhd2FpdCBhcGkoJ2RlbGV0ZScsIHsgY29kZTogZWRpdGluZy5jb2RlIH0pOyBjbG9zZURyYXdlcigpOyBhd2FpdCBsb2FkKCk7IHRvYXN0KCfYp9mG2K3YsNmBJyk7Cn07CmluaXQoKTsKc2V0SW50ZXJ2YWwoKCkgPT4geyBpZiAoISQoJ2FwcCcpLmNsYXNzTGlzdC5jb250YWlucygnaGlkZScpICYmICEkKCdkcmF3ZXInKS5jbGFzc0xpc3QuY29udGFpbnMoJ29wZW4nKSkgbG9hZCgpOyB9LCAxNTAwMCk7Cjwvc2NyaXB0PjwvYm9keT48L2h0bWw+Cg=="), (c) => c.charCodeAt(0)));
