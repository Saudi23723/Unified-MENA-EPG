/* SAUDI.TV on Samsung TVs (owner, 27 Dec 2026). It runs inside the installed app (samsung/index.html). The app takes the
 * newest copy of this file from our site (/tv/samsung.js) each time it opens, and falls back to the copy packed in it, so
 * a change here reaches the TVs without installing the app again.
 * Old sets run a 2016 browser engine: ES5 only (no let / arrow / Promise / fetch), no CSS grid, no flex gap, no variables. */
(function () {
  "use strict";
  if (window.SAUDI_ON) return;
  window.SAUDI_ON = 1;
  var VER = "1.1", W = window, D = document, T = W.SAUDI_TEST || {};
  var SITE = T.site || "https://saudi1.1saifsaudi.workers.dev";
  var RAW = T.raw || "https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/main/";
  var DATA = T.data || "https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/xtream-data/";
  var EMO = T.emo || "https://cdn.jsdelivr.net/npm/@discordapp/twemoji@17.0.3/dist/svg/";
  var UA = "Lavf/60.3.100";   // the name the Android app gives itself (some providers answer only known players)

  // ------------------------------------------------------------------ small helpers
  var LS = {
    get: function (k) { try { return localStorage.getItem(k); } catch (e) { return null; } },
    set: function (k, v) { try { localStorage.setItem(k, v); } catch (e) { } },
    del: function (k) { try { localStorage.removeItem(k); } catch (e) { } },
    obj: function (k, d) { try { return JSON.parse(localStorage.getItem(k)) || d; } catch (e) { return d; } }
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
  function clamp(v, a, b) { return v < a ? a : v > b ? b : v; }
  function two(n) { return (n < 10 ? "0" : "") + n; }
  function hm(sec) { var d = new Date(sec * 1000), h = d.getHours(); return (h % 12 || 12) + ":" + two(d.getMinutes()); }
  function hma(sec) { return hm(sec) + (new Date(sec * 1000).getHours() < 12 ? " AM" : " PM"); }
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
    // home
    "#s-home .brand{position:absolute;left:128px;top:56px;font-size:58px}#hello{position:absolute;left:128px;top:136px;font-size:30px;color:#8B95A9}",
    "#hclock{position:absolute;right:128px;top:44px;font-size:76px;font-weight:300}#hdate{position:absolute;right:128px;top:138px;font-size:28px;color:#8B95A9}",
    ".tile{position:absolute;background:#16284A;border:2px solid rgba(255,255,255,.12);border-radius:36px;text-align:center;overflow:hidden}",
    ".tile svg{fill:#fff;display:block;margin:0 auto}.tile .t{font-weight:700}.tile.sel{background:#F4F6FB;color:#0D1A30;border-color:#F4F6FB}.tile.sel svg{fill:#0D1A30}",
    ".tile .sub{color:rgba(255,255,255,.7);font-size:24px;height:32px;padding:0 20px;overflow:hidden;white-space:nowrap;text-overflow:ellipsis}.tile.sel .sub{color:#46546E}",
    "#hfoot{position:absolute;left:128px;bottom:34px;font-size:24px;color:#5E6880}",
    // lists
    ".row{position:absolute;left:0;width:100%;height:100px;background:#16284A;border-radius:8px;overflow:hidden}",
    ".row.act{background:#21406E;box-shadow:inset 0 0 0 4px #F2C230}.row.sel{background:#F2C230;color:#0D1A30;box-shadow:none}",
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
    "#pmsg,#fmsg{position:absolute;text-align:center;font-size:32px;color:#fff}#pmsg{left:852px;top:370px;width:1032px;padding:0 60px}#fmsg{left:360px;top:480px;width:1200px;font-size:40px}#pmsg span,#fmsg span{background:rgba(0,0,0,.72);border-radius:14px;padding:16px 28px;display:inline-block}",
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
    "#vhead{position:absolute;left:60px;top:36px;line-height:88px;font-size:38px;font-weight:700}#vname{position:absolute;left:560px;top:36px;width:1000px;line-height:88px;font-size:34px;color:#9AA3B5;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}#vclock{position:absolute;right:36px;top:36px;line-height:88px;font-size:38px;font-weight:700}",
    "#gbox{position:absolute;left:548px;top:112px;width:1372px;height:968px;overflow:hidden}",
    ".po{position:absolute;width:204px;height:376px}.po .pi{position:absolute;left:0;top:0;width:204px;height:306px;border-radius:12px;background:#16284A;overflow:hidden}.po .pi img{width:204px;height:306px;object-fit:cover;position:absolute;left:0;top:0}.po .pt{position:absolute;left:0;top:314px;width:204px;font-size:23px;line-height:28px;height:56px;overflow:hidden;color:#C9D2E3;text-align:center}",
    ".po .pn{position:absolute;left:8px;right:8px;top:60px;font-size:26px;line-height:32px;text-align:center;font-weight:700;color:#7F90AE;max-height:192px;overflow:hidden}.po.sel .pi{box-shadow:0 0 0 6px #F2C230}.po.sel .pt{color:#F2C230;font-weight:700}.po .rb{position:absolute;left:0;bottom:0;height:8px;background:#FFB020}.po .wd{position:absolute;right:10px;top:10px;width:40px;height:40px;line-height:40px;border-radius:20px;background:#00D68F;color:#0B0E14;text-align:center;font-weight:700;font-size:26px}",
    "#vmsg{position:absolute;left:560px;top:470px;width:1324px;text-align:center;font-size:32px;color:#9AA3B5}",
    // one title
    "#ipost{position:absolute;left:96px;top:140px;width:420px;height:630px;border-radius:18px;background:#16284A;overflow:hidden}#ipost img{width:420px;height:630px;object-fit:cover}",
    "#ititle{position:absolute;left:576px;top:132px;width:1248px;font-size:58px;line-height:70px;max-height:140px;overflow:hidden;font-weight:700}#imeta{position:absolute;left:576px;top:284px;width:1248px;font-size:28px;color:#9FB0CC;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}#iplot{position:absolute;left:576px;top:336px;width:1248px;font-size:28px;line-height:42px;max-height:210px;overflow:hidden;color:#D5DCEA}",
    ".btn{position:absolute;height:84px;line-height:80px;padding:0 38px;border-radius:16px;background:#16284A;border:2px solid rgba(255,255,255,.12);font-size:30px;font-weight:700;white-space:nowrap}.btn.sel{background:#F4F6FB;color:#0D1A30}.btn.act{box-shadow:inset 0 0 0 4px #F2C230}",
    "#ibtn{position:absolute;left:576px;top:580px;width:1300px;height:90px}#iseas{position:absolute;left:576px;top:580px;width:1300px;height:84px;overflow:hidden}#ieps{position:absolute;left:576px;top:684px;width:1248px;height:396px;overflow:hidden}#ieps .row{height:88px}#ieps .row .nm{left:24px;right:200px;top:12px;font-size:28px;line-height:38px;height:38px}#ieps .row .pg{left:24px;right:200px;top:48px}#ieps .row .no{top:24px}",
    // side panel, question, short notes
    "#menu{position:absolute;right:0;top:0;width:640px;height:1080px;background:rgba(10,15,26,.97);visibility:hidden}#menu.on{visibility:visible}#menu h2{position:absolute;left:48px;right:48px;top:56px;margin:0;font-size:40px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}#menu .in{position:absolute;left:32px;top:150px;width:576px;height:880px;overflow:hidden}#menu .row{height:84px;background:transparent}#menu .row.act{box-shadow:none}#menu .row.sel{background:#F2F4F8}#menu .row .nm{left:28px;right:80px;top:20px;font-size:30px;font-weight:400}#menu .row .pg{display:none}#menu .row .no{display:none}#menu .row.act .nm:after{content:'  \\2713';color:#00D68F}",
    "#ask{position:absolute;left:0;top:0;width:1920px;height:1080px;background:rgba(4,8,16,.86);visibility:hidden}#ask.on{visibility:visible}#ask p{position:absolute;left:360px;top:180px;width:1200px;margin:0;font-size:40px;font-weight:700}#ask input{position:absolute;left:360px;top:250px;width:1200px;height:96px;border:0;border-radius:16px;background:#F2F4F8;color:#0B0E14;font-size:42px;padding:0 32px}",
    "#toast{position:absolute;left:360px;bottom:20px;width:1200px;text-align:center;visibility:hidden}#toast span{display:inline-block;background:#1D2638;border-radius:18px;padding:14px 34px;font-size:29px;border:2px solid rgba(255,255,255,.14)}"
  ].join("\n");

  // ------------------------------------------------------------------ the page
  var root, S = {}, cur = "";
  function build() {
    var s = el("style"); s.textContent = CSS; D.head.appendChild(s);
    root = D.getElementById("app") || el("div", "", D.body); root.innerHTML = "";
    var h = "";
    h += '<div class="scr night" id="s-setup"><div class="brand">SAUDI<b>.TV</b></div><div class="say">Give this code to your provider</div><div class="code" id="code"></div><div class="st" id="setst"></div><div class="foot" id="setfoot"></div></div>';
    h += '<div class="scr night" id="s-home"><div class="brand">SAUDI<b>.TV</b></div><div id="hello"></div><div id="hclock"></div><div id="hdate"></div><div id="tiles"></div><div id="hfoot"></div></div>';
    // the live screen has no background where the picture is: the TV shows its video under the page
    h += '<div class="scr" id="s-live"><div class="side"><div class="bgc" style="left:0;top:0;width:852px;height:1080px"></div><div class="bgc" style="left:852px;top:0;width:1068px;height:124px"></div><div class="bgc" style="left:1884px;top:124px;width:36px;height:580px"></div><div class="bgc" style="left:852px;top:704px;width:1068px;height:376px"></div>' +
      '<div id="rhint">\u25C4 Groups &nbsp;&nbsp; OK Play / Full screen &nbsp;&nbsp; Hold OK \u2605 Favorite</div><div id="rclock"></div><div id="rname"></div><div id="rprog"></div><div id="pmsg"></div></div>' +
      '<div id="left"><div id="lhead"></div><div id="lcount"></div><div id="lbox"></div></div><div id="num"></div></div>';
    h += '<div class="scr navy" id="s-vod"><div id="vhead"></div><div id="vname"></div><div id="vclock"></div><div id="cbox"></div><div id="gbox"></div><div id="vmsg"></div></div>';
    h += '<div class="scr night" id="s-info"><div id="ipost"></div><div id="ititle"></div><div id="imeta"></div><div id="iplot"></div><div id="ibtn"></div><div id="iseas"></div><div id="ieps"></div></div>';
    h += '<div class="scr" id="s-film"></div>';
    h += '<div id="osd"><div class="lg"></div><div class="n1"></div><div class="n2"></div><div class="bar"><i></i></div><div class="n3"></div><div class="ck"></div><div class="qk"></div></div><div id="fmsg"></div>';
    h += '<div id="menu"><h2></h2><div class="in"></div></div><div id="ask"><p></p><input type="text" autocomplete="off" spellcheck="false"></div><div id="toast"></div>';
    root.innerHTML = h;
    var a = root.querySelectorAll("[id]"); for (var i = 0; i < a.length; i++) S[a[i].id] = a[i];
  }
  function show(n) { cur = n; var a = root.querySelectorAll(".scr"); for (var i = 0; i < a.length; i++) on(a[i], "on", a[i].id === "s-" + n); }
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
    if (c.logo && !st.generic[c.logo]) { l.tx.style.display = "none"; l.img.style.display = ""; l.img.src = c.logo; }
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
  var actT = 0, tries = 0;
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
      var was = JSON.stringify(st.lists);
      st.lists = o.playlists && o.playlists.length ? o.playlists : [{ name: "", server: o.server, user: o.user, pass: o.pass }];
      st.name = o.welcome || o.name || "";
      LS.set("lists", JSON.stringify({ l: st.lists, n: st.name }));
      pick(); if (was !== JSON.stringify(st.lists)) st.groups = null;
      if (cur === "setup" || !cur) home(); else if (cur === "home") drawHome();
      if (then) then(true);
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

  // ------------------------------------------------------------------ the channels, in the same order as on Android
  var loading = null;
  function load(ok, bad) {
    if (st.groups) { ok(); return; }
    if (loading) { loading.push([ok, bad]); return; }
    loading = [[ok, bad]];
    var p = st.pl, left = 4, R = {}, dir = RAW + "xtream/" + encodeURIComponent(p.name) + "/";
    function done() {
      if (--left) return;
      var l = loading; loading = null; var good = false, i;
      if (p !== st.pl) { for (i = 0; i < l.length; i++) load(l[i][0], l[i][1]); return; }
      if (R.c && R.s && R.s.length) { try { arrange(R.c, R.s, R.d, R.h); good = st.groups && st.groups.length > 0; } catch (e) { R.e = "list: " + e.message; st.groups = null; } }
      for (i = 0; i < l.length; i++) if (good) l[i][0](); else if (l[i][1]) l[i][1](R.e || "no channels");
    }
    function own(action, file, k) {
      function raw(why) { if (!p.name) { R.e = why; done(); return; } get(dir + file, function (v) { R[k] = v; done(); }, function (e) { R.e = why || e; done(); }, 40000); }
      get(api(action), function (v) { if (v && v.length) { R[k] = v; done(); } else raw("empty list"); }, raw, 40000);
    }
    own("get_live_categories", "live_categories.json", "c"); own("get_live_streams", "live_streams.json", "s");
    if (p.name) { get(dir + "owner_arrange.json", function (v) { R.d = v; done(); }, done, 20000); get(dir + "hidden_live.json", function (v) { R.h = v; done(); }, done, 40000); } else { done(); done(); }
  }
  var EVENT = /^(?!.*24\/7).*(PPV|PAY PER VIEW|EVENT|PACKAGE|ESPN\+|TSN\+|SN\+|PEACOCK|PARAMOUNT|CUP GAMES|NFL SPORTS|\u1D18\u1D18\u1D20|\u1D07\u1D20\u1D07\u0274\u1D1B|NBA PASS|DAZN|STAN\b|SOCCER|\bNBA\b|\bNFL\b|\bNHL\b|\bMLB\b|\bNCAA|MAX ESPN|\bFLO\b|FLOSPORT)/i;
  function arrange(cats, streams, def, hid) {
    var map = {}, order = [], extras = [], all = [], ids = {}, dh = {}, i, j, k, g, x, c;
    def = def || {}; hid = hid || {};
    function set(a) { var o = {}; (a || []).forEach(function (v) { o[v] = 1; }); return o; }
    var dHid = set(def.hidden), dShow = set(def.shown), dEvery = set(def.everyone), dCh = set(def.hidden_channels), names = def.names || {};
    for (i = 0; i < cats.length; i++) {
      var id = String(cats[i].category_id), nm = String(cats[i].category_name || "").replace(/^\s+|\s+$/g, ""), ex = /^91\d\d$/.test(id);
      if (!id || map[id]) continue;
      g = { id: ex ? "px" + (hash(nm) >>> 0).toString(16) : id, name: nm, ch: [] }; map[id] = g; (ex ? extras : order).push(g);
    }
    for (i = 0; i < streams.length; i++) {
      x = streams[i]; k = Number(x.stream_id); if (!k || ids[k]) continue;
      g = map[x.category_id]; if (!g) { g = map[x.category_id] = { id: String(x.category_id), name: x.category_name || "Other", ch: [] }; order.push(g); }
      c = { id: k, num: Number(x.num) || all.length + 1, name: tidy(x.name), logo: x.stream_icon || "", g: g.id, url: "" };
      ids[k] = c; all.push(c); g.ch.push(c);
    }
    // event channels in the order of their slots, the group's own numbers given out again
    for (k in map) {
      g = map[k]; if (g.ch.length < 2 || !(g.id.indexOf("px") === 0 || EVENT.test(g.name))) continue;
      var slot = g.ch.map(function (v, n) { var m = /\d+/.exec(v.name); return { c: v, s: m ? Number(m[0]) : 1e12, i: n, k: !!m }; });
      if (slot.filter(function (v) { return v.k; }).length * 2 < slot.length) continue;
      var nums = g.ch.map(function (v) { return v.num; }).sort(function (a, b) { return a - b; });
      slot.sort(function (a, b) { return a.s - b.s || a.i - b.i; });
      g.ch = slot.map(function (v, n) { v.c.num = nums[n]; return v.c; });
    }
    // the provider's groups that come hidden: only those the owner shows to everyone
    var more = 0, hc = hid.cats || [], hs = hid.streams || [];
    for (i = 0; i < hc.length; i++) { x = String(hc[i].category_id); if (map[x]) continue; g = map[x] = { id: x, name: String(hc[i].category_name || ""), ch: [] }; dh[x] = 1; order.push(g); }
    for (i = 0; i < hs.length; i++) {
      x = hs[i]; k = Number(x.stream_id); more++; g = map[x.category_id]; if (!g || !k || ids[k]) continue;
      if (dh[g.id] && !dShow[g.id] && !dEvery[g.id]) continue;
      c = { id: k, num: all.length + more, name: tidy(x.name), logo: x.stream_icon || "", g: g.id, url: x.url || "" }; ids[k] = c; g.ch.push(c);
    }
    extras.forEach(function (e) { order.push(e); dh[e.id] = 1; });
    (hid.copies || []).forEach(function (v) { var a = ids[v.stream_id], b = map[v.category_id]; if (a && b && b.ch.indexOf(a) < 0) b.ch.splice(clamp((Number(v.pos) || 1) - 1, 0, b.ch.length), 0, a); });
    // the owner's order; a group he never moved keeps its place among the others
    function sort(a, o, key) {
      var pos = {}, known, n = 0; (o || []).forEach(function (v, q) { pos[v] = q; });
      known = a.filter(function (v) { return pos[key(v)] != null; }); if (!known.length) return a;
      known.sort(function (p, q) { return pos[key(p)] - pos[key(q)]; });
      return a.map(function (v) { return pos[key(v)] != null ? known[n++] : v; });
    }
    order = sort(order.filter(function (v) { return v.ch.length; }), def.order, function (v) { return v.id; });
    order = order.filter(function (v) { return !(dHid[v.id] || dh[v.id] && !dShow[v.id] && !dEvery[v.id]); });
    order.forEach(function (v) {
      var o = (def.channel_order || {})[v.id]; if (o) v.ch = sort(v.ch, o, function (q) { return String(q.id); });
      v.ch = v.ch.filter(function (q) { return !dCh[q.id]; }); if (names[v.id]) v.name = names[v.id];
    });
    order = order.filter(function (v) { return v.ch.length; });
    (hid.copies || []).forEach(function (v) {
      if (!v.before) return;
      order.forEach(function (o) {
        if (o.id !== String(v.category_id) || (def.channel_order || {})[o.id]) return;
        var a = -1, b = -1; o.ch.forEach(function (q, n) { if (q.id === Number(v.stream_id)) a = n; }); if (a < 0) return;
        var m = o.ch.splice(a, 1)[0]; o.ch.forEach(function (q, n) { if (q.id === Number(v.before)) b = n; }); o.ch.splice(b < 0 ? a : b, 0, m);
      });
    });
    // a picture that stands for many different channels is nobody's logo: those get the name tile
    var use = {}, gen = {};
    order.forEach(function (v) { v.ch.forEach(function (q) { if (!q.logo) return; var b = short(q.name).toLowerCase().replace(/[0-9]+/g, "").replace(/\s+/g, " "); (use[q.logo] = use[q.logo] || {})[b] = 1; }); });
    for (k in use) if (Object.keys(use[k]).length >= 3) gen[k] = 1;
    st.generic = gen; st.groups = order; st.all = all; st.byId = ids; st.cur = null;
  }
  function favs() { return LS.obj("fav_" + pn(), []); }
  function isFav(id) { return favs().indexOf(id) >= 0; }
  function flip(c) { var a = favs(), i = a.indexOf(c.id); if (i >= 0) a.splice(i, 1); else a.push(c.id); LS.set("fav_" + pn(), JSON.stringify(a)); toast(i >= 0 ? "Removed from Favorites" : "\u2605 Added to Favorites"); return i < 0; }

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
  function parse(v, c) {
    var a = (v && v.epg_listings) || [], t = Date.now() / 1000, out = [];
    for (var i = 0; i < a.length; i++) { var s = Number(a[i].start_timestamp), e = Number(a[i].stop_timestamp); if (s && e > t - 3600 && s < t + 36 * 3600) out.push({ s: s, e: e, a: a[i].title, b: a[i].description }); }
    out.sort(function (x, y) { return x.s - y.s; });
    // a round-the-clock channel under another channel's name takes its own
    if (out.length && out.every(function (p) { return /^\s*(program\s*)?24\s*\/\s*7\s*$/i.test(text(p, "b")); })) {
      var n = {}; out.forEach(function (p) { n[text(p, "a")] = 1; }); if (Object.keys(n).length === 1) out.forEach(function (p) { p.at = short(c.name); });
    }
    return out;
  }
  function text(p, k) { if (p[k + "t"] == null) p[k + "t"] = b64(p[k] || ""); return p[k + "t"]; }
  function nowOf(l, t) { t = t || Date.now() / 1000; for (var i = 0; i < l.length; i++) if (l[i].s <= t && l[i].e > t) return i; return -1; }

  // ------------------------------------------------------------------ the player: the TV's own (AVPlay), else the browser's
  var Player = (function () {
    var av = null, v = null, hls = null, run = 0, rect = [0, 0, 1920, 1080], cb = null, state = "none", live = false, wantAt = 0, mode = 0, lastT = 0, dogT = 0, lastPos = -1;
    try { av = W.webapis && W.webapis.avplay ? W.webapis.avplay : null; } catch (e) { }
    function say(e, d) { if (cb) cb(e, d); }
    function place() {
      var o = D.getElementById("av") || v;
      if (o) { o.style.left = rect[0] + "px"; o.style.top = rect[1] + "px"; o.style.width = rect[2] + "px"; o.style.height = rect[3] + "px"; }
      if (av && state !== "none") { try { av.setDisplayRect(rect[0], rect[1], rect[2], rect[3]); } catch (e) { } }
    }
    function form() {
      if (av && state !== "none") { try { av.setDisplayMethod(["PLAYER_DISPLAY_MODE_LETTER_BOX", "PLAYER_DISPLAY_MODE_FULL_SCREEN", "PLAYER_DISPLAY_MODE_AUTO_ASPECT_RATIO"][mode]); } catch (e) { } }
      else if (v) v.style.objectFit = ["contain", "fill", "cover"][mode];
    }
    function saver(off) { try { var a = W.webapis.appcommon; a.setScreenSaver(off ? a.AppCommonScreenSaverState.SCREEN_SAVER_OFF : a.AppCommonScreenSaverState.SCREEN_SAVER_ON); } catch (e) { } }
    function dog() { clearInterval(dogT); lastT = Date.now(); dogT = setInterval(function () { if (state === "paused" || state === "none") { lastT = Date.now(); return; } if (Date.now() - lastT > (live ? 14000 : 30000)) { lastT = Date.now(); say("error", "no picture"); } }, 1000); }
    function tick(p) { if (p !== lastPos) { lastPos = p; lastT = Date.now(); say("time", p); } }
    function shut() {
      run++; clearInterval(dogT); lastPos = -1;
      if (av) { try { av.stop(); } catch (e) { } try { av.close(); } catch (e) { } }
      if (hls) { try { hls.destroy(); } catch (e) { } hls = null; }
      if (v) { try { v.pause(); v.removeAttribute("src"); v.load(); } catch (e) { } }
      state = "none";
    }
    return {
      kind: av ? "avplay" : "html",
      on: function (f) { cb = f; },
      rect: function (x, y, w, h) { rect = [x, y, w, h]; place(); },
      mode: function (m) { if (m == null) return mode; mode = m; form(); },
      state: function () { return state; },
      stop: function () { shut(); saver(false); },
      open: function (url, from, isLive) {
        shut(); var me = run; live = isLive; wantAt = from || 0; state = "wait"; dog(); saver(true);
        if (av) {
          try {
            av.open(url); state = "wait";
            try { av.setStreamingProperty("USER_AGENT", UA); } catch (e) { }
            av.setListener({
              onbufferingstart: function () { if (me === run) say("wait"); }, onbufferingprogress: function () { if (me === run) lastT = Date.now(); },
              onbufferingcomplete: function () { if (me === run) say("go"); }, oncurrentplaytime: function (t) { if (me === run) tick(Number(t)); },
              onstreamcompleted: function () { if (me === run) say("end"); }, onevent: function () { }, ondrmevent: function () { }, onsubtitlechange: function (d, t) { if (me === run) say("sub", t); },
              onerror: function (e) { if (me === run) say("error", String(e).replace("PLAYER_ERROR_", "").replace(/_/g, " ").toLowerCase()); }
            });
            place(); form();
            try { av.setTimeoutForBuffering(live ? 10 : 20); } catch (e) { }
            av.prepareAsync(function () {
              if (me !== run) return;
              function go() { if (me !== run) return; try { av.play(); state = "playing"; say("go"); } catch (e) { say("error", e.name || "play"); } }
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
        var pr = v.play(); if (pr && pr["catch"]) pr["catch"](function () { });
      },
      pause: function () { if (state !== "playing") return; try { if (av) av.pause(); else v.pause(); state = "paused"; } catch (e) { } },
      resume: function () { if (state !== "paused") return; try { if (av) av.play(); else v.play(); state = "playing"; } catch (e) { } },
      pos: function () { if (state !== "playing" && state !== "paused") return 0; try { return av ? av.getCurrentTime() : v ? v.currentTime * 1000 : 0; } catch (e) { return 0; } },
      dur: function () { if (state !== "playing" && state !== "paused") return 0; try { var d = av ? av.getDuration() : v ? v.duration * 1000 : 0; return d > 0 && d < 1e9 ? d : 0; } catch (e) { return 0; } },
      seek: function (ms) { lastT = Date.now(); try { if (av) av.seekTo(Math.floor(ms), function () { }, function () { }); else v.currentTime = ms / 1000; } catch (e) { } },
      /** the sound and subtitle tracks: [{type, index, label, on}] */
      tracks: function (type) {
        if (!av) return [];
        try {
          var a = av.getTotalTrackInfo(), c = {}, out = []; try { av.getCurrentStreamInfo().forEach(function (x) { c[x.type] = x.index; }); } catch (e) { }
          a.forEach(function (x) { if (x.type !== type) return; var i = {}; try { i = JSON.parse(x.extra_info) || {}; } catch (e) { } out.push({ type: type, index: x.index, label: (i.language || i.track_lang || "").replace(/^und$/, "") || (type === "AUDIO" ? "Sound " : "Subtitles ") + (out.length + 1), on: c[type] === x.index }); });
          return out;
        } catch (e) { return []; }
      },
      track: function (t) { try { av.setSelectTrack(t.type, t.index); } catch (e) { toast("This track cannot be chosen"); } },
      quiet: function (q) { try { av.setSilentSubtitle(q); } catch (e) { } }
    };
  })();

  /** plays one address after the other until one gives a picture; the way that worked is tried first next time */
  var Play = { t: null };
  function plain(s) { return s.replace(/^https:/, "http:"); }
  function liveUrls(c) {
    if (c.url) return [c.url];
    var p = st.pl, b = "/live/" + encodeURIComponent(p.user) + "/" + encodeURIComponent(p.pass) + "/" + c.id, s = p.server;
    var a = [s + b + ".m3u8", plain(s) + b + ".m3u8", s + b + ".ts", plain(s) + b + ".ts"], w = Number(LS.get("way_" + pn())) || 0;
    if (w) a.unshift(a.splice(w, 1)[0]);
    return a;
  }
  function wayWorked(c, i) { if (c.url || !i) return; var w = Number(LS.get("way_" + pn())) || 0, o = [0, 1, 2, 3]; if (w) o.unshift(o.splice(w, 1)[0]); LS.set("way_" + pn(), String(o[i])); }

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
    info: "M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2zM13,17h-2v-6h2v6zM13,9h-2V7h2v2z"
  };
  function icon(n, px) { return '<svg width="' + px + '" height="' + px + '" viewBox="0 0 24 24"><path d="' + IC[n] + '"/></svg>'; }
  var H = { r: 0, c: 0, rows: [] };
  function drawHome() {
    var L = 324, big = 376, gap = 72, first = (flat(st.name) || "").split(" ")[0], h = new Date().getHours();
    S.hello.textContent = (h >= 5 && h < 12 ? "Good morning" : h >= 12 && h < 17 ? "Good afternoon" : h >= 17 && h < 22 ? "Good evening" : "Good night") + (first.length > 1 && first.length <= 20 ? ", " + first : "");
    S.hfoot.textContent = "Version " + VER + "   \u00B7   Playlist " + pn() + "   \u00B7   Device " + pretty(code());
    var last = LS.get("last_" + pn() + "_n") || "";
    H.rows = [
      [["live", "Live TV", last], ["movies", "Movies", ""], ["series", "Series", ""]],
      [["star", "Favorites", ""], ["sports", "Sports today", ""]],
      [["search", "Search", ""], ["list", "Playlists", ""], ["reload", "Reload", ""], ["info", "About", ""]]
    ];
    var o = "", y = 216;
    H.rows.forEach(function (row, r) {
      row.forEach(function (t, c) {
        var w, x, hh;
        if (r === 0) { w = big; hh = big; x = L + c * (big + gap); }
        else if (r === 1) { w = 600; hh = 128; x = L + c * (600 + gap); }
        else { w = 294; hh = 136; x = L + c * (294 + 32); }
        o += '<div class="tile" data-r="' + r + '" data-c="' + c + '" style="left:' + x + "px;top:" + y + "px;width:" + w + "px;height:" + hh + "px;border-radius:" + (r ? 28 : 36) + 'px">';
        if (r === 0) o += '<div style="height:92px"></div>' + icon(t[0], 120) + '<div class="t" style="font-size:38px;margin-top:22px">' + t[1] + '</div><div class="sub" dir="auto">' + (t[2] ? nice(t[2]) : "") + "</div>";
        else if (r === 1) o += '<div style="display:flex;align-items:center;justify-content:center;height:124px">' + icon(t[0], 56).replace("<svg", '<svg style="margin:0 24px 0 0"') + '<div class="t" style="font-size:34px">' + t[1] + "</div></div>";
        else o += '<div style="height:22px"></div>' + icon(t[0], 44) + '<div class="t" style="font-size:27px;margin-top:10px">' + t[1] + "</div>";
        o += "</div>";
      });
      y += r === 0 ? big + 60 : 128 + 52;
    });
    S.tiles.innerHTML = o; H.r = clamp(H.r, 0, 2); H.c = clamp(H.c, 0, H.rows[H.r].length - 1); litHome();
  }
  function litHome() { var a = S.tiles.children; for (var i = 0; i < a.length; i++) on(a[i], "sel", Number(a[i].getAttribute("data-r")) === H.r && Number(a[i].getAttribute("data-c")) === H.c); }
  function home() { Player.stop(); Now.stop(); osdOff(); drawHome(); show("home"); }
  function keyHome(k) {
    var row = H.rows[H.r], n;
    if (k === "left" || k === "right") { H.c = clamp(H.c + (k === "left" ? -1 : 1), 0, row.length - 1); litHome(); }
    else if (k === "up" || k === "down") {
      n = clamp(H.r + (k === "up" ? -1 : 1), 0, 2); if (n === H.r) return;
      H.c = clamp(Math.round((H.c + .5) / row.length * H.rows[n].length - .5), 0, H.rows[n].length - 1); H.r = n; litHome();
    }
    else if (k === "ok") {
      n = row[H.c][0];
      if (n === "live") openLive(); else if (n === "movies") openVod(false); else if (n === "series") openVod(true);
      else if (n === "star") openLive("fav"); else if (n === "sports") openSports(); else if (n === "search") search();
      else if (n === "list") playlists(); else if (n === "reload") reload(); else about();
    }
    else if (k === "back" || k === "exit") bye(k === "exit");
  }
  var byeT = 0;
  function bye(now) {
    if (now || Date.now() - byeT < 3000) { Player.stop(); post("/api/ping", { code: code(), off: true }); try { W.tizen.application.getCurrentApplication().exit(); } catch (e) { toast("Exit"); } return; }
    byeT = Date.now(); toast("Press Back again to exit", 2800);
  }
  function reload() {
    toast("Reloading\u2026", 20000); st.groups = null; V.cats = {}; V.items = {}; G.got = {}; G.map = {}; G.n = 0;
    activate(function (ok, why) { if (!ok) { toast("Could not reach the server: " + why); return; } load(function () { toast(st.groups.length + " groups  \u00B7  " + st.all.length + " channels"); drawHome(); }, function (e) { toast("Could not load the channels: " + e); }); });
  }
  function playlists() {
    menu("Playlists", st.lists.map(function (p) { return { t: p.name ? p.name.charAt(0).toUpperCase() + p.name.slice(1) : "Playlist", on: p === st.pl, p: p }; }), function (m) {
      if (m.p !== st.pl) { Player.stop(); LS.set("pl", m.p.name); st.pl = m.p; st.groups = null; V.cats = {}; V.items = {}; }
      menuOff(); drawHome(); reload();
    });
  }
  function about() {
    menu("About this TV", [{ t: "Code  " + pretty(code()) }, { t: "Playlist  " + pn() }, { t: "TV  " + (tv.model || "\u2014") }, { t: "Tizen  " + (tv.v || "\u2014") + "   \u00B7   " + Player.kind }, { t: "Version  " + VER + "   \u00B7   app " + ((W.SAUDI_APP || {}).v || "\u2014") + "" }, { t: "Updates  " + ((W.SAUDI_APP || {}).from === "app" ? "not reached, own copy" : "by themselves, each time it opens") }], function () { menuOff(); });
  }

  // ------------------------------------------------------------------ side panel and typing
  var M = { list: null, cb: null };
  function menu(title, items, cb, sel) {
    if (!M.list) M.list = new List(S.menu.querySelector(".in"), 92, 9, mkRow, function (e, it) { on(e, "act", !!it.on); e.lg.style.display = "none"; e.st.textContent = ""; e.nm.innerHTML = it.h || esc(it.t); });
    S.menu.querySelector("h2").innerHTML = nice(title); var k = sel || 0; if (sel == null) items.forEach(function (it, i) { if (it.on) k = i; });
    M.cb = cb; M.list.set(items, k); on(S.menu, "on", true);
  }
  function menuOff() { on(S.menu, "on", false); }
  function menuOn() { return S.menu.classList.contains("on"); }
  function keyMenu(k) { if (k === "up") M.list.move(-1); else if (k === "down") M.list.move(1); else if (k === "ok") { var it = M.list.at(); if (it) M.cb(it); } else if (k === "back" || k === "left" || k === "right") menuOff(); }
  var A = { cb: null };
  function ask(title, was, cb) { S.ask.querySelector("p").textContent = title; var i = S.ask.querySelector("input"); i.value = was || ""; A.cb = cb; on(S.ask, "on", true); setTimeout(function () { i.focus(); }, 60); }
  function askOff(ok) { if (!S.ask.classList.contains("on")) return; var i = S.ask.querySelector("input"), v = i.value.replace(/^\s+|\s+$/g, ""); i.blur(); on(S.ask, "on", false); W.focus(); if (ok && A.cb) A.cb(v); }

  // ------------------------------------------------------------------ Live TV
  var L = { list: null, mode: "chans", g: null, sel: 0, playing: null, full: false, tries: [], ti: 0, again: 0 };
  var EXTRA = 3;
  function groupsNow() {
    var a = [{ id: "fav", name: "\u2605 Favorites", ch: favs().map(function (i) { return st.byId[i]; }).filter(function (c) { return !!c; }) }, { id: "all", name: "All channels", ch: st.all }, { id: "find", name: "\uD83D\uDD0D  Search channels", ch: null }];
    if (st.sports) a.push(st.sports);
    return a.concat(st.groups);
  }
  function rowPaint(e, it, k) {
    if (L.mode === "groups") {
      e.className = "row g" + (it.ch ? "" : " one") + (L.g && it.id === L.g.id ? " act" : "") + (k === L.list.sel ? " sel" : "");
      e.lg.style.display = "none"; e.no.style.display = "none"; e.st.textContent = "";
      if (e._n !== it.name) { e._n = it.name; e.nm.innerHTML = nice(it.name); } e.pg.textContent = it.ch ? "Total : " + it.ch.length : ""; return;
    }
    e.className = "row" + (L.playing && it.id === L.playing.id ? " act" : "") + (k === L.list.sel ? " sel" : "");
    e.lg.style.display = ""; e.no.style.display = ""; logo(e.lg, it);
    if (e._n !== it.name) { e._n = it.name; e.nm.innerHTML = nice(it.name); } e.no.textContent = it.num; e.st.textContent = L.fav[it.id] ? "\u2605" : "";
    var o = G.got[pn() + "/" + it.id], i = o && o.list ? nowOf(o.list) : -1;
    e.pg.textContent = L.playing && it.id === L.playing.id ? "\u25BA " + (i >= 0 ? text(o.list[i], "a") : "Playing") : i >= 0 ? text(o.list[i], "a") : "";
  }
  function openLive(which) {
    Player.on(liveEvent); show("live"); L.full = false; on(S["s-live"], "full", false); on(S["s-live"], "list", false); Player.rect(852, 124, 1032, 580);
    if (!L.list) L.list = new List(S.lbox, 110, 8, mkRow, rowPaint, 1);
    S.lhead.textContent = "Loading channels\u2026"; S.lcount.textContent = ""; L.mode = "chans"; L.list.set([], 0); S.rname.textContent = ""; S.rprog.innerHTML = ""; S.pmsg.innerHTML = "";
    load(function () {
      if (cur !== "live") return;
      var last = Number(LS.get("last_" + pn())), gid = which || LS.get("group_" + pn()), gs = groupsNow(), g = null;
      gs.forEach(function (x) { if (x.id === gid && x.ch) g = x; });
      if (which !== "fav" && (!g || !g.ch.length)) g = gs[EXTRA + (st.sports ? 1 : 0)] || gs[1];
      group(g, last);
      var c = L.list.at(); if (c && which !== "fav") playLive(c); else if (c) detail(c);
      if (which === "fav" && !g.ch.length) S.rname.textContent = "No favorites yet \u2014 hold OK on a channel";
    }, function (e) { if (cur === "live") { S.lhead.textContent = "Could not load the channels"; S.lcount.textContent = ""; S.rname.textContent = e + "  \u2014  press Back, then Reload"; } });
  }
  function group(g, want) {
    var k = 0; L.g = g; L.mode = "chans"; L.fav = {}; favs().forEach(function (i) { L.fav[i] = 1; });
    g.ch.forEach(function (c, i) { if (c.id === want) k = i; });
    on(S.left, "groups", false); S.lhead.innerHTML = nice(g.name); S.lhead.style.right = "130px"; S.lcount.textContent = g.ch.length;
    if (g.id !== "found") LS.set("group_" + pn(), g.id); L.list.set(g.ch, k); settle();
  }
  function showGroups() {
    var gs = groupsNow(), k = 0; gs.forEach(function (x, i) { if (L.g && x.id === L.g.id) k = i; });
    L.mode = "groups"; on(S.left, "groups", true); S.lhead.textContent = "Groups"; S.lcount.textContent = ""; L.list.set(gs, k);
  }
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
    var i = nowOf(l), t = Date.now() / 1000, h = "", n, j, more = [];
    if (i < 0) { for (j = 0; j < l.length; j++) if (l[j].s > t) { i = j - 1; break; } if (i < 0 && !(l[0] && l[0].s > t)) { S.rprog.innerHTML = '<div style="font-size:34px;color:#C9D2E3">No guide</div>'; return; } }
    if (i >= 0 && l[i].e > t) { n = l[i]; h += '<div class="pnow"><div class="pl"><span class="tag">NOW</span><span class="tm">' + hm(n.s) + " \u2013 " + hm(n.e) + '</span><span dir="auto">' + esc(text(n, "a")) + '</span></div><div class="ds" dir="auto">' + esc(text(n, "b")) + '</div><div class="bar"><i style="width:' + clamp((t - n.s) / (n.e - n.s) * 100, 0, 100) + '%"></i></div></div>'; }
    n = l[i + 1]; if (n) h += '<div class="pnext"><div class="pl" style="top:12px"><span class="tag">NEXT</span><span class="tm">' + hm(n.s) + " \u2013 " + hm(n.e) + '</span><span dir="auto">' + esc(text(n, "a")) + "</span></div></div>";
    for (j = i + 2; j < l.length && more.length < 3; j++) more.push("<span><b>" + hm(l[j].s) + '</b>&nbsp; <span dir="auto">' + esc(text(l[j], "a")) + "</span></span>");
    if (more.length) h += '<div class="pls">' + more.join("") + "</div>";
    S.rprog.innerHTML = h;
  }
  function pmsg(t) { S.pmsg.innerHTML = t && !L.full ? "<span>" + esc(t) + "</span>" : ""; S.fmsg.innerHTML = t && L.full ? "<span>" + esc(t) + "</span>" : ""; L.note = t; }
  function playLive(c, again) {
    L.playing = c; L.tries = liveUrls(c); L.ti = 0; if (!again) L.again = 0; L.ok = false;
    if (c.id > 0) { LS.set("last_" + pn(), String(c.id)); LS.set("last_" + pn() + "_n", c.name); }
    pmsg("Loading\u2026"); Player.open(L.tries[0], 0, true); Now.say("live", c.name); if (cur === "live") L.list.draw(); if (L.full) band(c);
  }
  function liveEvent(e, d) {
    if (cur !== "live" || !L.playing) return;
    if (e === "time" || e === "go") { if (e === "time" && !L.ok) { L.ok = true; L.again = 0; wayWorked(L.playing, L.ti); } if (L.ok || e === "go") pmsg(""); }
    else if (e === "wait") { if (L.ok) pmsg("Loading\u2026"); }
    else if (e === "error" || e === "end") {
      L.why = d || "stopped"; var c = L.playing;
      if (L.ok) { if (L.again++ < 5) { pmsg("Reconnecting\u2026"); L.ok = false; setTimeout(function () { if (L.playing === c && cur === "live") Player.open(L.tries[L.ti], 0, true); }, 1200); return; } }
      else if (++L.ti < L.tries.length) { pmsg("Trying another way\u2026"); setTimeout(function () { if (L.playing === c && cur === "live") Player.open(L.tries[L.ti], 0, true); }, 300); return; }
      Player.stop(); Now.stop(); pmsg("This channel is not available right now  (" + L.why + ")");
    }
  }
  function full(yes) {
    L.full = yes; on(S["s-live"], "full", yes); on(S["s-live"], "list", false);
    if (yes) { Player.rect(0, 0, 1920, 1080); band(L.playing); } else { Player.rect(852, 124, 1032, 580); osdOff(); L.list.draw(); settle(); }
    pmsg(L.note);
  }
  function hop(d) { if (!L.g || !L.g.ch.length) return; var a = L.g.ch, k = -1; a.forEach(function (c, i) { if (L.playing && c.id === L.playing.id) k = i; }); k = (k + d + a.length) % a.length; L.list.sel = k; L.list.fit(true); playLive(a[k]); }
  /** Back in the list: first to the channel that is playing, wherever the search had stopped (as on Android) */
  function toPlaying() {
    var c = L.playing, s = L.list.at(); if (!c || c.id < 0 && !st.sports || L.mode === "chans" && s && s.id === c.id) return false;
    var g = L.pg && L.pg.ch.indexOf(c) >= 0 ? L.pg : null; if (!g) groupsNow().forEach(function (x) { if (!g && x.id !== "all" && x.ch && x.ch.indexOf(c) >= 0) g = x; });
    if (!g) return false; group(g, c.id); return true;
  }
  function keyLive(k, n) {
    if (n != null) { digit(n); return; }
    if (L.full) { keyFull(k); return; }
    var c = L.list.at();
    if (k === "up") { if (!L.list.move(-1) && L.list.items.length > 8) { L.list.sel = L.list.items.length - 1; L.list.fit(); } settle(); }
    else if (k === "down") { if (!L.list.move(1) && L.list.items.length > 8) { L.list.sel = 0; L.list.fit(); } settle(); }
    else if (k === "chdown" || k === "ff") { L.list.move(8); settle(); } else if (k === "chup" || k === "rew") { L.list.move(-8); settle(); }
    else if (k === "left") { if (L.mode === "chans" && st.groups) showGroups(); }
    else if (k === "right") { if (L.mode === "groups") openGroup(c); else if (L.playing) full(true); }
    else if (k === "ok") { if (L.mode === "groups") openGroup(c); else if (c) { if (L.playing && L.playing.id === c.id && Player.state() !== "none") full(true); else { L.pg = L.g; playLive(c); detail(c); } } }
    else if (k === "hold" || k === "yellow") { if (L.mode === "chans" && c) { L.fav[c.id] = flip(c) ? 1 : 0; L.list.draw(); } }
    // Back: the groups close; then the choice returns to the channel that plays; then Home
    else if (k === "back") { if (L.mode === "groups" && L.g) { if (!toPlaying()) group(L.g, 0); return; } if (st.groups && toPlaying()) return; L.playing = null; home(); }
    else if (k === "search") search();
    else if (k === "exit") { L.playing = null; home(); }
    else if (k === "stop") { Player.stop(); Now.stop(); L.playing = null; pmsg(""); L.list.draw(); }
  }
  function openGroup(g) { if (!g) return; if (!g.ch) { search(); return; } if (!g.ch.length) { toast("This group is empty"); return; } group(g, L.playing ? L.playing.id : 0); }
  function keyFull(k) {
    var listOn = S["s-live"].classList.contains("list"), c = L.list.at();
    if (listOn) {
      if (k === "up") { L.list.move(-1); settle(); } else if (k === "down") { L.list.move(1); settle(); } else if (k === "chdown") { L.list.move(8); settle(); } else if (k === "chup") { L.list.move(-8); settle(); }
      else if (k === "left") { if (L.mode === "chans") showGroups(); } else if (k === "right") { if (L.mode === "groups") openGroup(c); else on(S["s-live"], "list", false); }
      else if (k === "ok") { if (L.mode === "groups") openGroup(c); else if (c) { on(S["s-live"], "list", false); if (!L.playing || c.id !== L.playing.id) { L.pg = L.g; playLive(c); } } }
      else if (k === "hold" && c && L.mode === "chans") { L.fav[c.id] = flip(c) ? 1 : 0; L.list.draw(); }
      else if (k === "back") on(S["s-live"], "list", false);
      return;
    }
    if (k === "up" || k === "chup") hop(k === "up" ? -1 : 1); else if (k === "down" || k === "chdown") hop(k === "down" ? 1 : -1);
    else if (k === "ok" || k === "info") { if (S.osd.classList.contains("on") && k === "ok") options(); else band(L.playing); }
    else if (k === "left" || k === "list") { osdOff(); if (!toPlaying()) L.list.draw(); on(S["s-live"], "list", true); settle(); }
    else if (k === "right" || k === "tools" || k === "red") options();
    else if (k === "hold" || k === "yellow") { flip(L.playing); }
    else if (k === "playpause" || k === "play" || k === "pause") { if (Player.state() === "paused") Player.resume(); else if (k !== "play") { Player.pause(); toast("Paused"); } }
    else if (k === "back" || k === "stop" || k === "exit") full(false);
  }
  function options() {
    osdOff();
    var a = [{ t: isFav(L.playing.id) ? "\u2605 Remove from Favorites" : "\u2606 Add to Favorites", d: "fav" }, { t: "Channels", d: "list" }, { t: "Picture: " + ["Normal", "Full", "Auto"][Player.mode()], d: "mode" }, { t: "Sound", d: "AUDIO" }, { t: "Subtitles", d: "TEXT" }, { t: "Try this channel again", d: "again" }];
    menu(L.playing.name, a, function (m) {
      if (m.d === "fav") { flip(L.playing); menuOff(); } else if (m.d === "list") { menuOff(); keyFull("left"); }
      else if (m.d === "mode") { Player.mode((Player.mode() + 1) % 3); options(); M.list.sel = 2; M.list.draw(); }
      else if (m.d === "again") { menuOff(); playLive(L.playing); } else trackMenu(m.d);
    }, 0);
  }
  function trackMenu(type) {
    var a = Player.tracks(type); if (!a.length) { toast(type === "AUDIO" ? "One sound only" : "No subtitles here"); return; }
    a = a.map(function (x) { return { t: x.label, on: x.on, x: x }; }); if (type === "TEXT") a.push({ t: "Off", off: 1 });
    menu(type === "AUDIO" ? "Sound" : "Subtitles", a, function (m) { if (m.off) Player.quiet(true); else { if (type === "TEXT") Player.quiet(false); Player.track(m.x); } menuOff(); });
  }
  var digs = "", digT = 0;
  function digit(n) {
    if (!st.groups || L.mode === "groups" && !L.full) return;
    digs = (digs + n).slice(-5); S.num.textContent = digs; S.num.style.visibility = "visible"; clearTimeout(digT);
    digT = setTimeout(function () {
      var w = Number(digs), c = null, g = null; digs = ""; S.num.style.visibility = "hidden";
      L.g.ch.forEach(function (x) { if (!c && x.num === w) { c = x; g = L.g; } });
      if (!c) st.groups.forEach(function (o) { o.ch.forEach(function (x) { if (!c && x.num === w) { c = x; g = o; } }); });
      if (!c) { toast("No channel " + w); return; } if (g !== L.g || !L.full) group(g, c.id); else { L.list.sel = g.ch.indexOf(c); L.list.fit(true); } L.pg = g; playLive(c);
    }, 1600);
  }
  function openSports() {
    toast("Loading\u2026", 15000);
    var z = -new Date().getTimezoneOffset() / 60, east = z >= 2 && z <= 5;
    req("GET", RAW + (east ? "ai_sports_dashboard_dubai.m3u" : "ai_sports_dashboard.m3u") + "?t=" + Math.floor(Date.now() / 600000), null, function (t) {
      var g = { id: "sports", name: "\u26BD Sports today", ch: [] }, n = "", lg = "", k = 0;
      t.split("\n").forEach(function (l) { if (l.indexOf("#EXTINF") === 0) { n = l.slice(l.lastIndexOf(",") + 1); lg = (/tvg-logo="([^"]*)"/.exec(l) || [])[1] || ""; } else if (/^http/.test(l) && n) { k++; g.ch.push({ id: -k, num: k, name: tidy(n), logo: lg, g: "sports", url: l.replace(/\s+$/, "") }); n = ""; } });
      S.toast.style.visibility = "hidden"; if (!g.ch.length) { toast("Nothing to show now"); return; } st.sports = g; L.playing = null; openLive("sports");
    }, function (e) { toast("Could not load: " + e); }, 20000, true);
  }
  function search() {
    ask("Search channels", "", function (q) {
      if (q.length < 2) return;
      function go() {
        var w = flat(q).toLowerCase().split(" "), seen = {}, out = [];
        st.groups.forEach(function (g) { g.ch.forEach(function (c) { if (seen[c.id]) return; var n = flat(c.name).toLowerCase(); for (var i = 0; i < w.length; i++) if (n.indexOf(w[i]) < 0) return; seen[c.id] = 1; out.push(c); }); });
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
  function osdOff() { clearTimeout(osdT); on(S.osd, "on", false); S.fmsg.innerHTML = ""; }
  function q$(c) { return S.osd.querySelector(c); }
  function band(c) {
    if (!c) return; on(S.osd, "vod", false); on(S.osd, "on", true); clearTimeout(osdT); osdT = setTimeout(function () { on(S.osd, "on", false); }, 5000);
    var l = q$(".lg"); if (!l.img) { l.big = 1; l.img = el("img", "", l); l.tx = el("span", "", l); l.img.onerror = function () { l.img.style.display = "none"; l.tx.style.display = ""; }; }
    logo(l, c); q$(".n1").innerHTML = c.num + "&nbsp;&nbsp;&nbsp;" + nice(c.name); q$(".n2").textContent = ""; q$(".n3").textContent = ""; q$(".bar i").style.width = "0"; q$(".ck").textContent = hma(Date.now() / 1000); q$(".qk").textContent = "";
    guide(c, function (a) {
      if (L.playing !== c) return; var i = nowOf(a), t = Date.now() / 1000; if (i < 0) return;
      q$(".n2").textContent = hm(a[i].s) + " \u2013 " + hm(a[i].e) + "    " + text(a[i], "a"); q$(".bar i").style.width = clamp((t - a[i].s) / (a[i].e - a[i].s) * 100, 0, 100) + "%";
      if (a[i + 1]) q$(".n3").textContent = "Next  " + hm(a[i + 1].s) + "    " + text(a[i + 1], "a");
    });
  }

  // ------------------------------------------------------------------ Movies and Series
  var V = { series: false, cl: null, cats: {}, items: {}, focus: "cats", grid: [], sel: 0, top: 0, cells: [] }, COLS = 6, GH = 392;
  function vkey() { return pn() + (V.series ? "_s" : "_m"); }
  function openVod(series) {
    V.series = series; Player.stop(); Now.stop(); show("vod"); S.vhead.textContent = series ? "Series" : "Movies"; S.vname.textContent = ""; V.focus = "cats"; V.grid = []; drawGrid(); vmsg("Loading\u2026");
    if (!V.cl) V.cl = new List(S.cbox, 86, 10, mkRow, function (e, it) { on(e, "act", V.cat && it.id === V.cat.id); e.lg.style.display = "none"; if (e._n !== it.name) { e._n = it.name; e.nm.innerHTML = nice(it.name); } }, 1);
    V.cl.set([], 0); var k = vkey();
    function ready(a) {
      if (cur !== "vod" || k !== vkey()) return; V.cats[k] = a; var list = [{ id: "find", name: "\uD83D\uDD0D  Search" }, { id: "go", name: series ? "Continue watching" : "Continue watching" }].concat(a), w = LS.get("vcat_" + k), s = 2;
      list.forEach(function (c, i) { if (c.id === w) s = i; }); V.cl.focus = true; V.cl.set(list, Math.min(s, list.length - 1)); pickCat(V.cl.at());
    }
    if (V.cats[k]) { ready(V.cats[k]); return; }
    get(api(series ? "get_series_categories" : "get_vod_categories"), function (a) { ready((a || []).map(function (c) { return { id: String(c.category_id), name: String(c.category_name || "") }; })); }, function (e) { if (cur === "vod") vmsg("Could not load the groups  (" + e + ")"); }, 40000);
  }
  function vmsg(t) { S.vmsg.textContent = t || ""; }
  function pickCat(c) {
    if (!c || c.id === "find") return; V.cat = c; S.vname.innerHTML = nice(c.name); V.cl.draw(); V.sel = 0; V.top = 0;
    if (c.id === "go") { V.grid = LS.obj("resume_" + vkey(), []); drawGrid(); vmsg(V.grid.length ? "" : "Nothing yet"); return; }
    LS.set("vcat_" + vkey(), c.id); var k = vkey() + "/" + c.id;
    if (V.items[k]) { V.grid = V.items[k]; drawGrid(); vmsg(V.grid.length ? "" : "Nothing here"); return; }
    V.grid = []; drawGrid(); vmsg("Loading\u2026");
    get(api(V.series ? "get_series" : "get_vod_streams", "&category_id=" + encodeURIComponent(c.id)), function (a) {
      a = (a || []).map(function (x) { return V.series ? { id: Number(x.series_id), n: x.name, p: x.cover || "", at: Number(x.last_modified) || 0, y: x.releaseDate || x.release_date || "", r: x.rating || "", plot: x.plot || "", s: 1 } : { id: Number(x.stream_id), n: x.name, p: x.stream_icon || "", at: Number(x.added) || 0, ext: x.container_extension || "mp4", r: x.rating || "" }; });
      a.sort(function (x, y) { return y.at - x.at; });
      if (Object.keys(V.items).length > 12) V.items = {}; V.items[k] = a;
      if (cur === "vod" && V.cat === c) { V.grid = a; drawGrid(); vmsg(a.length ? "" : "Nothing here"); }
    }, function (e) { if (cur === "vod" && V.cat === c) vmsg("Could not load this group  (" + e + ")"); }, 60000);
  }
  function drawGrid() {
    var i, e, r = Math.floor(V.sel / COLS), rows = Math.ceil(V.grid.length / COLS);
    if (!V.cells.length) for (i = 0; i < COLS * 3; i++) {
      e = el("div", "po", S.gbox); e.style.left = 12 + i % COLS * 224 + "px"; e.style.top = 12 + Math.floor(i / COLS) * GH + "px"; var pi = el("div", "pi", e); e.pn = el("div", "pn", pi); e.im = el("img", "", pi); e.rb = el("div", "rb", pi); e.wd = el("div", "wd", pi, "\u2713"); e.pt = el("div", "pt", e); e.pt.setAttribute("dir", "auto");
      (function (im) { im.onerror = function () { im.style.visibility = "hidden"; }; im.onload = function () { im.style.visibility = ""; }; })(e.im); V.cells.push(e);
    }
    V.top = clamp(V.top, Math.max(0, r - 1), r); V.top = clamp(V.top, 0, Math.max(0, rows - 2));
    for (i = 0; i < V.cells.length; i++) {
      e = V.cells[i]; var k = V.top * COLS + i, x = V.grid[k]; e.style.visibility = x ? "inherit" : "hidden"; if (!x) { e._x = null; e.im.style.visibility = "hidden"; continue; }
      on(e, "sel", V.focus === "grid" && k === V.sel);
      if (e._x !== x) { e._x = x; var t = title(x.n); e.pn.textContent = t; e.pt.textContent = t; e.im.style.visibility = "hidden"; if (x.p) e.im.src = x.p; else e.im.removeAttribute("src"); }
      var key = x.k || "m" + x.id, pos = x.s && !x.k ? 0 : at(key), d = dur(key); e.rb.style.width = pos && d ? clamp(pos / d * 204, 6, 204) + "px" : "0"; e.wd.style.display = !x.s && done(key) ? "" : "none";
    }
  }
  function title(n) { return tidy(n).replace(/^\s*\|?\s*[A-Z0-9]{2,4}(?:[-+ ]?(?:SUBS?|DUB|4K))?\s*\|?\s*[-:|]\s+/, "").replace(/\s{2,}/g, " ") || tidy(n); }
  function at(k) { return Number(LS.get("pos_" + pn() + "_" + k)) || 0; }
  function dur(k) { return Number(LS.get("dur_" + pn() + "_" + k)) || 0; }
  function done(k) { return LS.get("done_" + pn() + "_" + k) === "1"; }
  function keyVod(k) {
    if (V.focus === "cats") {
      var c;
      if (k === "up" || k === "down" || k === "chup" || k === "chdown") { V.cl.move(k === "up" ? -1 : k === "down" ? 1 : k === "chup" ? -9 : 9); clearTimeout(V.t); V.t = setTimeout(function () { if (cur === "vod" && V.focus === "cats") pickCat(V.cl.at()); }, 420); }
      else if (k === "ok" || k === "right") { c = V.cl.at(); if (c && c.id === "find") { if (k === "ok") findVod(); return; } clearTimeout(V.t); if (c && c !== V.cat) pickCat(c); if (V.grid.length) { V.focus = "grid"; V.cl.focus = false; V.cl.draw(); drawGrid(); } }
      else if (k === "back" || k === "exit") home(); else if (k === "search") findVod();
      return;
    }
    var n = V.grid.length, s = V.sel;
    if (k === "left") { if (s % COLS === 0) { toCats(); return; } s--; } else if (k === "right") { if (s % COLS < COLS - 1 && s < n - 1) s++; }
    else if (k === "up") { if (s >= COLS) s -= COLS; } else if (k === "down") { if (Math.floor(s / COLS) < Math.floor((n - 1) / COLS)) s = Math.min(n - 1, s + COLS); }
    else if (k === "chdown") s = Math.min(n - 1, s + COLS * 2); else if (k === "chup") s = Math.max(0, s - COLS * 2);
    else if (k === "ok") { openInfo(V.grid[s]); return; } else if (k === "back") { toCats(); return; } else if (k === "exit") { home(); return; } else if (k === "search") { findVod(); return; }
    V.sel = s; drawGrid();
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
      get(api(V.series ? "get_series" : "get_vod_streams"), function (a) {
        a = (a || []).map(function (x) { return V.series ? { id: Number(x.series_id), n: x.name, p: x.cover || "", s: 1, r: x.rating || "", y: x.releaseDate || "", plot: x.plot || "" } : { id: Number(x.stream_id), n: x.name, p: x.stream_icon || "", ext: x.container_extension || "mp4", r: x.rating || "" }; });
        V.every = { k: k, a: a }; go(a);
      }, function (e) { if (cur === "vod") vmsg("Search failed  (" + e + ")"); }, 90000);
    });
  }

  // ------------------------------------------------------------------ one movie / one series
  var I = { x: null, btns: [], b: 0, zone: "btn", el: null, seas: [], s: 0, eps: {} };
  function openInfo(x, back) {
    if (!x) return; if (x.k && x.s) x = { id: x.sid, n: x.sn || x.n, p: x.p, s: 1 };
    I.x = x; I.back = back || "vod"; I.b = 0; I.zone = x.s ? "eps" : "btn"; I.eps = {}; I.seas = []; show("info");
    S.ipost.innerHTML = x.p ? '<img src="' + esc(x.p) + '" onerror="this.style.display=\'none\'">' : ""; S.ititle.textContent = title(x.n); S.ititle.setAttribute("dir", "auto"); meta(x.y, x.r); S.iplot.textContent = x.plot || ""; S.iplot.setAttribute("dir", "auto"); S.ibtn.innerHTML = ""; S.iseas.innerHTML = "";
    if (!I.el) I.el = new List(S.ieps, 98, 4, mkRow, function (e, p, k) { e.lg.style.display = "none"; on(e, "sel", I.zone === "eps" && k === I.el.sel); e.nm.textContent = p.num + ".  " + p.t; var d = dur("e" + p.id), a = at("e" + p.id); e.pg.textContent = done("e" + p.id) ? "Watched" : a ? "Resume from " + clock(a) + (d ? "  of  " + clock(d) : "") : p.d || ""; e.no.textContent = done("e" + p.id) ? "\u2713" : "\u25BA"; }, 0);
    I.el.set([], 0); S.ieps.style.visibility = x.s ? "inherit" : "hidden";
    if (!x.s) {
      buttons();
      get(api("get_vod_info", "&vod_id=" + x.id), function (o) { if (I.x !== x) return; var f = (o && o.info) || {}, d = (o && o.movie_data) || {}; if (d.container_extension) x.ext = d.container_extension; meta(f.releasedate || f.release_date, f.rating, f.genre, f.duration); S.iplot.textContent = f.plot || f.description || ""; if (!x.p && f.movie_image) { x.p = f.movie_image; S.ipost.innerHTML = '<img src="' + esc(x.p) + '">'; } }, null, 20000);
      return;
    }
    S.iplot.textContent = S.iplot.textContent || "Loading episodes\u2026";
    get(api("get_series_info", "&series_id=" + x.id), function (o) {
      if (I.x !== x) return; var f = (o && o.info) || {}, e = (o && o.episodes) || {}, n = Object.keys(e).sort(function (a, b) { return a - b; }).filter(function (s) { return e[s] && e[s].length; });
      meta(f.releaseDate || f.release_date, f.rating, f.genre); S.iplot.textContent = f.plot || "";
      I.seas = n; n.forEach(function (s) { I.eps[s] = e[s].map(function (p, i) { return { id: Number(p.id), num: p.episode_num || i + 1, t: title(p.title || "Episode " + (p.episode_num || i + 1)), ext: p.container_extension || "mp4", d: (p.info && p.info.duration) || "", s: s }; }); });
      if (!n.length) { S.iplot.textContent = "No episodes here"; return; }
      var want = LS.get("season_" + pn() + "_" + x.id); I.s = Math.max(0, n.indexOf(want)); season(LS.get("ep_" + pn() + "_" + x.id));
    }, function (e) { if (I.x === x) S.iplot.textContent = "Could not load the episodes  (" + e + ")"; }, 40000);
  }
  function meta(y, r, g, d) { var a = []; if (y) a.push(String(y).slice(0, 4)); if (r && Number(r)) a.push("\u2605 " + Number(r).toFixed(1)); if (d && d !== "00:00:00") a.push(d); if (g) a.push(g); S.imeta.textContent = a.join("    \u00B7    "); }
  function buttons() {
    var k = "m" + I.x.id, p = at(k); I.btns = p ? [["go", "\u25BA  Resume from " + clock(p)], ["new", "From the start"]] : [["new", "\u25BA  Play"]];
    I.btns.push(["seen", done(k) ? "Mark not watched" : "Mark watched"]); I.b = clamp(I.b, 0, I.btns.length - 1); var x = 0; S.ibtn.innerHTML = "";
    I.btns.forEach(function (b, i) { var e = el("div", "btn" + (i === I.b ? " sel" : ""), S.ibtn, b[1]); e.style.left = x + "px"; x += e.offsetWidth + 24; });
  }
  function season(want) {
    var n = I.seas[I.s], x = 0, k = 0; LS.set("season_" + pn() + "_" + I.x.id, n); S.iseas.innerHTML = ""; var w = el("div", "", S.iseas); w.style.position = "absolute";
    I.seas.forEach(function (s, i) { var e = el("div", "btn" + (i === I.s ? I.zone === "seas" ? " sel" : " act" : ""), w, "Season " + s); e.style.left = x + "px"; if (i === I.s) w.style.left = -Math.max(0, x - 700) + "px"; x += e.offsetWidth + 20; });
    if (want !== false) { I.eps[n].forEach(function (p, i) { if (String(p.id) === String(want)) k = i; }); I.el.set(I.eps[n], k); } else I.el.draw();
  }
  function keyInfo(k) {
    if (k === "back" || k === "exit") { show(I.back); if (I.back === "vod") { if (V.cat && V.cat.id === "go") pickCat(V.cat); drawGrid(); } return; }
    if (!I.x.s) {
      if (k === "left" || k === "right") { I.b = clamp(I.b + (k === "left" ? -1 : 1), 0, I.btns.length - 1); buttons(); }
      else if (k === "ok" || k === "play" || k === "playpause") { var b = I.btns[I.b][0], key = "m" + I.x.id; if (b === "seen" && k === "ok") { if (done(key)) LS.del("done_" + pn() + "_" + key); else { LS.set("done_" + pn() + "_" + key, "1"); LS.del("pos_" + pn() + "_" + key); } buttons(); } else film({ k: key, id: I.x.id, ext: I.x.ext || "mp4", n: title(I.x.n), p: I.x.p, kind: "movie" }, b === "go" ? at(key) : 0); }
      return;
    }
    if (I.zone === "seas") { if (k === "left" || k === "right") { var s = clamp(I.s + (k === "left" ? -1 : 1), 0, I.seas.length - 1); if (s !== I.s) { I.s = s; season(); } } else if (k === "down" || k === "ok") { I.zone = "eps"; season(false); } return; }
    if (k === "up") { if (!I.el.move(-1) && I.seas.length) { I.zone = "seas"; season(false); } } else if (k === "down") I.el.move(1); else if (k === "chdown") I.el.move(4); else if (k === "chup") I.el.move(-4);
    else if ((k === "left" || k === "right") && I.seas.length > 1) { I.s = clamp(I.s + (k === "left" ? -1 : 1), 0, I.seas.length - 1); season(); }
    else if (k === "ok" || k === "play" || k === "playpause") episode(I.el.at());
    else if (k === "hold") { var p = I.el.at(); if (p) { var q = "e" + p.id; if (done(q)) LS.del("done_" + pn() + "_" + q); else LS.set("done_" + pn() + "_" + q, "1"); I.el.draw(); } }
  }
  function episode(p) { if (!p) return; LS.set("ep_" + pn() + "_" + I.x.id, String(p.id)); film({ k: "e" + p.id, id: p.id, ext: p.ext, n: title(I.x.n) + "  \u00B7  S" + p.s + " E" + p.num, p: I.x.p, kind: "series", s: 1, sid: I.x.id, sn: I.x.n, ep: p }, at("e" + p.id)); }
  function nextEp() { var a = I.eps[I.seas[I.s]] || [], i = I.el.sel; if (i + 1 < a.length) { I.el.sel = i + 1; I.el.fit(); return a[i + 1]; } if (I.s + 1 < I.seas.length) { I.s++; season(); return I.el.at(); } return null; }

  // ------------------------------------------------------------------ playing a movie or an episode
  var F = { x: null, to: null };
  function film(x, from) {
    F.x = x; F.ok = false; F.ti = 0; F.from = from || 0; F.again = 0; F.savedAt = 0; Player.on(filmEvent); Player.rect(0, 0, 1920, 1080); show("film");
    var p = st.pl, b = (x.kind === "movie" ? "/movie/" : "/series/") + encodeURIComponent(p.user) + "/" + encodeURIComponent(p.pass) + "/" + x.id;
    F.u = [p.server + b + "." + x.ext, plain(p.server) + b + "." + x.ext, p.server + b + ".m3u8"]; F.to = null;
    fnote("Loading\u2026"); Player.open(F.u[0], F.from, false); Now.say(x.kind, x.n); bar(true);
  }
  function fnote(t) { S.fmsg.innerHTML = t ? "<span>" + esc(t) + "</span>" : ""; }
  function filmEvent(e, d) {
    if (cur !== "film") return;
    if (e === "time") { F.ok = true; fnote(""); if (Date.now() - F.savedAt > 5000) save(); if (S.osd.classList.contains("on")) bar(); }
    else if (e === "go") { fnote(""); bar(true); } else if (e === "wait") fnote("Loading\u2026");
    else if (e === "end") { save(true); var n = F.x.kind === "series" ? nextEp() : null; if (n) { toast("Next episode"); episode({ id: n.id, ext: n.ext, num: n.num, s: n.s, t: n.t }); } else endFilm(); }
    else if (e === "error") {
      var x = F.x;
      if (F.ok && F.again++ < 3) { F.from = F.last || 0; fnote("Reconnecting\u2026"); setTimeout(function () { if (F.x === x && cur === "film") Player.open(F.u[F.ti], F.from, false); }, 1200); return; }
      if (!F.ok && ++F.ti < F.u.length) { fnote("Trying another way\u2026"); setTimeout(function () { if (F.x === x && cur === "film") Player.open(F.u[F.ti], F.from, false); }, 300); return; }
      Player.stop(); Now.stop(); fnote("This video cannot play right now  (" + d + ")");
    }
  }
  function save(ended) {
    var x = F.x, p = Player.pos(), d = Player.dur(), a = pn() + "_" + x.k; if (!x) return; F.savedAt = Date.now(); if (p > 0) F.last = p; if (d) LS.set("dur_" + a, String(Math.floor(d)));
    var rk = "resume_" + pn() + (x.kind === "series" ? "_s" : "_m"), l = LS.obj(rk, []).filter(function (y) { return x.kind === "series" ? y.sid !== x.sid : y.k !== x.k; });
    if (ended || d && p > d - 120000) { LS.del("pos_" + a); LS.set("done_" + a, "1"); LS.set(rk, JSON.stringify(l)); return; }
    if (p < (x.kind === "series" ? 15000 : 60000)) return;
    LS.set("pos_" + a, String(Math.floor(p))); LS.del("done_" + a);
    l.unshift(x.kind === "series" ? { k: x.k, id: x.id, n: x.n, p: x.p, s: 1, sid: x.sid, sn: x.sn } : { k: x.k, id: x.id, n: x.n, p: x.p, ext: x.ext }); LS.set(rk, JSON.stringify(l.slice(0, 30)));
  }
  function bar(again) {
    var p = F.to != null ? F.to : Player.pos(), d = Player.dur();
    if (again) { on(S.osd, "vod", true); on(S.osd, "on", true); clearTimeout(osdT); osdT = setTimeout(function () { if (Player.state() !== "paused") on(S.osd, "on", false); }, 5000); q$(".n1").textContent = F.x.n; q$(".ck").textContent = hma(Date.now() / 1000); }
    q$(".n2").textContent = (Player.state() === "paused" ? "\u275A\u275A   " : "") + clock(p) + (d ? "   /   " + clock(d) : ""); q$(".bar i").style.width = d ? clamp(p / d * 100, 0, 100) + "%" : "0"; q$(".qk").textContent = d ? "Ends " + hma(Date.now() / 1000 + (d - p) / 1000) : "";
    q$(".n3").textContent = "\u25C4 \u25BA  10 seconds      \u25B2 \u25BC  5 minutes      OK  pause      Hold OK  sound and subtitles";
  }
  var jumpT = 0;
  function jump(ms) { var d = Player.dur(), p = F.to != null ? F.to : Player.pos(); F.to = clamp(p + ms, 0, d ? d - 5000 : p + ms); bar(true); clearTimeout(jumpT); jumpT = setTimeout(function () { var t = F.to; F.to = null; Player.seek(t); }, 500); }
  function endFilm() { if (F.ok) save(); clearTimeout(jumpT); F.to = null; Player.stop(); Now.stop(); osdOff(); fnote(""); show("info"); if (I.x.s) I.el.draw(); else { I.b = 0; buttons(); } }
  function keyFilm(k) {
    if (k === "left") jump(-10000); else if (k === "right") jump(10000); else if (k === "up" || k === "ff") jump(k === "up" ? 300000 : 60000); else if (k === "down" || k === "rew") jump(k === "down" ? -300000 : -60000);
    else if (k === "ok" || k === "playpause" || k === "play" || k === "pause") { if (Player.state() === "paused") { Player.resume(); } else if (k !== "play") Player.pause(); bar(true); }
    else if (k === "hold" || k === "tools" || k === "info") menu(F.x.n, [{ t: "Sound", d: "AUDIO" }, { t: "Subtitles", d: "TEXT" }, { t: "Picture: " + ["Normal", "Full", "Auto"][Player.mode()], d: "m" }, { t: "From the start", d: "0" }], function (m) { if (m.d === "m") { Player.mode((Player.mode() + 1) % 3); menuOff(); keyFilm("tools"); M.list.sel = 2; M.list.draw(); } else if (m.d === "0") { menuOff(); Player.seek(0); } else trackMenu(m.d); }, 0);
    else if (k === "back" || k === "stop" || k === "exit") endFilm();
  }

  // ------------------------------------------------------------------ what the owner's page sees: open, and what plays
  var Now = {
    k: "", n: "", say: function (k, n) { this.k = k; this.n = flat(n); this.send(); },
    send: function () { if (this.k) post("/api/now", { code: code(), playlist: pn(), kind: this.k, title: this.n.slice(0, 140) }); },
    stop: function () { if (!this.k) return; this.k = ""; post("/api/now", { code: code(), stop: true }); }
  };
  setInterval(function () { if (!D.hidden && st.lists.length) Now.send(); }, 45000);
  setInterval(function () { if (!D.hidden && st.lists.length) post("/api/ping", { code: code(), off: false }); }, 60000);
  function clocks() {
    var d = new Date(), t = hma(d / 1000); if (!S.hclock) return; S.hclock.textContent = t; S.rclock.textContent = t; S.vclock.textContent = t;
    S.hdate.textContent = ["Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"][d.getDay()] + " " + d.getDate() + " " + ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"][d.getMonth()];
    if (cur === "live" && !L.full && L.mode === "chans" && L.shown && d.getSeconds() < 10) { guide(L.shown, progs); L.list.draw(); }
  }
  setInterval(clocks, 10000);

  // ------------------------------------------------------------------ the remote
  var KEYS = { 37: "left", 38: "up", 39: "right", 40: "down", 13: "ok", 10009: "back", 27: "back", 8: "back", 10182: "exit", 415: "play", 19: "pause", 10252: "playpause", 179: "playpause", 413: "stop", 417: "ff", 412: "rew", 427: "chup", 428: "chdown", 33: "chup", 34: "chdown", 10073: "list", 457: "info", 403: "red", 404: "green", 405: "yellow", 406: "blue", 10225: "search", 10135: "tools", 10133: "tools" };
  function go(k, n) {
    if (menuOn()) { if (k) keyMenu(k); return; }
    if (cur === "home") keyHome(k); else if (cur === "live") keyLive(k, n); else if (cur === "vod") keyVod(k); else if (cur === "info") keyInfo(k); else if (cur === "film") keyFilm(k);
    else if (cur === "setup" && (k === "back" || k === "exit")) bye(k === "exit"); else if (cur === "setup" && k === "ok") activate();
  }
  var okAt = 0, okT = 0;
  function keys() {
    ["ChannelUp", "ChannelDown", "ChannelList", "MediaPlay", "MediaPause", "MediaPlayPause", "MediaStop", "MediaFastForward", "MediaRewind", "ColorF0Red", "ColorF1Green", "ColorF2Yellow", "ColorF3Blue", "Info", "Search", "Tools", "0", "1", "2", "3", "4", "5", "6", "7", "8", "9"].forEach(function (k) { try { W.tizen.tvinputdevice.registerKey(k); } catch (e) { } });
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
    D.addEventListener("keyup", function (e) { if (e.keyCode !== 13) return; var w = okT; clearTimeout(okT); okT = 0; if (okAt && w) { okAt = 0; go("ok"); } okAt = 0; });
    // the TV went to another app or to standby: the picture stops, and comes back with the app
    D.addEventListener("visibilitychange", function () {
      if (D.hidden) { L.was = cur === "live" && L.playing && Player.state() !== "none"; if (cur === "film" && F.ok) save(); Player.stop(); post("/api/ping", { code: code(), off: true }); }
      else { activate(); if (cur === "live" && L.was && L.playing) playLive(L.playing); else if (cur === "film" && F.x) film(F.x, at(F.x.k)); }
    });
    // a pointer (Samsung's air remote, a mouse): a click is OK on what it points at
    D.addEventListener("click", function (e) {
      var n = e.target; while (n && n !== D) {
        if (n.className && String(n.className).indexOf("tile") >= 0) { H.r = Number(n.getAttribute("data-r")); H.c = Number(n.getAttribute("data-c")); litHome(); go("ok"); return; }
        var l = [[M.list, menuOn()], [L.list, cur === "live"], [V.cl, cur === "vod"], [I.el, cur === "info"]];
        for (var i = 0; i < l.length; i++) if (l[i][0] && l[i][1]) { var q = l[i][0].r.indexOf(n); if (q >= 0) { var s = l[i][0].top + q; if (s < l[i][0].items.length) { if (l[i][0] === V.cl) { V.focus = "cats"; V.cl.focus = true; } if (l[i][0] === I.el) I.zone = "eps"; l[i][0].sel = s; l[i][0].fit(); if (l[i][0] === L.list) settle(); go("ok"); } return; } }
        q = V.cells.indexOf(n); if (cur === "vod" && q >= 0) { V.focus = "grid"; V.cl.focus = false; V.sel = V.top * COLS + q; V.cl.draw(); drawGrid(); go("ok"); return; }
        n = n.parentNode;
      }
      if (cur === "live" && !menuOn() && L.playing) go("ok");
    });
  }

  // ------------------------------------------------------------------ start
  W.onerror = function (m, f, l) { try { var k = "err_" + m + l; if (!LS.get(k)) { LS.set(k, "1"); post("/api/health", { code: code(), kind: "crash", ver: "samsung " + VER, info: (tv.model || "") + " Tizen " + tv.v + "\n" + m + " @" + l }); } } catch (e) { } };
  function start() {
    who(); build(); keys(); clocks(); var b = D.getElementById("boot"); if (b) b.parentNode.removeChild(b);
    var k = LS.obj("lists", null);   // opens at once with what this TV had, and asks the site behind it
    if (k && k.l && k.l.length) { st.lists = k.l; st.name = k.n || ""; pick(); home(); load(function () { }, function () { }); }
    else setup("Connecting\u2026");
    activate(); if (st.lists.length) post("/api/ping", { code: code(), off: false });
    W.SAUDI_OK = 1;   // the app keeps this copy (samsung/boot.js takes its own one when this did not come)
  }
  if (T.expose) T.expose({ st: st, L: L, V: V, I: I, F: F, G: G, Player: Player, nice: nice, flat: flat, sha: sha, cur: function () { return cur; } });
  if (D.body) start(); else D.addEventListener("DOMContentLoaded", start);
})();
