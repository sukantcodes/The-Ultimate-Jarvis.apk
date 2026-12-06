(function () {
  'use strict';
  var $ = function (id) { return document.getElementById(id); };
  var stage = $('stage'), viewport = $('viewport'), grid = $('grid');
  var slides = Array.prototype.slice.call(stage.querySelectorAll('.slide'));
  var current = -1, step = 0, running = [], timers = [], playing = true, scale = 1, busy = false;
  var DEFAULT_ADVANCE_GAP_MS = 5000;

  /* Shrinks text that overflows its box, as PowerPoint's autofit does; phone fonts are wider than Office fonts. */
  function fit(root) {
    root.querySelectorAll('.text[data-fit]').forEach(function (box) {
      var flow = box.firstElementChild;
      var style = getComputedStyle(box);
      var room = box.clientHeight - parseFloat(style.paddingTop) - parseFloat(style.paddingBottom);
      if (room <= 0 || flow.offsetHeight <= room + 2) return;
      var sized = Array.prototype.slice.call(flow.querySelectorAll('[style*="font-size"]'));
      var base = sized.map(function (e) { return parseFloat(e.style.fontSize); });
      var unit = sized.map(function (e) { return e.style.fontSize.indexOf('em') > 0 ? 'em' : 'px'; });
      var ratio = Math.max(0.4, Math.min(0.95, room / flow.offsetHeight));
      for (var i = 0; i < 6; i++) {
        sized.forEach(function (e, k) { e.style.fontSize = (base[k] * ratio) + unit[k]; });
        if (flow.offsetHeight <= room + 2 || ratio <= 0.4) break;
        ratio = Math.max(0.4, ratio * 0.93);
      }
    });
  }

  function resize() {
    var w = viewport.clientWidth - 12, h = viewport.clientHeight - 12;
    if (w <= 0 || h <= 0) return;
    scale = Math.min(w / DECK.w, h / DECK.h);
    stage.style.transform = 'scale(' + scale + ') translate(' + (-DECK.w / 2) + 'px,' + (-DECK.h / 2) + 'px)';
    if (!grid.hidden) sizeGrid();
  }

  function later(fn, ms) { timers.push(setTimeout(fn, ms)); }

  function stop() {
    timers.forEach(clearTimeout); timers = [];
    running.forEach(function (a) { a.cancel(); }); running = [];
  }

  function targets(slide, fx) {
    var el = null;
    slide.querySelectorAll('.el[data-id]').forEach(function (e) { if (!el && e.getAttribute('data-id') === fx.s) el = e; });
    if (!el) return [];
    if (fx.a === undefined) return [el.firstElementChild];
    return Array.prototype.filter.call(el.querySelectorAll('.para'), function (p) {
      var n = +p.getAttribute('data-p'); return n >= fx.a && n <= fx.b;
    });
  }

  /* Keyframes from the hidden state to the resting state of an entrance effect. */
  function entrance(fx, node) {
    var box = (node.closest('.el') || node), x = box.offsetLeft, y = box.offsetTop, w = box.offsetWidth, h = box.offsetHeight;
    var t = fx.t, from;
    function move(dx, dy) { return 'translate(' + dx + 'px,' + dy + 'px)'; }
    switch (fx.p) {
      case 1: return [{ opacity: 0 }, { opacity: 1 }];
      case 2: case 7:
        from = move((t & 8) ? -(x + w) : (t & 2) ? DECK.w - x : 0, (t & 1) ? -(y + h) : (t & 4) || !t ? DECK.h - y : 0);
        return [{ transform: from }, { transform: 'none' }];
      case 12: return [{ opacity: 0, transform: move((t & 8) ? -w / 3 : (t & 2) ? w / 3 : 0, (t & 1) ? -h / 3 : (t & 4) ? h / 3 : 0) }, { opacity: 1, transform: 'none' }];
      case 42: return [{ opacity: 0, transform: move(0, DECK.h * 0.08) }, { opacity: 1, transform: 'none' }];
      case 47: return [{ opacity: 0, transform: move(0, -DECK.h * 0.08) }, { opacity: 1, transform: 'none' }];
      case 22: case 18: case 5: case 9:
        from = (t & 8) ? 'inset(0 100% 0 0)' : (t & 2) ? 'inset(0 0 0 100%)' : (t & 1) ? 'inset(0 0 100% 0)' : 'inset(100% 0 0 0)';
        return [{ clipPath: from }, { clipPath: 'inset(0 0 0 0)', offset: 0.999 }, { clipPath: 'none' }];
      case 16: case 14: case 3: return [{ clipPath: 'inset(0 50% 0 50%)' }, { clipPath: 'inset(0 0 0 0)' }];
      case 4: case 6: case 8: case 13: case 20: case 21:
        return [{ clipPath: 'circle(0% at 50% 50%)' }, { clipPath: 'circle(75% at 50% 50%)' }];
      case 23: case 53: return [{ opacity: 0, transform: 'scale(0.2)' }, { opacity: 1, transform: 'scale(1)' }];
      case 26: return [{ opacity: 0, transform: move(0, -h), offset: 0 }, { opacity: 1, transform: move(0, 0), offset: 0.4 },
        { transform: move(0, -h * 0.25), offset: 0.6 }, { transform: move(0, 0), offset: 0.8 }, { transform: move(0, -h * 0.08), offset: 0.9 }, { opacity: 1, transform: 'none', offset: 1 }];
      case 31: case 49: case 45: return [{ opacity: 0, transform: 'scale(0.3) rotate(-90deg)' }, { opacity: 1, transform: 'none' }];
      case 17: return [{ transform: 'scaleX(0)' }, { transform: 'scaleX(1)' }];
      case 56: case 15: case 19: case 25: return [{ opacity: 0, transform: 'perspective(900px) rotateY(90deg)' }, { opacity: 1, transform: 'none' }];
      case 37: return [{ opacity: 0, transform: move(0, h) }, { opacity: 1, transform: move(0, -h * 0.08), offset: 0.8 }, { opacity: 1, transform: 'none' }];
      default: return [{ opacity: 0 }, { opacity: 1 }];
    }
  }

  function motion(path) {
    var n = path.replace(/[MLCZE]/gi, ' $& ').split(/[\s,]+/).filter(Boolean), i = 0, command = '', points = [[0, 0]], last = [0, 0];
    function pair() { var p = [parseFloat(n[i]) * DECK.w, parseFloat(n[i + 1]) * DECK.h]; i += 2; return p; }
    while (i < n.length) {
      if (/^[A-Za-z]$/.test(n[i]) && !/^e$/.test(n[i])) { command = n[i].toUpperCase(); i++; if (command === 'Z') { points.push([0, 0]); } continue; }
      if (command === 'C') {
        var a = pair(), b = pair(), c = pair();
        for (var s = 1; s <= 12; s++) {
          var t = s / 12, u = 1 - t;
          points.push([0, 1].map(function (k) { return u * u * u * last[k] + 3 * u * u * t * a[k] + 3 * u * t * t * b[k] + t * t * t * c[k]; }));
        }
        last = c;
      } else if (command === 'M' || command === 'L') { last = pair(); points.push(last); } else { i++; }
    }
    return points.filter(function (p) { return isFinite(p[0]) && isFinite(p[1]); })
      .map(function (p) { return { transform: 'translate(' + p[0] + 'px,' + p[1] + 'px)' }; });
  }

  function play(slide, fx, instant) {
    targets(slide, fx).forEach(function (node) {
      var frames, hold = 'both';
      if (fx.c === 'path' && fx.path) frames = motion(fx.path);
      else if (fx.c === 'emph') {
        if (fx.scale) frames = [{ transform: 'scale(1)' }, { transform: 'scale(' + fx.scale + ')' }];
        else if (fx.rot) frames = [{ transform: 'rotate(0deg)' }, { transform: 'rotate(' + fx.rot + 'deg)' }];
        else { frames = [{ transform: 'scale(1)' }, { transform: 'scale(1.08)', opacity: 0.75 }, { transform: 'scale(1)' }]; hold = 'none'; }
      } else {
        frames = entrance(fx, node);
        if (fx.c === 'exit') frames = frames.slice().reverse().map(function (f) { var c = {}; for (var k in f) if (k !== 'offset') c[k] = f[k]; return c; });
      }
      if (!frames || frames.length < 2) return;
      function reveal() { if (fx.c === 'entr') node.classList.remove('hide'); }
      var duration = instant || (fx.c === 'entr' && fx.p === 1) ? 1 : Math.max(fx.u, 1);
      var delay = instant ? 0 : fx.d;
      var animation = node.animate(frames, { duration: duration, delay: delay, fill: hold === 'none' ? 'backwards' : 'both', easing: 'cubic-bezier(.25,.8,.35,1)' });
      running.push(animation);
      if (fx.c === 'entr') { if (delay) later(reveal, delay); else reveal(); }
      if (fx.c === 'exit') animation.onfinish = function () { node.classList.add('hide'); animation.cancel(); };
    });
  }

  /* Hides everything that has an entrance effect still to come. */
  function prepare(slide, data) {
    slide.querySelectorAll('.hide').forEach(function (e) { e.classList.remove('hide'); });
    var seen = [];
    data.steps.forEach(function (s) {
      s.fx.forEach(function (fx) {
        targets(slide, fx).forEach(function (node) {
          if (seen.indexOf(node) < 0) { seen.push(node); if (fx.c === 'entr') node.classList.add('hide'); }
        });
      });
    });
  }

  function length(s) { return s.fx.reduce(function (m, f) { return Math.max(m, f.d + f.u); }, 0); }

  function runStep(instant) {
    var data = DECK.slides[current];
    if (step >= data.steps.length) return 0;
    var s = data.steps[step++];
    s.fx.forEach(function (fx) { play(slides[current], fx, instant); });
    label();
    return instant ? 0 : length(s);
  }

  /* Runs the steps that start on their own; while playing, every step does, then advances after 5s gap. */
  function chain(delay) {
    var data = DECK.slides[current];
    later(function () {
      if (step < data.steps.length) { busy = true; chain(runStep(false) + 320); return; }
      busy = false; label();
      if (!playing) return;
      var gap = (data.tr && typeof data.tr.adv === 'number' && data.tr.adv >= DEFAULT_ADVANCE_GAP_MS)
        ? data.tr.adv : DEFAULT_ADVANCE_GAP_MS;
      if (current < slides.length - 1) later(function () { show(current + 1, true); }, gap);
      else setPlaying(false);
    }, delay);
  }

  function transition(incoming, outgoing, tr) {
    var type = tr.type, d = tr.dir, options = { duration: tr.dur, easing: 'ease-in-out', fill: 'both' };
    var dx = d === 'r' ? -1 : (d === 'u' || d === 'd') ? 0 : 1, dy = d === 'd' ? -1 : d === 'u' ? 1 : 0;
    function at(x, y) { return 'translate(' + (x * DECK.w) + 'px,' + (y * DECK.h) + 'px)'; }
    function anim(node, frames) { var a = node.animate(frames, options); running.push(a); return a; }
    var main;
    if (type === 'cut') return 0;
    if (type === 'push' || type === 'pan' || type === 'conveyor') {
      anim(outgoing, [{ transform: 'none' }, { transform: at(-dx, -dy) }]);
      main = anim(incoming, [{ transform: at(dx, dy) }, { transform: 'none' }]);
    } else if (type === 'cover') {
      main = anim(incoming, [{ transform: at(dx, dy) }, { transform: 'none' }]);
    } else if (type === 'pull' || type === 'uncover') {
      outgoing.style.zIndex = 2;
      main = anim(outgoing, [{ transform: 'none' }, { transform: at(-dx, -dy) }]);
    } else if (type === 'wipe' || type === 'reveal' || type === 'strips') {
      var from = d === 'r' ? 'inset(0 100% 0 0)' : d === 'u' ? 'inset(100% 0 0 0)' : d === 'd' ? 'inset(0 0 100% 0)' : 'inset(0 0 0 100%)';
      main = anim(incoming, [{ clipPath: from }, { clipPath: 'inset(0 0 0 0)' }]);
    } else if (type === 'split' || type === 'doors' || type === 'window' || type === 'blinds' || type === 'comb') {
      main = anim(incoming, [{ clipPath: d === 'vert' ? 'inset(0 50% 0 50%)' : 'inset(50% 0 50% 0)' }, { clipPath: 'inset(0 0 0 0)' }]);
    } else if (type === 'circle' || type === 'diamond' || type === 'plus' || type === 'wheel' || type === 'ripple') {
      main = anim(incoming, [{ clipPath: 'circle(0% at 50% 50%)' }, { clipPath: 'circle(75% at 50% 50%)' }]);
    } else if (type === 'zoom' || type === 'newsflash' || type === 'warp' || type === 'flythrough') {
      main = anim(incoming, [{ opacity: 0, transform: 'scale(0.35)' }, { opacity: 1, transform: 'none' }]);
    } else if (type === 'flip' || type === 'prism' || type === 'switch' || type === 'gallery') {
      main = anim(incoming, [{ opacity: 0, transform: 'rotateY(' + (dx < 0 ? -80 : 80) + 'deg)' }, { opacity: 1, transform: 'none' }]);
      anim(outgoing, [{ opacity: 1 }, { opacity: 0 }]);
    } else {
      main = anim(incoming, [{ opacity: 0 }, { opacity: 1 }]);
    }
    main.onfinish = function () { outgoing.classList.remove('on'); outgoing.style.zIndex = ''; running.forEach(function (a) { a.cancel(); }); running = []; };
    return tr.dur;
  }

  /* forward: play the transition and animations; otherwise show the finished slide. */
  function show(index, forward) {
    if (index < 0 || index >= slides.length) return;
    stop();
    var previous = current >= 0 ? slides[current] : null;
    slides.forEach(function (s) { s.classList.remove('on'); s.style.zIndex = ''; });
    current = index; step = 0; busy = false;
    var slide = slides[index], data = DECK.slides[index], wait = 0;
    slide.classList.add('on');
    stage.appendChild(slide);
    prepare(slide, data);
    if (forward) {
      var tr = data.tr || { type: ['fade', 'push', 'wipe', 'cover', 'flip'][index % 5], dir: 'l', dur: 650, adv: DEFAULT_ADVANCE_GAP_MS };
      if (previous && previous !== slide) { previous.classList.add('on'); wait = transition(slide, previous, tr); }
      chain(wait + 60);
    } else {
      while (step < data.steps.length) runStep(true);
    }
    label();
  }

  function finishNow() {
    stop(); busy = false;
    var data = DECK.slides[current];
    slides[current].classList.add('on');
    prepare(slides[current], data);
    step = 0;
    while (step < data.steps.length) runStep(true);
    label();
  }

  function advance() {
    if (busy || step < DECK.slides[current].steps.length) finishNow();
    else show(current + 1, true);
  }

  function label() {
    var total = DECK.slides[current].steps.length;
    $('label').textContent = (current + 1) + ' / ' + slides.length + (busy ? '  •  playing' : '');
    $('progress').firstElementChild.style.width = ((current + 1) / slides.length * 100) + '%';
    $('prev').disabled = current === 0;
    $('next').disabled = current === slides.length - 1 && step >= total;
  }

  function setPlaying(on) {
    playing = on;
    $('play').textContent = on ? 'Pause' : 'Play';
  }

  function sizeGrid() {
    var width = Math.min(grid.clientWidth - 16, 900), s = width / DECK.w;
    grid.querySelectorAll('.thumb').forEach(function (t) {
      t.style.width = width + 'px'; t.style.height = (DECK.h * s) + 'px';
      t.firstElementChild.style.transform = 'scale(' + s + ')';
    });
  }

  function openGrid(open) {
    stop(); setPlaying(false);
    grid.hidden = !open; viewport.hidden = open;
    $('all').textContent = open ? 'Slideshow' : 'All slides';
    ['prev', 'next', 'play'].forEach(function (id) { $(id).style.visibility = open ? 'hidden' : ''; });
    if (!open) { resize(); show(current, false); return; }
    if (!grid.firstChild) {
      slides.slice().sort(function (a, b) { return a.getAttribute('data-i') - b.getAttribute('data-i'); }).forEach(function (s, i) {
        var thumb = document.createElement('div'); thumb.className = 'thumb';
        var copy = s.cloneNode(true); copy.classList.remove('on'); copy.style.zIndex = '';
        copy.querySelectorAll('.hide').forEach(function (e) { e.classList.remove('hide'); });
        thumb.appendChild(copy);
        thumb.onclick = function () { current = i; openGrid(false); show(i, true); };
        var number = document.createElement('div'); number.className = 'num'; number.textContent = 'Slide ' + (i + 1);
        grid.appendChild(thumb); grid.appendChild(number);
      });
    }
    sizeGrid();
    grid.querySelectorAll('.thumb')[current].scrollIntoView({ block: 'center' });
  }

  /* data-i order is the deck order; the DOM order changes as slides are raised. */
  slides.sort(function (a, b) { return a.getAttribute('data-i') - b.getAttribute('data-i'); });

  var down = null;
  viewport.addEventListener('pointerdown', function (e) { down = { x: e.clientX, y: e.clientY }; });
  viewport.addEventListener('pointerup', function (e) {
    if (!down) return;
    var dx = e.clientX - down.x, dy = e.clientY - down.y; down = null;
    if (Math.abs(dx) > 45 && Math.abs(dx) > Math.abs(dy)) { if (dx < 0) show(current + 1, true); else show(current - 1, false); }
    else if (Math.abs(dx) < 12 && Math.abs(dy) < 12) { if (e.clientX < viewport.clientWidth * 0.25) show(current - 1, false); else advance(); }
  });
  $('next').onclick = advance;
  $('prev').onclick = function () { show(current - 1, false); };
  $('play').onclick = function () {
    if (playing) { setPlaying(false); return; }
    setPlaying(true);
    show(current === slides.length - 1 ? 0 : current, true);
  };
  $('all').onclick = function () { openGrid(grid.hidden); };
  $('rotate').onclick = function () { location.href = 'https://appassets.jarvis.local/__rotate'; };
  window.addEventListener('resize', resize);
  document.addEventListener('keydown', function (e) { if (e.key === 'ArrowRight') advance(); if (e.key === 'ArrowLeft') show(current - 1, false); });

  window.deck = { show: show, advance: advance, grid: openGrid };
  /* Synthesize entrance choreography for slides imported without explicit OOXML timing. */
  function ensureChoreography() {
    var presets = [42, 12, 23, 22, 42];
    DECK.slides.forEach(function (data, idx) {
      if (data.steps && data.steps.length > 0) return;
      var slideEl = slides[idx];
      if (!slideEl) return;
      var els = Array.prototype.slice.call(slideEl.querySelectorAll('.el[data-id]'));
      if (!els.length) return;
      var fx = els.slice(0, 8).map(function (el, k) {
        return {
          s: el.getAttribute('data-id'),
          c: 'entr',
          p: presets[(idx + k) % presets.length],
          t: k % 2 === 0 ? 4 : 8,
          d: k * 140,
          u: 520
        };
      });
      data.steps = [{ auto: true, fx: fx }];
    });
  }

  var started = false;
  function start() {
    if (started) return; started = true;
    ensureChoreography();
    slides.forEach(function (s) { try { s.classList.add('on'); fit(s); } catch (e) {} s.classList.remove('on'); });
    resize();
    setPlaying(true);
    show(0, true);
  }
  var ready = document.fonts && document.fonts.ready ? document.fonts.ready : Promise.resolve();
  Promise.race([ready, new Promise(function (r) { setTimeout(r, 700); })]).then(start, start);
  setTimeout(start, 1200);
})();
