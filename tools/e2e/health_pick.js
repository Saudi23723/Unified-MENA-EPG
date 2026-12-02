// read again 2 Dec 2026 00:08 (open times, 169+)
// Throw-away worker (owner, 1 Dec 2026: the preview closed when a series was opened): gives the newest crash
// reports (kind, version, time, the error text) to a caller that knows the run's one-time key. No codes, no names.
export default {
  async fetch(req, env) {
    if (req.headers.get("x-key") !== env.KEY) return new Response("no", { status: 403 });
    const r = (await env.DB.prepare("SELECT t, kind, ver, info FROM health WHERE t > ? AND ver >= '1.0.169' AND info LIKE 'PERF Series details%' ORDER BY id DESC LIMIT 12")
      .bind(Date.now() - 6 * 3600000).all()).results || [];
    return new Response(JSON.stringify(r.map(x => ({ t: new Date(x.t).toISOString(), kind: x.kind, ver: x.ver, info: String(x.info || "").slice(0, 1200) }))),
      { headers: { "content-type": "application/json" } });
  }
};
