// Offline test of ios/mkv.js (owner, 2 Dec 2026): each .mkv given is read in 1 MB pieces exactly as the player
// reads it, the MP4 written for the picture and for the sound is saved, and ffprobe / ffmpeg check it.
//   node tools/e2e/mkv_test.cjs file.mkv [outdir]
const fs = require("fs"), path = require("path"), { execFileSync } = require("child_process");
const MKV = require("../../ios/mkv.js"), T = MKV._test;
const file = process.argv[2], out = process.argv[3] || "/tmp";
const buf = fs.readFileSync(file);
const dem = new T.Demuxer();
let mux = null, c = null; const parts = { v: [], a: [] };
dem.onReady = (m) => {
  c = T.chooseTracks(m);
  if (c.error) { console.log("ERROR", c.error); process.exit(2); }
  mux = new T.Muxer(c.v, c.a && !c.a.needHeader ? c.a : null, (c.v.frameNs || 40e6) * (c.v.kind === "hevc" ? 4 : 2));
  mux.out = (k, seg) => parts[k].push(seg);
  console.log("video", c.v.mime, c.v.w + "x" + c.v.h, "frame ms", (c.v.frameNs / 1e6).toFixed(2), "| sound", c.a ? c.a.mime : "none", "| cues", m.cues ? m.cues.length : "-", "cuesPos", m.cuesPos);
};
dem.onFrame = (t, pts, key, data) => {
  if (!mux) return;
  if (t.type === 1) mux.video(pts, key, data);
  else if (c.a && t === c.a) {
    if (t.needHeader) {
      const info = t.kind === "ac3" ? T.ac3Info(data) : T.eac3Info(data);
      if (!info) return;
      if (t.kind === "ac3") t.dac3 = info.dac3; else t.dec3 = info.dec3;
      t.timescale = info.rate; t.samples = info.samples; t.frameNs = info.samples * 1e9 / info.rate; t.needHeader = false; mux.a = t;
    }
    mux.audio(pts, data);
  }
};
for (let p = 0; p < buf.length; p += 1 << 20) dem.feed(new Uint8Array(buf.subarray(p, Math.min(buf.length, p + (1 << 20)))), p);
mux.flush();
const base = path.join(out, path.basename(file, ".mkv"));
fs.writeFileSync(base + "_v.mp4", Buffer.concat([Buffer.from(T.init(c.v)), ...parts.v.map(Buffer.from)]));
if (c.a && parts.a.length) fs.writeFileSync(base + "_a.mp4", Buffer.concat([Buffer.from(T.init(c.a)), ...parts.a.map(Buffer.from)]));
const probe = (f, sel) => execFileSync("ffprobe", ["-v", "error", "-select_streams", sel, "-show_entries", "stream=codec_name,nb_read_frames,duration:format=duration", "-count_frames", "-of", "compact", f]).toString().trim();
const src = probe(file, "v:0"), srcA = c.a ? probe(file, "a:0") : "";
console.log("source video:", src); console.log("ours   video:", probe(base + "_v.mp4", "v:0"));
if (c.a) { console.log("source sound:", srcA); console.log("ours   sound:", probe(base + "_a.mp4", "a:0")); }
// a full decode: any error in the stream shows here
const dec = (f) => { try { return execFileSync("ffmpeg", ["-v", "error", "-i", f, "-f", "null", "-"], { stdio: ["ignore", "pipe", "pipe"] }).toString() || "decode ok"; } catch (e) { return "DECODE ERROR " + e.stderr; } };
console.log("decode video:", dec(base + "_v.mp4").slice(0, 300));
if (c.a) console.log("decode sound:", dec(base + "_a.mp4").slice(0, 300));
// presentation order: every frame's time strictly increasing once sorted, none before decode
const pts = execFileSync("ffprobe", ["-v", "error", "-select_streams", "v:0", "-show_entries", "packet=pts,dts", "-of", "csv=p=0", base + "_v.mp4"]).toString().trim().split("\n").map((l) => l.split(",").map(Number));
let bad = 0, dup = 0; const seen = new Set();
for (const [p, d] of pts) { if (p < d) bad++; if (seen.has(p)) dup++; seen.add(p); }
console.log("packets", pts.length, "pts<dts", bad, "duplicate pts", dup);
// picture and sound in step: each stream's first time against the source's
const st = (f, sel) => execFileSync("ffprobe", ["-v", "error", "-select_streams", sel, "-show_entries", "stream=start_time", "-of", "csv=p=0", f]).toString().trim();
if (c.a && parts.a.length) console.log("start: source v/a", st(file, "v:0"), st(file, "a:0"), "| ours v/a", st(base + "_v.mp4", "v:0"), st(base + "_a.mp4", "a:0"));
