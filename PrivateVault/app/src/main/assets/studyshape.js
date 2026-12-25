// The words of a question set out as the page shows them. The capture reads a page's words into one line; this
// is given those words, finds them on the page, and gives them back with the page's own lines, blank lines and
// columns, by where every piece of text stands on the screen. No word is ever changed: what does not hold the
// same words comes back empty, and the line as it was read is kept.
// In: a list of texts. Out: { t: a list as long, im: the little pictures }; "\n" ends a line, "␉" goes to the next
// column, and a picture standing in the sentence (a fraction, a chart's sign) is one letter, U+E000 + its place in im.
(function(fields){
  var TAB = '\u2409', SKIP = {script:1,style:1,noscript:1,template:1,select:1,textarea:1,svg:1,canvas:1,iframe:1,option:1};
  var im = [], known = new Map();
  // A picture in the line of words: its letter, or '' for the site's own furniture and for what cannot be read.
  function picture(e){
    if (known.has(e)) return known.get(e);
    var r = e.getBoundingClientRect(), c = '', src = e.currentSrc || e.src || '', alt = (e.alt || '').trim();
    if (e.getAttribute('data-sb-k') === null && r.width >= 6 && r.height >= 8 && r.width <= 320 && r.height <= 110 && im.length < 40 &&
        !/spacer|blank\.|pixel|\/icons?\/|\/images\/tp5\/|\/logo|arrow|video/i.test(src + ' ' + e.id + ' ' + e.className) &&
        !(e.closest && e.closest('button,nav,header,footer'))){
      var d = '';
      try {
        var k = Math.min(1, 480 / Math.max(e.naturalWidth || r.width, 1)), cv = document.createElement('canvas');
        cv.width = Math.max(1, Math.round((e.naturalWidth || r.width) * k)); cv.height = Math.max(1, Math.round((e.naturalHeight || r.height) * k));
        var g = cv.getContext('2d'); g.fillStyle = '#fff'; g.fillRect(0, 0, cv.width, cv.height); g.drawImage(e, 0, 0, cv.width, cv.height);
        d = cv.toDataURL('image/png').split('base64,')[1] || '';
      } catch (x) {}
      if (d || /^http/.test(src)){
        c = String.fromCharCode(0xE000 + im.length);
        im.push({ d: d, u: d ? '' : src, a: alt, s: Math.round(r.height / (parseFloat(getComputedStyle(e.parentElement).fontSize) || 16) * 100) / 100 });
      }
    }
    known.set(e, c); return c;
  }
  function seen(el){
    if (!el.getClientRects || el.getClientRects().length === 0) return false;
    var st = getComputedStyle(el);
    if (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0') return false;
    var r = el.getBoundingClientRect();
    // Words for screen readers only, squeezed into a point.
    return !(st.position === 'absolute' && r.width <= 2 && r.height <= 2);
  }
  // Every line of its own on the page (a paragraph, a cell, what a <br> ends), with its place.
  function pieces(root){
    var ps = [], cur = null;
    function end(){ if (cur && /\S/.test(cur.t.replace(/[\u0001\u0002]/g, ''))) ps.push(cur); cur = null; }
    function text(n, el, pre, lead){
      var parts = pre ? n.textContent.split('\n') : [n.textContent], at = 0;
      for (var i = 0; i < parts.length; i++){
        if (i > 0) end();
        var raw = parts[i], from = at; at += raw.length + 1;
        if (!/[^\s\u00a0]/.test(raw)){ if (cur && raw) cur.t += /\u00a0{3,}/.test(raw) ? TAB : ' '; continue; }
        var g = document.createRange(); g.setStart(n, from); g.setEnd(n, from + raw.length);
        var rs = [].filter.call(g.getClientRects(), function(r){ return r.width > 0.5 && r.height > 2; });
        if (!rs.length) continue;
        var a = rs[0], z = rs[rs.length - 1], t = raw.replace(/[\u00a0 \t]*\u00a0[\u00a0 \t]{2,}/g, TAB);
        if (pre) t = t.replace(/\t+| {3,}/g, TAB);
        t = t.replace(/[\s\u00a0]+/g, ' ');
        if (!cur) cur = { t: lead || '', x: a.left, y: a.top, h: a.height, r: a.right, b: a.bottom, cell: el.closest('td,th') };
        // Two words set far apart on one line are two columns, not a sentence.
        else if (cur.last && Math.abs(a.top - cur.last.top) < a.height * .5 && a.left - cur.last.right > a.height * 1.6 && cur.t.length < 90) t = TAB + t;
        cur.t += t; cur.last = z;
        for (var k = 0; k < rs.length; k++){ cur.x = Math.min(cur.x, rs[k].left); cur.r = Math.max(cur.r, rs[k].right); cur.b = Math.max(cur.b, rs[k].bottom); }
        lead = '';
      }
      return lead;
    }
    function go(el, lead, depth){
      var pre = /^pre/.test(getComputedStyle(el).whiteSpace), no = el.tagName === 'OL' ? (el.start || 1) : 0;
      for (var c = el.firstChild; c; c = c.nextSibling){
        if (c.nodeType === 3){ var had = lead; lead = text(c, el, pre, lead); if (had && !lead && cur) cur.lead = 1; continue; }
        if (c.nodeType !== 1) continue;
        var tg = c.tagName.toLowerCase();
        if (tg === 'br'){ end(); continue; }
        if (tg === 'img'){
          if (!seen(c)) continue;
          var ch = picture(c), q = c.getBoundingClientRect();
          // Where a picture stands between two words there is no gap of a column.
          if (!ch){ if (cur && !/spacer|blank\.|pixel/i.test(c.currentSrc || c.src || '')) cur.last = null; continue; }
          if (!cur){ cur = { t: lead || '', x: q.left, y: q.top, h: Math.min(q.height, 24), r: q.right, b: q.bottom, cell: el.closest('td,th') }; if (lead) cur.lead = 1; lead = ''; }
          cur.t += ch; cur.last = null; cur.r = Math.max(cur.r, q.right); cur.b = Math.max(cur.b, q.bottom);
          continue;
        }
        if (SKIP[tg]){ if (cur && /svg|canvas/.test(tg) && seen(c)) cur.last = null; continue; }
        if (!seen(c)) continue;
        var st = getComputedStyle(c);
        if (/^inline/.test(st.display) && st.display !== 'inline-table' && st.float === 'none' && !/absolute|fixed/.test(st.position)){ lead = go(c, lead, depth); continue; }
        end();
        var m = lead, d = depth;
        if (tg === 'ol' || tg === 'ul') d++;
        if (tg === 'li' && st.display === 'list-item' && st.listStyleType !== 'none'){
          var n = c.value > 0 && el.tagName === 'OL' ? c.value : (no || 1), ty = st.listStyleType, s;
          if (/alpha|latin/.test(ty)){ s = String.fromCharCode(96 + ((n - 1) % 26) + 1) + '.'; if (/upper/.test(ty)) s = s.toUpperCase(); }
          else if (/roman/.test(ty)){ s = (['i','ii','iii','iv','v','vi','vii','viii','ix','x','xi','xii'][n - 1] || n) + '.'; if (/upper/.test(ty)) s = s.toUpperCase(); }
          else if (/decimal/.test(ty)) s = n + '.'; else s = '\u2022';
          no = n + 1;
          m = '\u0001' + new Array(Math.max(1, d)).join('\u2003\u2003') + s + ' \u0002';
        }
        go(c, m, d); lead = ''; end();
      }
      return lead;
    }
    go(root, '', 0); end();
    return ps;
  }
  // The pieces laid in lines, top to bottom, left to right.
  function lay(root){
    var ps = pieces(root), rows = [];
    // The cells of one row belong on one line, however tall each of them stands.
    var per = new Map();
    ps.forEach(function(p){ if (p.cell) per.set(p.cell, (per.get(p.cell) || 0) + 1); });
    var tops = new Map();
    ps.forEach(function(p){
      var tr = p.cell && p.cell.parentElement; if (!tr) return;
      for (var i = 0; i < tr.children.length; i++) if ((per.get(tr.children[i]) || 0) > 1) return;
      p.tr = tr; tops.set(tr, Math.min(tops.has(tr) ? tops.get(tr) : 1e9, p.y));
    });
    ps.forEach(function(p, i){ p.i = i; p.k = p.tr ? tops.get(p.tr) : p.y; });
    ps.sort(function(a, b){ return a.k - b.k || a.x - b.x || a.i - b.i; });
    ps.forEach(function(p){
      var w = rows[rows.length - 1];
      var side = w && w.every(function(q){ return p.x >= q.r - 2 || p.r <= q.x + 2; });
      if (w && side && ((p.tr && p.tr === w[0].tr) || Math.abs(p.k - w[0].k) < Math.min(p.h, w[0].h) * .55)) w.push(p);
      else rows.push([p]);
    });
    rows.forEach(function(w){ w.sort(function(a, b){ return a.x - b.x; }); });
    var out = [], bottom = null;
    function gap(w){ var y = Math.min.apply(null, w.map(function(p){ return p.y; })); if (bottom !== null && y - bottom > w[0].h * .75) out.push(''); bottom = Math.max.apply(null, w.map(function(p){ return p.b; })); }
    for (var i = 0; i < rows.length;){
      var j = i; while (j < rows.length && rows[j].length > 1) j++;
      if (j === i){ gap(rows[i]); out.push(rows[i][0].t); i++; continue; }
      // A figure standing alone under a column (a total) is of the table too.
      var minR = Math.min.apply(null, rows.slice(i, j).map(function(w){ return w[0].r; }));
      while (j < rows.length && (rows[j].length > 1 || (rows[j][0].x > minR && rows[j][0].r - rows[j][0].x < 160))) j++;
      var part = rows.slice(i, j), spans = [];
      part.forEach(function(w){ w.forEach(function(p){ spans.push([p.x, p.r]); }); });
      spans.sort(function(a, b){ return a[0] - b[0]; });
      var cols = [];
      spans.forEach(function(s){ var c = cols[cols.length - 1]; if (c && s[0] < c[1] - 1) c[1] = Math.max(c[1], s[1]); else cols.push([s[0], s[1]]); });
      var col = function(p){ for (var c = 0; c < cols.length; c++) if (p.x < cols[c][1] && p.r > cols[c][0]) return c; return 0; };
      var clash = part.some(function(w){ var u = {}; return w.some(function(p){ var c = col(p); if (u[c]) return true; u[c] = 1; return false; }); });
      part.forEach(function(w){
        gap(w);
        if (clash){ out.push(w.map(function(p){ return p.t.trim(); }).join(TAB)); return; }
        var cs = []; w.forEach(function(p){ cs[col(p)] = p.t.trim(); });
        var s = ''; for (var c = 0; c < cs.length; c++) s += (c ? TAB : '') + (cs[c] || ''); out.push(s);
      });
      i = j;
    }
    return out.join('\n');
  }
  var VOID = /[\s\u00a0\u200b\u2060\u2409\ue000-\ue0ff|]/;
  function key(t){ var s = ''; for (var i = 0; i < t.length; i++) if (!VOID.test(t[i])) s += t[i]; return s; }
  function count(s){ var m = {}; for (var i = 0; i < s.length; i++) m[s[i]] = (m[s[i]] || 0) + 1; return m; }
  function holds(big, small){ var a = count(big), b = count(small); for (var k in b) if ((a[k] || 0) < b[k]) return false; return true; }
  // The smallest box holding all of it.
  function home(k){
    var h = k.slice(0, 22), t = k.slice(-22), el = document.body, on = true;
    function has(e){ var s = key(e.innerText || ''), a = s.indexOf(h); return a >= 0 && s.lastIndexOf(t) >= 0 && s.length >= k.length * .98; }
    if (!has(el)) return null;
    while (on){ on = false; for (var i = 0; i < el.children.length; i++){ var c = el.children[i]; if (!SKIP[c.tagName.toLowerCase()] && c.innerText && has(c)){ el = c; on = true; break; } } }
    return el;
  }
  function fit(k, laid, marks){
    var s = '', at = [], off = false;
    for (var i = 0; i < laid.length; i++){
      var c = laid[i];
      if (c === '\u0001'){ off = true; continue; } if (c === '\u0002'){ off = false; continue; }
      if ((off && !marks) || VOID.test(c)) continue;
      s += c; at.push(i);
    }
    var a = s.indexOf(k), z = a + k.length;
    if (a < 0){
      // The same words read in another order (two columns read one after the other), or with one dropped.
      a = s.indexOf(k.slice(0, 22)); if (a < 0) a = 0;
      var t = s.lastIndexOf(k.slice(-22)); z = t >= a ? t + Math.min(22, k.length) : s.length;
      if (z - a < k.length) z = Math.min(s.length, a + k.length);
      var got = s.slice(a, z);
      if (got.length > k.length * 1.15 + 8 || !holds(got, k) || /Answer\(?[A-E]\)?is|Question:\d|MarkForReview/i.test(got)) return '';
    }
    var from = at[a], to = at[z - 1] + 1;
    // A list's own number in front of the first word goes with it.
    var o = laid.lastIndexOf('\u0001', from), e = laid.lastIndexOf('\u0002', from);
    if (o >= 0 && e > o && !/\S/.test(laid.slice(e + 1, from))) from = o;
    // So does a picture at either end of it.
    var pre = laid.slice(0, from).match(/(?:[\ue000-\ue0ff][ \u00a0]*)+$/); if (pre) from -= pre[0].length;
    var post = laid.slice(to).match(/^(?:[ \u00a0\n]*[\ue000-\ue0ff])+/); if (post) to += post[0].length;
    return laid.slice(from, to).replace(/[\u0001\u0002]/g, '');
  }
  var res = fields.map(function(f){
    try {
      var k = key(f || ''); if (k.length < 2) return '';
      var el = home(k); if (!el) return '';
      var laid = lay(el), r = fit(k, laid, false) || fit(k, laid, true);
      r = r.split('\n').map(function(l){ return l.replace(/[ \u00a0]+/g, ' ').replace(/ ?\u2409 ?/g, TAB).replace(/[ \u2409]+$/, ''); }).join('\n').replace(/\n{3,}/g, '\n\n').replace(/^\n+|\n+$/g, '');
      return /[\n\u2409\ue000-\ue0ff]/.test(r) ? r : '';
    } catch (x) { return ''; }
  });
  return JSON.stringify({ t: res, im: im });
})
