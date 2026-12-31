/* SAUDI.TV on Samsung TVs (owner, 27 Dec 2026). It runs inside the installed app (samsung/index.html). The app takes the
 * newest copy of this file from our site (/tv/samsung.js) each time it opens, and falls back to the copy packed in it, so
 * a change here reaches the TVs without installing the app again.
 * Old sets run a 2016 browser engine: ES5 only (no let / arrow / Promise / fetch), no CSS grid, no flex gap, no variables. */
(function () {
  "use strict";
  if (window.SAUDI_ON) return;
  window.SAUDI_ON = 1;
  var VER = "1.23", W = window, D = document, T = W.SAUDI_TEST || {};
  var SITE = T.site || "https://saudi1.1saifsaudi.workers.dev";
  var RAW = T.raw || "https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/main/";
  var DATA = T.data || "https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/xtream-data/";
  var EMO = T.emo || "https://cdn.jsdelivr.net/npm/@discordapp/twemoji@17.0.3/dist/svg/";
  var UA = "Lavf/60.3.100";   // the name the Android app gives itself (some providers answer only known players)

  // ------------------------------------------------------------------ small helpers
  // LS.me: who is watching ("" = the first one, whose things have the names they always had). What belongs to a person (favorites,
  // Continue watching, the last channels, reminders, sound and subtitles) is kept under his own name: "u<id>.favorites".
  // RS: the same store by the full names, for what looks after everybody's things (the exchange between devices, the backup)
  var OWN = /^(?:favorites$|favs_order$|vfav_|resume_|pos_|done_|hist_|last_|pgroup_|group_|vcat_|ep_|wide_|wnew_|vat_|reminders$|set_sub$|set_aud$)/, UID = /^u[0-9a-z]+\./;
  var RS = {
    get: function (k) { try { return localStorage.getItem(k); } catch (e) { return null; } },
    set: function (k, v) { try { localStorage.setItem(k, v); return true; } catch (e) { return false; } },
    del: function (k) { try { localStorage.removeItem(k); } catch (e) { } },
    obj: function (k, d) { try { return JSON.parse(localStorage.getItem(k)) || d; } catch (e) { return d; } },
    keys: function () { var a = [], i; try { for (i = 0; i < localStorage.length; i++) a.push(localStorage.key(i)); } catch (e) { } return a; }
  };
  var LS = {
    me: "", k: function (k) { return this.me && OWN.test(k) ? "u" + this.me + "." + k : k; },
    get: function (k) { return RS.get(this.k(k)); }, set: function (k, v) { return RS.set(this.k(k), v); }, obj: function (k, d) { return RS.obj(this.k(k), d); },
    del: function (k) { RS.del(LS.k(k)); }
  };
  function el(tag, cls, up, text) { var e = D.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; if (up) up.appendChild(e); return e; }
  function esc(s) { return String(s == null ? "" : s).replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;"); }
  function on(e, c, yes) { if (yes) e.classList.add(c); else e.classList.remove(c); }
  function req(method, url, body, ok, bad, ms, text) {
    var x = new XMLHttpRequest(), over = false, t;
    function end(err, v) { if (over) return; over = true; clearTimeout(t); if (err) { if (bad) bad(err); } else if (ok) ok(v); }
    try { x.open(method, url, true); } catch (e) { end("bad address"); return x; }
    if (body) x.setRequestHeader("Content-Type", "application/json");
    x.onload = function () {
      if (x.status && (x.status < 200 || x.status > 299)) { end("HTTP " + x.status); return; }
      var v = x.responseText;
      if (!text) { try { v = JSON.parse(v); } catch (e) { end("bad answer"); return; } }
      end(null, v);
    };
    x.onerror = function () { end("no connection"); };
    t = setTimeout(function () { end("too slow"); try { x.abort(); } catch (e) { } }, ms || 25000);
    try { x.send(body || null); } catch (e) { end("no connection"); }
    return x;
  }
  function get(u, ok, bad, ms) { return req("GET", u, null, ok, bad, ms); }
  function post(p, o) { req("POST", SITE + p, JSON.stringify(o), null, null, 15000); }
  // ---- the app in Arabic (owner, 30 Dec 2026), chosen in Settings > General. The app writes its texts in English; what comes onto the page
  // is looked up in one list of words (ios/ar.json, the same for Android) before it is drawn. The names of channels, films,
  // programmes and people stay as they are: their places are marked data-raw, and a word of the app in such a place is asked for with tr()
  var AR = {
    on: false, map: {}, pat: [], kept: {}, n: 0, miss: null,
    read: function (t) { var o, me = this; try { o = JSON.parse(t); } catch (e) { return false; } if (!o || !o.map || !o.pat) return false; me.map = o.map; me.pat = o.pat.map(function (p) { return [new RegExp(p[0]), p[1]]; }); me.kept = {}; return true; },
    /** the newest words from our site; the TV keeps them */
    fetch: function (cb) { var me = this, u = T.words ? [T.words] : [RAW + "ios/ar.json", SITE + "/tv/ar.json"]; (function go() { var a = u.shift(); if (!a) { cb(false); return; } req("GET", a + "?v=" + VER + "." + Math.floor(Date.now() / 3600000), null, function (t) { if (me.read(t)) { LS.set("ar_words", t); cb(true); } else go(); }, function () { go(); }, 15000, true); })(); },
    look: function (t) {
      var me = this, a = /^([\s\u00A0]*)([\s\S]*?)([\s\u00A0]*)$/.exec(t), s = a[2].replace(/\u00A0/g, " "), i, m, r, ch = 0; if (!s || !/[A-Za-z]/.test(s)) return t;
      if (Object.prototype.hasOwnProperty.call(me.map, s)) return a[1] + me.map[s] + a[3];
      for (i = 0; i < me.pat.length; i++) if ((m = me.pat[i][0].exec(s))) return a[1] + me.pat[i][1].replace(/\$(~?)(\d)/g, function (x, d, n) { var v = m[n] || ""; return d ? me.look(v) : v; }) + a[3];
      if (/\s\u00B7\s|\s{3,}/.test(s)) { r = s.split(/(\s+\u00B7\s+|\s{3,})/).map(function (p) { var q = me.look(p); if (q !== p) ch = 1; return q; }); if (ch) return a[1] + r.join("") + a[3]; }
      m = /^([\u2713\u2605\u2606\u25BA\u2715\uFF0B\u25BE\u23F0\u203A\u2039\u25CF\u2B50\u26BD\u21C5]|\uD83D\uDD0D|\uD83D\uDD12)(\s*)([\s\S]+)$/.exec(s); if (m && (r = me.look(m[3])) !== m[3]) return a[1] + m[1] + m[2] + r + a[3];
      if (me.miss) me.miss[s] = 1; return t;
    },
    /** what is written on the page from now on, and what is there already */
    watch: function () {
      // an Arabic line runs from the right, and it stands where the English one stood
      function text(n) { var v = n.nodeValue, p = n.parentNode, q; if (!v || !/[A-Za-z]/.test(v)) return; q = tr(v); if (q === v) return; n.nodeValue = q; if (!p || p._rt || !/[\u0600-\u06FF]/.test(q)) return; p._rt = 1; if (!/left|right|center/.test(W.getComputedStyle(p).textAlign)) p.style.textAlign = "left"; p.style.direction = "rtl"; }
      function raw(e) { return e.tagName === "BDI" || e.tagName === "INPUT" || e.hasAttribute("data-raw"); }
      function inside(e) { while (e && e !== root) { if (raw(e)) return true; e = e.parentNode; } return false; }
      function walk(e) { if (e.nodeType === 3) { text(e); return; } if (e.nodeType !== 1 || e.tagName === "svg" || raw(e)) return; for (var c = e.firstChild; c; c = c.nextSibling) walk(c); }
      new MutationObserver(function (l) { for (var i = 0; i < l.length; i++) { var x = l[i], j; if (x.type === "characterData") { if (x.target.parentNode && !inside(x.target.parentNode)) text(x.target); } else if (x.addedNodes.length && !inside(x.target)) for (j = 0; j < x.addedNodes.length; j++) walk(x.addedNodes[j]); } }).observe(root, { childList: true, characterData: true, subtree: true });
      walk(root); on(D.body, "ar", true); D.documentElement.lang = "ar";
    },
    start: function () {
      var me = this; if (LS.get("ui_lang") !== "ar") return; if (me.read(LS.get("ar_words") || "")) { me.on = true; me.watch(); setTimeout(function () { var w = LS.get("ar_words"); me.fetch(function (ok) { if (ok && w !== LS.get("ar_words")) me.kept = {}; }); }, 20000); }
      else me.fetch(function (ok) { if (ok && !me.on) { me.on = true; me.watch(); } });
    },
    /** the other language: the app opens again, without the welcome */
    flip: function () { function again() { LS.set("skipwel", "1"); setTimeout(function () { try { W.location.reload(); } catch (e) { } }, 120); } if (this.on || LS.get("ui_lang") === "ar") { LS.set("ui_lang", "en"); again(); return; } toast("Loading\u2026", 20000); this.fetch(function (ok) { if (!ok && !LS.get("ar_words")) { toast("Could not load: no connection"); return; } LS.set("ui_lang", "ar"); again(); }); }
  };
  /** a text of the app in the viewer's language */
  function tr(t) { if (!AR.on || !t) return t; var k = AR.kept[t]; if (k != null) return k; k = AR.look(String(t)); if (AR.n++ > 4000) { AR.kept = {}; AR.n = 0; } return AR.kept[t] = k; }
  /** an Arabic piece inside a line that runs from the left */
  function rtl(t) { return AR.on && /[\u0600-\u06FF]/.test(t) ? "\u202B" + t + "\u202C" : t; }
  function clamp(v, a, b) { return v < a ? a : v > b ? b : v; }
  function two(n) { return (n < 10 ? "0" : "") + n; }
  var H24 = false;   // Settings > General: the clock in 24 hours
  function hm(sec) { var d = new Date(sec * 1000), h = d.getHours(); return (H24 ? two(h) : h % 12 || 12) + ":" + two(d.getMinutes()); }
  function hma(sec) { return hm(sec) + (H24 ? "" : new Date(sec * 1000).getHours() < 12 ? " AM" : " PM"); }
  function clock(ms) { var s = Math.max(0, Math.floor(ms / 1000)), h = Math.floor(s / 3600), m = Math.floor(s % 3600 / 60); return (h ? h + ":" + two(m) : m) + ":" + two(s % 60); }
  function b64(s) { try { return decodeURIComponent(W.escape(atob(s))).replace(/^\s+|\s+$/g, ""); } catch (e) { return s || ""; } }
  // SHA-256, for the device's own mark (never the TV's id itself)
  function sha(s) {
    s = unescape(encodeURIComponent(s));
    var K = [], H = [], i, j, n = 0, p = 2, w = [], l = s.length * 8, m = [];
    function f(x) { return (x - Math.floor(x)) * 4294967296 | 0; }
    while (n < 64) { var prime = true; for (i = 2; i * i <= p; i++) if (p % i === 0) { prime = false; break; } if (prime) { if (n < 8) H[n] = f(Math.pow(p, 1 / 2)); K[n++] = f(Math.pow(p, 1 / 3)); } p++; }
    s += "\x80"; while (s.length % 64 - 56) s += "\x00";
    for (i = 0; i < s.length; i++) m[i >> 2] |= s.charCodeAt(i) << (3 - i % 4) * 8;
    m.push(Math.floor(l / 4294967296)); m.push(l | 0);
    for (j = 0; j < m.length; j += 16) {
      w = m.slice(j, j + 16); var h = H.slice(0);
      for (i = 0; i < 64; i++) {
        var a = w[i - 15], b = w[i - 2];
        if (i >= 16) w[i] = (w[i - 16] + ((a >>> 7 | a << 25) ^ (a >>> 18 | a << 14) ^ a >>> 3) + w[i - 7] + ((b >>> 17 | b << 15) ^ (b >>> 19 | b << 13) ^ b >>> 10)) | 0;
        var e = h[4], t1 = h[7] + ((e >>> 6 | e << 26) ^ (e >>> 11 | e << 21) ^ (e >>> 25 | e << 7)) + (e & h[5] ^ ~e & h[6]) + K[i] + (w[i] | 0);
        var c = h[0], t2 = ((c >>> 2 | c << 30) ^ (c >>> 13 | c << 19) ^ (c >>> 22 | c << 10)) + (c & h[1] ^ c & h[2] ^ h[1] & h[2]);
        h = [(t1 + t2) | 0].concat(h); h[4] = (h[4] + t1) | 0; h.length = 8;
      }
      for (i = 0; i < 8; i++) H[i] = (H[i] + h[i]) | 0;
    }
    var out = ""; for (i = 0; i < 8; i++) for (j = 3; j >= 0; j--) { var y = H[i] >> j * 8 & 255; out += (y < 16 ? "0" : "") + y.toString(16); }
    return out;
  }

  // ------------------------------------------------------------------ heavy work in small pieces
  // (owner, 28 Dec 2026: "it still hangs after the press"): a TV needs seconds for lists of thousands, and while it is busy it does not hear the
  // remote. Such work is done a few thousandths of a second at a time, and a press comes in between.
  // steps: a function, or [a list (or a function that gives it), what is done with each]. done = true: all at once, now
  var BUSY = 8, keyAt = Date.now();
  function rest() { return Date.now() - keyAt < 250 ? 50 : 0; }   // right after a press the screen is drawn first
  function pieces(steps, done) {
    var i = 0, j = 0, l = null;
    function run(ms) {
      var end = Date.now() + ms, s;
      while (i < steps.length) {
        s = steps[i];
        if (typeof s === "function") { s(); i++; }
        else { if (!l) { l = typeof s[0] === "function" ? s[0]() : s[0]; j = 0; } while (j < l.length) { s[1](l[j], j); j++; if (!(j & 15) && Date.now() > end) return false; } l = null; i++; }
        if (i < steps.length && Date.now() > end) return false;
      }
      return true;
    }
    if (done === true) { run(1e12); return; }
    (function go() { var ok; try { ok = run(BUSY); } catch (e) { done(e); return; } if (ok) done(); else setTimeout(go, rest()); })();
  }
  /** a long answer read in pieces: a list of objects is cut where one ends and the next begins; anything else is read whole */
  function parseBig(t, ok, bad) {
    function whole() { var v; try { v = JSON.parse(t); } catch (e) { bad("bad answer"); return; } ok(v); }
    function cut(from, to, cb) {
      var out = [], p = from;
      (function go() {
        var end = Date.now() + BUSY, q, v, i;
        do {
          if (p >= to) { cb(out); return; } q = p + 30000 >= to ? -1 : t.indexOf("},{", p + 30000); q = q < 0 || q >= to ? to : q + 1;
          try { v = JSON.parse("[" + t.slice(p, q) + "]"); } catch (e) { cb(null); return; } for (i = 0; i < v.length; i++) out.push(v[i]); p = q + 1;
        } while (Date.now() < end);
        setTimeout(go, rest());
      })();
    }
    if (t.length < 60000) { whole(); return; }
    var a, b, head;
    if (t.charAt(0) === "[") { cut(1, t.lastIndexOf("]"), function (l) { if (l) ok(l); else whole(); }); return; }
    a = t.indexOf('"streams":[{'); b = a < 0 ? -1 : t.indexOf("}]", a); if (b < 0) { whole(); return; } a += 11; b++;
    try { head = JSON.parse(t.slice(0, a) + t.slice(b)); } catch (e) { whole(); return; } cut(a, b, function (l) { if (!l) { whole(); return; } head.streams = l; ok(head); });
  }
  function getBig(u, ok, bad, ms) { return req("GET", u, null, function (t) { parseBig(t, ok, bad || function () { }); }, bad, ms, true); }
  // the longest times this TV did not hear the remote, for Settings > App (a photo of it tells what was slow)
  var Stall = { l: [], t: Date.now(), at: Date.now(), tag: "", text: function () { return Stall.l.length ? Stall.l.slice(0, 3).map(function (x) { return (x[0] / 1000).toFixed(1) + " s  " + x[2] + " (" + (x[1] / 1000).toFixed(0) + ")"; }).join("   \u00B7   ") : "None"; } };
  setInterval(function () { var n = Date.now(), g = n - Stall.t - 100; if (g > 250 && g < 60000 && !D.hidden) { Stall.l.push([g, n - g - Stall.at, Stall.tag || cur]); Stall.l.sort(function (a, b) { return b[0] - a[0]; }); Stall.l.length = Math.min(5, Stall.l.length); } Stall.t = n; }, 100);

  // ------------------------------------------------------------------ names: flags and symbols as pictures, odd letters plain
  // (a Samsung set may have no flags and no small capitals in its fonts: they would come out as empty boxes)
  var SC = "\u1D00\u0299\u1D04\u1D05\u1D07\uA730\u0262\u029C\u026A\u1D0A\u1D0B\u029F\u1D0D\u0274\u1D0F\u1D18\u01EB\u0280\uA731\u1D1B\u1D1C\u1D20\u1D21x\u028F\u1D22", AZ = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
  function raised(c) { return c >= 0x2B0 && c <= 0x2FF || c >= 0x1D2C && c <= 0x1DBF || c >= 0x2070 && c <= 0x209F || c === 0xB2 || c === 0xB3 || c === 0xB9 || c === 0x2C7D || c === 0x2E3; }
  function isEmo(c) { return c >= 0x1F000 && c <= 0x1FAFF || c >= 0x2600 && c <= 0x27BF || c === 0x2B50 || c === 0x2B55 || c === 0x25B6 || c === 0x25C0; }
  function points(s) { var o = [], i, a, b; for (i = 0; i < s.length; i++) { a = s.charCodeAt(i); if (a >= 0xD800 && a <= 0xDBFF && i + 1 < s.length) { b = s.charCodeAt(i + 1); if (b >= 0xDC00 && b <= 0xDFFF) { a = (a - 0xD800) * 1024 + b - 0xDC00 + 65536; i++; } } o.push(a); } return o; }
  function str(c) { return c > 65535 ? String.fromCharCode((c - 65536 >> 10) + 0xD800, (c - 65536 & 1023) + 0xDC00) : String.fromCharCode(c); }
  function tidy(n) {
    n = String(n == null ? "" : n);
    if (n.indexOf("\u00E2\u0093\u00A7") >= 0) n = n.replace(/\u00E2\u0093\u00A7/g, " \u24E7");   // Aroma's names: a mark written twice over
    return n.replace(/[\u200B-\u200F\u202A-\u202E\u2060-\u2069\u061C\uFEFF\uFE0F]/g, "").replace(/[\s:|]+$/, "").replace(/^\s+/, "");
  }
  var kept = {}, keptN = 0;
  /** a name as HTML */
  function nice(n) {
    if (kept[n] != null) return kept[n];
    var p = points(tidy(n)), out = "", q = "", i, c, k, s;
    function flush() { if (q) { out += '<i class="q">' + esc(q.normalize ? q.normalize("NFKC") : q).toUpperCase() + "</i>"; q = ""; } }
    function pic(code) { flush(); out += '<img class="em" src="' + EMO + code + '.svg" onerror="this.style.display=\'none\'">'; }
    for (i = 0; i < p.length; i++) {
      c = p[i];
      if (c >= 0x1F1E6 && c <= 0x1F1FF && p[i + 1] >= 0x1F1E6 && p[i + 1] <= 0x1F1FF) { pic(c.toString(16) + "-" + p[i + 1].toString(16)); i++; continue; }
      if (c === 0x1F3F4 && p[i + 1] >= 0xE0020 && p[i + 1] <= 0xE007F) { s = c.toString(16); while (p[i + 1] >= 0xE0020 && p[i + 1] <= 0xE007F) s += "-" + p[++i].toString(16); pic(s); continue; }
      if (isEmo(c)) { if (c === 0x2605 || c === 0x2606) { flush(); out += str(c); } else pic(c.toString(16)); continue; }
      if (raised(c)) { q += str(c); continue; }
      if (q && (c === 0x2F || c === 0x20) && raised(p[i + 1])) { q += str(c); continue; }
      flush();
      k = SC.indexOf(str(c)); if (c === 0x455) out += "S";
      else if (k >= 0 && c !== 0x78) out += AZ.charAt(k);
      else if (c === 0x78 && (SC.indexOf(str(p[i - 1] || 32)) >= 0 || SC.indexOf(str(p[i + 1] || 32)) >= 0)) out += "X";
      else out += esc(str(c));
    }
    flush();
    if (keptN > 6000) { kept = {}; keptN = 0; }
    kept[n] = out; keptN++;
    return out;
  }
  /** a name as plain text (for searching and for the owner's page) */
  function flat(n) {
    var p = points(tidy(n)), out = "", i, k;
    for (i = 0; i < p.length; i++) { if (p[i] >= 0x1F000 || isEmo(p[i]) || p[i] >= 0xE0000) continue; k = SC.indexOf(str(p[i])); out += p[i] === 0x455 ? "S" : k >= 0 && p[i] !== 0x78 ? AZ.charAt(k) : str(p[i]); }
    return (out.normalize ? out.normalize("NFKC") : out).replace(/\s+/g, " ").replace(/^[\s|]+|\s+$/g, "");
  }
  function way(n) { var a = (String(n).match(/[\u0600-\u06FF]/g) || []).length, l = (flat(n).match(/[A-Za-z\u00C0-\u024F]/g) || []).length; return a > l ? "rtl" : "ltr"; }
  // a channel without a logo of its own: a tile with its short name, in its own colour (as on Android)
  var COL = ["#2563EB", "#7C3AED", "#DB2777", "#DC2626", "#EA580C", "#0D9488", "#059669", "#4F46E5", "#9333EA", "#0284C7"];
  function hash(s) { var h = 0; for (var i = 0; i < s.length; i++) h = (h * 31 + s.charCodeAt(i)) | 0; return h; }
  function short(n) {
    var s = flat(n).replace(/^\s*([A-Z]{2,4}|[^:|]{1,6})\s*[:|]\s*/, "").replace(/\b(HD|FHD|UHD|SD|4K|8K|RAW|HEVC|H265|60FPS|50FPS)\b|[()\[\]#*]/g, " ").replace(/\s{2,}/g, " ").replace(/^\s+|\s+$/g, "");
    s = s || flat(n);
    return s.length <= 16 ? s : s.split(" ").slice(0, 3).join(" ").slice(0, 16);
  }
  function tint(t) {
    if (/\bbein\b/i.test(t)) return "#5B2A86"; if (/\btabii\b/i.test(t)) return "#16A34A"; if (/^s\s*sport\b/i.test(t)) return "#DC2626";
    return COL[(hash(t) % COL.length + COL.length) % COL.length];
  }

  // ------------------------------------------------------------------ look
  var CSS = [
    "html,body{margin:0;padding:0;width:1920px;height:1080px;overflow:hidden;background:transparent;color:#F2F4F8;font-family:'SamsungOne','Samsung Sans','SamsungOneArabic','TizenSans',Roboto,'Noto Sans','Noto Sans Arabic',Arial,sans-serif}",
    "*{box-sizing:border-box;outline:none}",
    "#av,#hv{position:absolute;left:0;top:0;width:1920px;height:1080px}#hv{background:#000}",
    ".scr{position:absolute;left:0;top:0;width:1920px;height:1080px;overflow:hidden;visibility:hidden}.scr.on{visibility:visible}",
    ".night{background:#0B1222;background:radial-gradient(circle at 95% 100%,rgba(139,92,246,.16),rgba(139,92,246,0) 60%),radial-gradient(circle at 8% 5%,rgba(16,185,129,.17),rgba(16,185,129,0) 58%),linear-gradient(135deg,#0B1222,#070A12)}",
    ".navy{background:#0D1A30}",
    ".em{height:.98em;width:auto;vertical-align:-.13em;margin:0 .1em}.q{font-style:normal;font-size:.62em;vertical-align:.42em;color:inherit;opacity:.72;margin:0 .12em;letter-spacing:.5px}",
    ".brand{font-weight:700;letter-spacing:4px}.brand b{color:#00D68F}",
    // setup
    "#s-setup .brand{position:absolute;left:0;top:150px;width:1920px;text-align:center;font-size:84px}",
    "#s-setup .say{position:absolute;left:0;top:360px;width:1920px;text-align:center;font-size:38px;color:#9AA3B5}",
    "#s-setup .code{position:absolute;left:510px;top:440px;width:900px;height:210px;line-height:210px;text-align:center;font-size:130px;font-weight:700;letter-spacing:12px;background:#16284A;border-radius:28px}",
    "#s-setup .st{position:absolute;left:210px;top:700px;width:1500px;text-align:center;font-size:36px;color:#F2C230}",
    "#s-setup .foot{position:absolute;left:0;top:960px;width:1920px;text-align:center;font-size:26px;color:#5E6880}",
    // a poster that opens into its page, and grey places while something loads
    ".sk{position:absolute;display:block;border-radius:10px;background:rgba(255,255,255,.08)}.skb{visibility:hidden}.skb.on{visibility:inherit;animation:skP .9s ease-in-out infinite alternate}@keyframes skP{from{opacity:1}to{opacity:.5}}.lite .skb.on{animation:none}#gsk{position:absolute;left:548px;top:112px;width:1372px;height:968px;overflow:hidden}#csk{position:absolute;left:36px;top:124px;width:480px;height:920px;overflow:hidden}#iplot .sk{position:relative;height:24px;margin:9px 0 18px}",
    "#fly{position:absolute;left:0;top:0;border-radius:16px;object-fit:cover;visibility:hidden;transform-origin:0 0;box-shadow:0 12px 34px rgba(0,0,0,.5)}#fly.go{transition:transform .32s cubic-bezier(.22,.75,.2,1)}#fly.go.back{transition-duration:.24s}#fly.fade{transition:opacity .28s linear}#s-info.in #itext,#s-info.in #ibtn,#s-info.in #irows{animation:itI .3s ease-out both}@keyframes itI{from{opacity:0;transform:translateY(16px)}to{opacity:1;transform:none}}",
    // who is watching
    ".face{display:block;border-radius:50%;margin:0 auto;font-style:normal;font-weight:700;color:#0B1222;text-align:center;overflow:hidden}.face svg{fill:#0B1222;display:block;margin:0 auto}#whh{position:absolute;left:0;top:236px;width:1920px;text-align:center;font-size:62px;font-weight:700;line-height:80px}#whb{position:absolute;left:0;top:420px;width:1920px;text-align:center;white-space:nowrap}.wp{display:inline-block;width:264px;vertical-align:top}.wp b{display:block;margin-top:30px;font-size:34px;line-height:44px;color:#AEB8CA;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;padding:0 12px}.wp .face{transition:transform .16s ease-out}.wp.sel .face{transform:scale(1.07);box-shadow:0 0 0 7px #F4F6FB}.wp.sel b{color:#fff}.wp.add .face{background:rgba(255,255,255,.1);color:#fff}#whk{position:absolute;left:0;top:812px;width:1920px;text-align:center;font-size:26px;color:#5E6880}",
    "#hme{position:absolute;left:452px;top:58px;width:64px;height:64px;border-radius:50%;visibility:hidden}#hme.on{visibility:inherit}#hme.sel{box-shadow:0 0 0 5px #F4F6FB}",
    ".ar{line-height:1.2}.ar #menu .nm:not([data-raw]){text-align:left;direction:rtl}.ar .btn{direction:rtl}.ar #menu:not(.flo) h2{line-height:64px;top:46px}",
    // home
    "#s-home .brand{position:absolute;left:128px;top:56px;font-size:58px}#hello{position:absolute;left:128px;top:136px;font-size:30px;color:#8B95A9}",
    "#hclock{position:absolute;right:128px;top:44px;font-size:76px;font-weight:300}#hdate{position:absolute;right:128px;top:138px;font-size:28px;color:#8B95A9}",
    ".tile{position:absolute;background:#16284A;border:2px solid rgba(255,255,255,.12);border-radius:36px;text-align:center;overflow:hidden}",
    ".tile svg{fill:#fff;display:block;margin:0 auto}.tile .t{font-weight:700}.tile.sel{background:#F4F6FB;color:#0D1A30;border-color:#F4F6FB}.tile.sel svg{fill:#0D1A30}",
    ".tile .sub{color:rgba(255,255,255,.7);font-size:24px;height:32px;line-height:32px;padding:0 20px;overflow:hidden;white-space:nowrap;text-overflow:ellipsis}.tile.sel .sub{color:#46546E}.tile .sub:empty{display:none}",
    ".tile .in2{display:flex;align-items:center;justify-content:center;height:124px}.tile .in2 svg{margin:0 22px 0 0}.tile .in2 .c2{text-align:left;max-width:268px}.tile .in2 .t{font-size:34px;line-height:44px;white-space:nowrap}.tile .in2 .sub{padding:0;font-size:22px;height:30px;line-height:30px}.tile .in2 .sub b{color:#34D399}.tile.sel .in2 .sub b{color:#0B9A66}",
    "#hfoot,#htip{position:absolute;left:128px;bottom:34px;font-size:24px;color:#5E6880}#htip{left:auto;right:128px}",
    // lists
    ".row{position:absolute;left:0;width:100%;height:100px;background:#16284A;border-radius:8px;overflow:hidden}",
    ".row.act{background:#21406E;box-shadow:inset 0 0 0 4px #F2C230}.row.sel{background:#F2C230;color:#0D1A30;box-shadow:none}",
    "#lbox .row.up{background:#10B981;color:#0B0E14}#lbox .row.up .pg{color:#063D2B}",
    ".row .nm{position:absolute;left:168px;right:128px;top:14px;height:44px;line-height:44px;font-size:32px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}",
    ".row .pg{position:absolute;left:168px;right:128px;top:58px;height:32px;line-height:32px;font-size:23px;color:#9FB0CC;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.row.sel .pg{color:#4C4630}",
    ".row .no{position:absolute;right:20px;top:30px;height:40px;line-height:40px;min-width:84px;padding:0 12px;border-radius:20px;background:#2D7FF9;color:#fff;text-align:center;font-size:24px;font-weight:700}",
    ".row .st{position:absolute;right:20px;top:6px;font-size:22px;color:#F2C230}.row.sel .st{color:#0D1A30}",
    ".row.g .nm{left:24px;right:24px;top:16px}.row.g .pg{left:24px;right:24px;top:62px}.row.one .nm{top:28px}",
    ".lg{position:absolute;left:20px;top:15px;width:124px;height:70px;text-align:center}.lg img{max-width:124px;max-height:70px;position:absolute;left:0;right:0;top:0;bottom:0;margin:auto}",
    ".lg span{position:absolute;left:0;top:0;width:124px;height:70px;border-radius:14px;display:flex;align-items:center;justify-content:center;font-size:23px;line-height:26px;font-weight:700;color:#fff;overflow:hidden;padding:0 6px}",
    // live
    ".bgc{position:absolute;background:#0D1A30}",
    "#left{position:absolute;left:36px;top:36px;width:780px;height:1008px}#lhead{position:absolute;left:24px;right:24px;top:0;height:88px;line-height:92px;font-size:38px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}",
    "#lcount{position:absolute;right:24px;top:0;line-height:92px;font-size:32px;color:#8B95A9}#lbox{position:absolute;left:0;top:88px;width:780px;height:920px;overflow:hidden}",
    "#left.groups{background:#0B0E14}#left.groups #lhead{color:#9AA3B5;font-weight:400;font-size:32px}",
    "#rhint{position:absolute;left:852px;top:62px;font-size:27px;color:#9AA3B5}#rclock{position:absolute;right:36px;top:56px;font-size:38px;font-weight:700}",
    "#rname{position:absolute;left:852px;top:732px;width:1032px;height:56px;line-height:56px;font-size:42px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}",
    "#rprog{position:absolute;left:852px;top:804px;width:1032px;height:240px;overflow:hidden}",
    ".pnow{position:absolute;left:0;top:0;width:1032px;height:126px;border-radius:8px;background:#F2C230;color:#0D1A30}.pnext{position:absolute;left:0;top:136px;width:1032px;height:68px;background:#21406E}",
    ".tag{display:inline-block;height:32px;line-height:32px;padding:0 12px;border-radius:6px;font-size:22px;font-weight:700;margin-right:16px;vertical-align:middle}.pnow .tag{background:#0D1A30;color:#F2C230}.pnext .tag{background:#F2C230;color:#0D1A30}",
    ".pl{position:absolute;left:20px;right:20px;top:14px;height:44px;line-height:44px;font-size:29px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.pl .tm{font-size:26px;margin-right:20px}.pl span{unicode-bidi:isolate}.pnext .tm{color:#9FB0CC}",
    ".ds{position:absolute;left:20px;right:20px;top:60px;height:34px;line-height:34px;font-size:23px;color:#4C4630;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.bar{position:absolute;left:20px;right:20px;top:106px;height:6px;border-radius:3px;background:rgba(255,255,255,.45)}.bar i{position:absolute;left:0;top:0;height:6px;border-radius:3px;background:#E5484D}",
    ".pls{position:absolute;left:20px;top:208px;height:32px;line-height:32px;font-size:24px;color:#9FB0CC;white-space:nowrap;overflow:hidden;width:1000px}.pls>span{display:inline-block;margin-right:44px;unicode-bidi:isolate}.pls b{color:#C9D2E3;font-weight:400}.pls span span{unicode-bidi:isolate}",
    "#pmsg,#fmsg{position:absolute;text-align:center;font-size:32px;color:#fff}#pmsg{left:852px;top:370px;width:1032px;padding:0 60px}#fmsg{left:360px;top:480px;width:1200px;font-size:40px}#pmsg span,#fmsg span{background:rgba(0,0,0,.72);border-radius:14px;padding:16px 28px;display:inline-block}#fmsg .why{padding:28px 48px 26px;border-radius:22px;background:rgba(12,16,24,.88)}.why b,.why i,.why u{display:block;font-style:normal;text-decoration:none}.why b{font-weight:700;line-height:1.3}.why i{margin-top:12px;font-size:28px;color:#C3C8D0}.why u{margin-top:14px;font-size:19px;color:#7C8595}#pmsg .why b{font-size:30px}#pmsg .why i{font-size:23px;margin-top:8px}#pmsg .why u{font-size:17px;margin-top:8px}",
    "#s-live.full .side{visibility:hidden}#s-live.full #left{visibility:hidden}#s-live.full.list #left{visibility:visible;background:rgba(8,14,26,.93);left:0;top:0;width:852px;height:1080px}#s-live.full.list #lbox{left:36px;top:124px}#s-live.full.list #lhead{left:60px;top:36px}#s-live.full.list #lcount{right:60px;top:36px}",
    // the band over the picture
    "#osd{position:absolute;left:0;bottom:0;width:1920px;height:330px;visibility:hidden;background:linear-gradient(rgba(4,8,16,0),rgba(4,8,16,.94) 55%)}#osd.on{visibility:visible}",
    "#osd .lg{left:96px;top:128px;width:160px;height:90px}#osd .lg img{max-width:160px;max-height:90px}#osd .lg span{width:160px;height:90px;font-size:28px;line-height:32px}",
    "#osd .n1{position:absolute;left:290px;right:360px;top:112px;height:56px;line-height:56px;font-size:46px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}#osd .n2{position:absolute;left:290px;right:360px;top:174px;height:40px;line-height:40px;font-size:30px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}",
    "#osd .n3{position:absolute;left:290px;right:360px;top:246px;height:36px;line-height:36px;font-size:25px;color:#9FB0CC;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}#osd .bar{left:290px;right:360px;top:226px}#osd .ck{position:absolute;right:96px;top:112px;font-size:44px;font-weight:700}#osd .qk{position:absolute;right:96px;top:178px;font-size:26px;color:#9FB0CC}",
    "#osd.vod .lg{display:none}#osd.vod .n1,#osd.vod .n2,#osd.vod .n3{left:96px}#osd.vod .bar{left:96px;right:96px;height:10px}#osd.vod .bar i{height:10px;background:#00D68F}#osd.vod .n3{right:96px}",
    "#num{position:absolute;right:96px;top:80px;font-size:96px;font-weight:700;background:rgba(0,0,0,.6);padding:6px 36px;border-radius:20px;visibility:hidden}",
    // movies and series
    "#cbox{position:absolute;left:36px;top:124px;width:480px;height:920px;overflow:hidden}#s-vod .row{height:76px}#s-vod .row .nm{left:22px;right:16px;top:16px;font-size:28px}#s-vod .row .pg,#s-vod .row .no{display:none}",
    "#vhead{position:absolute;left:60px;top:36px;line-height:88px;font-size:38px;font-weight:700}#vhint{position:absolute;left:60px;bottom:0;line-height:34px;font-size:22px;color:#8B95A9}#vtools{position:absolute;right:250px;top:36px;height:88px;display:flex;align-items:center}#vcount{font-size:27px;color:#8B95A9;margin-right:26px}#vsort{height:56px;line-height:54px;font-size:25px;padding:0 26px}#vname{position:absolute;left:560px;top:36px;width:620px;text-align:left;line-height:88px;font-size:34px;color:#9AA3B5;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}#vclock{position:absolute;right:36px;top:36px;line-height:88px;font-size:38px;font-weight:700}",
    "#gbox{position:absolute;left:548px;top:112px;width:1372px;height:968px;overflow:hidden}",
    ".po{position:absolute;width:204px;height:376px}.po .pi{position:absolute;left:0;top:0;width:204px;height:306px;border-radius:12px;background:#16284A;overflow:hidden}.po .pi img{width:204px;height:306px;object-fit:cover;position:absolute;left:0;top:0}.po .pt{position:absolute;left:0;top:314px;width:204px;font-size:23px;line-height:28px;height:56px;overflow:hidden;color:#C9D2E3;text-align:center}",
    ".po .pn{position:absolute;left:8px;right:8px;top:60px;font-size:26px;line-height:32px;text-align:center;font-weight:700;color:#7F90AE;max-height:192px;overflow:hidden}.po.sel .pi{box-shadow:0 0 0 6px #F2C230}.po.sel .pt{color:#F2C230;font-weight:700}.po .fv{position:absolute;left:10px;top:10px;width:42px;height:42px;line-height:40px;border-radius:21px;background:rgba(8,14,26,.82);color:#F2C230;text-align:center;font-size:27px}.po .ln{position:absolute;left:0;top:314px;width:204px;height:26px;line-height:26px;font-size:21px;color:#9FB0CC;text-align:center;white-space:nowrap;overflow:hidden}.po .rb{position:absolute;left:0;bottom:0;height:8px;background:#FFB020}.po .wd{position:absolute;right:10px;top:10px;width:40px;height:40px;line-height:40px;border-radius:20px;background:#00D68F;color:#0B0E14;text-align:center;font-weight:700;font-size:26px}",
    ".wc{position:absolute;width:424px;height:326px}.wc .wi{position:absolute;left:0;top:0;width:424px;height:238px;border-radius:14px;background:#16284A;overflow:hidden}.wc .wi img{width:424px;height:238px;object-fit:cover}.wc .es{position:absolute;left:0;right:0;bottom:0;height:120px;background:linear-gradient(rgba(0,0,0,0),rgba(0,0,0,.82))}.wc .et{position:absolute;left:14px;bottom:18px;height:38px;line-height:38px;padding:0 13px;border-radius:9px;background:rgba(0,0,0,.84);font-size:22px;font-weight:700;color:#FFC83D;white-space:nowrap}.wc .et.nx{color:#4ADE80}.wc .et.no{color:#D5DBE7}.wc .el{position:absolute;left:0;bottom:0;height:8px;width:0;background:#34D399}.wc .eb{position:absolute;left:12px;top:12px;height:34px;line-height:34px;padding:0 13px;border-radius:9px;background:#E9B949;color:#1A1200;font-size:19px;font-weight:700}.wc .eb.nx{background:#20C35A;color:#04180B}.wc .wt{position:absolute;left:4px;right:4px;top:248px;height:38px;line-height:38px;font-size:28px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;text-align:left}.wc .ws{position:absolute;left:4px;right:4px;top:286px;height:32px;line-height:32px;font-size:23px;color:#9FB0CC;white-space:nowrap}.wc.sel .wi{box-shadow:0 0 0 6px #F2C230}.wc.sel .wt{color:#F2C230}",
    "#sphead{position:absolute;left:60px;top:34px;font-size:46px;font-weight:700;line-height:64px}#spinfo{position:absolute;left:64px;top:100px;font-size:25px;color:#9AA3B5}#spbox{position:absolute;left:48px;top:152px;width:1824px;height:896px;overflow:hidden}#spbox .row{height:102px;border-radius:16px;background:#14233F}#spbox .row.sel{background:#F2C230}#spbox .tm{position:absolute;left:28px;top:14px;height:46px;line-height:46px;font-size:36px;font-weight:700}#spbox .tm svg{fill:currentColor;margin-top:12px}#spbox .dy{position:absolute;left:30px;top:58px;font-size:23px;color:#9FB0CC}#spbox .row .nm{left:260px;right:170px;top:12px;height:46px;line-height:46px;font-size:33px;text-align:left}#spbox .row .pg{left:260px;right:170px;top:58px;font-size:24px}#spbox .none .nm{color:#9AA6BC}#spbox .sel .dy{color:#4C4630}#spbox .sel.none .nm{color:#0D1A30}#spbox .mk{position:absolute;right:32px;top:28px;height:46px;line-height:46px;font-size:27px;font-weight:700}#spbox .mk.live{padding:0 18px;border-radius:10px;background:#E5484D;color:#fff}#spbox .row.board{background:#1B2F55}#spbox .row.board.sel{background:#F2C230}",
    "#vmsg{position:absolute;left:560px;top:470px;width:1324px;text-align:center;font-size:32px;color:#9AA3B5}",
    // one title
    "#s-info{background:#0A101D}#ipic{position:absolute;right:0;top:0;width:1420px;height:800px;overflow:hidden}#iart{width:1420px;height:800px;object-fit:cover;opacity:0}#iart.on{opacity:1;transition:opacity .25s linear}#ipic .a{position:absolute;left:0;top:0;width:1420px;height:800px;background:linear-gradient(90deg,#0A101D 0,rgba(10,16,29,.86) 28%,rgba(10,16,29,.45) 62%,rgba(10,16,29,.35))}#ipic .b{position:absolute;left:0;bottom:0;width:1420px;height:500px;background:linear-gradient(rgba(10,16,29,0),#0A101D)}",
    "#itext{position:absolute;left:88px;top:56px;width:1160px}#ititle{font-size:54px;line-height:64px;max-height:128px;overflow:hidden;font-weight:700;text-shadow:0 0 12px rgba(0,0,0,.7);unicode-bidi:plaintext;text-align:left}#imeta{margin-top:16px;height:42px;line-height:42px;font-size:29px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}#irate{display:inline-block;height:36px;line-height:36px;padding:0 12px;border-radius:7px;background:#F2C230;color:#0B0E14;font-size:25px;font-weight:700;margin-right:18px}#icast{margin-top:10px;font-size:26px;line-height:36px;height:36px;color:#E3E8F1;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}#icast:empty{display:none}#icast b{color:#AEB8CA;font-weight:400}#iplot{margin-top:14px;font-size:29px;line-height:42px;max-height:462px;overflow:hidden;text-shadow:0 0 8px rgba(0,0,0,.8);unicode-bidi:plaintext;text-align:start}#s-info.ser #iplot{max-height:126px}",
    ".btn{position:absolute;height:84px;line-height:80px;padding:0 38px;border-radius:16px;background:#16284A;border:2px solid rgba(255,255,255,.12);font-size:30px;font-weight:700;white-space:nowrap}.btn.sel{background:#F4F6FB;color:#0D1A30}.btn.act{box-shadow:inset 0 0 0 4px #F2C230}",
    "#ibtn{position:absolute;left:88px;top:826px;width:1760px}#s-info.ser #ibtn{top:458px}#irows{position:absolute;left:0;top:560px;width:1920px;height:520px;overflow:hidden;display:none}#s-info.ser #irows{display:block}#itrack{position:absolute;left:0;top:0;width:1920px}.srow{position:absolute;left:0;width:1920px;height:388px}.sh{position:absolute;left:88px;top:0;height:50px;line-height:50px;font-size:31px;font-weight:700}.sn{position:absolute;right:88px;top:0;height:50px;line-height:50px;font-size:27px;color:#B4BCCB}",
    // an episode: its picture, where it is on it, and its name
    ".ec{position:absolute;top:0;width:416px;height:300px}.srow .ec{top:62px}.ec .ep{position:absolute;left:0;top:0;width:416px;height:234px;border-radius:14px;background:#1B2130;overflow:hidden}.ec .ep img{width:416px;height:234px;object-fit:cover}.ec.seen .ep img{opacity:.6}.ec .es{position:absolute;left:0;right:0;bottom:0;height:110px;background:linear-gradient(rgba(0,0,0,0),rgba(0,0,0,.82))}.ec .et{position:absolute;left:14px;bottom:20px;height:38px;line-height:38px;padding:0 13px;border-radius:9px;background:rgba(0,0,0,.84);font-size:22px;font-weight:700;white-space:nowrap}.ec .et.go{color:#FFC83D}.ec .et.dn{color:#4ADE80}.ec .el{position:absolute;left:0;bottom:0;height:9px;width:0;background:#FFC83D}.ec .el.dn{background:#22C55E}.ec .en{position:absolute;left:6px;right:6px;top:244px;height:36px;line-height:36px;font-size:25px;font-weight:700;color:#C9D2E3;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.ec.sel .ep{box-shadow:0 0 0 6px #F4F6FB}.ec.sel .en{color:#fff}.ec .eb{position:absolute;left:14px;top:14px;height:32px;line-height:32px;padding:0 13px;border-radius:9px;background:#E9B949;color:#1A1200;font-size:20px;font-weight:700}.ec .eb.now{background:#fff;color:#000}",
    // the TV Guide, the search, the PIN, a reminder
    "#gdname{position:absolute;left:28px;top:22px;max-width:430px;height:68px;line-height:66px;padding:0 24px;border-radius:14px;background:#16284A;border:2px solid rgba(255,255,255,.12);font-size:31px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}#gdname.sel{background:#F2C230;color:#0D1A30}#gdinfo{position:absolute;left:492px;top:18px;width:1392px;height:84px;line-height:40px;font-size:27px;color:#C9D2E3;overflow:hidden;white-space:nowrap}#gdinfo b{color:#fff}#gdinfo div{font-size:23px;line-height:36px;color:#9FB0CC;overflow:hidden;text-overflow:ellipsis;text-align:left}",
    "#gdruler{position:absolute;left:460px;top:112px;width:1424px;height:44px}#gdruler span{position:absolute;top:0;line-height:44px;font-size:24px;color:#9FB0CC;white-space:nowrap}#gdruler .d{left:-420px;color:#F2F4F8;font-weight:700;font-size:26px}#gdrows{position:absolute;left:0;top:160px;width:1920px;height:832px}#gdnow{position:absolute;top:156px;width:3px;height:836px;background:#E5484D}#gdhint{position:absolute;left:0;bottom:24px;width:1920px;text-align:center;font-size:24px;color:#7F90AE}",
    ".gr{position:absolute;left:0;width:1920px;height:98px}.gh{position:absolute;left:28px;top:0;width:424px;height:96px;background:#16284A;border-radius:10px;overflow:hidden}.gh .lg{left:12px;top:14px;width:112px;height:68px}.gh .lg img{max-width:112px;max-height:68px}.gh .lg span{width:112px;height:68px;font-size:20px}.gh .nm{position:absolute;left:138px;right:12px;top:14px;height:38px;line-height:38px;font-size:26px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.gh .pg{position:absolute;left:138px;top:54px;font-size:22px;color:#9FB0CC}.gr.lit .gh{background:#21406E}.gc{position:absolute;left:460px;top:0;width:1424px;height:96px;overflow:hidden}.gp{position:absolute;top:0;height:96px;border-radius:8px;background:#14233F;overflow:hidden}.gp span{position:absolute;left:14px;right:10px;top:0;height:96px;line-height:96px;font-size:25px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;unicode-bidi:plaintext}.gp.now{background:#21406E}.gp.sel{background:#F2C230;color:#0D1A30;font-weight:700}",
    "#fdq{position:absolute;left:60px;top:44px;width:1800px;height:92px;line-height:88px;padding:0 34px;border-radius:18px;background:#16284A;border:2px solid rgba(255,255,255,.14);font-size:36px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}#fdq.none{color:#8B95A9;font-weight:400}#fdq.sel{background:#F4F6FB;color:#0D1A30}#fdinfo{position:absolute;left:66px;top:150px;font-size:25px;color:#9AA3B5}#fdbox{position:absolute;left:0;top:204px;width:1920px;height:876px;overflow:hidden}#fdrows{position:absolute;left:0;top:0;width:1920px}.fr{position:absolute;left:0;width:1920px}.ft2{position:absolute;left:66px;top:8px;font-size:30px;font-weight:700;color:#34D399}.fs{position:absolute;left:66px;top:62px;width:1854px}",
    ".fc{position:absolute;top:0;width:480px;height:104px;border-radius:12px;background:#16284A;overflow:hidden}.fc .lg{left:14px;top:16px}.fc .nm{position:absolute;left:156px;right:16px;top:16px;height:40px;line-height:40px;font-size:27px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.fc .pg{position:absolute;left:156px;right:16px;top:56px;height:32px;line-height:32px;font-size:21px;color:#9FB0CC;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.fc.sel{background:#F2C230;color:#0D1A30}.fc.sel .pg{color:#4C4630}",
    "#pin,#rem{position:absolute;left:0;top:0;width:1920px;height:1080px;background:rgba(4,8,16,.72);visibility:hidden}#pin .bx,#rem .bx{position:absolute;left:460px;top:330px;width:1000px;padding:46px 40px 40px;border-radius:36px;background:#101826;border:2px solid rgba(255,255,255,.14);text-align:center}#pin p,#rem p{margin:0;font-size:36px;font-weight:700}#pin .dt{margin:34px 0 30px}#pin .dt i{display:inline-block;width:30px;height:30px;margin:0 16px;border-radius:15px;border:3px solid #9AA3B5}#pin .dt i.on{background:#34D399;border-color:#34D399}#pin .bad .dt i{border-color:#E5484D}#pin .kp span{display:inline-block;width:72px;height:72px;line-height:70px;margin:0 5px;border-radius:16px;background:#1B2A46;font-size:34px;font-weight:700}#pin .kp span.sel{background:#F2C230;color:#0D1A30}#pin small{display:block;margin-top:26px;font-size:24px;color:#8B95A9}#pin .bad small{color:#FF8080}",
    "#rem p{font-size:27px;color:#34D399}#rem b{display:block;margin:16px 0 4px;font-size:42px;line-height:54px;max-height:108px;overflow:hidden}#rem i{font-style:normal;font-size:29px;color:#C9D2E3}#rem .ct{display:block;margin:20px 0 26px;font-size:28px;color:#9AA3B5}#rem .pill{margin:0 14px}",
    ".tile .hb{position:absolute;left:78px;right:78px;bottom:32px;height:6px;border-radius:3px;background:rgba(255,255,255,.22)}.tile .hb i{position:absolute;left:0;top:0;height:6px;border-radius:3px;background:#34D399}.tile.sel .hb{background:rgba(13,26,48,.2)}",
    // side panel, question, short notes
    "#menu{position:absolute;right:0;top:0;width:640px;height:1080px;background:rgba(10,15,26,.97);visibility:hidden}#menu.on{visibility:visible}#menu h2{position:absolute;left:48px;right:48px;top:56px;margin:0;font-size:40px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}#menu .in{position:absolute;left:32px;top:150px;width:576px;height:880px;overflow:hidden}#menu .row{height:84px;background:transparent}#menu .row.act{box-shadow:none}#menu .row.sel{background:#F2F4F8}#menu .row .nm{left:28px;right:80px;top:20px;font-size:30px;font-weight:400}#menu .row .pg{display:none}#menu .row .no{display:none}#menu .row.act .nm:after{content:'  \\2713';color:#00D68F}",
    "#ask{position:absolute;left:0;top:0;width:1920px;height:1080px;background:rgba(4,8,16,.86);visibility:hidden}#ask.on{visibility:visible}#ask p{position:absolute;left:360px;top:180px;width:1200px;margin:0;font-size:40px;font-weight:700}#ask input{position:absolute;left:360px;top:250px;width:1200px;height:96px;border:0;border-radius:16px;background:#F2F4F8;color:#0B0E14;font-size:42px;padding:0 32px}",
    "#askqr{position:absolute;left:1500px;top:84px;width:330px;text-align:center;visibility:hidden}#ask.on.qr #askqr{visibility:visible}#askqr canvas{display:block;width:245px;height:245px;margin:0 auto;border-radius:18px}#askqr b,#askqr i{display:block;font-style:normal;font-size:25px;line-height:32px;margin-top:14px;font-weight:600}#askqr i{margin-top:2px;font-size:22px;color:#AEB8CA;font-weight:400}#ask.qr p{left:150px}#ask.qr input{left:150px}",
    // settings: the sections on the left, the section's rows on the right (as on Android)
    "#zhead{position:absolute;left:84px;top:70px;font-size:54px;font-weight:700}#zsub{position:absolute;left:84px;top:142px;font-size:25px;color:#8B95A9}#nbox{position:absolute;left:60px;top:214px;width:480px;height:780px;overflow:hidden}",
    "#nbox .row{height:84px;background:transparent;border-radius:24px}#nbox .row .nm{left:30px;right:20px;top:20px;font-weight:400;font-size:32px}#nbox .row .pg,#nbox .row .no{display:none}#nbox .row.act{background:rgba(16,185,129,.15);box-shadow:none;color:#34D399}#nbox .row.sel{background:#F4F6FB;color:#0D1A30}",
    "#ztitle{position:absolute;left:620px;top:86px;font-size:42px;font-weight:700}#zbox{position:absolute;left:600px;top:166px;width:1240px;height:880px;overflow:hidden}#zbox .row{height:104px;border-radius:16px}#zbox .row .nm{left:32px;right:170px;top:14px}#zbox .row .pg{left:32px;right:170px;top:58px;font-size:25px}#zbox .row .no{display:none}#zbox .row.sel{background:#F4F6FB;color:#0D1A30}#zbox .row.sel .pg{color:#46546E}",
    ".sw{position:absolute;right:32px;top:30px;width:84px;height:44px;border-radius:22px;background:#4A5468}.sw i{position:absolute;left:5px;top:5px;width:34px;height:34px;border-radius:17px;background:#fff}.sw.on{background:#10B981}.sw.on i{left:45px}",
    "#warm,#dim{position:absolute;left:0;top:0;width:1920px;height:1080px;pointer-events:none;visibility:hidden}#warm{background:#FF8A1E}#dim{background:#000}#pclock{position:absolute;right:56px;bottom:34px;font-size:40px;font-weight:700;text-shadow:0 0 8px #000,0 2px 4px #000;visibility:hidden}",
    "#s-live.full.list~#pclock.lf{visibility:hidden!important}",
    // a radio station's picture, and the match screens drawn here in this TV's own clock
    "#still{position:absolute;visibility:hidden;background:#0B1222;background:radial-gradient(circle at 50% 42%,#1B2C52,#0B1222 70%)}#still img{position:absolute;left:0;right:0;top:0;bottom:0;margin:auto;max-width:56%;max-height:46%}#still b{position:absolute;left:0;right:0;bottom:12%;text-align:center;font-size:34px;font-weight:400;color:#C9D2E3}",
    "#board{position:absolute;left:0;top:0;width:1280px;height:720px;overflow:hidden;visibility:hidden;transform-origin:0 0;-webkit-transform-origin:0 0;background:#253ED6}#board svg{position:absolute;left:0;top:0}#board .chip{position:absolute;left:48px;top:40px;height:40px;line-height:40px;padding:0 17px;background:#7EE87A;color:#08180C;font-size:22px;font-weight:700;white-space:nowrap}#board .zone{position:absolute;right:48px;top:40px;height:40px;line-height:40px;padding:0 14px;background:rgba(9,12,18,.72);font-size:20px}",
    ".mr{position:absolute;left:48px;width:1184px;height:68px;background:#090C12}.mr .tm{position:absolute;left:20px;top:0;line-height:68px;font-size:26px;font-weight:700;color:#7EE87A}.mr .mk{position:absolute;left:112px;top:20px;height:28px;line-height:28px;padding:0 10px;border-radius:9px;font-size:16px;color:#fff;background:#6C7C94}.mr .bx{position:absolute;left:112px;right:360px;top:0;height:68px}.mr.m .bx{left:186px}.mr .b1{position:absolute;left:0;right:0;top:4px;height:34px;line-height:34px;font-size:25px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.mr .b2{position:absolute;left:0;right:0;top:37px;height:28px;line-height:28px;font-size:21px;color:#D6E2F2;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.mr.one .b1{top:17px}",
    ".mr .wh{position:absolute;right:20px;width:320px;top:0;line-height:68px;font-size:20px;color:#96ACCA;text-align:right;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.mr.live{background:#4A1218}.mr.live .tm{color:#FF6961}.mr.live .mk{background:#E03131}.mr.over{background:#18212F}.mr.over .tm,.mr.over .wh,.mr.over .b2{color:#8EA1BC}#board .none{position:absolute;left:0;top:320px;width:1280px;text-align:center;font-size:30px;font-weight:700}#board .pgs{position:absolute;left:0;top:690px;height:5px;background:#7EE87A}",
    // the film's bar, its cards, its episodes, subtitles
    "#fblk{position:absolute;left:0;top:0;width:1920px;height:1080px;background:#000;visibility:hidden}#fb{position:absolute;left:0;top:0;width:1920px;height:1080px;visibility:hidden}#fb.on{visibility:visible}.fd{position:absolute;left:0;bottom:0;width:1920px;height:430px;background:linear-gradient(rgba(4,7,14,0),rgba(4,7,14,.62) 46%,rgba(4,7,14,.92))}#fname{position:absolute;left:96px;bottom:158px;width:1330px;height:58px;line-height:58px;font-size:46px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}#fpos{position:absolute;left:96px;bottom:116px;height:42px;line-height:42px;font-size:30px;color:#DCE2EE;white-space:nowrap}#fpos svg{fill:#fff;vertical-align:-7px;margin:0 10px 0 -6px}#fck{position:absolute;right:96px;bottom:158px;height:58px;line-height:58px;font-size:46px;font-weight:700}#fleft{position:absolute;right:96px;bottom:116px;height:42px;line-height:42px;font-size:27px;color:#B4BDCE}",
    "#fbar{position:absolute;left:96px;right:96px;bottom:90px;height:8px;border-radius:7px;background:rgba(255,255,255,.3)}#fline{position:absolute;left:0;top:0;height:100%;border-radius:7px;background:#34D399}#fknob{position:absolute;top:50%;width:22px;height:22px;margin:-11px 0 0 -11px;border-radius:50%;background:#fff}#fb.grab #fbar{height:14px;bottom:87px}#fb.grab #fline{background:#F2C230}#fb.grab #fknob{width:42px;height:42px;margin:-21px 0 0 -21px;box-shadow:0 0 0 6px #F2C230}#fb.grab #fknob:before,#fb.grab #fknob:after{content:' ';position:absolute;top:9px;border:12px solid transparent}#fb.grab #fknob:before{left:-44px;border-right-color:#F2C230}#fb.grab #fknob:after{right:-44px;border-left-color:#F2C230}",
    ".pill{display:inline-block;height:68px;line-height:66px;padding:0 32px;border-radius:34px;background:rgba(255,255,255,.18);border:1px solid rgba(255,255,255,.22);font-size:28px;font-weight:700;white-space:nowrap;color:#fff}.pill svg{fill:currentColor;vertical-align:-8px;margin-right:14px}.pill.act{background:rgba(255,255,255,.36);border-color:#fff}.pill.sel{background:#F2C230;border-color:#F2C230;color:#0B0E14}",
    "#fcard{position:absolute;right:76px;bottom:92px;padding:18px 28px 18px 18px;border-radius:28px;background:rgba(16,18,24,.92);border:2px solid rgba(255,255,255,.14);visibility:hidden}#fb.on~#fcard{bottom:252px}#fcard .np{position:relative;float:left;width:240px;height:135px;border-radius:14px;background:#1B2030;overflow:hidden}#fcard .np img{width:240px;height:135px;object-fit:cover}#fcard .rg{position:absolute;right:9px;bottom:9px;width:58px;height:58px}#fcard .nt{margin-left:264px;width:310px;height:135px}#fcard .nt p{margin:0;height:20px;line-height:20px;font-size:17px;letter-spacing:2px;color:#9AA3B2;font-weight:700}#fcard .nt b{display:block;font-size:30px;line-height:37px}#fcard .nt i{display:block;font-style:normal;font-size:22px;line-height:28px;color:#C3C8D0;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}#fcard .nt .pill{margin-top:5px;padding:0 24px;height:45px;line-height:43px;font-size:22px}",
    "#fcard.mini{top:54px;bottom:auto;right:64px;height:72px;line-height:72px;padding:0 12px 0 9px;border-radius:38px;background:rgba(12,16,24,.8);white-space:nowrap;font-size:26px}#fb.on~#fcard.mini{bottom:auto}#fcard.mini .rg{position:static;width:54px;height:54px;margin:-4px 14px 0 0;vertical-align:middle}#fcard.mini i{font-style:normal;margin-left:12px;color:#C3C8D0}#fcard.mini em{display:inline-block;height:46px;line-height:46px;margin:-4px 0 0 20px;padding:0 18px;border-radius:23px;background:#F2C230;color:#0B0E14;font-style:normal;font-size:23px;font-weight:700;vertical-align:middle}",
    "#fseek{position:absolute;bottom:18px;width:280px;margin-left:-140px;height:46px;line-height:46px;text-align:center;white-space:nowrap;visibility:hidden}#fseek b{font-size:35px;font-weight:700}#fseek i{font-style:normal;font-size:27px;color:#F2C230;margin-left:14px}#fask{position:absolute;left:460px;top:360px;width:1000px;height:330px;border-radius:40px;background:rgba(16,18,24,.96);border:2px solid rgba(255,255,255,.15);text-align:center;visibility:hidden}#fask .nm{margin:44px 50px 0;height:56px;line-height:56px;font-size:40px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}#fask .se{height:36px;line-height:36px;font-size:27px;color:#E9B949}#fask .ps{margin-top:30px}#fask .pill{margin:0 14px}#fask .ct{position:absolute;left:0;right:0;bottom:30px;font-size:25px;color:rgba(255,255,255,.6)}",
    "#ftray{position:absolute;right:64px;top:40px;width:640px;padding:16px 18px;border-radius:34px;background:rgba(10,16,29,.9);border:2px solid rgba(255,255,255,.13);visibility:hidden}#ftray .hd{margin:4px 160px 14px 14px;height:52px;line-height:52px;font-size:34px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}#ftray .ss{position:absolute;right:24px;top:20px;height:52px;line-height:52px;padding:0 24px;border-radius:26px;background:rgba(255,255,255,.12);font-size:26px;font-weight:700;white-space:nowrap}#ftray .ss em{font-style:normal;margin:0 6px;opacity:.75}#ftray .ss em:first-child{margin-left:-6px;margin-right:12px}#ftray .ss em:last-child{margin-right:-6px;margin-left:12px}#ftray .ss .no{opacity:.2}#ftray .in{position:relative;overflow:hidden}",
    "#ftray .row{height:112px;border-radius:20px;background:transparent}#ftray .row.sel{background:#F4F6FB;color:#0D1A30}#ftray .ep{position:absolute;left:8px;top:8px;width:171px;height:96px;border-radius:12px;background:#1B2130;overflow:hidden}#ftray .ep img{width:171px;height:96px;object-fit:cover}#ftray .seen .ep img{opacity:.55}#ftray .el{position:absolute;left:0;bottom:0;height:7px;width:0;background:#34D399}#ftray .eb{position:absolute;left:8px;top:8px;height:26px;line-height:26px;padding:0 9px;border-radius:7px;background:#fff;color:#0B0E14;font-size:16px;font-weight:700}#ftray .row .nm{left:200px;right:16px;top:15px;height:42px;line-height:42px;font-size:29px;text-align:left}#ftray .sx{position:absolute;left:200px;right:16px;top:58px;height:36px;line-height:36px;font-size:25px;color:#9AA6BC;white-space:nowrap}#ftray .sx.dn{color:#4ADE80}#ftray .sx.go{color:#FFC83D}#ftray .sel .sx{color:#4A5670}#ftray .sel .sx.go{color:#9A6A00}#ftray .sel .sx.dn{color:#0B7A3B}",
    "#ftray.more .ep{left:58px;width:70px;height:96px}#ftray.more .ep img{width:70px;height:96px}#ftray.more .row .nm,#ftray.more .sx{left:152px}#ftray.story{padding:26px 34px 34px}#ftray.story .hd{margin:0 0 6px}#ftray .sl{font-size:26px;line-height:38px;color:#F2C230;margin-bottom:16px}#ftray .sp{font-size:28px;line-height:42px;max-height:504px;overflow:hidden;color:#E6EAF3;unicode-bidi:plaintext;text-align:start}#ftray .sc2{margin-top:18px;font-size:25px;line-height:36px;max-height:108px;overflow:hidden;color:#9AA6BC}#ftray .sc2 b{color:#E6EAF3}",
    ".eye{position:absolute;box-sizing:border-box;border:5px solid transparent;overflow:hidden;transition:border-color .3s}.eye.off{background:#0B1120}.lit .eye.sel{border-color:#F2C230}.yb{position:absolute;left:0;right:0;bottom:0;height:112px;background:linear-gradient(rgba(0,0,0,0),rgba(0,0,0,.92));opacity:0;transition:opacity .3s}.lit .yb{opacity:1}.eye.off .yb,.mv .yb,.mv .ys{opacity:0!important;transition:none}.eye .lg{left:16px;top:30px}.yn{position:absolute;left:158px;right:78px;top:28px;height:42px;line-height:42px;font-size:31px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.yp{position:absolute;left:158px;right:78px;top:70px;height:30px;line-height:30px;font-size:22px;color:#C3C8D0;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.ys{position:absolute;right:16px;bottom:24px;width:50px;height:50px;border-radius:25px;background:rgba(255,255,255,.16);opacity:0;transition:opacity .3s}.ys svg{fill:#fff;margin:8px}.lit .eye.snd .ys{opacity:1}.eye.small .lg{display:none}.eye.small .yn,.eye.small .yp{left:18px}.eye.small .yn{font-size:26px}",
    ".yc{position:absolute;left:0;right:0;top:0;bottom:0;display:flex;align-items:center;justify-content:center;text-align:center;color:#fff}.yc .why{padding:18px 30px;border-radius:18px;background:rgba(12,16,24,.82);max-width:86%}.yc .why b{font-size:29px}.yc .why i{font-size:22px;margin-top:6px}.yc .why u{font-size:17px;margin-top:8px}.eye.small .why b{font-size:23px}.eye.small .why i{font-size:19px}#ehint{position:absolute;left:0;right:0;bottom:40px;text-align:center;font-size:27px;color:#9AA3B5;opacity:0;transition:opacity .3s}.lit #ehint{opacity:1}@keyframes ldP{0%,100%{opacity:.35}50%{opacity:1}}.ld{animation:ldP 1.6s ease-in-out infinite}.ld img{max-width:300px;max-height:150px}.ld b{font-size:40px;font-weight:700}.eye.small .ld img{max-width:190px;max-height:96px}.eye.small .ld b{font-size:28px}",
    "#menu.flo{right:64px;top:60px;width:540px;height:auto;padding:18px;border-radius:34px;background:rgba(10,16,29,.9);border:2px solid rgba(255,255,255,.13)}#menu.flo h2{position:static;margin:4px 12px 12px;height:52px;line-height:52px;font-size:33px}#menu.flo h2 em{font-style:normal;margin-right:18px;opacity:.6}#menu.flo .in{position:relative;left:0;top:0;width:100%}#menu.flo .row{height:74px;border-radius:20px}#menu.flo .row .nm{left:22px;right:22px;top:0;height:74px;line-height:74px;font-weight:600}#menu.flo.ics .row .nm{left:88px;right:180px}#menu.flo .row.nov .nm,#menu.flo.ics .row.nov .nm{right:22px}#menu.flo .ic{position:absolute;left:14px;top:11px;width:52px;height:52px;border-radius:26px;background:rgba(255,255,255,.09);display:flex;align-items:center;justify-content:center}#menu.flo .ic svg{fill:#fff}#menu.flo .vl{position:absolute;right:20px;top:0;height:74px;line-height:74px;max-width:210px;font-size:26px;color:#9AA6BC;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}#menu.flo .row.act .nm:after{content:''}#menu.flo .row.act .vl{color:#34D399}#menu.flo .row.sel{background:#F4F6FB}#menu.flo .row.sel .ic{background:#0D1A30}#menu.flo .row.sel .vl{color:#4A5670}",
    "#fsub{position:absolute;left:160px;right:160px;bottom:84px;text-align:center;font-size:48px;line-height:64px;font-weight:700;pointer-events:none}#fsub.up{bottom:250px}#fsub.side{right:760px}#fsub.side span{max-width:1040px}#fsub span{display:inline-block;padding:2px 22px;border-radius:10px;background:rgba(0,0,0,.52);text-shadow:0 0 6px #000,0 2px 4px #000;max-width:1560px}#fsub.yel span{color:#FFE14D}#fsub.blk span{background:#000;text-shadow:none}#fsub.bare span{background:transparent;text-shadow:0 0 4px #000,0 0 4px #000,0 2px 5px #000,0 0 10px #000}",
    // the last channels under the band, and the guide of the channel that is on
    "#osd .lc,#osd .tl,#osd .op{display:none}#osd.strip{height:606px;background:linear-gradient(rgba(4,8,16,0),rgba(4,8,16,.9) 34%,rgba(4,8,16,.97))}#osd.strip .lc,#osd.strip .tl,#osd.strip .op{display:block}#osd .lc{position:absolute;left:96px;top:314px;font-size:25px;color:#9FB0CC}#osd .tl{position:absolute;left:96px;top:358px;width:1740px;height:180px}#osd .op{position:absolute;left:0;top:552px;width:1920px;text-align:center;font-size:23px;color:rgba(255,255,255,.62)}",
    "#osd .rt{position:absolute;top:0;width:232px;height:174px;border-radius:18px;background:rgba(255,255,255,.13);text-align:center}#osd .rt .lg{left:46px;top:14px;width:140px;height:76px}#osd .rt .lg img{max-width:140px;max-height:76px}#osd .rt .lg span{width:140px;height:76px;font-size:23px;line-height:26px}#osd .rt .a{position:absolute;left:12px;right:12px;top:98px;height:32px;line-height:32px;font-size:24px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}#osd .rt .b{position:absolute;left:12px;right:12px;top:132px;height:28px;line-height:28px;font-size:20px;color:#B9C6DC;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}#osd .rt.sel{background:#F4F6FB;color:#0D1A30}#osd .rt.sel .b{color:#46546E}",
    "#egp{position:absolute;right:0;top:0;width:820px;height:1080px;background:rgba(8,14,26,.95);visibility:hidden}#egp.on{visibility:visible}#eh{position:absolute;left:40px;right:40px;top:44px;height:56px;line-height:56px;font-size:38px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}#ebox{position:absolute;left:32px;top:124px;width:756px;height:712px;overflow:hidden}#ebox .row{height:80px;border-radius:14px}#ebox .tm{position:absolute;left:22px;top:0;line-height:80px;font-size:25px;color:#9FB0CC}#ebox .nm{left:212px;right:18px;top:18px;font-size:29px;font-weight:400}#ebox .row.act{background:#21406E;box-shadow:none}#ebox .row.act .nm{font-weight:700}#ebox .row.sel{background:#F2C230}#ebox .row.sel .tm{color:#4C4630}#ed{position:absolute;left:40px;right:40px;top:862px;height:180px;line-height:36px;font-size:26px;color:#C9D2E3;overflow:hidden}.eo{color:#fff;font-weight:700;margin-bottom:6px}.cu{margin-left:22px;font-size:24px;font-weight:400;color:#9FB0CC}.cu svg{vertical-align:-6px;margin-right:8px;fill:#9FB0CC}",
    // the welcome
    "@keyframes wIn{from{opacity:0}to{opacity:1}}@keyframes wUp{from{opacity:0;transform:translateY(46px)}to{opacity:1;transform:translateY(0)}}@keyframes wOut{from{opacity:1;transform:scale(1)}to{opacity:0;transform:scale(1.05)}}@keyframes wBr{from{transform:scale(1)}to{transform:scale(1.13)}}@keyframes wPen{from{width:0}to{width:1420px}}@keyframes wLs{from{opacity:0;letter-spacing:44px}to{opacity:1;letter-spacing:9px}}@keyframes wPu{from{opacity:1}to{opacity:.45}}",
    "#s-home{will-change:opacity,transform}#s-home.pre{visibility:visible;opacity:.003;z-index:70;pointer-events:none}#wel{position:absolute;left:0;top:0;width:1920px;height:1080px;overflow:hidden;background:#04060B;visibility:hidden;text-align:center}#wel.on{visibility:visible}#wel.under{z-index:-1}#wel.bye{animation:wOut .45s ease-in both}#wel .gl{position:absolute;border-radius:50%}#wg1{left:-230px;top:-345px;width:1440px;height:1440px;background:radial-gradient(circle,rgba(16,185,129,.40),rgba(16,185,129,0) 68%)}#wg2{left:864px;top:96px;width:1248px;height:1248px;background:radial-gradient(circle,rgba(59,130,246,.34),rgba(59,130,246,0) 68%)}#wel.on #wg1{animation:wBr 3.4s ease-in-out infinite alternate}#wel.on #wg2{animation:wBr 4s ease-in-out infinite alternate}",
    "#w1,#w2{position:absolute;left:0;top:0;width:1920px;height:1080px;display:none}#wel.s1 #w1{display:block;animation:wOut .42s 3.1s ease-in both}#wel.s2 #w2{display:block}#w1 p{position:absolute;left:0;top:236px;width:1920px;margin:0;font-size:46px;font-weight:300;letter-spacing:1.5px;color:rgba(255,255,255,.84)}#wel.s1 #w1 p{animation:wIn .8s .2s ease both}#wsig{position:absolute;left:250px;top:330px;width:1420px;height:460px;overflow:hidden}#wel.s1 #wsig{animation:wPen 1.75s .75s cubic-bezier(.45,.05,.35,1) both}#wsig svg{position:absolute;left:0;top:0}",
    "#w2 div{position:absolute;left:0;width:1920px;opacity:0}#w2 .brand{top:196px;font-size:66px}#wel.s2 #w2 .brand{animation:wLs 1.2s ease-out both}#w3{top:336px;font-size:30px;letter-spacing:13px;color:rgba(255,255,255,.62)}#wel.s2 #w3{animation:wIn .7s .4s ease both}#w4{top:386px;height:150px;line-height:150px;font-size:116px;font-weight:300}#w4 b{font-weight:300;color:#34D399}#wel.s2 #w4{animation:wUp .9s .55s ease-out both}#w5{top:568px;font-size:41px;font-weight:300;color:rgba(255,255,255,.82)}#w5.rd{color:#34D399}#wel.s2 #w5{animation:wIn .8s 1s ease both}#w6{top:656px;font-size:29px;color:rgba(255,255,255,.52)}#wel.s2 #w6{animation:wIn .8s 1.3s ease both}",
    "#w7{top:752px}#w7 span{display:inline-block;border:3px solid rgba(255,255,255,.4);border-radius:60px;padding:16px 54px;font-size:32px;letter-spacing:3px}#w7.go{animation:wPu 1.3s .3s ease-in-out infinite alternate}#w8{top:956px;font-size:27px;letter-spacing:1px;color:rgba(255,255,255,.55)}#w8 b{color:#fff;letter-spacing:3px}#wel.s2 #w8{animation:wIn .9s 1.6s ease both}",
    // the welcome's film: the name over it stands and moves as the words in it do
    "@font-face{font-family:OutW;font-weight:300;src:url(data:font/woff2;base64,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) format('woff2')}@font-face{font-family:OutW;font-weight:500;src:url(data:font/woff2;base64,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) format('woff2')}",
    "@keyframes wnU{from{opacity:0;transform:translateY(42px)}to{opacity:1;transform:translateY(0)}}@keyframes wnZ{from{transform:scale(1.002)}to{transform:scale(1.022)}}@keyframes woP{from{opacity:0}to{opacity:.9}}",
    "#wf{position:absolute;left:0;top:0;width:1920px;height:1080px;display:none;background:#000}#wel.f #wg1,#wel.f #wg2{display:none}#wel.f #wf{display:block}#wf video,#wp{position:absolute;left:0;top:0;width:1920px;height:1080px}#wp{opacity:0;transition:opacity .38s linear}#wp.on{opacity:1}#wo{position:absolute;left:746px;top:811px;width:427px;height:88px;border-radius:44px;box-shadow:0 0 34px rgba(255,255,255,.5);opacity:0}#wo.on{animation:woP 1.2s ease-in-out infinite alternate}",
    "#wn{position:absolute;left:0;top:0;width:1920px;height:1080px;visibility:hidden;transform-origin:960px 540px}#wn.on{visibility:visible;animation:wnZ 2.9s ease-in-out both}#wn p{position:absolute;left:0;top:585px;width:1920px;margin:0;line-height:140px;font-family:OutW,'SamsungOne','SamsungOneArabic','TizenSans',Roboto,sans-serif;font-size:110px;font-weight:300;white-space:nowrap;text-align:center}#wn span,#wn b{display:inline-block;opacity:0}#wn span{letter-spacing:1px;color:#EFEFEF;text-shadow:0 0 14px rgba(255,255,255,.34),0 0 40px rgba(255,255,255,.34)}#wn b{margin-left:35px;font-weight:500;letter-spacing:3px;color:#69E2CF;text-shadow:0 0 26px rgba(105,226,207,.28)}#wn.on span{animation:wnU .8s cubic-bezier(.165,.84,.44,1) both}#wn.on b{animation:wnU .8s .15s cubic-bezier(.165,.84,.44,1) both}",
    // the showcase
    "#s-reel{background:#05070D}.rl{position:absolute;left:0;top:0;width:1920px;height:1080px;opacity:0;transition:opacity 1s ease;background:linear-gradient(90deg,#05070D,#0B1020 50%,#151027)}.rl.on{opacity:1}.rl .po,.rl .tx{opacity:0;transition:opacity .3s ease}.rl.on .po,.rl.on .tx{opacity:1;transition:opacity .6s ease .45s}.lite .rl,.lite .rl .wi,.lite .rl .sh,.lite .rl .po,.lite .rl .tx,.lite .rl.on .po,.lite .rl.on .tx{transition:none}",
    ".rl .wi{position:absolute;left:0;top:0;width:1920px;height:1080px;object-fit:cover;opacity:0;transition:opacity 1.1s ease}.rl .wi.on{opacity:1}.rl .wi.far{opacity:.5}.rl .sh{position:absolute;left:0;top:0;width:1920px;height:1080px;opacity:0;transition:opacity 1.1s ease}.rl .wi.on+.sh,.rl .wi.far+.sh{opacity:1}.rl .sh{background:linear-gradient(90deg,rgba(5,7,13,.95) 0,rgba(5,7,13,.88) 46%,rgba(5,7,13,.5) 78%,rgba(5,7,13,.3) 100%)}",
    ".rl .po{position:absolute;left:180px;top:120px;width:560px;height:840px;border-radius:36px;object-fit:cover;background:#111827;box-shadow:0 26px 70px rgba(0,0,0,.55)}.rl .tx{position:absolute;left:852px;top:0;width:888px;height:1080px;display:-webkit-box;display:flex;flex-direction:column;justify-content:center;text-align:left}",
    ".rl .br{font-size:30px;font-weight:700;letter-spacing:9px;color:rgba(255,255,255,.5)}.rl .lb{margin-top:52px;font-size:34px;line-height:44px;font-weight:700;letter-spacing:6px;text-transform:uppercase;color:#10B981}.rl .lb.ar{letter-spacing:0;font-size:38px}",
    ".rl .nm{margin-top:16px;font-size:88px;line-height:104px;max-height:312px;font-weight:700;color:#fff;overflow:hidden;display:-webkit-box;-webkit-line-clamp:3;-webkit-box-orient:vertical;text-shadow:0 4px 24px rgba(0,0,0,.45)}.rl .nm.long{font-size:66px;line-height:80px;max-height:320px;-webkit-line-clamp:4}.rl .mt{margin-top:28px;font-size:44px;line-height:54px;color:#FFC83D;white-space:pre}",
    // arrange
    "#xhead{position:absolute;left:60px;top:44px;font-size:48px;font-weight:700}#xtabs{position:absolute;left:330px;top:38px;white-space:nowrap}#xtabs .btn{position:static;display:inline-block;height:68px;line-height:64px;padding:0 34px;margin-right:18px;font-size:27px}#xhint{position:absolute;left:62px;top:124px;font-size:23px;color:#8B95A9}",
    "#xg{position:absolute;left:60px;top:176px;width:830px;height:880px;overflow:hidden}#xt{position:absolute;left:934px;top:172px;width:920px;height:44px;line-height:44px;font-size:28px;font-weight:700;color:#34D399;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}#xc{position:absolute;left:930px;top:230px;width:930px;height:826px;overflow:hidden}",
    "#s-arr .row{height:64px;border-radius:14px}#s-arr .row .ic{position:absolute;left:18px;top:15px;width:34px;height:34px}#s-arr .row .ic svg{fill:#34D399}#s-arr .row .nm{left:72px;right:250px;top:11px;height:42px;line-height:42px;font-size:28px;font-weight:400}#xc .row .nm{right:20px}#s-arr .row .pg{left:auto;right:22px;top:16px;font-size:22px}",
    "#s-arr .row.off{opacity:.5}#s-arr .row.off .ic svg{fill:#FF8A80}#s-arr .row.act{background:#21406E;box-shadow:none}#s-arr .row.sel{background:#F4F6FB;color:#0D1A30;opacity:1}#s-arr .row.sel .pg{color:#46546E}#s-arr .row.sel .ic svg{fill:#0B7A55}#s-arr .row.sel.off .ic svg{fill:#C62828}#s-arr .row.up,#s-arr .row.up.sel{background:#10B981;color:#0B0E14;opacity:1}#s-arr .row.up .ic svg{fill:#0B0E14}",
    "#toast{position:absolute;left:360px;bottom:20px;width:1200px;text-align:center;visibility:hidden}#toast span{display:inline-block;background:#1D2638;border-radius:18px;padding:14px 34px;font-size:29px;border:2px solid rgba(255,255,255,.14)}"
  ].join("\n");


  // ------------------------------------------------------------------ the page
  var root, S = {}, cur = "";
  function build() {
    var s = el("style"); s.textContent = CSS; D.head.appendChild(s);
    root = D.getElementById("app") || el("div", "", D.body); root.innerHTML = "";
    var h = "";
    h += '<div class="scr night" id="s-setup"><div class="brand">SAUDI<b>.TV</b></div><div class="say">Give this code to your provider</div><div class="code" id="code"></div><div class="st" id="setst"></div><div class="foot" id="setfoot"></div></div>';
    h += '<div class="scr night" id="s-home"><div class="brand">SAUDI<b>.TV</b></div><div id="hme"></div><div id="hello"></div><div id="hclock"></div><div id="hdate"></div><div id="tiles"></div><div id="hfoot"></div><div id="htip"></div></div>';
    // the live screen has no background where the picture is: the TV shows its video under the page
    h += '<div class="scr" id="s-live"><div id="still" data-raw="1"></div><div id="board" data-raw="1"></div><div class="side"><div class="bgc" style="left:0;top:0;width:852px;height:1080px"></div><div class="bgc" style="left:852px;top:0;width:1068px;height:124px"></div><div class="bgc" style="left:1884px;top:124px;width:36px;height:580px"></div><div class="bgc" style="left:852px;top:704px;width:1068px;height:376px"></div>' +
      '<div id="rhint">\u25C4 Groups &nbsp;&nbsp; OK Play / Full screen &nbsp;&nbsp; <span id="hold">Hold OK \u2605 Favorite</span></div><div id="rclock"></div><div id="rname" data-raw="1"></div><div id="rprog" data-raw="1"></div><div id="pmsg"></div></div>' +
      '<div id="left"><div id="lhead" data-raw="1"></div><div id="lcount"></div><div id="lbox" data-raw="1"></div></div><div id="num"></div></div>';
    h += '<div class="scr navy" id="s-vod"><div id="vhead"></div><div id="vname" data-raw="1"></div><div id="vtools"><span id="vcount"></span><span id="vsort" class="pill"></span></div><div id="vhint"></div><div id="vclock"></div><div id="csk" class="skb"></div><div id="gsk" class="skb"></div><div id="cbox" data-raw="1"></div><div id="gbox" data-raw="1"></div><div id="vmsg"></div></div>';
    h += '<div class="scr navy" id="s-gd"><div id="gdname" data-raw="1"></div><div id="gdinfo" data-raw="1"></div><div id="gdruler"></div><div id="gdrows" data-raw="1"></div><div id="gdnow"></div><div id="gdhint">OK  watch, or a reminder for later &nbsp;&nbsp;\u00B7&nbsp;&nbsp; \u23EA \u23E9  a day &nbsp;&nbsp;\u00B7&nbsp;&nbsp; Hold OK  the group</div></div><div class="scr night" id="s-sp"><div id="sphead">\u26BD&nbsp; Sports today</div><div id="spinfo"></div><div id="spbox"></div></div><div class="scr night" id="s-find"><div id="fdq" data-raw="1"></div><div id="fdinfo"></div><div id="fdbox"><div id="fdrows" data-raw="1"></div></div></div><div class="scr" id="s-info"><div id="ipic"><img id="iart" alt=""><div class="a"></div><div class="b"></div></div><div id="itext"><div id="ititle" data-raw="1"></div><div id="imeta"><span id="irate"></span><span id="iline"></span></div><div id="icast" data-raw="1"></div><div id="iplot" dir="auto" data-raw="1"></div></div><div id="ibtn"></div><div id="irows"><div id="itrack"></div></div></div>';
    h += '<div class="scr" id="s-film"></div><div class="scr" id="s-two"><div class="eye" id="e0"></div><div class="eye" id="e1"></div><div id="ehint">\u25C4 \u25BA  the other screen &nbsp;&nbsp;\u00B7&nbsp;&nbsp; \u25B2 \u25BC  channel &nbsp;&nbsp;\u00B7&nbsp;&nbsp; OK  big / same size &nbsp;&nbsp;\u00B7&nbsp;&nbsp; Hold OK  options</div></div>';
    h += '<div class="scr night" id="s-set"><div id="zhead">Settings</div><div id="zsub"></div><div id="nbox"></div><div id="ztitle"></div><div id="zbox"></div></div><div id="pclock"></div>';
    h += '<div class="scr" id="s-reel"></div>';
    h += '<div class="scr night" id="s-who"><div id="whh">Who is watching?</div><div id="whb"></div><div id="whk">Hold OK &nbsp;\u00B7&nbsp; name, color, remove</div></div>';
    h += '<div class="scr night" id="s-arr"><div id="xhead">Arrange</div><div id="xtabs"></div><div id="xhint">OK on a group: its channels &nbsp;\u00B7&nbsp; OK on a channel: hide / show &nbsp;\u00B7&nbsp; Hold OK: move, hide, rename &nbsp;\u00B7&nbsp; \u25C4 first group, again: the last</div><div id="xg"></div><div id="xt"></div><div id="xc"></div></div>';
    h += '<img id="fly" alt=""><div id="osd"><div class="lg"></div><div class="n1" data-raw="1"></div><div class="n2" data-raw="1"></div><div class="bar"><i></i></div><div class="n3" data-raw="1"></div><div class="ck"></div><div class="qk"></div><div class="lc"></div><div class="tl" data-raw="1"></div><div class="op">\u25C4 \u25BA OK to open &nbsp;&nbsp;\u00B7&nbsp;&nbsp; \u25BC Options</div></div><div id="egp"><div id="eh" data-raw="1"></div><div id="ebox"></div><div id="ed" data-raw="1"></div></div><div id="fblk"></div><div id="fsub" data-raw="1"></div><div id="fb"><div class="fd"><div id="fname" data-raw="1"></div><div id="fpos"></div><div id="fck"></div><div id="fleft"></div><div id="fbar"><div id="fline"></div><div id="fknob"></div></div></div></div><div id="fcard"></div><div id="ftray"></div><div id="fseek"></div><div id="fask"></div><div id="fmsg"></div>';
    h += '<div id="menu"><h2></h2><div class="in"></div></div><div id="ask"><p></p><input type="text" autocomplete="off" spellcheck="false"><div id="askqr"><canvas></canvas><b>Or type on your phone</b><i data-raw="1"></i></div></div><div id="wel"><div id="wf"><img id="wp" alt=""><div id="wn"></div><div id="wo"></div></div><div class="gl" id="wg1"></div><div class="gl" id="wg2"></div><div id="w2"><div class="brand">SAUDI<b>.TV</b></div><div id="w3"></div><div id="w4"></div><div id="w5"></div><div id="w6"></div><div id="w7" class="ok"><span>Press OK to start</span></div><div id="w8">Created by &nbsp;<b>SAIF SAUDI</b></div></div></div><div id="pin"></div><div id="rem"></div><div id="toast"></div><div id="warm"></div><div id="dim"></div>';
    root.innerHTML = h;
    var a = root.querySelectorAll("[id]"); for (var i = 0; i < a.length; i++) S[a[i].id] = a[i];
  }
  function show(n) { if (cur === "reel" && n !== "reel") Reel.off(); cur = n; var a = root.querySelectorAll(".scr"); for (var i = 0; i < a.length; i++) on(a[i], "on", a[i].id === "s-" + n); if (n === "info") Fly.again(); else Fly.off(); if (S.pclock && L) corner(); }
  var toastT = 0;
  function toast(t, ms) { S.toast.innerHTML = "<span>" + esc(t) + "</span>"; S.toast.style.visibility = "visible"; clearTimeout(toastT); toastT = setTimeout(function () { S.toast.style.visibility = "hidden"; }, ms || 3200); }

  /** a long list with a few rows on the page: only what is on the screen is drawn */
  function List(box, step, rows, make, paint, keep) {
    this.box = box; this.step = step; this.n = rows; this.items = []; this.sel = 0; this.top = 0; this.paint = paint; this.r = []; this.keep = keep == null ? 1 : keep; this.focus = true;
    box.innerHTML = "";
    for (var i = 0; i < rows + 1; i++) { var e = el("div", "row", box); e.style.top = i * step + "px"; make(e); this.r.push(e); }
  }
  List.prototype.set = function (items, sel) { this.items = items; this.sel = clamp(sel || 0, 0, Math.max(0, items.length - 1)); this.top = 0; this.fit(true); };
  List.prototype.fit = function (middle) {
    var n = this.n, k = this.keep, s = this.sel, m = Math.max(0, this.items.length - n);
    if (middle && (s >= this.top + n - k || s < this.top)) this.top = s - Math.floor(n / 2);
    if (s > this.top + n - 1 - k) this.top = s - n + 1 + k;
    if (s < this.top + k) this.top = s - k;
    this.top = clamp(this.top, 0, m); this.draw();
  };
  List.prototype.draw = function () {
    for (var i = 0; i < this.r.length; i++) {
      var k = this.top + i, e = this.r[i], it = this.items[k];
      if (it === undefined) { if (e.style.visibility !== "hidden") e.style.visibility = "hidden"; e._it = null; continue; }
      if (e.style.visibility !== "inherit") e.style.visibility = "inherit";
      on(e, "sel", this.focus && k === this.sel);
      this.paint(e, it, k, k === this.sel);
    }
  };
  List.prototype.move = function (d) {
    var s = clamp(this.sel + d, 0, this.items.length - 1); if (s === this.sel || !this.items.length) return false;
    this.sel = s; this.fit(); return true;
  };
  List.prototype.seen = function () { return this.items.slice(this.top, this.top + this.r.length); };
  List.prototype.at = function () { return this.items[this.sel]; };

  function mkRow(e) { var l = el("div", "lg", e); l.img = el("img", "", l); l.tx = el("span", "", l); l.img.onerror = function () { l.img.style.display = "none"; l.tx.style.display = ""; }; e.lg = l; e.nm = el("div", "nm", e); e.nm.setAttribute("dir", "auto"); e.pg = el("div", "pg", e); e.pg.setAttribute("dir", "auto"); e.st = el("div", "st", e); e.no = el("div", "no", e); }
  function logo(l, c) {
    if (l._c === c.id + c.logo) return; l._c = c.id + c.logo;
    var t = short(c.name); l.tx.textContent = t; l.tx.style.background = tint(t);
    var w = 0; t.split(" ").forEach(function (x) { w = Math.max(w, x.length); }); var px = Math.min(t.length > 5 ? 23 : 28, Math.floor(172 / Math.max(w, 1))) * (l.big ? 1.25 : 1); l.tx.style.fontSize = px + "px"; l.tx.style.lineHeight = px * 1.12 + "px";
    if (c.logo && !c.tile && !st.generic[c.logo]) { l.tx.style.display = "none"; l.img.style.display = ""; l.img.src = c.logo; }
    else { l.img.style.display = "none"; l.img.removeAttribute("src"); l.tx.style.display = ""; }
  }

  // ------------------------------------------------------------------ this TV: its code, its playlists
  var st = { lists: [], pl: null, groups: null, all: [], byId: {}, generic: {}, name: "" };
  var tv = { duid: "", model: "", v: "" };
  function who() {
    try { tv.duid = W.webapis.productinfo.getDuid() || ""; } catch (e) { }
    try { tv.model = W.webapis.productinfo.getRealModel() || W.webapis.productinfo.getModel() || ""; } catch (e) { try { tv.model = W.webapis.productinfo.getModel(); } catch (x) { } }
    var m = /Tizen (\d+(?:\.\d+)?)/.exec(navigator.userAgent); tv.v = m ? m[1] : "";
    tv.hw = tv.duid ? sha("saudi1-hw:samsung:" + tv.duid).slice(0, 32) : "";
  }
  function code() {
    var c = LS.get("code");
    if (!c || !/^\d{8}$/.test(c)) {
      // made from the TV's own id when it gives one: the app removed and put back has the same code
      c = tv.duid ? String(10000000 + parseInt(sha("saudi1:samsung:" + tv.duid).slice(0, 8), 16) % 90000000) : String(1 + Math.floor(Math.random() * 9)) + String(Math.random()).slice(2, 9);
      while (c.length < 8) c += "0";
      LS.set("code", c);
    }
    return c;
  }
  function pretty(c) { return c.slice(0, 4) + " " + c.slice(4); }
  var actT = 0, tries = 0, first = false;
  /** asks our site what this TV may open */
  function activate(then) {
    clearTimeout(actT);
    get(SITE + "/api/device?wa=1&code=" + code() + (tv.hw ? "&hw=" + tv.hw : "") + "&model=" + encodeURIComponent(("Samsung TV " + (tv.model || "")).replace(/\s+$/, "")), function (o) {
      tries = 0;
      if (o.status === "moved" && /^\d{8}$/.test(o.code || "")) { LS.set("code", o.code); activate(then); return; }
      if (o.status !== "active") {
        LS.del("lists");
        if (o.status === "stopped" || o.status === "expired" || o.status === "deleted") { st.groups = null; Player.stop(); }
        setup(o.status === "stopped" ? "This device is stopped. Contact your provider." : o.status === "expired" ? "Your subscription has ended. Contact your provider." : "Waiting for activation\u2026");
        actT = setTimeout(activate, 8000); return;
      }
      var was = JSON.stringify(st.lists), lists = o.playlists && o.playlists.length ? o.playlists : [{ name: "", server: o.server, user: o.user, pass: o.pass }], other = was !== JSON.stringify(lists);
      if (other) st.lists = lists;
      st.name = o.welcome || o.name || ""; st.who = o.name || ""; st.ends = Number(o.expires) || 0;
      LS.set("lists", JSON.stringify({ l: st.lists, n: st.name, w: st.who, e: st.ends })); if (!first) { first = true; Sync.again(); }
      if (other || !st.pl) pick(); if (other) st.groups = null;
      if (cur === "setup" || !cur) { home(); welcome(); } else if (cur === "home") drawHome();
      if (then) then(true); else if (cur === "home" && !st.groups) load(function () { if (cur === "home") homeNow(); }, function () { });   // Live TV then opens at once
      clearTimeout(actT); actT = setTimeout(activate, 10 * 60000);
    }, function (why) {
      // no internet for a moment: what the TV was given before still opens
      var k = LS.obj("lists", null);
      if (!st.lists.length && k && k.l) { st.lists = k.l; st.name = k.n || ""; pick(); if (cur === "setup" || !cur) home(); }
      else if (!st.lists.length) setup("No internet connection \u2014 trying again\u2026");
      if (then) then(false, why);
      actT = setTimeout(activate, Math.min(60000, 5000 * ++tries));
    }, 15000);
  }
  function pick() { var w = LS.get("pl"); st.pl = st.lists[0]; for (var i = 0; i < st.lists.length; i++) if (st.lists[i].name === w) st.pl = st.lists[i]; }
  function setup(t) { S.code.textContent = pretty(code()); S.setst.textContent = t; S.setfoot.textContent = "SAUDI.TV " + VER + "   \u00B7   " + (tv.model || "Samsung TV"); if (cur !== "setup") show("setup"); }
  function api(action, more) { var p = st.pl; return p.server + "/player_api.php?username=" + encodeURIComponent(p.user) + "&password=" + encodeURIComponent(p.pass) + (action ? "&action=" + action : "") + (more || ""); }
  function pn() { return (st.pl && st.pl.name) || "x"; }

  // ------------------------------------------------------------------ the viewer's own arrangement (as Arrange.kt)
  // (owner, 27 Dec 2026: "why is there no arranging of groups and channels and hidden, as in the Android app, with the
  // provider's new ones going to hidden?"). Kept on this TV under the names Android uses, per playlist. Nothing is taken
  // out of the playlist: Show brings anything back. A part the viewer never touched comes from the owner's arrangement.
  function setOf(a) { var o = {}; (a || []).forEach(function (v) { o[v] = 1; }); return o; }
  function nkey(n) { var f = "", p = points(String(n || "")), i; for (i = 0; i < p.length; i++) if (p[i] >= 0x1F1E6 && p[i] <= 0x1F1FF) f += String.fromCharCode(97 + p[i] - 0x1F1E6); return f + flat(n || "").replace(/[^A-Za-z0-9]/g, "").toUpperCase(); }
  /** [now] as put in order on the screen, with whatever [before] held that is not on the screen today: each right after
   *  the one it followed (a group that is away for a day must not lose its place) */
  function keep(now, before, anchor) {
    var here = setOf(now), after = {}, at = "", out, seen = {}; if (before.every(function (v) { return here[v]; })) return now;
    before.forEach(function (v) { if (seen[v]) return; seen[v] = 1; if (here[v]) { if (!anchor || anchor(v)) at = v; } else (after[at] = after[at] || []).push(v); });
    out = after[""] || []; now.forEach(function (v) { out.push(v); if (after[v]) out = out.concat(after[v]); }); return out;
  }
  /** those named in [o] in its order, in the places they take together; the others stay where they are */
  function inOrder(a, o, key) {
    var pos = {}, known, n = 0; (o || []).forEach(function (v, q) { pos[v] = q; });
    known = a.filter(function (v) { return pos[key(v)] != null; }); if (!known.length) return a;
    known.sort(function (p, q) { return pos[key(p)] - pos[key(q)]; });
    return a.map(function (v) { return pos[key(v)] != null ? known[n++] : v; });
  }
  function idOf(v) { return String(v.id); }
  var Arr = {
    def: {}, dh: {}, name: {}, raw: [], dirty: 0,
    mine: function (k) { return LS.get(k + "_" + pn()) != null; },
    part: function (k, d) { return this.mine(k) ? LS.obj(k + "_" + pn(), []) : d || []; },
    put: function (k, v) { LS.set(k + "_" + pn(), JSON.stringify(v)); this.dirty = 1; },
    /** what is hidden and shown, read once for a whole list */
    read: function () { var d = this.def; this.hg = setOf(this.part("gh", d.hidden)); this.sg = setOf(this.part("gs", d.shown)); this.hc = setOf(this.part("ch", d.hidden_channels)); this.ev = setOf(d.everyone); this.sn = setOf(LS.obj("gsn_" + pn(), [])); return this; },
    isHidden: function (id) { if (this.hg[id]) return true; if (!this.dh[id] || this.sg[id] || this.ev[id]) return false; var k = nkey(this.name[id]); return k.length < 3 || !this.sn[k]; },
    setHidden: function (id, hide) {
      var k = nkey(this.name[id]), gh = this.part("gh", this.def.hidden).filter(function (v) { return v !== id; }), gs = this.part("gs", this.def.shown).filter(function (v) { return v !== id; }), sn = LS.obj("gsn_" + pn(), []).filter(function (v) { return v !== k; });
      if (hide) gh.push(id); else if (this.dh[id]) { gs.push(id); if (k.length >= 3) sn.push(k); }
      this.put("gh", gh); this.put("gs", gs); this.put("gsn", sn); this.read();
    },
    setChan: function (id, hide) { var a = this.part("ch", this.def.hidden_channels).filter(function (v) { return String(v) !== String(id); }); if (hide) a.push(String(id)); this.put("ch", a); this.read(); },
    /** his own order, completed with the groups that came after he made it, each beside the one it follows */
    whole: function () { var o = this.part("go", this.def.order), d = this.def.order; return d && this.mine("go") ? keep(o, d) : o; },
    saveOrder: function (now) { var me = this; this.put("go", keep(now, this.whole(), function (id) { return !me.isHidden(id); })); },
    chanOrder: function (g) { return this.mine("co_" + g) || LS.get("co_" + pn() + "_" + g) != null ? LS.obj("co_" + pn() + "_" + g, []) : (this.def.channel_order || {})[g] || []; },
    ownChan: function (g) { return LS.get("co_" + pn() + "_" + g) != null; },
    saveChan: function (g, now) { LS.set("co_" + pn() + "_" + g, JSON.stringify(keep(now, this.chanOrder(g).map(String)))); this.dirty = 1; },
    // the groups' names: 0 Live TV, 1 movies, 2 series
    rk: function (t) { return t ? "vr_" + (t === 2 ? "s_" : "v_") + pn() : "gr_" + pn(); },
    names: function (t) { return !t && !this.mine("gr") ? this.def.names || {} : LS.obj(this.rk(t), {}); },
    rename: function (t, id, n) { var m = this.names(t), o = {}, k; for (k in m) o[k] = m[k]; if (n) o[id] = n; else delete o[id]; LS.set(this.rk(t), JSON.stringify(o)); this.dirty = 1; },
    any: function () { var me = this; return ["gh", "ch", "go", "gs", "gr"].some(function (k) { return me.mine(k); }); },
    // movies and series: moved and hidden the same way; a group the provider adds later comes hidden, at the end
    vk: function (k, series) { return k + (series ? "_s_" : "_v_") + pn(); },
    vHid: function (series) { return LS.obj(this.vk("vh", series), []); },
    vSet: function (k, series, v) { LS.set(this.vk(k, series), JSON.stringify(v)); },
    vod: function (series, cats, all) {
      var me = this, o = LS.obj(me.vk("vo", series), []), pos = setOf(o), seen = LS.obj(me.vk("vk", series), null), late = LS.obj(me.vk("vl", series), []), hid = me.vHid(series), nm = me.names(series ? 2 : 1), ids = cats.map(idOf), sn, fresh, out;
      if (cats.length > 3) {
        if (!seen) me.vSet("vk", series, ids);
        else {
          sn = setOf(seen); fresh = ids.filter(function (v) { return !sn[v] && !pos[v]; });
          if (fresh.length) { me.vSet("vk", series, seen.concat(fresh)); hid = hid.concat(fresh); me.vSet("vh", series, hid); if (!o.length) { late = late.concat(fresh); me.vSet("vl", series, late); } }
        }
        if (o.length) { fresh = ids.filter(function (v) { return !pos[v]; }); if (fresh.length) { o = o.concat(fresh); me.vSet("vo", series, o); hid = hid.concat(fresh); me.vSet("vh", series, hid); } }
      }
      if (!o.length && late.length) { sn = setOf(late); out = cats.filter(function (c) { return !sn[c.id]; }).concat(inOrder(cats.filter(function (c) { return sn[c.id]; }), late, idOf)); }
      else out = inOrder(cats, o, idOf);
      out = out.map(function (c) { return nm[c.id] ? { id: c.id, name: nm[c.id] } : c; });
      if (all) return out; sn = setOf(hid); return out.filter(function (c) { return !sn[c.id]; });
    },
    saveVod: function (series, now) { var h = setOf(this.vHid(series)); this.vSet("vo", series, keep(now, LS.obj(this.vk("vo", series), []), function (id) { return !h[id]; })); },
    reset: function () {
      var me = this; ["gh", "ch", "go", "gs", "gr", "gsn"].forEach(function (k) { LS.del(k + "_" + pn()); }); wipe("co_" + pn() + "_");
      [true, false].forEach(function (v) { ["vh", "vo", "vl", "vr"].forEach(function (k) { LS.del(me.vk(k, v)); }); }); this.dirty = 1; this.read();
    },
    /** every group, the hidden ones too, in the viewer's order */
    all: function () { var nm = this.names(0); return inOrder(this.raw, this.whole(), idOf).map(function (g) { return { id: g.id, name: nm[g.id] || g.name, was: g.name, n: g.n, g: g }; }); },
    /** the channels of any group, the hidden ones too, in the viewer's order */
    chans: function (g) {
      var a = g.ch, R = st.raw;
      if (!a) { a = []; [R.h, R.f].forEach(function (h) { ((h || {}).streams || []).forEach(function (x) { if (String(x.category_id) === g.id) a.push({ id: Number(x.stream_id), name: noAR(tidy(x.name)) }); }); }); }
      return inOrder(a.slice(0), this.chanOrder(g.id), idOf);
    }
  };
  /** the lists made again from what is already here, after the viewer changed something (no network) */
  function again(cb) { var R = st.raw; Arr.dirty = 0; if (R && R.c && R.s) try { arrange(R.c, R.s, R.d, R.h, R.f, cb || true); } catch (e) { } }

  // ------------------------------------------------------------------ a place for what is too big for localStorage
  var DB = {
    open: function (cb) {
      var me = this, over = 0; function end(d) { if (!over) { over = 1; me.d = d; cb(d); } }
      if (me.d) { cb(me.d); return; } setTimeout(function () { end(null); }, 2500);
      try { var r = W.indexedDB.open("saudi", 1); r.onupgradeneeded = function () { r.result.createObjectStore("kv"); }; r.onsuccess = function () { end(r.result); }; r.onerror = function () { end(null); }; } catch (e) { end(null); }
    },
    get: function (k, cb) { this.open(function (d) { if (!d) { cb(null); return; } try { var q = d.transaction("kv").objectStore("kv").get(k); q.onsuccess = function () { cb(q.result || null); }; q.onerror = function () { cb(null); }; } catch (e) { cb(null); } }); },
    keys: function (cb) { this.open(function (d) { if (d) try { var a = [], q = d.transaction("kv").objectStore("kv").openCursor(); q.onsuccess = function () { var c = q.result; if (c) { a.push(String(c.key)); c["continue"](); } else cb(a); }; } catch (e) { } }); },
    del: function (k) { this.open(function (d) { if (d) try { d.transaction("kv", "readwrite").objectStore("kv")["delete"](k); } catch (e) { } }); },
    set: function (k, v) { this.open(function (d) { if (d) try { d.transaction("kv", "readwrite").objectStore("kv").put(v, k); } catch (e) { } }); }
  };

  /** old things let go, by itself once a day (as on Android) and from Settings: guides, lists of films, notes, and what
   *  belongs to a playlist this TV no longer has. The pictures are kept by the TV itself, which clears them on its own */
  function tidyUp(force) {
    var now = Date.now(), mine = {}, kill = [], m; if (!force && now - (Number(LS.get("tidy_t")) || 0) < 86400000 || !st.lists.length) return; LS.set("tidy_t", String(now));
    st.lists.forEach(function (p) { mine[p.name] = 1; });
    RS.keys().forEach(function (k) { m = /^(?:ng_t|ng_o|ng_origin|hist|way|zap|group|vcat|vt|vc|vat|wide|wnew)_([a-z0-9]+)(?:_[ms])?$/.exec(k.replace(UID, "")); if (/^err_/.test(k) || m && !mine[m[1]]) kill.push(k); });
    kill.forEach(RS.del); DB.keys(function (a) { a.forEach(function (q) { var w = /^(?:fresh|vl|kept|reel)_([a-z0-9]+)/.exec(q); if (w && !mine[w[1]]) DB.del(q); }); });
    if (cur !== "live" && cur !== "gd" && cur !== "find" && cur !== "film") { G.got = {}; G.n = 0; } if (cur !== "vod" && cur !== "info") V.items = {}; if (force) { Lib.old(); G.map = {}; kept = {}; keptN = 0; }
  }

  // ------------------------------------------------------------------ the provider's groups the playlist does not have
  // (as NewGroups.kt): the TV asks the provider itself for its whole list every 6 hours and at every Reload; a group with
  // channels the app does not have comes in at the END of the hidden ones, with a clean name and a flag. The relay is
  // only asked where the provider is: it sends a question it does not know on to it.
  var Fresh = {
    busy: 0,
    origin: function (cb) {
      var p = st.pl, o = LS.obj("ng_origin_" + pn(), null), x, t, over = 0; if (o && o.f === p.server && Date.now() - (o.t || 0) < 86400000) { cb(o.o); return; }
      function end(u) { if (over) return; over = 1; clearTimeout(t); var m = /^(https?:\/\/[^\/]+)\/player_api\.php/.exec(u || ""); if (m) LS.set("ng_origin_" + pn(), JSON.stringify({ o: m[1], f: p.server, t: Date.now() })); cb(m ? m[1] : ""); try { x.abort(); } catch (e) { } }
      try { x = new XMLHttpRequest(); x.open("GET", api("where"), true); x.onreadystatechange = function () { if (x.readyState >= 2 && x.status) end(x.responseURL); else if (x.readyState === 4) end(""); }; x.onerror = function () { end(""); }; t = setTimeout(function () { end(""); }, 20000); x.send(); } catch (e) { end(""); }
    },
    ask: function (o, action, cb) { var p = st.pl; getBig(o + "/player_api.php?username=" + encodeURIComponent(p.user) + "&password=" + encodeURIComponent(p.pass) + "&action=" + action, cb, function () { cb(null); }, 120000); },
    check: function (force) {
      var me = this, p = st.pl, R = st.raw, k = "ng_t_" + pn(); if (me.busy || !R || !R.s || R.s.length < 20) return;
      if (!force && Date.now() - (Number(LS.get(k)) || 0) < 6 * 3600000) return;
      if (!force && (WL.on || Date.now() - keyAt < 20000)) { clearTimeout(me.later); me.later = setTimeout(function () { me.check(); }, 10000); return; }
      me.busy = 1; me.origin(function (o) {
        if (!o || p !== st.pl) { me.busy = 0; return; }
        LS.set(k, Date.now());
        me.ask(o, "get_live_categories", function (c) { if (!c || !c.length || p !== st.pl) { me.busy = 0; return; } me.ask(o, "get_live_streams", function (l) { me.busy = 0; if (l && l.length && p === st.pl) try { me.take(c, l, force); } catch (e) { } }); });
      });
    },
    take: function (cats, live, told) {
      var R = st.raw, known = {}, names = {}, by = {}, order = [], hit = 0, n, kp = {}, was = LS.obj("ng_o_" + pn(), []), w = setOf(was), out = { cats: [], streams: [] }, sh = Arr.part("gs", Arr.def.shown), sn = LS.obj("gsn_" + pn(), []), pl = pn();
      function mark(v) { known[v.stream_id] = 1; }
      pieces([
        [R.s, mark], [(R.h || {}).streams || [], mark],
        function () {
          cats.forEach(function (v) { names[v.category_id] = String(v.category_name || ""); });
          // one of the device's own new groups the viewer showed keeps that by name, for when the playlist carries it itself
          sh.forEach(function (v) { if (v.indexOf("pv") === 0 && names[v.slice(2)]) { var q = nkey(groupName(names[v.slice(2)])); if (q.length >= 3 && sn.indexOf(q) < 0) sn.push(q); } }); if (sn.length) LS.set("gsn_" + pl, JSON.stringify(sn));
        },
        [live, function (x) {
          var id = Number(x.stream_id), n, c; if (!id) return; if (String(x.tv_archive) === "1") kp[id] = Number(x.tv_archive_duration) || 1; if (known[id]) { hit++; return; }
          n = String(x.name || ""); if (!n.replace(/\s/g, "") || /\u2736|\u22C6|^\s*#{3,}|#{3,}\s*$|^\s*[-=_]{4,}/.test(n)) return;
          c = String(x.category_id); if (/XXX|ADULT|\+18|18\+/i.test(names[c] || "")) return;
          if (!by[c]) { by[c] = []; order.push(c); } by[c].push([id, chan(n), x.stream_icon || ""]);
        }]
      ], function (e) {
        if (e || pn() !== pl || !hit && !order.length) return;   // an empty answer is trouble, not "nothing new"
        st.kept = { pl: pl, d: kp }; DB.set("kept_" + pl, kp);
        // the groups keep the places they had; one the provider adds goes to the end
        n = order.filter(function (v) { return !w[v]; }); order = was.filter(function (v) { return by[v]; }).concat(n); LS.set("ng_o_" + pl, JSON.stringify(was.concat(n)));
        order.forEach(function (v) { out.cats.push({ category_id: "pv" + v, category_name: groupName(names[v] || "Other") }); by[v].forEach(function (q) { out.streams.push({ stream_id: q[0], name: q[1], stream_icon: q[2], category_id: "pv" + v }); }); });
        if (JSON.stringify(out) === JSON.stringify(R.f || {})) return;
        R.f = out; DB.set("fresh_" + pl, out); again(function () { }); if (told && n.length) toast(n.length + " new group" + (n.length > 1 ? "s" : "") + " in Hidden", 4000);
      });
    }
  };
  /** "USA: FUBO [PPV EVENTS]" -> the flag, "| FUBO PPV", like the groups above it */
  function groupName(raw) {
    var t = String(raw).replace(/[\u24E7\u00A7\u272A\u2605\u2606]/g, " ").replace(/\s+/g, " ").replace(/^ | $/g, ""), flag = "", m = /^\|?\s*([A-Za-z]{2,3})\s*[:|]\s*(.+)$/.exec(t), iso, u, i;
    if (m) { iso = { USA: "US", UK: "GB", EN: "GB", UAE: "AE", KSA: "SA" }[m[1].toUpperCase()] || m[1].toUpperCase(); if (iso.length === 2 && m[1].toUpperCase() !== "AR") flag = str(0x1F1E6 + iso.charCodeAt(0) - 65) + str(0x1F1E6 + iso.charCodeAt(1) - 65); t = m[2]; }
    t = t.replace(/\[\s*PPV\s*EVENTS?\s*]/i, " PPV ").replace(/\[\s*(\d{3,4}p|4K|UHD|FHD|HD|SD|HEVC|RAW|\d{2}\s*FPS)\s*]/ig, " ").replace(/[\[\]]/g, " ").replace(/\s+/g, " ").replace(/^ | $/g, "");
    if (!flag) { u = t.toUpperCase(); for (i = 0; i < HINT.length && !flag; i++) if (HINT[i][0].test(u)) flag = HINT[i][1]; }
    return (flag || "\uD83C\uDF10") + " | " + t.replace(/\bBEIN\b/, "beIN");
  }
  var HINT = [[/JORDAN|ROYA/, "\uD83C\uDDEF\uD83C\uDDF4"], [/LEBAN/, "\uD83C\uDDF1\uD83C\uDDE7"], [/EGYPT/, "\uD83C\uDDEA\uD83C\uDDEC"], [/IRAQ/, "\uD83C\uDDEE\uD83C\uDDF6"], [/SYRIA/, "\uD83C\uDDF8\uD83C\uDDFE"], [/QATAR|BEIN|ALKASS/, "\uD83C\uDDF6\uD83C\uDDE6"], [/UAE|EMIRAT|DUBAI|ABU DHABI/, "\uD83C\uDDE6\uD83C\uDDEA"],
    [/SAUDI|KSA|MBC|SHAHID|\bSTC\b|\bSSC\b|ROTANA/, "\uD83C\uDDF8\uD83C\uDDE6"], [/KUWAIT/, "\uD83C\uDDF0\uD83C\uDDFC"], [/PALESTIN/, "\uD83C\uDDF5\uD83C\uDDF8"], [/MOROC|MAROC/, "\uD83C\uDDF2\uD83C\uDDE6"], [/OSN|NETFLIX|SHOOF|DISNEY|PRIME/, "\uD83D\uDD18"], [/NEWS|\u0623\u062E\u0628\u0627\u0631|\u0627\u062E\u0628\u0627\u0631/, "\uD83D\uDCF0"],
    [/KIDS|CARTOON|\u0623\u0637\u0641\u0627\u0644/, "\uD83E\uDDF8"], [/QURAN|ISLAM|\u0642\u0631\u0622\u0646/, "\uD83D\uDD4C"], [/MOVIE|CINEMA|\u0627\u0641\u0644\u0627\u0645|\u0623\u0641\u0644\u0627\u0645/, "\uD83C\uDFAC"], [/PPV|UFC|BOXING|FIGHT|EVENT/, "\uD83D\uDD25"], [/SPORT|SOCCER|FOOTBALL|LEAGUE|\u0631\u064A\u0627\u0636/, "\u26BD"]];
  function chan(n) { return n.replace(/[\u24E7\u00A7]/g, "").replace(/\s*\[(\d{3,4}p|4K|UHD|FHD|HD|SD)]\s*$/i, "").replace(/\s+/g, " ").replace(/^ | $/g, ""); }

  // ------------------------------------------------------------------ the match screens, prayer times and Ain FM
  // (owner, 27 Dec 2026: "whatever playlist is on, when I put the listings in Favorites they must show in Favorites"):
  // read with the lists, under the same numbers as on Android, so a favorite of one is a favorite on every device
  function screensUrl() { var z = -new Date().getTimezoneOffset() / 60; return RAW + (z >= 2 && z <= 5 ? "ai_sports_dashboard_dubai.m3u" : "ai_sports_dashboard.m3u") + "?t=" + Math.floor(Date.now() / 600000); }
  function screens(t) {
    var g = { id: "sports", name: "\u26BD Sports today", ch: [] }, n = "", lg = "", k = 0; if (!t) return;
    t.split("\n").forEach(function (l) { if (l.indexOf("#EXTINF") === 0) { n = l.slice(l.lastIndexOf(",") + 1); lg = (/tvg-logo="([^"]*)"/.exec(l) || [])[1] || ""; } else if (/^http/.test(l) && n) { k++; g.ch.push({ id: -k, num: k, name: tidy(n).replace(/\s*\u00B7\s*\u0628\u062A\u0648\u0642\u064A\u062A \u0627\u0644\u0625\u0645\u0627\u0631\u0627\u062A$/, ""), logo: lg, g: "sports", url: l.replace(/\s+$/, "") }); n = ""; } });
    if (!g.ch.length) return; st.scr = g; st.scrBy = {}; g.ch.forEach(function (c) { st.scrBy[c.id] = c; });
  }
  // (owner, 28 Dec 2026: "a nice logo for all the channels of the Quran group", "without AR:, all of them"): the groups this
  // TV found at the provider by itself get them here; the playlists' own come with them already (quran_logos.py)
  function noAR(n) { var o = String(n).replace(/^\s*\|?\s*AR\s*(?:[|:\u258E]|-(?=\s))\s*\|?\s*/, ""); return o.length > 1 ? o : n; }
  function quranPic(name, group, have) {
    var g = flat(group).toUpperCase(), q = /QURAN|\u0642\u0631\u0622\u0646|\u0627\u0644\u0642\u0631\u0627\u0646/.test(g), n, i; if (!q && !/ISLAM|\u0625\u0633\u0644\u0627\u0645|\u0627\u0633\u0644\u0627\u0645/.test(g) || /\/logos\/quran\//.test(have) || !st.qr) return have;
    n = flat(name).toUpperCase(); if (n.charAt(0) === "#") return have;
    for (i = 0; i < st.qr.length; i++) if (st.qr[i][1].test(n) && (q || st.qr[i][0] !== "tafsir")) return RAW + "logos/quran/" + st.qr[i][0] + ".webp";
    return q || !have && /QURAN|\u0642\u0631\u0622\u0646|\u0627\u0644\u0642\u0631\u0627\u0646/.test(n) ? RAW + "logos/quran/quran.webp" : have;
  }
  /** any channel by its number: the playlist's, or one of the screens */
  function byAny(i) { return (st.byId || {})[i] || (st.scrBy || {})[i]; }
  /** the last channels that were opened, newest first */
  function hist() { var a = LS.obj("hist_" + pn(), []); return Who.kid() ? a.filter(function (i) { return Who.may(byAny(i)); }) : a; }
  function seen(c) { var a = hist().filter(function (i) { return i !== c.id; }); a.unshift(c.id); LS.set("hist_" + pn(), JSON.stringify(a.slice(0, 9))); }

  // ------------------------------------------------------------------ the channels, in the same order as on Android
  var loading = null;
  function load(ok, bad) {
    var then = ok; ok = function () { Who.ready(then); };
    if (st.groups) { if (Arr.dirty) again(); ok(); return; }
    if (loading) { loading.push([ok, bad]); return; }
    loading = [[ok, bad]];
    var p = st.pl, left = 7, R = {}, dir = RAW + "xtream/" + encodeURIComponent(p.name) + "/";
    function done() {
      if (--left) return;
      if (p !== st.pl || !(R.c && R.s && R.s.length)) { end(false); return; }
      arrange(R.c, R.s, R.d, R.h, R.f, function (e) {
        if (e) { R.e = "list: " + e.message; st.groups = null; } else if (p === st.pl) { st.raw = R; Arr.dirty = 0; setTimeout(function () { Fresh.check(Fresh.now); Fresh.now = 0; }, Fresh.now ? 300 : 9000); }
        end(!e && p === st.pl && st.groups && st.groups.length > 0);
      });
    }
    function end(good) {
      var l = loading, i; loading = null; if (p !== st.pl) { for (i = 0; i < l.length; i++) load(l[i][0], l[i][1]); return; }
      for (i = 0; i < l.length; i++) if (good) l[i][0](); else if (l[i][1]) l[i][1](R.e || "no channels");
    }
    function own(action, file, k) {
      function raw(why) { if (!p.name) { R.e = why; done(); return; } getBig(dir + file, function (v) { R[k] = v; done(); }, function (e) { R.e = why || e; done(); }, 40000); }
      getBig(api(action), function (v) { if (v && v.length) { R[k] = v; done(); } else raw("empty list"); }, raw, 40000);
    }
    DB.get("fresh_" + pn(), function (v) { R.f = v; done(); }); (function (n) { DB.get("kept_" + n, function (v) { if (v && pn() === n) st.kept = { pl: n, d: v }; else if (!v) LS.del("ng_t_" + n); }); })(pn());
    req("GET", screensUrl(), null, function (t) { screens(t); done(); }, done, 15000, true);
    if (st.qr) done(); else get(RAW + "logos/quran/table.json", function (v) { try { st.qr = v.map(function (x) { return [x[0], new RegExp(x[1])]; }); } catch (e) { } done(); }, done, 12000);
    own("get_live_categories", "live_categories.json", "c"); own("get_live_streams", "live_streams.json", "s");
    if (p.name) { get(dir + "owner_arrange.json", function (v) { R.d = v; done(); }, done, 20000); getBig(dir + "hidden_live.json", function (v) { R.h = v; done(); }, done, 40000); } else { done(); done(); }
  }
  var EVENT = /^(?!.*24\/7).*(PPV|PAY PER VIEW|EVENT|PACKAGE|ESPN\+|TSN\+|SN\+|PEACOCK|PARAMOUNT|CUP GAMES|NFL SPORTS|\u1D18\u1D18\u1D20|\u1D07\u1D20\u1D07\u0274\u1D1B|NBA PASS|DAZN|STAN\b|SOCCER|\bNBA\b|\bNFL\b|\bNHL\b|\bMLB\b|\bNCAA|MAX ESPN|\bFLO\b|FLOSPORT)/i;
  // (owner, 27 Dec 2026: "the official logos": Roya's, NBC's or OSN's channels showed name tiles because they share one
  // picture) a picture several channels share is a stand-in only when they are not one brand and it is not a known logo
  var STAND = /\/logos\/gen\/|\/logos\/(?:shoofmax|quran|azkar|sunnah)\.png/, REAL = /\/tv-logo\/tv-logos\/|\/Unified-MENA-EPG\/main\/logos\//, LOOP = /shoof|noor\s*play|solo\s*sport|on\s*demand|mozaik/i;
  function brand(names) {
    var n = {}, w, most = 0; names.forEach(function (t) { var o = {}; t.split(/[^a-z0-9\u0600-\u06ff+&']+/).forEach(function (q) { if (q.length > 1 && !/^(?:the|al|tv|news|live|sports?|channel|event|movies?|cinema|plus|east|west|hd|usa?|uk|city|new|los|san|st)$/.test(q)) o[q] = 1; }); for (w in o) n[w] = (n[w] || 0) + 1; });
    for (w in n) most = Math.max(most, n[w]); return most >= names.length * .7;
  }
  /** "done" is called when it is ready (the work is done in pieces); true: everything at once, now */
  function arrange(cats, streams, def, hid, more2, done) {
    var map = {}, order = [], extras = [], all = [], ids = {}, dh = {}, mine = {}, shut = {}, use = {}, gen = {}, more = 0, pl = st.pl, names, none = []; hid = hid || {}; more2 = more2 || {};
    // the provider's groups that come hidden (the playlist's own file, then those this TV found itself): the channels are
    // only made for the ones that are shown
    function addCat(v) { var q = String(v.category_id), g; if (map[q]) return; g = map[q] = { id: q, name: String(v.category_name || ""), ch: [], n: 0 }; dh[q] = 1; Arr.name[q] = g.name; order.push(g); }
    function addHid(v) {
      var n = Number(v.stream_id), o = map[v.category_id], c; more++; if (!o || !n || ids[n]) return;
      if (dh[o.id]) { if (shut[o.id] == null) shut[o.id] = Arr.isHidden(o.id) ? 1 : 0; o.n++; if (shut[o.id]) return; }
      c = { id: n, num: all.length + more, name: noAR(tidy(v.name)), logo: quranPic(v.name, o.name, v.stream_icon || ""), g: o.id, url: v.url || "" }; ids[n] = c; o.ch.push(c);
    }
    pieces([
      function () { Arr.def = def || {}; Arr.dh = dh; Arr.name = {}; Arr.read(); names = Arr.names(0); },
      [cats, function (v) {
        var id = String(v.category_id), nm = String(v.category_name || "").replace(/^\s+|\s+$/g, ""), ex = /^91\d\d$/.test(id), g; if (!id || map[id]) return;
        g = { id: ex ? "px" + (hash(nm) >>> 0).toString(16) : id, name: nm, ch: [] }; map[id] = g; (ex ? extras : order).push(g);
      }],
      [streams, function (x) {
        var k = Number(x.stream_id), g, c; if (!k || ids[k]) return; g = map[x.category_id]; if (!g) { g = map[x.category_id] = { id: String(x.category_id), name: x.category_name || "Other", ch: [] }; order.push(g); }
        c = { id: k, num: Number(x.num) || all.length + 1, name: tidy(x.name), logo: x.stream_icon || "", g: g.id, url: "" }; ids[k] = c; all.push(c); g.ch.push(c);
      }],
      // event channels in the order of their slots, the group's own numbers given out again
      [function () { return Object.keys(map); }, function (k) {
        var g = map[k], slot, nums; if (g.ch.length < 2 || !(g.id.indexOf("px") === 0 || EVENT.test(g.name))) return;
        slot = g.ch.map(function (v, n) { var m = /\d+/.exec(v.name); return { c: v, s: m ? Number(m[0]) : 1e12, i: n, k: !!m }; }); if (slot.filter(function (v) { return v.k; }).length * 2 < slot.length) return;
        nums = g.ch.map(function (v) { return v.num; }).sort(function (a, b) { return a - b; }); slot.sort(function (a, b) { return a.s - b.s || a.i - b.i; }); g.ch = slot.map(function (v, n) { v.c.num = nums[n]; return v.c; });
      }],
      function () { for (var k in map) mine[map[k].id] = Arr.name[map[k].id] = map[k].name; },
      [hid.cats || none, addCat], [hid.streams || none, addHid], [more2.cats || none, addCat], [more2.streams || none, addHid],
      function () { extras.forEach(function (e) { order.push(e); dh[e.id] = 1; }); },
      [hid.copies || none, function (v) { var a = ids[v.stream_id], b = map[v.category_id]; if (a && b && b.ch.indexOf(a) < 0) b.ch.splice(clamp((Number(v.pos) || 1) - 1, 0, b.ch.length), 0, a); }],
      // every group as it came, for the arranging screen; then the viewer's order (else the owner's): a group nobody moved
      // keeps its place among the others
      function () {
        order = order.filter(function (v) { return v.ch.length || v.n; }); Arr.raw = order.map(function (v) { return { id: v.id, name: v.name, n: v.ch.length || v.n, ch: shut[v.id] ? null : v.ch }; });
        order = inOrder(order, Arr.whole(), idOf).filter(function (v) { return v.ch.length && !Arr.isHidden(v.id); });
      },
      [function () { return order; }, function (v) { v.ch = inOrder(v.ch, Arr.chanOrder(v.id), idOf).filter(function (q) { return !Arr.hc[q.id]; }); if (names[v.id]) v.name = names[v.id]; }],
      function () { order = order.filter(function (v) { return v.ch.length; }); },
      [hid.copies || none, function (v) {
        if (!v.before) return;
        order.forEach(function (o) {
          if (o.id !== String(v.category_id) || Arr.ownChan(o.id) || (Arr.def.channel_order || {})[o.id]) return;
          var a = -1, b = -1; o.ch.forEach(function (q, n) { if (q.id === Number(v.stream_id)) a = n; }); if (a < 0) return;
          var m = o.ch.splice(a, 1)[0]; o.ch.forEach(function (q, n) { if (q.id === Number(v.before)) b = n; }); o.ch.splice(b < 0 ? a : b, 0, m);
        });
      }],
      // a picture that stands for many different channels is nobody's logo: those get the name tile
      [function () { var a = []; order.forEach(function (v) { v.ch.forEach(function (q) { if (q.logo) a.push(q); }); }); return a; }, function (q) { var b = short(q.name).toLowerCase().replace(/[0-9]+/g, "").replace(/\s+/g, " "); (use[q.logo] = use[q.logo] || {})[b] = 1; }],
      [function () { return Object.keys(use); }, function (k) { var x = Object.keys(use[k]); if (x.length >= 3 && (STAND.test(k) || !REAL.test(k) && !brand(x))) gen[k] = 1; }],
      function () {
        order.forEach(function (v) { if (LOOP.test(flat(v.name))) v.ch.forEach(function (q) { q.tile = 1; }); });
        if (pl === st.pl) { st.generic = gen; st.groups = order; st.all = all; st.byId = ids; st.cur = null; }
      }
    ], done);
  }
  // ------------------------------------------------------------------ what the viewer keeps
  // favorites, Continue watching, where each film was left and what was watched to the end (owner, 27 Dec 2026: "why no
  // favorites for movies and series, and nothing to take one off Continue watching"): under the same names and in the
  // same form as on Android, so the devices of one customer share them (Sync, below)
  /** in the order the viewer put them in (owner, 28 Dec 2026: "I cannot change their order?"); a new one goes to the end */
  function favs() { var a = LS.obj("favorites", []), o = LS.obj("favs_order", []), h = setOf(a), k = setOf(o); return o.length ? o.filter(function (v) { return h[v]; }).concat(a.filter(function (v) { return !k[v]; })) : a; }
  function isFav(id) { return favs().indexOf(String(id)) >= 0; }
  function flip(c) {
    if (c.ext) { toast("This channel is from " + c.ext); return false; }
    var a = favs(), k = String(c.id), i = a.indexOf(k); if (i >= 0) a.splice(i, 1); else a.push(k);
    LS.set("favorites", JSON.stringify(a)); if (LS.get("favs_order")) LS.set("favs_order", JSON.stringify(a)); Sync.soon(2000); toast(i >= 0 ? "Removed from Favorites" : "\u2605 Added to Favorites"); return i < 0;
  }
  function vfk(series) { return (series ? "vfav_s_" : "vfav_m_") + pn(); }
  function isVfav(series, id) { return LS.obj(vfk(series), []).some(function (y) { return Number(y.id) === id; }); }
  function flipV(series, x) {
    var a = LS.obj(vfk(series), []), b = a.filter(function (y) { return Number(y.id) !== x.id; }), add = b.length === a.length;
    if (add) b.unshift({ id: x.id, n: String(x.n), p: x.p || "", e: series ? "" : x.ext || "", r: String(x.r || "") });
    LS.set(vfk(series), JSON.stringify(b)); Sync.soon(2000); toast(add ? "\u2605 Added to Favorites" : "Removed from Favorites"); return add;
  }
  function at(k) { return Number(LS.get("pos_" + pn() + "_" + k)) || 0; }
  function done(k) { return LS.get("done_" + pn() + "_" + k) === "1"; }
  function mark(k, yes) { LS.del("pos_" + pn() + "_" + k); if (yes) LS.set("done_" + pn() + "_" + k, "1"); else LS.del("done_" + pn() + "_" + k); }
  /** Continue watching: [{k: m<movie> / e<episode>, t: title, p: poster, u: link, pos, dur, s: series, n: the next episodes, at}] */
  function places() {
    var out = []; LS.obj("resume_" + pn(), []).forEach(function (x) {
      if (!x || !x.k) return; var e = String(x.k).charAt(0) === "e", s = Number(x.s) || 0;
      for (var i = 0; e && i < out.length; i++) { var o = out[i], os = Number(o.s) || 0; if (String(o.k).charAt(0) === "e" && o.k !== x.k && (s && os ? s === os : x.p && o.p === x.p)) return; }
      out.push(x);
    }); return out;
  }
  function setPlaces(l) { LS.set("resume_" + pn(), JSON.stringify(l.slice(0, 30))); }
  function placeOf(k) { var l = places(); for (var i = 0; i < l.length; i++) if (l[i].k === k) return l[i]; return null; }
  function ofSeries(id) { var l = places(); for (var i = 0; i < l.length; i++) if (Number(l[i].s) === id && String(l[i].k).charAt(0) === "e") return l[i]; return null; }
  function forget(k) { LS.del("pos_" + pn() + "_" + k); setPlaces(places().filter(function (y) { return y.k !== k; })); Sync.soon(2000); }
  /** "Mark watched" from Continue watching: a movie leaves, an episode makes room for the next one */
  function finish(k) {
    mark(k, true); if (!placeOf(k)) { Sync.soon(2000); return; }
    setPlaces(places().map(function (y) {
      if (y.k !== k) return y; if (k.charAt(0) === "m") return null;
      var n = y.n && y.n[0]; if (!n) { y.fin = true; y.pos = 0; return y; }
      return { k: n[2], t: n[1], p: y.p || "", u: n[0], pos: 0, dur: 0, n: y.n.slice(1), s: y.s, at: Date.now() };
    }).filter(function (y) { return !!y; })); Sync.soon(2000);
  }
  function extOf(u) { return (/\.(\w{2,4})(?:$|\?)/.exec(u || "") || [])[1] || "mp4"; }
  function vodUrl(kind, id, ext) { var p = st.pl; return p.server + "/" + kind + "/" + encodeURIComponent(p.user) + "/" + encodeURIComponent(p.pass) + "/" + id + "." + ext; }
  /** what versions 1.0 and 1.1 kept under names of their own */
  function moveOld() {
    var ks = RS.keys();
    ks.forEach(function (k) {
      if (/^fav_/.test(k)) { var a = favs(); LS.obj(k, []).forEach(function (x) { if (x > 0 && a.indexOf(String(x)) < 0) a.push(String(x)); }); LS.set("favorites", JSON.stringify(a)); LS.del(k); }
      else if (/^(dur_|skip_)/.test(k)) LS.del(k);
      var m = /^resume_(.+)_(m|s)$/.exec(k); if (!m) return;
      var to = "resume_" + m[1], l = LS.obj(to, []); LS.obj(k, []).forEach(function (y) { l.push({ k: y.k, t: String(y.n).replace("  \u00B7  S", " \u00B7 S"), p: y.p || "", u: "", pos: Number(LS.get("pos_" + m[1] + "_" + y.k)) || 0, dur: 0, s: Number(y.sid) || 0, at: Date.now() }); });
      LS.set(to, JSON.stringify(l)); LS.del(k);
    });
  }

  // ------------------------------------------------------------------ the devices of one customer share it
  // the same exchange as Android's Sync.kt (/api/sync2): each favorite, each title in Continue watching, each place and
  // each "watched" travels on its own with the time it changed; the newest change wins, a removal included
  var Sync = (function () {
    var timer = 0, due = 0, busy = false, last = 0, tries = 0, alone = false, note = "not yet";
    function bare(k) { return k.replace(UID, ""); }   // without the name of the person it belongs to
    function isFavs(k) { return bare(k) === "favorites"; }
    function shared(k) { return k === "profiles" || isFavs(k) || /^(vfav_[ms]_|resume_|pos_|done_)/.test(bare(k)); }
    function isList(k) { return k === "profiles" || /^(vfav_|resume_)/.test(bare(k)); }
    function meta() { return RS.obj("sync_meta", {}); }
    function fp(s) { return (hash(s) >>> 0).toString(36) + "." + s.length; }
    function out(o) { return JSON.stringify(o).replace(/\//g, "\\/"); }   // written exactly as Android writes it: the same item is never taken for a changed one
    function base(vk) { var i = vk.indexOf("#"); return i < 0 ? vk : vk.slice(0, i); }
    function items(k) {
      var o = {}, v = RS.get(k); if (v == null) return o;
      if (isFavs(k)) RS.obj(k, []).forEach(function (i) { o[k + "#" + i] = "1"; });
      else if (isList(k)) RS.obj(k, []).forEach(function (y) { var id = bare(k).charAt(0) === "r" ? y.k : y.id; if (id != null && id !== "" && !o[k + "#" + id]) o[k + "#" + id] = out(y); });
      else if (bare(k).charAt(0) === "p") o[k] = '{"t":"l","v":' + (Number(v) || 0) + "}"; else if (v === "1") o[k] = '{"t":"b","v":true}';
      return o;
    }
    /** what changed here since the last time gets its time */
    function scan(m, now) {
      var seen = {}, bad = {}, vk; RS.keys().forEach(function (k) { if (!shared(k)) return; if ((isFavs(k) || isList(k)) && !RS.obj(k, null)) { bad[k] = 1; return; } var o = items(k), q, h; for (q in o) { seen[q] = 1; h = fp(o[q]); if (!m[q] || m[q][1] !== h) m[q] = [now, h, 1]; } });
      for (vk in m) if (vk.charAt(0) !== "~" && !seen[vk] && m[vk][1] && !bad[base(vk)]) m[vk] = [now, "", 1];
    }
    function take(rows, m) {
      var got = {}, old = {}, any = false;
      function undo(ch) { for (var vk in ch) if (old[vk]) m[vk] = old[vk]; else delete m[vk]; }   // no room on this TV: what was not kept is not known here either
      rows.forEach(function (r) {
        var vk = String(r.k || ""), b = base(vk), v = r.v == null ? null : String(r.v), t = Number(r.t) || 0, o = m[vk]; if (!vk || !shared(b)) return;
        if (v != null && !isFavs(b)) { try { v = isList(b) ? out(JSON.parse(v)) : v; } catch (e) { return; } }
        if (o && t <= o[0]) return; if (!o && v == null) { m[vk] = [t, "", 0]; return; }
        old[vk] = o; m[vk] = [t, v == null ? "" : fp(v), 0]; (got[b] = got[b] || {})[vk] = v; any = true;
      });
      Object.keys(got).forEach(function (b) {
        var ch = got[b], v, cur, ks, ix = {};
        if (!isFavs(b) && !isList(b)) { v = ch[b]; try { v = v == null ? null : JSON.parse(v).v; } catch (e) { return; } if (v == null || v === false) RS.del(b); else if (!RS.set(b, v === true ? "1" : String(v))) undo(ch); return; }
        cur = items(b); Object.keys(ch).forEach(function (vk) { if (ch[vk] == null) delete cur[vk]; else cur[vk] = ch[vk]; });
        ks = Object.keys(cur); ks.forEach(function (k, i) { ix[k] = i; }); ks.sort(function (p, q) { return (m[q] || [0])[0] - (m[p] || [0])[0] || ix[p] - ix[q]; });
        if (!RS.set(b, isFavs(b) ? JSON.stringify(ks.map(function (k) { return k.slice(b.length + 1); })) : "[" + ks.map(function (k) { return cur[k]; }).join(",") + "]")) undo(ch);
      });
      return any;
    }
    function run() {
      if (busy || Date.now() - last < 3000) { soon(3000); return; } if (!st.lists.length) return;
      busy = true; last = Date.now(); var m = meta(), now = last, c = {}, vals = {}, news = false, sent = 0; Object.keys(m).forEach(function (k) { if (k.charAt(0) !== "~" && !shared(base(k))) delete m[k]; });
      scan(m, m["~init"] ? now : 1); m["~init"] = 1;
      if (now - (m["~full"] || 0) > 86400000) { for (var k in m) if (/^(u[0-9a-z]+\.)?(vfav_|favorites|profiles)/.test(k) && !m[k][2]) m[k][2] = 1; m["~cursor"] = 0; m["~full"] = now; }
      var todo = Object.keys(m).filter(function (k) { return k.charAt(0) !== "~" && m[k][2]; }).sort(function (a, b) { var f = /^(u[0-9a-z]+\.)?(vfav_|favorites|profiles)/; return (f.test(b) ? 1 : 0) - (f.test(a) ? 1 : 0); }), since = m["~cursor"] || 0;
      RS.set("sync_meta", JSON.stringify(m));
      function val(vk) { var b = base(vk); if (!c[b]) { c[b] = 1; vals[b] = items(b); } return vals[b][vk]; }
      (function part() {
        var ks = todo.splice(0, 40), was = {}, list = ks.map(function (k) { was[k] = m[k][0] + "|" + m[k][1]; return { k: k, t: m[k][0], v: m[k][1] ? val(k) : null }; });
        req("POST", SITE + "/api/sync2", JSON.stringify({ code: code(), since: since > 0 ? since - 120000 : 0, items: list }), function (r) {
          var n = meta(); ks.forEach(function (k) { if (n[k] && n[k][0] + "|" + n[k][1] === was[k]) n[k][2] = 0; }); sent += ks.length;
          if (take((r && r.rows) || [], n)) news = true; since = (r && r.now) || since; if (!todo.length) n["~cursor"] = since;
          RS.set("sync_meta", JSON.stringify(n)); m = n; if (todo.length) { part(); return; }
          busy = false; tries = 0; alone = false; note = "OK  \u00B7  " + hma(Date.now() / 1000); if (news) pulled();
        }, function (e) {
          busy = false; alone = e === "HTTP 404"; note = alone ? "this TV has no customer name on the admin site" : "failed: " + e; if (!alone && tries++ < 5) soon(20000);
        }, 25000);
      })();
    }
    function soon(ms) { var t = Date.now() + ms; if (timer && due <= t) return; clearTimeout(timer); due = t; timer = setTimeout(function () { timer = 0; run(); }, ms); }
    return { soon: function (ms) { if (alone && ms < 60000) ms = 60000; soon(ms); }, again: function () { alone = false; soon(500); }, note: function () { return note; } };
  })();
  /** another device changed something: the screen shown now says so at once */
  function pulled() {
    I.du = null; if (cur === "who" && !menuOn()) drawWho(); if (cur === "home" && !menuOn()) { var hr = H.r; drawHome(); if (hr < 0 && Who.many()) { H.r = -1; litHome(); } } if (cur === "vod") relist(); else if (cur === "info") { buttons(); if (I.x.s) rowsDraw(); }
    else if (cur === "live" && L.g && !L.mv) { L.fav = {}; favs().forEach(function (i) { L.fav[i] = 1; }); if (L.g.id === "fav" && L.mode === "chans" && !L.full) { var c = L.list.at(); group(groupsNow()[0], c ? c.id : 0); } else L.list.draw(); }
  }

  // ------------------------------------------------------------------ the programme guide (the same files as on Android)
  var G = { map: {}, got: {}, n: 0, busy: 0, q: [] };
  function guide(c, cb) {
    var k = pn() + "/" + c.id, o = G.got[k], now = Date.now();
    if (o && o.list && now - o.t < (o.list.length ? 30 : 3) * 60000) { cb(o.list); return; }
    if (o && o.wait) { o.wait.push(cb); return; }
    if (G.n > 400) { G.got = {}; G.n = 0; }
    o = G.got[k] = { wait: [cb], t: now }; G.n++; G.q.push([c, o, pn()]); pump();
  }
  function pump() {
    while (G.busy < 3 && G.q.length) (function (j) {
      G.busy++;
      function end(l) { G.busy--; var w = j[1].wait; j[1].wait = null; j[1].t = Date.now(); j[1].list = l; for (var i = 0; i < w.length; i++) try { w[i](l); } catch (e) { } pump(); }
      var c = j[0], pl = j[2], b = c.id % 256, mk = pl + "/" + b;
      function file(m) {
        var f = m && m[c.id];
        if (!f) { get(st.pl && pn() === pl ? api("get_simple_data_table", "&stream_id=" + c.id) : "about:blank", function (v) { end(parse(v, c)); }, function () { end([]); }, 12000); return; }
        get(DATA + "epg/" + f + ".json", function (v) { end(parse(v, c)); }, function () { end([]); }, 15000);
      }
      if (c.id < 0) { end([]); return; }
      if (G.map[mk]) file(G.map[mk]); else get(DATA + "map/" + pl + "/" + b + ".json", function (m) { G.map[mk] = m; file(m); }, function () { file(null); }, 15000);
    })(G.q.shift());
  }
  function parse(v, c, back) {
    var a = (v && v.epg_listings) || [], t = Date.now() / 1000, out = [];
    for (var i = 0; i < a.length; i++) { var s = Number(a[i].start_timestamp), e = Number(a[i].stop_timestamp); if (s && e > t - (back || (Old.days(c) ? 10800 : 3600)) && s < t + 36 * 3600) out.push({ s: s, e: e, a: a[i].title, b: a[i].description }); }
    out.sort(function (x, y) { return x.s - y.s; });
    // a round-the-clock channel under another channel's name takes its own
    if (out.length && out.every(function (p) { return /^\s*(program\s*)?24\s*\/\s*7\s*$/i.test(text(p, "b")); })) {
      var n = {}; out.forEach(function (p) { n[text(p, "a")] = 1; }); if (Object.keys(n).length === 1) out.forEach(function (p) { p.at = short(c.name); });
    }
    return out;
  }
  function text(p, k) { if (p[k + "t"] == null) p[k + "t"] = b64(p[k] || ""); return p[k + "t"]; }
  function nowOf(l, t) { t = t || Date.now() / 1000; for (var i = 0; i < l.length; i++) if (l[i].s <= t && l[i].e > t) return i; return -1; }

  /** what a player tells goes to whoever has it at the moment (w.f): Samsung wants the listeners set before the start, and a
   *  channel that plays goes from the live page into Multiview and out of it as it is */
  function wires(w) {
    return {
      onbufferingstart: function () { w.f("wait"); }, onbufferingprogress: function () { w.f("load"); }, onbufferingcomplete: function () { w.f("go"); }, oncurrentplaytime: function (t) { w.f("time", Number(t)); },
      onstreamcompleted: function () { w.f("end"); }, onevent: function () { }, ondrmevent: function () { }, onsubtitlechange: function (d, t) { w.f("sub", d, t); }, onerror: function (e) { w.f("error", word(e)); }
    };
  }

  // ------------------------------------------------------------------ the player: the TV's own (AVPlay), else the browser's
  var Player = (function () {
    var patience = 0, av = null, v = null, hls = null, held = 0, goOn = null, run = 0, rect = [0, 0, 1920, 1080], cb = null, state = "none", live = false, wantAt = 0, mode = 0, lastT = 0, dogT = 0, lastPos = -1, au = null, snd = false, base = null, wire = null, low = 0;
    try { base = av = W.webapis && W.webapis.avplay ? W.webapis.avplay : null; } catch (e) { }
    function say(e, d, t) { if (cb) cb(e, d, t); }
    function place() {
      var o = D.getElementById("av") || v;
      if (o) { o.style.left = rect[0] + "px"; o.style.top = rect[1] + "px"; o.style.width = rect[2] + "px"; o.style.height = rect[3] + "px"; }
      if (av && !snd && state !== "none") { try { av.setDisplayRect(rect[0], rect[1], rect[2], rect[3]); } catch (e) { } }
    }
    function form() {
      if (av && !snd && state !== "none") { try { av.setDisplayMethod(["PLAYER_DISPLAY_MODE_LETTER_BOX", "PLAYER_DISPLAY_MODE_FULL_SCREEN", "PLAYER_DISPLAY_MODE_AUTO_ASPECT_RATIO"][mode]); } catch (e) { } }
      else if (v) v.style.objectFit = ["contain", "fill", "cover"][mode];
    }
    function saver(off) { try { var a = W.webapis.appcommon; a.setScreenSaver(off ? a.AppCommonScreenSaverState.SCREEN_SAVER_OFF : a.AppCommonScreenSaverState.SCREEN_SAVER_ON); } catch (e) { } }
    function dog() { clearInterval(dogT); lastT = Date.now(); dogT = setInterval(function () { if (state === "paused" || state === "none" || goOn) { lastT = Date.now(); return; } if (Date.now() - lastT > (live ? patience || 14000 : 30000)) { lastT = Date.now(); say("error", "no picture"); } }, 1000); }
    function tick(p) { if (p !== lastPos) { lastPos = p; patience = 0; lastT = Date.now(); say("time", p); } }
    function shut() {
      run++; clearInterval(dogT); lastPos = -1;
      if (av && state !== "none") { try { av.stop(); } catch (e) { } try { av.close(); } catch (e) { } }   // "none": it is closed, or Multiview has it
      if (hls) { try { hls.destroy(); } catch (e) { } hls = null; }
      if (v) { try { v.pause(); v.removeAttribute("src"); v.load(); } catch (e) { } }
      if (snd) { snd = false; try { au.pause(); au.removeAttribute("src"); au.load(); } catch (e) { } }
      state = "none";
    }
    function hears(me) { return function (e, d, t) { if (me !== run) return; if (e === "time") tick(d); else if (e === "load") lastT = Date.now(); else say(e, d, t); }; }
    return {
      kind: av ? "avplay" : "html",
      on: function (f) { cb = f; },
      rect: function (x, y, w, h) { rect = [x, y, w, h]; place(); },
      raw: function () { return av; }, base: function () { return base; }, hurry: function (ms) { patience = ms; },
      /** Multiview takes the channel that plays, player and all, and gives one back: nothing is started again */
      give: function () { var o = { av: av, wire: wire, low: low }; run++; clearInterval(dogT); lastPos = -1; state = "none"; held = 0; goOn = null; av = base; low = 0; return o; },
      take: function (o) { shut(); av = o.av; wire = o.wire; low = o.low; wire.f = hears(run); state = "playing"; live = true; held = 0; goOn = null; wantAt = 0; form(); dog(); saver(true); },
      mode: function (m) { if (m == null) return mode; mode = m; LS.set("resize", String(m)); form(); },
      state: function () { return state; },
      stop: function () { shut(); saver(false); }, awake: function (y) { saver(y); },
      /** a film held at its place goes on (or from its beginning) */
      release: function (zero) { held = 0; if (zero) wantAt = 0; var g = goOn; goOn = null; if (!g) return; if (zero && av) { try { av.seekTo(0, g, g); } catch (e) { g(); } } else { if (zero && v) try { v.currentTime = 0; } catch (e) { } g(); } },
      /** what the picture and the sound are: {v: {Width, Height, fourCC}, a: {fourCC, channels, language}} */
      info: function () { var o = {}; if (state !== "playing" && state !== "paused") return o; if (!av) { if (v && v.videoWidth) o.v = { Width: v.videoWidth, Height: v.videoHeight }; return o; } try { av.getCurrentStreamInfo().forEach(function (x) { var i = {}; try { i = JSON.parse(x.extra_info) || {}; } catch (e) { } if (x.type === "VIDEO") o.v = i; else if (x.type === "AUDIO") o.a = i; }); } catch (e) { } return o; },
      open: function (url, from, isLive, hold) {
        shut(); if (av !== base) { av = base; low = 0; } var me = run, self = this; if (WL.v) { filmOff(); if (!WL.on) S.wel.className = ""; state = "wait"; live = isLive; setTimeout(function () { if (me === run) self.open(url, from, isLive, hold); }, 300); return; }
         live = isLive; held = hold ? 1 : 0; goOn = null; wantAt = from || 0; state = "wait"; patience = 0; dog(); saver(true);
        if (url.indexOf("sound:") === 0) {   // sound only: the page's own player (the TV's refuses an endless MP3 inside a playlist)
          snd = true; if (!au) au = D.createElement("audio");
          au.ontimeupdate = function () { if (me === run && au.currentTime > 0) { state = au.paused ? "paused" : "playing"; tick(au.currentTime * 1000); } };
          au.onplaying = function () { if (me === run) { state = "playing"; say("go"); } }; au.onwaiting = function () { if (me === run) say("wait"); }; au.onended = function () { if (me === run) say("end"); };
          au.onerror = function () { if (me === run && au.error) say("error", "sound " + au.error.code); };
          au.src = url.slice(6); var q = au.play(); if (q && q["catch"]) q["catch"](function () { }); return;
        }
        if (av) {
          try {
            av.open(url); state = "wait";
            try { av.setStreamingProperty("USER_AGENT", UA); } catch (e) { }
            wire = { f: hears(me) }; av.setListener(wires(wire)); if (MV.eye.length) try { av.enableAudioStream(); } catch (e) { }   // Multiview may have left it without its sound
            place(); form();
            try { av.setTimeoutForBuffering(live ? 10 : 20); } catch (e) { }
            var sec = live ? Zap.buf() : Number(LS.get("set_buf")) || 0; if (sec) { try { av.setBufferingParam("PLAYER_BUFFER_FOR_PLAY", "PLAYER_BUFFER_SIZE_IN_SECOND", sec); } catch (e) { } try { av.setBufferingParam("PLAYER_BUFFER_FOR_RESUME", "PLAYER_BUFFER_SIZE_IN_SECOND", Math.max(4, sec)); } catch (e) { } }
            av.prepareAsync(function () {
              if (me !== run) return;
              function go() { if (me !== run) return; if (held) { goOn = go; return; } try { av.play(); state = "playing"; lastT = Date.now(); say("go"); } catch (e) { say("error", e.name || "play"); } }
              if (wantAt > 0) { try { av.seekTo(wantAt, go, go); } catch (e) { go(); } } else go();
            }, function (e) { if (me === run) say("error", String((e && (e.name || e.message)) || e || "prepare").replace("PLAYER_ERROR_", "").replace(/_/g, " ").toLowerCase()); });
          } catch (e) { setTimeout(function () { if (me === run) say("error", e.name || e.message || "open"); }, 0); }
          return;
        }
        if (!v) { v = D.createElement("video"); v.id = "hv"; v.setAttribute("playsinline", ""); var o = D.getElementById("av"); if (o) o.parentNode.removeChild(o); D.body.insertBefore(v, D.body.firstChild); place(); }
        form();
        v.ontimeupdate = function () { if (me === run && v.currentTime > 0) { state = v.paused ? "paused" : "playing"; tick(v.currentTime * 1000); } };
        v.onplaying = function () { if (me === run) { state = "playing"; say("go"); } };
        v.onwaiting = function () { if (me === run) say("wait"); }; v.onended = function () { if (me === run) say("end"); };
        v.onerror = function () { if (me === run && v.error) say("error", "media " + v.error.code); };
        v.onloadedmetadata = function () { if (wantAt > 0) try { v.currentTime = wantAt / 1000; } catch (e) { } };
        if (/\.m3u8(\?|$)/.test(url) && W.Hls && W.Hls.isSupported()) { hls = new W.Hls(); hls.on(W.Hls.Events.ERROR, function (e, d) { if (d.fatal && me === run) say("error", d.details); }); hls.loadSource(url); hls.attachMedia(v); }
        else v.src = url;
        function start() { if (me !== run) return; if (held) { goOn = start; return; } var pr = v.play(); if (pr && pr["catch"]) pr["catch"](function () { }); } start();
      },
      pause: function () { if (state !== "playing") return; try { if (snd) au.pause(); else if (av) av.pause(); else v.pause(); state = "paused"; } catch (e) { } },
      resume: function () { if (state !== "paused") return; try { if (snd) au.play(); else if (av) av.play(); else v.play(); state = "playing"; } catch (e) { } },
      pos: function () { if (snd || state !== "playing" && state !== "paused") return 0; try { return av ? av.getCurrentTime() : v ? v.currentTime * 1000 : 0; } catch (e) { return 0; } },
      dur: function () { if (snd || state !== "playing" && state !== "paused") return 0; try { var d = av ? av.getDuration() : v ? v.duration * 1000 : 0; return d > 0 && d < 1e9 ? d : 0; } catch (e) { return 0; } },
      seek: function (ms) { lastT = Date.now(); try { if (av) av.seekTo(Math.floor(ms), function () { }, function () { }); else v.currentTime = ms / 1000; } catch (e) { } },
      /** the sound and subtitle tracks: [{type, index, label, on}] */
      tracks: function (type) {
        if (!av) return [];
        try {
          var a = av.getTotalTrackInfo(), c = {}, out = []; try { av.getCurrentStreamInfo().forEach(function (x) { c[x.type] = x.index; }); } catch (e) { }
          a.forEach(function (x) { if (x.type !== type) return; var i = {}; try { i = JSON.parse(x.extra_info) || {}; } catch (e) { } out.push({ type: type, index: x.index, label: lang(i.language || i.track_lang) || (type === "AUDIO" ? "Sound " : "Subtitles ") + (out.length + 1), on: c[type] === x.index }); });
          return out;
        } catch (e) { return []; }
      },
      track: function (t) { try { av.setSelectTrack(t.type, t.index); } catch (e) { toast("This track cannot be chosen"); } },
      quiet: function (q) { try { av.setSilentSubtitle(q); } catch (e) { } }
    };
  })();

  var LANG = { ar: "Arabic", ara: "Arabic", en: "English", eng: "English", tr: "Turkish", tur: "Turkish", fr: "French", fre: "French", fra: "French", es: "Spanish", spa: "Spanish", de: "German", ger: "German", deu: "German", it: "Italian", ita: "Italian", pt: "Portuguese", por: "Portuguese", ru: "Russian", rus: "Russian", fa: "Persian", per: "Persian", fas: "Persian", hi: "Hindi", hin: "Hindi", ur: "Urdu", urd: "Urdu", ku: "Kurdish", kur: "Kurdish", he: "Hebrew", heb: "Hebrew", nl: "Dutch", dut: "Dutch", nld: "Dutch", pl: "Polish", pol: "Polish", sv: "Swedish", swe: "Swedish", no: "Norwegian", nor: "Norwegian", da: "Danish", dan: "Danish", fi: "Finnish", fin: "Finnish", el: "Greek", gre: "Greek", ell: "Greek", ja: "Japanese", jpn: "Japanese", ko: "Korean", kor: "Korean", zh: "Chinese", chi: "Chinese", zho: "Chinese", ro: "Romanian", rum: "Romanian", ron: "Romanian", hu: "Hungarian", hun: "Hungarian", cs: "Czech", cze: "Czech", ces: "Czech", uk: "Ukrainian", ukr: "Ukrainian", ta: "Tamil", tam: "Tamil", te: "Telugu", tel: "Telugu", ml: "Malayalam", mal: "Malayalam", id: "Indonesian", ind: "Indonesian", th: "Thai", tha: "Thai", vi: "Vietnamese", vie: "Vietnamese" };
  function lang(c) { c = String(c || "").replace(/^\s+|\s+$/g, ""); return /^(und|unk|mis|null|undefined)?$/i.test(c) ? "" : LANG[c.toLowerCase().slice(0, 3)] || LANG[c.toLowerCase().split(/[-_]/)[0]] || c; }

  /** plays one address after the other until one gives a picture; the way that worked is tried first next time */
  var Play = { t: null };
  function plain(s) { return s.replace(/^https:/, "http:"); }
  var RADIO = [[/\/ain_fm\.m3u8/, T.radio || "https://radio.ainfm.site/ainfm"]];
  function radio(c) { for (var i = 0; i < RADIO.length; i++) if (RADIO[i][0].test(c.url || "")) return RADIO[i][1]; return ""; }
  // ---- the quickest way to a channel (owner, 30 Dec 2026, learnt from his Chestnut player). A channel can be had from the provider itself
  // or through our relay, as HLS (h) or as TS (t); which one gives a picture first is another one for every provider and every
  // TV. So this TV measures: the way that is known to work is used, and now and then a channel is opened another way that was never
  // tried. The quicker one is kept. A way that gave no picture where the next one did is left alone for a week.
  // r = our relay, p = our relay without encryption, d = the provider itself
  var WAYS = ["rh", "ph", "rt", "pt"], Zap = {
    d: null, k: "", fine: 0, WAIT: 7000,
    of: function (n) { var k = "zap_" + (n || pn()); if (this.k === k && this.d) return this.d; var o = LS.obj(k, null) || {}; if (!o.t) o.t = {}; if (!o.x) o.x = {}; if (n && n !== pn()) return o; this.k = k; return this.d = o; },
    keep: function () { LS.set(this.k, JSON.stringify(this.d)); },
    mid: function (a) { a = (a || []).slice().sort(function (x, y) { return x - y; }); return a.length ? a[Math.floor(a.length / 2)] : 0; },
    /** the ways in the order they are tried: "look" = a channel on the live page, where a new way may be measured */
    order: function (p, look) {
      var me = this, o = me.of(p.name), f = LS.get("set_fmt"), base = WAYS.slice(), w = Number(LS.get("way_" + (p.name || "x"))) || 0, known, best, now = Date.now(), far = me.origin(p), extra = [], i;
      if (w && base[w]) base.unshift(base.splice(w, 1)[0]);
      if (f === "hls" || f === "ts") { f = f === "ts" ? "t" : "h"; return (far ? ["d" + f] : []).concat(base.filter(function (x) { return x.charAt(1) === f; }), base.filter(function (x) { return x.charAt(1) !== f; })); }
      function bad(x) { return !!o.x[x] && now - o.x[x] < 7 * 86400000; }
      known = (far ? ["dt", "dh"] : []).concat(WAYS).filter(function (x) { return o.t[x] && o.t[x].length && !bad(x); }).sort(function (x, y) { return me.mid(o.t[x]) - me.mid(o.t[y]); });
      if (!look) known = known.filter(function (x) { return x.charAt(1) === "h"; });   // Multiview: two pictures at once were only ever tried with HLS
      best = known[0] || base[0];   // a new way takes the place of the one in use only when it is clearly quicker
      if (o.w && known.indexOf(o.w) >= 0 && me.mid(o.t[best]) > me.mid(o.t[o.w]) - 250) best = o.w; if (look && known.length) o.w = best;
      if (look && me.fine > 0 && known.length) { (far ? ["dt", "dh"] : ["rt"]).forEach(function (x) { if (!extra.length && !bad(x) && (o.t[x] || []).length < 2) extra.push(x); }); if (extra[0] === best) extra = []; }
      best = extra.concat([best], known, base); for (i = best.length - 1; i >= 0; i--) if (best.indexOf(best[i]) !== i) best.splice(i, 1); return best;
    },
    origin: function (p) { var o = LS.obj("ng_origin_" + (p.name || "x"), null); return o && o.o && o.f === p.server && !(p === st.pl && Date.now() - (Lib.no || 0) < 600000) ? o.o : ""; },
    url: function (p, id, w) { var c = w.charAt(0), h = c === "d" ? this.origin(p) : c === "p" ? plain(p.server) : p.server; return h + "/live/" + encodeURIComponent(p.user) + "/" + encodeURIComponent(p.pass) + "/" + id + (w.charAt(1) === "t" ? ".ts" : ".m3u8"); },
    /** way number i of the list gave a picture after ms; those before it did not (twice in a row: left alone for an hour) */
    note: function (l, i, ms) { var o = this.of(), k, a; if (!l || !l[i]) return; this.fine = 2; if (!o.f) o.f = {}; for (k = 0; k < i; k++) { if (this.fresh(l[k])) o.x[l[k]] = Date.now(); else { a = o.t[l[k]] = o.t[l[k]] || []; a.push(15000); if (a.length > 5) a.shift(); o.f[l[k]] = (o.f[l[k]] || 0) + 1; if (o.f[l[k]] > 1) o.x[l[k]] = Date.now() - 7 * 86400000 + 3600000; } } delete o.x[l[i]]; delete o.f[l[i]]; a = o.t[l[i]] = o.t[l[i]] || []; a.push(Math.round(ms)); if (a.length > 5) a.shift(); this.keep(); },
    /** a way that has not shown twice that it works: it gets seven seconds, not fourteen */
    fresh: function (w) { return (this.of().t[w] || []).length < 2 && w !== this.of().w; },
    /** how many seconds are loaded before the picture starts: two; every third stop makes it two more, up to eight. Set by hand it stays */
    buf: function () { return Number(LS.get("set_buf")) || clamp(Number(this.of().b) || 2, 2, 8); },
    stop: function () { var o = this.of(); o.s = (o.s || 0) + 1; if (o.s >= 3) { o.s = 0; o.b = Math.min(8, clamp(Number(o.b) || 2, 2, 8) + 2); } this.keep(); },
    text: function () { var o = this.of(), me = this, a = [["dt", "TS"], ["dh", "HLS"], ["rt", "TS +"], ["rh", "HLS +"]].map(function (x) { var t = o.t[x[0]]; return t && t.length ? x[1] + "  " + (me.mid(t) / 1000).toFixed(1) + " s" + (o.w === x[0] ? " \u2713" : "") : ""; }).filter(Boolean); return a.length ? a.join("   \u00B7   ") : "Not measured yet"; }
  };
  /** the addresses of a channel, the best first; "look": opened on the live page, the ways they are made of come with it (urls.w) */
  function liveUrls(c, of, look) {
    var r = radio(c); if (r) return ["sound:" + r, r, "sound:" + plain(r)];
    if (c.url) return [c.url];
    var p = of || st.pl, w = Zap.order(p, look && !of), a = w.map(function (x) { return Zap.url(p, c.id, x); }); a.w = w; return a;
  }

  // ------------------------------------------------------------------ the welcome, every time the app opens
  // (owner, 28 Dec 2026): a film of six seconds. Two streams of light become SAUDI.TV, and "Created by Saif Saudi" is
  // written under it. The film has no name in it: the viewer's own is put over it here at its moment. Any key goes in.
  // It goes on quietly and then stands on a picture of its own: a TV shows a film brighter than a page, so a picture put in
  // its place looked darker. No film in time: its last picture stands in for it; not even that: the plain welcome of before.
  var WL = { on: 0, step: 0, t: [], at: 0, v: null, i: 0, f: 0, p: 0, pic: 0 };
  var FILM = [SITE + "/tv/welcome2.mp4", RAW + "ios/welcome2.mp4"], STILL = RAW + "ios/welcome.jpg?v=1", NAMED = 2.7, DRAWN = 5.3, OVER = 11.2;
  function later(f, ms) { WL.t.push(setTimeout(f, ms)); }
  function welcome() {
    if (T.nowel) return; var full = st.name && st.name !== st.who, w = full ? st.name : (flat(st.name) || "").split(" ")[0], h = new Date().getHours(); if (!full && (w.length < 2 || w.length > 20 || /^\d+$/.test(w))) w = "";
    S.w3.textContent = h >= 5 && h < 12 ? "GOOD MORNING" : h >= 12 && h < 17 ? "GOOD AFTERNOON" : h >= 17 && h < 22 ? "GOOD EVENING" : "GOOD NIGHT";
    S.w4.innerHTML = "Welcome" + (w ? ' <b dir="auto">' + nice(w) + "</b>" : ""); var last = LS.get("last_" + pn() + "_n");
    S.w6.innerHTML = esc(S.hdate.textContent + "   \u00B7   " + hma(Date.now() / 1000)) + (last ? "   \u00B7   Last watched: <span dir=\"auto\">" + nice(last) + "</span>" : "");
    S.w5.textContent = ""; S.w5.className = ""; S.w7.className = "ok";
    WL.t.forEach(clearTimeout); WL.t = []; WL.on = 1; WL.step = 1; WL.f = 1; WL.p = 0; WL.at = Date.now(); clearTimeout(WL.c); if (cur === "home") on(S["s-home"], "pre", true);
    S.wn.className = S.wp.className = S.wo.className = ""; S.wn.innerHTML = "<p><span>Welcome</span>" + (w ? '<b dir="auto">' + nice(w) + "</b>" : "") + "</p>";
    S.wel.className = "on f"; S.wp.className = ""; if (LS.get("set_wkind") === "pic") { filmOff(); pictured(0); return; } if (!WL.pic) { S.wp.onload = function () { WL.pic = 1; }; S.wp.src = STILL; } filmOn(0);
  }
  /** the welcome as a picture (Settings > App): the same scene and the same name, and nothing for the TV's player to do */
  function pictured(n) {
    if (!WL.on) return; if (!WL.pic) { if (!n) { S.wp.onload = function () { WL.pic = 1; }; S.wp.src = STILL; } if (n < 40) later(function () { pictured(n + 1); }, 100); else { WL.f = 0; welcome2(); } return; }
    WL.p = 1; WL.step = 2; S.wp.className = "on"; later(named, 450); later(function () { S.wo.className = "on"; }, 1300);
  }
  function filmOff() {
    clearInterval(WL.i); var v = WL.v; WL.v = null; if (!v) return;
    v.onerror = null; try { v.pause(); v.removeAttribute("src"); v.load(); } catch (e) { } if (v.parentNode) v.parentNode.removeChild(v);
  }
  function filmOn(n) {
    filmOff(); if (!WL.on) return; if (n >= FILM.length) { still(); return; }
    var v = D.createElement("video"), last = 0, lastAt = Date.now(), p; WL.v = v; v.preload = "auto"; v.muted = !sw("wsnd");
    function run() { try { p = v.play(); if (p && p["catch"]) p["catch"](function () { if (WL.v === v && !v.muted) { v.muted = true; run(); } }); } catch (e) { } }
    v.onerror = function () { if (WL.v === v) filmOn(n + 1); };
    v.src = FILM[n]; S.wf.insertBefore(v, S.wf.firstChild); run();
    WL.i = setInterval(function () {
      if (WL.v !== v) return; var c = v.currentTime || 0, now = Date.now(); if (c > last) { last = c; lastAt = now; }
      if (c >= NAMED) named(); if (c >= DRAWN + .7 && !S.wo.className) S.wo.className = "on";
      if (c >= OVER || v.ended || c >= DRAWN && now - lastAt > 3000) { clearInterval(WL.i); try { v.pause(); } catch (e) { } WL.p = 1; WL.step = 2; S.wo.className = "on"; }
      else if (now - lastAt > (c > 0 ? 3000 : 5000)) still();
    }, 40);
  }
  function named() {
    if (S.wn.className) return; var a = S.wn.firstChild, w = 0, i; for (i = 0; i < a.childNodes.length; i++) w += a.childNodes[i].offsetWidth + (i ? 35 : 0);
    if (w > 1640) { a.style.fontSize = Math.floor(110 * 1640 / w) + "px"; } S.wn.className = "on";
  }
  /** the film is over, or did not come: its last picture stays on the screen, and the TV's player is free for the channels */
  function still(n) {
    if (!WL.on || !WL.f || WL.p) return; clearInterval(WL.i); if (WL.v) { try { WL.v.pause(); } catch (e) { } }
    if (!WL.pic && (n || 0) < 8) { later(function () { still((n || 0) + 1); }, 300); return; }
    if (!WL.pic) { filmOff(); WL.f = 0; welcome2(); return; }
    WL.p = 1; WL.step = 2; S.wp.className = "on"; named(); later(function () { filmOff(); S.wo.className = "on"; }, 420);
  }
  function welcome2() {
    WL.t.forEach(clearTimeout); WL.t = []; if (!WL.on) return; WL.step = 2; WL.at = Date.now(); S.wel.className = "on s2"; var n = 0;
    (function tick() {
      if (!WL.on) return; var t = Date.now() - WL.at;
      if (t > 1700 && (st.groups || t > 9000)) { S.w5.className = "rd"; S.w5.textContent = "\u2713  Your entertainment is ready"; S.w7.className = "ok go"; return; }
      S.w5.textContent = "Connecting to your entertainment experience" + "...".slice(0, n++ % 4); WL.t.push(setTimeout(tick, 450));
    })();
  }
  /** out of the welcome at once. What the owner filmed on the TV (28 Dec 2026): the film went, the name stood alone on black for a third
   *  of a second, then Home came, because the TV needs most of a second to draw Home. Home is drawn while the welcome is
   *  still on now ("pre": it lies over it, all but invisible), so OK only uncovers it; the film stays as it is behind it and
   *  is closed when no key was pressed for a while, or when a channel or a film needs the player */
  function welcomeOff() {
    WL.t.forEach(clearTimeout); WL.t = []; WL.on = 0; clearInterval(WL.i); on(S["s-home"], "pre", false); on(S.wel, "under", true);
    var then = WL.then; WL.then = null; if (then) { filmOff(); S.wel.className = ""; then(); return; }
    if (!WL.v) { WL.c = setTimeout(function () { if (!WL.on) S.wel.className = ""; }, 1500); return; }
    if (!WL.v.paused) setTimeout(function () { if (!WL.on && WL.v) try { WL.v.muted = true; } catch (e) { } }, 60); WL.c = setTimeout(filmGone, 1600);
  }
  function filmGone() {
    if (WL.on) return; if (WL.v && Date.now() - keyAt < 1200) { WL.c = setTimeout(filmGone, 400); return; }
    Stall.tag = "film"; filmOff(); S.wel.className = ""; setTimeout(function () { Stall.tag = ""; }, 400);
  }
  function keyWelcome() { if (Date.now() - WL.at > 250) welcomeOff(); }

  // ------------------------------------------------------------------ Home
  var IC = {
    live: "M21,6h-7.59l3.29,-3.29L16,2l-4,4 -4,-4 -0.71,0.71L10.59,6H3c-1.1,0 -2,0.89 -2,2v12c0,1.1 0.9,2 2,2h18c1.1,0 2,-0.9 2,-2V8c0,-1.11 -0.9,-2 -2,-2zM21,20H3V8h18v12zM9,10v8l7,-4z",
    movies: "M18,4l2,4h-3l-2,-4h-2l2,4h-3l-2,-4H8l2,4H7L5,4H4c-1.1,0 -1.99,0.9 -1.99,2L2,18c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V4h-4z",
    series: "M4,6H2v14c0,1.1 0.9,2 2,2h14v-2H4V6zM20,2H8c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V4c0,-1.1 -0.9,-2 -2,-2zM12,14.5v-9l6,4.5 -6,4.5z",
    sports: "M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2zM13,5.3l1.35,-0.95c1.82,0.56 3.37,1.76 4.38,3.34l-0.39,1.34 -1.35,0.46L13,6.7V5.3zM9.65,4.35L11,5.3v1.4L7.01,9.49l-1.35,-0.46 -0.39,-1.34c1.01,-1.57 2.56,-2.77 4.38,-3.34zM7.08,17.11l-1.14,0.1C4.73,15.81 4,13.99 4,12c0,-0.12 0.01,-0.23 0.02,-0.35l1,-0.73 1.38,0.48 1.46,4.34 -0.78,1.37zM14.5,19.59c-0.79,0.26 -1.63,0.41 -2.5,0.41s-1.71,-0.15 -2.5,-0.41l-0.69,-1.49 0.64,-1.1h5.11l0.64,1.11 -0.7,1.48zM14.27,15H9.73l-1.35,-4.02L12,8.44l3.63,2.54L14.27,15zM18.06,17.21l-1.14,-0.1 -0.79,-1.37 1.46,-4.34 1.39,-0.47 1,0.73c0.01,0.11 0.02,0.22 0.02,0.34 0,1.99 -0.73,3.81 -1.94,5.21z",
    search: "M15.5,14h-0.79l-0.28,-0.27C15.41,12.59 16,11.11 16,9.5 16,5.91 13.09,3 9.5,3S3,5.91 3,9.5 5.91,16 9.5,16c1.61,0 3.09,-0.59 4.23,-1.57l0.27,0.28v0.79l5,4.99L20.49,19l-4.99,-5zM9.5,14C7.01,14 5,11.99 5,9.5S7.01,5 9.5,5 14,7.01 14,9.5 11.99,14 9.5,14z",
    list: "M3,13h2v-2H3v2zM3,17h2v-2H3v2zM3,9h2V7H3v2zM7,13h14v-2H7v2zM7,17h14v-2H7v2zM7,7v2h14V7H7z",
    reload: "M17.65,6.35C16.2,4.9 14.21,4 12,4c-4.42,0 -7.99,3.58 -7.99,8s3.57,8 7.99,8c3.73,0 6.84,-2.55 7.73,-6h-2.08c-0.82,2.33 -3.04,4 -5.65,4 -3.31,0 -6,-2.69 -6,-6s2.69,-6 6,-6c1.66,0 3.14,0.69 4.22,1.78L13,11h7V4l-2.35,2.35z",
    star: "M12,17.27L18.18,21l-1.64,-7.03L22,9.24l-7.19,-0.61L12,2 9.19,8.63 2,9.24l5.46,4.73L5.82,21z",
    gear: "M19.14,12.94c0.04,-0.3 0.06,-0.61 0.06,-0.94c0,-0.32 -0.02,-0.64 -0.07,-0.94l2.03,-1.58c0.18,-0.14 0.23,-0.41 0.12,-0.61l-1.92,-3.32c-0.12,-0.22 -0.37,-0.29 -0.59,-0.22l-2.39,0.96c-0.5,-0.38 -1.03,-0.7 -1.62,-0.94L14.4,2.81c-0.04,-0.24 -0.24,-0.41 -0.48,-0.41h-3.84c-0.24,0 -0.43,0.17 -0.47,0.41L9.25,5.35C8.66,5.59 8.12,5.92 7.63,6.29L5.24,5.33c-0.22,-0.08 -0.47,0 -0.59,0.22L2.74,8.87C2.62,9.08 2.66,9.34 2.86,9.48l2.03,1.58C4.84,11.36 4.8,11.69 4.8,12s0.02,0.64 0.07,0.94l-2.03,1.58c-0.18,0.14 -0.23,0.41 -0.12,0.61l1.92,3.32c0.12,0.22 0.37,0.29 0.59,0.22l2.39,-0.96c0.5,0.38 1.03,0.7 1.62,0.94l0.36,2.54c0.05,0.24 0.24,0.41 0.48,0.41h3.84c0.24,0 0.44,-0.17 0.47,-0.41l0.36,-2.54c0.59,-0.24 1.13,-0.56 1.62,-0.94l2.39,0.96c0.22,0.08 0.47,0 0.59,-0.22l1.92,-3.32c0.12,-0.22 0.07,-0.47 -0.12,-0.61L19.14,12.94zM12,15.6c-1.98,0 -3.6,-1.62 -3.6,-3.6s1.62,-3.6 3.6,-3.6s3.6,1.62 3.6,3.6S13.98,15.6 12,15.6z",
    eye: "M12,4.5C7,4.5 2.73,7.61 1,12c1.73,4.39 6,7.5 11,7.5s9.27,-3.11 11,-7.5c-1.73,-4.39 -6,-7.5 -11,-7.5zM12,17c-2.76,0 -5,-2.24 -5,-5s2.24,-5 5,-5 5,2.24 5,5 -2.24,5 -5,5zM12,9c-1.66,0 -3,1.34 -3,3s1.34,3 3,3 3,-1.34 3,-3 -1.34,-3 -3,-3z",
    off: "M12,7c2.76,0 5,2.24 5,5 0,0.65 -0.13,1.26 -0.36,1.83l2.92,2.92c1.51,-1.26 2.7,-2.89 3.43,-4.75 -1.73,-4.39 -6,-7.5 -11,-7.5 -1.4,0 -2.74,0.25 -3.98,0.7l2.16,2.16C10.74,7.13 11.35,7 12,7zM2,4.27l2.28,2.28 0.46,0.46C3.08,8.3 1.78,10.02 1,12c1.73,4.39 6,7.5 11,7.5 1.55,0 3.03,-0.3 4.38,-0.84l0.42,0.42L19.73,22 21,20.73 3.27,3 2,4.27zM7.53,9.8l1.55,1.55c-0.05,0.21 -0.08,0.43 -0.08,0.65 0,1.66 1.34,3 3,3 0.22,0 0.44,-0.03 0.65,-0.08l1.55,1.55c-0.67,0.33 -1.41,0.53 -2.2,0.53 -2.76,0 -5,-2.24 -5,-5 0,-0.79 0.2,-1.53 0.53,-2.2z",
    check: "M9,16.17L4.83,12l-1.42,1.41L9,19 21,7l-1.41,-1.41z",
    move: "M16,17.01V10h-2v7.01h-3L15,21l4,-3.99h-3zM9,3L5,6.99h3V14h2V6.99h3L9,3z",
    info: "M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2zM13,17h-2v-6h2v6zM13,9h-2V7h2v2z"
  };
  IC.guide = "M20,3h-1V1h-2v2H7V1H5v2H4c-1.1,0 -2,0.9 -2,2v16c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V5c0,-1.1 -0.9,-2 -2,-2zM20,21H4V8h16v13z"; IC.epg = "M12,6v3l4,-4 -4,-4v3c-4.42,0 -8,3.58 -8,8 0,1.57 0.46,3.03 1.24,4.26L6.7,14.8c-0.45,-0.83 -0.7,-1.79 -0.7,-2.8 0,-3.31 2.69,-6 6,-6zM18.76,7.74L17.3,9.2c0.44,0.84 0.7,1.79 0.7,2.8 0,3.31 -2.69,6 -6,6v-3l-4,4 4,4v-3c4.42,0 8,-3.58 8,-8 0,-1.57 -0.46,-3.03 -1.24,-4.26z";
  IC.sound = "M3,9v6h4l5,5V4L7,9H3zM16.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v8.05c1.48,-0.73 2.5,-2.25 2.5,-4.02zM14,3.23v2.06c2.89,0.86 5,3.54 5,6.71s-2.11,5.85 -5,6.71v2.06c4.01,-0.91 7,-4.49 7,-8.77s-2.99,-7.86 -7,-8.77z"; IC.moon = "M9.5,2c-1.82,0 -3.53,0.5 -5,1.35 2.99,1.73 5,4.95 5,8.65s-2.01,6.92 -5,8.65c1.47,0.85 3.18,1.35 5,1.35 5.52,0 10,-4.48 10,-10S15.02,2 9.5,2z";
  IC.frame = "M19,12h-2v3h-3v2h5v-5zM7,9h3V7H5v5h2V9zM21,3H3c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h18c1.1,0 2,-0.9 2,-2V5c0,-1.1 -0.9,-2 -2,-2zM21,19.01H3V4.99h18v14.02z"; IC.clock = "M13,3c-4.97,0 -9,4.03 -9,9H1l3.89,3.89 0.07,0.14L9,12H6c0,-3.87 3.13,-7 7,-7s7,3.13 7,7 -3.13,7 -7,7c-1.93,0 -3.68,-0.79 -4.94,-2.06l-1.42,1.42C8.27,19.99 10.51,21 13,21c4.97,0 9,-4.03 9,-9s-4.03,-9 -9,-9zM12,8v5l4.28,2.54 0.72,-1.21 -3.5,-2.08V8H12z"; IC.star0 = "M22,9.24l-7.19,-0.62L12,2 9.19,8.63 2,9.24l5.46,4.73L5.82,21 12,17.27 18.18,21l-1.63,-7.03L22,9.24zM12,15.4l-3.76,2.27 1,-4.28 -3.32,-2.88 4.38,-0.38L12,6.1l1.71,4.04 4.38,0.38 -3.32,2.88 1,4.28L12,15.4z"; IC.text = "M14,17H4v2h10v-2zM20,9H4v2h16V9zM4,15h16v-2H4v2zM4,5v2h16V5H4z"; IC.hq = "M19,4H5c-1.11,0 -2,0.9 -2,2v12c0,1.1 0.89,2 2,2h14c1.1,0 2,-0.9 2,-2V6c0,-1.1 -0.9,-2 -2,-2zM11,15H9.5v-2h-2v2H6V9h1.5v2.5h2V9H11v6zM18,14c0,0.55 -0.45,1 -1,1h-0.75v1.5h-1.5V15H14c-0.55,0 -1,-0.45 -1,-1v-4c0,-0.55 0.45,-1 1,-1h3c0.55,0 1,0.45 1,1v4zM14.5,13.5h2v-3h-2v3z";
  function icon(n, px) { return '<svg width="' + px + '" height="' + px + '" viewBox="0 0 24 24"><path d="' + IC[n] + '"/></svg>'; }
  var H = { r: 0, c: 0, rows: [] };
  /** what waits to be gone on with on this side: the last film, or the last series and its episode; null when nothing does */
  function onward(c) { var cut = Date.now() - (c === "e" ? 30 : 15) * 86400000; return places().filter(function (y) { return String(y.k).charAt(0) === c && !y.fin && !(Number(y.at) && Number(y.at) < cut); })[0] || null; }
  /** (owner, 30 Dec 2026: "keep Home as it looks, but you can make it better"): the same tiles, each says what waits behind it */
  function drawHome() {
    if (Who.gone()) Who.use(Who.all()[0]);
    var L = 324, big = 376, gap = 72, first = Who.many() && Who.me().n || (flat(st.name) || "").split(" ")[0], h = new Date().getHours(), kid = Who.kid();
    S.hello.textContent = (h >= 5 && h < 12 ? "Good morning" : h >= 12 && h < 17 ? "Good afternoon" : h >= 17 && h < 22 ? "Good evening" : "Good night") + (first.length > 1 && first.length <= 20 ? ", " + first : "");
    S.hfoot.textContent = "Version " + VER + "   \u00B7   Playlist " + pn() + "   \u00B7   Device " + pretty(code());
    var last = LS.get("last_" + pn() + "_n") || "", film = H.m = onward("m"), ser = H.s = onward("e"), low = last || film || ser ? 70 : 92;
    /** the lines of a film or a series: [its name, how much is left, how far it is (0-1)] */
    function lines(y) {
      if (!y) return ["", "", 0]; var p = Number(y.pos) || 0, d = Number(y.dur) || 0, e = / \u00B7 S(\d+) E(\d+)\s*$/.exec(y.t || ""), l = p > 0 ? d > p ? mins(d - p) + " left" : mins(p) + " watched" : e ? "Next episode" : "";
      return [esc(title(String(y.t).split(" \u00B7 S")[0])), (e ? "S" + e[1] + " E" + e[2] + (l ? "  \u00B7  " : "") : "") + l, p > 0 && d ? clamp(p / d, .03, 1) : 0];
    }
    H.rows = [
      [["live", "Live TV", last ? [nice(last), "", 0] : lines(null)], ["movies", "Movies", lines(film)], ["series", "Series", lines(ser)]],
      [["star", "Favorites", ""], ["guide", "TV Guide", ""], kid ? ["who", "Who is watching?", ""] : ["sports", "Sports today", ""]],
      kid ? [["search", "Search", ""], ["reload", "Reload", ""], ["gear", "Settings", ""]] : [["search", "Search", ""], ["list", "Playlists", ""], ["reload", "Reload", ""], ["epg", "Update EPG", ""], ["gear", "Settings", ""]]
    ];
    on(S.hme, "on", Who.many()); S.hme.innerHTML = Who.many() ? Who.face(Who.me(), 64) : "";
    var o = "", y = 216;
    H.rows.forEach(function (row, r) {
      row.forEach(function (t, c) {
        var w, x, hh, q = t[2];
        if (r === 0) { w = big; hh = big; x = L + c * (big + gap); }
        else if (r === 1) { w = big; hh = 128; x = L + c * (big + gap); }
        else { w = kid ? 407 : 234; hh = 136; x = L + c * (w + 25.5); }
        o += '<div class="tile" data-r="' + r + '" data-c="' + c + '" style="left:' + x + "px;top:" + y + "px;width:" + w + "px;height:" + hh + "px;border-radius:" + (r ? 28 : 36) + 'px">';
        if (r === 0) o += '<div style="height:' + low + 'px"></div>' + icon(t[0], 120) + '<div class="t" style="font-size:38px;margin-top:' + (low === 92 ? 22 : 14) + 'px">' + t[1] + '</div><div class="sub" style="margin-top:6px" dir="auto" data-raw="1">' + q[0] + '</div><div class="sub s2" dir="auto">' + esc(q[1]) + "</div>" + (q[2] ? '<div class="hb"><i style="width:' + q[2] * 100 + '%"></i></div>' : "");
        else if (r === 1) o += '<div class="in2">' + icon(t[0], 56) + '<div class="c2"><div class="t"' + (t[0] === "who" ? ' style="font-size:30px"' : "") + ">" + t[1] + '</div><div class="sub" dir="auto"></div></div></div>';
        else o += '<div style="height:22px"></div>' + icon(t[0], 44) + '<div class="t" style="font-size:27px;margin-top:10px">' + t[1] + "</div>";
        o += "</div>";
      });
      y += r === 0 ? big + 60 : 128 + 52;
    });
    S.tiles.innerHTML = o; S.htip.textContent = film || ser ? "Hold OK on Movies or Series:  goes on where you stopped" : ""; homeRow(); setTimeout(homeNow, 0); H.r = clamp(H.r, 0, 2); H.c = clamp(H.c, 0, H.rows[H.r].length - 1); litHome();
  }
  /** the second row: how many favorites, the next reminder, the match that is on or comes next */
  function homeRow() {
    var t = S.tiles.children, n, r, now = Date.now() / 1000; if (!t[5]) return; function say(k, h) { var e = t[k].querySelector(".sub"); if (e._h !== h) { e._h = h; e.innerHTML = h; } }
    if (st.groups) { n = favs().filter(function (i) { return !!byAny(i); }).length; H.fav = n ? n + (n > 1 ? " channels" : " channel") : ""; H.favOf = pn(); }
    say(3, H.favOf === pn() && H.fav || ""); r = Rem.all().filter(function (x) { return x.s > now; }).sort(function (a, b) { return a.s - b.s; })[0]; say(4, r ? "\u23F0  " + fdWhen(r.s) : ""); if (!Who.kid()) say(5, H.day ? matchLine(H.day, now) : "");
  }
  /** "\u25CF Fulham - Arsenal" while it is played, "1:30 PM  \u00B7  Fulham - Arsenal" before it; of several at once how many */
  function matchLine(l, now) {
    var on = l.filter(function (m) { return m.s <= now && now < m.s + 6600; }), m = l.filter(function (x) { return x.s > now && x.s < now + 86400; })[0];
    return on.length > 1 ? "<b>\u25CF</b> " + on.length + " matches on now" : on.length ? "<b>\u25CF</b> <bdi>" + esc(on[0].t) + "</bdi>" : m ? tr(fdWhen(m.s)) + "  \u00B7  <bdi>" + esc(m.t) + "</bdi>" : "";
  }
  /** the day's matches for that line: read when Home rests, kept twenty minutes */
  function homeDay() {
    if (cur !== "home" || WL.on || D.hidden || !st.lists.length || H.busy || Who.kid() || Date.now() - keyAt < 1500) return; if (H.day && Date.now() - H.at < 1200000) { homeRow(); return; } H.busy = 1; H.at = Date.now();
    req("GET", RAW + "today_matches_epg.xml?t=" + Math.floor(Date.now() / 600000), null, function (x) { H.busy = 0; H.day = matchesOf(x); if (cur === "home") homeRow(); }, function () { H.busy = 0; H.day = H.day || []; H.at = Date.now() - 900000; }, 20000, true);
  }
  setInterval(homeDay, 4000);
  /** what is on now on the channel that was on, and how far it is (as on Android) */
  function homeNow() {
    homeRow(); var c = st.groups && byAny(Number(LS.get("last_" + pn()))); if (!c || !(c.id > 0)) return;
    guide(c, function (l) { var i = nowOf(l), t = S.tiles.children[0], e, now = Date.now() / 1000; if (i < 0 || !t || cur !== "home") return; e = t.querySelector(".hb"); if (!e) { e = el("div", "hb", t); el("i", "", e); } e.firstChild.style.width = clamp((now - l[i].s) / (l[i].e - l[i].s) * 100, 0, 100) + "%"; e = t.querySelector(".s2"); e.setAttribute("data-raw", "1"); e.textContent = text(l[i], "a"); });
  }
  /** hold OK on Home: the film or the series goes on at once, Live TV shows the last channels */
  function homeHold(n) {
    var a, y = n === "movies" ? H.m : n === "series" ? H.s : null; if (y) { resume(y, false, "home"); return true; } if (n !== "live" || !st.groups) return false;
    a = hist().map(byAny).filter(function (c) { return !!c && !Pin.locked(homeOf(c)); }).slice(0, 9); if (!a.length) return false;
    menu("Last channels", a.map(function (c) { return { t: c.name, h: nice(c.name), c: c }; }), function (m) { menuOff(); tune(m.c.id); }, 0); return true;
  }
  function updateEpg() { G.got = {}; G.map = {}; G.n = 0; var a = [], seen = {}, left, g = homeOf({ id: Number(LS.get("last_" + pn())) }); toast("Updating the guide\u2026", 30000); load(function () { favs().map(byAny).concat(g && g.id !== "all" ? g.ch : []).forEach(function (c) { if (c && c.id > 0 && !seen[c.id] && a.length < 150) { seen[c.id] = 1; a.push(c); } }); left = a.length; if (!left) { toast("The guide is read again as you open the channels"); return; } a.forEach(function (c) { guide(c, function () { left--; if (cur !== "home") return; if (left) { if (left % 10 === 0) toast("Updating the guide\u2026  " + (a.length - left) + " / " + a.length, 30000); } else { toast("The guide is updated  \u00B7  " + a.length + " channels"); homeNow(); } }); }); }, function (e) { toast("Could not load the channels: " + e); }); }
  function litHome() { on(S.hme, "sel", H.r < 0); var a = S.tiles.children; for (var i = 0; i < a.length; i++) on(a[i], "sel", Number(a[i].getAttribute("data-r")) === H.r && Number(a[i].getAttribute("data-c")) === H.c); }
  function home() { Player.stop(); Now.stop(); subOff(); osdOff(); egpOff(); drawHome(); show("home"); }
  function keyHome(k) {
    var row = H.rows[H.r], n;
    if (H.r < 0) { if (k === "down") { H.r = 0; litHome(); } else if (k === "ok" || k === "hold") openWho(home); else if (k === "back" || k === "exit") bye(k === "exit"); return; }   // the face beside the name of the app
    if (k === "up" && !H.r && Who.many()) { H.r = -1; litHome(); return; }
    if (k === "left" || k === "right") { H.c = clamp(H.c + (k === "left" ? -1 : 1), 0, row.length - 1); litHome(); }
    else if (k === "up" || k === "down") {
      n = clamp(H.r + (k === "up" ? -1 : 1), 0, 2); if (n === H.r) return;
      H.c = clamp(Math.round((H.c + .5) / row.length * H.rows[n].length - .5), 0, H.rows[n].length - 1); H.r = n; litHome();
    }
    else if (k === "ok" || k === "hold") {
      n = row[H.c][0]; if (k === "hold" && homeHold(n)) return;
      if (n === "live") openLive(); else if (n === "movies") openVod(false); else if (n === "series") openVod(true);
      else if (n === "star") favorites(); else if (n === "guide") openGuide(); else if (n === "epg") updateEpg(); else if (n === "sports") openMatches(); else if (n === "who") openWho(home); else if (n === "search") openFind();
      else if (n === "list") playlists(); else if (n === "reload") reload(); else Who.grown(openSet);
    }
    else if (k === "back" || k === "exit") bye(k === "exit");
  }
  var byeT = 0;
  function bye(now) {
    if (now || Date.now() - byeT < 3000) { Player.stop(); post("/api/ping", { code: code(), off: true }); try { W.tizen.application.getCurrentApplication().exit(); } catch (e) { toast("Exit"); } return; }
    byeT = Date.now(); toast("Press Back again to exit", 2800);
  }
  function reload() {
    toast("Reloading\u2026", 20000); st.groups = null; Fresh.now = 1; Lib.old(); G.got = {}; G.map = {}; G.n = 0;
    activate(function (ok, why) { if (!ok) { toast("Could not reach the server: " + why); return; } load(function () { toast(st.groups.length + " groups  \u00B7  " + st.all.length + " channels"); drawHome(); }, function (e) { toast("Could not load the channels: " + e); }); });
  }
  function playlists() {
    function rows() { return st.lists.map(function (p) { return { t: (p.name ? p.name.charAt(0).toUpperCase() + p.name.slice(1) : "Playlist") + Days.text(p), on: p === st.pl, p: p, days: 1 }; }); }
    st.lists.forEach(function (p) { Days.ask(p, function () { if (menuOn() && M.list.items[0] && M.list.items[0].days) { M.list.items = rows(); M.list.draw(); } }); });
    menu("Playlists", rows(), function (m) {
      if (m.p !== st.pl) { Player.stop(); LS.set("pl", m.p.name); st.pl = m.p; st.groups = null; V.cats = {}; V.items = {}; }
      menuOff(); drawHome(); reload();
    });
  }
  function favorites() {
    var m = LS.obj(vfk(false), []).length, e = LS.obj(vfk(true), []).length; if (!m && !e) { openLive("fav"); return; }
    menu("\u2605 Favorites", [{ t: "Channels  (" + favs().length + ")", d: 0 }, { t: "Movies  (" + m + ")", d: 1 }, { t: "Series  (" + e + ")", d: 2 }], function (x) { menuOff(); if (!x.d) openLive("fav"); else { V.want = "fav"; openVod(x.d === 2); } }, 0);
  }

  // ------------------------------------------------------------------ Settings (owner, 27 Dec 2026: "why is there no settings at all?")
  function sw(k) { var v = LS.get("set_" + k); return v === "1" || v == null && (k === "clock" || k === "wsnd" || k === "autoq" || k === "mvglide" || k === "autonext" || k === "askgo" || k === "askwho" || k === "showcase"); }   // the clock is on by itself, as on Android
  var Z = { nav: null, list: null, s: 0, zone: "nav", last: {}, a: [] };
  function turn(k) { LS.set("set_" + k, sw(k) ? "0" : "1"); drawSet(); clocks(); }
  function count(c) { var w = LS.k("done_" + pn() + "_" + c); return RS.keys().filter(function (k) { return k.indexOf(w) === 0; }).length; }
  function wipe(pre) { pre = LS.k(pre); RS.keys().forEach(function (k) { if (k.indexOf(pre) === 0) RS.del(k); }); }
  function started(c) { return places().filter(function (y) { return String(y.k).charAt(0) === c && !y.fin; }).length; }
  function sure(title, yes) { menu(title, [{ t: "Clear", d: 1 }, { t: "Cancel" }], function (m) { menuOff(); if (m.d) { yes(); Sync.soon(2000); drawSet(); } }, 1); }
  function clearDone(c, what) { wipe("done_" + pn() + "_" + c); setPlaces(places().filter(function (y) { return !(y.fin && String(y.k).charAt(0) === c); })); toast(what + " cleared"); }
  function clearGo(c) { places().forEach(function (y) { if (!c || String(y.k).charAt(0) === c) LS.del("pos_" + pn() + "_" + y.k); }); setPlaces(places().filter(function (y) { return c && String(y.k).charAt(0) !== c; })); toast("Continue watching cleared"); }
  function cap(t) { return t ? t.charAt(0).toUpperCase() + t.slice(1) : "\u2014"; }
  function hour(m) { var h = Math.floor(m / 60); return (H24 ? two(h) : h % 12 || 12) + ":" + two(m % 60) + (H24 ? "" : h < 12 ? " AM" : " PM"); }
  var DIMS = [0, 10, 20, 30, 40, 50, 60, 70, 80], WARM = [0, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55], PIC = ["Normal", "Full", "Auto"];
  function num(k, d) { var v = LS.get("set_" + k); return v == null ? d : Number(v); }
  function nightNow() { if (!sw("night")) return false; var d = new Date(), m = d.getHours() * 60 + d.getMinutes(), a = num("from", 1320), b = num("to", 360); return a === b ? false : a < b ? m >= a && m < b : m >= a || m < b; }
  /** the picture darker and warmer: a sheet of the page over everything, the TV's own video included */
  function dim() { var n = nightNow(), d = n ? num("night_dim", 50) : num("dim", 0), w = n ? num("night_warm", 25) : num("warm", 0); S.dim.style.visibility = d ? "visible" : "hidden"; S.dim.style.opacity = d / 100; S.warm.style.visibility = w ? "visible" : "hidden"; S.warm.style.opacity = w * .006; }
  function choose(title, a, now, set) { menu(title, a.map(function (x) { return { t: x[1], v: x[0], on: x[0] === now }; }), function (m) { set(m.v); menuOff(); dim(); drawSet(); }); }
  function zone() { var z = ""; try { z = W.Intl.DateTimeFormat().resolvedOptions().timeZone || ""; } catch (e) { } if (z) return z; var o = -new Date().getTimezoneOffset(); return "UTC" + (o < 0 ? "-" : "+") + Math.floor(Math.abs(o) / 60) + (o % 60 ? ":" + two(Math.abs(o) % 60) : ""); }
  /** what the app opens on: "home", "live", or "last" (the channel that was on, full screen; before 1.17 a switch of its own) */
  function startOn() { return LS.get("set_start") || (sw("open_last") ? "last" : "home"); }
  function opens() {
    var t = startOn(), last = t === "last", ask = Who.many() && sw("askwho"); function page() { if (last && LS.get("last_" + pn())) { L.auto = 1; openLive(); } else if (t === "live") openLive(); else home(); } function who() { openWho(page); }
    if (last && !ask && LS.get("last_" + pn())) { page(); return true; } if (last && ask) { who(); return false; }
    welcome(); if (ask) { if (WL.on) WL.then = who; else who(); } else if (t === "live") { if (WL.on) WL.then = openLive; else openLive(); } return false;
  }
  function pickRow(title, k, a, d, then) { var v = LS.get("set_" + k) || d; return [title, (a.filter(function (x) { return x[0] === v; })[0] || a[0])[1], function () { choose(title, a, v, function (n) { LS.set("set_" + k, n); if (then) then(n); }); }]; }
  var SIZES = [["38", "Small"], ["48", "Normal"], ["60", "Large"], ["74", "Very large"]], COLORS = [["white", "White"], ["yellow", "Yellow"]], BACKS = [["soft", "Soft"], ["black", "Black"], ["none", "None"]], BUFS = [["0", "Automatic"], ["3", "Short  \u00B7  channels open quicker"], ["8", "Long  \u00B7  for a slow connection"], ["15", "Very long"]], FORMS = [["auto", "Automatic"], ["hls", "HLS  (m3u8)"], ["ts", "MPEG-TS  (ts)"]], STARTS = [["home", "Home"], ["live", "Live TV"], ["last", "The last channel, full screen"]];
  function setRows() {
    var ends = st.ends ? new Date(st.ends) : null, mon = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"], dm = count("m"), de = count("e"), gm = started("m"), ge = started("e"), n = nightNow(), pct = function (a) { return a.map(function (x) { return [x, x ? x + " %" : "Off"]; }); };
    return [["Account", [
      ["Device code", pretty(code())], ["Customer", st.who || st.name || "\u2014"],
      ["Playlist", cap(pn()) + (st.lists.length > 1 ? "   \u00B7   OK to change it" : ""), st.lists.length > 1 ? playlists : null],
      ["Subscription ends", ends ? ends.getDate() + " " + mon[ends.getMonth()] + " " + ends.getFullYear() : "\u2014"],
      ["Reload channels", "Get the newest lists now", reload]]],
    ["Live TV", [
      ["The app opens on", STARTS.filter(function (x) { return x[0] === startOn(); })[0][1], function () { choose("The app opens on", STARTS, startOn(), function (v) { LS.set("set_start", v); }); }],
      ["Channel change with \u25B2 / \u25BC", sw("zap_invert") ? "\u25B2 previous  \u00B7  \u25BC next" : "\u25B2 next  \u00B7  \u25BC previous", function () { turn("zap_invert"); }],
      ["Clock on the picture", "In the corner while a channel is full screen", function () { turn("clock"); }, sw("clock")],
      ["Where the clock stands", SPOT.filter(function (x) { return x[0] === spot(); })[0][1], function () { choose("Where the clock stands", SPOT, spot(), function (v) { LS.set("set_clock_at", v); LS.set("set_clock", "1"); corner(); }); }],
      ["Arrange groups and channels", Arr.any() ? "Your own order  \u00B7  hidden by you: groups " + Object.keys(Arr.hg || {}).length + ", channels " + Object.keys(Arr.hc || {}).length : "Live TV, Movies and Series: move or hide groups and channels; the provider's new ones are in Hidden", openArr],
      ["Reminders", Rem.all().length ? Rem.all().length + " set" : "None  \u00B7  the TV Guide: OK on a coming programme", Rem.all().length ? remRows : null],
      ["How channels are opened", (LS.get("set_fmt") === "hls" ? "HLS" : LS.get("set_fmt") === "ts" ? "MPEG-TS" : "Automatic: the quickest way") + "   \u00B7   " + Zap.text(), function () { choose("How channels are opened", FORMS, LS.get("set_fmt") || "auto", function (v) { LS.set("set_fmt", v); }); }],
      ["Loaded before it starts", Number(LS.get("set_buf")) ? LS.get("set_buf") + " seconds" : "Automatic  \u00B7  now " + Zap.buf() + " seconds, more when a channel stops often", function () { choose("Loaded before it starts", BUFS, LS.get("set_buf") || "0", function (v) { LS.set("set_buf", v); }); }]].concat(MV.can() ? [["Smooth Multiview", "The channel goes on and the pictures glide to their size  \u00B7  Off: the channels start again", function () { MV.slow = 0; turn("mvglide"); }, sw("mvglide")]] : [])],
    ["Movies and Series", [
      ["Play the next episode by itself", "Ten seconds after an episode ends", function () { turn("autonext"); }, sw("autonext")],
      ["Ask before resuming", "Resume or start over  \u00B7  Off: it goes on at once", function () { turn("askgo"); }, sw("askgo")],
      ["Clear Continue watching", gm + ge ? gm + " movies  \u00B7  " + ge + " series" : "Nothing started", gm + ge ? function () { menu("Clear Continue watching", [{ t: "Movies  (" + gm + ")", c: "m" }, { t: "Series  (" + ge + ")", c: "e" }, { t: "Both", c: "" }, { t: "Cancel" }], function (m) { menuOff(); if (m.c != null) { clearGo(m.c); Sync.soon(2000); drawSet(); } }, 3); } : null],
      ["Clear watched movies", dm ? dm + " watched to the end  \u00B7  their \u2713 goes" : "None watched to the end", dm ? function () { sure("Clear watched movies?", function () { clearDone("m", "Watched movies"); }); } : null],
      ["Clear watched episodes", de ? de + " watched to the end  \u00B7  their \u2713 goes" : "None watched to the end", de ? function () { sure("Clear watched episodes?", function () { clearDone("e", "Watched episodes"); }); } : null]]],
    ["Picture", [
      ["Picture size", PIC[Player.mode()], function () { choose("Picture size", [[0, "Normal"], [1, "Full"], [2, "Auto"]], Player.mode(), function (v) { Player.mode(v); }); }],
      pickRow("Subtitle size", "subsize", SIZES, "48", function () { subLook(true); }), pickRow("Subtitle color", "subcolor", COLORS, "white", function () { subLook(true); }), pickRow("Subtitle background", "subbg", BACKS, "soft", function () { subLook(true); }),
      ["Motion", (LS.get("set_motion") === "light" ? "Light" : LS.get("fly_off") === "1" ? "Light, by itself: this TV draws it slowly" : "Full") + (Fly.text() ? "   \u00B7   " + Fly.text() : ""), function () { choose("Motion", [["full", "Full"], ["light", "Light  \u00B7  for older TVs"]], Fly.lite() ? "light" : "full", function (v) { LS.set("set_motion", v); LS.del("fly_off"); Fly.fps = []; on(D.body, "lite", Fly.lite()); }); }],
      ["Showcase on Home", "The new, the trending and the best rated go by when the remote rests for a minute", function () { turn("showcase"); }, sw("showcase")],
      ["Night mode", (n ? num("night_dim", 50) : num("dim", 0)) ? "The picture " + (n ? num("night_dim", 50) : num("dim", 0)) + " % darker" + (n ? "  \u00B7  by the clock" : "") : "Off", function () { var k = n ? "night_dim" : "dim"; choose("Darker picture", pct(DIMS), num(k, n ? 50 : 0), function (v) { LS.set("set_" + k, v); }); }],
      ["Eye comfort", (n ? num("night_warm", 25) : num("warm", 0)) ? "Warmer picture  \u00B7  " + (n ? num("night_warm", 25) : num("warm", 0)) + " %" : "Off", function () { var k = n ? "night_warm" : "warm"; choose("Warmer picture", pct(WARM), num(k, n ? 25 : 0), function (v) { LS.set("set_" + k, v); }); }],
      ["Night mode at a set time", "Every day  " + hour(num("from", 1320)) + " \u2013 " + hour(num("to", 360)), function () { turn("night"); dim(); }, sw("night")]].concat(sw("night") ? [
      ["Night mode starts", hour(num("from", 1320)), function () { hours("Night mode starts", "from", 1320); }], ["Night mode ends", hour(num("to", 360)), function () { hours("Night mode ends", "to", 360); }]] : [])],
    ["General", [
      ["Test the connection", "Is it the internet or the provider: the speed of both", netTest],
      ["Language  /  \u0627\u0644\u0644\u063A\u0629", AR.on ? "\u0627\u0644\u0639\u0631\u0628\u064A\u0629   \u00B7   OK: English" : "English   \u00B7   OK: \u0627\u0644\u0639\u0631\u0628\u064A\u0629", function () { AR.flip(); }],
      ["Clock", H24 ? "24 hours" : "12 hours", function () { LS.set("set_h24", H24 ? "0" : "1"); H24 = !H24; drawSet(); clocks(); }],
      ["PIN lock", Pin.on() ? "On  \u00B7  adult groups are locked" : "Off", pinRow]].concat(Pin.on() ? [["Lock or unlock groups", Pin.list().length + " chosen by you", lockRows]] : []).concat([
      ["Lower the quality when the connection is slow", sw("autoq") ? "4K \u2192 FHD \u2192 HD by itself after repeated waits, and back" : "Off", function () { turn("autoq"); }, sw("autoq")],
      ["Back up now", "Favorites, your order, reminders and settings  \u00B7  " + (Number(LS.get("kept_t")) ? "last " + hma(Number(LS.get("kept_t")) / 1000) + " " + new Date(Number(LS.get("kept_t"))).toDateString().slice(4, 10) : "not yet") + "  \u00B7  daily by itself", function () { toast("Saving\u2026", 20000); Keep.save(function (e) { toast(e ? "Could not save: " + e : "Saved"); drawSet(); }); }],
      ["Restore", "Put back the last backup of this TV", function () { menu("Put back the last backup?", [{ t: "Restore", d: 1 }, { t: "Cancel" }], function (m) { menuOff(); if (!m.d) return; toast("Restoring\u2026", 20000); Keep.load(function (e) { if (e) { toast("Not restored: " + e); return; } toast("Restored"); setTimeout(function () { try { W.location.reload(); } catch (x) { } }, 900); }); }, 1); }]])],
    ["Profiles", Who.rows()],
    ["App", [
      ["Version", VER + "   \u00B7   OK to look for a newer one", function () { toast("Looking for the newest version\u2026", 20000); setTimeout(function () { try { W.location.reload(); } catch (e) { } }, 600); }],
      ["The remote", "What each key does", help],
      ["Sync with your other devices", Sync.note() + "   \u00B7   OK to do it now", function () { Sync.again(); setTimeout(drawSet, 3500); }],
      ["Clear the cache", "Guides, lists and temporary files  \u00B7  also done by itself every day", function () { tidyUp(true); toast("Cache cleared"); }],
      ["Welcome screen", LS.get("set_wkind") === "pic" ? "Picture" : "Film", function () { LS.set("set_wkind", LS.get("set_wkind") === "pic" ? "film" : "pic"); drawSet(); toast(LS.get("set_wkind") === "pic" ? "Picture, from the next time the app opens" : "Film, from the next time the app opens"); }],
      ["Sound of the welcome", "The film when the app opens", function () { turn("wsnd"); }, sw("wsnd")],
      ["Time zone", zone() + "   \u00B7   " + hma(Date.now() / 1000) + "   \u00B7   the TV's own clock"],
      ["Longest stops", Stall.text(), null],
      ["This TV", (tv.model || "Samsung") + "   \u00B7   Tizen " + (tv.v || "\u2014") + "   \u00B7   app " + ((W.SAUDI_APP || {}).v || "\u2014") + ((W.SAUDI_APP || {}).from === "app" ? "   \u00B7   the site was not reached, own copy" : "")]]]];
  }
  /** how quickly a file comes: megabits a second (0 = nothing came), at most eight seconds and twenty-five megabytes */
  function speed(u, cb) {
    var x = new XMLHttpRequest(), t1 = 0, last = 0, n0 = 0, n = 0, over = 0, t; function end() { if (over) return; over = 1; clearTimeout(t); try { x.abort(); } catch (e) { } var s = (last - t1) / 1000; cb(n - n0 > 200000 && s > .02 ? (n - n0) * 8 / 1e6 / s : n > 0 && s <= .02 ? 100 : 0); }
    try { x.open("GET", u, true); x.responseType = "arraybuffer"; x.onprogress = function (e) { last = Date.now(); n = e.loaded; if (!t1) { t1 = last; n0 = n; } if (n > 2.4e7) end(); }; x.onload = x.onerror = end; t = setTimeout(end, 8000); x.send(); } catch (e) { end(); }
  }
  /** (owner, 30 Dec 2026): when a channel stops, is it the internet or the provider? First the line of this TV, then a film of the provider */
  function netTest() {
    if (netTest.on) return; netTest.on = 1; var net = 0, tried = 0; toast("Testing the internet of this TV\u2026", 30000);
    function mb(v) { return v ? (v < 10 ? v.toFixed(1) : Math.round(v)) + " Mbps" : ""; }
    function say(pro) {
      netTest.on = 0; S.toast.style.visibility = "hidden"; if (cur !== "set") return; var a = [{ t: "Internet of this TV:  " + (mb(net) || "none") }, { t: "From the provider:  " + (mb(pro) || "not answering") }], low = Math.min(net, pro);
      a.push({ t: !net ? "Check the internet of this TV" : !pro ? "The internet works, the provider does not answer" : low >= 25 ? "Good for 4K" : low >= 10 ? "Good for Full HD" : net >= 20 && pro < net / 2 ? "The internet is good, the provider is slow now" : net < 10 ? "The internet is slow: choose HD or SD channels" : "Good for HD", on: 1 }); menu("Connection", a, menuOff, 2);
    }
    function film(l) { var x = l[tried]; if (!x || tried++ > 1) { say(0); return; } speed((Lib.direct() || st.pl.server) + "/movie/" + encodeURIComponent(st.pl.user) + "/" + encodeURIComponent(st.pl.pass) + "/" + x.id + "." + (x.ext || "mp4"), function (v) { if (v) say(v); else film(l); }); }
    speed(T.speed || "https://speed.cloudflare.com/__down?bytes=25000000&t=" + Date.now(), function (v) {
      net = v; if (cur !== "set") { netTest.on = 0; S.toast.style.visibility = "hidden"; return; } if (!net) { say(0); return; } toast("Testing the provider\u2026", 30000);
      Lib.cats(false, function (a) { if (!a.length) { say(0); return; } Lib.list(false, a[0].id, function (l) { film(l); }, function () { say(0); }); }, function () { say(0); });
    });
  }
  function remRows() { menu("Reminders  \u00B7  OK takes one off", Rem.all().sort(function (a, b) { return a.s - b.s; }).map(function (r) { return { t: fdWhen(r.s) + "   " + r.t, r: r }; }), function (m) { Rem.drop(m.r); toast("Reminder removed"); drawSet(); if (Rem.all().length) remRows(); else menuOff(); }, 0); }
  function hours(title, k, d) { var a = [], i; for (i = 0; i < 24; i++) a.push([i * 60, hour(i * 60)]); choose(title, a, num(k, d), function (v) { LS.set("set_" + k, v); }); }
  function help() {
    menu("The remote", [["OK", "play \u00B7 full screen"], ["OK again", "what is on, last channels"], ["Hold OK", "\u2605 favorite \u00B7 the options"], ["Hold OK on Home", "goes on where you stopped"], ["\u25B2 \u25BC", "next / previous channel"], ["\u25C4", "the channels"], ["\u25BA", "the channel's guide"], ["0 \u2013 9", "a channel by its number"], ["CH + / \u2013", "a page in the lists"], ["Back", "one step back"]].map(function (x) { return { h: "<b>" + tr(x[0]) + "</b>&nbsp;&nbsp; " + tr(x[1]) }; }), menuOff, 0);
  }
  function openSet() {
    Player.stop(); Now.stop(); show("set"); Z.zone = "nav"; S.zsub.textContent = "Device " + pretty(code()) + "   \u00B7   " + VER;
    if (!Z.nav) {
      Z.nav = new List(S.nbox, 92, 8, mkRow, function (e, it, k) { on(e, "act", k === Z.nav.sel); e.lg.style.display = "none"; e.st.textContent = ""; e.nm.textContent = it[0]; }, 0);
      Z.list = new List(S.zbox, 114, 7, function (e) { mkRow(e); e.sw = el("div", "sw", e); el("i", "", e.sw); }, function (e, it) { e.lg.style.display = "none"; e.st.textContent = ""; e.nm.style.textAlign = "left"; e.nm.textContent = it[0]; e.pg.textContent = it[1]; e.sw.style.display = it[3] == null ? "none" : ""; on(e.sw, "on", !!it[3]); }, 0);
    }
    Z.a = setRows(); Z.nav.focus = true; Z.nav.set(Z.a, Z.s); section();
  }
  function section() { var k = Z.nav.sel; Z.s = k; S.ztitle.textContent = Z.a[k][0]; Z.list.focus = Z.zone === "rows"; Z.list.set(Z.a[k][1], Z.last[k] || 0); }
  function drawSet() { if (cur !== "set") return; Z.a = setRows(); Z.nav.items = Z.a; Z.nav.draw(); var k = Z.list.sel, t = Z.list.top; Z.list.items = Z.a[Z.s][1]; Z.list.sel = clamp(k, 0, Z.list.items.length - 1); Z.list.top = t; Z.list.fit(); }
  function keySet(k) {
    if (k === "exit") { home(); return; }
    if (Z.zone === "nav") {
      if (k === "up" || k === "down") { if (Z.nav.move(k === "up" ? -1 : 1)) section(); }
      else if (k === "ok" || k === "right") { Z.zone = "rows"; Z.nav.focus = false; Z.list.focus = true; Z.nav.draw(); Z.list.draw(); }
      else if (k === "back") home();
      return;
    }
    if (k === "up" || k === "down") { Z.list.move(k === "up" ? -1 : 1); Z.last[Z.s] = Z.list.sel; }
    else if (k === "left" || k === "back") { Z.zone = "nav"; Z.nav.focus = true; Z.list.focus = false; Z.nav.draw(); Z.list.draw(); }
    else if (k === "ok") { var r = Z.list.at(); if (r && r[2]) r[2](); }
  }

  // ------------------------------------------------------------------ Arrange (as ArrangeActivity.kt)
  // Live TV / Movies / Series on top; the groups on the left, the hidden ones after the shown ones; the channels of the
  // group on the right. OK on a channel hides or shows it; hold OK picks a group or a channel up and the arrows carry it.
  var X = { t: 0, z: "g", gs: [], cs: [], open: null, mv: "", gl: null, cl: null, vh: {} };
  function openArr() {
    Player.stop(); Now.stop(); show("arr"); X.z = "g"; X.mv = "";
    if (!X.gl) {
      X.gl = new List(S.xg, 72, 12, xRow, function (e, it, k) { xPaint(e, xHid(it.id), X.mv === "g" && k === X.gl.sel, it.name, it.n == null ? "" : it.n + (it.hc ? "  \u00B7  " + it.hc + " hidden" : ""), X.open && X.open.id === it.id); }, 1);
      X.cl = new List(S.xc, 72, 11, xRow, function (e, it, k) { xPaint(e, !!Arr.hc[it.id], X.mv === "c" && k === X.cl.sel, (k + 1) + ".  " + it.name, "", false, 1); }, 1);
    }
    xTab(X.t);
  }
  function xRow(e) { e.ic = el("div", "ic", e); e.nm = el("div", "nm", e); e.nm.setAttribute("data-raw", "1"); e.pg = el("div", "pg", e); }
  function xPaint(e, off, up, name, more, act, chan) {
    var i = up ? "move" : off ? "off" : chan ? "check" : "eye"; if (e._i !== i) { e._i = i; e.ic.innerHTML = icon(i, 34); }
    on(e, "off", off && !up); on(e, "up", up); on(e, "act", act); if (e._n !== name) { e._n = name; e.nm.innerHTML = nice(name); } e.pg.textContent = more;
  }
  function xHid(id) { return X.t ? !!X.vh[id] : Arr.isHidden(id); }
  function xTab(t) {
    X.t = t; X.open = null; X.gs = []; X.cs = []; X.mv = ""; xTabs(); X.gl.focus = X.z === "g"; X.cl.focus = false; X.gl.set([], 0); X.cl.set([], 0); S.xt.textContent = "Loading\u2026";
    function ready(a) {
      if (cur !== "arr" || X.t !== t) return; if (t) X.vh = setOf(Arr.vHid(t === 2));
      // the shown groups first, the hidden ones after them, each part in its order
      X.gs = a.filter(function (g) { return !xHid(g.id); }).concat(a.filter(function (g) { return xHid(g.id); })); if (!t) X.gs.forEach(xCount);
      X.gl.set(X.gs, 0); xTabs(); S.xt.textContent = t ? "Groups of " + (t === 2 ? "series" : "movies") + ": move, hide or rename them" : "OK on a group shows its channels here";
      if (!a.length) S.xt.textContent = "Nothing here";
    }
    function bad(e) { if (cur === "arr" && X.t === t) S.xt.textContent = "Could not load the groups  (" + e + ")"; }
    if (!t) load(function () { if (Arr.dirty) again(); ready(Arr.all()); }, bad);
    else { var k = pn() + (t === 2 ? "_s" : "_m"); Lib.cats(t === 2, function (a) { V.cats[k] = a; ready(Arr.vod(t === 2, a, true)); }, bad); }
  }
  function xCount(g) { g.hc = g.g.ch ? g.g.ch.filter(function (c) { return Arr.hc[c.id]; }).length : 0; }
  function xTabs() {
    var h = "", n = X.gs.filter(function (g) { return xHid(g.id); }).length; ["Live TV", "Movies", "Series", "Hidden" + (n ? "  (" + n + ")" : ""), "Reset"].forEach(function (n, i) { h += '<div class="btn' + (X.z === "tabs" && X.tb === i ? " sel" : "") + (i === X.t ? " act" : "") + '" data-i="' + i + '">' + n + "</div>"; }); S.xtabs.innerHTML = h;
  }
  function xZone(z) { X.z = z; if (z === "tabs") X.tb = X.t; X.gl.focus = z === "g"; X.cl.focus = z === "c"; xTabs(); X.gl.draw(); X.cl.draw(); }
  function xChans(stay) {
    var it = X.gl.at(); if (!it) return; if (X.t) { xGroupMenu(); return; }
    X.open = it; X.cs = Arr.chans(it.g); S.xt.innerHTML = nice(it.name) + "  \u00B7  " + X.cs.length + " channels"; X.cl.set(X.cs, 0); if (!stay && X.cs.length) xZone("c"); else X.gl.draw();
  }
  function xSave(what) { if (what === "c") Arr.saveChan(X.open.id, X.cs.map(idOf)); else if (X.t) Arr.saveVod(X.t === 2, X.gs.map(idOf)); else Arr.saveOrder(X.gs.map(idOf)); }
  /** carries the row the remote stands on to another place */
  function xCarry(l, a, to) { var from = l.sel; to = clamp(to, 0, a.length - 1); if (to === from) return; a.splice(to, 0, a.splice(from, 1)[0]); l.items = a; l.sel = to; l.fit(Math.abs(to - from) > 1); }
  function xPick(what) { X.mv = what; (what === "g" ? X.gl : X.cl).draw(); toast("Picked up  \u2014  \u25B2\u25BC one place  \u00B7  \u25C4\u25BA ten places  \u00B7  OK to drop", 6000); }
  function xDrop() { if (!X.mv) return; var w = X.mv; X.mv = ""; xSave(w); (w === "g" ? X.gl : X.cl).draw(); toast("Dropped here", 1500); }
  function xGroupMenu() {
    var it = X.gl.at(), off, k; if (!it) return; off = xHid(it.id);
    menu(it.name, [{ t: "Move   \u25B2\u25BC", d: "mv" }, { t: "Move to the top", d: "top" }, { t: "Move to the end", d: "end" }, { t: off ? "Show this group" : "Hide this group", d: "hide" }, { t: "Rename", d: "name" }, { t: "Flag or emoji", d: "emo" }], function (m) {
      menuOff();
      if (m.d === "mv") xPick("g"); else if (m.d === "top" || m.d === "end") { xCarry(X.gl, X.gs, m.d === "top" ? 0 : X.gs.length - 1); X.gl.fit(true); xSave("g"); }
      else if (m.d === "hide") { if (X.t) { X.vh[it.id] = off ? 0 : 1; Arr.vSet("vh", X.t === 2, Object.keys(X.vh).filter(function (v) { return X.vh[v]; })); } else Arr.setHidden(it.id, !off); X.gl.draw(); xTabs(); toast(off ? "Shown" : "Hidden", 1500); }
      else if (m.d === "name") ask("Rename the group  (empty = the name it came with)", it.name, function (v) { xName(it, v); });
      else menu("In front of the name", EMOS.map(function (v) { return { t: v, h: '<span style="font-size:40px">' + nice(v) + "</span>", v: v }; }), function (q) { menuOff(); xName(it, q.v + " | " + it.name.replace(/^[^|]{1,14}\|\s*/, "").replace(/^[\s\u2000-\u2BFF\uD83C-\uD83E\uDC00-\uDFFF]+/, "")); }, 0);
    }, 0);
  }
  function xName(it, v) {
    var was = it.was || (V.cats[pn() + (X.t === 2 ? "_s" : "_m")] || []).filter(function (c) { return c.id === it.id; }).map(function (c) { return c.name; })[0] || it.name;
    Arr.rename(X.t, it.id, v && v !== was ? v : ""); it.name = v || was; X.gl.draw(); if (X.open === it) S.xt.innerHTML = nice(it.name) + "  \u00B7  " + X.cs.length + " channels";
  }
  function xChanMenu() {
    var c = X.cl.at(), off; if (!c) return; off = !!Arr.hc[c.id];
    menu(c.name, [{ t: "Move   \u25B2\u25BC", d: "mv" }, { t: "Move to the top", d: "top" }, { t: "Move to the end", d: "end" }, { t: off ? "Show this channel" : "Hide this channel", d: "hide" }], function (m) {
      menuOff(); if (m.d === "mv") xPick("c"); else if (m.d === "hide") xFlip(); else { xCarry(X.cl, X.cs, m.d === "top" ? 0 : X.cs.length - 1); X.cl.fit(true); xSave("c"); }
    }, 0);
  }
  function xFlip() { var c = X.cl.at(); if (!c) return; Arr.setChan(c.id, !Arr.hc[c.id]); xCount(X.open); X.cl.draw(); X.gl.draw(); }
  function xToHidden() { var i = -1; X.gs.forEach(function (g, k) { if (i < 0 && xHid(g.id)) i = k; }); if (i < 0) { toast("Nothing is hidden"); return; } X.gl.sel = i; xZone("g"); X.gl.top = i; X.gl.fit(); }
  function xReset() {
    menu("Reset the order?", [{ t: "Yes, everything as it came", d: 1 }, { t: "Cancel" }], function (m) { menuOff(); if (m.d) { Arr.reset(); again(); toast("The playlist's own order"); X.z = "g"; xTab(X.t); } }, 1);
  }
  function closeArr() { xDrop(); if (Arr.dirty) again(); openSet(); Z.zone = "rows"; Z.nav.focus = false; Z.list.focus = true; Z.nav.draw(); Z.list.draw(); }
  function keyArr(k) {
    var l = X.z === "c" ? X.cl : X.gl, d = { up: -1, down: 1, left: -10, right: 10, chup: -10, chdown: 10, rew: -10, ff: 10 }[k];
    if (X.mv) { if (d) xCarry(l, X.mv === "g" ? X.gs : X.cs, l.sel + d); else if (k === "ok" || k === "back" || k === "hold") xDrop(); return; }
    if (k === "exit") { if (Arr.dirty) again(); home(); return; }
    if (X.z === "tabs") {
      if (k === "left" || k === "right") { X.tb = clamp(X.tb + (k === "left" ? -1 : 1), 0, 4); xTabs(); }
      else if (k === "ok" || k === "down") { if (X.tb < 3 && X.tb !== X.t) { X.z = "g"; xTab(X.tb); } else if (X.tb === 3) xToHidden(); else if (X.tb === 4 && k === "ok") xReset(); else if (X.gs.length) xZone("g"); }
      else if (k === "back") closeArr();
      return;
    }
    if (k === "up" && l.sel === 0) xZone("tabs"); else if (k === "up" || k === "down") l.move(d);
    else if (k === "chup" || k === "chdown" || k === "ff" || k === "rew") l.move(d);
    else if (X.z === "g") {
      if (k === "left") { l.sel = l.sel ? 0 : l.items.length - 1; l.fit(); } else if (k === "ok" || k === "right" && !X.t) xChans(); else if (k === "hold" || k === "tools" || k === "info") xGroupMenu(); else if (k === "back") closeArr();
    }
    else if (k === "ok") xFlip(); else if (k === "hold" || k === "tools" || k === "info") xChanMenu(); else if (k === "left" || k === "back") xZone("g");
  }
  var EMOS = ("\uD83C\uDDEF\uD83C\uDDF4 \uD83C\uDDF8\uD83C\uDDE6 \uD83C\uDDE6\uD83C\uDDEA \uD83C\uDDF6\uD83C\uDDE6 \uD83C\uDDF0\uD83C\uDDFC \uD83C\uDDE7\uD83C\uDDED \uD83C\uDDF4\uD83C\uDDF2 \uD83C\uDDEA\uD83C\uDDEC \uD83C\uDDF1\uD83C\uDDE7 \uD83C\uDDF5\uD83C\uDDF8 \uD83C\uDDF8\uD83C\uDDFE \uD83C\uDDEE\uD83C\uDDF6 \uD83C\uDDFE\uD83C\uDDEA \uD83C\uDDF2\uD83C\uDDE6 \uD83C\uDDE9\uD83C\uDDFF \uD83C\uDDF9\uD83C\uDDF3 \uD83C\uDDF9\uD83C\uDDF7 \uD83C\uDDFA\uD83C\uDDF2 \uD83C\uDDE8\uD83C\uDDE6 \uD83C\uDDEC\uD83C\uDDE7 \uD83C\uDDEB\uD83C\uDDF7 \uD83C\uDDE9\uD83C\uDDEA \uD83C\uDDEA\uD83C\uDDF8 \uD83C\uDDEE\uD83C\uDDF9 \uD83C\uDDF5\uD83C\uDDF9 \uD83C\uDDE6\uD83C\uDDFA \uD83C\uDDF2\uD83C\uDDFD " +
    "\uD83C\uDF0D \uD83D\uDD25 \u2B50 \uD83D\uDCF0 \u26BD \uD83C\uDFC0 \uD83C\uDFC8 \u26BE \uD83C\uDFBE \uD83E\uDD4A \uD83C\uDFCE \uD83C\uDFAC \uD83D\uDCFA \uD83E\uDDF8 \uD83D\uDD4C \uD83C\uDFB5 \uD83C\uDF7F \uD83D\uDC51 \uD83D\uDC8E \u2705").split(" ");

  // ------------------------------------------------------------------ side panel and typing
  var M = { list: null, cb: null, root: null };
  /** a list on the right. Over a picture it floats (owner, 28 Dec 2026), elsewhere it is as high as the screen. Of a row: t its words (h the
   *  same with pictures), i an icon, v what it is set to, on the chosen one. "root" draws the first list again: Back in the lists
   *  that were opened from it goes there */
  function menu(title, items, cb, sel, root) {
    var flo = cur === "film" || cur === "two" || cur === "live" && L.full, k = sel || 0, n = Math.min(10, items.length), b = S.menu.querySelector(".in"), ics = items.some(function (it) { return it.i; });
    if (!M.list || M.flo !== flo) {
      M.flo = flo; b.style.height = "";
      M.list = new List(b, flo ? 74 : 92, flo ? 10 : 9, mkRow, function (e, it) {
        on(e, "act", !!it.on); e.lg.style.display = "none"; e.st.textContent = ""; e.nm._rt = 1; if (it.h) e.nm.setAttribute("data-raw", "1"); else e.nm.removeAttribute("data-raw"); e.nm.innerHTML = it.h || esc(tr(it.t)); if (!flo) return; if (!e.ic) { e.ic = el("div", "ic", e); e.vl = el("div", "vl", e); e.vl.setAttribute("dir", "auto"); }
        if (e.ic._i !== it.i) { e.ic._i = it.i; e.ic.innerHTML = it.i ? icon(it.i, 32) : ""; e.ic.style.display = it.i ? "" : "none"; } e.vl.textContent = it.on && it.v == null ? "\u2713" : it.v == null ? "" : it.v; on(e, "nov", !e.vl.textContent);
      }, 1);
    }
    if (!root && !title) title = ""; M.back = flo && !root ? M.root : null; if (root || !flo) M.root = root || null;
    on(S.menu, "flo", flo); on(S.menu, "ics", flo && ics); if (flo) { b.style.height = n * 74 + "px"; if (cur === "film") barOn(); }
    S.menu.querySelector("h2").innerHTML = (M.back ? '<em>\u2039</em>' : "") + nice(tr(title)); S.menu.querySelector("h2").style.display = title ? "" : "none"; if (sel == null) items.forEach(function (it, i) { if (it.on) k = i; });
    M.cb = cb; M.list.set(items, k); on(S.menu, "on", true);
  }
  function menuOff() { on(S.menu, "on", false); M.root = M.back = null; F.at = Date.now(); }
  function menuOn() { return S.menu.classList.contains("on"); }
  function keyMenu(k) {
    if (k === "up") M.list.move(-1); else if (k === "down") M.list.move(1); else if (k === "ok") { var it = M.list.at(); if (it) M.cb(it); }
    else if ((k === "back" || k === "left") && M.back) M.back(1); else if (k === "back" || k === "left" || k === "exit" || k === "right" && !M.flo) menuOff();
    else if (M.flo && cur === "film" && (k === "playpause" || k === "play" || k === "pause")) flipPlay();
  }
  var A = { cb: null };
  /** typing from the phone (owner, 30 Dec 2026): beside the box a code to scan; what is written on the phone's page stands in the box
   *  at once, and "Done" there is Done here. The site gives the code to this TV only, for ten minutes; no site, no code: the box is
   *  as it always was */
  var Phone = {
    my: null, t: 0, k: "", s: "",
    start: function (was) {
      var me = this, my; me.stop(); my = me.my = {}; if (!st.lists.length) return;
      req("POST", SITE + "/api/type", JSON.stringify({ code: code(), v: was }), function (r) {
        if (me.my !== my || !r || !r.qr) return; me.k = r.k; me.s = r.s; my.n = 0; my.at = Date.now(); me.draw(r); me.tick(my);
      }, function () { }, 12000);
    },
    draw: function (r) {
      var c = S.askqr.querySelector("canvas"), n = r.qr.length, z = 7, x = c.getContext("2d"), i, j; c.width = c.height = (n + 6) * z; x.fillStyle = "#fff"; x.fillRect(0, 0, c.width, c.height); x.fillStyle = "#0B1222";
      for (i = 0; i < n; i++) for (j = 0; j < n; j++) if (r.qr[i].charAt(j) === "1") x.fillRect((j + 3) * z, (i + 3) * z, z, z);
      S.askqr.querySelector("i").textContent = r.u.replace(/^https?:\/\//, ""); on(S.ask, "qr", true);
    },
    tick: function (my) {
      var me = this, age = Date.now() - my.at; clearTimeout(me.t); if (me.my !== my) return; if (age > 595000) { me.stop(); return; }
      me.t = setTimeout(function () {
        get(SITE + "/api/type?k=" + me.k + "&s=" + me.s + "&t=" + Date.now(), function (r) {
          if (me.my !== my) return; if (r && r.n > my.n) { my.n = r.n; my.at = Date.now(); S.ask.querySelector("input").value = r.v || ""; if (r.e) { askOff(true); return; } } me.tick(my);
        }, function (e) { if (me.my !== my) return; if (e === "HTTP 404") me.stop(); else me.tick(my); }, 8000);
      }, age > 90000 ? 2500 : 900);
    },
    stop: function () { clearTimeout(this.t); if (this.k) req("GET", SITE + "/api/type?off=1&k=" + this.k + "&s=" + this.s, null, function () { }, function () { }, 8000); this.k = this.s = ""; this.my = null; if (S.ask) on(S.ask, "qr", false); }
  };
  function ask(title, was, cb) { S.ask.querySelector("p").textContent = title; var i = S.ask.querySelector("input"); i.value = was || ""; A.cb = cb; on(S.ask, "on", true); setTimeout(function () { i.focus(); }, 60); Phone.start(i.value); }
  function askOff(ok) { if (!S.ask.classList.contains("on")) return; Phone.stop(); var i = S.ask.querySelector("input"), v = i.value.replace(/^\s+|\s+$/g, ""); i.blur(); on(S.ask, "on", false); W.focus(); if (ok && A.cb) A.cb(v); }

  // ------------------------------------------------------------------ Live TV
  // L.first: when a channel was put on from the list. The first OK plays it beside the list, only a second press of its
  // own makes it full screen (one press that the TV hands over twice does not count as two)
  var L = { first: 0, list: null, mode: "chans", g: null, sel: 0, playing: null, full: false, tries: [], ti: 0, again: 0 };
  var EXTRA = 3;
  function groupsNow() {
    var kid = Who.kid(), a = [{ id: "fav", name: "\u2605 Favorites", ch: favs().map(byAny).filter(function (c) { return Who.may(c); }) }, { id: "all", name: "All channels", ch: kid ? Who.fresh().every : allOpen() }, { id: "find", name: "\uD83D\uDD0D  Search channels", ch: null }];
    if (st.sports && !kid) a.push(st.sports);
    return a.concat(Who.groups());
  }
  /** every channel, without those of the groups the PIN keeps closed */
  function allOpen() { if (!Pin.on() || Pin.open) return st.all; var k = LS.get("locked_groups") || ""; if (st.openOf === st.all && st.openK === k) return st.openAll; var no = {}; st.groups.forEach(function (g) { if (Pin.locked(g)) g.ch.forEach(function (c) { no[c.id] = 1; }); }); st.openOf = st.all; st.openK = k; st.openAll = st.all.filter(function (c) { return !no[c.id]; }); return st.openAll; }
  function rowPaint(e, it, k) {
    if (L.mode === "groups") {
      e.className = "row g" + (it.ch ? "" : " one") + (L.g && it.id === L.g.id ? " act" : "") + (k === L.list.sel ? " sel" : "");
      e.lg.style.display = "none"; e.no.style.display = "none"; e.st.textContent = "";
      if (e._n !== it.name) { e._n = it.name; e.nm.innerHTML = nice(it.ch && it.id !== "fav" && it.id !== "all" ? it.name : tr(it.name)); } e.pg.textContent = it.ch ? tr(Pin.locked(it) ? "Locked" : "Total : " + it.ch.length) : ""; return;
    }
    e.className = "row" + (L.playing && it.id === L.playing.id ? " act" : "") + (k === L.list.sel ? L.mv ? " sel up" : " sel" : "");
    e.lg.style.display = ""; e.no.style.display = ""; logo(e.lg, it);
    if (e._n !== it.name) { e._n = it.name; e.nm.innerHTML = nice(it.name); } e.no.textContent = it.num; e.st.textContent = L.fav[it.id] ? "\u2605" : "";
    var o = G.got[pn() + "/" + it.id], i = o && o.list ? nowOf(o.list) : -1;
    e.pg.textContent = L.playing && it.id === L.playing.id ? "\u25BA " + (i >= 0 ? text(o.list[i], "a") : tr("Playing")) : i >= 0 ? text(o.list[i], "a") : "";
  }
  function openLive(which) {
    cover(null); Player.on(liveEvent); show("live"); L.full = false; on(S["s-live"], "full", false); on(S["s-live"], "list", false); Player.rect(852, 124, 1032, 580);
    if (!L.list) L.list = new List(S.lbox, 110, 8, mkRow, rowPaint, 1);
    S.lhead.textContent = tr("Loading channels\u2026"); S.lcount.textContent = ""; L.mode = "chans"; L.list.set([], 0); S.rname.textContent = ""; S.rprog.innerHTML = ""; S.pmsg.innerHTML = "";
    load(function () {
      if (cur !== "live") return;
      // (owner, 28 Dec 2026: "the choice must stay on the channel that plays"): the channel that was on, in the group it was
      // put on from; the group looked at last counts only when it has that channel, or when there is none
      var last = Number(LS.get("last_" + pn())), gs = groupsNow(), g = null, was = byAny(last); if (was && was.id < 0) was = null;
      if (which) gs.forEach(function (x) { if (x.id === which && x.ch) g = x; }); else g = was ? homeOf(was, LS.get("pgroup_" + pn())) || homeOf(was, LS.get("group_" + pn())) : null;
      if (!g && !which) gs.forEach(function (x) { if (x.id === LS.get("group_" + pn()) && x.ch) g = x; });
      if (which !== "fav" && (!g || !g.ch.length || Pin.locked(g))) { last = 0; g = Who.groups().filter(function (x) { return x.ch.length && !Pin.locked(x); })[0] || gs[1]; }
      group(g, last);
      var c = L.list.at(); if (c && which !== "fav") { L.pg = g; playLive(c); } else if (c) detail(c);
      if (L.auto) { L.auto = 0; if (L.playing) full(true); }
      if (which === "fav" && !g.ch.length) S.rname.textContent = tr("No favorites yet \u2014 hold OK on a channel");
    }, function (e) { if (cur === "live") { S.lhead.textContent = tr("Could not load the channels"); S.lcount.textContent = ""; S.rname.textContent = tr(e) + "  \u2014  " + tr("press Back, then Reload"); } });
  }
  /** the group a channel is in: the one asked for when it is there, else the first that has it (never "All channels" first) */
  function homeOf(c, id) {
    var gs = groupsNow(), g = null; function has(x) { return x.ch && x.ch.some(function (y) { return y.id === c.id; }); }
    if (id) { gs.forEach(function (x) { if (!g && x.id === id && has(x)) g = x; }); return g; }
    gs.forEach(function (x) { if (!g && x.id !== "all" && x.id !== "fav" && has(x)) g = x; }); gs.forEach(function (x) { if (!g && has(x)) g = x; }); return g;
  }
  function group(g, want) {
    var k = 0; L.g = g; L.mode = "chans"; L.fav = {}; favs().forEach(function (i) { L.fav[i] = 1; });
    g.ch.forEach(function (c, i) { if (c.id === want) k = i; });
    L.mv = 0; S.hold.textContent = g.id === "fav" ? "Hold OK  move, remove" : "Hold OK \u2605 Favorite"; on(S.left, "groups", false); S.lhead.innerHTML = nice(g.id === "fav" || g.id === "all" ? tr(g.name) : g.name); S.lhead.style.right = "130px"; S.lcount.textContent = g.ch.length;
    if (g.id !== "found") LS.set("group_" + pn(), g.id); L.list.set(g.ch, k); settle();
  }
  function showGroups() {
    var gs = groupsNow(), k = 0; gs.forEach(function (x, i) { if (L.g && x.id === L.g.id) k = i; });
    L.mode = "groups"; on(S.left, "groups", true); S.lhead.textContent = tr("Groups"); S.lcount.textContent = ""; L.list.set(gs, k);
  }
  // ---- what stands over the picture's place: a radio station's logo, or a match screen drawn here
  /** the match screens come as pictures made in one clock (owner, 27 Dec 2026, a TV in Dallas: "can the listings be in
   *  Dallas time?"). The same matches come as data too (sports_boards.json, world times): drawn here in this TV's own
   *  clock, wherever it is, over the reel, which goes on playing its music. No data = the reel's own picture, as before */
  var B = { c: null, key: "", rows: null, all: null, at: 0, pages: [], i: 0, t: 0 }, DAY = ["\u0627\u0644\u0623\u062D\u062F", "\u0627\u0644\u0627\u062B\u0646\u064A\u0646", "\u0627\u0644\u062B\u0644\u0627\u062B\u0627\u0621", "\u0627\u0644\u0623\u0631\u0628\u0639\u0627\u0621", "\u0627\u0644\u062E\u0645\u064A\u0633", "\u0627\u0644\u062C\u0645\u0639\u0629", "\u0627\u0644\u0633\u0628\u062A"];
  function place() {
    var r = L.full ? [0, 0, 1920, 1080] : [852, 124, 1032, 580], a = S.still.style, b = S.board.style, z = "scale(" + r[2] / 1280 + ")";
    a.left = r[0] + "px"; a.top = r[1] + "px"; a.width = r[2] + "px"; a.height = r[3] + "px"; b.left = r[0] + "px"; b.top = r[1] + "px"; b.webkitTransform = z; b.transform = z;
  }
  // the clock over the picture: at the bottom, where no channel has its mark, unless the viewer puts it elsewhere; away
  // while the band is up (that has the time on it)
  var SPOT = [["br", "Bottom right"], ["bl", "Bottom left"], ["tr", "Top right"], ["tl", "Top left"]];
  function spot() { var v = LS.get("set_clock_at"); return SPOT.some(function (x) { return x[0] === v; }) ? v : "br"; }
  function corner() {
    var p = spot(), e = S.pclock.style; e.top = p.charAt(0) === "t" ? "32px" : "auto"; e.bottom = p.charAt(0) === "t" ? "auto" : "34px"; e.right = p.charAt(1) === "r" ? "56px" : "auto"; e.left = p.charAt(1) === "r" ? "auto" : "56px"; on(S.pclock, "lf", p.charAt(1) === "l");
    e.visibility = cur === "live" && L.full && sw("clock") && !S.osd.classList.contains("on") && !(B.pages.length && S.board.style.visibility === "inherit") ? "visible" : "hidden";
  }
  function cover(c) {
    var m = c && /\/stream\/(?:dubai_)?([a-z0-9_]+)\.m3u8/.exec(c.url || ""); B.c = c; B.key = m ? m[1] : ""; clearInterval(B.t); S.board.style.visibility = "hidden"; B.pages = []; corner();
    if (c && radio(c)) { S.still.innerHTML = '<img src="' + esc(c.logo) + '" onerror="this.style.display=\'none\'"><b dir="auto">' + nice(c.name) + "</b>"; S.still.style.visibility = "inherit"; } else S.still.style.visibility = "hidden";
    place(); if (!m || B.key === "ain_fm") return;
    B.i = 0; boards(function () { if (B.c !== c) return; cut(); draw(); clearInterval(B.t); B.t = setInterval(turnPage, 12000); });
  }
  function boards(ok) {
    if (B.all && Date.now() - B.at < 240000) { ok(); return; }
    get(RAW + "sports_boards.json?t=" + Math.floor(Date.now() / 240000), function (v) { B.all = v; B.at = Date.now(); ok(); }, function () { if (B.all) ok(); }, 15000);
  }
  function midnight(sec, plus) { var d = new Date(sec * 1000); return new Date(d.getFullYear(), d.getMonth(), d.getDate() + (plus || 0)).getTime() / 1000; }
  /** the coming days' matches by this TV's own days, eight to a page; one still on from yesterday stands with today's */
  function cut() {
    var l = B.all && B.all[B.key], now = Date.now() / 1000, today = midnight(now), by = {}, days, out = []; B.pages = []; if (!l) return;
    l.forEach(function (r) { var d = midnight(r[0]); if (d < today) { if (r[0] + r[1] * 60 <= now) return; d = today; } (by[d] = by[d] || []).push(r); });
    days = Object.keys(by).map(Number).sort(function (a, b) { return a - b; }); if (!days.length) days = [today];
    days.forEach(function (d) { var a = by[d] || [], n = Math.max(1, Math.ceil(a.length / 8)), i; for (i = 0; i < n; i++) out.push({ d: d, rows: a.slice(i * 8, i * 8 + 8), p: i + 1, n: n }); }); B.pages = out;
  }
  function turnPage() { if (cur !== "live" || !B.c || L.playing !== B.c) { clearInterval(B.t); S.board.style.visibility = "hidden"; return; } var c = B.c; B.i++; if (B.i >= B.pages.length) { B.i = 0; boards(function () { if (B.c === c) { cut(); draw(); } }); } else draw(); }
  function draw() {
    var g = B.pages[B.i]; if (!g) { S.board.style.visibility = "hidden"; return; }
    var now = Date.now() / 1000, today = midnight(now), d = new Date(g.d * 1000), away = Math.round((g.d - today) / 86400), h, y = 88;
    h = '<svg width="1280" height="720" viewBox="0 0 1280 720">'; [["#1A80C4", -260, 300], ["#22B0A8", 40, 290], ["#60D68A", 330, 300], ["#804AE2", 620, 360], ["#1A80C4", 980, 420]].forEach(function (q) { h += '<path fill="' + q[0] + '" d="M' + q[1] + " 720L" + (q[1] + q[2]) + " 720L" + (q[1] + q[2] + 720) + " 0L" + (q[1] + 720) + ' 0Z"/>'; });
    h += '</svg><div class="chip" dir="rtl">' + (away === 0 ? "\u0627\u0644\u064A\u0648\u0645 \u00B7 " : away === 1 ? "\u063A\u062F\u064B\u0627 \u00B7 " : "") + DAY[d.getDay()] + ' <span dir="ltr">' + two(d.getDate()) + "." + two(d.getMonth() + 1) + "." + d.getFullYear() + "</span>" + (g.n > 1 ? ' \u00B7 <span dir="ltr">' + g.p + "/" + g.n + "</span>" : "") + '</div><div class="zone" dir="rtl">\u0628\u062A\u0648\u0642\u064A\u062A \u0627\u0644\u062A\u0644\u0641\u0632\u064A\u0648\u0646 \u00B7 <span dir="ltr">' + hhmm(now) + "</span></div>";
    if (!g.rows.length) h += '<div class="none" dir="rtl">\u0644\u0627 \u062A\u0648\u062C\u062F \u0645\u0628\u0627\u0631\u0627\u0629 \u0645\u0639\u0644\u0646\u0629 \u0627\u0644\u064A\u0648\u0645</div>';
    g.rows.forEach(function (r) {
      var live = now >= r[0] && now < r[0] + r[1] * 60, over = now >= r[0] + r[1] * 60, a = r[2] || r[3], b = r[2] ? r[3] : "";
      h += '<div class="mr' + (live ? " live m" : over ? " over m" : "") + (b ? "" : " one") + '" style="top:' + y + 'px"><span class="tm">' + hhmm(r[0]) + "</span>" + (live ? '<span class="mk">\u0645\u0628\u0627\u0634\u0631</span>' : over ? '<span class="mk">\u0627\u0646\u062A\u0647\u0649</span>' : "") + '<div class="bx"><div class="b1" dir="' + way(a) + '" style="text-align:left">' + esc(a) + "</div>" + (b ? '<div class="b2" dir="' + way(b) + '" style="text-align:left">' + esc(b) + "</div>" : "") + '</div><span class="wh" dir="ltr">' + esc(r[4]) + "</span></div>"; y += 71;
    });
    S.board.innerHTML = h + '<div class="pgs" style="width:' + Math.round((B.i + 1) / B.pages.length * 1280) + 'px"></div>'; S.board.style.visibility = "inherit"; corner();
  }
  function hhmm(sec) { var d = new Date(sec * 1000); return two(d.getHours()) + ":" + two(d.getMinutes()); }
  var setT = 0;
  /** the choice stopped on a channel: its programme, and what is on now for the rows around it */
  function settle() {
    clearTimeout(setT);
    setT = setTimeout(function () {
      if (cur !== "live" || L.mode !== "chans") return;
      var c = L.list.at(); if (c) detail(c);
      L.list.seen().forEach(function (x) { guide(x, function () { clearTimeout(L.pt); L.pt = setTimeout(function () { if (cur === "live" && L.mode === "chans") L.list.draw(); }, 120); }); });
    }, 280);
  }
  function detail(c) {
    L.shown = c; S.rname.innerHTML = '<span style="margin-right:34px">' + c.num + "</span>" + nice(c.name);
    guide(c, function (l) { if (L.shown !== c || cur !== "live") return; progs(l); });
  }
  function progs(l) {
    if (L.shown && L.shown.id < 0) { S.rprog.innerHTML = ""; return; }
    var i = nowOf(l), t = Date.now() / 1000, h = "", n, j, more = [];
    if (i < 0) { for (j = 0; j < l.length; j++) if (l[j].s > t) { i = j - 1; break; } if (i < 0 && !(l[0] && l[0].s > t)) { S.rprog.innerHTML = '<div style="font-size:34px;color:#C9D2E3">' + tr("No guide") + "</div>"; return; } }
    if (i >= 0 && l[i].e > t) { n = l[i]; h += '<div class="pnow"><div class="pl"><span class="tag">' + tr("NOW") + '</span><span class="tm">' + hm(n.s) + " \u2013 " + hm(n.e) + '</span><span dir="auto">' + esc(text(n, "a")) + '</span></div><div class="ds" dir="auto">' + esc(text(n, "b")) + '</div><div class="bar"><i style="width:' + clamp((t - n.s) / (n.e - n.s) * 100, 0, 100) + '%"></i></div></div>'; }
    n = l[i + 1]; if (n) h += '<div class="pnext"><div class="pl" style="top:12px"><span class="tag">' + tr("NEXT") + '</span><span class="tm">' + hm(n.s) + " \u2013 " + hm(n.e) + '</span><span dir="auto">' + esc(text(n, "a")) + "</span></div></div>";
    for (j = i + 2; j < l.length && more.length < 3; j++) more.push("<span><b>" + hm(l[j].s) + '</b>&nbsp; <span dir="auto">' + esc(text(l[j], "a")) + "</span></span>");
    if (more.length) h += '<div class="pls">' + more.join("") + "</div>";
    S.rprog.innerHTML = h;
  }
  // ------------------------------------------------------------------ a video that does not start (owner, 29 Dec 2026: "is this from you or from the
  // provider?"): the TV looks for the reason itself and writes it, and tries again by itself: three times, each a little
  // later (a provider that is asked too often shuts the door). OK tries at once
  var Why = {
    o: null, n: 0, t: 0, x: null, WAIT: [10, 20, 40],
    halt: function () { var x = this.x; clearInterval(this.t); if (this.o) this.o.dead = 1; this.o = this.x = null; if (x) try { x.abort(); } catch (e) { } },
    /** a picture came, or something else was chosen: nothing is counted any more */
    clear: function () { this.halt(); this.n = 0; },
    go: function () { var o = this.o; if (!o) return false; this.halt(); o.go(); return true; },
    draw: function () { var o = this.o; if (o) o.put("<b>" + esc(o.l || (o.live ? "This channel did not start" : "This video did not start")) + "</b><i>" + (!o.l ? "Looking for the reason\u2026" : o.a ? "Trying again in " + o.left + " s &nbsp;\u00B7&nbsp; OK = now" : "OK = try again") + "</i>" + (o.d ? "<u>" + esc(o.d) + "</u>" : "")); },
    /** o: u the address, d the player's own word, live, own (an address that is not the provider's), still() nothing else was chosen, put(html), go() */
    start: function (o) {
      var me = this; me.halt(); me.o = o; o.l = ""; o.a = me.n < me.WAIT.length; o.left = me.WAIT[me.n] || 0; me.n++; me.draw();
      setTimeout(function () { if (me.o === o) me.look(o, function (l, a) { if (me.o !== o) return; o.l = l; if (a === false) o.a = false; me.draw(); }); }, 1500);   // the place at the provider is given back first
      me.t = setInterval(function () { if (me.o !== o) return; if (!o.still()) { me.halt(); return; } if (!o.l || !o.a || D.hidden) return; if (--o.left <= 0) me.go(); else me.draw(); }, 1000);
    },
    /** what a server says about an address: 200, 404, ...; 0 = nothing came in time */
    knock: function (o, u, ms, cb) {
      var me = this, x = me.x = new XMLHttpRequest(), over = 0, t; function end(n) { if (over) return; over = 1; clearTimeout(t); try { x.abort(); } catch (e) { } if (!o.dead) cb(n); }
      try { x.open("GET", u, true); if (!/m3u8|\/api\//.test(u)) x.setRequestHeader("Range", "bytes=0-1"); x.onreadystatechange = function () { if (x.readyState >= 2) end(x.status); }; x.onerror = function () { end(0); }; t = setTimeout(function () { end(0); }, ms); x.send(); } catch (e) { end(0); }
    },
    /** the account as the provider itself has it (the relay only tells where the provider is); null = no answer */
    account: function (o, cb, of) {
      var me = this, p = of || st.pl, q = "/player_api.php?username=" + encodeURIComponent(p.user) + "&password=" + encodeURIComponent(p.pass), k = LS.obj("ng_origin_" + p.name, null), x, t, over = 0;
      function read(b, bad) { me.x = get(b + q, function (r) { if (o.dead) return; if (r && r.user_info) cb(r.user_info); else bad(); }, function () { if (!o.dead) bad(); }, 9000); }
      function end(u) { if (over) return; over = 1; clearTimeout(t); try { x.abort(); } catch (e) { } if (o.dead) return; var m = /^(https?:\/\/[^\/]+)\/player_api\.php/.exec(u || ""); if (m && m[1] !== p.server) read(m[1], function () { cb(null); }); else cb(null); }
      function where() { try { x = me.x = new XMLHttpRequest(); x.open("GET", p.server + q + "&action=where", true); x.onreadystatechange = function () { if (x.readyState >= 2 && x.status) end(x.responseURL); }; x.onerror = function () { end(""); }; t = setTimeout(function () { end(""); }, 9000); x.send(); } catch (e) { end(""); } }
      if (k && k.o && k.f === p.server) read(k.o, where); else where();
    },
    /** cb(what to write, false = trying again would change nothing) */
    look: function (o, cb) {
      var me = this;
      function net(l) { me.knock(o, SITE + "/api/epg-ask", 7000, function (n) { cb(n ? l : "No internet on this TV"); }); }
      function file() {
        me.knock(o, o.u, 12000, function (n) {
          if (n === 404 || n === 410) cb(o.live ? "This channel is off at the provider right now" : "The provider does not have this video any more", !!o.live);
          else if (n >= 500) cb("The provider\u2019s video server is down  (" + n + ")"); else if (n >= 300) cb("The provider refused this " + (o.live ? "channel" : "video") + "  (" + n + ")");
          else if (!n) net("The provider\u2019s video server is not answering"); else if (o.live) cb("The provider sends no picture on this channel right now"); else cb(me.n > 1 ? "This TV cannot play this file" : "The provider\u2019s video server was slow", me.n < 2);
        });
      }
      if (o.own) { me.knock(o, o.u, 12000, function (n) { if (n) cb("This channel sends nothing right now"); else net("This channel is not answering"); }); return; }
      me.account(o, function (i) {
        if (!i) { net("The provider is not answering"); return; }
        var s = String(i.status || "Active"), ok = /^active$/i.test(s), e = Number(i.exp_date) || 0, m = Number(i.max_connections) || 0, a = Number(i.active_cons) || 0;
        if (String(i.auth) === "0") cb("The provider does not accept this login", false); else if (!ok || e && e * 1000 < Date.now()) cb("The provider says: this login is " + (ok ? "expired" : s.toLowerCase()), false);
        else if (m && a >= m) cb("This login is in use on another device  (" + a + " of " + m + ")"); else file();
      });
    }
  };
  /** t: a text, or {h: html} for the reason why nothing plays */
  function pmsg(t) { var h = t ? t.h ? '<span class="why">' + t.h + "</span>" : "<span>" + esc(t) + "</span>" : ""; S.pmsg.innerHTML = L.full ? "" : h; S.fmsg.innerHTML = L.full ? h : ""; L.note = t; }
  function playLive(c, again) {
    if (again) Why.halt(); else Why.clear(); subOff(); L.playing = c; clearTimeout(L.rw); L.rw = 0; L.tries = liveUrls(c, null, true); L.ti = 0; if (!again) L.again = 0; L.ok = false;
    if (!L.pg || L.pg.id === "found" || !L.pg.ch.some(function (y) { return y.id === c.id; })) L.pg = homeOf(c);   // found by a search: its own group is the one to come back to
    if (c.id > 0) { LS.set("last_" + pn(), String(c.id)); LS.set("last_" + pn() + "_n", c.name); if (L.pg) LS.set("pgroup_" + pn(), L.pg.id); } if (!again && !(Pin.on() && L.pg && (Pin.adult(L.pg.name) || Pin.list().indexOf(String(L.pg.id)) >= 0))) seen(c);
    pmsg("Loading\u2026"); openWay(); cover(c); Now.say("live", c.name); if (cur === "live") L.list.draw(); if (L.full) band(c);
  }
  /** the way the channel is tried now; one that was never tried must be quick */
  function openWay() { var w = L.tries.w && L.tries.w[L.ti]; L.t0 = Date.now(); Player.open(L.tries[L.ti], 0, true); if (w && L.ti < L.tries.length - 1 && Zap.fine && Zap.fresh(w)) Player.hurry(Zap.WAIT); }
  function liveEvent(e, d, t) {
    if (cur !== "live" || !L.playing) return;
    if (e === "sub") { sub(d, t); return; }
    if (e === "time" || e === "go") { if (e === "time" && !L.ok) { L.ok = true; Why.clear(); L.again = 0; L.heard = 0; clearTimeout(L.ht); L.ht = setTimeout(function () { L.heard = 1; }, 8000); if (L.tries.w && L.t0) { Zap.note(L.tries.w, L.ti, Date.now() - L.t0); L.t0 = 0; } pickTracks(false); } if (L.ok || e === "go") pmsg(""); }
    else if (e === "wait") { if (L.ok) { pmsg("Loading\u2026"); if (L.heard) { if (L.tries.w) Zap.stop(); Slow.wait(); } } }
    else if (e === "error" || e === "end") {
      // the TV says it twice (an error, and that the stream ended): the first word counts, and the channel is opened once
      if (L.rw) return; L.why = d || "stopped"; var c = L.playing, once = function (ms) { L.rw = setTimeout(function () { L.rw = 0; if (L.playing === c && cur === "live" && L.tries[L.ti]) openWay(); }, ms); };
      if (L.ok) { if (L.again++ < 5) { pmsg("Reconnecting\u2026"); L.ok = false; once(1200); return; } }
      else if (++L.ti < L.tries.length) { pmsg("Trying another way\u2026"); once(300); return; }
      Player.stop(); Now.stop();
      Why.start({ u: L.tries.w ? Zap.url(st.pl, c.id, "rh") : L.tries[0].replace(/^sound:/, ""), d: L.why, live: 1, own: !!c.url, still: function () { return cur === "live" && L.playing === c && Player.state() === "none"; }, put: function (h) { pmsg({ h: h }); }, go: function () { playLive(c, true); } });
    }
  }
  function full(yes) {
    egpOff(); L.full = yes; on(S["s-live"], "full", yes); on(S["s-live"], "list", false);
    corner(); setTimeout(place, 0);
    toPlaying();   // both ways: the arrows go on from the channel that plays, and the list comes back on it
    if (yes) { Player.rect(0, 0, 1920, 1080); band(L.playing); } else { Player.rect(852, 124, 1032, 580); osdOff(); L.list.draw(); settle(); }
    pmsg(L.note);
  }
  function hop(d) { if (!L.g || !L.g.ch.length) return; var a = L.g.ch, k = -1; a.forEach(function (c, i) { if (L.playing && c.id === L.playing.id) k = i; }); k = L.playing && L.playing.ext ? clamp(L.list.sel, 0, a.length - 1) : (k + d + a.length) % a.length; L.list.sel = k; L.list.fit(true); playLive(a[k]); }
  /** the choice back on the channel that plays, in the group it was put on from, wherever the search had stopped (as on
   *  Android); false when it is there already */
  function toPlaying() {
    var c = L.playing, s = L.list.at(), g; if (!c || !st.groups) return false;
    g = L.pg && L.pg.id !== "found" && homeOf(c, L.pg.id) || homeOf(c) || (st.sports && st.sports.ch.indexOf(c) >= 0 ? st.sports : null);
    if (!g || L.mode === "chans" && L.g && L.g.id === g.id && s && s.id === c.id) return false;
    group(g, c.id); return true;
  }
  function keyLive(k, n) {
    if (n != null) { digit(n); return; }
    if (L.full) { keyFull(k); return; }
    var c = L.list.at();
    if (L.mv) { var d = { up: -1, down: 1, left: -10, right: 10, chup: -10, chdown: 10 }[k]; if (d) favCarry(L.list.sel + d); else if (k === "ok" || k === "back" || k === "hold") favDrop(); return; }
    if (k === "up") { if (!L.list.move(-1) && L.list.items.length > 8) { L.list.sel = L.list.items.length - 1; L.list.fit(); } settle(); }
    else if (k === "down") { if (!L.list.move(1) && L.list.items.length > 8) { L.list.sel = 0; L.list.fit(); } settle(); }
    else if (k === "chdown" || k === "ff") { L.list.move(8); settle(); } else if (k === "chup" || k === "rew") { L.list.move(-8); settle(); }
    else if (k === "left") { if (L.mode === "groups") ends(); else if (st.groups) showGroups(); }
    else if (k === "right") { if (L.mode === "groups") { if (L.g) group(L.g, L.playing ? L.playing.id : 0); else openGroup(c); } else if (L.playing) full(true); }
    else if (k === "ok") { if (L.mode === "groups") openGroup(c); else if (c) { if (L.playing && L.playing.id === c.id && Player.state() !== "none") { if (Date.now() - L.first > 150) full(true); } else { L.first = Date.now(); L.pg = L.g; playLive(c); detail(c); } } }
    else if (k === "hold" && L.mode === "chans" && L.g && L.g.id === "fav") favMenu();
    else if (k === "hold" || k === "yellow") { if (L.mode === "chans" && c) { L.fav[c.id] = flip(c) ? 1 : 0; L.list.draw(); } }
    // Back: the groups close; then the choice returns to the channel that plays; then Home
    else if (k === "back") { if (L.mode === "groups" && L.g) { if (!toPlaying()) group(L.g, 0); return; } if (st.groups && toPlaying()) return; L.playing = null; home(); }
    else if (k === "search") search(); else if (k === "prev") before();
    else if (k === "exit") { L.playing = null; home(); }
    else if (k === "stop") { Player.stop(); Now.stop(); L.playing = null; cover(null); pmsg(""); L.list.draw(); }
  }
  // hold OK in Favorites: the row is picked up and the arrows carry it, or it leaves Favorites
  function favMenu() {
    var c = L.list.at(); if (!c) return;
    menu(c.name, [{ t: "Move   \u25B2\u25BC", d: "mv" }, { t: "Move to the top", d: "top" }, { t: "Move to the end", d: "end" }, { t: "\u2605 Remove from Favorites", d: "out" }], function (m) {
      menuOff();
      if (m.d === "mv") { L.mv = 1; L.list.draw(); toast("Picked up  \u2014  \u25B2\u25BC one place  \u00B7  OK to drop", 6000); }
      else if (m.d === "out") { var k = L.list.sel; flip(c); L.g = { id: "fav", name: L.g.name, ch: groupsNow()[0].ch }; S.lcount.textContent = L.g.ch.length; L.fav[c.id] = 0; L.list.set(L.g.ch, Math.min(k, L.g.ch.length - 1)); if (L.g.ch.length) settle(); }
      else { favCarry(m.d === "top" ? 0 : L.g.ch.length - 1); favDrop(); }
    }, 0);
  }
  function favCarry(to) { var a = L.g.ch, l = L.list, from = l.sel; to = clamp(to, 0, a.length - 1); if (to === from) return; a.splice(to, 0, a.splice(from, 1)[0]); l.items = a; l.sel = to; l.fit(); }
  function favDrop() {
    L.mv = 0; var now = L.g.ch.map(function (c) { return String(c.id); });   // those of other playlists keep their places among them
    LS.set("favs_order", JSON.stringify(keep(now, favs()))); L.list.draw(); toast("Dropped here", 1500);
  }
  /** \u25C4 in the groups: to the first one, and from the first to the last (as on Android) */
  function ends() { L.list.sel = L.list.sel ? 0 : L.list.items.length - 1; L.list.fit(); }
  function openGroup(g) { if (!g) return; if (!g.ch) { search(); return; } if (Pin.locked(g)) { openLocked(g, function () { openGroup(g); }); return; } if (!g.ch.length) { toast("This group is empty"); return; } group(g, L.playing ? L.playing.id : 0); }
  function keyFull(k) {
    if (S.egp.classList.contains("on")) { keyEgp(k); return; } if (O.on) { keyStrip(k); return; }
    var listOn = S["s-live"].classList.contains("list"), c = L.list.at(); if (!listOn && (k === "ok" || k === "play" || k === "playpause") && Why.go()) return;
    if (listOn) {
      if (k === "up") { L.list.move(-1); settle(); } else if (k === "down") { L.list.move(1); settle(); } else if (k === "chdown") { L.list.move(8); settle(); } else if (k === "chup") { L.list.move(-8); settle(); }
      else if (k === "left") { if (L.mode === "chans") showGroups(); else ends(); } else if (k === "right") { if (L.mode === "groups") openGroup(c); else { on(S["s-live"], "list", false); toPlaying(); } }
      else if (k === "ok") { if (L.mode === "groups") openGroup(c); else if (c) { on(S["s-live"], "list", false); if (!L.playing || c.id !== L.playing.id) { L.pg = L.g; playLive(c); } } }
      else if (k === "hold" && c && L.mode === "chans") { L.fav[c.id] = flip(c) ? 1 : 0; L.list.draw(); }
      else if (k === "back") { on(S["s-live"], "list", false); toPlaying(); }
      return;
    }
    if (k === "up" || k === "down") hop((k === "up") === sw("zap_invert") ? -1 : 1); else if (k === "chup" || k === "chdown") hop(k === "chup" ? 1 : -1);
    else if (k === "ok") strip(); else if (k === "info") band(L.playing); else if (k === "prev") before();
    else if (k === "left" || k === "list") { osdOff(); if (!toPlaying()) L.list.draw(); on(S["s-live"], "list", true); settle(); }
    else if (k === "right") openEgp(); else if (k === "hold" || k === "tools" || k === "red") options();
    else if (k === "yellow") { flip(L.playing); }
    else if (k === "playpause" || k === "play" || k === "pause") { if (Player.state() === "paused") Player.resume(); else if (k !== "play") { Player.pause(); toast("Paused"); } }
    else if (k === "back" || k === "stop" || k === "exit") full(false);
  }
  function options(again) {
    osdOff(); MV.ready(); var c = L.playing, q = c.id > 0 ? qualities(c).length : 0;
    var a = [{ i: isFav(c.id) ? "star" : "star0", t: isFav(c.id) ? "In Favorites" : "Add to Favorites", v: isFav(c.id) ? "\u2713" : "", d: "fav" }, { i: "clock", t: "Last channels", d: "last" }, { i: "search", t: "Search", d: "find" }].concat(Old.now(c) ? [{ i: "back2", t: "From the start", d: "old" }] : [], MV.can() ? [{ i: "two", t: "Multiview", d: "two" }] : [], [{ i: "frame", t: "Picture", v: PIC[Player.mode()], d: "mode" }, { i: "sound", t: "Audio", v: trackNow("AUDIO"), d: "AUDIO" }, { i: "subs", t: "Subtitles", v: trackNow("TEXT"), d: "TEXT" }]);
    if (q > 1) a.push({ i: "hq", t: "Quality", v: String(q), d: "q" });
    a.push({ i: "moon", t: "Sleep timer", v: sleepLeft(), d: "sleep" }, { i: "eye", t: "Night mode", d: "night" }, { i: "guide", t: "Guide of this channel", v: Old.days(c) ? Old.said(c) : "", d: "egp" }, { i: "guide", t: "TV Guide", d: "gd" }, { i: "list", t: "Channels", d: "list" }, { i: "info", t: "Info", d: "info" }, { i: "reload", t: "Try this channel again", d: "again" });
    menu(c.name, a, function (m) {
      M.rk = M.list.sel;
      if (m.d === "AUDIO" || m.d === "TEXT") trackMenu(m.d); else if (m.d === "mode") modeMenu(); else if (m.d === "q") qualityMenu(); else if (m.d === "night") nightMenu(); else if (m.d === "sleep") sleepMenu(); else if (m.d === "info") infoMenu("Info"); else if (m.d === "two") MV.open(L.playing);
      else { menuOff(); if (m.d === "fav") flip(L.playing); else if (m.d === "old") { q = Old.now(L.playing); if (q) Old.play(L.playing, q, "live"); } else if (m.d === "last") { if (!L.full) full(true); strip(); } else if (m.d === "egp") { if (!L.full) full(true); openEgp(); } else if (m.d === "gd") openGuide(); else if (m.d === "find") { full(false); search(); } else if (m.d === "list") keyFull("left"); else playLive(L.playing); }
    }, again === 1 ? clamp(M.rk || 0, 0, a.length - 1) : 0, options);
  }
  function trackNow(type) { if (type === "TEXT") return F.sub || "Off"; var a = Player.tracks(type), i; for (i = 0; i < a.length; i++) if (a[i].on) return a[i].label; return a.length ? a[0].label : "\u2014"; }
  function trackMenu(type) {
    var a = Player.tracks(type); if (!a.length || type === "AUDIO" && a.length < 2) { menuOff(); toast(type === "AUDIO" ? "One sound only" : "No subtitles here"); return; }
    a = a.map(function (x) { return { t: x.label, on: type === "TEXT" ? x.label === F.sub : x.on, x: x }; }); if (type === "TEXT") a.unshift({ t: "Off", off: 1, on: !F.sub });
    menu(type === "AUDIO" ? "Audio" : "Subtitles", a, function (m) {
      if (m.off) { F.sub = ""; LS.del("set_sub"); Player.quiet(true); subOff(); } else { if (type === "TEXT") { F.sub = m.x.label; LS.set("set_sub", F.sub); Player.quiet(false); } else LS.set("set_aud", m.x.label); Player.track(m.x); } menuOff();
    });
  }
  var digs = "", digT = 0;
  function digit(n) {
    if (!st.groups || L.mode === "groups" && !L.full) return;
    digs = (digs + n).slice(-5); S.num.textContent = digs; S.num.style.visibility = "visible"; clearTimeout(digT);
    digT = setTimeout(function () {
      var w = Number(digs), c = null, g = null; digs = ""; S.num.style.visibility = "hidden";
      L.g.ch.forEach(function (x) { if (!c && x.num === w) { c = x; g = L.g; } });
      if (!c) openGroups().forEach(function (o) { o.ch.forEach(function (x) { if (!c && x.num === w) { c = x; g = o; } }); });
      if (!c) { toast("No channel " + w); return; } if (g !== L.g || !L.full) group(g, c.id); else { L.list.sel = g.ch.indexOf(c); L.list.fit(true); } L.pg = g; playLive(c);
    }, 1600);
  }
  function openSports() {
    toast("Loading\u2026", 15000);
    req("GET", screensUrl(), null, function (t) {
      screens(t); S.toast.style.visibility = "hidden"; if (!st.scr) { toast("Nothing to show now"); return; } st.sports = st.scr; L.playing = null; openLive("sports");
    }, function (e) { toast("Could not load: " + e); }, 20000, true);
  }
  function search() {
    ask("Search channels", "", function (q) {
      if (q.length < 2) return;
      function go() {
        var w = flat(q).toLowerCase().split(" "), seen = {}, out = [];
        openGroups().forEach(function (g) { g.ch.forEach(function (c) { if (seen[c.id]) return; var n = flat(c.name).toLowerCase(); for (var i = 0; i < w.length; i++) if (n.indexOf(w[i]) < 0) return; seen[c.id] = 1; out.push(c); }); });
        if (!out.length) { toast("Nothing found for \u201C" + q + "\u201D"); return; }
        if (cur !== "live") { L.playing = null; Player.on(liveEvent); Player.rect(852, 124, 1032, 580); if (!L.list) L.list = new List(S.lbox, 110, 8, mkRow, rowPaint, 1); L.full = false; on(S["s-live"], "full", false); show("live"); S.rname.textContent = ""; S.rprog.innerHTML = ""; pmsg(""); }
        group({ id: "found", name: "\uD83D\uDD0D " + q, ch: out }, 0);
      }
      if (!st.groups) toast("Loading channels\u2026", 20000);
      load(function () { S.toast.style.visibility = "hidden"; go(); }, function (e) { toast("Could not load the channels: " + e); });
    });
  }

  // ------------------------------------------------------------------ the band over the picture
  var osdT = 0;
  function osdOff() { clearTimeout(osdT); on(S.osd, "on", false); on(S.osd, "strip", false); O.on = 0; S.fmsg.innerHTML = ""; if (Why.o) Why.draw(); corner(); }
  function q$(c) { return S.osd.querySelector(c); }
  // OK over the picture (as on Android): what is on, and the last channels along the bottom; down for the options
  var O = { on: 0, a: [], k: 0 };
  function strip() {
    if (!L.playing) return; band(L.playing); O.on = 1; O.k = 0; on(S.osd, "strip", true);
    O.a = hist().filter(function (i) { return i !== L.playing.id; }).map(byAny).filter(function (c) { return !!c; }).slice(0, 7);
    q$(".lc").textContent = O.a.length ? "Last channels" : "No other channel watched yet"; var box = q$(".tl"); box.innerHTML = "";
    O.a.forEach(function (c, i) {
      var e = el("div", "rt", box), l = el("div", "lg", e), a = el("div", "a", e), b = el("div", "b", e); e.style.left = i * 249 + "px"; e.setAttribute("data-k", i);
      l.img = el("img", "", l); l.tx = el("span", "", l); l.img.onerror = function () { l.img.style.display = "none"; l.tx.style.display = ""; }; logo(l, c); a.innerHTML = nice(c.name); a.setAttribute("dir", way(c.name));
      if (c.id > 0) guide(c, function (p) { var n = nowOf(p); if (n >= 0) b.textContent = text(p[n], "a"); });
    });
    stripLit();
  }
  function stripLit() { var a = q$(".tl").children; for (var i = 0; i < a.length; i++) on(a[i], "sel", i === O.k); clearTimeout(osdT); osdT = setTimeout(osdOff, 9000); }
  function keyStrip(k) {
    var c = O.a[O.k];
    if (k === "left" || k === "right") { O.k = clamp(O.k + (k === "left" ? -1 : 1), 0, Math.max(0, O.a.length - 1)); stripLit(); }
    else if (k === "ok") { osdOff(); if (c) jumpTo(c); } else if (k === "down" || k === "hold" || k === "tools" || k === "red") options();
    else if (k === "up" || k === "back" || k === "info") osdOff(); else { osdOff(); keyFull(k); }
  }
  /** to a channel wherever it is: its own group is then the one the list and the arrows follow */
  function jumpTo(c) {
    var g = null; if (c.id < 0) g = st.sports = st.scr; else groupsNow().forEach(function (x) { if (!g && x.id !== "all" && x.id !== "fav" && x.ch && x.ch.indexOf(c) >= 0) g = x; });
    if (g) { group(g, c.id); L.pg = g; } playLive(c);
  }
  /** the channel before this one */
  function before() { var c = hist().filter(function (i) { return !L.playing || i !== L.playing.id; }).map(byAny).filter(function (x) { return !!x; })[0]; if (c) jumpTo(c); else toast("No previous channel"); }
  // the guide of the channel that is on (as on Android: the right arrow over the picture)
  var E = { l: null };
  function openEgp() {
    var c = L.playing; if (!c) return; osdOff(); on(S.egp, "on", true); S.eh.innerHTML = c.num + "&nbsp;&nbsp;&nbsp;" + nice(c.name) + (Old.days(c) ? '<span class="cu">' + icon("back2", 30) + "<bdi>" + tr(Old.said(c)) + "</bdi></span>" : ""); S.ed.textContent = tr("Loading\u2026");
    if (!E.l) E.l = new List(S.ebox, 88, 8, function (e) { e.tm = el("div", "tm", e); e.nm = el("div", "nm", e); e.nm.setAttribute("data-raw", "1"); }, function (e, p, k, sel) { on(e, "act", k === E.now); e.tm.textContent = p.w; e.nm.textContent = p.t; e.nm.setAttribute("dir", way(p.t)); if (sel) S.ed.innerHTML = (p.p ? '<div class="eo" dir="auto">' + esc(tr("OK: watch it from the start")) + "</div>" : "") + esc(p.d); }, 1);
    E.l.set([], 0); guide(c, function (a) {
      if (L.playing !== c || !S.egp.classList.contains("on")) return; var t = Date.now() / 1000, day = new Date().getDate(), D3 = ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"];
      function line(p) { var d = new Date(p.s * 1000), old = Old.can(c, p); return { w: (d.getDate() !== day ? D3[d.getDay()] + "  " : "") + hma(p.s), t: text(p, "a"), d: text(p, "b"), s: p.s, p: old ? p : null, e: p.e }; }
      var k = 0, l = a.filter(function (p) { return p.e > t || Old.can(c, p); }).map(line);
      E.now = -1; l.forEach(function (p, i) { if (p.s <= t && p.e > t) E.now = k = i; else if (p.e <= t) k = Math.min(i + 1, l.length - 1); }); E.l.set(l, k); if (!l.length) S.ed.textContent = tr("No guide for this channel");
      if (Old.days(c)) Old.past(c, function (o) {
        if (L.playing !== c || !S.egp.classList.contains("on") || !o.length) return; var was = E.l.at(), on = l.filter(function (p) { return p.e > t; }), n = o.length, s = n;
        l = o.map(line).concat(on); E.now = on.length && on[0].s <= t ? n : -1; if (was) l.forEach(function (p, i) { if (p.s === was.s) s = i; }); E.l.set(l, clamp(s, 0, l.length - 1));
      });
    });
  }
  function egpOff() { on(S.egp, "on", false); }
  function keyEgp(k) { if (k === "up" || k === "down") E.l.move(k === "up" ? -1 : 1); else if (k === "chup" || k === "chdown") E.l.move(k === "chup" ? -7 : 7); else if (k === "ok" && E.l.at() && E.l.at().p) Old.play(L.playing, E.l.at().p, "live"); else if (k !== "right") { egpOff(); if (k === "exit") full(false); } }
  function band(c) {
    if (!c) return; O.on = 0; on(S.osd, "strip", false); on(S.osd, "vod", false); on(S.osd, "on", true); clearTimeout(osdT); osdT = setTimeout(function () { on(S.osd, "on", false); corner(); }, 5000); corner();
    var l = q$(".lg"); if (!l.img) { l.big = 1; l.img = el("img", "", l); l.tx = el("span", "", l); l.img.onerror = function () { l.img.style.display = "none"; l.tx.style.display = ""; }; }
    logo(l, c); q$(".n1").innerHTML = c.num + "&nbsp;&nbsp;&nbsp;" + nice(c.name); q$(".n2").textContent = c.ext || ""; q$(".n3").textContent = ""; q$(".bar i").style.width = "0"; q$(".ck").textContent = hma(Date.now() / 1000); q$(".qk").textContent = "";
    guide(c, function (a) {
      if (L.playing !== c) return; var i = nowOf(a), t = Date.now() / 1000; if (i < 0) return;
      q$(".n2").textContent = hm(a[i].s) + " \u2013 " + hm(a[i].e) + "    " + text(a[i], "a"); q$(".bar i").style.width = clamp((t - a[i].s) / (a[i].e - a[i].s) * 100, 0, 100) + "%";
      if (a[i + 1]) q$(".n3").textContent = tr("NEXT") === "NEXT" ? "Next  " + hm(a[i + 1].s) + "    " + text(a[i + 1], "a") : tr("NEXT") + "  " + hm(a[i + 1].s) + "    " + text(a[i + 1], "a");
    });
  }

  // ------------------------------------------------------------------ Movies and Series
  var V = { series: false, cl: null, cats: {}, items: {}, focus: "cats", grid: [], sel: 0, top: 0, cells: [] }, COLS = 6, GH = 392;
  function vkey() { return pn() + (V.series ? "_s" : "_m"); }
  function openVod(series) {
    V.series = series; Player.stop(); Now.stop(); show("vod"); S.vhead.textContent = series ? "Series" : "Movies"; S.vname.textContent = ""; V.focus = "cats"; V.grid = []; V.cat = null; drawGrid(); hint();
    if (!V.cl) V.cl = new List(S.cbox, 86, 10, mkRow, function (e, it) { on(e, "act", V.cat && it.id === V.cat.id); e.lg.style.display = "none"; if (e._n !== it.name) { e._n = it.name; e.nm.innerHTML = nice(it.name); e.nm.setAttribute("dir", way(it.name)); } }, 1);
    V.cl.set([], 0); vmsg("Loading\u2026"); var k = vkey();
    function row(a) { return [{ id: "find", name: tr("\uD83D\uDD0D  Search") }, { id: "go", name: tr("Continue watching") }, { id: "fav", name: tr("\u2605  Favorites") }].concat(Arr.vod(series, a).filter(function (c) { return Who.vod(c, series); })); }
    /** the provider changed its groups while they were being looked at: the same one stays lit */
    function changed(a) { if (cur !== "vod" || k !== vkey() || !V.cat) return; var l = row(a), s = -1, w = (V.cl.at() || {}).id; l.forEach(function (c, i) { if (c.id === w) s = i; }); if (s >= 0) V.cl.set(l, s); }
    function ready(a) {
      if (cur !== "vod" || k !== vkey()) return; var list = row(a), s = 3;
      // (owner, 28 Dec 2026): always on Continue watching, else on the favorites, else on the first group
      if (V.want === "fav") { s = 2; V.want = ""; } else if (going().length) s = 1; else if (LS.obj(vfk(series), []).length) s = 2;
      V.cl.focus = true; V.cl.set(list, Math.min(s, list.length - 1)); if (s >= list.length) { V.cl.sel = 2; V.cl.fit(); pickCat(V.cl.at()); vmsg(NOKID); } else pickCat(V.cl.at());
    }
    Sync.soon(300);
    Fresh.origin(function () { }); Lib.cats(series, ready, function (e) { if (cur === "vod") vmsg("Could not load the groups  (" + e + ")"); }, changed);
  }
  function vcats(series, ok, bad) { get(api(series ? "get_series_categories" : "get_vod_categories"), function (a) { ok((a || []).map(function (c) { return { id: String(c.category_id), name: String(c.category_name || "") }; })); }, bad, 40000); }
  function hint() { S.vhint.textContent = V.focus !== "grid" ? "" : V.cat && V.cat.id === "go" ? "OK  resume      Hold OK  remove and more" : "Hold OK  \u2605 Favorite"; }
  /** Continue watching of this side, as the grid shows it */
  function going() { var c = V.series ? "e" : "m", cut = Date.now() - (V.series ? 30 : 15) * 86400000; return places().filter(function (y) { return String(y.k).charAt(0) === c && !(Number(y.at) && Number(y.at) < cut); }).slice(0, 20).map(function (y) { return { k: y.k, n: y.t, p: y.p, y: y }; }); }
  function liked() { return LS.obj(vfk(V.series), []).map(function (y) { return { id: Number(y.id), n: y.n, p: y.p, ext: y.e || "mp4", r: y.r || "", s: V.series ? 1 : 0 }; }).map(function (x, i) { x.at = V.series ? Number(LS.obj("vat_" + pn(), {})[x.id]) || 0 : 0; x.i = i; return x; }).sort(function (a, b) { return b.at - a.at || a.i - b.i; }); }   // the series with the newest episode first
  var SORTS = ["Latest added", "A \u2013 Z", "Top rated"];
  function order() { return clamp(Number(LS.get("vod_sort")) || 0, 0, 2); }
  /** a group in the order the viewer chose; made once and kept with the list */
  function sorted(a) {
    var m = order(), b = a["_o" + m]; if (!m) return a; if (b) return b; b = a.slice();
    if (m === 1) { b.forEach(function (x) { if (x.o == null) x.o = String(x.n).replace(CODE, "").toLowerCase(); }); b.sort(function (x, y) { return x.o < y.o ? -1 : x.o > y.o ? 1 : 0; }); } else b.sort(function (x, y) { return (Number(y.r) || 0) - (Number(x.r) || 0) || y.at - x.at; });
    a["_o" + m] = b; return b;
  }
  function sortable() { return !!V.cat && !own() && V.cat.id !== "found" && V.grid.length > 1; }
  function sortMenu() { menu("Sort", SORTS.map(function (t, i) { return { t: t, i: i, on: i === order() }; }), function (m) { menuOff(); LS.set("vod_sort", String(m.i)); if (V.base) V.grid = sorted(V.base); V.sel = V.top = 0; V.focus = "grid"; drawGrid(); }); }
  function tools() { var n = V.grid.length; S.vcount.textContent = n ? String(n).replace(/\B(?=(\d{3})+$)/g, ",") : ""; S.vsort.textContent = "\u21C5  " + SORTS[order()]; S.vsort.style.display = sortable() ? "" : "none"; on(S.vsort, "sel", V.focus === "sort"); }
  function cols() { return V.cat && V.cat.id === "go" ? 3 : COLS; }
  function own() { return V.cat && (V.cat.id === "go" || V.cat.id === "fav"); }
  /** Continue watching or Favorites changed under the viewer (here or on another device): drawn again on the same title */
  function relist() {
    if (!own()) { drawGrid(); return; }
    V.grid = V.cat.id === "go" ? going() : liked(); if (V.cat.id === "go") { clearTimeout(V.wt); V.wt = setTimeout(function () { wideFill(); newOnes(); }, 500); } V.sel = clamp(V.sel, 0, Math.max(0, V.grid.length - 1));
    vmsg(V.grid.length ? "" : V.cat.id === "go" ? "Nothing yet" : "No favorites yet  \u2014  hold OK on a poster");
    if (!V.grid.length && V.focus === "grid") toCats(); else drawGrid();
  }
  function vmsg(t) { var w = t === "Loading\u2026"; S.vmsg.textContent = w ? "" : t || ""; grey(S.gsk, w, skGrid); grey(S.csk, w && !(V.cl && V.cl.items.length), skList); }
  /** the places of what is coming, grey, instead of a word */
  function grey(box, yes, make) { if (yes && !box.firstChild) box.innerHTML = make(); on(box, "on", yes); }
  function skAt(x, y, w, h) { return '<i class="sk" style="left:' + x + "px;top:" + y + "px;width:" + w + "px;height:" + h + 'px"></i>'; }
  function skGrid() { var h = "", i, x, y; for (i = 0; i < COLS * 2; i++) { x = 12 + i % COLS * 224; y = 12 + Math.floor(i / COLS) * GH; h += skAt(x, y, 204, 306) + skAt(x + 20, y + 320, 164, 18); } return h; }
  function skList() { var h = "", i; for (i = 0; i < 10; i++) h += skAt(0, 86 * i, 480, 76); return h; }
  function skRow() { var h = skAt(88, 8, 210, 30), i; for (i = 0; i < 4; i++) h += skAt(88 + CW * i, 58, 400, 225); return '<div class="skb on">' + h + "</div>"; }
  var SKP = '<div class="skb on"><i class="sk" style="width:100%"></i><i class="sk" style="width:92%"></i><i class="sk" style="width:58%"></i></div>';
  function movieRow(x) { return { id: Number(x.stream_id), n: x.name, p: x.stream_icon || "", at: Number(x.added) || 0, ext: x.container_extension || "mp4", r: x.rating || "", y: x.year || "" }; }
  function seriesRow(x) { return { id: Number(x.series_id), n: x.name, p: x.cover || "", at: Number(x.last_modified) || 0, y: x.releaseDate || x.release_date || "", r: x.rating || "", plot: x.plot || "", s: 1 }; }
  function pickCat(c) {
    if (!c || c.id === "find") return; if (Pin.vod(c)) { V.cat = c; S.vname.innerHTML = nice(c.name); V.cl.draw(); V.grid = []; V.sel = V.top = 0; drawGrid(); vmsg("\uD83D\uDD12  Locked  \u2014  OK to enter the PIN"); return; } V.cat = c; S.vname.innerHTML = nice(c.name); S.vname.setAttribute("dir", way(c.name) === "rtl" ? "rtl" : "ltr"); V.cl.draw(); V.sel = 0; V.top = 0;
    if (own()) { clearTimeout(V.w); clearTimeout(V.f); relist(); return; }
    LS.set("vcat_" + vkey(), c.id); var k = vkey(), ser = V.series; clearTimeout(V.f); clearTimeout(V.w);
    function here() { return cur === "vod" && V.cat === c && k === vkey(); }
    var empty = V.focus !== "cats" || !Number(LS.obj("vt_" + k, {})[c.id]); if (empty) { V.grid = []; drawGrid(); vmsg("Loading\u2026"); } else V.w = setTimeout(function () { if (here()) { V.grid = []; drawGrid(); vmsg("Loading\u2026"); } }, 160);
    Lib.list(ser, c.id, function (a) {
      clearTimeout(V.w); if (!here()) return; V.base = a; V.grid = sorted(a); V.sel = V.top = 0; drawGrid(); vmsg(a.length ? "" : "Nothing here"); if (Lib.age(k, c.id) < Lib.SOON) return;
      // asked again behind it, once the viewer stays here; the order moves only when nobody is among the posters
      V.f = setTimeout(function () { if (here()) Lib.ask(ser, c.id, function (b) { if (here() && V.focus === "cats" && !same(a, b)) { V.base = b; V.grid = sorted(b); V.sel = V.top = 0; drawGrid(); vmsg(b.length ? "" : "Nothing here"); } }); }, 1200);
    }, function (e) { clearTimeout(V.w); if (here()) vmsg("Could not load this group  (" + e + ")"); });
  }
  function same(a, b) { if (a.length !== b.length) return false; for (var i = 0; i < a.length; i++) if (a[i].id !== b[i].id || a[i].p !== b[i].p || a[i].n !== b[i].n) return false; return true; }
  /** the wide cards: the episode's own picture, what is left of it, and whether it is the last one there is */
  function drawWide() {
    var i, e, k, x, y, n = V.grid.length, r = Math.floor(V.sel / 3), q, ep, art = LS.obj("wide_" + pn(), {}), pos, dur, next, u;
    if (!V.wd) { V.wd = []; for (i = 0; i < 12; i++) { e = el("div", "wc", S.gbox); e.style.left = 12 + i % 3 * 448 + "px"; q = el("div", "wi", e); e.im = Pix.make(el("img", "", q)); el("div", "es", q); e.et = el("div", "et", q); e.el = el("div", "el", q); e.eb = el("div", "eb", q); e.wt = el("div", "wt", e); e.wt.setAttribute("dir", "auto"); e.ws = el("div", "ws", e); V.wd.push(e); } }
    V.cells.forEach(function (c) { c.style.visibility = "hidden"; c._x = null; c.im.style.visibility = "hidden"; }); V.top = clamp(V.top, Math.max(0, r - 1), r); V.top = clamp(V.top, 0, Math.max(0, Math.ceil(n / 3) - 2));
    for (i = 0; i < 12; i++) {
      k = V.top * 3 + i; x = V.grid[k]; e = V.wd[Math.floor(k / 3) % 4 * 3 + k % 3]; e.style.top = 12 + Math.floor(i / 3) * 336 + "px"; e.style.visibility = x ? "inherit" : "hidden"; if (!x) { e._x = null; e.im.style.visibility = "hidden"; continue; }
      y = x.y; on(e, "sel", V.focus === "grid" && k === V.sel); u = art[x.k] || ""; if (e._x !== x.k + u + x.p) { e._x = x.k + u + x.p; Pix.put(e.im, u || x.p, u ? STILLS : POSTER); }
      ep = / \u00B7 S(\d+) E(\d+)\s*$/.exec(x.n); e.wt.textContent = title(String(x.n).split(" \u00B7 S")[0]); e.ws.textContent = ep ? "S" + ep[1] + "  \u00B7  E" + ep[2] : ""; pos = Number(y.pos) || 0; dur = Number(y.dur) || 0; next = pos <= 0;
      e.et.textContent = tr(y.fin && y.last ? "\u2713  All watched  \u00B7  waiting for the next one" : next ? (ep ? "\u25BA  Next episode" : "\u25BA  Play") : dur > 0 ? mins(Math.max(60000, dur - pos)) + " left" : mins(pos) + " watched"); e.et.className = "et" + (y.fin && y.last ? " no" : next ? " nx" : "");
      e.el.style.width = !next && dur > 0 ? clamp(pos / dur * 100, 2, 100) + "%" : "0"; e.eb.textContent = tr(y["new"] ? "NEXT EPISODE" : y.last ? "LAST EPISODE" : ""); e.eb.className = "eb" + (y["new"] ? " nx" : ""); e.eb.style.display = e.eb.textContent ? "" : "none";
    }
    hint(); tools(); clearTimeout(V.a); V.a = setTimeout(ahead, 350);
  }
  function wideOff() { if (V.wd) V.wd.forEach(function (e) { e.style.visibility = "hidden"; e.im.style.visibility = "hidden"; e._x = null; }); }
  /** their pictures, read one after another behind the screen and kept */
  function wideFill() {
    var art = LS.obj("wide_" + pn(), {}), pl = pn(), x = null, y, ser, id; if (cur !== "vod" || !V.cat || V.cat.id !== "go") return; V.grid.forEach(function (g) { if (!x && art[g.k] == null) x = g; }); if (!x) return;
    y = x.y; ser = String(x.k).charAt(0) === "e"; id = ser ? Number(y.s) || 0 : Number(String(x.k).slice(1));
    function put(u) { var o = LS.obj("wide_" + pl, {}), l; o[x.k] = u; l = Object.keys(o); if (l.length > 60) l.slice(0, l.length - 60).forEach(function (q) { delete o[q]; }); LS.set("wide_" + pl, JSON.stringify(o)); if (cur === "vod" && V.cat && V.cat.id === "go" && pn() === pl) { drawGrid(); setTimeout(wideFill, 300); } }
    if (!id) { put(""); return; }
    infoOf(ser, id, function (o) { var u = "", m; if (ser) { m = episodesOf(o); m.seas.forEach(function (n) { m.eps[n].forEach(function (p) { if ("e" + p.id === x.k && p.img) u = p.img; }); }); } put(u || wideOf(o, "")); }, function () { art[x.k] = ""; setTimeout(wideFill, 4000); });
  }
  /** a series watched to its last episode: every three hours it is looked whether a new one has come; then that one takes its place */
  function newOnes() {
    var pl = pn(), seen = LS.obj("wnew_" + pl, {}), y = null; if (cur !== "vod" || !V.series) return; places().forEach(function (q) { if (!y && q.last && Number(q.s) && Date.now() - (seen[q.s] || 0) > 3 * 3600000) y = q; }); if (!y) return;
    seen[y.s] = Date.now(); LS.set("wnew_" + pl, JSON.stringify(seen));
    infoOf(true, Number(y.s), function (o) {
      if (pn() !== pl) return; var m = episodesOf(o), a = [], i = -1, nm = String(y.t).split(" \u00B7 S")[0], r; m.seas.forEach(function (n) { a = a.concat(m.eps[n]); }); a.forEach(function (p, j) { if ("e" + p.id === y.k) i = j; }); r = i < 0 ? [] : a.slice(i + 1).filter(function (p) { return !done("e" + p.id); });
      function rec(p) { return [vodUrl("series", p.id, p.ext), nm + " \u00B7 S" + p.s + " E" + p.num, "e" + p.id]; }
      if (r.length) { setPlaces(places().map(function (q) { if (q.k !== y.k) return q; if (!q.fin) { q.last = false; q.n = r.slice(0, 40).map(rec); return q; } var f = rec(r[0]); return { k: f[2], t: f[1], p: q.p, u: f[0], pos: 0, dur: 0, s: q.s, n: r.slice(1, 41).map(rec), at: Date.now(), "new": true }; })); Sync.soon(2000); if (cur === "vod" && V.cat && V.cat.id === "go" && V.focus !== "grid") relist(); }
      setTimeout(newOnes, 700);
    }, function () { setTimeout(newOnes, 5000); }, true);
  }
  function drawGrid() {
    if (cols() === 3) { drawWide(); return; } wideOff();
    var i, e, r = Math.floor(V.sel / COLS), rows = Math.ceil(V.grid.length / COLS);
    if (!V.cells.length) for (i = 0; i < COLS * 3; i++) {
      e = el("div", "po", S.gbox); e.style.left = 12 + i % COLS * 224 + "px"; var pi = el("div", "pi", e); e.pn = el("div", "pn", pi); e.im = el("img", "", pi); e.rb = el("div", "rb", pi); e.wd = el("div", "wd", pi, "\u2713"); e.fv = el("div", "fv", pi, "\u2605"); e.ln = el("div", "ln", e); e.pt = el("div", "pt", e); e.pt.setAttribute("dir", "auto");
      Pix.make(e.im); V.cells.push(e);
    }
    V.top = clamp(V.top, Math.max(0, r - 1), r); V.top = clamp(V.top, 0, Math.max(0, rows - 2));
    var fv = {}; LS.obj(vfk(V.series), []).forEach(function (y) { fv[y.id] = 1; });
    for (i = 0; i < V.cells.length; i++) {
      var k = V.top * COLS + i, x = V.grid[k], tp = 12 + Math.floor(i / COLS) * GH; e = V.cells[Math.floor(k / COLS) % 3 * COLS + k % COLS]; if (e._t !== tp) { e._t = tp; e.style.top = tp + "px"; } e.style.visibility = x ? "inherit" : "hidden"; if (!x) { e._x = null; e.im.style.visibility = "hidden"; continue; }
      on(e, "sel", V.focus === "grid" && k === V.sel); var id = (x.k || x.id) + "|" + x.p + "|" + x.n;
      if (e._x !== id) {
        e._x = id; var t = title(x.k ? String(x.n).split(" \u00B7 S")[0] : x.n); e.pn.textContent = t; e.pt.textContent = t; Pix.put(e.im, x.p, POSTER);
      }
      var pos = x.y ? Number(x.y.pos) || 0 : x.s ? 0 : at("m" + x.id), d = x.y ? Number(x.y.dur) || 0 : 0;
      e.rb.style.width = pos ? (d ? clamp(pos / d * 204, 6, 204) : 60) + "px" : "0"; e.wd.style.display = !x.s && !x.k && done("m" + x.id) ? "" : "none"; e.fv.style.display = !x.k && fv[x.id] ? "" : "none";
      e.ln.style.display = x.y ? "" : "none"; e.pt.style.top = x.y ? "342px" : "314px"; e.pt.style.height = x.y ? "28px" : "56px"; e.pt.style.whiteSpace = x.y ? "nowrap" : "normal";
      if (x.y) { var ep = / \u00B7 (S\S+ E\S+)\s*$/.exec(x.n); e.ln.textContent = (ep ? ep[1] : "") + (d > pos && pos ? (ep ? "  \u00B7  " : "") + tr(Math.max(1, Math.round((d - pos) / 60000)) + " min left") : ep && !pos ? "  \u00B7  " + tr("Next") : ""); }
    }
    hint(); tools(); clearTimeout(V.a); V.a = setTimeout(ahead, 350);
  }
  /** the hand rests: the posters of the next rows, or of the groups above and below, and the page of the title it is on */
  function ahead() {
    if (cur !== "vod") return; var a = [], x, y, k = (V.top + 3) * COLS, i, b = vkey();
    if (cols() === COLS) for (i = k; i < k + COLS * 2 && V.grid[i]; i++) a.push(V.grid[i].p);
    if (V.focus === "cats") { a = a.slice(0, 2); [1, -1, 2].forEach(function (d) { var c = V.cl.items[V.cl.sel + d]; if (c && (V.items[b + "/" + c.id] || Number(LS.obj("vt_" + b, {})[c.id]))) Lib.list(V.series, c.id, function (l) { Pix.ahead(l.slice(0, COLS * 2).map(function (q) { return q.p; }), POSTER); }); }); }
    Pix.ahead(a, POSTER); x = V.grid[V.sel]; if (!x || V.focus !== "grid" && !(V.cat && V.cat.id === "go")) return;
    clearTimeout(V.d); V.d = setTimeout(function () {
      if (cur !== "vod" || V.grid[V.sel] !== x) return; y = x.y && x.k ? x.y : null; var ser = y ? !!Number(y.s) : !!x.s, id = y ? Number(y.s) || Number(String(y.k).slice(1)) : x.id; if (y && String(y.k).charAt(0) === "e" && !ser) return;
      infoOf(ser, id, function (o) { if (cur === "vod" && V.grid[V.sel] === x) Pix.ahead([wideOf(o, "")], WIDE); }, function () { });
    }, 250);
  }
  var CODE = /^\s*\|?\s*(?:[A-Z0-9]{2,4}(?:[-+ ]?(?:SUBS?|DUB|4K))?|[A-Z0-9]{2,3}(?:-[A-Z0-9]{1,6}){1,3})\s*\|?\s*[-:|]\s+/;   // "AR - ", "EN-SUBS - ", "AR-DOC-S - ", "4K-AR - " before a title (as on Android)
  function title(n) { return tidy(n).replace(CODE, "").replace(/\s{2,}/g, " ") || tidy(n); }
  function keyVod(k) {
    if (V.focus === "cats") {
      var c;
      if (k === "up" || k === "down" || k === "chup" || k === "chdown") { V.cl.move(k === "up" ? -1 : k === "down" ? 1 : k === "chup" ? -9 : 9); clearTimeout(V.t); V.t = setTimeout(function () { if (cur === "vod" && V.focus === "cats") pickCat(V.cl.at()); }, V.cl.at() && (V.items[vkey() + "/" + V.cl.at().id] || Number(LS.obj("vt_" + vkey(), {})[V.cl.at().id])) ? 130 : 330); }
      else if (k === "ok" || k === "right") { c = V.cl.at(); if (c && c.id === "find") { if (k === "ok") findVod(); return; } clearTimeout(V.t); if (c && Pin.vod(c)) { if (k === "ok") openLocked(c, function () { V.cl.draw(); pickCat(c); }, 1); return; } if (c && c !== V.cat) pickCat(c); if (V.grid.length) { V.focus = "grid"; V.cl.focus = false; V.cl.draw(); drawGrid(); } }
      else if (k === "back" || k === "exit") home(); else if (k === "search") findVod();
      return;
    }
    if (V.focus === "sort") { if (k === "ok") sortMenu(); else if (k === "left") toCats(); else if (k === "exit") home(); else if (k === "down" || k === "back") { V.focus = "grid"; drawGrid(); } return; }
    var n = V.grid.length, s = V.sel, C = cols();
    if (k === "left") { if (s % C === 0) { toCats(); return; } s--; } else if (k === "right") { if (s % C < C - 1 && s < n - 1) s++; }
    else if (k === "up") { if (s >= C) s -= C; else if (sortable()) { V.focus = "sort"; drawGrid(); return; } } else if (k === "down") { if (Math.floor(s / C) < Math.floor((n - 1) / C)) s = Math.min(n - 1, s + C); }
    else if (k === "chdown") s = Math.min(n - 1, s + C * 2); else if (k === "chup") s = Math.max(0, s - C * 2);
    else if (k === "ok") { if (V.grid[s].k) resume(V.grid[s].y); else openInfo(V.grid[s]); return; } else if (k === "back") { toCats(); return; }
    else if (k === "hold" || k === "yellow" || k === "tools") { var x = V.grid[s]; if (x.k) placeMenu(x.y); else { flipV(V.series, x); relist(); } return; } else if (k === "exit") { home(); return; } else if (k === "search") { findVod(); return; }
    V.sel = s; drawGrid();
  }
  /** Continue watching: goes on at once, on the page of its film or series; "back": where that page leads back to */
  function resume(y, fresh, back) {
    var k = String(y.k), id = Number(k.slice(1)), from = fresh ? 0 : at(k) || Number(y.pos) || 0, s = Number(y.s) || 0, now = back === "home";
    if (k.charAt(0) === "m") { openInfo({ id: id, n: y.t, p: y.p, ext: extOf(y.u) }, back); play(from, now); return; }
    if (!s) { film({ k: k, id: id, ext: extOf(y.u), t: y.t, n: title(y.t), p: y.p, kind: "series", back: back || "vod" }, from, now); return; }
    openInfo({ id: s, n: String(y.t).split(" \u00B7 S")[0], p: y.p, s: 1 }, back || "vod", function () {
      var a = [], i, q; I.seas.forEach(function (n) { a = a.concat(I.eps[n]); });
      for (i = 0; i < a.length && !q; i++) if (a[i].id === id) q = a[i];
      if (!q) { toast("This episode is not there any more"); return; }
      if (y.fin || done(k) && !from) { for (i = a.indexOf(q) + 1; i < a.length && done("e" + a[i].id); i++) { } if (!a[i]) { toast("That was the last episode"); return; } q = a[i]; from = at("e" + q.id); }
      onto(q); episode(q, from, now);
    });
  }
  function placeMenu(y) {
    var k = String(y.k), ser = k.charAt(0) === "e", a = [{ t: "\u25BA  Resume", d: "go" }, { t: "From the beginning", d: "new" }, { t: "\u2713  Mark watched", d: "seen" }];
    if (!ser || Number(y.s)) a.push({ t: ser ? "Go to the series" : "About this movie", d: "open" });
    a.push({ t: "\u2715  Remove from Continue watching", d: "del" });
    menu(title(y.t), a, function (m) {
      menuOff();
      if (m.d === "go") resume(y); else if (m.d === "new") resume(y, true); else if (m.d === "seen") { finish(k); relist(); }
      else if (m.d === "del") { forget(k); toast("Removed from Continue watching"); relist(); }
      else openInfo(ser ? { id: Number(y.s), n: String(y.t).split(" \u00B7 S")[0], p: y.p, s: 1 } : { id: Number(k.slice(1)), n: y.t, p: y.p, ext: extOf(y.u) });
    }, 0);
  }
  function toCats() { V.focus = "cats"; V.cl.focus = true; V.cl.draw(); drawGrid(); }
  function findVod() {
    ask(V.series ? "Search series" : "Search movies", "", function (q) {
      if (q.length < 2) return; var k = vkey(); vmsg("Searching\u2026"); V.grid = []; drawGrid();
      function go(a) {
        if (cur !== "vod" || k !== vkey()) return; var w = flat(q).toLowerCase().split(" ");
        V.cat = { id: "found", name: "\uD83D\uDD0D " + q }; S.vname.innerHTML = nice(V.cat.name); V.sel = 0; V.top = 0;
        V.grid = a.filter(function (x) { var n = (x.f || (x.f = flat(x.n).toLowerCase())); for (var i = 0; i < w.length; i++) if (n.indexOf(w[i]) < 0) return false; return true; }).slice(0, 600);
        if (V.grid.length) { V.focus = "grid"; V.cl.focus = false; } V.cl.draw(); drawGrid(); vmsg(V.grid.length ? "" : "Nothing found for \u201C" + q + "\u201D");
      }
      if (V.every && V.every.k === k) { go(V.every.a); return; }
      Lib.all(V.series, function (a) { a.sort(function (x, y) { return y.at - x.at; }); V.every = { k: k, a: a }; go(a); }, function (e) { if (cur === "vod") vmsg("Search failed  (" + e + ")"); });
    });
  }

  // ------------------------------------------------------------------ films and series: fast
  // (owner, 28 Dec 2026: "the series and movies load slowly when I move between them"). Three posters of four come as 600 x 900
  // pictures for a place of 204 x 306, some wide ones as 3840 x 2160: the same picture is asked for in the size it is shown
  // at, and the provider's own link is used when that one does not come.
  var POSTER = "w220_and_h330_face", WIDE = "w1280", STILLS = "w500";
  var Pix = {
    good: 0, bad: 0, next: [], asked: {}, n: 0,
    at: function (u, size) {
      var m = this.bad > 5 && !this.good ? null : /^https?:\/\/(?:image\.tmdb\.org|(?:www\.|media\.)?themoviedb\.org)\/t\/p\/([^\/]+)\/([^\/?]+)$/.exec(u || "");
      if (!m || size === WIDE && !/^(?:original|w1920|w3840|h\d)/.test(m[1]) || size === STILLS && !/^(?:original|w[678]\d\d|w\d{4}|h\d)/.test(m[1])) return u;
      return "https://image.tmdb.org/t/p/" + size + "/" + m[2];
    },
    /** a picture that shows itself when it is there */
    make: function (im) { im.onload = function () { if (im._o) { Pix.good++; im._o = ""; } im.style.visibility = ""; }; im.onerror = function () { var o = im._o; if (o) { im._o = ""; Pix.bad++; im.src = o; } else im.style.visibility = "hidden"; }; return im; },
    put: function (im, u, size) { var s = this.at(u, size); im.style.visibility = "hidden"; im._o = s !== u ? u : ""; if (u) im.src = s; else im.removeAttribute("src"); },
    /** pictures that will be needed next, fetched before they are */
    ahead: function (a, size) { var me = this; a.forEach(function (u) { u = me.at(u, size); if (!u || me.asked[u]) return; if (++me.n > 400) { me.n = 0; me.asked = {}; } me.asked[u] = 1; var i = new Image(); i.src = u; me.next.push(i); if (me.next.length > 40) me.next.shift(); }); }
  };
  // ---- a poster opens into its page (owner, 30 Dec 2026, from his Chestnut player): it grows from its card to its place on the page, stands
  // there until the wide picture has come, and Back lets it shrink into its card again. A TV that draws it slowly three
  // times stops doing it by itself; Settings > Picture > Motion turns it off
  var Fly = {
    x: null, p: null, n: 0, t: 0, at: 0, stay: 0, land: 0, fps: [],
    lite: function () { return LS.get("set_motion") === "light" || LS.get("fly_off") === "1"; },
    /** the picture of the lit card and where it is; null when there is none to see */
    card: function () {
      var b = S["s-" + cur], im = b && b.querySelector(".po.sel .pi img,.mc.sel img"), q, r, z; if (!im || !im.naturalWidth || im.style.visibility === "hidden") return null;
      q = root.getBoundingClientRect(); z = q.width / 1920 || 1; r = im.getBoundingClientRect(); return r.width ? { x: (r.left - q.left) / z, y: (r.top - q.top) / z, w: r.width / z, h: r.height / z, src: im.currentSrc || im.src } : null;
    },
    from: function (r) { var p = this.p; return "translate3d(" + (r.x - p.x) + "px," + (r.y - p.y) + "px,0) scale(" + r.w / p.w + "," + r.h / p.h + ")"; },
    off: function () { var m = S.fly; if (!m) return; clearTimeout(this.t); this.land = 0; m.className = ""; m.style.visibility = "hidden"; },
    /** how many pictures a second the TV made of it */
    gauge: function () {
      var me = this, n = 0, t0 = 0; if (!W.requestAnimationFrame) return;
      W.requestAnimationFrame(function f(t) { if (!t0) t0 = t; else n++; if (t - t0 < 300) { W.requestAnimationFrame(f); return; } if (D.hidden) return; me.fps.push(Math.min(60, Math.round(n * 1000 / (t - t0)))); if (me.fps.length > 5) me.fps.shift(); if (me.fps.filter(function (v) { return v < 24; }).length > 2) LS.set("fly_off", "1"); });
    },
    text: function () { var a = this.fps.slice().sort(function (x, y) { return x - y; }); return a.length ? a[Math.floor(a.length / 2)] + " pictures a second" : ""; },
    open: function (x, card) {
      var me = this, m = S.fly, p = me.p = x.s ? { x: 1500, y: 84, w: 290, h: 435 } : { x: 1340, y: 96, w: 430, h: 645 }, n = ++me.n, big, i; me.off(); me.x = x; me.stay = 1; me.at = 0; m.onload = null; if (!x.p) { m.removeAttribute("src"); return; }
      m.style.left = p.x + "px"; m.style.top = p.y + "px"; m.style.width = p.w + "px"; m.style.height = p.h + "px"; big = Pix.at(x.p, "w500");
      if (!card || me.lite()) { m.style.transform = "none"; m.style.opacity = 0; m.style.visibility = "inherit"; m.onload = function () { if (me.n === n && me.stay) { m.className = "fade"; m.style.opacity = 1; } }; m.src = card ? card.src : Pix.at(x.p, POSTER); }
      else { me.gauge(); m.src = card.src; m.style.transform = me.from(card); m.style.opacity = 1; m.style.visibility = "inherit"; m.offsetWidth; m.className = "go"; m.style.transform = "none"; me.at = Date.now() + 330; }
      if (card && card.src === big) return; i = new Image(); i.onload = function () { setTimeout(function () { if (me.n === n && me.stay && !me.land) m.src = big; }, Math.max(0, me.at - Date.now()) + 30); }; i.src = big;
    },
    /** the wide picture has come: the poster makes room for it */
    gone: function () { var me = this, n = me.n, m = S.fly; me.stay = 0; setTimeout(function () { if (me.n !== n || me.land || cur !== "info") return; m.className = "fade"; m.style.opacity = 0; }, Math.max(0, me.at - Date.now())); },
    again: function () { var m = S.fly; if (this.stay && this.x && this.x === I.x && m.getAttribute("src")) { m.style.visibility = "inherit"; m.style.transform = "none"; m.style.opacity = 1; } },
    back: function () {
      var me = this, m = S.fly, c = !me.lite() && me.x && me.x.p && me.x === I.x && m.getAttribute("src") && m.naturalWidth ? me.card() : null; me.n++; me.stay = 0; me.off(); if (!c) return;
      m.style.transform = "none"; m.style.opacity = 1; m.style.visibility = "inherit"; m.offsetWidth; me.land = 1; m.className = "go back"; m.style.transform = me.from(c); me.t = setTimeout(function () { me.off(); }, 270);
    }
  };
  // as on Android: a group opens at once from the TV's own copy and is checked with the provider behind it; the other groups
  // are read one by one while no key is pressed and nothing plays, so the next one is there before it is asked for
  var Lib = {
    run: {}, tried: {}, bad: 0, rest: 0, busy: 0, OLD: 8 * 3600000, SOON: 600000,
    base: function (ser) { return pn() + (ser ? "_s" : "_m"); },
    age: function (b, id) { return Date.now() - (Number(LS.obj("vt_" + b, {})[id]) || 0); },
    mark: function (b, id) { var o = LS.obj("vt_" + b, {}); o[id] = Date.now(); LS.set("vt_" + b, JSON.stringify(o)); },
    /** everything is asked for again (Reload); the copies stay for a provider that does not answer */
    old: function () { var me = this; st.lists.forEach(function (p) { ["_m", "_s"].forEach(function (x) { var o = LS.obj("vt_" + p.name + x, {}), k; for (k in o) o[k] = 1; LS.set("vt_" + p.name + x, JSON.stringify(o)); }); }); me.rest = 0; me.tried = {}; V.cats = {}; V.items = {}; },
    line: function (x) { return [x.id, x.n, x.p, x.at, x.ext || "", x.r, x.y, String(x.plot || "").slice(0, 320)].map(function (v) { return String(v == null ? "" : v).replace(/[\t\n\r]+/g, " "); }).join("\t"); },
    unpack: function (t, ser) { return !t || t === "-" ? [] : t.split("\n").map(function (l) { var p = l.split("\t"), x = { id: Number(p[0]), n: p[1], p: p[2], at: Number(p[3]) || 0, r: p[5], y: p[6] }; if (ser) { x.s = 1; x.plot = p[7]; } else x.ext = p[4] || "mp4"; return x; }); },
    keep: function (k, a) { var l = Object.keys(V.items); if (!V.items[k] && l.length > 11) delete V.items[l[0]]; V.items[k] = a; },
    /** a group from the provider: one request, however many wait for it; "quiet" keeps it on the TV only */
    ask: function (ser, id, ok, bad, quiet) {
      var me = this, b = me.base(ser), k = b + "/" + id, w = me.run[k]; if (w) { if (!quiet) w.loud = 1; w.push([ok, bad]); return; } w = me.run[k] = [[ok, bad]]; w.loud = !quiet;
      function bye(e) { delete me.run[k]; w.forEach(function (f) { if (f[1]) f[1](e); }); }
      getBig(api(ser ? "get_series" : "get_vod_streams", "&category_id=" + encodeURIComponent(id)), function (l) {
        var a = [], t = []; pieces([
          [l && l.length ? l : [], function (x) { x = ser ? seriesRow(x) : movieRow(x); if (x.id) a.push(x); }], function () { a.sort(function (x, y) { return y.at - x.at; }); if (w.loud || V.items[k]) { me.keep(k, a); delete me.run[k]; w.forEach(function (f) { f[0](a); }); w = []; } }, [a, function (x) { t.push(me.line(x)); }]
        ], function (e) { if (e) { bye("bad answer"); return; } delete me.run[k]; DB.set("vl_" + k, t.length ? t.join("\n") : "-"); me.mark(b, id); if (ser) me.stamps(b, a); w.forEach(function (f) { f[0](a); }); });
      }, bye, 60000);
    },
    stamps: function (b, a) { var pl = b.slice(0, -2), f = setOf(LS.obj("vfav_s_" + pl, []).map(function (y) { return y.id; })), o = LS.obj("vat_" + pl, {}), ch = 0; a.forEach(function (x) { if (f[x.id] && x.at && o[x.id] !== x.at) { o[x.id] = x.at; ch = 1; } }); if (ch) LS.set("vat_" + pl, JSON.stringify(o)); },
    /** a group, at once when it is on the TV */
    list: function (ser, id, ok, bad) {
      var me = this, b = me.base(ser), k = b + "/" + id; if (V.items[k]) { ok(V.items[k]); return; }
      if (me.age(b, id) > 40 * 86400000 && !Number(LS.obj("vt_" + b, {})[id])) { me.ask(ser, id, ok, bad); return; }
      DB.get("vl_" + k, function (t) { if (t) { var a = me.unpack(t, ser); me.keep(k, a); ok(a); } else me.ask(ser, id, ok, bad); });
    },
    /** the groups, at once when they are on the TV; "again" is called when the provider's answer is another */
    cats: function (ser, ok, bad, again) {
      var me = this, b = me.base(ser), have = V.cats[b] || LS.obj("vc_" + b, null);
      function fresh() { if (me.base(ser) !== b) return; vcats(ser, function (a) { if (!a.length && have && have.length) return; me.mark(b, "_"); var t = JSON.stringify(a), same = have && JSON.stringify(have) === t; LS.set("vc_" + b, t); V.cats[b] = a; if (!have || !have.length) ok(a); else if (!same && again) again(a); }, function (e) { if (!have || !have.length) bad(e); }); }
      if (have && have.length) { V.cats[b] = have; ok(have); if (me.age(b, "_") > me.SOON) setTimeout(fresh, 700); } else fresh();
    },
    /** the next group that is not on the TV yet, the nearest to the one being looked at first */
    todo: function (ser, here) {
      var me = this, b = me.base(ser), a = V.cats[b] || LS.obj("vc_" + b, null), t = LS.obj("vt_" + b, {}), now = Date.now(), at = -1, i, d, c;
      if (!a || !a.length || now - (Number(t._) || 0) > me.OLD) return now - (me.tried[b] || 0) > 1800000 ? { b: b, ser: ser } : null;
      a = Arr.vod(ser, a); if (here) a.forEach(function (x, j) { if (x.id === here) at = j; }); if (at < 0) at = 0;
      for (d = 0; d < a.length; d++) for (i = d ? -1 : 1; i < 2; i += 2) { c = a[at + d * i]; if (c && now - (Number(t[c.id]) || 0) > me.OLD && now - (me.tried[b + "/" + c.id] || 0) > 1800000) return { b: b, ser: ser, id: c.id }; }
      return null;
    },
    tick: function () {
      var me = this, now = Date.now(), home = cur === "home" || cur === "reel", ser = V.series, n, k;
      if (me.busy || now < me.rest || WL.on || !st.pl || !st.pl.server || menuOn() || !(home ? st.groups : cur === "vod" || cur === "info") || now - keyAt < (home ? 5000 : 1200)) return;
      n = me.todo(ser, cur === "vod" && V.cat ? V.cat.id : LS.get("vcat_" + me.base(ser))) || me.todo(!ser, LS.get("vcat_" + me.base(!ser))); if (!n) { me.rest = now + 300000; return; }
      me.busy = 1; me.tried[n.id ? n.b + "/" + n.id : n.b] = now;
      function end() { me.busy = 0; me.bad = 0; setTimeout(function () { me.tick(); }, 250); } function no() { me.busy = 0; if (++me.bad > 2) { me.bad = 0; me.rest = Date.now() + 900000; } }
      if (n.id) me.ask(n.ser, n.id, end, no, true); else { k = n.b; vcats(n.ser, function (a) { if (a.length) { LS.set("vc_" + k, JSON.stringify(a)); if (!V.cats[k]) V.cats[k] = a; me.mark(k, "_"); } end(); }, no); }
    },
    /** every title of this side, for the search: from the TV when all its groups are there, else from the provider */
    all: function (ser, ok, bad) {
      var me = this, b = me.base(ser), a = V.cats[b] || LS.obj("vc_" + b, null), t = LS.obj("vt_" + b, {}), left, parts = [], miss = 0;
      function net() { getBig(api(ser ? "get_series" : "get_vod_streams"), function (l) { ok((l || []).map(ser ? seriesRow : movieRow)); }, bad, 90000); }
      if (Who.kid()) {   // only what is his: group by group, never the whole list of the provider
        if (!a) { me.cats(ser, function () { me.all(ser, ok, bad); }, bad); return; } var mine = Arr.vod(ser, a).filter(function (c) { return Who.vod(c, ser); }), got = [], wait = mine.length, ids = {}; if (!wait) { ok([]); return; }
        mine.forEach(function (c) { function end(l) { (l || []).forEach(function (x) { if (!ids[x.id]) { ids[x.id] = 1; got.push(x); } }); if (!--wait) ok(got); } me.list(ser, c.id, end, function () { end(); }); }); return;
      }
      a = a ? Arr.vod(ser, a).filter(function (c) { return !Pin.vod(c); }) : []; if (!a.length || a.some(function (c) { return !t[c.id]; })) { net(); return; } left = a.length;
      a.forEach(function (c, i) { DB.get("vl_" + b + "/" + c.id, function (s) { if (s) parts[i] = me.unpack(s, ser); else miss++; if (--left) return; if (miss) { net(); return; } var ids = {}, out = []; parts.forEach(function (l) { l.forEach(function (x) { if (!ids[x.id]) { ids[x.id] = 1; out.push(x); } }); }); ok(out); }); });
    },
    /** the provider did not answer there: the relay for ten minutes, and it is asked again where the provider is */
    lost: function () { this.no = Date.now(); LS.del("ng_origin_" + pn()); },
    /** the provider itself, when the TV knows where it is: one stop less than through the relay (as on Android) */
    direct: function () { var o = LS.obj("ng_origin_" + pn(), null); return o && o.o && o.f === st.pl.server && Date.now() - (this.no || 0) > 600000 ? o.o : ""; }
  };
  setInterval(function () { Lib.tick(); }, 600);

  // ------------------------------------------------------------------ the details of a title, kept twenty minutes
  var Info = { m: {}, n: 0 };
  function infoOf(ser, id, ok, bad, fresh) {
    var k = pn() + (ser ? "_s" : "_m") + id, o = Info.m[k], now = Date.now(); if (!fresh && o && o.v && now - o.t < 1200000) { ok(o.v); return; }
    if (o && o.w) { o.w.push([ok, bad]); return; } if (Info.n > 60) { Info.m = {}; Info.n = 0; }
    o = Info.m[k] = { w: [[ok, bad]], t: now }; Info.n++;
    function end(v, e) { var w = o.w; o.w = null; if (v) { o.v = v; o.t = Date.now(); } else if (Info.m[k] === o) delete Info.m[k]; w.forEach(function (f) { if (v) f[0](v); else if (f[1]) f[1](e); }); }
    var u = api(ser ? "get_series_info" : "get_vod_info", (ser ? "&series_id=" : "&vod_id=") + id), d = Lib.direct();
    function relay() { get(u, function (v) { end(v || {}); }, function (e) { end(null, e); }, 40000); }
    if (d) get(d + u.slice(st.pl.server.length), function (v) { if (v && (v.info || v.episodes || v.movie_data)) end(v); else relay(); }, function () { Lib.lost(); relay(); }, 9000); else relay();
  }
  function pic(u) { u = String(u || ""); return /^https?:\/\//.test(u) ? u : ""; }
  /** the wide picture: the provider's backdrop, else its big cover, else the poster */
  function wideOf(o, p) { var f = (o && o.info) || {}, b = f.backdrop_path, i; if (b && typeof b === "object") { for (i = 0; i < b.length; i++) if (pic(b[i])) return b[i]; b = ""; } return pic(b) || pic(f.cover_big) || pic(f.movie_image) || p || ""; }
  function castOf(o) { var f = (o && o.info) || {}, c = String(f.cast || f.actors || "").replace(/^\s+|\s+$/g, ""); return !c || c === "null" ? "" : c; }
  function plotOf(o) { var f = (o && o.info) || {}, p = String(f.plot || f.description || "").replace(/^\s+|\s+$/g, ""); return p === "null" ? "" : p; }
  function parseDur(t) { var n = String(t || "").split(":").map(Number), m; if (n.length === 3) return (n[0] * 3600 + n[1] * 60 + n[2]) * 1000 || 0; if (n.length === 2) return (n[0] * 60 + n[1]) * 1000 || 0; m = /(\d+)\s*min/.exec(t || ""); return m ? m[1] * 60000 : 0; }
  function mins(ms) { var m = Math.max(1, Math.floor(ms / 60000)); return m >= 60 ? Math.floor(m / 60) + "h " + m % 60 + "m" : m + " min"; }
  /** "2024  •  4 seasons  •  Drama" / "2019  •  1h 52m  •  Drama" */
  function lineOf(o, ser, y) {
    var f = (o && o.info) || {}, yr = "", n, d; [f.releasedate, f.releaseDate, f.release_date, f.year, y].forEach(function (v) { v = String(v || "").slice(0, 4); if (!yr && /^\d{4}$/.test(v)) yr = v; });
    if (ser) { n = Object.keys((o && o.episodes) || {}).length; d = n ? rtl(tr(n + (n > 1 ? " seasons" : " season"))) : ""; } else { d = Number(f.duration_secs) * 1000 || parseDur(f.duration); d = d ? rtl(tr(mins(d))) : ""; }
    return [yr, d, String(f.genre || "").replace(/^\s+|\s+$/g, "")].filter(function (v) { return v && v !== "null"; }).join("   \u2022   ");
  }
  /** the provider writes "Series - S01E03 - Its name": only the name is the episode's own */
  function epTitle(t) { t = title(String(t || "")); var m = /\bS\d{1,2}\s*[.\-_ ]?\s*E\d{1,4}\b\s*[-:._|]*\s*/i.exec(t); if (m) t = t.slice(m.index + m[0].length); return t.replace(/^\s+|\s+$/g, ""); }
  /** a series' episodes by season, in their order (some providers list a season newest first) */
  function episodesOf(o) {
    var e = (o && o.episodes) || {}, out = { seas: [], eps: {} };
    out.seas = Object.keys(e).filter(function (s) { return e[s] && e[s].length; }).sort(function (a, b) { return a - b; });
    out.seas.forEach(function (s) {
      var l = e[s].map(function (p, i) { var f = p.info && !(p.info instanceof Array) ? p.info : {}, t = epTitle(p.title); return { id: Number(p.id), num: Number(p.episode_num) || i + 1, t: t && !/^Episode \d+$/.test(t) ? t : tr("Episode " + (p.episode_num || i + 1)), ext: p.container_extension || "mp4", d: f.duration || "", ds: Number(f.duration_secs) * 1000 || parseDur(f.duration), img: pic(f.movie_image), plot: f.plot && f.plot !== "null" ? String(f.plot) : "", s: s }; });
      out.eps[s] = l.sort(function (a, b) { return a.num - b.num; });
    });
    return out;
  }

  // ------------------------------------------------------------------ one movie / one series (as on Android): its picture behind, the
  // story, and a row of pictures for every season with how far each episode is and how much of it is left
  var I = { x: null, btns: [], b: 0, zone: "btn", seas: [], s: 0, k: {}, eps: {}, rows: [], o: null, du: null }, CW = 440, ROWH = 388, CARDS = 6;
  function openInfo(x, back, then) {
    if (!x) return; var card = then || back === "home" ? null : Fly.card(); Fly.stay = 0;
    I.x = x; I.back = back || "vod"; I.b = 0; I.zone = "btn"; I.eps = {}; I.seas = []; I.s = 0; I.k = {}; I.o = null; I.rows = []; I.du = null; show("info"); on(S["s-info"], "ser", !!x.s);
    S.ititle.textContent = title(x.n); S.ititle.setAttribute("dir", "auto"); S.icast.textContent = ""; S.iline.textContent = String(x.y || "").slice(0, 4); rate(x.r); if (x.plot) S.iplot.textContent = x.plot; else S.iplot.innerHTML = SKP; S.ibtn.innerHTML = ""; S.itrack.innerHTML = x.s ? skRow() : ""; art("", POSTER); Fly.open(x, card); buttons();
    on(S["s-info"], "in", false); if (!Fly.lite()) { S["s-info"].offsetWidth; on(S["s-info"], "in", true); }
    infoOf(!!x.s, x.id, function (o) {
      if (I.x !== x) return; I.o = o; var f = o.info || {}, d = o.movie_data || {}, m, y, want, q = null; S.itrack.innerHTML = ""; I.rows = []; if (!x.p) { x.p = pic(f.cover || f.movie_image); if (x.p && cur === "info") Fly.open(x, null); }
      rate(f.rating || x.r); S.iline.textContent = lineOf(o, x.s, x.y); m = castOf(o); S.icast.innerHTML = m ? "<b>" + tr("Cast:") + "</b>  " + esc(m) : ""; S.iplot.textContent = plotOf(o) || x.plot || ""; m = wideOf(o, ""); if (m && m !== x.p) art(m, WIDE);
      if (!x.s) { if (d.container_extension) x.ext = d.container_extension; buttons(); if (then && cur === "info") then(); return; }
      m = episodesOf(o); I.seas = m.seas; I.eps = m.eps; if (!m.seas.length) { S.iplot.textContent = tr("No episodes here"); buttons(); return; }
      y = ofSeries(x.id); want = y ? Number(String(y.k).slice(1)) : Number(LS.get("ep_" + pn() + "_" + x.id)); flatEps().forEach(function (p) { if (p.id === want) q = p; }); q = nextUp() || q; if (q) onto(q); else rowsDraw();
      buttons(); if (then && cur === "info") then();
    }, function (e) { if (I.x === x) S.itrack.innerHTML = ""; if (I.x === x) S.iplot.textContent = x.s ? tr("Could not load the episodes  (" + e + ")") : x.plot || ""; });
  }
  function rate(r) { var v = Number(r) || 0; S.irate.textContent = v ? v.toFixed(1) : ""; S.irate.style.display = v ? "" : "none"; }
  /** the wide picture; the poster stands on the page until it has come, and stays when there is none (a tall picture is none) */
  function art(u, size) {
    var m = S.iart, s = Pix.at(u, size), n; if (m._u === s) return; m._u = s; if (!s) { m.className = ""; m.removeAttribute("src"); return; }
    function show(v) { if (m._u !== s) return; if (size === POSTER) m.className = ""; m.onload = function () { m.className = "on"; Fly.gone(); }; m.onerror = function () { m.className = ""; }; m.src = v; }
    if (size === POSTER) { show(s); return; }
    n = new Image(); n.onload = function () { if (n.naturalHeight <= n.naturalWidth) show(s); }; n.onerror = function () { if (s !== u && m._u === s) { n.onload = function () { if (n.naturalHeight <= n.naturalWidth) show(u); }; n.onerror = null; n.src = u; } }; n.src = s;
  }
  function flatEps() { var a = []; I.seas.forEach(function (n) { a = a.concat(I.eps[n]); }); return a; }
  function epNow() { var l = I.eps[I.seas[I.s]] || []; return l[I.k[I.seas[I.s]] || 0]; }
  function nextOf(q) { if (!q || !F.x || !I.x || I.x.id !== F.x.sid) return null; var a = flatEps(), i; for (i = 0; i < a.length; i++) if (a[i].id === q.id) return a[i + 1] || null; return null; }
  function nextUp() {   // the episode the first button plays: the one left in the middle, else the one after the last watched, else the first
    var y = ofSeries(I.x.id), a = flatEps(), i, k = y ? Number(String(y.k).slice(1)) : 0;
    for (i = 0; i < a.length; i++) if (a[i].id === k) { while (a[i + 1] && done("e" + a[i].id) && !at("e" + a[i].id)) i++; return a[i]; }
    for (i = 0; i < a.length; i++) if (at("e" + a[i].id) > 0 && !done("e" + a[i].id)) return a[i];
    for (i = a.length - 1; i >= 0; i--) if (done("e" + a[i].id)) return a[i + 1] || a[i];
    return a[0] || null;
  }
  function onto(q) { I.s = Math.max(0, I.seas.indexOf(q.s)); (I.eps[q.s] || []).forEach(function (p, i) { if (p.id === q.id) I.k[q.s] = i; }); rowsDraw(); }
  /** where an episode is: {done, go, f: how far (0-1), t: the words on its picture} */
  function epState(p) {
    var k = "e" + p.id, dn = done(k), ps = at(k), du; if (!I.du) { I.du = {}; places().forEach(function (y) { if (Number(y.dur)) I.du[y.k] = Number(y.dur); }); }
    du = I.du[k] || p.ds; var go = ps > 0 && !dn;
    return { done: dn, go: go, f: dn ? 1 : go && du ? clamp(ps / du, .03, 1) : 0, t: dn ? "\u2713  Watched" : go ? du > ps ? clock(ps) + " / " + clock(du) + "   \u00B7   " + mins(du - ps) + " left" : "\u25BA  " + clock(ps) : du ? Math.round(du / 60000) + " min" : "" };
  }
  function rowsDraw() {
    for (var r = 0; r < I.seas.length; r++) if (Math.abs(r - I.s) <= 1) rowDraw(r); else if (I.rows[r]) I.rows[r].e.style.visibility = "hidden";
    var t = "translateY(" + -I.s * ROWH + "px)"; S.itrack.style.webkitTransform = t; S.itrack.style.transform = t;
  }
  function rowDraw(r) {
    var w = I.rows[r], s = I.seas[r], l = I.eps[s], k = I.k[s] || 0, here = I.zone === "eps" && r === I.s, seen = 0, off = clamp(k, 0, Math.max(0, l.length - 4)), i, j, c, p, q;
    if (!w) {
      w = I.rows[r] = { e: el("div", "srow", S.itrack), c: [] }; w.e.style.top = r * ROWH + "px"; w.h = el("div", "sh", w.e); w.n = el("div", "sn", w.e);
      for (i = 0; i < Math.min(CARDS, l.length); i++) { c = el("div", "ec", w.e); c.b = el("div", "ep", c); c.im = el("img", "", c.b); el("div", "es", c.b); c.st = el("div", "et", c.b); c.ln = el("div", "el", c.b); c.nm = el("div", "en", c); c.nm.setAttribute("dir", "auto"); c.nm.setAttribute("data-raw", "1"); Pix.make(c.im); w.c.push(c); }
    }
    w.e.style.visibility = "inherit"; l.forEach(function (x) { if (done("e" + x.id)) seen++; });
    w.h.textContent = "Season " + s + (seen ? "   \u00B7   \u2713 " + seen + " / " + l.length : ""); w.n.textContent = here ? k + 1 + " / " + l.length : l.length + (l.length > 1 ? " episodes" : " episode");
    for (i = 0; i < w.c.length; i++) {
      j = off + i; c = w.c[j % w.c.length]; p = l[j]; if (!p) { c.style.visibility = "hidden"; continue; }
      c.style.visibility = "inherit"; c.style.left = 88 + i * CW + "px"; on(c, "sel", here && j === k); c.setAttribute("data-r", r); c.setAttribute("data-k", j);
      if (c._id !== p.id) { c._id = p.id; Pix.put(c.im, p.img || wideOf(I.o, I.x.p), STILLS); c.nm.textContent = "E" + p.num + ".  " + p.t; }
      q = epState(p); c.st.textContent = q.t; c.st.className = "et" + (q.done ? " dn" : q.go ? " go" : ""); c.st.style.display = q.t ? "" : "none"; c.ln.style.width = q.f * 100 + "%"; on(c.ln, "dn", q.done); on(c, "seen", q.done);
    }
  }
  function buttons() {
    var x = I.x, b = [], k = "m" + x.id, p, q, X = 0, Y = 0;
    if (x.s) { q = nextUp(); if (q) b.push(["go", "\u25BA  " + (at("e" + q.id) && !done("e" + q.id) ? "Resume" : "Play") + "  S" + q.s + " E" + q.num]); if (I.seas.length > 1) b.push(["seas", "Seasons  \u25BE"]); }
    else { p = at(k); if (p) b.push(["go", "\u25BA  Resume from " + clock(p)], ["new", "From the start"]); else b.push(["new", "\u25BA  Play"]); }
    b.push(["fav", isVfav(!!x.s, x.id) ? "\u2605  Remove from Favorites" : "\u2606  Add to Favorites"]);
    if (!x.s) b.push(["seen", done(k) ? "Mark not watched" : "\u2713  Mark watched"]);
    if (x.s ? ofSeries(x.id) : placeOf(k)) b.push(["del", "\u2715  Remove from Continue watching"]);
    I.btns = b; I.b = clamp(I.b, 0, b.length - 1); S.ibtn.innerHTML = "";
    b.forEach(function (c, i) { var e = el("div", "btn" + (I.zone === "btn" && i === I.b ? " sel" : ""), S.ibtn, tr(c[1])), w = e.offsetWidth; if (X && X + w > 1744) { X = 0; Y += 100; } e.style.left = X + "px"; e.style.top = Y + "px"; e.setAttribute("data-b", i); c.x = X + w / 2; c.y = Y; X += w + 20; });
  }
  function press(b) {
    var x = I.x, k = "m" + x.id, q;
    if (b === "fav") flipV(!!x.s, x);
    else if (b === "seas") {
      menu("Seasons", I.seas.map(function (s, i) { return { t: "Season " + s + "   \u00B7   " + I.eps[s].length + " episodes", i: i, on: i === I.s }; }), function (m) { menuOff(); I.s = m.i; I.k[I.seas[m.i]] = 0; I.zone = "eps"; buttons(); rowsDraw(); }); return;
    }
    else if (b === "del") { if (x.s) { q = ofSeries(x.id); if (q) forget(q.k); } else forget(k); toast("Removed from Continue watching"); I.b = 0; I.du = null; if (x.s) rowsDraw(); }
    else if (b === "seen") { if (done(k)) { mark(k, false); Sync.soon(2000); } else finish(k); }
    else if (x.s) { q = nextUp(); if (q) { onto(q); episode(q, done("e" + q.id) ? 0 : at("e" + q.id)); } return; }
    else { play(b === "go" ? at(k) : 0, true); return; }
    buttons();
  }
  function play(from, asked) { var x = I.x; film({ k: "m" + x.id, id: x.id, ext: x.ext || "mp4", t: String(x.n), n: title(x.n), nm: title(x.n), p: x.p, kind: "movie" }, from, asked); }
  function marked(p, yes, upTo) {
    var a, i; if (upTo) { a = flatEps(); for (i = 0; i < a.length; i++) { finish("e" + a[i].id); if (a[i].id === p.id) break; } toast("\u2713 Watched up to E" + p.num); }
    else if (yes) { finish("e" + p.id); toast("\u2713 E" + p.num + " watched"); } else { mark("e" + p.id, false); Sync.soon(2000); toast("E" + p.num + " not watched"); }
    I.du = null; rowsDraw(); buttons();
  }
  function epMenu(p, hold) {
    var k = "e" + p.id, a, dn = done(k), head = "S" + p.s + " E" + p.num + "   \u00B7   " + p.t;
    if (!hold) a = [{ t: "\u25BA  Resume from " + clock(at(k)), d: "go" }, { t: "From the beginning", d: "new" }, { t: "\u2713  Mark watched", d: "seen" }];
    else { a = [{ t: dn ? "Mark not watched" : "\u2713  Mark watched", d: dn ? "un" : "seen" }]; if (!dn && flatEps()[0].id !== p.id) a.push({ t: "\u2713  Mark watched up to here", d: "upto" }); }
    menu(head, a, function (m) { menuOff(); if (m.d === "go") episode(p, at(k), true); else if (m.d === "new") episode(p, 0, true); else marked(p, m.d === "seen", m.d === "upto"); }, 0);
  }
  function keyInfo(k) {
    var i, best, b = I.btns[I.b], s = I.seas[I.s], l = I.eps[s] || [], p = epNow();
    if (k === "back" || k === "exit") { if (I.zone === "eps" && k === "back") { I.zone = "btn"; I.b = 0; buttons(); rowsDraw(); return; } if (I.back === "home") { home(); return; } show(I.back); if (I.back === "vod") relist(); Fly.back(); return; }
    if (I.zone === "btn") {
      if (k === "left" || k === "right") { I.b = clamp(I.b + (k === "left" ? -1 : 1), 0, I.btns.length - 1); buttons(); }
      else if (k === "up" || k === "down") {
        for (i = 0; b && i < I.btns.length; i++) if (k === "up" ? I.btns[i].y < b.y : I.btns[i].y > b.y) if (best == null || Math.abs(I.btns[i].x - b.x) < Math.abs(I.btns[best].x - b.x)) best = i;
        if (best != null) { I.b = best; buttons(); } else if (k === "down" && I.x.s && I.seas.length) { var q = nextUp(); I.zone = "eps"; if (q) onto(q); else rowsDraw(); buttons(); }
      }
      else if ((k === "ok" || k === "play" || k === "playpause") && b) press(k === "ok" ? b[0] : I.btns[0][0]);
      return;
    }
    if (k === "left" || k === "right" || k === "chup" || k === "chdown" || k === "ff" || k === "rew") { i = clamp((I.k[s] || 0) + { left: -1, right: 1, chup: -4, chdown: 4, rew: -4, ff: 4 }[k], 0, l.length - 1); if (i !== (I.k[s] || 0)) { I.k[s] = i; rowsDraw(); } }
    else if (k === "up") { if (I.s) { I.s--; rowsDraw(); } else { I.zone = "btn"; I.b = 0; buttons(); rowsDraw(); } }
    else if (k === "down") { if (I.s + 1 < I.seas.length) { I.s++; rowsDraw(); } }
    else if (p && (k === "ok" || k === "play" || k === "playpause")) { if (k === "ok" && at("e" + p.id) > 0 && !done("e" + p.id)) epMenu(p); else episode(p, done("e" + p.id) ? 0 : at("e" + p.id), true); }
    else if (p && k === "hold") epMenu(p, true);
  }
  function epName(q) { return String(I.x.n) + " \u00B7 S" + q.s + " E" + q.num; }
  function episode(p, from, asked) { if (!p) return; LS.set("ep_" + pn() + "_" + I.x.id, String(p.id)); film({ k: "e" + p.id, id: p.id, ext: p.ext, t: epName(p), n: title(I.x.n) + "  \u00B7  S" + p.s + " E" + p.num, nm: title(I.x.n), se: "S" + p.s + " \u00B7 E" + p.num, p: I.x.p, kind: "series", sid: I.x.id, ep: p }, from || 0, asked); }
  /** the episodes after this one, as Android keeps them with the title: [[link, title, key], ...] */
  function after(q) { var a = flatEps(), i; for (i = 0; i < a.length; i++) if (a[i].id === q.id) return a.slice(i + 1, i + 41).map(function (p) { return [vodUrl("series", p.id, p.ext), epName(p), "e" + p.id]; }); return []; }

  // ------------------------------------------------------------------ playing a movie or an episode
  var F = { x: null, to: null }, GOLD = "#E9B949";
  IC.play = "M8,5v14l11,-7z"; IC.pause = "M6,19h4V5H6v14zM14,5v14h4V5h-4z"; IC.zero = "M6,6h2v12H6zM9.5,12l8.5,6V6z"; IC.next = "M6,18l8.5,-6L6,6v12zM16,6v12h2V6h-2z";
  IC.more = "M6,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM18,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM12,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z";
  IC.subs = "M20,4H4c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V6c0,-1.1 -0.9,-2 -2,-2zM4,12h4v2H4v-2zM14,18H4v-2h10v2zM20,18h-4v-2h4v2zM20,14H10v-2h10v2z";
  function film(x, from, asked) {
    S.fblk.style.visibility = "hidden"; cardOff(); trayOff(); subOff(); clearTimeout(jumpT); from = from || 0; var hold = !asked && from > 60000 && sw("askgo");
    Why.clear(); clearTimeout(F.rw); F.rw = 0; F.dur = 0; F.x = x; F.ok = false; F.fin = false; F.last = 0; F.ti = 0; F.from = from; F.again = 0; F.savedAt = 0; F.to = null; F.nextOff = 0; F.trk = 0; F.ask = 0; F.scrub = 0; F.at = Date.now(); S.fseek.style.visibility = "hidden";
    if (!x.se) { var m = / \u00B7 S(\d+) E(\d+)\s*$/.exec(x.t || ""); x.se = m ? "S" + m[1] + " \u00B7 E" + m[2] : ""; } if (!x.nm) x.nm = title(String(x.t || x.n).split(" \u00B7 S")[0]);
    Player.on(filmEvent); Player.rect(0, 0, 1920, 1080); show("film"); shape();
    ways(x);
    fnote(hold ? "" : "Loading\u2026"); Player.open(F.u[0], F.from, false, hold); Now.say(x.kind, x.n); barMake(); if (hold) { barOff(); askResume(from); } else barOn();
    clearInterval(F.tk); F.tk = setInterval(filmTick, 500);
  }
  /** the addresses of a film, the best first: the provider itself, then through the relay */
  function ways(x) {
    if (x.old) { F.u = x.u.slice(); F.dir = null; return; }
    var p = st.pl, b = (x.kind === "movie" ? "/movie/" : "/series/") + encodeURIComponent(p.user) + "/" + encodeURIComponent(p.pass) + "/" + x.id;
    F.u = [p.server + b + "." + x.ext, plain(p.server) + b + "." + x.ext, p.server + b + ".m3u8"]; F.dir = Lib.direct(); if (F.dir) F.u.unshift(F.dir + b + "." + x.ext);
  }
  function fnote(t) { S.fmsg.innerHTML = t ? "<span>" + esc(t) + "</span>" : ""; }
  function filmEvent(e, d, t) {
    if (cur !== "film" || F.rw && (e === "error" || e === "end")) return;
    if (e === "time") { if (!F.ok) { F.ok = true; Why.clear(); } if (!F.ask) fnote(""); if (!F.trk) { F.trk = 1; pickTracks(true); } if (Date.now() - F.savedAt > 5000) save(); }
    else if (e === "sub") sub(d, t); else if (e === "go") { if (!F.ask) fnote(""); } else if (e === "wait") { if (!F.ask) fnote("Loading\u2026"); }
    else if (e === "end") { if (F.x.old && Old.more(F.x)) return; save(true); Player.stop(); barOff(); fnote(""); if (nextOf(F.x.ep) && sw("autonext")) nextCard(true); else endFilm(); }
    else if (e === "error") {
      var x = F.x, go = function (ms) { F.rw = setTimeout(function () { F.rw = 0; if (F.x === x && cur === "film" && F.u[F.ti]) Player.open(F.u[F.ti], F.from, false, !!F.ask); }, ms); };
      if (F.ok && F.again++ < 6) { F.from = F.last || 0; F.trk = 0; fnote("Reconnecting\u2026"); go(1500); return; }
      if (!F.ok && !F.ti && F.dir) Lib.lost();
      if (!F.ok && ++F.ti < F.u.length) { if (!F.ask) fnote("Trying another way\u2026"); go(300); return; }
      askOut(); Player.stop(); Now.stop(); if (F.ok) F.from = F.last || 0;
      Why.start({ u: F.u[0], d: d, still: function () { return cur === "film" && F.x === x && Player.state() === "none"; }, put: function (h) { S.fmsg.innerHTML = '<span class="why">' + h + "</span>"; },
        go: function () { F.ok = false; F.ti = F.again = F.trk = 0; ways(x); F.u = F.u.slice(0, 2); fnote("Connecting\u2026"); Player.open(F.u[0], F.from, false); Now.say(x.kind, x.n); } });
    }
  }
  function save(ended) {
    var x = F.x; if (!x) return; var p = Player.pos(), d = Player.dur(), ser = x.kind === "series", l, n, now = Date.now(); F.savedAt = now; if (p > 0) F.last = p; if (x.old) return; I.du = null;
    function rest() { return places().filter(function (y) { return y.k !== x.k && !(ser && x.sid && String(y.k).charAt(0) === "e" && Number(y.s) === x.sid); }); }
    if (ended || d && p > d - 120000) {   // the last two minutes count as watched; the next episode takes its place
      if (F.fin) return; F.fin = true; mark(x.k, true); l = rest();
      if (ser && x.sid) {
        n = x.ep ? after(x.ep) : []; while (n.length && done(n[0][2])) n.shift();
        l.unshift(n.length ? { k: n[0][2], t: n[0][1], p: x.p || "", u: n[0][0], pos: 0, dur: 0, n: n.slice(1), s: x.sid, at: now } : { k: x.k, t: x.t, p: x.p || "", u: vodUrl("series", x.id, x.ext), pos: 0, dur: 0, s: x.sid, fin: true, last: !!x.ep, at: now });
      }
      setPlaces(l); Sync.soon(15000); return;
    }
    if (p < (ser ? 15000 : 60000)) return;
    F.fin = false; LS.set("pos_" + pn() + "_" + x.k, String(Math.floor(p))); LS.del("done_" + pn() + "_" + x.k); l = rest();
    n = { k: x.k, t: x.t, p: x.p || "", u: vodUrl(ser ? "series" : "movie", x.id, x.ext), pos: Math.floor(p), dur: Math.floor(d), s: x.sid || 0, at: now }; if (x.ep) { n.n = after(x.ep); if (!n.n.length) n.last = true; }
    l.unshift(n); setPlaces(l); Sync.soon(15000);
  }
  function endFilm() {
    var n;
    Why.halt();
    if (F.ok && Player.state() !== "none") save(); clearInterval(F.tk); clearTimeout(jumpT); F.to = null; F.ask = 0; S.fask.style.visibility = S.fseek.style.visibility = S.fblk.style.visibility = "hidden"; cardOff(); trayOff(); subOff(); barOff(); Player.stop(); Now.stop(); osdOff(); fnote(""); Sync.soon(1000); I.du = null;
    if (F.x && F.x.old) { n = F.x.old; F.x = null; if (n.back === "gd") { show("gd"); gdDraw(); } else if (n.back) { liveScreen(); tune(n.c.id); } return; }
    if (F.x && F.x.back) { if (F.x.back === "home") { home(); return; } show(F.x.back); relist(); return; } show("info"); I.b = 0; I.zone = I.x.s && I.zone === "eps" ? "eps" : "btn"; if (I.x.s) { var q = nextUp(); if (q) onto(q); else rowsDraw(); } buttons();
  }

  // ---- Resume or start over, before it plays: it goes on by itself after ten seconds
  function askResume(from) {
    F.ask = 1; F.askK = 0; var left = 10;
    S.fask.innerHTML = '<div class="nm" dir="auto" data-raw="1">' + esc(F.x.nm) + "</div>" + (F.x.se ? '<div class="se">' + esc(F.x.se) + "</div>" : "") + '<div class="ps"><span class="pill sel">' + icon("play", 34) + "Resume from " + clock(from) + '</span><span class="pill">' + icon("reload", 34) + 'Start over</span></div><div class="ct"></div>'; S.fask.style.visibility = "inherit";
    (function tick() { if (!F.ask) return; if (left <= 0) { askGo(0); return; } S.fask.querySelector(".ct").textContent = "Resumes by itself in " + left-- + " s"; F.askT = setTimeout(tick, 1000); })();
  }
  function askOut() { F.ask = 0; clearTimeout(F.askT); S.fask.style.visibility = "hidden"; }
  function askGo(k) { askOut(); if (k) F.from = 0; Player.release(!!k); if (!F.ok) fnote("Loading\u2026"); barOn(); }

  // ---- the bar (owner, 28 Dec 2026: "the Samsung player was nicer; let the list be on the right"): the name, the time and one line. Left and
  // right move ten seconds, faster when held. Up takes hold of the line: left and right draw it along, OK goes there. Down
  // opens the list on the right. OK pauses and goes on.
  function shape() { var m = Player.mode(); Player.mode(m, true); }
  function barMake() { var x = F.x, e = x.ep ? "S" + x.ep.s + " E" + x.ep.num : String(x.se || "").replace(" \u00B7 ", " "); S.fname.innerHTML = '<bdi>' + esc(x.nm) + "</bdi>" + (e ? "&nbsp;&nbsp;\u00B7&nbsp;&nbsp;" + esc(e) : ""); }
  function barOn() { F.bar = 1; F.at = Date.now(); on(S.fb, "on", true); barDraw(); on(S.fsub, "up", true); }
  function barOff() { F.bar = 0; F.scrub = 0; on(S.fb, "on", false); on(S.fb, "grab", false); on(S.fsub, "up", false); if (F.to == null) S.fseek.style.visibility = "hidden"; }
  function barDraw() {
    var now = Player.pos() || F.last || F.from, p = F.to != null ? F.to : now, d = Player.dur() || F.dur || 0, ps = Player.state() === "paused", f, t, x; if (Player.dur()) F.dur = d;
    t = (ps ? icon("pause", 34) : "") + "<span>" + clock(p) + (d ? "  /  " + clock(d) : "") + "</span>"; if (S.fpos._t !== t) { S.fpos._t = t; S.fpos.innerHTML = t; }
    f = d ? clamp(p / d, 0, 1) : 0; S.fline.style.width = S.fknob.style.left = f * 100 + "%"; S.fck.textContent = hma(Date.now() / 1000); S.fleft.textContent = d ? "Ends " + hma((Date.now() + Math.max(0, d - p)) / 1000) : ""; on(S.fb, "grab", !!F.scrub);
    // under the knob: where it would go, and how far that is from here
    if (F.scrub || F.to != null) { x = p - now; t = "<b>" + clock(p) + "</b>" + (F.to != null && Math.abs(x) >= 1000 ? "<i>" + (x > 0 ? "+" : "\u2212") + clock(Math.abs(x)) + "</i>" : ""); if (S.fseek._t !== t) { S.fseek._t = t; S.fseek.innerHTML = t; } S.fseek.style.left = clamp(96 + f * 1728, 236, 1684) + "px"; S.fseek.style.visibility = "inherit"; }
  }
  function flipPlay() { if (Player.state() === "paused") Player.resume(); else Player.pause(); barOn(); return Player.state() === "paused"; }

  // ---- moving in the film
  var jumpT = 0;
  function seekBy(dir) {
    var now = Date.now(); F.rep = F.dir === dir && now - F.sa < 280 ? F.rep + 1 : 0; F.dir = dir; F.sa = now;
    pend(dir * (F.rep < 4 ? 10000 : F.rep < 12 ? 30000 : F.rep < 24 ? 60000 : F.rep < 40 ? 120000 : 300000));
  }
  /** the line is held: one press is ten seconds, a held arrow crosses the whole film in a few seconds, whatever its length */
  function drag(dir) {
    var now = Date.now(), d = Player.dur() || 0, st = clamp(d / 200, 10000, 60000); F.rep = F.dir === dir && now - F.sa < 280 ? F.rep + 1 : 0; F.dir = dir; F.sa = now;
    pend(dir * (F.rep < 2 ? 10000 : F.rep < 10 ? st : F.rep < 24 ? st * 2 : st * 4));
  }
  function pend(ms) {
    var d = Player.dur(), p = F.to != null ? F.to : Player.pos(); if (Player.state() === "none") return; F.to = clamp(p + ms, 0, d ? d - 1000 : p + ms);
    barOn(); clearTimeout(jumpT); jumpT = setTimeout(commit, F.scrub ? 1800 : 900);
  }
  /** the arrow was let go: the film goes there (the held line waits for OK, or goes by itself after a moment) */
  function let_go() { if (F.to != null && !F.scrub) { clearTimeout(jumpT); jumpT = setTimeout(commit, 160); } }
  function commit() { var t = F.to; clearTimeout(jumpT); if (t == null) return; F.to = null; F.last = t; Player.seek(t); setTimeout(function () { if (F.to == null && !F.scrub) S.fseek.style.visibility = "hidden"; }, 700); }
  function grab(yes) { F.scrub = yes ? 1 : 0; if (yes) offerOff(); if (!yes && F.to == null) S.fseek.style.visibility = "hidden"; barOn(); }

  // ---- the last minute: the next episode is offered (owner, 29 Dec 2026: two minutes were too long, "make it a minute"; and the card was
  // big and lay over the subtitles; now one small line in the top corner). (Skip intro is not here: owner, 28 Dec 2026, "it must not learn from
  // me; as on Android or not at all". Android finds the intro by its sound, and a Samsung TV gives an app no sound to listen to.)
  var OFFER = 60000;
  function skipTick() {
    if (!F.x.sid || F.ask || F.card === "auto") return; if (menuOn() || F.tray || F.scrub) { offerOff(); return; } var p = Player.pos(), d = Player.dur(), nx = nextOf(F.x.ep); if (!p) return;
    if (d && nx && !F.nextOff && p >= d - OFFER && p < d - 1500) { if (F.card !== "next") nextCard(false); ring((d - p) / OFFER, Math.floor((d - p) / 1000)); } else if (F.card) cardOff();
  }
  function cardOff() { F.card = ""; clearInterval(F.cardT); S.fcard.style.visibility = "hidden"; S.fcard.innerHTML = ""; }
  /** the list or the episodes open in the same corner, or the line is held (OK is theirs then): the offer goes, and comes back after them */
  function offerOff() { if (F.card === "next") cardOff(); }
  /** auto: the episode ended and the next one starts after ten seconds; else the last minute:
   *  a small line waits, OK goes on, Back takes it away */
  function nextCard(auto) {
    var q = nextOf(F.x.ep), left = 10, rg; if (!q) { if (auto) endFilm(); return; } cardOff(); F.card = auto ? "auto" : "next"; S.fcard.className = auto ? "" : "mini";
    rg = '<svg class="rg" viewBox="0 0 76 76"><circle cx="38" cy="38" r="38" fill="rgba(0,0,0,.6)"/><circle cx="38" cy="38" r="31" fill="none" stroke="rgba(255,255,255,.25)" stroke-width="7"/><circle class="rr" cx="38" cy="38" r="31" fill="none" stroke="#fff" stroke-width="7" stroke-linecap="round" stroke-dasharray="195" transform="rotate(-90 38 38)"/><text x="38" y="48" font-size="29" font-weight="700" fill="#fff" text-anchor="middle"></text></svg>';
    S.fcard.innerHTML = !auto ? rg + "<b>Next episode</b><i>S" + q.s + " E" + q.num + "</i><em>OK</em>" : '<div class="np"><img src="' + esc(Pix.at(q.img || wideOf(I.o, F.x.p), STILLS)) + '" onerror="this.style.visibility=\'hidden\'">' + rg + '</div><div class="nt"><p>NEXT EPISODE</p><b>S' + q.s + " E" + q.num + '</b><i dir="auto" data-raw="1">' + esc(title(I.x.n)) + '</i><span class="pill sel">' + icon("play", 30) + "Play now</span></div>";
    S.fcard.style.visibility = "inherit"; if (!auto) return; if (Player.state() === "none") S.fblk.style.visibility = "visible"; if (F.bar && Player.state() === "none") barOff(); ring(1, left);
    F.cardT = setInterval(function () { if (cur !== "film") { cardOff(); return; } left--; if (left <= 0) { playNext(); return; } ring(left / 10, left); }, 1000);
  }
  function ring(f, n) { var r = S.fcard.querySelector(".rr"); if (!r) return; r.setAttribute("stroke-dashoffset", String(195 * (1 - clamp(f, 0, 1)))); S.fcard.querySelector("text").textContent = n; }
  function playNext() { var q = nextOf(F.x.ep); if (!q) { endFilm(); return; } if (Player.state() !== "none") save(); cardOff(); goEp(q); }
  function goEp(q) { onto(q); toast("S" + q.s + " E" + q.num + "   " + q.t); episode(q, done("e" + q.id) ? 0 : at("e" + q.id), true); }

  // ---- in the same place on the right: the episodes, a film's story, and films like it
  var Y = { s: "", l: [], list: null, up: 0 };
  function trayOff() { F.tray = 0; S.ftray.style.visibility = "hidden"; F.at = Date.now(); }
  function trayBox(kind, head, h) { menuOff(); offerOff(); F.tray = kind; S.ftray.className = kind; S.ftray.innerHTML = '<div class="hd"><b dir="auto" data-raw="1">' + tr(head) + "</b></div>" + h; S.ftray.style.visibility = "inherit"; barOn(); Y.list = null; Y.l = []; }
  function rows(step, n, make, paint) { var b = S.ftray.querySelector(".in"); b.style.height = step * n + "px"; return new List(b, step, n, make, paint, 1); }
  /** the episodes; "up": opened from the list, and Back goes there again */
  function tray(up) {
    if (!I.x || I.x.id !== F.x.sid || !I.seas.length) { toast("Loading the episodes\u2026"); return; }
    trayBox("eps", "Episodes", '<span class="ss"></span><div class="in"></div>'); Y.up = !!up;
    Y.list = rows(116, 6, function (e) { var b = el("div", "ep", e); e.im = Pix.make(el("img", "", b)); e.ln = el("div", "el", b); e.bd = el("div", "eb", b); e.nm = el("div", "nm", e); e.nm.setAttribute("dir", "auto"); e.nm.setAttribute("data-raw", "1"); e.sx = el("div", "sx", e); }, epRow); season(F.x.ep ? F.x.ep.s : I.seas[0]);
  }
  function season(s) {
    var i = I.seas.indexOf(s), k = 0, n = I.seas.length; if (i < 0) return; Y.s = s; Y.l = I.eps[s]; Y.l.forEach(function (p, j) { if (F.x.ep && p.id === F.x.ep.id) k = j; });
    S.ftray.querySelector(".ss").innerHTML = (n > 1 ? "<em" + (i ? "" : ' class="no"') + ">\u2039</em>" : "") + "Season " + esc(s) + (n > 1 ? "<em" + (i < n - 1 ? "" : ' class="no"') + ">\u203A</em>" : ""); Y.list.set(Y.l, k);
  }
  function epRow(e, p) {
    var me = F.x.ep && p.id === F.x.ep.id, q = epState(p), t; if (e._id !== p.id) { e._id = p.id; Pix.put(e.im, p.img || wideOf(I.o, F.x.p), "w300"); e.nm.textContent = "E" + p.num + ".  " + p.t; }
    if (me && Player.dur()) q = { done: false, go: true, f: Player.pos() / Player.dur(), left: Player.dur() - Player.pos() }; t = q.done ? "\u2713  Watched" : q.go ? q.left ? "\u25BA  " + mins(q.left) + " left" : q.t : q.t; e.sx.textContent = t; e.sx.className = "sx" + (q.done ? " dn" : q.go ? " go" : "");
    e.ln.style.width = q.f * 100 + "%"; on(e, "seen", q.done); e.bd.style.display = me ? "" : "none"; e.bd.textContent = "NOW";
  }
  function story(up) { var o = I.o; trayBox("story", esc(F.x.nm), '<div class="sl">' + esc(lineOf(o, false, "")) + '</div><div class="sp" dir="auto" data-raw="1">' + esc(plotOf(o) || tr("No story for this one")) + '</div><div class="sc2" dir="auto" data-raw="1">' + (castOf(o) ? "<b>" + tr("Cast") + "</b>&nbsp;&nbsp; " + esc(castOf(o)) : "") + "</div>"); Y.up = !!up; }
  function catOf() { return String(I.o && I.o.movie_data && I.o.movie_data.category_id || ""); }
  function alike(up) {
    var x = F.x; trayBox("more", "More like this", '<div class="in"></div>'); Y.up = !!up;
    Lib.list(false, catOf(), function (a) {
      if (F.tray !== "more" || F.x !== x) return; Y.l = a.filter(function (q) { return q.id !== x.id; }).slice(0, 40);
      Y.list = rows(116, 6, function (e) { var b = el("div", "ep", e); e.im = Pix.make(el("img", "", b)); e.nm = el("div", "nm", e); e.nm.setAttribute("dir", "auto"); e.nm.setAttribute("data-raw", "1"); e.sx = el("div", "sx", e); }, function (e, q) { if (e._id === q.id) return; e._id = q.id; Pix.put(e.im, q.p, POSTER); e.nm.textContent = title(q.n); e.sx.textContent = [String(q.y || "").slice(0, 4), Number(q.r) ? "\u2605 " + Number(q.r).toFixed(1) : ""].filter(Boolean).join("   \u00B7   "); }); Y.list.set(Y.l, 0);
    }, function () { });
  }
  function keyTray(k) {
    function back() { trayOff(); if (Y.up) filmMenu(1); }
    if (k === "back" || k === "stop") { back(); return; } if (k === "exit") { trayOff(); return; } if (k === "hold" || k === "tools" || k === "info") { trayOff(); filmMenu(); return; }
    var l = Y.list, d = { up: -1, down: 1, chup: -5, chdown: 5 }[k], i, p, kind = F.tray; if (!l) { if (k === "ok" || k === "left") back(); return; }
    if (d) { l.move(d); return; }
    if (F.tray === "eps" && (k === "left" || k === "right")) { i = I.seas.indexOf(Y.s) + (k === "left" ? -1 : 1); if (I.seas[i] != null) season(I.seas[i]); else if (k === "left") back(); return; }
    if (k === "left") { back(); return; } if (k !== "ok" && k !== "play") return; p = l.at(); if (!p) return; trayOff();
    if (kind === "more") { endFilm(); openInfo(p); } else if (F.x.ep && p.id === F.x.ep.id) { Player.resume(); barOn(); } else { save(); goEp(p); }
  }

  // ---- its options
  var Sleep = { at: 0, t: 0 };
  function sleepLeft() { return Sleep.at ? Math.max(1, Math.ceil((Sleep.at - Date.now()) / 60000)) + " min" : "Off"; }
  function sleepMenu() {
    menu("Stop playing after", [0, 15, 30, 45, 60, 90, 120].map(function (m) { return { t: m ? m + " minutes" : "Off", m: m, on: !m && !Sleep.at }; }), function (q) {
      menuOff(); clearTimeout(Sleep.t); Sleep.at = q.m ? Date.now() + q.m * 60000 : 0; if (!q.m) { toast("Sleep timer off"); return; } toast("Stops in " + q.m + " minutes");
      Sleep.t = setTimeout(function () { Sleep.at = 0; menuOff(); if (cur === "film") endFilm(); if (cur === "two") MV.halt(); if (cur === "live") { L.playing = null; cover(null); } home(); }, q.m * 60000);
    });
  }
  function nightMenu() {
    var n = nightNow(), a = n ? num("night_dim", 50) : num("dim", 0), b = n ? num("night_warm", 25) : num("warm", 0);
    function pick(title, l, now, key) { menu(title, l.map(function (v) { return { t: v ? v + " %" : "Off", v: v, on: v === now }; }), function (m) { LS.set("set_" + key, m.v); dim(); nightMenu(); }); }
    menu("Night mode", [{ t: "Darker picture:  " + (a ? a + " %" : "Off"), d: 1 }, { t: "Eye comfort:  " + (b ? b + " %" : "Off"), d: 2 }, { t: "At a set time:  " + (sw("night") ? hour(num("from", 1320)) + " \u2013 " + hour(num("to", 360)) : "Off"), d: 3 }], function (m) { if (m.d === 1) pick("Darker picture", DIMS, a, n ? "night_dim" : "dim"); else if (m.d === 2) pick("Eye comfort", WARM, b, n ? "night_warm" : "warm"); else { LS.set("set_night", sw("night") ? "0" : "1"); dim(); nightMenu(); M.list.sel = 2; M.list.draw(); } }, 0);
  }
  function modeMenu() { menu("Picture", PIC.map(function (t, i) { return { t: t, i: i, on: i === Player.mode() }; }), function (m) { Player.mode(m.i); menuOff(); }); }
  function infoMenu(t) {
    var i = Player.info(), v = i.v || {}, a = i.a || {}, d = Player.dur(), l = []; if (Number(v.Width)) l.push("Picture:  " + v.Width + " \u00D7 " + v.Height + (v.fourCC ? "   \u00B7   " + v.fourCC : "")); if (a.fourCC) l.push("Sound:  " + a.fourCC + (Number(a.channels) ? "   \u00B7   " + a.channels + " ch" : "") + (a.language ? "   \u00B7   " + lang(a.language) : "")); if (d) l.push("Length:  " + mins(d));
    menu(t, (l.length ? l : ["No details yet"]).map(function (x) { return { t: x }; }), function () { menuOff(); }, 0);
  }
  /** the first list: "again" comes back to the row it was left on */
  function filmMenu(again) {
    offerOff(); var x = F.x, a = [], old = x.old, ser = !!x.sid, fav = ser ? { id: x.sid, n: I.x && I.x.n || x.nm, p: x.p } : { id: x.id, n: x.t, p: x.p, ext: x.ext }, liked = isVfav(ser, fav.id), nx = nextOf(x.ep), l = x.ep && I.x && I.x.id === x.sid ? I.eps[x.ep.s] || [] : [], k = 0, mine = !old && I.x && !I.x.s && I.x.id === x.id;
    if (old) a.push({ i: "live", t: "Watch live", d: "now" });
    if (nx) a.push({ i: "next", t: "Next episode", d: "next", v: (nx.s !== x.ep.s ? "S" + nx.s + " " : "") + "E" + nx.num });
    if (ser) { k = a.length; a.push({ i: "list", t: "Episodes", d: "eps", v: l.length ? l.indexOf(l.filter(function (p) { return p.id === x.ep.id; })[0]) + 1 + " / " + l.length : "" }); } else if (mine) { a.push({ i: "text", t: "Story", d: "story" }); if (catOf()) a.push({ i: "movies", t: "More like this", d: "more" }); }
    a.push({ i: "sound", t: "Audio", d: "AUDIO", v: trackNow("AUDIO") }, { i: "subs", t: "Subtitles", d: "TEXT", v: trackNow("TEXT") }, { i: "frame", t: "Picture", d: "pic", v: PIC[Player.mode()] }, { i: "moon", t: "Sleep timer", d: "sleep", v: sleepLeft() }, { i: liked ? "star" : "star0", t: liked ? "In Favorites" : "Add to Favorites", d: "fav", v: liked ? "\u2713" : "" }, { i: "zero", t: "From the start", d: "zero" }, { i: "eye", t: "Night mode", d: "night" }, { i: "info", t: "Info", d: "info" });
    if (old) a = a.filter(function (m) { return m.d !== "fav"; });
    if (again) k = clamp(M.rk || 0, 0, a.length - 1);
    menu("", a, function (m) {
      M.rk = M.list.sel;
      if (m.d === "AUDIO" || m.d === "TEXT") trackMenu(m.d); else if (m.d === "pic") modeMenu(); else if (m.d === "sleep") sleepMenu(); else if (m.d === "night") nightMenu(); else if (m.d === "info") infoMenu("Info");
      else if (m.d === "eps") tray(1); else if (m.d === "story") story(1); else if (m.d === "more") alike(1); else { menuOff(); if (m.d === "next") playNext(); else if (m.d === "now") tune(old.c.id); else if (m.d === "zero") { F.to = null; Player.seek(0); Player.resume(); barOn(); } else if (m.d === "fav") { flipV(ser, fav); filmMenu(1); } }
    }, k, filmMenu);
  }

  // ---- subtitles: the TV's player reads them, the page writes them
  var subT = 0;
  function sub(ms, t) { t = String(t == null ? "" : t).replace(/<br\s*\/?>/gi, "\n").replace(/<[^>]*>/g, "").replace(/\{\\[^}]*\}/g, "").replace(/&nbsp;/g, " ").replace(/&amp;/g, "&").replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/^\s+|\s+$/g, ""); clearTimeout(subT); S.fsub.innerHTML = t ? '<span dir="auto">' + esc(t).replace(/\n/g, "<br>") + "</span>" : ""; if (t) subT = setTimeout(subOff, Math.max(800, Number(ms) || 4000)); }
  function subOff() { clearTimeout(subT); if (S.fsub) S.fsub.innerHTML = ""; }
  /** their size, their color and what lies behind them, as the viewer chose; "sample": two lines to look at */
  function subLook(sample) {
    var e = S.fsub, z = num("subsize", 48), b = LS.get("set_subbg"); e.style.fontSize = z + "px"; e.style.lineHeight = Math.round(z * 1.33) + "px"; on(e, "yel", LS.get("set_subcolor") === "yellow"); on(e, "blk", b === "black"); on(e, "bare", b === "none");
    if (sample) { on(e, "up", false); on(e, "side", false); sub(6000, "This is how the subtitles look\n\u0647\u0643\u0630\u0627 \u062A\u0638\u0647\u0631 \u0627\u0644\u062A\u0631\u062C\u0645\u0629"); }
  }
  /** the subtitles and the sound the viewer chose last, taken again when this title has them; no subtitles unless chosen */
  function pickTracks(vod) {
    var a = LS.get("set_aud"), s = LS.get("set_sub"); if (vod && a) Player.tracks("AUDIO").forEach(function (t) { if (t.label === a && !t.on) Player.track(t); });
    var hit = s ? Player.tracks("TEXT").filter(function (t) { return t.label === s; })[0] : null; Player.quiet(!hit); F.sub = hit ? hit.label : ""; if (hit && !hit.on) Player.track(hit);
  }

  function filmTick() {
    if (cur !== "film" || !F.x) { clearInterval(F.tk); return; }
    on(S.fsub, "side", menuOn() || !!F.tray); if (F.ok) skipTick(); if (cur !== "film" || !F.bar) return; barDraw(); if (Player.state() !== "playing") return; var idle = Date.now() - Math.max(F.at, keyAt);
    if (menuOn() || F.tray) { if (idle > 25000) { menuOff(); trayOff(); barOff(); } } else if (F.to == null && idle > (F.scrub ? 6000 : 3500)) barOff();
  }
  function keyFilm(k) {
    F.at = Date.now(); var side = k === "left" ? -1 : k === "right" ? 1 : 0;
    if (F.ask) { if (side) { F.askK = side > 0 ? 1 : 0; var q = S.fask.querySelectorAll(".pill"); on(q[0], "sel", !F.askK); on(q[1], "sel", !!F.askK); } else if (k === "ok" || k === "play" || k === "playpause") askGo(F.askK); else if (k === "back" || k === "exit" || k === "stop") { askOut(); F.ok = false; endFilm(); } return; }
    if (F.tray) { keyTray(k); return; }
    if (Why.o) { if (k === "ok" || k === "play" || k === "playpause") { Why.go(); return; } if (side || k === "up" || k === "ff" || k === "rew" || k === "pause") return; }
    if (F.card === "auto") { if (k === "ok" || k === "play" || k === "playpause") playNext(); else if (k === "back" || k === "exit" || k === "stop") { cardOff(); F.nextOff = 1; if (Player.state() === "none") endFilm(); } return; }
    if (F.scrub) {   // the line is held
      if (side) drag(side); else if (k === "ok" || k === "play" || k === "playpause") { if (F.to != null) { commit(); Player.resume(); } grab(0); } else if (k === "back") { clearTimeout(jumpT); F.to = null; grab(0); }
      else if (k === "down") { if (F.to != null) commit(); grab(0); } else if (k === "ff") pend(60000); else if (k === "rew") pend(-60000); else if (k === "hold" || k === "tools" || k === "info") { grab(0); filmMenu(); } else if (k === "stop" || k === "exit") endFilm(); return;
    }
    if (F.card === "next" && k === "back") { F.nextOff = 1; cardOff(); return; }
    if (k === "back" && F.bar && Player.state() === "playing") { barOff(); return; }
    if (F.card && k === "ok") { playNext(); return; }
    if (side) seekBy(side); else if (k === "ff") pend(60000); else if (k === "rew") pend(-60000);
    else if (k === "ok" || k === "playpause") flipPlay(); else if (k === "play") { Player.resume(); barOn(); } else if (k === "pause") { Player.pause(); barOn(); }
    else if (k === "up") grab(1); else if (k === "down" || k === "hold" || k === "tools" || k === "info" || k === "list") filmMenu(); else if (k === "back" || k === "stop" || k === "exit") endFilm();
  }

  // ------------------------------------------------------------------ Multiview (owner, 29 Dec 2026): two channels at the same time, as on Android. Samsung opened
  // this to apps with Tizen 7 (the TVs of 2023): a second player that is told to use the TV's second picture path. Each
  // screen has a playlist of its own when the TV has two, so that no provider cuts one of them off.
  // (The same day, "it works, make it smoother"): the channel that is on is not started again. It keeps its player, only its
  // place changes: small on the way in, big on the way out. The second one goes on as well when it is taken full screen
  IC.two = "M3,5h8.2v14H3zM12.8,5H21v14h-8.2z"; IC.grow = "M7,14H5v5h5v-2H7v-3zM5,10h2V7h3V5H5v5zM17,17h-3v2h5v-5h-2v3zM14,5v2h3v3h2V5h-5z"; IC.shut = "M19,6.4L17.6,5 12,10.6 6.4,5 5,6.4 10.6,12 5,17.6 6.4,19 12,13.4 17.6,19 19,17.6 13.4,12z";
  function Eye(k, e) {
    var b = el("div", "yb"), l = el("div", "lg", b); this.k = k; this.e = e; this.run = 0; this.c = this.p = this.av = null; this.st = ""; this.r = [0, 0, 960, 540]; this.wire = null; this.low = 0; e.innerHTML = "";
    e.appendChild(b); l.img = el("img", "", l); l.tx = el("span", "", l); l.img.onerror = function () { l.img.style.display = "none"; l.tx.style.display = ""; }; this.lg = l;
    this.n = el("div", "yn", b); this.n.setAttribute("dir", "auto"); this.n.setAttribute("data-raw", "1"); this.o = el("div", "yp", b); this.o.setAttribute("dir", "auto"); this.o.setAttribute("data-raw", "1"); this.x = el("div", "yc", e); el("div", "ys", e).innerHTML = icon("sound", 34);
  }
  // av, wire, low: the player of this screen, where it tells, and whether it is on the TV's second picture path
  Eye.prototype = {
    put: function (r) { var s = this.e.style; this.r = r; s.left = r[0] + "px"; s.top = r[1] + "px"; s.width = r[2] + "px"; s.height = r[3] + "px"; on(this.e, "small", r[2] < 700); if (this.st) try { this.av.setDisplayRect(r[0], r[1], r[2], r[3]); } catch (e) { } },
    note: function (a, b, c) { this.x.innerHTML = a ? '<span class="why"><b>' + esc(a) + "</b>" + (b ? "<i>" + esc(b) + "</i>" : "") + (c ? "<u>" + esc(c) + "</u>" : "") + "</span>" : ""; },
    /** while a channel comes: its logo, not a word */
    wait: function () { var c = this.c, t = short(c.name); this.x.innerHTML = '<span class="ld">' + (c.logo && !c.tile && !st.generic[c.logo] ? '<img src="' + esc(c.logo) + '" onerror="this.outerHTML=this.alt" alt="' + esc("<b>" + esc(t) + "</b>") + '">' : "<b>" + esc(t) + "</b>") + "</span>"; },
    stop: function () { this.run++; clearTimeout(this.t); if (this.st) { try { this.av.stop(); } catch (e) { } try { this.av.close(); } catch (e) { } } this.st = ""; this.ok = 0; },
    head: function (c, p) { var me = this; me.c = c; if (p) me.p = p; me.tries = me.bad = 0; on(me.e, "off", !c); me.n.innerHTML = c ? nice(c.name) : ""; me.o.textContent = c && c.ext || (me.p === st.pl ? "" : me.p.name); if (!c) return; me.lg._c = 0; logo(me.lg, c); if (me.p === st.pl && c.id > 0) guide(c, function (l) { var i = nowOf(l); if (me.c === c && i >= 0) me.o.textContent = text(l[i], "a"); }); },
    /** a channel of a playlist, or none: then the screen waits for one */
    set: function (c, p) {
      var me = this, l; me.stop(); me.head(c, p); if (!c) { me.note("\uFF0B  Add a channel", me.p.name + "  \u00B7  OK"); return; }
      l = MV.light(c, me.p); me.lite = l !== c; me.u = MV.urls(l, me.p); me.i = 0; me.start();
    },
    /** the channel that is on already comes with its player: only who listens changes */
    keep: function (o, c, p, u, i) { this.run++; clearTimeout(this.t); this.av = o.av; this.wire = o.wire; this.low = o.low; this.head(c, p); this.note(""); this.u = u; this.i = i; this.lite = false; this.st = "on"; this.ok = 1; this.q = false; this.last = this.t0 = Date.now(); o.wire.f = this.hear(this.run); },
    /** one of the two is heard: the other is told to be quiet first, and nobody is told twice */
    mute: function (q) { var o = MV.eye[1 - this.k]; if (!this.st || this.q === q) return; if (!q) o.mute(true); this.q = q; try { if (q) this.av.disableAudioStream(); else this.av.enableAudioStream(); } catch (e) { } },
    alive: function (t) { if (t === this.at) return; this.at = t; this.last = Date.now(); if (!this.ok) { this.ok = 1; this.tries = 0; this.note(""); MV.sound(); } },
    hear: function (run) { var me = this; return function (e, d) { if (run !== me.run) return; if (e === "time") me.alive(d); else if (e === "go" || e === "load") me.last = Date.now(); else if (e === "error") me.fail(d); else if (e === "end") me.fail("the stream ended"); }; },
    start: function () {
      var me = this, run, av, at = "player", other = MV.eye[1 - me.k], quiet; me.stop(); run = me.run; me.last = me.t0 = Date.now(); me.bad = 0; me.wait();
      try {
        av = me.av = MV.player(me); at = "open"; av.open(me.u[me.i]); me.st = "wait"; me.low = other.st ? 1 - other.low : me.k; me.wire = { f: me.hear(run) }; av.setListener(wires(me.wire));
        av.setDisplayRect(me.r[0], me.r[1], me.r[2], me.r[3]); try { av.setDisplayMethod("PLAYER_DISPLAY_MODE_LETTER_BOX"); } catch (e) { }
        quiet = !!other.st && (!!other.ok || MV.eye[MV.sel] !== me); me.q = !quiet; me.mute(quiet);   // the other one goes on being heard till this one plays
        if (me.low) { at = "second"; av.setStreamingProperty("IN_APP_MULTIVIEW", "VIDEO_VIEW_RESOURCE_SUB"); if (MV.subs.indexOf(av) < 0) MV.subs.push(av); } else if (MV.subs.indexOf(av) >= 0) try { av.setStreamingProperty("IN_APP_MULTIVIEW", "VIDEO_VIEW_RESOURCE_MAIN"); } catch (e) { }
        at = "prepare"; try { av.setStreamingProperty("USER_AGENT", UA); } catch (e) { } try { av.setTimeoutForBuffering(10); } catch (e) { }
        av.prepareAsync(function () { if (run !== me.run) return; try { av.play(); me.st = "on"; me.last = me.t0 = Date.now(); } catch (e) { me.fail("play " + word(e)); } }, function (e) { if (run === me.run) me.fail(word(e)); });
      } catch (e) { if (at === "second") MV.cannot(word(e)); else me.t = setTimeout(function () { if (run === me.run) me.fail(at + " " + word(e)); }, 0); }
    },
    /** two more tries only: a provider that allows one screen would cut the other one off again and again */
    fail: function (why) {
      var me = this, run, both = MV.eye[1 - me.k], one, base = Player.base(); me.stop(); run = me.run; if (!me.c) return;
      if (!me.lite && both.st && MV.light(me.c, me.p) !== me.c) { me.set(me.c, me.p); return; }   // it came in as it was: beside another one only its light copy
      if ((me.av === base || both.av === base) && both.st && me.tries && LS.get("mv_join") !== "1") { MV.cannot(why); return; }   // this TV has not yet shown that its own player and one of the store get on
      if (me.tries++ < 2) { me.i = (me.i + 1) % me.u.length; me.wait(); me.t = setTimeout(function () { if (run === me.run) me.start(); }, 1500); return; }
      me.bad = 1; me.note("This channel is not available right now", "OK = try again", why); MV.sound(); if (me.av !== base && both.av !== base && LS.get("mv_two") !== "1") LS.del("mv_apart"); if (me.c.url) return; one = both.c && both.p === me.p;
      Why.account({}, function (i) {
        if (run !== me.run || !i) return; var m = Number(i.max_connections) || 0, a = Number(i.active_cons) || 0;
        if (one && m === 1) me.note("This login allows one screen at a time", st.lists.length > 1 ? "Hold OK  \u2014  Change playlist" : "A second playlist is needed for the other screen", why); else if (m && a >= m) me.note("This login is in use on another device  (" + a + " of " + m + ")", "OK = try again", why);
      }, me.p);
    }
  };
  function word(e) { return String(e && (e.name || e.message) || e || "error").replace("PLAYER_ERROR_", "").replace(/_/g, " ").toLowerCase(); }
  var FULL = [0, 0, 1920, 1080];
  var MV = {
    av: [], subs: [], eye: [], sel: 0, big: -1, lists: {}, asked: {}, t: 0, lt: 0,
    can: function () { if (Who.kid()) return false; try { return !!W.webapis.avplaystore.getPlayer && parseFloat(tv.v) >= 7; } catch (e) { return false; } },
    /** the player of a screen: the one it has, or one of the store (made once, it gives out four at the most) that the other screen has not */
    player: function (y) { var o = this.eye[1 - y.k].av, i, q; if (y.av && y.av !== o) return y.av; for (i = 0; i < 3; i++) { if (!this.av[i]) { q = W.webapis.avplaystore.getPlayer(); this.av[i] = q.open ? q : q.avplay; } if (this.av[i] !== o) break; } return this.av[i]; },
    urls: function (c, p) { return liveUrls(c, p).filter(function (u, i, a) { return /^https?:/.test(u) && a.indexOf(u) === i; }).slice(0, 3); },
    same: function (c, p) { if (p === st.pl) return qualities(c); var g = this.home(c, p), b = baseName(c.name); return g ? g.ch.filter(function (x) { return baseName(x.name) === b; }) : [c]; },
    heavy: function (x) { return tier(x.name) > 3 || /hevc|h\.?265/i.test(x.name); },
    /** two pictures at once are for the TV's chip only when they are light: a 4K channel plays in its HD copy */
    light: function (c, p) { var h = this.heavy; if (c.url || !h(c)) return c; var a = this.same(c, p).filter(function (x) { return !h(x) && x.id > 0; }).sort(function (x, y) { return tier(y.name) - tier(x.name); }); return a[0] || c; },
    home: function (c, p) { if (p === st.pl) return homeOf(c); var l = this.lists[p.name] || [], i; for (i = 0; i < l.length; i++) if (l[i].ch.indexOf(c) >= 0) return l[i]; return null; },
    /** the playlist for the second screen: not the first one's when there are two */
    other: function (p) { return p !== st.pl ? st.pl : st.lists.filter(function (q) { return q.name !== p.name; })[0] || st.pl; },
    /** a channel of another playlist that came out of Multiview goes in again as what it is: [channel, playlist, group] */
    real: function (c) { var p = c.ext && st.lists.filter(function (q) { return q.name === c.ext; })[0], l = p && this.lists[p.name] || [], i, j; for (i = 0; i < l.length; i++) for (j = 0; j < l[i].ch.length; j++) if (l[i].ch[j].id === -9000000 - c.id) return [l[i].ch[j], p, l[i]]; return [c, st.pl, null]; },
    open: function (c) {
      var me = this, u = L.tries, i = L.ti, x = me.real(c), a, b, join = sw("mvglide") && Player.state() === "playing" && L.ok && !!Player.raw() && !radio(c) && (LS.get("mv_apart") !== "1" || Player.raw() !== Player.base()); menuOff(); osdOff(); egpOff(); subOff(); Why.clear(); clearInterval(B.t); if (!join) Player.stop();
      me.from = c; me.sel = 0; me.big = -1; me.busy = 0; clearTimeout(me.gt); if (!me.eye.length) me.eye = [new Eye(0, S.e0), new Eye(1, S.e1)]; a = me.eye[0]; b = me.eye[1]; a.c = null; a.g = x[2]; b.g = null; b.set(null, me.other(x[1])); b.put([1920, 270, 960, 540]);
      if (join) a.keep(Player.give(), x[0], x[1], u, i); else a.av = null; Player.rect(0, 0, 1920, 1080); show("two"); corner(); Player.awake(true); LS.set("mv_used", "1");
      clearInterval(me.t); me.t = setInterval(function () { me.watch(); }, 1000); me.go(1); if (join) { a.r = FULL; me.glide(me.places()); } else { me.lay(); a.set(x[0], x[1]); } me.pick();
    },
    places: function () { return this.big < 0 ? [[0, 270, 960, 540], [960, 270, 960, 540]] : this.big ? [[0, 378, 576, 324], [576, 162, 1344, 756]] : [[0, 162, 1344, 756], [1344, 378, 576, 324]]; },
    lay: function () { var r = this.places(); clearTimeout(this.gt); this.eye[0].put(r[0]); this.eye[1].put(r[1]); },
    /** the pictures grow and shrink on the way, a quarter of a second; a TV whose player needs long for a step lets them jump */
    glide: function (to, end) {
      var me = this, from = me.eye.map(function (y) { return y.r; }), t0 = Date.now(), n = 0, box = S["s-two"]; clearTimeout(me.gt); on(box, "mv", true);
      (function step() {
        var f = me.slow || !sw("mvglide") ? 1 : clamp((Date.now() - t0) / 260, 0, 1), q = 1 - Math.pow(1 - f, 3), a = Date.now();
        me.eye.forEach(function (y, i) { y.put(from[i].map(function (v, k) { return f === 1 ? to[i][k] : 2 * Math.round((v + (to[i][k] - v) * q) / 2); })); }); if (n++ && Date.now() - a > 45) me.slow = 1;
        if (f < 1) me.gt = setTimeout(step, 16); else { on(box, "mv", false); if (end) end(); }
      })();
    },
    /** the frame, the names and the keys show for six seconds after a key: then only the two pictures */
    lit: function () { var me = this; on(S["s-two"], "lit", true); clearTimeout(me.lt); me.lt = setTimeout(function () { on(S["s-two"], "lit", false); }, 6000); },
    go: function (k) { var me = this; me.sel = k; me.eye.forEach(function (y, i) { on(y.e, "sel", i === k); }); me.sound(); me.lit(); },
    /** the chosen screen is the one that is heard; an empty one leaves the sound to the other */
    sound: function () {
      var me = this, k = me.sel, y = me.eye[k]; if (!y.ok && (me.eye[1 - k].ok || !y.c || y.bad)) k = 1 - k; y = me.eye[k];   // while it still comes the sound stays with the other
      me.eye[1 - k].mute(true); y.mute(false); me.eye.forEach(function (z, i) { on(z.e, "snd", i === k && !!z.c); }); if (y.c && Now.n !== flat(y.c.name)) Now.say("live", y.c.name);
    },
    /** one picture path only: the second picture stopped the first, or the TV refused it. First the 4K channel gives way to its
     *  light copy, then both go to players of the store: that pair is known to work */
    cannot: function (w) {
      var a = this.eye[0], b = this.eye[1], s = "";
      if (a.c && !a.lite && this.light(a.c, a.p) !== a.c) { a.set(a.c, a.p); if (b.c) b.set(b.c, b.p); return; }
      if (a.c && a.av === Player.base()) { LS.set("mv_apart", "1"); a.stop(); b.stop(); a.av = null; a.set(a.c, a.p); if (b.c) b.set(b.c, b.p); return; }
      b.stop(); b.bad = 2; b.note("This TV shows one channel at a time", "Back = full screen", w); this.go(0); if (!a.c) return; try { s = a.av.getState(); } catch (e) { }
      if (s === "PAUSED") try { a.av.play(); return; } catch (e) { } if (s !== "PLAYING") { a.tries = 0; a.start(); }
    },
    watch: function () {
      var me = this, now = Date.now(), a = me.eye[0], b = me.eye[1]; if (cur !== "two" || D.hidden || me.busy) return;
      if (a.ok && b.ok && now - a.t0 > 6000 && now - b.t0 > 6000 && now - a.last < 2500 && now - b.last < 2500) LS.set(a.av === Player.base() ? "mv_join" : "mv_two", "1");
      me.eye.forEach(function (y, i) {
        var o = me.eye[1 - i], s = ""; if (!y.c || !y.st) return; try { s = y.av.getState(); } catch (e) { }
        if (y.st === "on" && s === "PAUSED") { if (o.st === "on" && now - o.t0 < 12000) { me.cannot("paused"); return; } try { y.av.play(); } catch (e) { } }
        if (y.st && now - y.last > 15000) y.fail("no picture");
      });
    },
    halt: function () { clearInterval(this.t); clearTimeout(this.lt); clearTimeout(this.gt); this.busy = 0; this.eye.forEach(function (y) { y.stop(); }); Player.awake(false); Now.stop(); },
    wake: function () { var me = this; Player.awake(true); clearInterval(me.t); me.t = setInterval(function () { me.watch(); }, 1000); me.eye.forEach(function (y) { if (y.c && y.bad < 2) { y.tries = 0; y.start(); } }); me.lit(); },
    /** full screen: the chosen screen, or with Back the first one (the other when that is empty). What plays goes on and only
     *  grows; a channel that was on in its light copy, or that does not play, is started */
    leave: function (y) {
      var me = this, z = y || me.eye[0], o, c, to = []; if (me.busy) return; menuOff(); if (!z.c) z = me.eye[1 - z.k]; if (!z.c) { me.begin(me.from); return; }
      c = z.p === st.pl || z.c.url ? z.c : { id: -9000000 - z.c.id, num: z.c.num, name: z.c.name, logo: z.c.logo, g: "", url: z.u[z.i], ext: z.p.name };
      if (z.lite || !z.ok || z.st !== "on" || !sw("mvglide")) { if (z.lite && c.ext) c.url = me.urls(z.c, z.p)[0]; me.begin(c); return; }
      o = me.eye[1 - z.k]; me.busy = 1; o.stop(); o.x.innerHTML = ""; clearInterval(me.t); clearTimeout(me.lt); on(S["s-two"], "lit", false); z.mute(false); to[z.k] = FULL; to[1 - z.k] = o.r;
      me.glide(to, function () {
        var ok = 0; try { z.av.setDisplayRect(0, 0, 1920, 1080); ok = z.st && z.av.getState() === "PLAYING"; } catch (e) { } me.busy = 0; if (cur !== "two") return;
        if (!ok) { me.begin(c); return; } z.run++; z.st = ""; z.ok = 0; Player.take(z); takeOver(c, z.u, z.i, z.g);
      });
    },
    begin: function (c) { this.halt(); if (c.id > 0 && byAny(c.id)) { tune(c.id); return; } liveScreen(); playLive(c); full(true); },
    /** the next channel of the group this one was chosen from */
    hop: function (d) { var y = this.eye[this.sel], g = y.c && (y.g && y.g.ch.indexOf(y.c) >= 0 ? y.g : this.home(y.c, y.p)), n; if (!g || g.ch.length < 2) return; n = g.ch.length; y.g = g; y.set(g.ch[(g.ch.indexOf(y.c) + d + n) % n]); this.sound(); this.lit(); },
    /** the other playlist's channels are asked for before they are needed, on a TV that uses Multiview */
    ready: function () { var p = this.other(st.pl); if (this.can() && LS.get("mv_used") && p !== st.pl) this.load(p, function () { }, function () { }); },
    /** another playlist's groups and channels, as its relay gives them */
    load: function (p, ok, bad) {
      var me = this, left = 2, R = {}, q = p.server + "/player_api.php?username=" + encodeURIComponent(p.user) + "&password=" + encodeURIComponent(p.pass) + "&action=", dir = RAW + "xtream/" + encodeURIComponent(p.name) + "/", w = me.asked[p.name];
      if (p === st.pl) { ok(st.groups); return; } if (me.lists[p.name]) { ok(me.lists[p.name]); return; } if (w) { w.push([ok, bad]); return; } w = me.asked[p.name] = [[ok, bad]];
      function end(l) { delete me.asked[p.name]; if (l) me.lists[p.name] = l; w.forEach(function (f) { if (l) f[0](l); else f[1](); }); }
      function got() {
        if (--left) return; var map = {}, out = [], n = 0; if (!R.c || !R.s) { end(null); return; }
        pieces([[R.c, function (v) { var k = String(v.category_id); if (!map[k]) out.push(map[k] = { id: k, name: String(v.category_name || ""), ch: [] }); }],
          [R.s, function (x) { var k = Number(x.stream_id), g = map[x.category_id]; n++; if (k && g) g.ch.push({ id: k, num: Number(x.num) || n, name: noAR(tidy(x.name)), logo: x.stream_icon || "", g: g.id, url: "" }); }]],
        function (e) { out = out.filter(function (g) { return g.ch.length; }); end(e || !out.length ? null : out); });
      }
      function ask(a, f, k) { function raw() { getBig(dir + f, function (v) { R[k] = v; got(); }, got, 40000); } getBig(q + a, function (v) { if (v && v.length) { R[k] = v; got(); } else raw(); }, raw, 40000); }
      ask("get_live_categories", "live_categories.json", "c"); ask("get_live_streams", "live_streams.json", "s");
    },
    /** which channel for the chosen screen: the last ones and the groups, then the group's channels */
    pick: function () {
      var me = this, y = me.eye[me.sel], p = y.p; if (p !== st.pl && !me.lists[p.name]) y.c || y.note("Loading the channels\u2026", p.name);
      me.load(p, function (gs) {
        if (cur !== "two" || me.busy || me.eye[me.sel] !== y || y.p !== p) return; if (!y.c) y.note("\uFF0B  Add a channel", p.name + "  \u00B7  OK");
        var mine = p === st.pl, lock = function (g) { return mine ? Pin.locked(g) : Pin.on() && Pin.adult(g.name); }, cell = function (c) { return { t: c.name, h: c.num + "&nbsp;&nbsp; " + nice(c.name), c: c }; }, last = mine ? hist().map(byAny).filter(function (c) { return c && c.id > 0 && !lock(homeOf(c)); }).slice(0, 5) : [], fv = mine ? favs().map(byAny).filter(function (c) { return c && c.id > 0; }) : [], at = -1;
        gs = gs.filter(function (g) { return !lock(g); }); if (fv.length) gs = [{ id: "fav", name: tr("\u2B50 Favorites"), ch: fv }].concat(gs);
        if (y.g) gs.forEach(function (g, i) { if (g.id === y.g.id) at = i + last.length; });
        menu(p.name + "  \u00B7  choose a channel", last.map(cell).concat(gs.map(function (g) { return { t: g.name, h: nice(g.name), v: "\u203A", g: g }; })), function (m) {
          if (m.c) { menuOff(); y.g = null; y.set(m.c, p); me.sound(); me.lit(); return; }
          menu(m.g.name, m.g.ch.map(cell), function (z) { menuOff(); y.g = m.g; y.set(z.c, p); me.sound(); me.lit(); }, y.c ? Math.max(0, m.g.ch.indexOf(y.c)) : 0);
        }, Math.max(0, at), function () { me.pick(); });
      }, function () { if (cur === "two" && y.p === p && !y.c) y.note("Could not load the channels", p.name + "  \u00B7  OK = try again"); });
    },
    /** the options of the chosen screen, in Android's words */
    menu: function () {
      var me = this, y = me.eye[me.sel], big = me.big === me.sel, a = [{ i: "list", t: "Change channel", d: "ch" }, { i: "frame", t: "Full screen", d: "full" }, { i: "grow", t: big ? "All the same size" : "Make this screen big", d: "big" }];
      if (st.lists.length > 1) a.push({ i: "guide", t: "Change playlist", v: y.p.name, d: "pl" }); a.push({ i: "shut", t: "Remove channel", d: "off" }, { i: "zero", t: "Close Multiview", d: "out" });
      menu(y.c.name, a, function (m) {
        if (m.d === "ch") me.pick(); else if (m.d === "full") me.leave(y); else if (m.d === "out") me.leave(); else if (m.d === "big") { menuOff(); me.grow(); } else if (m.d === "off") { menuOff(); y.set(null); me.sound(); me.lit(); }
        else menu("Playlist of this screen", st.lists.map(function (p) { return { t: p.name, on: p === y.p, p: p }; }), function (z) { if (z.p === y.p) { menuOff(); return; } y.g = null; y.set(null, z.p); me.sound(); menuOff(); me.pick(); });
      }, 0, function () { me.menu(); });
    },
    grow: function () { this.big = this.big === this.sel ? -1 : this.sel; this.glide(this.places()); this.lit(); }
  };
  function keyTwo(k) {
    var y = MV.eye[MV.sel]; if (MV.busy) return; if (k === "back" || k === "exit" || k === "stop") { MV.leave(); return; } MV.lit();
    if (k === "left" || k === "right") MV.go(k === "left" ? 0 : 1); else if (k === "up" || k === "down") MV.hop((k === "up") === sw("zap_invert") ? -1 : 1); else if (k === "chup" || k === "chdown") MV.hop(k === "chup" ? 1 : -1);
    else if (k === "ok" || k === "play" || k === "playpause") { if (!y.c) MV.pick(); else if (y.bad) { if (y.bad < 2) { y.tries = 0; y.start(); } } else MV.grow(); } else if (k === "hold" || k === "tools" || k === "info" || k === "list" || k === "red") { if (y.c) MV.menu(); else MV.pick(); }
  }
  /** a channel that plays already (it comes out of Multiview) is the live page's from now on: nothing is started again */
  function takeOver(c, u, i, g) {
    Why.clear(); L.playing = c; clearTimeout(L.rw); L.rw = 0; L.t0 = 0; L.tries = u; L.ti = i; L.again = 0; L.ok = true; L.note = ""; L.heard = 0; clearTimeout(L.ht); L.ht = setTimeout(function () { L.heard = 1; }, 8000); Player.on(liveEvent);
    if (c.id > 0) { g = g && homeOf(c, g.id) || homeOf(c); if (g) { L.pg = g; LS.set("pgroup_" + pn(), g.id); } LS.set("last_" + pn(), String(c.id)); LS.set("last_" + pn() + "_n", c.name); if (!(Pin.on() && g && (Pin.adult(g.name) || Pin.list().indexOf(String(g.id)) >= 0))) seen(c); }
    show("live"); cover(c); full(true); pickTracks(false); Now.say("live", c.name);
  }

  // ------------------------------------------------------------------ to a channel from any screen (a reminder, the guide, the search): full screen
  function tune(id, pl) {
    if (cur === "two") MV.halt();
    if (pl && pl !== pn()) { var p = st.lists.filter(function (x) { return x.name === pl; })[0]; if (!p) return; Player.stop(); LS.set("pl", pl); st.pl = p; st.groups = null; V.cats = {}; V.items = {}; }
    if (!st.groups) toast("Loading channels\u2026", 20000);
    load(function () {
      S.toast.style.visibility = "hidden"; var c = byAny(id), g = c && homeOf(c); if (!c) { toast("This channel is not in this playlist"); return; } if (cur === "film") { if (F.x && F.x.old) F.x.old = { c: F.x.old.c }; endFilm(); } menuOff();
      if (cur !== "live") liveScreen(); if (g) { group(g, c.id); L.pg = g; } if (!L.playing || L.playing.id !== c.id || Player.state() === "none") playLive(c); full(true);
    }, function (e) { toast("Could not load the channels: " + e); });
  }
  function liveScreen() { L.playing = null; cover(null); Player.on(liveEvent); Player.rect(852, 124, 1032, 580); if (!L.list) L.list = new List(S.lbox, 110, 8, mkRow, rowPaint, 1); L.full = false; on(S["s-live"], "full", false); on(S["s-live"], "list", false); show("live"); S.rname.textContent = ""; S.rprog.innerHTML = ""; pmsg(""); }

  // ------------------------------------------------------------------ reminders (as on Android): a minute before the start ten seconds are
  // counted, then the TV changes to the channel
  var Rem = {
    on: 0, t: 0,
    all: function () { return LS.obj("reminders", []); }, save: function (l) { LS.set("reminders", JSON.stringify(l)); },
    has: function (c, s) { return this.all().some(function (r) { return r.c === c && r.s === s && r.pl === pn(); }); },
    drop: function (q) { this.save(this.all().filter(function (r) { return !(r.c === q.c && r.s === q.s && r.pl === q.pl); })); },
    flip: function (c, s, t, n) { var r = { c: c, s: s, t: t, n: n, pl: pn() }; if (this.has(c, s)) { this.drop(r); toast("Reminder removed"); return false; } var l = this.all(); l.push(r); this.save(l); toast("\u23F0  Reminder set  \u2014  the TV changes to it a minute before", 4500); return true; },
    look: function () {
      if (this.on || !st.lists.length || cur === "setup" || WL.on) return; var now = Date.now() / 1000, me = this, a = this.all(), due = null; if (!a.length) return;
      a.forEach(function (r) { if (r.s < now - 120) me.drop(r); else if (!due && r.s - now <= 60) due = r; }); if (due) this.show(due, now);
    },
    show: function (r, now) {
      var me = this, left = r.s > now ? 10 : 3; me.on = r; me.k = 0; S.rem.innerHTML = '<div class="bx"><p>\u23F0  Reminder</p><b dir="auto" data-raw="1">' + esc(r.t) + '</b><i data-raw="1">' + nice(r.n) + '</i><span class="ct"></span><div><span class="pill sel">Watch now</span><span class="pill">Cancel</span></div></div>'; S.rem.style.visibility = "visible";
      (function tick() { if (me.on !== r) return; if (left <= 0) { me.go(true); return; } S.rem.querySelector(".ct").textContent = "Switching in " + left-- + " s"; me.t = setTimeout(tick, 1000); })();
    },
    go: function (yes) { var r = this.on; clearTimeout(this.t); this.on = 0; S.rem.style.visibility = "hidden"; if (!r) return; this.drop(r); if (yes) tune(r.c, r.pl); },
    key: function (k) { if (k === "left" || k === "right") { this.k = k === "right" ? 1 : 0; var p = S.rem.querySelectorAll(".pill"); on(p[0], "sel", !this.k); on(p[1], "sel", !!this.k); } else if (k === "ok") this.go(!this.k); else if (k === "back" || k === "exit") this.go(false); }
  };
  setInterval(function () { Rem.look(); }, 3000);
  /** a coming programme: remind me, or take the reminder off */
  function planMenu(c, s, t, after) { menu(t + "   \u00B7   " + c.name, [{ t: Rem.has(c.id, s) ? "\u2715  Remove the reminder" : "\u23F0  Remind me", d: 1 }, { t: "Watch the channel now", d: 2 }], function (m) { menuOff(); if (m.d === 1) { Rem.flip(c.id, s, t, c.name); if (after) after(); } else tune(c.id); }, 0); }

  // ------------------------------------------------------------------ a programme from its start (owner, 30 Dec 2026, as on Android): only on
  // a channel the provider keeps a copy of, and only as far back as it keeps it (its own list says so). The start is
  // written in the provider's own clock
  IC.back2 = "M12,5V1L7,6l5,5V7c3.31,0 6,2.69 6,6s-2.69,6 -6,6 -6,-2.69 -6,-6H4c0,4.42 3.58,8 8,8s8,-3.58 8,-8 -3.58,-8 -8,-8z";
  var Old = {
    z: null,
    days: function (c) { return c && c.id > 0 && !c.url && st.kept && st.kept.pl === pn() ? Number(st.kept.d[c.id]) || 0 : 0; },
    said: function (c) { var d = this.days(c); return d + (d === 1 ? " day back" : " days back"); },
    can: function (c, p) { var d = this.days(c), t = Date.now() / 1000; return !!(d && p && !p.none && p.s < t - 30 && p.s > t - d * 86400); },
    /** the programme that is on now, when it can be seen from its start */
    now: function (c) { var l = this.days(c) ? gdList(c) : null, i = l ? nowOf(l) : -1; return i >= 0 && this.can(c, l[i]) ? l[i] : null; },
    /** how many seconds the provider's clock is ahead of the world's */
    zone: function (o, cb) {
      var me = this, k = pn(), p = st.pl; if (me.z && me.z.k === k) { cb(me.z.v); return; }
      get(o + "/player_api.php?username=" + encodeURIComponent(p.user) + "&password=" + encodeURIComponent(p.pass), function (v) {
        var i = v && v.server_info || {}, m = /(\d+)-(\d+)-(\d+)[ T](\d+):(\d+):(\d+)/.exec(i.time_now || ""), n = Number(i.timestamp_now), z = m && n ? Math.round((Date.UTC(+m[1], m[2] - 1, +m[3], +m[4], +m[5], +m[6]) / 1000 - n) / 900) * 900 : 0;
        me.z = { k: k, v: z }; cb(z);
      }, function () { cb(0); }, 12000);
    },
    /** what the channel showed in the days the provider keeps: from the provider's own guide of it (ours begins a few hours ago);
     *  where it has none, one line for each hour. Oldest first */
    past: function (c, cb) {
      var me = this, k = pn() + "/" + c.id, d = me.days(c), pl = st.pl; if (!d) { cb([]); return; } if (me.pk === k && Date.now() - me.pt < 600000) { cb(me.pl); return; }
      function end(l) {
        var t = Date.now() / 1000, ours = (gdList(c) || []).filter(function (p) { return p.e <= t && me.can(c, p); }), first = ours.length ? ours[0].s : t, h; l = l.filter(function (p) { return p.e <= first + 60 && me.can(c, p); });
        if (!l.length) for (h = Math.ceil((t - d * 86400) / 3600) * 3600 + 3600; h + 3600 <= first + 60; h += 3600) l.push({ s: h, e: h + 3600, at: tr(hma(h) + " \u2013 " + hma(h + 3600)), bt: "" });
        l = l.concat(ours); me.pk = k; me.pt = Date.now(); me.pl = l; cb(l);
      }
      Fresh.origin(function (o) { if (!o || pl !== st.pl) { if (pl === st.pl) end([]); return; } get(o + "/player_api.php?username=" + encodeURIComponent(pl.user) + "&password=" + encodeURIComponent(pl.pass) + "&action=get_simple_data_table&stream_id=" + c.id, function (v) { var l = []; try { l = parse(v, c, d * 86400); } catch (e) { } end(l); }, function () { end([]); }, 15000); });
    },
    play: function (c, p, back) {
      var me = this, pl = st.pl, from = cur; toast("Loading\u2026", 15000);
      Fresh.origin(function (o) {
        if (!o) { toast("The provider keeps no copy of this programme"); return; }
        me.zone(o, function (z) {
          if (pl !== st.pl || cur !== from) return; S.toast.style.visibility = "hidden"; egpOff(); osdOff(); menuOff();
          var t = text(p, "a"), d = { c: c, back: back, o: o, z: z, a: p.s, e: p.e + 600 };
          Player.stop(); if (from === "live") L.playing = null;
          film({ k: "a" + c.id, id: c.id, t: c.name + " \u00B7 " + t, n: c.name + " \u00B7 " + t, nm: t, se: short(c.name), p: "", kind: "live", old: d, u: me.links(d, p.s) }, 0, true);
        });
      });
    },
    /** the addresses of the copy from the second s on: to the programme's end and ten minutes more, or as far as it goes now */
    links: function (d, s) {
      var pl = st.pl, t = Date.now() / 1000, m = Math.ceil(((d.e - 600 <= t ? d.e : t + 300) - s) / 60), w, b; d.s = Math.floor(s / 60) * 60; d.t = t; w = new Date((d.s + d.z) * 1000).toISOString();
      b = d.o + "/timeshift/" + encodeURIComponent(pl.user) + "/" + encodeURIComponent(pl.pass) + "/" + clamp(m, 5, 600) + "/" + w.slice(0, 10) + ":" + w.slice(11, 13) + "-" + w.slice(14, 16) + "/" + d.c.id; return [b + ".m3u8", b + ".ts"];
    },
    /** The copy of a programme that is still on goes only as far as the minute it was asked for. Where it ends it is asked for again
     *  and goes on from there: the viewer misses nothing until the programme is over, or until he is less than two minutes behind
     *  the channel itself. True = it goes on */
    more: function (x) {
      var d = x.old, now = Date.now() / 1000, pos = Math.max(Player.pos(), Player.dur(), F.last), list = /m3u8$/.test(F.u[F.ti] || ""), r = d.s + pos / 1000; if (!F.ok || !d.o || d.t >= d.e) return false;
      if (r > d.t + 330) pos = Math.max(Player.pos(), F.last); if (r < d.t - 900 || r > d.t + 330) r = d.t - 90;   // the copy has a hole (or the TV does not know its length): the minute it was asked for counts
      if (r >= d.e - 60 || now - r < 120 || d.r && r < d.r + 30) return false; d.r = r;
      if (list) x.u = this.links(d, d.s); else { x.u = this.links(d, Math.floor((r + 20) / 60) * 60).reverse(); pos = 0; }   // a list goes on at the same second, and can be wound back to the start; a file goes on as a new one
      film(x, Math.max(0, pos - 1000), true); return true;
    }
  };

  // ------------------------------------------------------------------ the TV Guide (as on Android): channels down, four hours across. Up and
  // down stay in the same hour, right past the end goes two hours on, the fast keys a day; OK watches, or reminds
  var GD = { g: null, r: 0, top: 0, from: 0, aim: 0, z: "row", rows: [], back: "home" }, SPAN = 14400, GPX = 1424 / 14400, GROWS = 8;
  function openGuide() {
    var b = cur; toast("Loading\u2026", 15000);
    load(function () {
      S.toast.style.visibility = "hidden"; GD.back = b === "live" ? "live" : "home"; Player.stop(); Now.stop(); subOff(); osdOff(); show("gd"); GD.aim = Math.floor(Date.now() / 1000); GD.from = Math.floor(GD.aim / 1800) * 1800; GD.z = "row";
      var c = byAny(Number(LS.get("last_" + pn()))), g = c && c.id > 0 ? homeOf(c, LS.get("pgroup_" + pn())) || homeOf(c) : null; if (!g || !g.ch.length || g.id === "sports") g = Who.groups().filter(function (x) { return x.ch.length; })[0] || groupsNow()[1];
      if (!GD.rows.length) for (var i = 0; i < GROWS; i++) { var e = el("div", "gr", S.gdrows); e.style.top = i * 104 + "px"; e.hd = el("div", "gh", e); mkRow(e.hd); e.cs = el("div", "gc", e); GD.rows.push(e); }
      gdGroup(g, c ? c.id : 0);
    }, function (e) { toast("Could not load the channels: " + e); });
  }
  function gdGroup(g, want) { var k = 0; GD.g = g; g.ch.forEach(function (c, i) { if (c.id === want) k = i; }); GD.r = k; GD.top = clamp(k - 2, 0, Math.max(0, g.ch.length - GROWS)); S.gdname.innerHTML = "\u25BE&nbsp;&nbsp;" + nice(g.name); gdDraw(); }
  function gdPick() { var a = groupsNow().filter(function (x) { return x.ch && x.ch.length && x.id !== "sports"; }); menu("Group", a.map(function (g) { return { t: g.name, h: nice(g.id === "fav" || g.id === "all" ? tr(g.name) : g.name), g: g, on: GD.g && g.id === GD.g.id }; }), function (m) { openLocked(m.g, function () { menuOff(); GD.z = "row"; gdGroup(m.g, 0); }); }); }
  function gdList(c) { var o = G.got[pn() + "/" + c.id]; return o && o.list ? o.list : null; }
  /** the programmes of a row inside the hours on the screen, or one cell to stand on */
  function gdCells(c) { var l = gdList(c), a = (l || []).filter(function (p) { return p.e > GD.from && p.s < GD.from + SPAN; }); return a.length ? a : [{ s: GD.from, e: GD.from + SPAN, none: 1, at: l ? tr("No guide") : "\u2026", bt: "" }]; }
  function gdAt(c) { var a = gdCells(c), i; for (i = 0; i < a.length; i++) if (GD.aim < a[i].e) return a[i]; return a[a.length - 1]; }
  function gdDraw() {
    var h = "", i, t = GD.from, now = Date.now() / 1000, d = new Date(t * 1000), x; h = '<span class="d">' + (d.toDateString() === new Date().toDateString() ? "Today  \u00B7  " : "") + ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"][d.getDay()] + " " + d.getDate() + " " + d.toDateString().slice(4, 7) + "</span>"; for (i = 0; i < 8; i++) h += '<span style="left:' + i * 178 + 'px">' + hma(t + i * 1800) + "</span>"; S.gdruler.innerHTML = h;
    on(S.gdname, "sel", GD.z === "head"); x = (now - GD.from) * GPX; S.gdnow.style.left = 460 + x + "px"; S.gdnow.style.display = x >= 0 && x <= 1424 ? "" : "none";
    for (i = 0; i < GROWS; i++) gdRow(i); var c = GD.g.ch[GD.r]; if (c) gdTell(c, gdAt(c));
    for (i = -3; i < GROWS + 5; i++) (function (c) { if (c && !gdList(c)) guide(c, function () { if (cur !== "gd") return; var k = GD.g.ch.indexOf(c) - GD.top; if (k >= 0 && k < GROWS) gdRow(k); if (GD.g.ch[GD.r] === c) gdTell(c, gdAt(c)); }); })(GD.g.ch[GD.top + i]);
  }
  function gdRow(i) {
    var e = GD.rows[i], k = GD.top + i, c = GD.g.ch[k], h = "", now = Date.now() / 1000, me; if (!c) { e.style.visibility = "hidden"; return; } e.style.visibility = "inherit"; on(e, "lit", GD.z === "row" && k === GD.r);
    logo(e.hd.lg, c); e.hd.nm.innerHTML = nice(c.name); e.hd.pg.textContent = c.num; me = GD.z === "row" && k === GD.r ? gdAt(c) : null;
    gdCells(c).forEach(function (p) { var a = Math.max(p.s, GD.from), b = Math.min(p.e, GD.from + SPAN), t = p.none ? p.at : text(p, "a"); h += '<div class="gp' + (!p.none && p.s <= now && p.e > now ? " now" : "") + (me && p.s === me.s ? " sel" : "") + '" style="left:' + Math.round((a - GD.from) * GPX) + "px;width:" + Math.max(10, Math.round((b - a) * GPX) - 5) + 'px" dir="' + way(t) + '"><span>' + (Rem.has(c.id, p.s) ? "\u23F0 " : "") + esc(t) + "</span></div>"; }); e.cs.innerHTML = h;
  }
  function gdTell(c, p) { S.gdinfo.innerHTML = p.none ? nice(c.name) : nice(c.name) + "&nbsp;&nbsp;\u00B7&nbsp;&nbsp;<bdi>" + tr(hma(p.s) + " \u2013 " + hma(p.e)) + '</bdi>&nbsp;&nbsp;&nbsp;<b dir="auto">' + esc(text(p, "a")) + '</b><div dir="' + way(text(p, "b")) + '">' + esc(text(p, "b")) + "</div>"; }
  function gdShift(by) { var min = Math.floor((Date.now() / 1000 - 7200) / 1800) * 1800, max = Math.floor(Date.now() / 1000 / 1800) * 1800 + 32 * 3600; GD.from = clamp(GD.from + by, min, max); GD.aim = clamp(GD.aim, GD.from, GD.from + SPAN - 1); gdDraw(); }
  function keyGuide(k) {
    var a = GD.g ? GD.g.ch : [], c = a[GD.r], p, l, i;
    if (k === "back" || k === "exit") { if (GD.back === "live" && k === "back") openLive(); else home(); return; }
    if (k === "hold" || k === "tools" || k === "red") { gdPick(); return; } if (k === "ff") { GD.aim += 86400; gdShift(86400); return; } if (k === "rew") { GD.aim -= 86400; gdShift(-86400); return; }
    if (GD.z === "head") { if (k === "ok") gdPick(); else if (k === "down") { GD.z = "row"; gdDraw(); } return; }
    if (k === "up" || k === "down" || k === "chup" || k === "chdown") {
      if (k === "up" && !GD.r) { GD.z = "head"; gdDraw(); return; } GD.r = clamp(GD.r + { up: -1, down: 1, chup: -GROWS, chdown: GROWS }[k], 0, a.length - 1); if (GD.r < GD.top + 1) GD.top = Math.max(0, GD.r - 1); if (GD.r > GD.top + GROWS - 2) GD.top = clamp(GD.r - GROWS + 2, 0, Math.max(0, a.length - GROWS)); gdDraw(); return;
    }
    if (!c) return; p = gdAt(c); l = gdCells(c); i = l.indexOf(p);
    if (k === "right") { if (p.none) { GD.aim = GD.from + SPAN - 1; gdShift(7200); } else if (i < l.length - 1) { p = l[i + 1]; GD.aim = Math.max(p.s, GD.from); if (p.e > GD.from + SPAN && p.s > GD.from + SPAN - 3600) gdShift(7200); else gdDraw(); } else { GD.aim = p.e; gdShift(7200); } }
    else if (k === "left") { if (p.none) { gdShift(-7200); } else if (i > 0) { GD.aim = Math.max(l[i - 1].s, GD.from); gdDraw(); } else { GD.aim = Math.max(p.s, GD.from) - 1; gdShift(-7200); } }
    else if (k === "ok" || k === "play") { if (!p.none && p.e <= Date.now() / 1000 && Old.can(c, p)) menu(text(p, "a") + "   \u00B7   " + c.name, [{ t: "Watch it from the start", d: 1 }, { t: "Watch the channel now", d: 2 }], function (m) { menuOff(); if (m.d === 1) Old.play(c, p, "gd"); else tune(c.id); }, 0); else if (p.none || p.s <= Date.now() / 1000) tune(c.id); else planMenu(c, p.s, text(p, "a"), gdDraw); }
    else if (k === "search") openFind();
  }

  // ------------------------------------------------------------------ one search for everything (as on Android): channels, programmes, movies, series
  var FD = { q: "", rows: [], r: -1, back: "home", all: {}, pl: "" };
  function openFind(q) { if (cur !== "find" && cur !== "info") FD.back = cur === "live" || cur === "gd" ? "home" : cur; if (cur === "live" || cur === "film") { Player.stop(); Now.stop(); L.playing = null; cover(null); } subOff(); show("find"); if (q) { FD.q = q; } fdBox(); if (!FD.q || q == null) fdAsk(); else fdRun(); }
  function fdBox() { S.fdq.textContent = FD.q || tr("Search channels, programmes, movies and series\u2026"); on(S.fdq, "sel", FD.r < 0); on(S.fdq, "none", !FD.q); }
  function fdAsk() { FD.r = -1; fdBox(); ask("Search channels, programmes, movies and series", FD.q, function (q) { if (q.length < 2) return; FD.q = q; fdRun(); }); fdWarm(); }
  /** every title of the playlist, read once behind the screen */
  function fdWarm() {
    if (FD.pl !== pn()) { FD.pl = pn(); FD.all = {}; FD.busy = 0; } if (FD.busy || FD.all.m && FD.all.s) return; FD.busy = 1; var me = pn();
    function read(ser, then) { var k = ser ? "s" : "m"; if (FD.all[k]) { then(); return; } Lib.all(ser, function (a) { if (me === pn()) { FD.all[k] = a.sort(function (x, y) { return y.at - x.at; }); FD.all[k].forEach(function (x) { x.f = flat(x.n).toLowerCase(); x.plot = ""; }); if (cur === "find" && FD.q) fdRun(true); } then(); }, function () { then(); }); }
    read(false, function () { read(true, function () { FD.busy = 0; if (cur === "find") fdInfo(); }); });
  }
  function words(q) { return flat(q).toLowerCase().split(/\s+/).filter(function (x) { return x; }); }
  function hit(n, w) { for (var i = 0; i < w.length; i++) if (n.indexOf(w[i]) < 0) return false; return true; }
  function fdRun(again) {
    var w = words(FD.q), lit = again && FD.rows[FD.r] ? FD.rows[FD.r].k : "", was = {}; FD.rows.forEach(function (r) { was[r.k] = r; });
    load(function () {
      if (cur !== "find") return; var ch = [], seen = {}, pr = [], now = Date.now() / 1000, rows = [];
      openGroups().forEach(function (g) { g.ch.forEach(function (c) { if (!seen[c.id]) { seen[c.id] = 1; if (ch.length < 200 && hit(c.f || (c.f = flat(c.name).toLowerCase()), w)) ch.push(c); var l = c.id > 0 && gdList(c); if (l) l.forEach(function (p) { if (p.e > now && pr.length < 400 && hit(p.f || (p.f = flat(text(p, "a")).toLowerCase()), w)) pr.push({ c: c, p: p }); }); } }); });
      pr.sort(function (a, b) { return a.p.s - b.p.s; });
      function add(k, t, l) { if (l.length) rows.push({ k: k, t: t, l: l, sel: again && was[k] ? clamp(was[k].sel, 0, l.length - 1) : 0 }); }
      add("live", "Live TV", ch); add("prog", "TV Guide  (programmes)", pr.slice(0, 120)); add("m", "Movies", (FD.all.m || []).filter(function (x) { return hit(x.f, w); }).slice(0, 200)); add("s", "Series", (FD.all.s || []).filter(function (x) { return hit(x.f, w); }).slice(0, 200));
      FD.rows = rows; if (again) { FD.r = -1; rows.forEach(function (r, i) { if (r.k === lit) FD.r = i; }); if (FD.r < 0 && lit) FD.r = 0; if (!lit && !menuOn() && rows.length && !FD.moved) FD.r = 0; } else { FD.r = rows.length ? 0 : -1; FD.moved = 0; } fdDraw(true); fdGuides(ch);
    }, function (e) { S.fdinfo.textContent = "Could not load the channels: " + e; });
  }
  /** the guides of the channels he uses (favorites, the last ones, the group he was in) so that their programmes are found by name */
  function fdGuides() {
    var a = [], seen = {}, g = homeOf({ id: Number(LS.get("last_" + pn())) }), left = 0, k = pn() + FD.q; if (FD.gk === k) return; FD.gk = k; favs().map(byAny).concat(hist().map(byAny), g && g.id !== "all" ? g.ch : []).forEach(function (c) { if (c && c.id > 0 && !seen[c.id] && a.length < 80) { seen[c.id] = 1; if (!gdList(c)) a.push(c); } });
    left = a.length; a.forEach(function (c) { guide(c, function () { left--; if ((left === 0 || left % 16 === 0) && cur === "find" && pn() + FD.q === k) fdRun(true); }); });
  }
  function fdInfo() { var n = {}; FD.rows.forEach(function (r) { n[r.k] = r.l.length; }); S.fdinfo.textContent = !FD.q ? "OK to write" : (n.live || 0) + " channels   \u00B7   " + (n.prog || 0) + " programmes   \u00B7   " + (n.m || 0) + " movies   \u00B7   " + (n.s || 0) + " series" + (!FD.all.m || !FD.all.s ? FD.busy ? "   \u00B7   movies and series are still loading\u2026" : "" : ""); }
  function fdDraw(make) {
    var b = S.fdrows, y = 0, off = 0; if (make) { b.innerHTML = ""; FD.rows.forEach(function (r) { r.e = el("div", "fr", b); r.e.style.top = y + "px"; r.y = y; el("div", "ft2", r.e, tr(r.t) + "    " + r.l.length); r.b = el("div", "fs", r.e); r.po = r.k === "m" || r.k === "s"; r.w = r.po ? 224 : 500; r.n = r.po ? 9 : 5; r.c = []; for (var i = 0; i < Math.min(r.n, r.l.length); i++) { var c = el("div", r.po ? "mc" : "fc", r.b); if (r.po) { c.im = el("img", "", c); c.nm = el("div", "en", c); Pix.make(c.im); } else mkRow(c); r.c.push(c); } y += r.po ? 430 : 190; }); }
    fdBox(); fdInfo();
    FD.rows.forEach(function (r, i) {
      var vis = r.po ? 8 : 3, o = clamp(r.sel - (r.po ? 3 : 1), 0, Math.max(0, r.l.length - vis)), j, k, c, x; for (j = 0; j < r.c.length; j++) {
        k = o + j; c = r.c[k % r.c.length]; x = r.l[k]; if (!x) { c.style.visibility = "hidden"; continue; } c.style.visibility = "inherit"; c.style.left = j * r.w + "px"; on(c, "sel", i === FD.r && k === r.sel); c.setAttribute("data-f", i + "," + k); if (c._x === x) continue; c._x = x;
        if (r.po) { Pix.put(c.im, x.p, POSTER); c.nm.textContent = title(x.n); c.nm.setAttribute("dir", "auto"); }
        else if (r.k === "live") { logo(c.lg, x); c.nm.innerHTML = nice(x.name); var g = homeOf(x); c.pg.innerHTML = g ? nice(g.name) : ""; } else { logo(c.lg, x.c); c.nm.textContent = text(x.p, "a"); c.pg.innerHTML = tr(x.p.s <= Date.now() / 1000 ? "\u25CF Now" : fdWhen(x.p.s)) + "&nbsp;&nbsp;\u00B7&nbsp;&nbsp;" + nice(x.c.name); }
      }
    });
    if (FD.r >= 0) { var r = FD.rows[FD.r], h = r.po ? 430 : 190; off = Math.max(0, r.y + h - 830); if (r.y < off) off = r.y; } b.style.top = -off + "px";
  }
  function fdWhen(s) { var d = new Date(s * 1000); return (d.getDate() === new Date().getDate() ? "" : ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"][d.getDay()] + " ") + hma(s); }
  function keyFind(k) {
    var r = FD.rows[FD.r], x; FD.moved = 1;
    if (k === "back" || k === "exit") { if (FD.r >= 0 && k === "back") { FD.r = -1; fdDraw(); return; } FD.q = ""; FD.rows = []; S.fdrows.innerHTML = ""; if (FD.back === "vod") openVod(V.series); else home(); return; }
    if (k === "search") { fdAsk(); return; } if (FD.r < 0) { if (k === "ok") fdAsk(); else if (k === "down" && FD.rows.length) { FD.r = 0; fdDraw(); } return; }
    if (k === "up") { FD.r--; fdDraw(); } else if (k === "down") { if (FD.r + 1 < FD.rows.length) { FD.r++; fdDraw(); } }
    else if (k === "left" || k === "right" || k === "chup" || k === "chdown") { r.sel = clamp(r.sel + { left: -1, right: 1, chup: -r.n + 2, chdown: r.n - 2 }[k], 0, r.l.length - 1); fdDraw(); }
    else if (k === "ok" || k === "play") { x = r.l[r.sel]; if (r.k === "live") tune(x.id); else if (r.k === "prog") { if (x.p.s <= Date.now() / 1000) tune(x.c.id); else planMenu(x.c, x.p.s, text(x.p, "a")); } else openInfo(x, "find"); }
    else if (k === "hold") { x = r.l[r.sel]; if (r.k === "live") flip(x); else if (r.k === "prog") planMenu(x.c, x.p.s, text(x.p, "a")); else flipV(r.k === "s", x); }
  }

  // ------------------------------------------------------------------ the same channel in its other qualities, and the lighter one by itself
  function baseName(n) {
    n = String(n || ""); try { n = n.normalize("NFKC"); } catch (e) { } n = n.toUpperCase().replace(/^\|?[A-Z]{2,3}\s*[:|]\s*/, "").replace(/^[^A-Z0-9\u0600-\u06FF]+/, "").replace(".QA", " ").replace(/\bENGLISH\b|\bENG\b/g, "EN").replace(/\bFRENCH\b|\bFRANCE\b/g, "FR");
    return n.replace(/\b(UHD|FHD|HD|SD|LQ|4K|8K|HEVC|H265|RAW|3840P|2160P|1080P|720P|60FPS|50FPS|HDR|BACKUP|BK)\b/g, " ").replace(/SPORTS/g, "SPORT").replace(/\bXTRA\s*(\d)/, "$1 XTRA").replace(/\b0(\d)\b/g, "$1").replace(/[^A-Z0-9\u0600-\u06FF]/g, "");
  }
  function tier(n) { try { n = n.normalize("NFKC"); } catch (e) { } n = n.toUpperCase(); return /\b(8K|4K|UHD|2160P?|3840P?|RAW)\b/.test(n) ? 4 : /\b(FHD|1080P?)\b/.test(n) ? 3 : /\b(SD|LQ|LOW|LITE|480P?|576P?)\b/.test(n) ? 1 : 2; }
  function qualities(c) {
    if (st.baseOf !== st.all) { st.baseOf = st.all; st.base = {}; st.all.forEach(function (x) { var k = baseName(x.name); if (k) (st.base[k] = st.base[k] || []).push(x); }); }
    var a = (st.base[baseName(c.name)] || []).filter(function (x) { return x.id > 0; }); if (a.length < 2) return [c]; return a.slice().sort(function (x, y) { return tier(y.name) - tier(x.name); });
  }
  function qualityMenu() {
    var c = L.playing, a = qualities(c), T4 = { 4: "4K", 3: "FHD", 2: "HD", 1: "SD" }; if (a.length < 2) { menuOff(); toast("This channel has one quality"); return; }
    menu("Quality", a.map(function (x) { return { t: x.name, h: nice(x.name) + "&nbsp;&nbsp;\u00B7&nbsp;&nbsp;" + T4[tier(x.name)], c: x, on: x.id === c.id }; }), function (m) { menuOff(); Slow.back = null; if (m.c.id !== c.id) { Slow.low = m.c.id; jumpTo(m.c); } });
  }
  /** three waits in two minutes: the channel goes to its next lighter copy by itself, and back after five quiet minutes, once */
  var Slow = {
    a: [], low: -1, back: null, at: 0, went: {},
    wait: function () {
      var c = L.playing, now = Date.now(), mine, l; if (!c || c.id <= 0) return; this.a.push(now); this.a = this.a.filter(function (t) { return now - t < 120000; }); if (!sw("autoq") || this.low === c.id && !this.back || this.a.length < 3) return;
      this.a = []; mine = tier(c.name); l = qualities(c).filter(function (x) { return x.id !== c.id && tier(x.name) < mine; })[0]; if (!l) return; this.back = this.went[c.id] ? null : this.back || c; this.low = l.id; this.at = now; toast("Slow connection  \u2014  now on " + flat(l.name), 6000); this.go(l);
    },
    tick: function () { var up = this.back, now = Date.now(); if (!up || cur !== "live" || !L.playing) return; if (L.playing.id !== this.low) { this.back = null; return; } if (this.a.length) { this.at = now; this.a = []; return; } if (now - this.at < 300000) return; this.back = null; this.went[up.id] = 1; this.low = -1; toast("The connection is better  \u2014  back on " + flat(up.name), 6000); this.go(up); },
    go: function (c) { var g = L.pg; playLive(c); if (g && homeOf(c, g.id)) L.pg = homeOf(c, g.id); if (!L.full) L.list.draw(); }
  };
  setInterval(function () { Slow.tick(); }, 5000);

  // ------------------------------------------------------------------ the PIN: the adult groups and the ones the owner of the TV locks
  var Pin = {
    open: false, on: function () { return (LS.get("pin") || "").length === 4; }, list: function () { return LS.obj("locked_groups", []); },
    adult: function (n) { return /\b(xxx|adults?|18\+|for adults|porn|erotic)\b|\+18|18\+|\u0644\u0644\u0643\u0628\u0627\u0631/i.test(flat(n)); },
    locked: function (g) { return !!g && this.on() && !this.open && (this.list().indexOf(String(g.id)) >= 0 || this.adult(g.name || "")); },
    /** a group of movies or series: its number is not a channel group's number */
    vod: function (c) { return this.on() && !this.open && !!c && this.adult(c.name || ""); },
    ask: function (t, ok) { this.t = t; this.ok = ok; this.v = ""; this.k = 1; this.up = 1; S.pin.style.visibility = "visible"; this.draw(); },
    draw: function (bad) { var h = "<p>" + esc(this.t) + '</p><div class="dt">', i; for (i = 0; i < 4; i++) h += "<i" + (i < this.v.length ? ' class="on"' : "") + "></i>"; h += '</div><div class="kp">'; for (i = 1; i <= 11; i++) h += '<span class="' + (this.k === i ? "sel" : "") + '">' + (i === 11 ? "\u232B" : i % 10) + "</span>"; S.pin.innerHTML = '<div class="bx' + (bad ? " bad" : "") + '">' + h + "</div><small>" + (bad ? "Wrong PIN" : "The arrows and OK, or the number keys") + "</small></div>"; },
    off: function () { this.up = 0; S.pin.style.visibility = "hidden"; },
    key: function (k, n) {
      if (n != null) { this.add(n); return; } if (k === "left") this.k = this.k > 1 ? this.k - 1 : 11; else if (k === "right") this.k = this.k < 11 ? this.k + 1 : 1; else if (k === "ok") { if (this.k === 11) this.v = this.v.slice(0, -1); else { this.add(this.k % 10); return; } } else if (k === "back" || k === "exit") { if (this.v && k === "back") this.v = this.v.slice(0, -1); else { this.off(); return; } } this.draw();
    },
    add: function (n) { var me = this, v; if (me.v.length >= 4) return; me.v += n; me.draw(); if (me.v.length < 4) return; v = me.v; setTimeout(function () { if (!me.up) return; if (me.ok(v) === false) { me.v = ""; me.draw(true); } }, 160); }
  };
  /** opens a group, after the PIN when it is locked */
  function openLocked(g, go, vod) { if (vod ? !Pin.vod(g) : !Pin.locked(g)) { go(); return; } Pin.ask("\uD83D\uDD12  Locked \u2014 enter the PIN", function (v) { if (v !== LS.get("pin")) return false; Pin.open = true; Pin.off(); go(); }); }
  function openGroups() { return Who.groups().filter(function (g) { return !Pin.locked(g); }); }
  function pinRow() {
    function set() { Pin.ask("New PIN  (4 digits)", function (a) { Pin.ask("The same PIN again", function (b) { if (a !== b) return false; LS.set("pin", a); Pin.open = false; Pin.off(); toast("PIN lock is on  \u00B7  adult groups are locked"); drawSet(); }); }); }
    if (!Pin.on()) { set(); return; }
    Pin.ask("\uD83D\uDD12  Enter the PIN", function (v) { if (v !== LS.get("pin")) return false; Pin.off(); menu("PIN lock", [{ t: "Change the PIN", d: 1 }, { t: "Turn it off", d: 2 }], function (m) { menuOff(); if (m.d === 1) set(); else { LS.del("pin"); Pin.open = false; toast("PIN lock is off"); drawSet(); } }, 0); });
  }
  function lockRows() {
    Pin.ask("\uD83D\uDD12  Enter the PIN", function (v) {
      if (v !== LS.get("pin")) return false; Pin.off();
      (function list(k) { var l = Pin.list(); menu("Lock or unlock groups", st.groups.map(function (g) { return { t: g.name, h: (Pin.adult(g.name) || l.indexOf(String(g.id)) >= 0 ? "\uD83D\uDD12&nbsp;&nbsp;" : "") + nice(g.name), g: g }; }), function (m) { var a = Pin.list(), i = a.indexOf(String(m.g.id)); if (Pin.adult(m.g.name)) { toast("Adult groups are always locked"); return; } if (i >= 0) a.splice(i, 1); else a.push(String(m.g.id)); LS.set("locked_groups", JSON.stringify(a)); Pin.open = false; list(M.list.sel); drawSet(); }, k); })(0);
    });
  }

  // ------------------------------------------------------------------ who is watching (owner, 30 Dec 2026, from his Chestnut player): each person has his own
  // favorites, Continue watching, last channels and reminders. Children see only what is for children, and leave their page with
  // the PIN. Nothing of it shows until a second person is added. The people travel to the customer's other devices like the favorites
  IC.who = "M12,12c2.21,0 4,-1.79 4,-4s-1.79,-4 -4,-4 -4,1.79 -4,4 1.79,4 4,4zM12,14c-2.67,0 -8,1.34 -8,4v2h16v-2c0,-2.66 -5.33,-4 -8,-4z";
  IC.kid = "M11.99,2C6.47,2 2,6.48 2,12s4.47,10 9.99,10C17.52,22 22,17.52 22,12S17.52,2 11.99,2zM12,20c-4.42,0 -8,-3.58 -8,-8s3.58,-8 8,-8 8,3.58 8,8 -3.58,8 -8,8zM15.5,11c0.83,0 1.5,-0.67 1.5,-1.5S16.33,8 15.5,8 14,8.67 14,9.5s0.67,1.5 1.5,1.5zM8.5,11c0.83,0 1.5,-0.67 1.5,-1.5S9.33,8 8.5,8 7,8.67 7,9.5 7.67,11 8.5,11zM12,17.5c2.33,0 4.31,-1.46 5.11,-3.5H6.89c0.8,2.04 2.78,3.5 5.11,3.5z";
  var NOKID = "Nothing for children here yet. Parents choose more:  Settings  \u203A  Profiles";
  // a group for children, and a channel for children in any group (the playlists have them spread over OSN, STC, beIN and the countries)
  var KG = /(?:^|[^a-z])(?:kids?|kidz|child(?:ren)?|cartoons?|animations?|animasyon|toddlers?|disney(?!\s*(?:\+|plus))|nick(?:elodeon)?(?:\s?jr)?|cbeebies|toons?|boomerang|\u00E7ocuk|cocuk|\u00E7izgi|cizgi|enfants?|jeunesse|infantil|ni\u00F1os|kinder|bambini)(?![a-z])|\u0623\u0637\u0641\u0627\u0644|\u0627\u0637\u0641\u0627\u0644|\u0644\u0644\u0623\u0637\u0641\u0627\u0644|\u0643\u0631\u062A\u0648\u0646|\u0643\u0627\u0631\u062A\u0648\u0646|\u0633\u0628\u064A\u0633\u062A\u0648\u0646/i;
  var KC = /(?:^|[^a-z0-9])(?:kids?|kidz|children|cartoon(?:ito|s)?|cn(?=\s*(?:arabic|english|ar|en|hd|fhd|4k|uhd|sd|$))|nick(?:elodeon|toons?)?(?:\s*jr\.?|\s*junior)?(?!\s*(?:music|news))|disney(?!\s*(?:\+|plus))|space\s*toon|baraem|jeem|mbc\s*3|boomerang|cbeebies|cbbc|karameesh|toyor|baby\s*tv|baby\s*first|duck\s*tv|moonbug|tiny\s*pop|pop\s*max|gulli|tiji|canal\s*j|minika|trt\s*(?:cocuk|\u00E7ocuk)|treehouse|teletoon|family\s*jr|(?:rte|dea|sky)\s*junior|peppa|cocomelon|masha|blippi|looney\s*tunes|tom\s*(?:and|&)\s*jerry)(?![a-z])|^(?:vip\s+)?majid(?!\s*al)(?![a-z])|^(?:\u0642\u0646\u0627\u0629\s+|\u0623\u0641\u0644\u0627\u0645\s+|\u0627\u0641\u0644\u0627\u0645\s+|\u0645\u0633\u0644\u0633\u0644\u0627\u062A\s+)?(?:\u0627\u0644)?(?:\u0623\u0637\u0641\u0627\u0644|\u0627\u0637\u0641\u0627\u0644|\u0643\u0631\u062A\u0648\u0646|\u0628\u0631\u0627\u0639\u0645|\u0633\u0628\u064A\u0633\s*\u062A\u0648\u0646|\u0643\u0631\u0627\u0645\u064A\u0634|\u0637\u064A\u0648\u0631 \u0627\u0644\u062C\u0646)/i;
  // the word is there, and yet it is not for them (a series for grown-ups, a channel that changes in the evening, a match)
  var KX = /married|with children|wife and kids|cartoon president|cool kids|kids are al+ ?right|kids in the hall|darndest|adult\s*swim|comedy\s*central|\bvs\b/i;
  function kidGroup(n) { n = flat(n); return KG.test(n) && !KX.test(n) && !(EVENT.test(n) && !/kid|toon/i.test(n)); }
  function kidChan(n) { n = flat(n); return KC.test(n) && !KX.test(n); }
  var Who = {
    COL: [["#6EE7B7", "#10B981"], ["#93C5FD", "#3B82F6"], ["#C4B5FD", "#8B5CF6"], ["#FDBA74", "#F97316"], ["#FDA4AF", "#F43F5E"], ["#FDE68A", "#EAB308"]], MAX: 6, has: {}, every: [], of: null, list: [], k: 0, then: null, back: "",
    /** everybody: the first one is there always ("0", whose things have the names of before) */
    all: function () { var t = RS.get("profiles") || ""; if (this.tx !== t || !this.ls) { this.tx = t; this.ls = this.read(); } return this.ls.slice(); },
    read: function () { var first = { id: "0", n: "", c: 0, kid: 0, t: 0 }, a = [], l = RS.obj("profiles", []); if (l.forEach) l.forEach(function (p) { if (!p || !p.id) return; if (String(p.id) === "0") first = p; else if (/^[0-9a-z]+$/.test(p.id)) a.push(p); }); a.sort(function (x, y) { return (x.t || 0) - (y.t || 0); }); return [first].concat(a).slice(0, this.MAX); },
    save: function (a) { RS.set("profiles", JSON.stringify(a.filter(function (p) { return p.id !== "0" || p.n || p.c; }))); Sync.soon(2000); },
    me: function () { var id = LS.me || "0", a = this.all(), i; for (i = 0; i < a.length; i++) if (String(a[i].id) === id) return a[i]; return a[0]; },
    kid: function () { return !!LS.me && !!this.me().kid; }, many: function () { return this.all().length > 1; },
    name: function (p) { return p.n || (String(p.id) === "0" ? "Family" : "Profile"); },
    face: function (p, px) { var c = this.COL[(Number(p.c) || 0) % this.COL.length], n = p.n || tr(this.name(p)); return '<i class="face" data-raw="1" style="width:' + px + "px;height:" + px + "px;line-height:" + px + "px;font-size:" + Math.round(px * .46) + "px;background:linear-gradient(140deg," + c[0] + "," + c[1] + ')">' + (p.kid ? '<svg width="' + px * .6 + '" height="' + px + '" viewBox="0 0 24 24"><path d="' + IC.kid + '"/></svg>' : esc(n.replace(/^\u0627\u0644(?=\S\S)/, "").charAt(0).toUpperCase())) + "</i>"; },
    start: function () { var id = RS.get("profile") || ""; LS.me = ""; if (id && id !== "0" && this.all().some(function (p) { return p.id === id; })) LS.me = id; },
    /** another device took away the one who is watching here: at the next Home it is the first one */
    gone: function () { var id = LS.me; return !!id && !this.all().some(function (p) { return p.id === id; }); },
    use: function (p) {
      var id = String(p.id) === "0" ? "" : String(p.id); if (id === LS.me) return; Player.stop(); Now.stop(); L.playing = null; cover(null); LS.me = id; RS.set("profile", id || "0"); Pin.open = false;
      L.pg = L.g = null; V.cat = V.every = null; V.want = ""; FD.pl = ""; FD.all = {}; FD.busy = 0; FD.rows = []; FD.q = ""; FD.gk = ""; I.du = null; H.fav = ""; H.r = H.c = 0; this.of = null; Slow.back = null; F.sub = "";
    },
    // ---- children
    pick: function (kind) { return RS.obj("kids_" + pn() + "_" + kind, {}); },
    ok: function (g, kind) { if (Pin.adult(g.name || "")) return false; var v = this.pick(kind)[g.id]; return v != null ? !!v : kidGroup(g.name); },
    vod: function (c, ser) { return !this.kid() || this.ok(c, ser ? "s" : "m"); },
    groups: function () { return this.kid() ? this.fresh().list : st.groups; },
    /** a channel this person may open */
    may: function (c) { return !!c && (!this.kid() || !!this.fresh().has[c.id]); },
    fresh: function () { if (st.groups && this.of !== st.all) this.ready(null); return this; },
    /** the channels of a child: his groups, and before them one with every channel for children of the whole playlist */
    ready: function (cb) {
      var me = this, a = [], all = st.all; if (!me.kid() || me.of === all) { if (cb) cb(); return; }
      pieces([[st.groups.filter(function (g) { return !Pin.adult(g.name) && !EVENT.test(flat(g.name)) || /kid|toon/i.test(flat(g.name)); }), function (g) { g.ch.forEach(function (c) { if (c.kd == null) c.kd = kidChan(c.name) ? 1 : 0; if (c.kd) a.push(c); }); }], function () {
        me.of = all; me.has = {}; me.every = []; me.list = [{ id: "kids", name: "\uD83E\uDDF8 | " + (AR.on ? "\u0623\u0637\u0641\u0627\u0644" : "KIDS"), ch: a }].concat(st.groups.filter(function (g) { return me.ok(g, "l"); }));
        me.list.forEach(function (g) { g.ch.forEach(function (c) { if (!me.has[c.id]) { me.has[c.id] = 1; me.every.push(c); } }); });
      }], cb || true);
    },
    /** for a grown-up: a child is asked for the PIN */
    grown: function (go) { if (!this.kid() || !Pin.on()) { go(); return; } Pin.ask("\uD83D\uDD12  For grown-ups: enter the PIN", function (v) { if (v !== LS.get("pin")) return false; Pin.off(); go(); }); },
    add: function (done) {
      var me = this; if (me.all().length >= me.MAX) { toast("Six profiles are the most"); return; }
      menu("New profile", [{ t: "For a grown-up", d: 0 }, { t: "For children", d: 1 }], function (m) {
        menuOff(); function name() { ask(m.d ? "The child's name" : "The name", "", function (n) { if (!n) return; var a = me.all(), used = a.map(function (p) { return p.c; }), c = 0; while (used.indexOf(c) >= 0 && c < 5) c++; a.push({ id: Date.now().toString(36).slice(-6), n: n.slice(0, 16), c: c, kid: m.d, t: Date.now() }); me.save(a); toast(m.d ? "\u2713  Children see only what is for children. Settings  \u203A  Profiles: choose more" : "\u2713  Added", 5000); if (done) done(a.length - 1); }); }
        if (!m.d || Pin.on()) { name(); return; } toast("First a PIN, so that children cannot leave their page", 5000);
        Pin.ask("New PIN  (4 digits)", function (x) { Pin.ask("The same PIN again", function (y) { if (x !== y) return false; LS.set("pin", x); Pin.open = false; Pin.off(); name(); }); });
      }, 0);
    },
    edit: function (p, done) {
      var me = this; function put(f) { var a = me.all(); a.forEach(function (q) { if (q.id === p.id) f(q); }); me.save(a); if (done) done(); }
      menu(p.n || me.name(p), [{ t: "Rename", d: 1 }, { t: "Color", d: 2 }].concat(p.kid ? [{ t: "What children may see", d: 4 }] : [], String(p.id) !== "0" ? [{ t: "Remove", d: 3 }] : []), function (m) {
        menuOff(); if (m.d === 1) ask("The name", p.n, function (n) { if (n) put(function (q) { q.n = n.slice(0, 16); }); }); else if (m.d === 2) put(function (q) { q.c = ((Number(q.c) || 0) + 1) % me.COL.length; }); else if (m.d === 4) me.choose();
        else menu("Remove this profile?", [{ t: "Remove", d: 1 }, { t: "Cancel" }], function (x) {
          menuOff(); if (!x.d) return; var w = "u" + p.id + "."; if (LS.me === p.id) me.use(me.all()[0]); RS.keys().forEach(function (k) { if (k.indexOf(w) === 0) RS.del(k); }); me.save(me.all().filter(function (q) { return q.id !== p.id; })); toast("Removed"); if (done) done();
        }, 1);
      }, 0);
    },
    /** what children may see: the groups of the playlist, ticked by their name until a grown-up says otherwise */
    choose: function () {
      var me = this; menu("What children may see", [{ t: "Live TV", d: "l" }, { t: "Movies", d: "m" }, { t: "Series", d: "s" }], function (m) {
        function list(a, k) { menu("OK to change", a.map(function (g) { return { t: g.name, h: nice(g.name), on: me.ok(g, m.d), g: g }; }), function (x) { if (Pin.adult(x.g.name)) { toast("Adult groups are always locked"); return; } var o = me.pick(m.d); o[x.g.id] = me.ok(x.g, m.d) ? 0 : 1; RS.set("kids_" + pn() + "_" + m.d, JSON.stringify(o)); me.of = null; list(a, M.list.sel); }, k); }
        if (m.d === "l") load(function () { list(st.groups, 0); }, function (e) { toast("Could not load the channels: " + e); }); else Lib.cats(m.d === "s", function (a) { list(Arr.vod(m.d === "s", a), 0); }, function (e) { toast("Could not load the groups  (" + e + ")"); });
      }, 0);
    },
    rows: function () {
      var me = this, a = me.all(), now = String(me.me().id); function back() { drawSet(); }
      return a.map(function (p) { return [p.n || me.name(p), (String(p.id) === now ? "\u2713  Watching now" : "OK: name, color, remove") + (p.kid ? "   \u00B7   For children" : ""), function () { me.edit(p, back); }]; }).concat(a.length < me.MAX ? [["\uFF0B  Add a profile", "Favorites and Continue watching of their own", function () { me.add(back); }]] : [], a.length > 1 ? [["Change who is watching", "Who is watching?", function () { openWho(home); }], ["Ask who is watching", "Each time the app opens", function () { turn("askwho"); }, sw("askwho")]] : [], a.some(function (p) { return p.kid; }) ? [["What children may see", "Groups of Live TV, Movies and Series", function () { me.choose(); }]] : []);
    }
  };
  /** the page that asks; "then": where it goes on */
  function openWho(then) { var a = Who.all(), id = LS.me || "0", i; Who.then = then || home; Who.k = 0; for (i = 0; i < a.length; i++) if (String(a[i].id) === id) Who.k = i; Player.stop(); Now.stop(); subOff(); osdOff(); show("who"); drawWho(); }
  function drawWho() { var a = Who.all(), h = a.map(function (p, i) { return '<div class="wp' + (i === Who.k ? " sel" : "") + '" data-w="' + i + '">' + Who.face(p, 200) + '<b dir="auto"' + (p.n ? ' data-raw="1"' : "") + ">" + esc(Who.name(p)) + "</b></div>"; }).join(""); if (a.length < Who.MAX) h += '<div class="wp add' + (Who.k === a.length ? " sel" : "") + '" data-w="' + a.length + '"><i class="face" style="width:200px;height:200px;line-height:190px;font-size:104px">+</i><b>Add</b></div>'; S.whb.innerHTML = h; }
  function keyWho(k) {
    var a = Who.all(), n = a.length < Who.MAX ? a.length : a.length - 1, p = a[Who.k];
    if (k === "left" || k === "right") { Who.k = clamp(Who.k + (k === "left" ? -1 : 1), 0, n); drawWho(); }
    else if (k === "ok") { if (!p) { Who.grown(function () { Who.add(function (i) { Who.k = i; drawWho(); }); }); return; } var go = function () { Who.use(p); var t = Who.then; Who.then = null; (t || home)(); }; if (String(p.id) === (LS.me || "0")) go(); else Who.grown(go); }
    else if (k === "hold" && p) Who.grown(function () { Who.edit(p, function () { Who.k = clamp(Who.k, 0, Who.all().length - 1); drawWho(); }); });
    else if (k === "back" || k === "exit") { var t = Who.then; Who.then = null; (t || home)(); }
  }

  // ------------------------------------------------------------------ the settings of this TV kept on the owner's site under its code, daily by itself
  var Keep = {
    skip: /^(code|lists|pl|tidy_t|kept_t|sync_meta|ar_words|skipwel|profile$|err_|ng_|hist_|pin$|boot|way_|zap_|fly_|vt_|vc_|wide_|wnew_|vat_)/,
    dump: function () { var o = {}, me = this; RS.keys().forEach(function (k) { if (!me.skip.test(k.replace(UID, ""))) o[k] = RS.get(k); }); return JSON.stringify({ samsung: 1, v: o }); },
    save: function (cb) { var d = this.dump(); if (d.length > 390000) { if (cb) cb("too much to keep"); return; } req("POST", SITE + "/api/backup", JSON.stringify({ code: code(), data: d }), function () { LS.set("kept_t", String(Date.now())); if (cb) cb(null); }, function (e) { if (cb) cb(e); }, 25000); },
    load: function (cb) { var me = this; get(SITE + "/api/backup?code=" + code(), function (r) { var o; try { o = JSON.parse(r.data); } catch (e) { } if (!o || !o.samsung) { cb("nothing kept for this TV yet"); return; } Object.keys(o.v).forEach(function (k) { if (!me.skip.test(k.replace(UID, ""))) RS.set(k, o.v[k]); }); cb(null, r.t); }, function (e) { cb(e === "HTTP 404" ? "nothing kept for this TV yet" : e); }, 25000); },
    auto: function () { var t = Number(LS.get("kept_t")) || 0; if (st.lists.length && Date.now() - t > 86400000) this.save(); }
  };
  setTimeout(function () { Keep.auto(); }, 90000); setInterval(function () { Keep.auto(); }, 3600000);

  // ------------------------------------------------------------------ how long each playlist has left, from the provider's own answer, kept six hours
  var Days = {
    key: function (p) { return "days_" + p.name; }, text: function (p) { var v = LS.obj(this.key(p), null), l, d; if (!v) return ""; if (!v.e) return "   \u00B7   no end date"; l = v.e * 1000 - Date.now(); d = Math.floor(l / 86400000); return "   \u00B7   " + (l <= 0 ? "ended" : d === 0 ? "ends today" : d === 1 ? "1 day left" : d + " days left"); },
    ask: function (p, cb) {
      var v = LS.obj(this.key(p), null), me = this, x, over = 0, t; if (v && Date.now() - v.t < 21600000) return; var q = "/player_api.php?username=" + encodeURIComponent(p.user) + "&password=" + encodeURIComponent(p.pass);
      function end(u) { if (over) return; over = 1; clearTimeout(t); try { x.abort(); } catch (e) { } var m = /^(https?:\/\/[^\/]+)\/player_api\.php/.exec(u || ""); if (!m) return; get(m[1] + q, function (o) { var i = o && o.user_info; if (!i || i.auth === 0) return; LS.set(me.key(p), JSON.stringify({ e: Number(i.exp_date) || 0, t: Date.now() })); cb(); }, null, 9000); }
      try { x = new XMLHttpRequest(); x.open("GET", p.server + q + "&action=where", true); x.onreadystatechange = function () { if (x.readyState >= 2 && x.status) end(x.responseURL); }; x.onerror = function () { end(""); }; t = setTimeout(function () { end(""); }, 12000); x.send(); } catch (e) { }
    }
  };

  // ------------------------------------------------------------------ the day's matches (as SportsActivity.kt): what is on and what comes, each with the
  // channels of this playlist that carry it, in the TV's own time. OK watches, held OK reminds
  var SP = { l: [], list: null, t: 0 }, SPROW = /^\s*\S*\s*(\d{1,2}):(\d{2})\s+(.+)$/, SPB = [/alwan|\u0623\u0644\u0648\u0627\u0646/i, /fajer|fajr|\u0627\u0644\u0641\u062C\u0631/i, /\bbe ?in\b/i, /\btnt\b/i, /\bsky\b/i, /\btsn/i, /\bfox\b/i, /\bcbs\b/i];
  /** a time of Los Angeles as world time: the file prints its times in it */
  function pacific(y, mo, d, h, mi) {
    function sun(m, n) { return 1 + (7 - new Date(Date.UTC(y, m, 1)).getUTCDay()) % 7 + 7 * (n - 1); }   // the n-th Sunday of a month
    var v = mo * 100 + d; return Date.UTC(y, mo - 1, d, h + (v >= 300 + sun(2, 2) && v < 1100 + sun(10, 1) ? 7 : 8), mi) / 1000;
  }
  function matchesOf(xml) {
    var days = {}, order = [], out = [], m, re = /<programme start="(\d{4})[^>]*>[\s\S]*?<desc[^>]*>([\s\S]*?)<\/desc>/g, seen = {}, now = Date.now() / 1000;
    function trim(t) { return t.replace(/^\s+|\s+$/g, ""); }
    while ((m = re.exec(xml))) {   // the description of each day's first block lists the whole day
      var t = m[2].replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&quot;/g, '"').replace(/&apos;|&#39;/g, "'").replace(/&amp;/g, "&").replace(/[\u2066-\u2069\u200E\u200F\u202A-\u202E]/g, ""), h = t.split("\n")[0];
      if (!days[h]) order.push(h); if (!days[h] || days[h].t.length < t.length) days[h] = { t: t, y: Number(m[1]) };
    }
    order.forEach(function (h) {
      var q = /(\d{2})\/(\d{2})/.exec(h), L = days[h].t.split("\n"), k, r; if (!q) return;
      for (k = 1; k < L.length; k++) { r = SPROW.exec(L[k]); if (r) out.push({ s: pacific(days[h].y, Number(q[2]), Number(q[1]), Number(r[1]), Number(r[2])), t: trim(r[3]), n: L[k + 1] && !SPROW.test(L[k + 1]) ? trim(L[k + 1]) : "" }); }
    });
    return out.filter(function (x) { var k = x.s + x.t.toLowerCase(); if (x.s + 7200 < now || seen[k]) return false; seen[k] = 1; return true; }).sort(function (a, b) { return a.s - b.s; });
  }
  /** the listings write "\u0627\u0644\u0623\u0631\u062F\u0646 \u0627\u0644\u0631\u064A\u0627\u0636\u064A\u0629" and "ON Sport", the playlists "Jordan Sport" and "On Time Sport 1": one key for both */
  function spKey(b) {
    b = b.replace(/JORDANSPORT|\u0627\u0644[\u0623\u0627]\u0631\u062F\u0646\u0627\u0644\u0631\u064A\u0627\u0636\u064A[\u0629\u0647]/, "JORDANSPRT").replace(/^ON(?:TIME)?SPORT1?$/, "ONTIME1").replace(/^ON(?:TIME)?SPORT(?=\d|MAX|PLUS)/, "ONTIME");
    return b.replace(/SPORT/g, "").replace(/ENGLISH/g, "EN").replace(/\u0627\u0644\u0643\u0623\u0633/g, "ALKASS").replace(/ALKAS/g, "ALKASS");
  }
  /** the playlist's channels under the name they have without their quality: made in pieces, kept with the list */
  function baseIndex(cb) { var all = st.all, b = {}; if (st.baseOf === all) { cb(); return; } pieces([[all, function (x) { var k = baseName(x.name); if (k) (b[k] = b[k] || []).push(x); }]], function () { if (st.all === all) { st.base = b; st.baseOf = all; } cb(); }); }
  /** "beIN 5 + TNT 2": this playlist's channels with those names, in every quality; Alwan and Fajer first, then beIN, TNT, Sky, TSN, Fox, CBS */
  function spChannels(names) {
    var out = [], got = {}; if (SP.of !== st.base) { SP.of = st.base; SP.by = {}; Object.keys(st.base || {}).forEach(function (k) { var q = spKey(k); SP.by[q] = (SP.by[q] || []).concat(st.base[k]); }); }
    names.split(/[\u00B7+]/).forEach(function (n) { var k = spKey(baseName(n.replace(/^\s+|\s+$/g, ""))); if (k.length < 3) return; (SP.by[k] || []).forEach(function (c) { if (c.id > 0 && !got[c.id] && !Pin.locked(homeOf(c))) { got[c.id] = 1; out.push(c); } }); });
    function brandOf(n) { for (var i = 0; i < SPB.length; i++) if (SPB[i].test(n)) return i; return 9; } function tq(n) { try { n = n.normalize("NFKC"); } catch (e) { } return /\b(HEVC|H265|RAW)\b/i.test(n) ? 0 : 5 - tier(n); }
    return out.map(function (c, i) { return { c: c, i: i, b: brandOf(flat(c.name)), q: tq(c.name) }; }).sort(function (a, b) { return a.b - b.b || a.q - b.q || a.i - b.i; }).map(function (x) { return x.c; });
  }
  function openMatches() {
    toast("Loading the matches\u2026", 20000);
    load(function () {
      req("GET", RAW + "today_matches_epg.xml?t=" + Math.floor(Date.now() / 300000), null, function (xml) {
        baseIndex(function () {
          S.toast.style.visibility = "hidden"; SP.t = Date.now(); SP.l = matchesOf(xml); SP.l.forEach(function (m) { m.c = spChannels(m.n); });
          if (cur !== "sp") { Player.stop(); Now.stop(); show("sp"); }
          if (!SP.list) SP.list = new List(S.spbox, 112, 8, function (e) { e.tm = el("div", "tm", e); e.dy = el("div", "dy", e); e.nm = el("div", "nm", e); e.nm.setAttribute("dir", "auto"); e.nm.setAttribute("data-raw", "1"); e.pg = el("div", "pg", e); e.pg.setAttribute("data-raw", "1"); e.mk = el("div", "mk", e); }, spRow, 1);
          SP.list.set([{ board: 1 }].concat(SP.l), SP.l.length ? 1 : 0); spInfo();
        });
      }, function () { S.toast.style.visibility = "hidden"; openSports(); }, 20000, true);
    }, function (e) { toast("Could not load the channels: " + e); });
  }
  function spInfo() { S.spinfo.textContent = (SP.l.length ? SP.l.length + (SP.l.length > 1 ? " matches" : " match") : "No matches listed right now") + "   \u00B7   the times are this TV's (" + hma(Date.now() / 1000) + ")   \u00B7   OK  watch   \u00B7   Hold OK  remind me"; }
  function spRow(e, m) {
    on(e, "board", !!m.board); if (m.board) { e.tm.innerHTML = icon("live", 52); e.dy.textContent = ""; e.nm.textContent = tr("Guide screens"); e.pg.textContent = tr("The day's boards: matches, other sports, weather, prayer times"); e.mk.textContent = ""; return; }
    var now = Date.now() / 1000, d = new Date(m.s * 1000), live = m.s <= now && now < m.s + 7200, tod = new Date().toDateString(), tom = new Date(Date.now() + 86400000).toDateString(), w = d.toDateString();
    e.tm.textContent = hma(m.s); e.dy.textContent = w === tod ? "Today" : w === tom ? "Tomorrow" : ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"][d.getDay()] + " " + d.getDate(); e.nm.textContent = m.t;
    e.pg.innerHTML = "<bdi>" + esc(m.n || "\u2014") + "</bdi>   \u00B7   <bdi>" + esc(tr(m.c.length ? m.c.length + " in your playlist" : "not in your playlist")) + "</bdi>"; e.mk.textContent = live ? "LIVE" : m.c.length && Rem.has(m.c[0].id, m.s) ? "\u23F0" : ""; on(e.mk, "live", live); on(e, "none", !m.c.length);
  }
  function spWatch(m) {
    if (m.board) { openSports(); return; } if (!m.c.length) { toast((m.n ? (AR.on ? "\u0639\u0644\u0649 " : "On ") + m.n : "No channel is given") + "   \u00B7   not found in your playlist", 5000); return; } if (m.c.length === 1) { tune(m.c[0].id); return; }
    menu(m.t, m.c.map(function (c) { var g = homeOf(c); return { t: c.name, h: nice(c.name) + (g ? "&nbsp;&nbsp;\u00B7&nbsp;&nbsp;" + nice(g.name) : ""), c: c }; }), function (x) { menuOff(); tune(x.c.id); }, 0);
  }
  function keyMatches(k) {
    var l = SP.list, m = l.at(), d = { up: -1, down: 1, chup: -7, chdown: 7 }[k]; if (d) l.move(d); else if (k === "ok" || k === "right" || k === "play") { if (m) spWatch(m); } else if (k === "back" || k === "left" || k === "exit") home(); else if (k === "search") openFind();
    else if ((k === "hold" || k === "yellow" || k === "tools") && m && !m.board) { if (!m.c.length) toast("Not in your playlist"); else if (m.s <= Date.now() / 1000) toast("It has already begun"); else { Rem.flip(m.c[0].id, m.s, m.t, m.c[0].name); l.draw(); } }
  }
  setInterval(function () { if (cur !== "sp" || !SP.list) return; SP.list.draw(); spInfo(); }, 30000);

  // ------------------------------------------------------------------ what the owner's page sees: open, and what plays
  var Now = {
    k: "", n: "", say: function (k, n) { this.k = k; this.n = flat(n); this.send(); },
    send: function () { if (this.k) post("/api/now", { code: code(), playlist: pn(), kind: this.k, title: this.n.slice(0, 140) }); },
    stop: function () { if (!this.k) return; this.k = ""; post("/api/now", { code: code(), stop: true }); }
  };
  setInterval(function () { if (!D.hidden && st.lists.length) Now.send(); }, 45000);
  setInterval(function () { if (!D.hidden && st.lists.length) post("/api/ping", { code: code(), off: false }); }, 60000);
  function clocks() {
    var d = new Date(), t = hma(d / 1000); if (!S.hclock) return; S.hclock.textContent = t; S.rclock.textContent = t; S.vclock.textContent = t; S.pclock.textContent = t; corner(); dim();
    S.hdate.textContent = ["Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"][d.getDay()] + " " + d.getDate() + " " + ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"][d.getMonth()];
    if (cur === "live" && !L.full && L.mode === "chans" && L.shown && d.getSeconds() < 10) { guide(L.shown, progs); L.list.draw(); }
  }
  setInterval(clocks, 10000);
  setTimeout(tidyUp, 25000); setInterval(tidyUp, 3600000);

  // ------------------------------------------------------------------ the showcase (owner, 30 Dec 2026: "as on Android, on Home it shows you what films and
  // series there are, one after the other, the new, the trending"): nobody touches the remote on Home for a minute, and titles this playlist
  // really has go by: what the world is watching (trending.json, made from TMDB several times a day), the newest, the best
  // rated. They are found in the TV's own copies of the groups. A display only: any key, and Home is back as it was
  var Reel = {
    WAIT: 60000, EACH: 9000, KEEP: 21600000, gap: 240000, no: 0, of: "", o: null, from: Date.now(), rest: 0, busy: 0, run: 0, k: 0, q: [], two: [], t: 0, fails: 0,
    /** a title as the world writes it (the same as on Android): no "AR-SUBS - " before it, no year, no quality words, no accents */
    key: function (n) {
      n = String(n || "").replace(/^\s*[A-Za-z0-9]{2,3}(-[A-Za-z0-9]{1,6}){0,3}\s+[-:|]\s+/, "").replace(/^\s*([A-Za-z]{2,3}(-[A-Za-z0-9]{1,6}){0,3}|4K|UHD)\s*[-:|]\s*/, "")
        .replace(/[\(\[]\s*(19|20)\d{2}\s*[\)\]]|\b(19|20)\d{2}\b\s*$|\b(4K|UHD|FHD|HD|HEVC|MULTI|DUAL|AR|SUBS?)\b/gi, " ").toLowerCase().replace(/\u0131/g, "i"); try { n = n.normalize("NFD"); } catch (e) { }
      return n.replace(/[\u0300-\u036f\u064b-\u0655\u0640]/g, "").replace(/[\u0623\u0625\u0622]/g, "\u0627").replace(/\u0649/g, "\u064a").replace(/\u0629/g, "\u0647").replace(/[^a-z0-9\u0600-\u06ff]+/g, "");
    },
    keys: function (x) { var me = this, a = []; [x.title, x.original, x.ar].forEach(function (n) { n = me.key(n); if (n.length > 1 && a.indexOf(n) < 0) a.push(n); }); return a; },
    year: function (n, y) { var m = /[\(\[]\s*((?:19|20)\d{2})\s*[\)\]]|\b((?:19|20)\d{2})\s*$/.exec(n || "") || /((?:19|20)\d{2})/.exec(y || ""); return m ? Number(m[1] || m[2]) : 0; },
    /** the playlist's name for people: "AR - AR - Dune (2021)", "Tulsa King_sub", "Lenore - 2026", "Eshref Tek (E\u015Fref Tek) (2026) (TR)" say only the title.
     *  The year goes when it stands apart from the name, or is the one the playlist gives (Blade Runner 2049 keeps its own) */
    neat: function (n, y) {
      var a = title(title(String(n || ""))).replace(/[_\-]\s*(?:sub|dub)(?:s|bed)?\b/gi, " ").replace(/(^|[\s_])(?:4K|8K|UHD|FHD|HD|HEVC)(?=$|[\s_])/gi, "$1 ").replace(/^[\s+*\u2022_\-]+/, "").replace(/\s{2,}/g, " ").replace(/\s*\([A-Z]{2}\)\s*$/, ""), m;
      m = /^(.*\S)\s*[-\u2013]?\s*[\(\[]\s*(?:19|20)\d{2}\s*[\)\]]\s*(?:[A-Z]{2})?\s*$/.exec(a) || /^(.*\S)\s*[-\u2013]\s*(?:19|20)\d{2}\s*(?:[A-Z]{2})?\s*$/.exec(a); if (!m && y) { m = /^(.*\S)\s+((?:19|20)\d{2})\s*$/.exec(a); if (m && Number(m[2]) !== Number(y)) m = null; }
      a = (m ? m[1] : a).replace(/\s*[\(\[](?:19|20)\d{2}[\)\]]\s*(?=\S)/, "  \u00B7  ").replace(/^(.{3,}?)\s*\([^()]{3,}\)\s*$/, "$1").replace(/[\s\-\u2013_:|]+$/, ""); return a || title(n);
    },
    /** one side of the playlist, from the TV's own copies of the groups the viewer sees (no locked ones, none for adults): cb(its titles, how many groups are not here yet) */
    side: function (ser, lists, pl, cb) {
      var me = this, b = Lib.base(ser), kind = ser ? "series" : "movie", t = LS.obj("vt_" + b, {}), want = {}, by = {}, seen = {}, news = [], out = [], has = {}, i = 0, miss = 0, all, a;
      all = Arr.vod(ser, V.cats[b] || LS.obj("vc_" + b, null) || []).filter(function (c) { return !Pin.vod(c) && !/XXX|ADULT|\+\s*18|18\s*\+/i.test(c.name); });
      a = all.filter(function (c) { return !!Number(t[c.id]); }); miss = all.length ? all.length - a.length : 1;
      lists.forEach(function (l) { l.items.forEach(function (x) { if (x.kind === kind) x.k.forEach(function (k) { want[k] = 1; }); }); });
      function add(l, r, x) {
        var f = x && Number(x.rating) || Number(r.r) || 0, n = ""; if (x) [x.title, x.original, x.ar].forEach(function (v) { if (!n && v && me.key(v) === r.k) n = v; });   // the world's own spelling of the name the playlist uses
        has["i" + r.id] = has["k" + r.k] = 1; out.push({ l: l, n: n || me.neat(r.n, r.y), p: r.p, b: x && x.poster || "", w: x && x.backdrop || "", r: f >= 5 && f < 9.7 ? f.toFixed(1) : "", y: r.y || x && x.year || "", s: ser ? 1 : 0 });   // (a 10 or a 1 is one vote, not a rating)
      }
      function is(r) { return !has["i" + r.id] && !(r.k && has["k" + r.k]); }
      /** the playlist's title for one of the world's: of several with that name the one of its year, never one of another year */
      function hit(x) { var best = null, y = Number(x.year) || 0; x.k.forEach(function (k) { (by[k] || []).forEach(function (r) { var d = y && r.y ? Math.abs(y - r.y) : .5; if (d <= 1 && (!best || d < best.d)) best = { d: d, r: r }; }); }); return best && best.r; }
      (function next() {
        if (pn() !== pl) { cb(null); return; } var c = a[i++];
        if (!c) {
          var n, top; lists.forEach(function (l) { var m = 0; l.items.forEach(function (x) { if (m > 13 || x.kind !== kind) return; var r = hit(x); if (r && is(r)) { add(String(l.name), r, x); m++; } }); });
          news.sort(function (x, y) { return y.at - x.at; }); news = news.slice(0, 600); n = 0; [new Date().getFullYear() - 1, 0].forEach(function (from) { news.forEach(function (r) { if (n < 14 && is(r) && (!r.y || r.y >= from)) { add(ser ? "New in series" : "New in movies", r); n++; } }); });   // this year's and last year's first, then what else came in lately
          top = news.filter(function (r) { var f = Number(r.r) || 0; return f >= 7.5 && f < 9.7; }).sort(function (x, y) { return y.r - x.r; }); n = 0; top.forEach(function (r) { if (n < 8 && is(r)) { add(ser ? "Top rated series" : "Top rated movies", r); n++; } });
          cb(out, miss); return;
        }
        DB.get("vl_" + b + "/" + c.id, function (s) {
          pieces([[s && s !== "-" ? s.split("\n") : [], function (l, j) {
            var p = l.split("\t"), k, r; if (seen[p[0]] || !/^https?:/.test(p[2] || "")) return; seen[p[0]] = 1; k = me.key(p[1]); if (j > 99 && !want[k]) return;
            r = { id: p[0], n: p[1], p: p[2], at: Number(p[3]) || 0, r: p[5], y: me.year(p[1], p[6]), k: k }; if (j < 100) news.push(r); if (want[k]) (by[k] = by[k] || []).push(r);
          }]], function () { next(); });
        });
      })();
    },
    make: function (of, cb) {
      var me = this, pl = pn();
      function go(v) { var l = (v && v.lists || []).filter(function (y) { return y.items && y.items.length; }), all = []; l.forEach(function (y) { all = all.concat(y.items); }); pieces([[all, function (x) { x.k = me.keys(x); }]], function () { both(l); }); }
      function both(l) { me.side(false, l, pl, function (a, m) { if (!a) { cb(); return; } me.side(true, l, pl, function (b, n) { if (!b) { cb(); return; } var o = { t: Date.now(), miss: m + n + (l.length ? 0 : 1), l: a.concat(b) }; if (o.l.length > 5) DB.set("reel_" + of, o); if (me.of === of) me.o = o; cb(); }); }); }
      req("GET", RAW + "trending.json?t=" + Math.floor(Date.now() / 10800000), null, go, function () { go(null); }, 30000);
    },
    look: function () {
      var me = this, now = Date.now(), up = cur === "reel", of, q;
      if (!up && (cur !== "home" || WL.on || D.hidden || menuOn() || Rem.on || Pin.up || !st.pl || !st.groups || !sw("showcase") || Who.kid() || S.ask.classList.contains("on"))) { me.from = now; return; }
      q = now - Math.max(me.from, keyAt); if (!up && (q < me.WAIT / 3 || now < me.no)) return; of = pn() + (LS.me ? "_" + LS.me : "");
      if (me.of !== of) { me.of = of; me.o = null; me.rest = 0; me.gap = 240000; DB.get("reel_" + of, function (o) { if (me.of === of) me.o = o && o.l ? o : { t: 0, miss: 1, l: [] }; }); return; } if (!me.o) return;
      // the first time only some of the groups are on the TV yet: made again a few minutes later, then more and more seldom
      if (!me.busy && now > me.rest && (me.o.l.length < 6 || now - me.o.t > (me.o.miss ? me.gap : me.KEEP))) { me.busy = 1; if (me.o.l.length > 5) me.gap = Math.min(me.gap * 3, me.KEEP); me.make(of, function () { me.busy = 0; me.q = []; me.rest = Date.now() + 15000; }); }
      if (!up && q >= me.WAIT && me.o.l.length > 5 && !me.near) me.start();
    },
    live: function () { return this.o.l.filter(function (x) { return !x.dead; }); },
    mix: function () { var a = this.live(), i, j, x, e = this.last; for (i = a.length - 1; i > 0; i--) { j = Math.floor(Math.random() * (i + 1)); x = a[i]; a[i] = a[j]; a[j] = x; } if (e && a[0].n === e.n) a.push(a.shift()); this.q = a; },
    start: function () {
      var me = this, run = ++me.run, from = Math.max(me.from, keyAt); me.near = 1; me.fails = 0; me.mix();
      if (!me.two.length) [0, 1].forEach(function () { var e = el("div", "rl", S["s-reel"]); e.wi = el("img", "wi", e); el("div", "sh", e); e.po = el("img", "po", e); var t = el("div", "tx", e); el("div", "br", t, "SAUDI.TV"); e.lb = el("div", "lb", t); e.nm = el("div", "nm", t); e.nm.setAttribute("dir", "auto"); e.nm.setAttribute("data-raw", "1"); e.mt = el("div", "mt", t); e.mt.setAttribute("data-raw", "1"); me.two.push(e); });
      me.next(run, function () { me.near = 0; if (cur !== "home" || Math.max(me.from, keyAt) !== from || menuOn() || Rem.on) { me.off(); return; } show("reel"); Player.awake(true); me.swap(run); });
    },
    /** the next title into the layer that is not seen; cb when its poster has come. One whose poster does not come is passed over */
    next: function (run, cb) {
      var me = this, e = me.two[me.k ^ 1], x, over = 0, t, l, u, w; if (!me.q.length) me.mix(); x = me.last = me.q.shift();
      function end(ok) { if (over || run !== me.run) return; over = 1; clearTimeout(t); e.po.onload = e.po.onerror = null; if (ok) { me.fails = 0; cb(); return; } x.dead = 1; if (++me.fails < 40 && me.live().length > 3) me.next(run, cb); else { me.no = Date.now() + 300000; me.of = ""; if (cur === "reel") home(); else me.off(); } }
      l = tr(x.l); e.lb.textContent = l; on(e.lb, "ar", /[\u0600-\u06FF]/.test(l)); e.nm.textContent = x.n; on(e.nm, "long", x.n.length > 44);
      e.mt.textContent = (x.r ? "\u2605 " + x.r + "     " : "") + (x.y ? x.y + "     " : "") + (x.s ? AR.on ? "\u0645\u0633\u0644\u0633\u0644" : "Series" : tr("Movie"));
      // its wide picture far behind; for a title without one the colors of its poster: the smallest one there is, drawn over the whole screen
      w = x.w || (/\/t\/p\//.test(x.p) ? Pix.at(x.p, "w92") : ""); on(e.wi, "on", false); on(e.wi, "far", false); e.wi.removeAttribute("src"); e.wi.onload = function () { on(e.wi, x.w ? "on" : "far", true); }; if (w && w !== x.p) e.wi.src = w;
      // the playlist's poster as large as it is needed, then its own link, then the world's poster for the same title
      u = [Pix.at(x.p, "w600_and_h900_bestv2"), x.p, x.b ? Pix.at(x.b, "w600_and_h900_bestv2") : ""].filter(function (v, i, a) { return v && a.indexOf(v) === i; }); e.po.onload = function () { end(true); }; e.po.onerror = function () { var v = u.shift(); if (v) e.po.src = v; else end(false); }; t = setTimeout(function () { end(false); }, 12000); e.po.onerror();
    },
    swap: function (run) {
      var me = this, a = me.two[me.k], b = me.two[me.k ^ 1], due = Date.now() + me.EACH; if (cur !== "reel" || run !== me.run) return; on(b, "on", true); on(a, "on", false); me.k ^= 1;
      clearTimeout(me.t); me.t = setTimeout(function () { me.next(run, function () { me.t = setTimeout(function () { me.swap(run); }, Math.max(0, due - Date.now())); }); }, Math.min(1500, me.EACH / 3));
    },
    off: function () { var me = this; me.run++; me.near = 0; clearTimeout(me.t); me.from = Date.now(); Player.awake(false); me.two.forEach(function (e) { on(e, "on", false); e.po.onload = e.po.onerror = e.wi.onload = null; e.po.removeAttribute("src"); e.wi.removeAttribute("src"); on(e.wi, "on", false); on(e.wi, "far", false); }); }
  };
  setInterval(function () { Reel.look(); }, 2000);

  // ------------------------------------------------------------------ the remote
  var KEYS = { 37: "left", 38: "up", 39: "right", 40: "down", 13: "ok", 10009: "back", 27: "back", 8: "back", 10182: "exit", 415: "play", 19: "pause", 10252: "playpause", 179: "playpause", 413: "stop", 417: "ff", 412: "rew", 427: "chup", 428: "chdown", 33: "chup", 34: "chdown", 10073: "list", 457: "info", 403: "red", 404: "green", 405: "yellow", 406: "blue", 10225: "search", 10135: "tools", 10133: "tools", 10190: "prev" };
  function go(k, n) {
    keyAt = Date.now(); if (WL.on) { keyWelcome(); return; } if (Fly.land) Fly.off();
    if (Rem.on) { if (k) Rem.key(k); return; } if (Pin.up) { Pin.key(k, n); return; }
    if (menuOn()) { if (k) keyMenu(k); return; }
    if (cur === "reel") { home(); return; }
    if (cur === "home") keyHome(k); else if (cur === "live") keyLive(k, n); else if (cur === "vod") keyVod(k); else if (cur === "info") keyInfo(k); else if (cur === "film") keyFilm(k); else if (cur === "set") keySet(k); else if (cur === "arr") keyArr(k); else if (cur === "gd") keyGuide(k); else if (cur === "find") keyFind(k); else if (cur === "sp") keyMatches(k); else if (cur === "two") keyTwo(k); else if (cur === "who") keyWho(k);
    else if (cur === "setup" && (k === "back" || k === "exit")) bye(k === "exit"); else if (cur === "setup" && k === "ok") activate();
  }
  var okAt = 0, okT = 0;
  function keys() {
    ["ChannelUp", "ChannelDown", "ChannelList", "MediaPlay", "MediaPause", "MediaPlayPause", "MediaStop", "MediaFastForward", "MediaRewind", "ColorF0Red", "ColorF1Green", "ColorF2Yellow", "ColorF3Blue", "Info", "Search", "Tools", "PreviousChannel", "0", "1", "2", "3", "4", "5", "6", "7", "8", "9"].forEach(function (k) { try { W.tizen.tvinputdevice.registerKey(k); } catch (e) { } });
    D.addEventListener("keydown", function (e) {
      var c = e.keyCode, k = KEYS[c];
      if (S.ask && S.ask.classList.contains("on")) {   // typing: the TV's own keyboard has the keys; Done, Cancel and Back come here
        if (c === 13 || c === 65376) { e.preventDefault(); askOff(true); } else if (c === 65385 || c === 10009 || c === 27) { e.preventDefault(); askOff(false); }
        return;
      }
      if (k) e.preventDefault();
      if (k === "ok") { if (okAt) return; okAt = Date.now(); okT = setTimeout(function () { okT = 0; go("hold"); }, 650); return; }
      if (k) go(k); else if (c >= 48 && c <= 57) go(null, c - 48); else if (c >= 96 && c <= 105) go(null, c - 96);
    });
    D.addEventListener("keyup", function (e) { var u = KEYS[e.keyCode]; if (cur === "film" && (u === "left" || u === "right")) let_go(); if (e.keyCode !== 13) return; var w = okT; clearTimeout(okT); okT = 0; if (okAt && w) { okAt = 0; go("ok"); } okAt = 0; });
    // the TV went to another app or to standby: the picture stops, and comes back with the app
    D.addEventListener("visibilitychange", function () {
      if (D.hidden) { if (cur === "reel") home(); L.hid = Date.now(); if (WL.v) { WL.p = 0; filmOff(); still(); } L.was = cur === "live" && L.playing && Player.state() !== "none"; if (cur === "film" && F.ok) save(); if (cur === "two") MV.halt(); Player.stop(); post("/api/ping", { code: code(), off: true }); }
      else {
        activate();
        // (owner, 28 Dec 2026: "always show the welcome when he leaves and opens it again"): back in the app is like opening
        // it. Only a moment's absence (the TV's own menu passing over it) goes on where it was
        if (cur === "setup" || !st.lists.length) return; Pin.open = false; Pin.off();
        if (Date.now() - L.hid < 1500) { if (cur === "live" && L.was && L.playing) playLive(L.playing); else if (cur === "film" && F.x) film(F.x, F.last || at(F.x.k), true); else if (cur === "two") MV.wake(); return; }
        menuOff(); askOff(false); clearTimeout(jumpT); F.to = null; fnote(""); if (Arr.dirty) again(); L.playing = null; home();
        opens();
      }
    });
    // a pointer (Samsung's air remote, a mouse): a click is OK on what it points at
    D.addEventListener("click", function (e) {
      if (WL.on) { keyWelcome(); return; } if (cur === "reel" && !Rem.on && !menuOn()) { go("ok"); return; }
      var n = e.target; while (n && n !== D) {
        if (n.className && String(n.className).indexOf("rt") === 0 && O.on) { O.k = Number(n.getAttribute("data-k")); go("ok"); return; }
        if (n.getAttribute && cur === "find" && !menuOn()) { if (n === S.fdq) { fdAsk(); return; } if (n.getAttribute("data-f")) { var fd = n.getAttribute("data-f").split(","); FD.r = Number(fd[0]); FD.rows[FD.r].sel = Number(fd[1]); fdDraw(); go("ok"); return; } }
        if (n.getAttribute && cur === "info" && !menuOn()) { if (n.getAttribute("data-b")) { I.zone = "btn"; I.b = Number(n.getAttribute("data-b")); buttons(); go("ok"); return; } if (n.getAttribute("data-r")) { I.zone = "eps"; I.s = Number(n.getAttribute("data-r")); I.k[I.seas[I.s]] = Number(n.getAttribute("data-k")); rowsDraw(); go("ok"); return; } }
        if (n.getAttribute && cur === "film" && !menuOn()) { if (n === S.fbar && Player.dur()) { F.to = clamp((e.clientX - 96) / 1728, 0, 1) * Player.dur(); commit(); barOn(); return; } if (n === S.fcard) { go("ok"); return; } }
        if (n.getAttribute && cur === "who" && !menuOn() && n.getAttribute("data-w")) { Who.k = Number(n.getAttribute("data-w")); drawWho(); go("ok"); return; } if (n === S.hme && cur === "home") { openWho(home); return; }
        if (n.className && String(n.className).indexOf("tile") >= 0) { H.r = Number(n.getAttribute("data-r")); H.c = Number(n.getAttribute("data-c")); litHome(); go("ok"); return; }
        var l = [[M.list, menuOn()], [Y.list, cur === "film" && F.tray], [SP.list, cur === "sp"], [L.list, cur === "live"], [V.cl, cur === "vod"], [Z.nav, cur === "set"], [Z.list, cur === "set"], [X.gl, cur === "arr"], [X.cl, cur === "arr"]];
        for (var i = 0; i < l.length; i++) if (l[i][0] && l[i][1]) { var q = l[i][0].r.indexOf(n); if (q >= 0) { var s = l[i][0].top + q; if (s < l[i][0].items.length) { if (l[i][0] === V.cl) { V.focus = "cats"; V.cl.focus = true; } if (cur === "set") { Z.zone = l[i][0] === Z.nav ? "nav" : "rows"; Z.nav.focus = l[i][0] === Z.nav; Z.list.focus = !Z.nav.focus; } l[i][0].sel = s; l[i][0].fit(); if (l[i][0] === L.list) settle(); if (l[i][0] === Z.nav) { section(); Z.nav.draw(); return; } if (cur === "set") Z.nav.draw(); if (cur === "arr") { if (X.mv) return; xZone(l[i][0] === X.gl ? "g" : "c"); } go("ok"); } return; } }
        if (cur === "arr" && n.parentNode === S.xtabs) { X.z = "tabs"; X.tb = Number(n.getAttribute("data-i")); if (X.tb < 3) { X.z = "g"; xTab(X.tb); } else if (X.tb === 3) xToHidden(); else { xTabs(); xReset(); } return; }
        if (cur === "vod" && n === S.vsort) { V.focus = "sort"; V.cl.focus = false; V.cl.draw(); drawGrid(); go("ok"); return; }
        q = (cols() === 3 ? V.wd || [] : V.cells).indexOf(n); if (cur === "vod" && q >= 0) { q = (function () { var C = cols(), R = C === 3 ? 4 : 3, i, k; for (i = 0; i < C * R; i++) { k = V.top * C + i; if (Math.floor(k / C) % R * C + k % C === q) return i; } return 0; })(); V.focus = "grid"; V.cl.focus = false; V.sel = V.top * cols() + q; V.cl.draw(); drawGrid(); go("ok"); return; }
        n = n.parentNode;
      }
      if (cur === "live" && !menuOn() && L.playing) go("ok");
    });
  }

  // ------------------------------------------------------------------ start
  W.onerror = function (m, f, l) { try { var k = "err_" + m + l; if (!LS.get(k)) { LS.set(k, "1"); post("/api/health", { code: code(), kind: "crash", ver: "samsung " + VER, info: (tv.model || "") + " Tizen " + tv.v + "\n" + m + " @" + l }); } } catch (e) { } };
  function start() {
    who(); build(); AR.start(); moveOld(); Who.start(); H24 = LS.get("set_h24") === "1"; on(D.body, "lite", Fly.lite()); subLook(); Player.mode(Number(LS.get("resize")) || 0); keys(); clocks(); var b = D.getElementById("boot"); if (b) b.parentNode.removeChild(b);
    var k = LS.obj("lists", null);   // opens at once with what this TV had, and asks the site behind it
    if (k && k.l && k.l.length) { st.lists = k.l; st.name = k.n || ""; st.who = k.w || ""; st.ends = k.e || 0; pick(); home(); if (LS.get("skipwel")) { LS.del("skipwel"); load(function () { homeNow(); }, function () { }); } else if (!opens()) load(function () { }, function () { }); }
    else setup("Connecting\u2026");
    activate(); if (st.lists.length) post("/api/ping", { code: code(), off: false });
    W.SAUDI_OK = 1;   // the app keeps this copy (samsung/boot.js takes its own one when this did not come)
  }
  if (T.expose) T.expose({ Reel: Reel, Old: Old, flip: flip, openEgp: openEgp, openGuide: openGuide, Phone: Phone, ask: ask, AR: AR, tr: tr, Who: Who, kidGroup: kidGroup, kidChan: kidChan, openWho: openWho, LS: LS, RS: RS, groupsNow: groupsNow, openGroups: openGroups, MV: MV, Why: Why, GD: GD, FD: FD, Rem: Rem, Pin: Pin, Slow: Slow, Keep: Keep, Days: Days, Sleep: Sleep, qualities: qualities, tune: tune, gdAt: gdAt, openFind: openFind, openSet: openSet, Stall: Stall, Lib: Lib, filmMenu: filmMenu, SP: SP, spChannels: spChannels, baseIndex: baseIndex, matchesOf: matchesOf, pacific: pacific, drawGrid: drawGrid, relist: relist, grab: function () { return F.scrub; }, Pix: Pix, M: M, Y: Y, done: done, at: at, rowsDraw: rowsDraw, openVod: openVod, home: home, tidyUp: tidyUp, WL: WL, O: O, E: E, hist: hist, Arr: Arr, X: X, Fresh: Fresh, DB: DB, Sync: Sync, B: B, Z: Z, places: places, favs: favs, st: st, Zap: Zap, H: H, liveUrls: liveUrls, L: L, V: V, I: I, F: F, G: G, Player: Player, nice: nice, flat: flat, sha: sha, cur: function () { return cur; } });
  if (D.body) start(); else D.addEventListener("DOMContentLoaded", start);
})();
