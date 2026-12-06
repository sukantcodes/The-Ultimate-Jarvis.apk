(function () {
  'use strict';
  var $ = function (id) { return document.getElementById(id); };
  var RW = 42, CH = 24, MAXC = 200, MAXR = 5000;
  var body = $('body'), sizer = $('sizer'), sheetEl = $('sheet'), colsEl = $('cols'), rowsEl = $('rows');
  var view = document.createElement('div'); view.id = 'view'; sheetEl.appendChild(view);
  var regs = ['r0', 'r1', 'r2', 'r3'].map(function (n) { var d = document.createElement('div'); d.className = 'reg'; d.id = n; view.appendChild(d); return d; });
  var hf = document.createElement('div'), hs = document.createElement('div'), rf = document.createElement('div'), rs = document.createElement('div');
  [hf, hs, rf, rs].forEach(function (d) { d.className = 'reg'; });
  colsEl.appendChild(hf); colsEl.appendChild(hs); rowsEl.appendChild(rf); rowsEl.appendChild(rs);

  var styles = BOOK.styles || [''], sheets = BOOK.sheets || [];
  var zoom = 1, active = -1, S = null, sel = { r: 0, c: 0 }, pending = false;
  var styleCache = {};

  function letters(c) { var s = ''; c++; while (c > 0) { var m = (c - 1) % 26; s = String.fromCharCode(65 + m) + s; c = Math.floor((c - 1) / 26); } return s; }
  function esc(t) { return String(t).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;'); }

  function css(i) {
    var key = i + ':' + zoom;
    if (styleCache[key] !== undefined) return styleCache[key];
    var raw = styles[i] || '', found = false;
    var out = raw.replace(/font-size:([\d.]+)px/, function (m, v) { found = true; return 'font-size:' + (parseFloat(v) * zoom).toFixed(2) + 'px'; });
    if (!found) out += 'font-size:' + (14.67 * zoom).toFixed(2) + 'px;';
    out = out.replace(/padding-left:(\d+)px/, function (m, v) { return 'padding-left:' + (v * zoom).toFixed(0) + 'px'; });
    return (styleCache[key] = out);
  }

  /* ---------- one sheet's geometry ---------- */
  function build(sh) {
    var g = { sh: sh, fr: Math.min(sh.fr || 0, 60), fc: Math.min(sh.fc || 0, 30), cells: {}, rowH: {}, merge: {}, cover: {} };
    g.nc = Math.min(MAXC, Math.max(sh.maxC + 4, 26)); g.nr = Math.min(MAXR, Math.max(sh.maxR + 24, 60));
    sh.rows.forEach(function (r) {
      var row = {}; r[2].forEach(function (c) { row[c[0]] = c; });
      g.cells[r[0]] = row; if (r[1] > 0) g.rowH[r[0]] = r[1];
    });
    sh.merges.forEach(function (m) {
      g.merge[m[0] + ':' + m[1]] = m;
      for (var r = m[0]; r <= m[2] && r - m[0] < 400; r++) for (var c = m[1]; c <= m[3] && c - m[1] < 60; c++) if (r !== m[0] || c !== m[1]) g.cover[r + ':' + c] = 1;
    });
    var cw = new Array(g.nc), hid = {};
    (sh.hc || []).forEach(function (c) { hid[c] = 1; });
    for (var c = 0; c < g.nc; c++) cw[c] = hid[c] ? 0 : sh.dw;
    sh.cols.forEach(function (x) { for (var c = x[0]; c <= x[1] && c < g.nc; c++) if (!hid[c]) cw[c] = x[2]; });
    g.cw = cw;
    g.cf = (sh.cf || []).map(function (f) {
      var lo = Infinity, hi = -Infinity;
      for (var r = f[0]; r <= f[2] && r < f[0] + 5000; r++) for (var c = f[1]; c <= f[3]; c++) {
        var d = g.cells[r] && g.cells[r][c];
        if (d && d[3] === 1) { var v = parseFloat(String(d[1]).replace(/[^0-9.\-]/g, '')); if (isFinite(v)) { if (v < lo) lo = v; if (v > hi) hi = v; } }
      }
      return { r: f, lo: lo, hi: hi };
    });
    return g;
  }

  function layout() {
    var g = S, x = 0, y = 0, i;
    g.colX = new Float64Array(g.nc + 1); g.rowY = new Float64Array(g.nr + 1);
    for (i = 0; i < g.nc; i++) { g.colX[i] = x; x += g.cw[i] * zoom; } g.colX[g.nc] = x;
    for (i = 0; i < g.nr; i++) {
      g.rowY[i] = y;
      var h = g.rowH[i] !== undefined ? g.rowH[i] : g.sh.dh;
      y += (h < 0.5 ? 0 : h) * zoom;
    }
    g.rowY[g.nr] = y;
    g.fx = g.colX[g.fc]; g.fy = g.rowY[g.fr];
    sizer.style.width = Math.max(1, g.colX[g.nc] - g.fx) + 'px';
    sizer.style.height = Math.max(1, g.rowY[g.nr] - g.fy) + 'px';
  }

  function find(arr, n, v) { var lo = 0, hi = n - 1; while (lo < hi) { var mid = (lo + hi + 1) >> 1; if (arr[mid] <= v) lo = mid; else hi = mid - 1; } return lo; }

  /* ---------- drawing ---------- */
  function cellHtml(g, r, c, ox, oy, extraRight) {
    var key = r + ':' + c;
    if (g.cover[key]) return '';
    var d = g.cells[r] && g.cells[r][c], m = g.merge[key];
    var x = g.colX[c] - ox, y = g.rowY[r] - oy;
    var w = (m ? g.colX[Math.min(m[3] + 1, g.nc)] : g.colX[c + 1]) - g.colX[c];
    var h = (m ? g.rowY[Math.min(m[2] + 1, g.nr)] : g.rowY[r + 1]) - g.rowY[r];
    if (w <= 0 || h <= 0) return '';
    var selected = (sel.r === r && sel.c === c);
    if (!d && !m) {
      return '<div class="c e' + (selected ? ' sel' : '') + '" style="left:' + x + 'px;top:' + y + 'px;width:' + w + 'px;height:' + h + 'px"></div>';
    }
    var text = d ? d[1] : '', s = d ? d[2] : 0, kind = d ? d[3] : 0;
    var st = styles[s] || '', cls = 'c' + (kind === 1 ? ' n' : kind === 2 ? ' b' : '') + (selected ? ' sel' : '');
    var wrap = st.indexOf('white-space:normal') >= 0, align = /text-align:(left|center|right)/.exec(st);
    // Text that does not fit spills over empty cells to its right, as in Excel.
    if (text && !wrap && kind === 0 && (!align || align[1] === 'left') && !m) {
      var tw = text.length * 7.4 * zoom, k = c + 1, room = w;
      while (room < tw && k < g.nc && k < c + 40 && !(g.cells[r] && g.cells[r][k] && g.cells[r][k][1] !== '') && !g.cover[r + ':' + k]) { room += g.colX[k + 1] - g.colX[k]; k++; }
      w = Math.max(w, Math.min(room, tw + 8));
    }
    if (kind === 1 && text && text.length * 7.4 * zoom > w - 6) {
      var plain = /^-?\d+\.\d+$/.test(text), fit = text;
      if (plain) { var dec = text.split('.')[1].length; while (dec > 0 && fit.length * 7.4 * zoom > w - 6) { dec--; fit = parseFloat(text).toFixed(dec); } }
      text = fit.length * 7.4 * zoom > w - 6 ? new Array(Math.max(1, Math.floor((w - 6) / (7.4 * zoom)))).join('#') : fit;
    }
    var extra = '';
    if (kind === 1 && g.cf.length) extra = scale(g, r, c, text, st);
    return '<div class="' + cls + '" style="left:' + x + 'px;top:' + y + 'px;width:' + w + 'px;height:' + h + 'px;' + css(s) + extra + '"><span>' + esc(text) + '</span></div>';
  }

  /* Data bars and colour scales from the sheet's conditional formats. */
  function mix(a, b, t) {
    function p(h) { return [1, 3, 5].map(function (i) { return parseInt(h.substr(i, 2), 16); }); }
    var x = p(a), y = p(b); return 'rgb(' + x.map(function (v, i) { return Math.round(v + (y[i] - v) * t); }).join(',') + ')';
  }
  function scale(g, r, c, text, st) {
    var v = parseFloat(String(text).replace(/[^0-9.\-]/g, ''));
    if (!isFinite(v)) return '';
    for (var i = 0; i < g.cf.length; i++) {
      var f = g.cf[i], z = f.r;
      if (r < z[0] || r > z[2] || c < z[1] || c > z[3] || f.hi === -Infinity) continue;
      var t = f.hi === f.lo ? 1 : (v - f.lo) / (f.hi - f.lo), cols = z.slice(5);
      if (z[4] === 'bar') {
        var base = (/background:([^;]+);/.exec(st) || [0, '#fff'])[1], pct = Math.round(8 + t * 90);
        return 'background:linear-gradient(90deg,' + cols[0] + ' 0%,' + mix(cols[0], '#ffffff', 0.35) + ' ' + pct + '%,' + base + ' ' + pct + '%);';
      }
      if (cols.length >= 3) return 'background:' + (t < 0.5 ? mix(cols[0], cols[1], t * 2) : mix(cols[1], cols[2], (t - 0.5) * 2)) + ';';
      return 'background:' + mix(cols[0], cols[cols.length - 1], t) + ';';
    }
    return '';
  }

  /* Charts sit above the cells they cover; each one is built once and moved into place on every draw. */
  function placeCharts(g, region, ox, oy) {
    if (!g.sh.charts || !g.sh.charts.length) return;
    if (!g.chartEls) g.chartEls = g.sh.charts.map(function (ch) {
      var d = document.createElement('div'); d.className = 'chart'; d.innerHTML = ch[4]; return d;
    });
    g.sh.charts.forEach(function (ch, i) {
      var el = g.chartEls[i], x = g.colX[ch[1]] - ox, y = g.rowY[ch[0]] - oy;
      el.style.cssText = 'left:' + x + 'px;top:' + y + 'px;width:' + (g.colX[ch[3]] - g.colX[ch[1]]) + 'px;height:' + (g.rowY[ch[2]] - g.rowY[ch[0]]) + 'px';
      region.appendChild(el);
    });
  }

  function paint(el, g, r0, r1, c0, c1, ox, oy) {
    var out = [];
    for (var r = r0; r <= r1; r++) { if (g.rowY[r + 1] - g.rowY[r] <= 0) continue; for (var c = c0; c <= c1; c++) out.push(cellHtml(g, r, c, ox, oy)); }
    el.innerHTML = out.join('');
  }

  function header(el, g, from, to, horizontal, off, pos) {
    var out = [];
    for (var i = from; i <= to; i++) {
      if (horizontal) {
        var w = g.colX[i + 1] - g.colX[i]; if (w <= 0) continue;
        out.push('<div class="h' + (sel.c === i ? ' on' : '') + '" style="left:' + (g.colX[i] - off) + 'px;top:0;width:' + w + 'px;height:' + CH + 'px">' + letters(i) + '</div>');
      } else {
        var h = g.rowY[i + 1] - g.rowY[i]; if (h <= 0) continue;
        out.push('<div class="h hr' + (sel.r === i ? ' on' : '') + '" style="top:' + (g.rowY[i] - off) + 'px;left:0;height:' + h + 'px;width:' + RW + 'px">' + (i + 1) + '</div>');
      }
    }
    el.innerHTML = out.join('');
  }

  function draw() {
    pending = false;
    var g = S; if (!g) return;
    var vw = body.clientWidth, vh = body.clientHeight, sl = body.scrollLeft, st = body.scrollTop;
    var fx = g.fx, fy = g.fy;
    var c0 = Math.max(g.fc, find(g.colX, g.nc, fx + sl)), c1 = Math.max(c0, find(g.colX, g.nc, fx + sl + vw));
    var r0 = Math.max(g.fr, find(g.rowY, g.nr, fy + st)), r1 = Math.max(r0, find(g.rowY, g.nr, fy + st + vh));
    var set = function (el, l, t, w, h) { el.style.left = l + 'px'; el.style.top = t + 'px'; el.style.width = w + 'px'; el.style.height = h + 'px'; };
    set(regs[0], 0, 0, fx, fy); set(regs[1], fx, 0, vw + RW, fy); set(regs[2], 0, fy, fx, vh + CH); set(regs[3], fx, fy, vw + RW, vh + CH);
    // The main region scrolls: its cells are placed relative to the region's own origin.
    paint(regs[3], g, r0, r1, c0, c1, fx + sl, fy + st);
    placeCharts(g, regs[3], fx + sl, fy + st);
    if (g.fr) paint(regs[1], g, 0, g.fr - 1, c0, c1, fx + sl, 0); else regs[1].innerHTML = '';
    if (g.fc) paint(regs[2], g, r0, r1, 0, g.fc - 1, 0, fy + st); else regs[2].innerHTML = '';
    if (g.fr && g.fc) paint(regs[0], g, 0, g.fr - 1, 0, g.fc - 1, 0, 0); else regs[0].innerHTML = '';
    set(hf, 0, 0, fx, CH); set(hs, fx, 0, vw + RW, CH); set(rf, 0, 0, RW, fy); set(rs, 0, fy, RW, vh + CH);
    header(hs, g, c0, c1, true, fx + sl); header(hf, g, 0, Math.max(-1, g.fc - 1), true, 0);
    header(rs, g, r0, r1, false, fy + st); header(rf, g, 0, Math.max(-1, g.fr - 1), false, 0);
  }

  function schedule() { if (!pending) { pending = true; requestAnimationFrame(draw); } }

  /* ---------- selection and the formula bar ---------- */
  function select(r, c) {
    var g = S, m = null;
    for (var key in g.merge) { var mm = g.merge[key]; if (r >= mm[0] && r <= mm[2] && c >= mm[1] && c <= mm[3]) { m = mm; break; } }
    if (m) { r = m[0]; c = m[1]; }
    sel = { r: r, c: c };
    var d = g.cells[r] && g.cells[r][c];
    $('name').textContent = letters(c) + (r + 1);
    $('formula').textContent = d ? (d[4] || d[1]) : '';
    draw();
  }

  body.addEventListener('click', function (e) {
    var g = S; if (!g) return;
    var rect = body.getBoundingClientRect(), x = e.clientX - rect.left, y = e.clientY - rect.top;
    var cx = x < g.fx ? x : x + body.scrollLeft, cy = y < g.fy ? y : y + body.scrollTop;
    select(find(g.rowY, g.nr, cy), find(g.colX, g.nc, cx));
  });
  body.addEventListener('scroll', schedule, { passive: true });
  window.addEventListener('resize', schedule);

  /* ---------- zoom: buttons and a two-finger pinch ---------- */
  function setZoom(z) {
    z = Math.max(0.4, Math.min(3, Math.round(z * 100) / 100));
    if (z === zoom || !S) return;
    var g = S, cx = (body.scrollLeft + g.fx) / zoom, cy = (body.scrollTop + g.fy) / zoom;
    zoom = z; styleCache = {}; layout();
    body.scrollLeft = Math.max(0, cx * zoom - g.fx); body.scrollTop = Math.max(0, cy * zoom - g.fy);
    $('zval').textContent = Math.round(zoom * 100) + '%';
    draw();
  }
  $('zin').onclick = function () { setZoom(zoom + 0.15); };
  $('zout').onclick = function () { setZoom(zoom - 0.15); };
  var pinch = null;
  function dist(t) { var dx = t[0].clientX - t[1].clientX, dy = t[0].clientY - t[1].clientY; return Math.sqrt(dx * dx + dy * dy); }
  body.addEventListener('touchstart', function (e) { if (e.touches.length === 2) pinch = { d: dist(e.touches), z: zoom }; }, { passive: true });
  body.addEventListener('touchmove', function (e) {
    if (pinch && e.touches.length === 2) { e.preventDefault(); setZoom(pinch.z * dist(e.touches) / pinch.d); }
  }, { passive: false });
  body.addEventListener('touchend', function (e) { if (e.touches.length < 2) pinch = null; }, { passive: true });

  /* ---------- sheet tabs ---------- */
  function open(i) {
    if (i === active || !sheets[i]) return;
    active = i; S = build(sheets[i]); sel = { r: 0, c: 0 };
    var tabs = $('tabs').children; for (var k = 0; k < tabs.length; k++) tabs[k].className = 'tab' + (k === i ? ' on' : '');
    layout(); body.scrollLeft = 0; body.scrollTop = 0;
    $('name').textContent = 'A1'; $('formula').textContent = (S.cells[0] && S.cells[0][0]) ? (S.cells[0][0][4] || S.cells[0][0][1]) : '';
    draw();
  }

  sheets.forEach(function (sh, i) {
    var t = document.createElement('div'); t.className = 'tab'; t.textContent = sh.name;
    t.onclick = function () { open(i); t.scrollIntoView({ inline: 'nearest', block: 'nearest' }); };
    $('tabs').appendChild(t);
  });
  window.sheetGrid = { open: open, zoom: setZoom };
  open(0);
})();
