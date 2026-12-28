// SAUDI.TV video relay for Safari, OUTSIDE Cloudflare (owner, 1 Dec 2026: "Safari on Aroma / Family / Hydra").
// Safari on an https page will not play the providers' http video, and those providers refuse Cloudflare's servers
// (family4k 461, dream4k 520, up1 404 through the worker; 200 from an ordinary server). This tiny server does what
// the worker's /api/px does, from a host that is not Cloudflare (Koyeb's free instance). Same rules: only an active
// SAUDI.TV device (asked from the admin worker, kept 10 minutes), only http(s) to the internet, never a private address.
// No packages: Node 18+ only.
const http = require("http");

const ADMIN = process.env.ADMIN || "https://saudi1.1saifsaudi.workers.dev";
const PORT = Number(process.env.PORT || 8000);
const CORS = { "Access-Control-Allow-Origin": "*", "Access-Control-Expose-Headers": "Content-Length,Content-Range,Accept-Ranges", "Cache-Control": "no-store" };
const okCache = new Map();

async function allowed(code) {
  if (!/^\d{8}$/.test(code)) return false;
  const c = okCache.get(code);
  if (c && Date.now() - c.t < 600000) return c.yes;
  let yes = false;
  try { yes = (await fetch(ADMIN + "/api/ok?code=" + code)).status === 200; } catch (e) { yes = false; }
  okCache.set(code, { yes, t: Date.now() });
  return yes;
}

http.createServer(async (req, res) => {
  const url = new URL(req.url, "http://x");
  if (url.pathname === "/" || url.pathname === "/health") { res.writeHead(200, CORS); return res.end("ok"); }
  if (req.method === "OPTIONS") { res.writeHead(204, { ...CORS, "Access-Control-Allow-Headers": "Range" }); return res.end(); }
  if (url.pathname !== "/px") { res.writeHead(404, CORS); return res.end("no"); }
  const code = (url.searchParams.get("code") || "").replace(/\D/g, "");
  if (!(await allowed(code))) { res.writeHead(403, CORS); return res.end("not allowed"); }
  let t; try { t = new URL(url.searchParams.get("u") || ""); } catch (e) { res.writeHead(400, CORS); return res.end("bad link"); }
  if (!/^https?:$/.test(t.protocol) || /^(localhost|127\.|10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|169\.254\.|0\.)/.test(t.hostname)) { res.writeHead(400, CORS); return res.end("bad link"); }
  const h = { "User-Agent": "Lavf/60.3.100" };
  if (req.headers.range) h.Range = req.headers.range;
  let r, at = t.toString();
  try {
    for (let hop = 0; hop < 6; hop++) {
      r = await fetch(at, { headers: h, redirect: "manual" });
      const loc = r.status >= 300 && r.status < 400 ? r.headers.get("location") : null;
      if (!loc) break;
      at = new URL(loc, at).toString();
    }
  } catch (e) { res.writeHead(502, CORS); return res.end("provider unreachable"); }
  const ct = r.headers.get("content-type") || "";
  const path = new URL(at).pathname.toLowerCase();
  const self = "https://" + (req.headers["x-forwarded-host"] || req.headers.host) + "/px?code=" + code + "&u=";
  if (r.ok && !/\.(ts|m4s|aac|mp4|mkv|avi|mp3)$/.test(path) && (/mpegurl/i.test(ct) || /\.m3u8$/.test(path))) {
    const base = at;
    const via = (u) => self + encodeURIComponent(new URL(u, base).toString());
    const body = (await r.text()).split(/\r?\n/).map((ln) => {
      if (!ln.trim()) return ln;
      if (ln[0] === "#") return ln.replace(/URI="([^"]+)"/g, (m, u) => 'URI="' + via(u) + '"');
      return via(ln.trim());
    }).join("\n");
    res.writeHead(200, { ...CORS, "Content-Type": "application/vnd.apple.mpegurl" });
    return res.end(body);
  }
  const out = { ...CORS };
  for (const k of ["content-type", "content-length", "content-range", "accept-ranges"]) if (r.headers.get(k)) out[k] = r.headers.get(k);
  const dl = (url.searchParams.get("dl") || "").replace(/[^\w؀-ۿ .()\-]/g, " ").trim().slice(0, 120);
  if (dl) out["Content-Disposition"] = "attachment; filename*=UTF-8''" + encodeURIComponent(dl);
  res.writeHead(r.status, out);
  if (!r.body) return res.end();
  const reader = r.body.getReader();
  req.on("close", () => { try { reader.cancel(); } catch (e) {} });
  try { for (;;) { const { done, value } = await reader.read(); if (done) break; if (!res.write(Buffer.from(value))) await new Promise((ok) => res.once("drain", ok)); } } catch (e) {}
  res.end();
}).listen(PORT, () => console.log("SAUDI.TV relay on " + PORT));
