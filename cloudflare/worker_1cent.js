// 1cent relay (owner, 2 Dec 2026): 1cent / only4.tv gives an M3U playlist with a personal token, not an Xtream
// login. This worker answers the SAUDI.TV app as an Xtream server: groups and channels come from the repo
// (xtream/1cent/, built by tools/onecent_build.py from a token-free copy of the playlist), and every video link is
// redirected to only4.tv. The app's "password" is the viewer's only4 token; it is stored nowhere here and only goes
// into the redirect. Username can be anything (the 1cent login name, for the owner's own records).
// Deployed by .github/workflows/deploy_1cent.yml as the worker "onecent".
const PLAYLIST = "1cent";
const STREAMS = "http://s.only4.tv";
const REPO = "https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/";
const MAIN = REPO + "main/xtream/" + PLAYLIST + "/";
const DATA = REPO + "xtream-data/";
// the same only4 channel listed in two groups gets its own stream_id: only4 id + OFFSET * n (see onecent_build.py)
const OFFSET = 1000000;

const CORS = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "*" };
const JSONH = { ...CORS, "Content-Type": "application/json; charset=utf-8" };
const ESC = new Array(65536);
const esc = (c) => { const k = c.charCodeAt(0); return ESC[k] || (ESC[k] = "\\u" + k.toString(16).padStart(4, "0")); };
const asciiJson = (o) => JSON.stringify(o).replace(/[\u007f-￿]/g, esc);
const json = (o, ttl = 60) => new Response(asciiJson(o), { headers: { ...JSONH, "Cache-Control": `max-age=${ttl}` } });
const fresh = (u) => u + (u.includes("?") ? "&" : "?") + "v=" + Math.floor(Date.now() / 120000);
async function pass(url, ttl, empty) {
  const r = await fetch(fresh(url), { cf: { cacheTtl: Math.min(ttl, 120), cacheEverything: true } });
  if (!r.ok) return empty !== undefined ? json(empty, 60) : new Response("not found", { status: 404, headers: CORS });
  return new Response(r.body, { headers: { ...JSONH, "Cache-Control": `max-age=${Math.min(ttl, 300)}` } });
}
// only4 tokens are letters and digits: anything else is refused before it goes into a link
const goodToken = (t) => /^[A-Za-z0-9]{6,64}$/.test(t);

export default {
  async fetch(req, env, ctx) {
    const url = new URL(req.url);
    if (req.method === "OPTIONS") return new Response(null, { headers: CORS });
    const p = url.pathname;
    if (p === "/") return new Response("ok", { headers: CORS });

    if (p === "/player_api.php") {
      const q = url.searchParams, user = q.get("username") || "", pass_ = q.get("password") || "";
      const action = q.get("action") || "";
      if (!user || !goodToken(pass_)) return json({ user_info: { auth: 0 } }, 0);
      if (!action) {
        const now = Math.floor(Date.now() / 1000);
        return json({
          user_info: { username: user, password: pass_, message: "", auth: 1, status: "Active", exp_date: null,
            is_trial: "0", active_cons: "0", created_at: String(now), max_connections: "1",
            allowed_output_formats: ["m3u8", "ts"] },
          server_info: { url: url.hostname, port: url.protocol === "https:" ? "443" : "80", https_port: "443",
            server_protocol: url.protocol.replace(":", ""), rtmp_port: "0", timezone: "UTC", timestamp_now: now,
            time_now: new Date().toISOString().slice(0, 19).replace("T", " ") },
        }, 0);
      }
      if (action === "get_live_categories") return pass(MAIN + "live_categories.json", 900, []);
      if (action === "get_live_streams") {
        const cat = q.get("category_id");
        return pass(cat ? MAIN + `cat/${encodeURIComponent(cat)}.json` : MAIN + "live_streams.json", 900, []);
      }
      if (action === "get_simple_data_table" || action === "get_short_epg") {
        const id = q.get("stream_id") || "";
        const m = await fetch(DATA + `map/${PLAYLIST}/${Number(id) % 256}.json`, { cf: { cacheTtl: 900, cacheEverything: true } });
        if (!m.ok) return json({ epg_listings: [] });
        const file = (await m.json())[id];
        if (!file) return json({ epg_listings: [] });
        if (action === "get_simple_data_table") return pass(DATA + `epg/${file}.json`, 600, { epg_listings: [] });
        const r = await fetch(DATA + `epg/${file}.json`, { cf: { cacheTtl: 600, cacheEverything: true } });
        if (!r.ok) return json({ epg_listings: [] });
        const now = Date.now() / 1000;
        return json({ epg_listings: ((await r.json()).epg_listings || []).filter((x) => Number(x.stop_timestamp) > now)
          .slice(0, Number(q.get("limit")) || 4) }, 300);
      }
      // 1cent has no movies or series: empty lists, never an error
      if (/^get_(vod_categories|series_categories|vod_streams|series)$/.test(action)) return json([], 3600);
      return json({}, 60);
    }

    // Video: /live/<user>/<token>/<stream_id>.(ts|m3u8). The app keeps the first redirect's address and goes there
    // straight next time (Api.learnDirect), so the first hop stays on this worker (/go/...) and only the second one
    // leaves for only4.tv: the app then keeps this worker's own address, never only4's (whose paths differ).
    let m = p.match(/^\/live\/[^/]+\/([^/]+)\/(\d+)\.(ts|m3u8)$/);
    if (m) {
      const tok = decodeURIComponent(m[1]);
      if (!goodToken(tok)) return new Response("bad token", { status: 403, headers: CORS });
      return Response.redirect(`${url.origin}/go/${m[2]}.${m[3]}?token=${tok}`, 302);
    }
    m = p.match(/^\/go\/(\d+)\.(ts|m3u8)$/);
    if (m) {
      const tok = url.searchParams.get("token") || "";
      if (!goodToken(tok)) return new Response("bad token", { status: 403, headers: CORS });
      const id = Number(m[1]) % OFFSET;
      // .ts: only4's MPEG-TS address; if that does not play, the app tries the .m3u8 link by itself (LiveActivity)
      const tail = m[2] === "m3u8" ? "video.m3u8" : "mpegts";
      return Response.redirect(`${STREAMS}/${id}/${tail}?token=${tok}`, 302);
    }
    return new Response("not found", { status: 404, headers: CORS });
  },
};
