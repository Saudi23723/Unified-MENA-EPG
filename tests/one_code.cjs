// one code for each device, also after the app is removed and put back. node tests/one_code.cjs
const fs = require("fs"), { DatabaseSync } = require("node:sqlite"), assert = require("assert"), path = require("path"), os = require("os");
(async () => {
  const tmp = path.join(fs.mkdtempSync(path.join(os.tmpdir(), "s-")), "w.mjs"); fs.copyFileSync(path.join(__dirname, "../cloudflare/saudi1_api.js"), tmp);
  const app = (await import(tmp)).default, db = new DatabaseSync(":memory:");
  const one = (q, a = []) => ({ bind: (...x) => one(q, x), x() { const s = db.prepare(q); return /^\s*select/i.test(q) ? s.all(...a) : (s.run(...a), []); },
    async run() { this.x(); return {}; }, async all() { return { results: this.x() }; }, async first() { return this.x()[0] || null; } });
  const env = { ENC_KEY: Buffer.alloc(32, 1).toString("base64"), DB: { prepare: (q) => one(q), batch: async (l) => l.map((s) => ({ results: s.x() })) } };
  const ask = async (code, hw) => (await app.fetch(new Request(`https://x.test/api/device?code=${code}&hw=${hw}&v=288&model=P`), env)).json();
  const A = "a".repeat(32), B = "b".repeat(32), n = (c) => db.prepare("SELECT count(*) c FROM devices WHERE code=?").get(c).c;
  const k = await crypto.subtle.importKey("raw", Buffer.alloc(32, 1), "AES-GCM", false, ["encrypt"]), iv = new Uint8Array(12);
  const login = Buffer.from(iv).toString("base64") + "." + Buffer.from(await crypto.subtle.encrypt({ name: "AES-GCM", iv }, k, Buffer.from('{"user":"u","pass":"p"}'))).toString("base64");
  const open = (c) => db.prepare("UPDATE devices SET login=?, playlist='strong' WHERE code=?").run(login, c);
  assert.equal((await ask("11111111", A)).status, "pending"); open("11111111");
  assert.equal((await ask("11111111", A)).status, "active");
  let r = await ask("22222222", A); assert.equal(r.status, "moved"); assert.equal(r.code, "11111111"); assert.equal(n("22222222"), 0); console.log("ok put back: its old code");
  assert.equal((await ask("33333333", B)).status, "pending"); console.log("ok another device: a code of its own");
  open("33333333"); assert.equal((await ask("33333333", A)).status, "active"); console.log("ok a code already opened is never taken away");
  db.prepare("UPDATE hw SET code='11111111' WHERE hw=?").run(A); db.prepare("UPDATE devices SET active=0 WHERE code='11111111'").run();
  r = await ask("44444444", A); assert.equal(r.code, "11111111"); assert.equal((await ask(r.code, A)).status, "stopped"); console.log("ok a stopped device stays stopped after a reinstall");
  db.prepare("DELETE FROM devices WHERE code='11111111'").run(); assert.equal((await ask("44444444", A)).status, "pending"); console.log("ok a deleted device starts new");
  assert.equal((await ask("55555555", "")).status, "pending"); console.log("ok an older app works as before");
})().catch((e) => { console.log("FAIL", e); process.exit(1); });
