// EPG clock (owner, 1 Dec 2026: "do the EPG thing fast"): GitHub drops most of this repo's scheduled runs (gaps of
// up to three hours were measured on 1-2 Dec 2026), Cloudflare's cron does not. Twice an hour, at :07 and :37, this
// worker starts "Build every EPG" on main. The token (EPG_CLOCK_TOKEN) can only start workflows in this one repo.
export default {
  async scheduled(event, env, ctx) {
    ctx.waitUntil(go(env));
  },
  async fetch() { return new Response("epg clock", { status: 200 }); }
};
async function go(env) {
  const r = await fetch("https://api.github.com/repos/Saudi23723/Unified-MENA-EPG/actions/workflows/update_all_epg.yml/dispatches", {
    method: "POST",
    headers: { "Authorization": "Bearer " + env.GH, "Accept": "application/vnd.github+json", "User-Agent": "saudi1-epg-clock",
               "X-GitHub-Api-Version": "2022-11-28", "Content-Type": "application/json" },
    body: JSON.stringify({ ref: "main" })
  });
  if (r.status !== 204) console.log("dispatch failed " + r.status + " " + (await r.text()).slice(0, 200));
}
