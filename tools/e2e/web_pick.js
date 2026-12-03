// Throw-away worker (owner, 2 Dec 2026: an Argon episode would not play in Safari, "make sure before anything"):
// gives the newest iPhone / web devices' codes to a caller that knows the run's one-time key. Deleted at once.
export default {
  async fetch(req, env) {
    if (req.headers.get("x-key") !== env.KEY) return new Response("no", { status: 403 });
    const r = (await env.DB.prepare("SELECT code, model, seen FROM devices WHERE model IN ('iPhone','iPad','Web') AND login IS NOT NULL ORDER BY seen DESC LIMIT 3").all()).results || [];
    return new Response(JSON.stringify(r), { headers: { "content-type": "application/json" } });
  }
};
