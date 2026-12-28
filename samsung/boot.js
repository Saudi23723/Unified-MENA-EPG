/* SAUDI.TV for Samsung TVs (owner, 27 Dec 2026): the installed part. It opens the newest screens from our site, so a fix
 * reaches the TV without installing again; with no answer in 8 seconds, or a copy that does not start, its own copy opens. */
(function () {
  "use strict";
  var SITE = "https://saudi1.1saifsaudi.workers.dev/tv/samsung.js", own = false;
  if (window.SAUDI_TEST && window.SAUDI_TEST.live !== undefined) SITE = window.SAUDI_TEST.live;
  window.SAUDI_APP = { v: "1.0.0", from: "site" };
  function add(src, end) {
    var s = document.createElement("script"); s.charset = "utf-8"; s.src = src;
    s.onload = function () { end(!!window.SAUDI_OK); }; s.onerror = function () { end(false); };
    document.body.appendChild(s);
  }
  function mine() {
    if (own || window.SAUDI_OK) return;
    own = true; window.SAUDI_ON = 0; window.SAUDI_APP.from = "app";
    add("app.js", function (ok) { if (!ok) { var m = document.getElementById("bootmsg"); if (m) m.textContent = "Could not start. Close the app and open it again."; } });
  }
  setTimeout(mine, 8000);
  add(SITE + "?t=" + Math.floor(Date.now() / 300000), function (ok) { if (!ok) mine(); });
})();
