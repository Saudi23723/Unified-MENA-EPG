// the TV's own player as Samsung documents it, played by the browser: a call in the wrong state throws, as on the TV
document.addEventListener("DOMContentLoaded", function () { var a = document.createElement("style"); a.textContent = "#av{display:none!important}"; document.head.appendChild(a); });
window.SAUDI_TEST = { radio: "http://127.0.0.1:8098/t/film.mp4", site: "http://127.0.0.1:8098", raw: "http://127.0.0.1:8098/raw/", data: "http://127.0.0.1:8098/data/", emo: "http://127.0.0.1:8098/emo/", live: "http://127.0.0.1:8098/samsung.js", expose: function (o) { window.X = o; } };
(function () {
  if (window.NO_AV) return;
  // several players, as the TV's store gives them out. One picture path (window.ONE_PATH, a TV before Tizen 7): a second one
  // that plays puts the first to PAUSED; window.NO_SUB: the TV refuses the second path; two players on the same path: the same
  var ALL = window.AVS = [], calls = []; window.AVLOG = calls;
  function mk(id) {
  var s = "NONE", v = null, h = null, L = {}, t = 0;
  function need(n, a) { calls.push((id ? id + ":" : "") + n + "@" + s); if (a.indexOf(s) < 0) { var e = new Error(n + " in " + s); e.name = "InvalidStateError"; calls.push("!! " + (id ? id + ":" : "") + n + " in " + s); throw e; } }
  var ANY = ["IDLE", "READY", "PLAYING", "PAUSED"], RUN = ["READY", "PLAYING", "PAUSED"];
  var av = {
    open: function (u) { need("open", ["NONE", "IDLE"]); av.u = u; av.path = "main"; av.loud = true; s = "IDLE"; }, close: function () { calls.push("close@" + s); clean(); s = "NONE"; },
    setListener: function (l) { need("setListener", ANY); L = l; },
    setDisplayRect: function (x, y, w, z) { need("setDisplayRect", ANY); av.r = [x, y, w, z]; put(); }, setDisplayMethod: function (m) { need("setDisplayMethod", ANY); av.m = m; },
    setStreamingProperty: function (k, x) { need("setStreamingProperty", ["IDLE"]); if (k === "IN_APP_MULTIVIEW") { if (window.NO_SUB) { var e = new Error("no"); e.name = "NotSupportedError"; throw e; } av.path = x === "VIDEO_VIEW_RESOURCE_SUB" ? "sub" : "main"; } else av.ua = x; },
    enableAudioStream: function () { need("enableAudioStream", ANY); ALL.forEach(function (o) { if (o !== av) o.loud = false; }); av.loud = true; }, disableAudioStream: function () { need("disableAudioStream", ANY); av.loud = false; },
    hush: function () { if (s === "PLAYING") { s = "PAUSED"; v && v.pause(); } }, id: id, loud: true, path: "main", setTimeoutForBuffering: function () { need("setTimeoutForBuffering", ["IDLE"]); }, setBufferingParam: function (t, u, n) { need("setBufferingParam", ["IDLE"]); (window.BUFS = window.BUFS || []).push([t, u, n]); }, setSilentSubtitle: function (q) { av.mute = q; calls.push("silent " + q); },
    prepareAsync: function (ok, bad) {
      need("prepareAsync", ["IDLE"]); clean(); v = document.createElement("video"); v.muted = true; v.style.cssText = "position:absolute;background:#000;object-fit:contain;z-index:-1"; document.body.insertBefore(v, document.body.firstChild); put();
      var over = false, me = v; function fail(e) { if (over || me !== v) return; over = true; bad({ name: e }); }
      v.onloadedmetadata = function () { if (over || me !== v) return; over = true; s = "READY"; ok(); }; v.onerror = function () { if (!over) fail("PLAYER_ERROR_CONNECTION_FAILED"); else if (L.onerror) L.onerror("PLAYER_ERROR_CONNECTION_FAILED"); };
      v.onended = function () { L.onstreamcompleted && L.onstreamcompleted(); }; v.onwaiting = function () { L.onbufferingstart && L.onbufferingstart(); }; v.onplaying = function () { L.onbufferingcomplete && L.onbufferingcomplete(); };
      if (/m3u8/.test(av.u)) { h = new Hls(); h.on(Hls.Events.ERROR, function (e, d) { if (d.fatal) fail("PLAYER_ERROR_CONNECTION_FAILED"); }); h.loadSource(av.u); h.attachMedia(v); } else v.src = av.u;
    },
    play: function () { need("play", ["READY", "PAUSED", "PLAYING"]); s = "PLAYING"; ALL.forEach(function (o) { if (o !== av && (window.ONE_PATH || o.path === av.path || window.PAIR_STORE && !o.id !== !av.id)) o.hush(); }); v.play().catch(function () { }); clearInterval(t); t = setInterval(function () { if (s === "PLAYING" && L.oncurrentplaytime && v.currentTime > 0) { L.oncurrentplaytime(Math.floor(v.currentTime * 1000)); if (!av.mute && L.onsubtitlechange) L.onsubtitlechange("1500", "- This is a line of <i>subtitles</i>,<br>and its second line " + Math.floor(v.currentTime), "0", ""); } }, 500); },
    pause: function () { need("pause", ["PLAYING", "PAUSED"]); s = "PAUSED"; v.pause(); }, stop: function () { need("stop", ["NONE", "IDLE", "READY", "PLAYING", "PAUSED"]); if (s !== "NONE") s = "IDLE"; clean(); },
    seekTo: function (ms, ok) { need("seekTo", ANY); v.currentTime = ms / 1000; setTimeout(ok || function () { }, 50); }, getDuration: function () { need("getDuration", RUN); return v.duration === Infinity ? 0 : Math.floor(v.duration * 1000); }, getCurrentTime: function () { if (s === "NONE" || !v) return 0; return Math.floor(v.currentTime * 1000); },
    getState: function () { return s; }, getTotalTrackInfo: function () { need("getTotalTrackInfo", RUN); return [{ index: 0, type: "VIDEO", extra_info: "{}" }, { index: 1, type: "AUDIO", extra_info: "{\"language\":\"ara\"}" }, { index: 2, type: "AUDIO", extra_info: "{\"language\":\"eng\"}" }, { index: 3, type: "TEXT", extra_info: "{\"track_lang\":\"ara\"}" }]; },
    getCurrentStreamInfo: function () { need("getCurrentStreamInfo", RUN); return [{ index: 0, type: "VIDEO", extra_info: JSON.stringify({ fourCC: "H264", Width: "1920", Height: "1080" }) }, { index: av.aud || 1, type: "AUDIO", extra_info: JSON.stringify({ fourCC: "AACL", channels: "2", language: av.aud === 2 ? "eng" : "ara" }) }]; }, setSelectTrack: function (a, b) { need("setSelectTrack", ["PLAYING", "PAUSED"]); calls.push("track " + a + b); if (a === "AUDIO") av.aud = b; else av.txt = b; }
  };
  function clean() { clearInterval(t); if (h) { h.destroy(); h = null; } if (v) { v.pause(); v.removeAttribute("src"); v.remove(); v = null; } }
  function put() { if (v && av.r) { v.style.left = av.r[0] + "px"; v.style.top = av.r[1] + "px"; v.style.width = av.r[2] + "px"; v.style.height = av.r[3] + "px"; } }
  ALL.push(av); return av; }
  window.webapis = { avplay: mk(""), avplaystore: { getPlayer: function () { if (ALL.length > 4) throw new Error("four at the most"); return mk(String(ALL.length)); } }, productinfo: { getDuid: function () { return "TESTDUID1234"; }, getRealModel: function () { return "QN65Q70CAFXZA"; }, getModel: function () { return "23_PONTUSM_QTV"; } }, appcommon: { AppCommonScreenSaverState: { SCREEN_SAVER_OFF: 0, SCREEN_SAVER_ON: 1 }, setScreenSaver: function (x) { calls.push("saver" + x); } } };
  window.tizen = { tvinputdevice: { registerKey: function (k) { (window.KEYSREG = window.KEYSREG || []).push(k); } }, application: { getCurrentApplication: function () { return { exit: function () { window.EXITED = 1; } }; } } };
})();
