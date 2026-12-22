'use strict';
/* Interactive dashboards. Reads the JSON block inside each [data-insights] section and draws:
   KPI tiles, readiness donut, "happening now" flow, group comparison (metric switch, tap to open), gaps, trend.
   Plain SVG and DOM, no libraries (the site's CSP allows only its own scripts). */
(function () {
  var NS = 'http://www.w3.org/2000/svg';
  var COLOURS = { 'Green': '#16a34a', 'Amber': '#f59e0b', 'Red': '#dc2626', 'Not assessed': '#cbd5e1' };
  var FLOW = { 'Under IDP': '#dc2626', 'Under retest': '#9333ea', 'Result awaited': '#2563eb', 'Test due': '#f59e0b', 'Passed': '#16a34a' };
  var LABEL = { 'Green': 'Ready', 'Amber': 'In progress', 'Red': 'Needs training', 'Not assessed': 'Not tested' };

  function el(tag, cls, text) {
    var e = document.createElement(tag);
    if (cls) e.className = cls;
    if (text != null) e.textContent = text;
    return e;
  }
  function svg(tag, attrs) {
    var e = document.createElementNS(NS, tag);
    for (var k in attrs) e.setAttribute(k, attrs[k]);
    return e;
  }
  function pct(v) { return v == null ? '-' : (Math.round(v * 10) / 10) + '%'; }

  function kpis(box, d) {
    var ready = d.readiness['Green'] || 0;
    var items = [
      ['People', d.people, ''],
      ['Average score', pct(d.avg), ''],
      ['Ready', d.people ? Math.round(100 * ready / d.people) + '%' : '-', ready + ' people'],
      ['Safety gates', d.gates, d.gates > 0 ? 'need attention' : 'all clear']
    ];
    items.forEach(function (it, i) {
      var t = el('div', 'ins-kpi' + (i === 3 && it[1] > 0 ? ' warn' : ''));
      t.appendChild(el('span', null, it[0]));
      t.appendChild(el('b', null, String(it[1])));
      if (it[2]) t.appendChild(el('small', null, it[2]));
      box.appendChild(t);
    });
  }

  function donut(box, d) {
    var keys = Object.keys(d.readiness);
    var total = keys.reduce(function (s, k) { return s + (d.readiness[k] || 0); }, 0);
    var wrap = el('div', 'donut-wrap');
    var s = svg('svg', { viewBox: '0 0 120 120', class: 'donut', role: 'img', 'aria-label': 'Readiness split' });
    var R = 46, C = 2 * Math.PI * R, offset = 0;
    s.appendChild(svg('circle', { cx: 60, cy: 60, r: R, fill: 'none', stroke: '#f1f5f9', 'stroke-width': 16 }));
    var centre = svg('text', { x: 60, y: 57, 'text-anchor': 'middle', class: 'donut-num' });
    var sub = svg('text', { x: 60, y: 74, 'text-anchor': 'middle', class: 'donut-sub' });
    var legend = el('div', 'donut-legend');
    function show(k) {
      var v = k ? d.readiness[k] : total;
      centre.textContent = String(v);
      sub.textContent = k ? (LABEL[k] + ' · ' + (total ? Math.round(100 * v / total) : 0) + '%') : 'people';
      Array.prototype.forEach.call(s.querySelectorAll('.seg'), function (p) { p.classList.toggle('dim', !!k && p.getAttribute('data-k') !== k); });
      Array.prototype.forEach.call(legend.children, function (b) { b.classList.toggle('on', b.getAttribute('data-k') === k); });
    }
    keys.forEach(function (k) {
      var v = d.readiness[k] || 0;
      if (total > 0 && v > 0) {
        var len = C * v / total;
        var c = svg('circle', { cx: 60, cy: 60, r: R, fill: 'none', stroke: COLOURS[k], 'stroke-width': 16,
          'stroke-dasharray': len + ' ' + (C - len), 'stroke-dashoffset': -offset, transform: 'rotate(-90 60 60)',
          class: 'seg', 'data-k': k, tabindex: 0 });
        var t = svg('title', {}); t.textContent = LABEL[k] + ': ' + v; c.appendChild(t);
        c.addEventListener('mouseenter', function () { show(k); });
        c.addEventListener('focus', function () { show(k); });
        c.addEventListener('click', function () { show(k); });
        s.appendChild(c);
        offset += len;
      }
      var b = el('button', 'lg'); b.type = 'button'; b.setAttribute('data-k', k);
      var i = el('i'); i.style.background = COLOURS[k]; b.appendChild(i);
      b.appendChild(el('span', null, LABEL[k]));
      b.appendChild(el('b', null, String(v)));
      b.addEventListener('click', function () { show(b.classList.contains('on') ? null : k); });
      legend.appendChild(b);
    });
    s.addEventListener('mouseleave', function () { show(null); });
    s.appendChild(centre); s.appendChild(sub);
    wrap.appendChild(s); wrap.appendChild(legend);
    box.appendChild(wrap);
    show(null);
  }

  function flow(box, d) {
    var keys = Object.keys(d.status || {});
    var total = keys.reduce(function (s, k) { return s + d.status[k]; }, 0);
    var bar = el('div', 'flow-bar');
    keys.forEach(function (k) {
      if (!d.status[k]) return;
      var sg = el('span'); sg.style.flex = d.status[k] + ' 1 0'; sg.style.background = FLOW[k]; sg.title = k + ': ' + d.status[k];
      bar.appendChild(sg);
    });
    if (total > 0) box.appendChild(bar);
    var tiles = el('div', 'flow-tiles');
    keys.forEach(function (k) {
      var t = el('div', 'flow-tile');
      t.style.borderTopColor = FLOW[k];
      t.appendChild(el('b', null, String(d.status[k])));
      t.appendChild(el('span', null, k));
      tiles.appendChild(t);
    });
    box.appendChild(tiles);
    if (total === 0) box.appendChild(el('p', 'ins-empty', 'No tests set yet for these people.'));
  }

  function groups(box, d, metric) {
    box.innerHTML = '';
    var list = (d.groups || []).slice();
    if (!list.length) { box.appendChild(el('p', 'ins-empty', 'Nothing to compare yet.')); return; }
    var isPct = metric === 'avg' || metric === 'readyPct';
    list.sort(function (a, b) { return (b[metric] == null ? -1 : b[metric]) - (a[metric] == null ? -1 : a[metric]); });
    var max = isPct ? 100 : Math.max(1, Math.max.apply(null, list.map(function (g) { return g[metric] || 0; })));
    var shown = list.slice(0, 12);
    shown.forEach(function (g) {
      var row = el(g.href ? 'a' : 'div', 'gbar');
      if (g.href) row.href = g.href;
      var v = g[metric];
      var label = el('div', 'gbar-label');
      label.appendChild(el('b', null, g.label || '(none)'));
      label.appendChild(el('small', null, g.total + ' people · ' + g.assessed + ' tested · ' + g.gates + ' safety gate' + (g.gates === 1 ? '' : 's')));
      var track = el('div', 'gbar-track');
      var fill = el('span', 'gbar-fill');
      var tone = metric === 'gates' ? (v > 0 ? 'bad' : 'ok') : (isPct ? (v == null ? 'none' : (v >= 70 ? 'ok' : (v >= 55 ? 'mid' : 'bad'))) : 'info');
      fill.className += ' ' + tone;
      fill.style.width = (v == null ? 0 : Math.max(2, 100 * v / max)) + '%';
      track.appendChild(fill);
      var mix = el('div', 'gbar-mix');
      ['green', 'amber', 'red'].forEach(function (c) {
        if (!g[c]) return;
        var m = el('span', 'mix-' + c); m.style.flex = g[c] + ' 1 0'; m.title = g[c] + ' ' + c; mix.appendChild(m);
      });
      var val = el('div', 'gbar-val', v == null ? '-' : (isPct ? pct(v) : String(v)));
      row.appendChild(label); row.appendChild(track); row.appendChild(val); row.appendChild(mix);
      row.title = (g.label || '') + (g.href ? ' · tap to open' : '');
      box.appendChild(row);
    });
    if (list.length > shown.length) box.appendChild(el('p', 'ins-more', '+ ' + (list.length - shown.length) + ' more'));
  }

  function hbars(box, items) {
    if (!items || !items.length) { box.appendChild(el('p', 'ins-empty', 'No gaps recorded yet.')); return; }
    var max = Math.max.apply(null, items.map(function (g) { return g.value; })) || 1;
    items.slice(0, 8).forEach(function (g) {
      var row = el('div', 'hrow');
      var l = el('div', 'hrow-label'); l.appendChild(el('b', null, g.label)); l.appendChild(el('small', null, g.code));
      var t = el('div', 'hrow-track'); var f = el('span'); f.style.width = (100 * g.value / max) + '%'; t.appendChild(f);
      row.appendChild(l); row.appendChild(t); row.appendChild(el('div', 'hrow-val', g.value + ' people'));
      row.title = g.label + ': ' + g.value + ' people below the level needed';
      box.appendChild(row);
    });
  }

  function trend(box, d) {
    var pts = (d.trend || []).filter(function (p) { return p.value != null; });
    if (pts.length < 2) {
      box.appendChild(el('p', 'ins-empty', 'The trend appears once there are results from two different months.'));
      if (pts.length === 1) box.appendChild(el('p', 'ins-one', pts[0].label + ': ' + pct(pts[0].value)));
      return;
    }
    var W = 320, H = 150, L = 34, T = 12, PW = W - L - 10, PH = H - T - 28;
    var s = svg('svg', { viewBox: '0 0 ' + W + ' ' + H, class: 'trend', role: 'img', 'aria-label': 'Average score by month' });
    [0, 50, 100].forEach(function (g) {
      var y = T + PH - PH * g / 100;
      s.appendChild(svg('line', { x1: L, x2: L + PW, y1: y, y2: y, class: 'tgrid' }));
      var tx = svg('text', { x: L - 5, y: y + 4, 'text-anchor': 'end', class: 'taxis' }); tx.textContent = g + '%'; s.appendChild(tx);
    });
    var xy = pts.map(function (p, i) { return [L + PW * i / (pts.length - 1), T + PH - PH * p.value / 100]; });
    var area = 'M' + xy[0][0] + ',' + (T + PH) + ' ' + xy.map(function (q) { return 'L' + q[0] + ',' + q[1]; }).join(' ') + ' L' + xy[xy.length - 1][0] + ',' + (T + PH) + ' Z';
    s.appendChild(svg('path', { d: area, class: 'tarea' }));
    s.appendChild(svg('polyline', { points: xy.map(function (q) { return q.join(','); }).join(' '), class: 'tline' }));
    var tip = svg('text', { x: L + PW, y: T + 8, 'text-anchor': 'end', class: 'ttip' });
    pts.forEach(function (p, i) {
      var c = svg('circle', { cx: xy[i][0], cy: xy[i][1], r: 4, class: 'tdot', tabindex: 0 });
      var t = svg('title', {}); t.textContent = p.label + ': ' + pct(p.value); c.appendChild(t);
      function on() { tip.textContent = p.label + ': ' + pct(p.value) + ' · ' + p.assessed + ' tested'; }
      c.addEventListener('mouseenter', on); c.addEventListener('focus', on); c.addEventListener('click', on);
      s.appendChild(c);
      if (i === 0 || i === pts.length - 1 || pts.length <= 6) {
        var lx = svg('text', { x: xy[i][0], y: H - 8, 'text-anchor': i === 0 ? 'start' : (i === pts.length - 1 ? 'end' : 'middle'), class: 'taxis' });
        lx.textContent = p.label; s.appendChild(lx);
      }
    });
    tip.textContent = pts[pts.length - 1].label + ': ' + pct(pts[pts.length - 1].value);
    s.appendChild(tip);
    box.appendChild(s);
  }

  function setup(sec) {
    var data;
    try { data = JSON.parse(sec.querySelector('.insight-data').textContent); } catch (e) { return; }
    function box(name) { return sec.querySelector('[data-chart="' + name + '"]'); }
    var t = sec.querySelector('[data-group-title]');
    if (t) t.textContent = data.groupTitle || 'Groups';
    kpis(box('kpis'), data);
    donut(box('donut'), data);
    flow(box('flow'), data);
    groups(box('groups'), data, 'avg');
    hbars(box('gaps'), data.gaps);
    trend(box('trend'), data);
    Array.prototype.forEach.call(sec.querySelectorAll('.ins-tabs button'), function (b) {
      b.addEventListener('click', function () {
        Array.prototype.forEach.call(sec.querySelectorAll('.ins-tabs button'), function (x) {
          x.classList.toggle('on', x === b); x.setAttribute('aria-selected', x === b ? 'true' : 'false');
        });
        groups(box('groups'), data, b.getAttribute('data-metric'));
      });
    });
  }

  document.addEventListener('DOMContentLoaded', function () {
    Array.prototype.forEach.call(document.querySelectorAll('[data-insights]'), setup);
  });
})();
