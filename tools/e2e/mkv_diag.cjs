// What mkv.js makes of a file's start (owner, 2 Dec 2026: a real Argon MKV stopped at 2 s in the browser):
// the tracks, the first frames' times, and the time span of every MP4 piece written for picture and sound.
//   node tools/e2e/mkv_diag.cjs head.mkv
const fs = require("fs"), T = require("../../ios/mkv.js")._test;
const buf = fs.readFileSync(process.argv[2]);
const dem = new T.Demuxer(); let mux = null, c = null, vf = [], af = [];
dem.onReady = (m) => {
  c = T.chooseTracks(m);
  console.log("tracks", JSON.stringify(m.tracks.map((t) => ({ n: t.num, type: t.type, codec: t.codec, defDur: t.defDur, rate: t.rate, ch: t.ch, w: t.w, h: t.h, strip: t.strip ? t.strip.length : 0, privLen: t.priv ? t.priv.length : 0 }))));
  console.log("chosen", c.error || (c.v.mime + " | " + (c.a ? c.a.mime : "no sound") + " | frameNs " + c.v.frameNs + " | scale " + m.scale));
  if (c.error) process.exit(0);
  mux = new T.Muxer(c.v, c.a && !c.a.needHeader ? c.a : null, (c.v.frameNs || 40e6) * 2);
  const read = (seg) => { // the times inside a written piece (tfdt and the sample durations)
    const dv = new DataView(seg.buffer, seg.byteOffset); let i = 8; let base = 0, durs = 0, n = 0;
    const walk = (s, e) => { while (s < e) { const sz = dv.getUint32(s), ty = String.fromCharCode(seg[s + 4], seg[s + 5], seg[s + 6], seg[s + 7]);
      if (ty === "traf") walk(s + 8, s + sz);
      if (ty === "tfdt") base = dv.getUint32(s + 12) * 4294967296 + dv.getUint32(s + 16);
      if (ty === "trun") { n = dv.getUint32(s + 12); for (let k = 0; k < n; k++) durs += dv.getUint32(s + 20 + k * 16); }
      s += sz; } };
    walk(8, dv.getUint32(0)); return [base, base + durs, n];
  };
  mux.out = (k, seg) => { const [a, b, n] = read(seg), ts = k === "v" ? c.v.timescale : c.a.timescale; (k === "v" ? vf : af).push([(a / ts).toFixed(3), (b / ts).toFixed(3), n]); };
};
let frames = [];
dem.onFrame = (t, pts, key, data) => {
  if (!mux) return;
  if (t.type === 1) { if (frames.length < 70) frames.push((pts / 1e6).toFixed(0) + (key ? "K" : "")); mux.video(pts, key, data); }
  else if (c.a && t === c.a && !t.needHeader) mux.audio(pts, data);
};
for (let p = 0; p < buf.length; p += 1 << 20) dem.feed(new Uint8Array(buf.subarray(p, Math.min(buf.length, p + (1 << 20)))), p);
console.log("first video frame times (ms, K = key):", frames.join(" "));
console.log("video pieces [start, end, frames]:", JSON.stringify(vf.slice(0, 12)));
console.log("sound pieces [start, end, frames]:", JSON.stringify(af.slice(0, 12)));
