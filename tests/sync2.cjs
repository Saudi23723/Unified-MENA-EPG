// favorites / Continue watching between two devices of one customer, on a database that allows 50 queries per request
// (Cloudflare's free plan). node tests/sync2.cjs [worker file]
const fs = require("fs"), { DatabaseSync } = require("node:sqlite"), assert = require("assert"), path = require("path"), os = require("os");
(async () => {
  const f = process.argv[2] || path.join(__dirname, "../cloudflare/saudi1_api.js");
  const tmp = path.join(fs.mkdtempSync(path.join(os.tmpdir(), "s-")), "w.mjs"); fs.copyFileSync(f, tmp);
  const app = (await import(tmp)).default, db = new DatabaseSync(":memory:"); let n = 0;
  const one = (q, a = []) => ({ bind: (...x) => one(q, x),
    x() { if (++n > 50) throw new Error("too many queries"); const s = db.prepare(q); return /^\s*select/i.test(q) ? s.all(...a) : (s.run(...a), []); },
    async run() { this.x(); return {}; }, async all() { return { results: this.x() }; }, async first() { return this.x()[0] || null; } });
  const env = { DB: { prepare: (q) => one(q), batch: async (l) => l.map((s) => ({ results: s.x() })) } };
  const call = async (code, since, items) => { n = 0;
    const r = await app.fetch(new Request("https://x.test/api/sync2", { method: "POST", body: JSON.stringify({ code, since, items }) }), env); return { s: r.status, j: await r.json() }; };
  await call("00000000", 0, []);
  for (const c of ["11111111", "22222222"]) db.prepare("INSERT INTO devices (code, grp) VALUES (?, 'Saif')").run(c);
  const fav = { k: "vfav_m_strong#5", t: 1000, v: JSON.stringify({ id: 5, n: "سلمى \"x\"", p: "http://a/b.jpg" }) };
  const pile = Array.from({ length: 299 }, (_, i) => ({ k: "pos_strong_e" + i, t: 1000, v: '{"t":"l","v":5}' }));
  assert.equal((await call("11111111", 0, [{ k: "resume_strong#e1", t: 1000, v: '{"k":"e1"}' }])).s, 200); console.log("ok one episode");
  assert.equal((await call("11111111", 0, [...pile, fav])).s, 200); console.log("ok favorite with 299 others waiting");
  let r = (await call("22222222", 0, [])).j.rows; assert.equal(r.find((x) => x.k === fav.k).v, fav.v); assert.equal(r.length, 301); console.log("ok second device gets it");
  await call("22222222", 0, [{ k: fav.k, t: 2000, v: null }]); await call("11111111", 0, [{ ...fav, t: 1500 }]);
  r = (await call("11111111", 0, [])).j.rows.find((x) => x.k === fav.k); assert.equal(r.v, null); assert.equal(r.t, 2000); console.log("ok removal, older change loses");
  const big = JSON.stringify({ k: "e9", n: "a".repeat(60000) }); await call("11111111", 0, [{ k: "resume_strong#e9", t: 1, v: big }]);
  assert.equal((await call("22222222", 0, [])).j.rows.find((x) => x.k === "resume_strong#e9").v, big); console.log("ok long series kept whole");
})().catch((e) => { console.log("FAIL", e.message); process.exit(1); });
