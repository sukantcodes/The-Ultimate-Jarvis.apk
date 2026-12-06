(function () {
  'use strict';
  var $ = function (id) { return document.getElementById(id); };
  var RW = 42, CH = 24, MAXC = 200, MAXR = 5000;
  var BUF_R = 14, BUF_C = 5;
  var body = $('body'), sizer = $('sizer'), sheetEl = $('sheet'), colsEl = $('cols'), rowsEl = $('rows');
  var view = document.createElement('div'); view.id = 'view'; sheetEl.appendChild(view);

  function makeRegion(parent, id) {
    var d = document.createElement('div');
    d.className = 'reg';
    if (id) d.id = id;
    var layer = document.createElement('div');
    layer.className = 'reg-layer';
    d.appendChild(layer);
    parent.appendChild(d);
    return { box: d, layer: layer, win: null, tx: 0, ty: 0, ox: 0, oy: 0 };
  }

  var regs = ['r0', 'r1', 'r2', 'r3'].map(function (n) { return makeRegion(view, n); });
  var chartHost = document.createElement('div');
  chartHost.className = 'reg-layer';
  chartHost.style.zIndex = '3';
  regs[3].box.appendChild(chartHost);

  var hf = makeRegion(colsEl), hs = makeRegion(colsEl), rf = makeRegion(rowsEl), rs = makeRegion(rowsEl);

  var styles = BOOK.styles || [''], sheets = BOOK.sheets || [];
  var zoom = 1, active = -1, S = null, sel = { r: 0, c: 0 }, pending = false;

  var styleTag = document.createElement('style');
  document.head.appendChild(styleTag);
  var styleMeta = styles.map(function (raw) {
    var align = /text-align:(left|center|right)/.exec(raw);
    return {
      wrap: raw.indexOf('white-space:normal') >= 0,
      align: align ? align[1] : '',
      bg: (/background:([^;]+);/.exec(raw) || [0, '#fff'])[1]
    };
  });

  function updateStyleRules() {
    var rules = [];
    for (var i = 0; i < styles.length; i++) {
      var raw = styles[i] || '';
      var hasFs = false;
      var scaled = raw.replace(/font-size:([\d.]+)px/, function (_, v) {
        hasFs = true;
        return 'font-size:' + (parseFloat(v) * zoom).toFixed(2) + 'px';
      });
      if (!hasFs) scaled += 'font-size:' + (14.67 * zoom).toFixed(2) + 'px;';
      scaled = scaled.replace(/padding-left:(\d+)px/, function (_, v) {
        return 'padding-left:' + Math.round(v * zoom) + 'px';
      });
      rules.push('.s' + i + '{' + scaled + '}');
    }
    styleTag.textContent = rules.join('\n');
  }

  function letters(c) {
    var s = ''; c++;
    while (c > 0) { var m = (c - 1) % 26; s = String.fromCharCode(65 + m) + s; c = Math.floor((c - 1) / 26); }
    return s;
  }
  function esc(t) { return String(t).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;'); }

  function mix(a, b, t) {
    function p(h) { return [1, 3, 5].map(function (i) { return parseInt(h.substr(i, 2), 16); }); }
    var x = p(a), y = p(b);
    return 'rgb(' + x.map(function (v, i) { return Math.round(v + (y[i] - v) * t); }).join(',') + ')';
  }

  function build(sh) {
    var g = {
      sh: sh, fr: Math.min(sh.fr || 0, 60), fc: Math.min(sh.fc || 0, 30),
      cells: {}, rowH: {}, merge: {}, cover: {}, cfStyles: {}, chartEls: null
    };
    g.nc = Math.min(MAXC, Math.max(sh.maxC + 4, 26));
    g.nr = Math.min(MAXR, Math.max(sh.maxR + 24, 60));
    sh.rows.forEach(function (r) {
      var row = {}; r[2].forEach(function (c) { row[c[0]] = c; });
      g.cells[r[0]] = row; if (r[1] > 0) g.rowH[r[0]] = r[1];
    });
    sh.merges.forEach(function (m) {
      g.merge[m[0] + ':' + m[1]] = m;
      for (var r = m[0]; r <= m[2] && r - m[0] < 400; r++)
        for (var c = m[1]; c <= m[3] && c - m[1] < 60; c++)
          if (r !== m[0] || c !== m[1]) g.cover[r + ':' + c] = 1;
    });
    var cw = new Array(g.nc), hid = {};
    (sh.hc || []).forEach(function (c) { hid[c] = 1; });
    for (var c = 0; c < g.nc; c++) cw[c] = hid[c] ? 0 : sh.dw;
    sh.cols.forEach(function (x) { for (var k = x[0]; k <= x[1] && k < g.nc; k++) if (!hid[k]) cw[k] = x[2]; });
    g.cw = cw;

    // Precompute conditional formatting styles once per sheet instead of per-frame regex parsing.
    (sh.cf || []).forEach(function (f) {
      var lo = Infinity, hi = -Infinity, vals = [];
      for (var r = f[0]; r <= f[2] && r < f[0] + 5000; r++) {
        var rowMap = g.cells[r]; if (!rowMap) continue;
        for (var c = f[1]; c <= f[3]; c++) {
          var d = rowMap[c];
          if (d && d[3] === 1) {
            var v = parseFloat(String(d[1]).replace(/[^0-9.\-]/g, ''));
            if (isFinite(v)) {
              if (v < lo) lo = v;
              if (v > hi) hi = v;
              vals.push([r, c, v, d[2]]);
            }
          }
        }
      }
      if (hi === -Infinity) return;
      var cols = f.slice(5);
      vals.forEach(function (item) {
        var r = item[0], c = item[1], v = item[2], sIdx = item[3], key = r + ':' + c;
        if (g.cfStyles[key]) return;
        var t = hi === lo ? 1 : (v - lo) / (hi - lo);
        if (f[4] === 'bar') {
          var base = (styleMeta[sIdx] && styleMeta[sIdx].bg) || '#fff';
          var pct = Math.round(8 + t * 90);
          g.cfStyles[key] = 'background:linear-gradient(90deg,' + cols[0] + ' 0%,' + mix(cols[0], '#ffffff', 0.35) + ' ' + pct + '%,' + base + ' ' + pct + '%);';
        } else if (cols.length >= 3) {
          g.cfStyles[key] = 'background:' + (t < 0.5 ? mix(cols[0], cols[1], t * 2) : mix(cols[1], cols[2], (t - 0.5) * 2)) + ';';
        } else {
          g.cfStyles[key] = 'background:' + mix(cols[0], cols[cols.length - 1], t) + ';';
        }
      });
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

    chartHost.innerHTML = '';
    if (g.sh.charts && g.sh.charts.length) {
      g.sh.charts.forEach(function (ch) {
        var el = document.createElement('div');
        el.className = 'chart';
        el.innerHTML = ch[4];
        var cx = g.colX[ch[1]], cy = g.rowY[ch[0]];
        var cw = g.colX[ch[3]] - g.colX[ch[1]], chh = g.rowY[ch[2]] - g.rowY[ch[0]];
        el.style.cssText = 'left:' + cx + 'px;top:' + cy + 'px;width:' + cw + 'px;height:' + chh + 'px';
        chartHost.appendChild(el);
      });
    }
    invalidateAll();
  }

  function invalidateAll() {
    regs.forEach(function (r) { r.win = null; });
    hf.win = null; hs.win = null; rf.win = null; rs.win = null;
  }

  function find(arr, n, v) {
    var lo = 0, hi = n - 1;
    while (lo < hi) { var mid = (lo + hi + 1) >> 1; if (arr[mid] <= v) lo = mid; else hi = mid - 1; }
    return lo;
  }

  function cellHtml(g, r, c, ox, oy) {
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
    var meta = styleMeta[s] || { wrap: false, align: '' };
    var cls = 'c s' + s + (kind === 1 ? ' n' : kind === 2 ? ' b' : '') + (selected ? ' sel' : '');
    if (text && !meta.wrap && kind === 0 && (!meta.align || meta.align === 'left') && !m) {
      var tw = text.length * 7.4 * zoom, k = c + 1, room = w;
      while (room < tw && k < g.nc && k < c + 40 && !(g.cells[r] && g.cells[r][k] && g.cells[r][k][1] !== '') && !g.cover[r + ':' + k]) {
        room += g.colX[k + 1] - g.colX[k]; k++;
      }
      w = Math.max(w, Math.min(room, tw + 8));
    }
    if (kind === 1 && text && text.length * 7.4 * zoom > w - 6) {
      var plain = /^-?\d+\.\d+$/.test(text), fit = text;
      if (plain) {
        var dec = text.split('.')[1].length;
        while (dec > 0 && fit.length * 7.4 * zoom > w - 6) { dec--; fit = parseFloat(text).toFixed(dec); }
      }
      text = fit.length * 7.4 * zoom > w - 6 ? new Array(Math.max(1, Math.floor((w - 6) / (7.4 * zoom)))).join('#') : fit;
    }
    var extra = (kind === 1 && g.cfStyles[key]) ? g.cfStyles[key] : '';
    return '<div class="' + cls + '" style="left:' + x + 'px;top:' + y + 'px;width:' + w + 'px;height:' + h + 'px;' + extra + '"><span>' + esc(text) + '</span></div>';
  }

  function renderCellRegion(reg, g, r0, r1, c0, c1, targetOx, targetOy, useBufR, useBufC) {
    if (r1 < r0 || c1 < c0) {
      if (reg.win !== 'empty') { reg.layer.innerHTML = ''; reg.win = 'empty'; }
      return;
    }
    var w = reg.win;
    var inside = w && w !== 'empty' && r0 >= w.r0 && r1 <= w.r1 && c0 >= w.c0 && c1 <= w.c1;
    if (!inside) {
      var wr0 = useBufR ? Math.max(g.fr, r0 - BUF_R) : r0;
      var wr1 = useBufR ? Math.min(g.nr - 1, r1 + BUF_R) : r1;
      var wc0 = useBufC ? Math.max(g.fc, c0 - BUF_C) : c0;
      var wc1 = useBufC ? Math.min(g.nc - 1, c1 + BUF_C) : c1;
      var anchorX = g.colX[wc0], anchorY = g.rowY[wr0];
      var out = [];
      for (var r = wr0; r <= wr1; r++) {
        if (g.rowY[r + 1] - g.rowY[r] <= 0) continue;
        for (var c = wc0; c <= wc1; c++) out.push(cellHtml(g, r, c, anchorX, anchorY));
      }
      reg.layer.innerHTML = out.join('');
      reg.ox = anchorX;
      reg.oy = anchorY;
      reg.win = { r0: wr0, r1: wr1, c0: wc0, c1: wc1 };
    }
    var dx = Math.round((reg.ox - targetOx) * 100) / 100;
    var dy = Math.round((reg.oy - targetOy) * 100) / 100;
    if (reg.tx !== dx || reg.ty !== dy) {
      reg.tx = dx; reg.ty = dy;
      reg.layer.style.transform = 'translate3d(' + dx + 'px,' + dy + 'px,0)';
    }
  }

  function renderHeaderRegion(reg, g, from, to, horizontal, targetOff, useBuf) {
    if (to < from) {
      if (reg.win !== 'empty') { reg.layer.innerHTML = ''; reg.win = 'empty'; }
      return;
    }
    var w = reg.win;
    var inside = w && w !== 'empty' && from >= w.from && to <= w.to;
    if (!inside) {
      var limit = horizontal ? g.nc - 1 : g.nr - 1;
      var minStart = horizontal ? g.fc : g.fr;
      var buf = horizontal ? BUF_C : BUF_R;
      var wFrom = useBuf ? Math.max(minStart, from - buf) : from;
      var wTo = useBuf ? Math.min(limit, to + buf) : to;
      var anchor = horizontal ? g.colX[wFrom] : g.rowY[wFrom];
      var out = [];
      for (var i = wFrom; i <= wTo; i++) {
        if (horizontal) {
          var cw = g.colX[i + 1] - g.colX[i]; if (cw <= 0) continue;
          out.push('<div class="h' + (sel.c === i ? ' on' : '') + '" style="left:' + (g.colX[i] - anchor) + 'px;top:0;width:' + cw + 'px;height:' + CH + 'px">' + letters(i) + '</div>');
        } else {
          var rh = g.rowY[i + 1] - g.rowY[i]; if (rh <= 0) continue;
          out.push('<div class="h hr' + (sel.r === i ? ' on' : '') + '" style="top:' + (g.rowY[i] - anchor) + 'px;left:0;height:' + rh + 'px;width:' + RW + 'px">' + (i + 1) + '</div>');
        }
      }
      reg.layer.innerHTML = out.join('');
      reg.ox = anchor;
      reg.win = { from: wFrom, to: wTo };
    }
    var delta = Math.round((reg.ox - targetOff) * 100) / 100;
    if (horizontal) {
      if (reg.tx !== delta) { reg.tx = delta; reg.layer.style.transform = 'translate3d(' + delta + 'px,0,0)'; }
    } else {
      if (reg.ty !== delta) { reg.ty = delta; reg.layer.style.transform = 'translate3d(0,' + delta + 'px,0)'; }
    }
  }

  function setBox(reg, l, t, w, h) {
    var s = reg.box.style;
    if (reg._b === (l + ':' + t + ':' + w + ':' + h)) return;
    reg._b = l + ':' + t + ':' + w + ':' + h;
    s.left = l + 'px'; s.top = t + 'px'; s.width = w + 'px'; s.height = h + 'px';
  }

  function draw() {
    pending = false;
    var g = S; if (!g) return;
    var vw = body.clientWidth, vh = body.clientHeight, sl = body.scrollLeft, st = body.scrollTop;
    var fx = g.fx, fy = g.fy;
    var c0 = Math.max(g.fc, find(g.colX, g.nc, fx + sl)), c1 = Math.max(c0, find(g.colX, g.nc, fx + sl + vw));
    var r0 = Math.max(g.fr, find(g.rowY, g.nr, fy + st)), r1 = Math.max(r0, find(g.rowY, g.nr, fy + st + vh));

    setBox(regs[0], 0, 0, fx, fy);
    setBox(regs[1], fx, 0, vw + RW, fy);
    setBox(regs[2], 0, fy, fx, vh + CH);
    setBox(regs[3], fx, fy, vw + RW, vh + CH);

    renderCellRegion(regs[3], g, r0, r1, c0, c1, fx + sl, fy + st, true, true);
    chartHost.style.transform = 'translate3d(' + (-(fx + sl)) + 'px,' + (-(fy + st)) + 'px,0)';

    if (g.fr) renderCellRegion(regs[1], g, 0, g.fr - 1, c0, c1, fx + sl, 0, false, true);
    else renderCellRegion(regs[1], g, 0, -1, 0, -1, 0, 0, false, false);

    if (g.fc) renderCellRegion(regs[2], g, r0, r1, 0, g.fc - 1, 0, fy + st, true, false);
    else renderCellRegion(regs[2], g, 0, -1, 0, -1, 0, 0, false, false);

    if (g.fr && g.fc) renderCellRegion(regs[0], g, 0, g.fr - 1, 0, g.fc - 1, 0, 0, false, false);
    else renderCellRegion(regs[0], g, 0, -1, 0, -1, 0, 0, false, false);

    setBox(hf, 0, 0, fx, CH);
    setBox(hs, fx, 0, vw + RW, CH);
    setBox(rf, 0, 0, RW, fy);
    setBox(rs, 0, fy, RW, vh + CH);

    renderHeaderRegion(hs, g, c0, c1, true, fx + sl, true);
    renderHeaderRegion(hf, g, 0, g.fc - 1, true, 0, false);
    renderHeaderRegion(rs, g, r0, r1, false, fy + st, true);
    renderHeaderRegion(rf, g, 0, g.fr - 1, false, 0, false);
  }

  function schedule() { if (!pending) { pending = true; requestAnimationFrame(draw); } }

  function select(r, c) {
    var g = S, m = null;
    for (var key in g.merge) { var mm = g.merge[key]; if (r >= mm[0] && r <= mm[2] && c >= mm[1] && c <= mm[3]) { m = mm; break; } }
    if (m) { r = m[0]; c = m[1]; }
    sel = { r: r, c: c };
    var d = g.cells[r] && g.cells[r][c];
    $('name').textContent = letters(c) + (r + 1);
    $('formula').textContent = d ? (d[4] || d[1]) : '';
    invalidateAll();
    draw();
  }

  body.addEventListener('click', function (e) {
    var g = S; if (!g) return;
    var rect = body.getBoundingClientRect(), x = e.clientX - rect.left, y = e.clientY - rect.top;
    var cx = x < g.fx ? x : x + body.scrollLeft, cy = y < g.fy ? y : y + body.scrollTop;
    select(find(g.rowY, g.nr, cy), find(g.colX, g.nc, cx));
  });
  body.addEventListener('scroll', schedule, { passive: true });
  window.addEventListener('resize', function () { invalidateAll(); schedule(); });

  function setZoom(z) {
    z = Math.max(0.4, Math.min(3, Math.round(z * 100) / 100));
    if (z === zoom || !S) return;
    var g = S, cx = (body.scrollLeft + g.fx) / zoom, cy = (body.scrollTop + g.fy) / zoom;
    zoom = z; updateStyleRules(); layout();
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

  function open(i) {
    if (i === active || !sheets[i]) return;
    active = i; S = build(sheets[i]); sel = { r: 0, c: 0 };
    var tabs = $('tabs').children; for (var k = 0; k < tabs.length; k++) tabs[k].className = 'tab' + (k === i ? ' on' : '');
    layout(); body.scrollLeft = 0; body.scrollTop = 0;
    $('name').textContent = 'A1'; $('formula').textContent = (S.cells[0] && S.cells[0][0]) ? (S.cells[0][0][4] || S.cells[0][0][1]) : '';
    draw();
  }

  updateStyleRules();
  sheets.forEach(function (sh, i) {
    var t = document.createElement('div'); t.className = 'tab'; t.textContent = sh.name;
    t.onclick = function () { open(i); t.scrollIntoView({ inline: 'nearest', block: 'nearest' }); };
    $('tabs').appendChild(t);
  });
  window.sheetGrid = { open: open, zoom: setZoom };
  open(0);
})();
