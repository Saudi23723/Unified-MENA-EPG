/* MKV in Safari (owner, 2 Dec 2026: "I need a proper solution" for the Argon episodes that are Matroska files, even
 * the ones the provider calls .mp4). Safari plays H.264 / HEVC video and AAC / AC-3 / E-AC-3 / MP3 sound, but not
 * the Matroska box they come in. This reads the Matroska file piece by piece while it plays and puts the same
 * video and sound, untouched (no re-encoding), into fragmented MP4 that Safari's media source plays
 * (ManagedMediaSource on iPhone, iOS 17.1 and newer; MediaSource elsewhere).
 *
 *   MKV.supported()                      -> can this browser do it at all
 *   MKV.play(video, url, fromMs, onFail) -> starts; url answers HTTP Range requests (our /api/px link)
 *   player.stop()
 *
 * No libraries. Also loads in Node (module.exports) for the tests in tools/e2e/mkv_test.mjs.
 */
(function (root) {
  "use strict";

  // ---------------------------------------------------------------- EBML (Matroska) reading
  var ID = {
    EBML: 0x1A45DFA3, Segment: 0x18538067, SeekHead: 0x114D9B74, Seek: 0x4DBB, SeekID: 0x53AB, SeekPosition: 0x53AC,
    Info: 0x1549A966, TimecodeScale: 0x2AD7B1, Duration: 0x4489, Tracks: 0x1654AE6B, TrackEntry: 0xAE,
    TrackNumber: 0xD7, TrackType: 0x83, CodecID: 0x86, CodecPrivate: 0x63A2, DefaultDuration: 0x23E383, FlagDefault: 0x88,
    Video: 0xE0, PixelWidth: 0xB0, PixelHeight: 0xBA, Audio: 0xE1, SamplingFrequency: 0xB5, Channels: 0x9F,
    ContentEncodings: 0x6D80, ContentEncoding: 0x6240, ContentCompression: 0x5034, ContentCompAlgo: 0x4254, ContentCompSettings: 0x4255,
    Cluster: 0x1F43B675, Timecode: 0xE7, SimpleBlock: 0xA3, BlockGroup: 0xA0, Block: 0xA1, ReferenceBlock: 0xFB,
    Cues: 0x1C53BB6B, CuePoint: 0xBB, CueTime: 0xB3, CueTrackPositions: 0xB7, CueClusterPosition: 0xF1,
    Tags: 0x1254C367, Attachments: 0x1941A469, Chapters: 0x1043A770
  };
  var TOP = {}; [ID.Cluster, ID.Cues, ID.Tags, ID.Attachments, ID.Chapters, ID.SeekHead, ID.Info, ID.Tracks].forEach(function (x) { TOP[x] = 1; });

  // a variable-length number at b[i]: {v, n} (n bytes), or null if not all there; unknown size -> v = -1
  function vint(b, i, end, keepMarker) {
    if (i >= end) return null;
    var f = b[i], n = 1, m = 0x80;
    while (n <= 8 && !(f & m)) { n++; m >>= 1; }
    if (n > 8 || i + n > end) return n > 8 ? { v: -2, n: 1 } : null;
    var v = keepMarker ? f : (f & (m - 1)), all = (f & (m - 1)) === m - 1;
    for (var k = 1; k < n; k++) { v = v * 256 + b[i + k]; if (b[i + k] !== 0xFF) all = false; }
    return { v: (!keepMarker && all) ? -1 : v, n: n };
  }
  function uint(b, i, n) { var v = 0; for (var k = 0; k < n; k++) v = v * 256 + b[i + k]; return v; }
  function float(b, i, n) { var dv = new DataView(b.buffer, b.byteOffset + i, n); return n === 4 ? dv.getFloat32(0) : dv.getFloat64(0); }
  function str(b, i, n) { var s = ""; for (var k = 0; k < n; k++) { if (!b[i + k]) break; s += String.fromCharCode(b[i + k]); } return s; }
  // every child of b[i..end): calls fn(id, dataStart, size)
  function each(b, i, end, fn) {
    while (i < end) {
      var id = vint(b, i, end, true); if (!id) return; i += id.n;
      var sz = vint(b, i, end); if (!sz) return; i += sz.n;
      var size = sz.v < 0 ? end - i : Math.min(sz.v, end - i);
      fn(id.v, i, size); i += size;
    }
  }

  function parseInfo(b, i, n, mkv) {
    each(b, i, i + n, function (id, s, z) {
      if (id === ID.TimecodeScale) mkv.scale = uint(b, s, z);
      else if (id === ID.Duration) mkv.durationTc = float(b, s, z);
    });
  }
  function parseTracks(b, i, n, mkv) {
    each(b, i, i + n, function (id, s, z) {
      if (id !== ID.TrackEntry) return;
      var t = { num: 0, type: 0, codec: "", priv: null, defDur: 0, isDefault: true, w: 0, h: 0, rate: 0, ch: 0, strip: null };
      each(b, s, s + z, function (id2, s2, z2) {
        if (id2 === ID.TrackNumber) t.num = uint(b, s2, z2);
        else if (id2 === ID.TrackType) t.type = uint(b, s2, z2);
        else if (id2 === ID.CodecID) t.codec = str(b, s2, z2);
        else if (id2 === ID.CodecPrivate) t.priv = b.slice(s2, s2 + z2);
        else if (id2 === ID.DefaultDuration) t.defDur = uint(b, s2, z2);
        else if (id2 === ID.FlagDefault) t.isDefault = uint(b, s2, z2) !== 0;
        else if (id2 === ID.Video) each(b, s2, s2 + z2, function (id3, s3, z3) { if (id3 === ID.PixelWidth) t.w = uint(b, s3, z3); else if (id3 === ID.PixelHeight) t.h = uint(b, s3, z3); });
        else if (id2 === ID.Audio) each(b, s2, s2 + z2, function (id3, s3, z3) { if (id3 === ID.SamplingFrequency) t.rate = float(b, s3, z3); else if (id3 === ID.Channels) t.ch = uint(b, s3, z3); });
        else if (id2 === ID.ContentEncodings) each(b, s2, s2 + z2, function (id3, s3, z3) {
          if (id3 !== ID.ContentEncoding) return;
          each(b, s3, s3 + z3, function (id4, s4, z4) {
            if (id4 !== ID.ContentCompression) return;
            var algo = 0, set = null;
            each(b, s4, s4 + z4, function (id5, s5, z5) { if (id5 === ID.ContentCompAlgo) algo = uint(b, s5, z5); else if (id5 === ID.ContentCompSettings) set = b.slice(s5, s5 + z5); });
            if (algo === 3) t.strip = set || new Uint8Array(0); else t.compressed = true;   // 3: header stripping; others (zlib...) not handled
          });
        });
      });
      mkv.tracks.push(t);
    });
  }
  function parseSeekHead(b, i, n, mkv) {
    each(b, i, i + n, function (id, s, z) {
      if (id !== ID.Seek) return;
      var sid = 0, pos = -1;
      each(b, s, s + z, function (id2, s2, z2) { if (id2 === ID.SeekID) sid = uint(b, s2, z2); else if (id2 === ID.SeekPosition) pos = uint(b, s2, z2); });
      if (sid === ID.Cues && pos >= 0) mkv.cuesPos = pos;
    });
  }
  function parseCues(b, i, n, mkv) {
    var out = [];
    each(b, i, i + n, function (id, s, z) {
      if (id !== ID.CuePoint) return;
      var t = -1, pos = -1;
      each(b, s, s + z, function (id2, s2, z2) {
        if (id2 === ID.CueTime) t = uint(b, s2, z2);
        else if (id2 === ID.CueTrackPositions && pos < 0) each(b, s2, s2 + z2, function (id3, s3, z3) { if (id3 === ID.CueClusterPosition) pos = uint(b, s3, z3); });
      });
      if (t >= 0 && pos >= 0) out.push({ t: t, pos: pos });
    });
    out.sort(function (a, b2) { return a.t - b2.t; });
    mkv.cues = out;
  }

  // the frames of a block (lacing: none, Xiph, fixed, EBML)
  function frames(b, i, end, lacing) {
    if (!lacing) return [b.subarray(i, end)];
    var count = b[i] + 1; i++;
    var sizes = [], k, v;
    if (lacing === 1) {
      for (k = 0; k < count - 1; k++) { var s = 0; do { v = b[i++]; s += v; } while (v === 255); sizes.push(s); }
    } else if (lacing === 3) {
      var first = vint(b, i, end); i += first.n; sizes.push(first.v); var prev = first.v;
      for (k = 1; k < count - 1; k++) {
        var d = vint(b, i, end); i += d.n;
        var bias = Math.pow(2, 7 * d.n - 1) - 1; prev = prev + (d.v - bias); sizes.push(prev);
      }
    } else if (lacing === 2) {
      var each2 = (end - i) / count; for (k = 0; k < count - 1; k++) sizes.push(each2);
    }
    var used = 0; for (k = 0; k < sizes.length; k++) used += sizes[k];
    sizes.push(end - i - used);
    var out = [];
    for (k = 0; k < sizes.length; k++) { out.push(b.subarray(i, i + sizes[k])); i += sizes[k]; }
    return out;
  }

  // ---------------------------------------------------------------- the streaming parser
  // feed(bytes, absoluteOffsetOfBytes) as they arrive; it calls onFrame(track, ptsNs, isKey, data) in file order
  function Demuxer() {
    this.mkv = { scale: 1000000, durationTc: 0, tracks: [], cues: null, cuesPos: -1, segStart: -1 };
    this.buf = new Uint8Array(0); this.base = 0;     // buf[0] is file offset base
    this.state = "head";                              // head | segment | cluster
    this.clusterEnd = -1; this.clusterTc = 0; this.skipTo = -1;
    this.onReady = null; this.onFrame = null; this.ready = false;
  }
  Demuxer.prototype.reset = function (offset) {       // continue from a new place in the file (a seek): at a Cluster
    this.buf = new Uint8Array(0); this.base = offset; this.state = "segment"; this.clusterEnd = -1; this.skipTo = -1; this.sync = true;
  };
  Demuxer.prototype.feed = function (bytes, at) {
    if (at !== this.base + this.buf.length) { this.buf = new Uint8Array(0); this.base = at; }
    if (this.buf.length) { var nb = new Uint8Array(this.buf.length + bytes.length); nb.set(this.buf); nb.set(bytes, this.buf.length); this.buf = nb; }
    else this.buf = bytes;
    var used = this.parse();
    this.buf = this.buf.subarray(used); this.base += used;
  };
  Demuxer.prototype.parse = function () {
    var b = this.buf, i = 0, end = b.length, mkv = this.mkv;
    if (this.skipTo >= 0) { var s = this.skipTo - this.base; if (s > end) return end; i = s; this.skipTo = -1; }
    // after a jump into the middle of the file: find the next Cluster
    if (this.sync) {
      while (i + 4 <= end && !(b[i] === 0x1F && b[i + 1] === 0x43 && b[i + 2] === 0xB6 && b[i + 3] === 0x75)) i++;
      if (i + 4 > end) return Math.max(0, end - 3);
      this.sync = false;
    }
    for (;;) {
      if (this.state === "cluster" && this.clusterEnd >= 0 && this.base + i >= this.clusterEnd) this.state = "segment";
      var id = vint(b, i, end, true); if (!id) return i;
      var sz = vint(b, i + id.n, end); if (!sz) return i;
      if (id.v === -2 || sz.v === -2) { this.sync = true; return i + 1; }   // garbage: look for the next Cluster
      var head = id.n + sz.n, s0 = i + head, size = sz.v;
      if (this.state === "head") {
        if (id.v === ID.EBML) { if (s0 + size > end) return i; i = s0 + size; continue; }
        if (id.v === ID.Segment) { mkv.segStart = this.base + s0; this.state = "segment"; i = s0; continue; }
        if (s0 + size > end) return i; i = s0 + size; continue;
      }
      if (this.state === "segment") {
        if (id.v === ID.Cluster) {
          this.state = "cluster"; this.clusterEnd = size < 0 ? -1 : this.base + s0 + size; i = s0;
          if (!this.ready) { this.ready = true; this.onReady && this.onReady(mkv); }
          continue;
        }
        if (id.v === ID.Info || id.v === ID.Tracks || id.v === ID.SeekHead || (id.v === ID.Cues && !mkv.cues)) {
          if (size < 0) { i = s0; continue; }
          if (s0 + size > end) return i;
          if (id.v === ID.Info) parseInfo(b, s0, size, mkv);
          else if (id.v === ID.Tracks) parseTracks(b, s0, size, mkv);
          else if (id.v === ID.SeekHead) parseSeekHead(b, s0, size, mkv);
          else parseCues(b, s0, size, mkv);
          i = s0 + size; continue;
        }
        if (size < 0) { i = s0; continue; }
        if (s0 + size > end) { this.skipTo = this.base + s0 + size; return end; }
        i = s0 + size; continue;
      }
      // inside a Cluster
      if (TOP[id.v]) { this.state = "segment"; continue; }    // the end of a Cluster of unknown size
      if (id.v === ID.Timecode) { if (s0 + size > end) return i; this.clusterTc = uint(b, s0, size); i = s0 + size; continue; }
      if (id.v === ID.SimpleBlock || id.v === ID.BlockGroup) {
        if (size < 0) { this.sync = true; return i + 1; }
        if (s0 + size > end) return i;
        if (id.v === ID.SimpleBlock) this.block(b, s0, s0 + size, null);
        else {
          var blk = null, ref = false, self = this;
          each(b, s0, s0 + size, function (id2, s2, z2) { if (id2 === ID.Block) blk = [s2, s2 + z2]; else if (id2 === ID.ReferenceBlock) ref = true; });
          if (blk) self.block(b, blk[0], blk[1], !ref);
        }
        i = s0 + size; continue;
      }
      if (size < 0) { i = s0; continue; }
      if (s0 + size > end) { this.skipTo = this.base + s0 + size; return end; }
      i = s0 + size;
    }
  };
  Demuxer.prototype.block = function (b, i, end, keyFromGroup) {
    var tn = vint(b, i, end); i += tn.n;
    var rel = (b[i] << 8) | b[i + 1]; if (rel & 0x8000) rel -= 0x10000; i += 2;
    var flags = b[i++];
    var key = keyFromGroup === null ? !!(flags & 0x80) : keyFromGroup;
    var t = this.trackByNum(tn.v); if (!t) return;
    var pts = (this.clusterTc + rel) * this.mkv.scale;   // ns
    var fr = frames(b, i, end, (flags >> 1) & 3);
    var dur = t.frameNs || 0;
    for (var k = 0; k < fr.length; k++) {
      var data = fr[k];
      if (t.strip && t.strip.length) { var x = new Uint8Array(t.strip.length + data.length); x.set(t.strip); x.set(data, t.strip.length); data = x; }
      else data = data.slice();
      this.onFrame && this.onFrame(t, pts + k * dur, key && k === 0, data);
    }
  };
  Demuxer.prototype.trackByNum = function (n) { var ts = this.mkv.tracks; for (var k = 0; k < ts.length; k++) if (ts[k].num === n && ts[k].use) return ts[k]; return null; };

  // ---------------------------------------------------------------- MP4 writing
  function u32(n) { return [(n >>> 24) & 255, (n >>> 16) & 255, (n >>> 8) & 255, n & 255]; }
  function u16(n) { return [(n >>> 8) & 255, n & 255]; }
  function u64(n) { var hi = Math.floor(n / 4294967296), lo = n >>> 0; return u32(hi).concat(u32(lo)); }
  function cat(parts) {
    var len = 0, k; for (k = 0; k < parts.length; k++) len += parts[k].length;
    var o = new Uint8Array(len), p = 0;
    for (k = 0; k < parts.length; k++) { o.set(parts[k], p); p += parts[k].length; }
    return o;
  }
  function A(x) { return x instanceof Uint8Array ? x : new Uint8Array(x); }
  function box(type) {
    var kids = Array.prototype.slice.call(arguments, 1).map(A), len = 8;
    for (var k = 0; k < kids.length; k++) len += kids[k].length;
    return cat([A(u32(len)), A([type.charCodeAt(0), type.charCodeAt(1), type.charCodeAt(2), type.charCodeAt(3)])].concat(kids));
  }
  function full(type, v, f) { return box.apply(null, [type, [v].concat(u32(f).slice(1))].concat(Array.prototype.slice.call(arguments, 3))); }
  var MATRIX = [0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 64, 0, 0, 0];

  function esds(oti, dsi) {
    var dsiPart = dsi && dsi.length ? [0x05, dsi.length].concat(Array.prototype.slice.call(dsi)) : [];
    var dcd = [0x04, 13 + dsiPart.length, oti, 0x15, 0, 0, 0].concat(u32(0), u32(0), dsiPart);
    var es = [0x03, 3 + dcd.length + 3, 0, 1, 0].concat(dcd, [0x06, 1, 2]);
    return full("esds", 0, 0, es);
  }
  function audioEntry(t) {
    var rate = Math.round(t.rate) || 48000, ch = t.ch || 2;
    var head = [0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0].concat(u16(ch), u16(16), [0, 0, 0, 0], u16(rate > 65535 ? 0 : rate), [0, 0]);
    if (t.kind === "aac") return box("mp4a", head, esds(0x40, t.priv));
    if (t.kind === "mp3") return box("mp4a", head, esds(0x6B, null));
    if (t.kind === "ac3") return box("ac-3", head, box("dac3", t.dac3));
    if (t.kind === "eac3") return box("ec-3", head, box("dec3", t.dec3));
  }
  function videoEntry(t) {
    var head = [0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0].concat(u32(0), u32(0), u32(0), u16(t.w), u16(t.h), u32(0x00480000), u32(0x00480000), u32(0), u16(1),
      new Array(32).fill(0), u16(0x18), [0xFF, 0xFF]);
    return t.kind === "hevc" ? box("hvc1", head, box("hvcC", t.priv)) : box("avc1", head, box("avcC", t.priv));
  }
  function init(t) {
    var vid = t.type === 1, ts = t.timescale;
    var mvhd = full("mvhd", 0, 0, u32(0), u32(0), u32(1000), u32(0), u32(0x00010000), u16(0x0100), [0, 0], u32(0), u32(0), MATRIX, new Array(24).fill(0), u32(2));
    var tkhd = full("tkhd", 0, 3, u32(0), u32(0), u32(1), u32(0), u32(0), u32(0), u32(0), u16(0), u16(0), u16(vid ? 0 : 0x0100), [0, 0], MATRIX,
      u32(vid ? t.w << 16 : 0), u32(vid ? t.h << 16 : 0));
    var mdhd = full("mdhd", 0, 0, u32(0), u32(0), u32(ts), u32(0), u16(0x55C4), [0, 0]);
    var hdlr = full("hdlr", 0, 0, u32(0), vid ? [118, 105, 100, 101] : [115, 111, 117, 110], u32(0), u32(0), u32(0), vid ? [86, 105, 100, 101, 111, 0] : [83, 111, 117, 110, 100, 0]);
    var xmhd = vid ? full("vmhd", 0, 1, u16(0), u16(0), u16(0), u16(0)) : full("smhd", 0, 0, u16(0), u16(0));
    var dinf = box("dinf", full("dref", 0, 0, u32(1), full("url ", 0, 1)));
    var stbl = box("stbl", full("stsd", 0, 0, u32(1), vid ? videoEntry(t) : audioEntry(t)), full("stts", 0, 0, u32(0)), full("stsc", 0, 0, u32(0)), full("stsz", 0, 0, u32(0), u32(0)), full("stco", 0, 0, u32(0)));
    var trak = box("trak", tkhd, box("mdia", mdhd, hdlr, box("minf", xmhd, dinf, stbl)));
    var mvex = box("mvex", full("trex", 0, 0, u32(1), u32(1), u32(0), u32(0), u32(0)));
    return cat([box("ftyp", [105, 115, 111, 53], u32(0), [105, 115, 111, 53, 105, 115, 111, 54, 109, 112, 52, 49]), box("moov", mvhd, trak, mvex)]);
  }
  // one fragment: samples [{dts, dur, cts, key, data}] (track timescale)
  function fragment(t, seq, samples) {
    var n = samples.length, k, size = 0;
    for (k = 0; k < n; k++) size += samples[k].data.length;
    var trunLen = 12 + 4 + 4 + n * 16;
    var trun = [0x00, 0x00, 0x0F, 0x01].concat(u32(n), u32(0));   // v0, flags: data-offset, duration, size, flags, cts
    for (k = 0; k < n; k++) {
      var s = samples[k];
      trun = trun.concat(u32(s.dur), u32(s.data.length), u32(s.key ? 0x02000000 : 0x01010000), u32(Math.max(0, s.cts | 0)));
    }
    var tfhd = full("tfhd", 0, 0x020000, u32(1));   // default-base-is-moof
    var tfdt = full("tfdt", 1, 0, u64(samples[0].dts));
    var trunBox = box("trun", trun);
    var traf = box("traf", tfhd, tfdt, trunBox);
    var moof = box("moof", full("mfhd", 0, 0, u32(seq)), traf);
    // the data offset (from the start of moof to the first sample)
    var off = moof.length + 8, at = moof.length - trunBox.length + 8 + 8;
    moof.set(u32(off), at);
    var mdat = new Uint8Array(8 + size); mdat.set(u32(8 + size)); mdat.set([109, 100, 97, 116], 4);
    var p = 8; for (k = 0; k < n; k++) { mdat.set(samples[k].data, p); p += samples[k].data.length; }
    return cat([moof, mdat]);
  }

  // ---------------------------------------------------------------- codecs
  function hex2(n) { return (n < 16 ? "0" : "") + n.toString(16); }
  function hevcString(c) {
    if (!c || c.length < 13) return "hvc1.1.6.L93.B0";
    var space = c[1] >> 6, tier = (c[1] >> 5) & 1, prof = c[1] & 31;
    var compat = uint(c, 2, 4), rev = 0; for (var k = 0; k < 32; k++) rev = rev * 2 + ((compat >>> k) & 1);
    var cons = [], last = 0; for (k = 6; k < 12; k++) { cons.push(c[k]); if (c[k]) last = cons.length; }
    var s = "hvc1." + (space ? String.fromCharCode(64 + space) : "") + prof + "." + rev.toString(16).toUpperCase() + "." + (tier ? "H" : "L") + c[12];
    for (k = 0; k < last; k++) s += "." + cons[k].toString(16).toUpperCase();
    return s;
  }
  function ac3Info(f) {
    if (!f || f.length < 7 || f[0] !== 0x0B || f[1] !== 0x77) return null;
    var fscod = f[4] >> 6, frmsizecod = f[4] & 63, bsid = f[5] >> 3, bsmod = f[5] & 7;
    var bits = (f[6] << 8) | f[7], p = 15, acmod = (bits >> 13) & 7; p = 13;
    if ((acmod & 1) && acmod !== 1) p -= 2; if (acmod & 4) p -= 2; if (acmod === 2) p -= 2;
    var lfe = (bits >> (p - 1)) & 1;
    var v = (fscod << 22) | (bsid << 17) | (bsmod << 14) | (acmod << 11) | (lfe << 10) | ((frmsizecod >> 1) << 5);
    return { dac3: [(v >> 16) & 255, (v >> 8) & 255, v & 255], rate: [48000, 44100, 32000][fscod] || 48000, samples: 1536 };
  }
  function eac3Info(f) {
    if (!f || f.length < 6 || f[0] !== 0x0B || f[1] !== 0x77) return null;
    var frmsiz = ((f[2] & 7) << 8) | f[3], fscod = f[4] >> 6, numblk = (f[4] >> 4) & 3, rate;
    var blocks = fscod === 3 ? 6 : [1, 2, 3, 6][numblk];
    rate = fscod === 3 ? [24000, 22050, 16000][(f[4] >> 4) & 3] : [48000, 44100, 32000][fscod];
    var acmod = (f[4] >> 1) & 7, lfe = f[4] & 1, bsid = f[5] >> 3;
    var dataRate = Math.round(((frmsiz + 1) * 2 * 8 * rate / (blocks * 256)) / 1000);
    var b = [(dataRate >> 5) & 255, ((dataRate & 31) << 3) | 0, ((fscod === 3 ? 0 : fscod) << 6) | (bsid << 1) | 0, (acmod << 1) | lfe, 0];
    return { dec3: b, rate: rate, samples: blocks * 256 };
  }
  function aacRate(priv) {
    if (!priv || priv.length < 2) return 0;
    var idx = ((priv[0] & 7) << 1) | (priv[1] >> 7);
    return [96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350][idx] || 0;
  }
  function aacPrivFor(codec, rate, ch) {   // A_AAC/MPEG4/LC etc. without CodecPrivate
    var rates = [96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350];
    var idx = rates.indexOf(Math.round(rate)); if (idx < 0) idx = 3;
    var obj = /MAIN/.test(codec) ? 1 : /SSR/.test(codec) ? 3 : 2;
    return new Uint8Array([(obj << 3) | (idx >> 1), ((idx & 1) << 7) | ((ch || 2) << 3)]);
  }

  // which tracks to use and their codec strings; an error text when it cannot be done
  function chooseTracks(mkv) {
    var v = null, a = null, k;
    for (k = 0; k < mkv.tracks.length; k++) { var t = mkv.tracks[k]; if (t.type === 1 && !v) v = t; }
    for (k = 0; k < mkv.tracks.length; k++) { t = mkv.tracks[k]; if (t.type === 2 && (!a || (!a.isDefault && t.isDefault))) a = t; }
    if (!v) return { error: "no video track" };
    if (v.compressed) return { error: "compressed video track" };
    if (v.codec === "V_MPEG4/ISO/AVC" && v.priv && v.priv.length > 3) { v.kind = "avc"; v.mime = 'video/mp4; codecs="avc1.' + hex2(v.priv[1]) + hex2(v.priv[2]) + hex2(v.priv[3]) + '"'; }
    else if (v.codec === "V_MPEGH/ISO/HEVC" && v.priv) { v.kind = "hevc"; v.mime = 'video/mp4; codecs="' + hevcString(v.priv) + '"'; }
    else return { error: "video " + v.codec };
    v.use = true; v.timescale = 90000; v.frameNs = v.defDur || 0;
    if (a && !a.compressed) {
      if (/^A_AAC/.test(a.codec)) {
        a.kind = "aac"; if (!a.priv || a.priv.length < 2) a.priv = aacPrivFor(a.codec, a.rate, a.ch);
        var obj = a.priv[0] >> 3; a.mime = 'audio/mp4; codecs="mp4a.40.' + (obj === 5 || obj === 29 ? 2 : obj) + '"';
        a.rate = aacRate(a.priv) || a.rate; a.samples = 1024;
      } else if (a.codec === "A_AC3") { a.kind = "ac3"; a.mime = 'audio/mp4; codecs="ac-3"'; a.samples = 1536; a.needHeader = true; }
      else if (a.codec === "A_EAC3") { a.kind = "eac3"; a.mime = 'audio/mp4; codecs="ec-3"'; a.samples = 1536; a.needHeader = true; }
      else if (a.codec === "A_MPEG/L3") { a.kind = "mp3"; a.mime = 'audio/mp4; codecs="mp4a.6B"'; a.samples = 1152; }
      else a = { skip: a.codec };
      if (a && !a.skip) { a.use = true; a.timescale = Math.round(a.rate) || 48000; a.frameNs = a.samples * 1e9 / a.timescale; }
    }
    return { v: v, a: a && !a.skip ? a : null, audioSkipped: a && a.skip };
  }

  // ---------------------------------------------------------------- frames -> fragments
  // video: decode times run evenly (one frame duration each), re-set at a key frame when they drift; presentation =
  // the file's time + G (G = reorder room so no frame shows before it is decoded); sound: the file's time + G
  function Muxer(v, a, G) {
    this.v = v; this.a = a; this.G = G; this.seq = 1;
    this.vq = []; this.aq = []; this.vDts = -1; this.out = null;
  }
  Muxer.prototype.reanchor = function () { this.vDts = -1; this.vq = []; this.aq = []; this.aNext = undefined; };
  Muxer.prototype.video = function (ptsNs, key, data) {
    var v = this.v, ts = v.timescale;
    if (this.vDts < 0 && !key && !this.hold) return;       // start at a key frame
    // no frame duration in the file: the smallest step between the first frames' times (in their display order)
    if (!v.frameNs) {
      (this.hold = this.hold || []).push([ptsNs, key, data]);
      if (this.hold.length < 24) return;
      var ps = this.hold.map(function (x) { return x[0]; }).sort(function (x, y) { return x - y; }), dmin = 0;
      for (var k = 1; k < ps.length; k++) { var dd = ps[k] - ps[k - 1]; if (dd > 1000000 && (!dmin || dd < dmin)) dmin = dd; }
      v.frameNs = dmin || 40000000;
      var h = this.hold; this.hold = null;
      for (k = 0; k < h.length; k++) this.video(h[k][0], h[k][1], h[k][2]);
      return;
    }
    var d = Math.round(v.frameNs * ts / 1e9), pts = Math.round((ptsNs + this.G) * ts / 1e9);
    var want = pts - Math.round(this.G * ts / 1e9);          // a key frame's decode time
    if (key && this.vq.length) this.flushVideo();
    if (this.vDts < 0) this.vDts = want;
    else if (key && (want > this.vDts + ts / 2 || want < this.vDts - ts / 2)) this.vDts = Math.max(this.lastV + 1, want);
    var s = { dts: this.vDts, dur: d, cts: pts - this.vDts, key: key, data: data };
    this.vq.push(s); this.lastV = this.vDts; this.vDts += d;
    if (this.vq.length >= 120) this.flushVideo();
  };
  Muxer.prototype.audio = function (ptsNs, data) {
    var a = this.a; if (!a) return;
    if (this.vDts < 0) return;                             // sound starts with the picture
    var ts = a.timescale, t = Math.round((ptsNs + this.G) * ts / 1e9);
    // the sound runs on without holes: a file's small jumps (a real Argon file: 58 ms at 2 s) are taken up (a hole in the
    // sound stops the picture too, in Safari and Chrome alike); only a jump of over a second starts again at the file's time
    if (this.aNext === undefined || Math.abs(t - this.aNext) > ts) { this.flushAudio(); this.aNext = t; }
    this.aq.push({ dts: this.aNext, dur: a.samples, cts: 0, key: true, data: data }); this.aNext += a.samples;
    if (this.aq.length >= 90) this.flushAudio();
  };
  Muxer.prototype.flushVideo = function () { if (this.vq.length) { this.out("v", fragment(this.v, this.seq++, this.vq)); this.vq = []; } };
  Muxer.prototype.flushAudio = function () { if (this.aq.length) { this.out("a", fragment(this.a, this.seq++, this.aq)); this.aq = []; } };
  Muxer.prototype.flush = function () { this.flushVideo(); this.flushAudio(); };

  // ---------------------------------------------------------------- the player
  var MS = root.ManagedMediaSource || root.MediaSource;
  function supported() { return !!MS && typeof MS.isTypeSupported === "function"; }

  function play(video, url, fromMs, onFail, log) {
    log = log || function () {};
    var CHUNK = 1 << 20, AHEAD = 90, BEHIND = 30;
    var dem = new Demuxer(), mux = null, ms = null, sbV = null, sbA = null, qV = [], qA = [];
    var size = -1, pos = 0, stopped = false, fetching = false, ended = false, gen = 0, G = 0, started = false, fails = 0;
    var mkv = null;

    function fail(why) { if (stopped) return; log("fail " + why); stop(); onFail && onFail(why); }
    function stop() { stopped = true; gen++; try { if (video.srcObject) video.srcObject = null; video.removeAttribute("src"); video.load(); } catch (e) {} }

    function get(from, to) {
      var my = gen;
      return fetch(url, { headers: { Range: "bytes=" + from + "-" + to } }).then(function (r) {
        if (my !== gen) throw "old";
        if (r.status !== 206 && r.status !== 200) throw "HTTP " + r.status;
        var cr = r.headers.get("Content-Range"); if (cr) { var m = cr.match(/\/(\d+)/); if (m) size = +m[1]; }
        return r.arrayBuffer().then(function (ab) { if (my !== gen) throw "old"; return { data: new Uint8Array(ab), status: r.status }; });
      });
    }

    function bufferedEnd(sb) {
      try { var b = sb.buffered, t = video.currentTime; for (var k = 0; k < b.length; k++) if (b.start(k) <= t + 0.5 && b.end(k) >= t) return b.end(k); } catch (e) {}
      return video.currentTime;
    }
    function pump() {                                   // appends what is waiting, one at a time per buffer
      [[sbV, qV], [sbA, qA]].forEach(function (p) {
        var sb = p[0], q = p[1]; if (!sb || sb.updating || !q.length) return;
        try { sb.appendBuffer(q[0]); q.shift(); }
        catch (e) {
          if (e && e.name === "QuotaExceededError") { trim(true); return; }
          fail("append " + (e && e.name));
        }
      });
      if (ended && !qV.length && !qA.length && !(sbV && sbV.updating) && !(sbA && sbA.updating) && ms.readyState === "open") { try { ms.endOfStream(); } catch (e) {} }
    }
    function trim(hard) {
      var t = video.currentTime - (hard ? 5 : BEHIND);
      [sbV, sbA].forEach(function (sb) { if (sb && !sb.updating && t > 0) try { if (sb.buffered.length && sb.buffered.start(0) < t) sb.remove(0, t); } catch (e) {} });
    }
    function next() {                                   // reads on while less than AHEAD seconds are waiting
      if (stopped || fetching || ended) return;
      if (started && sbV && bufferedEnd(sbV) - video.currentTime > AHEAD) return;
      if (qV.length + qA.length > 40) return;
      if (size >= 0 && pos >= size) { mux && mux.flush(); ended = true; pump(); return; }
      fetching = true;
      var from = pos, mine = gen;
      get(from, from + CHUNK - 1).then(function (r) {
        if (mine !== gen) return;
        fetching = false; fails = 0;
        if (r.status === 200 && from > 0) throw "no Range support";
        pos = from + r.data.length;
        dem.feed(r.data, from);
        if (r.data.length < CHUNK && (size < 0 || pos >= size)) { mux && mux.flush(); ended = true; }
        pump(); trim(false); next();
      }).catch(function (e) {
        // a read from before a jump: it no longer counts (and must not free the reading going on now)
        if (e === "old" || mine !== gen || stopped) return;
        fetching = false;
        // the provider sometimes refuses one request ("proxy token missing", 400; seen on Argon 2 Dec 2026) and takes
        // the next: up to 8 tries, the picture keeps playing from what is already in
        if (++fails <= 8) setTimeout(next, 700 * fails); else fail(String(e));
      });
    }

    dem.onReady = function (m) {
      mkv = m;
      var c = chooseTracks(m);
      if (c.error) return fail(c.error);
      if (!MS.isTypeSupported(c.v.mime)) return fail("not supported here: " + c.v.mime);
      if (c.a && !MS.isTypeSupported(c.a.mime)) { log("sound not supported: " + c.a.mime); c.a.use = false; c.a = null; }
      // reorder room: two frames (B-frames), a little more for HEVC
      G = (c.v.frameNs || 40000000) * (c.v.kind === "hevc" ? 4 : 2);
      mux = new Muxer(c.v, c.a, G);
      mux.out = function (k, seg) { (k === "v" ? qV : qA).push(seg); pump(); };
      a0 = c.a; v0 = c.v;
      // AC-3 / E-AC-3: their box needs the first sound frame's header, so both buffers open with it (a buffer added
      // after the other one has data is refused by some browsers); without sound after 60 frames, picture only
      if (!(a0 && a0.needHeader)) open();
    };
    var a0 = null, v0 = null, opened = false, vSeen = 0;
    function open() {
      if (opened) return; opened = true;
      try {
        sbV = ms.addSourceBuffer(v0.mime); sbV.mode = "segments"; sbV.addEventListener("updateend", afterAppend);
        if (a0 && !a0.needHeader) { sbA = ms.addSourceBuffer(a0.mime); sbA.mode = "segments"; sbA.addEventListener("updateend", afterAppend); qA.unshift(init(a0)); }
        else if (a0) mux.a = null;
        qV.unshift(init(v0));
        if (mkv.durationTc) ms.duration = mkv.durationTc * mkv.scale / 1e9 + G / 1e9;
      } catch (e) { return fail("source buffer " + (e && e.name)); }
      pump();
    }
    dem.onFrame = function (t, ptsNs, key, data) {
      if (!mux || again) return;
      if (guess && t.type === 1 && key) {
        var at = (ptsNs + G) / 1e9;
        if (at > guess.sec + 1 && guess.tries < 6 && guess.off > mkv.segStart) {
          var dur = mkv.durationTc * mkv.scale / 1e9 || 1;
          guess.tries++; guess.off = Math.max(mkv.segStart, guess.off - Math.max(2 * CHUNK, Math.floor(size * (at - guess.sec) / dur * 1.3)));
          // (after this piece of the file has been read through: the reader is in the middle of it now)
          var g = guess; again = true; setTimeout(function () { again = false; if (!stopped) { jump(g.sec, g.off); guess = g; } }, 0); return;
        }
        guess = null;
      }
      if (t.type === 1) { mux.video(ptsNs, key, data); if (!opened && ++vSeen > 60) open(); }
      else if (t === mux.a) {
        if (t.needHeader) {
          var h = t.kind === "ac3" ? ac3Info(data) : eac3Info(data);
          if (!h) return;
          if (t.kind === "ac3") t.dac3 = h.dac3; else t.dec3 = h.dec3;
          t.timescale = h.rate; t.samples = h.samples; t.frameNs = h.samples * 1e9 / h.rate; t.needHeader = false;
          if (!opened) open();
        }
        mux.audio(ptsNs, data);
      }
    };
    function afterAppend() {
      pump();
      if (!started && sbV && sbV.buffered.length) {
        started = true;
        var want = fromMs > 0 ? fromMs / 1000 + G / 1e9 : sbV.buffered.start(0);
        try { if (Math.abs(video.currentTime - want) > 0.3) video.currentTime = Math.max(want, sbV.buffered.start(0)); } catch (e) {}
        var p = video.play(); if (p && p.catch) p.catch(function () {});
      }
      next();
    }

    // jumping: where in the file a time is (the Cues, else a guess by size), then read on from the Cluster found
    // without Cues the place is a guess by size; when the first picture found is after the time asked, it reads again
    // from earlier (up to 6 times)
    var guess = null, again = false;
    function jump(sec, offIn) {
      if (!mkv) return;
      var tc = (sec - G / 1e9) * 1e9 / mkv.scale, off = -1;
      if (offIn !== undefined) off = offIn;
      else {
        guess = null;
        if (mkv.cues && mkv.cues.length) { for (var k = 0; k < mkv.cues.length; k++) if (mkv.cues[k].t <= tc) off = mkv.segStart + mkv.cues[k].pos; else break; }
        if (off < 0) {
          var dur = mkv.durationTc || 0;
          off = size > 0 && dur > 0 ? Math.max(mkv.segStart, Math.floor(size * Math.min(0.999, tc / dur)) - CHUNK) : mkv.segStart;
          guess = { sec: sec, off: off, tries: 0 };
        }
      }
      gen++; fetching = false; ended = false; pos = off; qV.length = 0; qA.length = 0;
      dem.reset(off); mux.reanchor();
      [sbV, sbA].forEach(function (sb) { if (sb) try { if (sb.updating) sb.abort(); } catch (e) {} });
      next();
    }
    video.addEventListener("seeking", function () {
      if (stopped || !sbV) return;
      var t = video.currentTime, b = sbV.buffered;
      for (var k = 0; k < b.length; k++) if (b.start(k) <= t && t < b.end(k) - 0.5) return;
      jump(t);
    });
    video.addEventListener("timeupdate", function () { if (!stopped) next(); });

    // the file's start: the Cues may be at its end, read them once the head is in (for jumping)
    var cuesTried = false;
    var origReady = dem.onReady;
    dem.onReady = function (m) {
      origReady(m);
      if (!cuesTried && !m.cues && m.cuesPos >= 0 && m.segStart >= 0) {
        cuesTried = true;
        var at = m.segStart + m.cuesPos, tries = 0;
        (function readCues() {
          fetch(url, { headers: { Range: "bytes=" + at + "-" + (at + (4 << 20) - 1) } }).then(function (r) { if (!r.ok) throw r.status; return r.arrayBuffer(); }).then(function (ab) {
            var b = new Uint8Array(ab), id = vint(b, 0, b.length, true); if (!id || id.v !== ID.Cues) return;
            var sz = vint(b, id.n, b.length); if (!sz || id.n + sz.n + sz.v > b.length) return;
            parseCues(b, id.n + sz.n, sz.v, m); log("cues " + m.cues.length);
          }).catch(function () { if (!stopped && ++tries < 4) setTimeout(readCues, 1500 * tries); });
        })();
      }
    };

    ms = new MS();
    if (root.ManagedMediaSource && MS === root.ManagedMediaSource) { video.disableRemotePlayback = true; }
    video.removeAttribute("src");
    try { video.srcObject = null; } catch (e) {}
    if ("srcObject" in video && root.ManagedMediaSource && MS === root.ManagedMediaSource) video.srcObject = ms; else video.src = URL.createObjectURL(ms);
    ms.addEventListener("sourceopen", function () { next(); });
    if (ms.addEventListener && root.ManagedMediaSource) { ms.addEventListener("startstreaming", function () { next(); }); }
    return { stop: stop, jump: jump };
  }

  var api = { supported: supported, play: play, _test: { Demuxer: Demuxer, Muxer: Muxer, chooseTracks: chooseTracks, init: init, fragment: fragment, hevcString: hevcString, ac3Info: ac3Info, eac3Info: eac3Info } };
  if (typeof module !== "undefined" && module.exports) module.exports = api; else root.MKV = api;
})(typeof window !== "undefined" ? window : globalThis);
