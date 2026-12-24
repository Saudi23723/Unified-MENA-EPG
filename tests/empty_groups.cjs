// a playlist relay that answers with an empty list: the private link gives the last good groups. node tests/empty_groups.cjs
const fs = require("fs"), { DatabaseSync } = require("node:sqlite"), assert = require("assert"), path = require("path"), os = require("os");
(async () => {
  const tmp = path.join(fs.mkdtempSync(path.join(os.tmpdir(), "s-")), "w.mjs"); fs.copyFileSync(path.join(__dirname, "../cloudflare/saudi1_api.js"), tmp);
  const app = (await import(tmp)).default, db = new DatabaseSync(":memory:");
  const one = (q, a = []) => ({ bind: (...x) => one(q, x), x() { const s = db.prepare(q); return /^\s*select/i.test(q) ? s.all(...a) : (s.run(...a), []); },
    async run() { this.x(); return {}; }, async all() { return { results: this.x() }; }, async first() { return this.x()[0] || null; } });
  const env = { DB: { prepare: (q) => one(q), batch: async (l) => l.map((s) => ({ results: s.x() })) } };
  let body = "[]"; globalThis.fetch = async () => new Response(body, { headers: { "content-length": String(Buffer.byteLength(body)), "Content-Type": "application/json" } });
  const ask = async (a) => { const r = await app.fetch(new Request("https://x.test/r/abcdefghijklmnop/argon/player_api.php?username=u&password=p&action=" + a), env); return [r.status, await r.text()]; };
  await app.fetch(new Request("https://x.test/api/device?code=1"), env); await app.fetch(new Request("https://x.test/api/device?code=11111111"), env);
  db.prepare("UPDATE devices SET tok='abcdefghijklmnop'").run();
  assert.equal((await ask("get_live_categories"))[0], 503); console.log("ok empty, none kept: an error, not an empty list");
  const good = '[{"category_id":"1","category_name":"USA"}]'; body = good; assert.deepEqual(await ask("get_live_categories"), [200, good]); console.log("ok good list passes");
  body = '[{"category_id":"9001","category_name":"FLO"}]'; assert.deepEqual(await ask("get_live_categories"), [200, good]);
  body = "[]"; assert.deepEqual(await ask("get_live_categories"), [200, good]); console.log("ok empty: the last good list");
  assert.equal((await ask("get_live_streams"))[0], 503); body = '[' + '{"stream_id":1,"name":"x"},'.repeat(20) + '{"stream_id":2}]'; assert.deepEqual(await ask("get_live_streams"), [200, body]); console.log("ok channels");
  body = "[]"; assert.deepEqual(await ask("get_vod_categories"), [200, "[]"]); console.log("ok other requests untouched");
})().catch((e) => { console.log("FAIL", e); process.exit(1); });
