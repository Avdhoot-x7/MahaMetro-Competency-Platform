'use strict';
/*
 * Organisation universe (super admin).
 * Space: departments are planets spread across a wide horizontal world. Drag / scroll / arrow keys fly the camera
 * (with momentum); planets are sized by headcount, ringed when large, and carry moons for their leaders.
 * Landing: clicking a planet flies the camera into it, then the department opens as levels
 * (executives, HoDs, supervisors, employees) with animated reporting lines. Each level has an add orb.
 */
(function () {
  var base = '/admin/org-space/api/';
  var TIERS = ['executive', 'hod', 'supervisor', 'employee'];
  var TIER_LABEL = { executive: 'Executives', hod: 'Heads of Department', supervisor: 'Supervisors', employee: 'Employees' };
  var TIER_ONE = { executive: 'Executive', hod: 'HoD', supervisor: 'Supervisor', employee: 'Employee' };
  var TIER_COLOR = { executive: '#facc15', hod: '#a78bfa', supervisor: '#38bdf8', employee: '#94a3b8' };
  var RAG = { Green: '#22c55e', Amber: '#f59e0b', Red: '#ef4444' };
  // [deep, mid, light, glow]
  var PALETTE = [['#1e3a8a', '#2563eb', '#93c5fd', 'rgba(59,130,246,.55)'], ['#4c1d95', '#7c3aed', '#ddd6fe', 'rgba(139,92,246,.55)'],
    ['#134e4a', '#0d9488', '#99f6e4', 'rgba(20,184,166,.5)'], ['#78350f', '#d97706', '#fde68a', 'rgba(245,158,11,.5)'],
    ['#881337', '#e11d48', '#fecdd3', 'rgba(244,63,94,.5)'], ['#164e63', '#0891b2', '#a5f3fc', 'rgba(6,182,212,.5)'],
    ['#14532d', '#16a34a', '#bbf7d0', 'rgba(34,197,94,.45)'], ['#701a75', '#c026d3', '#f5d0fe', 'rgba(217,70,239,.5)'],
    ['#7c2d12', '#ea580c', '#fed7aa', 'rgba(249,115,22,.5)'], ['#312e81', '#4f46e5', '#c7d2fe', 'rgba(99,102,241,.55)']];

  var $ = function (id) { return document.getElementById(id); };
  var viewport, world, tip, system, lanes, links, card, modal, modalBody;
  var depts = [], placed = [], worldW = 0;
  var cam = { x: 0, vx: 0, dragging: false }, minX = 0, maxX = 0, landed = null, raf = 0;

  function el(tag, attrs, kids) {
    var e = document.createElement(tag);
    if (attrs) Object.keys(attrs).forEach(function (k) {
      if (k === 'text') e.textContent = attrs[k];
      else if (k === 'cls') e.className = attrs[k];
      else if (k.indexOf('on') === 0) e.addEventListener(k.substring(2), attrs[k]);
      else e.setAttribute(k, attrs[k]);
    });
    (kids || []).forEach(function (c) { if (c != null) e.appendChild(typeof c === 'string' ? document.createTextNode(c) : c); });
    return e;
  }
  function getJson(url) {
    return fetch(url, { credentials: 'same-origin', headers: { Accept: 'application/json' } })
      .then(function (r) { if (!r.ok) throw new Error('HTTP ' + r.status); return r.json(); });
  }
  function postJson(url, body) {
    var h = { 'Content-Type': 'application/json', Accept: 'application/json' };
    var t = document.querySelector('meta[name="_csrf"]'), hn = document.querySelector('meta[name="_csrf_header"]');
    if (t && t.content) h[hn ? hn.content : 'X-CSRF-TOKEN'] = t.content;
    return fetch(url, { method: 'POST', credentials: 'same-origin', headers: h, body: JSON.stringify(body) })
      .then(function (r) { return r.json().catch(function () { return {}; }).then(function (j) { return { ok: r.ok, j: j }; }); });
  }
  function hash(s) { var h = 7; for (var i = 0; i < s.length; i++) h = (h * 31 + s.charCodeAt(i)) | 0; return Math.abs(h); }
  function initials(name) {
    var p = String(name || '?').trim().split(/\s+/);
    return ((p[0] || '?')[0] + (p.length > 1 ? p[p.length - 1][0] : '')).toUpperCase();
  }
  function countUp(node, to) {
    var from = 0, t0 = performance.now();
    (function step(now) {
      var k = Math.min(1, (now - t0) / 1200), e = 1 - Math.pow(1 - k, 3);
      node.textContent = Math.round(from + (to - from) * e).toLocaleString();
      if (k < 1) requestAnimationFrame(step);
    })(t0);
  }
  function paletteFor(name) { return PALETTE[hash(name) % PALETTE.length]; }

  /* ---------------- Space: layout and drawing ---------------- */
  function loadDepartments(then) {
    return getJson(base + 'departments').then(function (rows) {
      depts = rows;
      drawUniverse();
      updateHud();
      if (then) then();
    }).catch(function (e) { world.innerHTML = '<div class="qx-empty os-loading">Could not load: ' + e.message + '</div>'; });
  }

  function drawUniverse() {
    var vh = viewport.clientHeight, vw = viewport.clientWidth;
    var max = depts.reduce(function (m, d) { return Math.max(m, d.total); }, 1);
    var x = Math.max(320, vw * 0.28);
    placed = [];
    world.innerHTML = '';
    depts.forEach(function (d, i) {
      var size = Math.round(Math.min(vh * 0.36, 110 + 150 * Math.sqrt(d.total / max)));
      var lane = [0.5, 0.36, 0.62, 0.44, 0.56][i % 5] + ((hash(d.name) % 7) - 3) / 100;
      var y = Math.max(size / 2 + 120, Math.min(vh - size / 2 - 130, vh * lane));
      x += size / 2;
      placed.push({ d: d, x: x, y: y, size: size });
      world.appendChild(planet(d, x, y, size, i));
      x += size / 2 + 150 + (hash(d.name) % 90);
    });
    worldW = x + Math.max(320, vw * 0.28);
    world.style.width = worldW + 'px';
    minX = Math.min(0, vw - worldW); maxX = 0;
    cam.x = Math.max(minX, Math.min(maxX, cam.x));
    applyCam();
    drawMinimap();
  }

  function planet(d, x, y, size, i) {
    var c = paletteFor(d.name), h = hash(d.name);
    var wrap = el('div', { cls: 'os-planet-wrap enter', 'data-name': d.name,
      style: 'left:' + x + 'px;top:' + y + 'px;--dur:' + (6 + h % 5) + 's;--delay:-' + (h % 6) + 's;--in:' + (i * 0.08).toFixed(2) + 's' });
    var btn = el('button', { type: 'button', cls: 'os-planet', 'aria-label': d.name + ', ' + d.total + ' people. Open department.',
      style: '--s:' + size + 'px;--c1:' + c[0] + ';--c2:' + c[1] + ';--c3:' + c[2] + ';--glow:' + c[3] + ';--tilt:' + (10 + h % 50) + 'deg' });
    btn.appendChild(el('span', { cls: 'halo' }));
    btn.appendChild(el('span', { cls: 'sphere' }, [el('span', { cls: 'bands' }), el('span', { cls: 'shine' })]));
    if (d.total >= 8) btn.appendChild(el('span', { cls: 'ring' }));
    // a moon for each leadership level present
    [['executive', 10, 22, '#facc15'], ['hod', 9, 30, '#a78bfa'], ['supervisor', 7, 38, '#38bdf8']].forEach(function (m, k) {
      if (d[m[0]] > 0) {
        var orbit = el('span', { cls: 'orbit', style: '--o:' + (size * (0.1 + k * 0.08)).toFixed(0) + 'px;--od:' + m[2] + 's;--ms:' + m[1] + 'px;--mc:' + m[3]
          + ';animation-delay:-' + (h % m[2]) + 's' }, [el('i')]);
        btn.appendChild(orbit);
      }
    });
    btn.addEventListener('click', function () { if (!cam.moved) land(d.name); });
    btn.addEventListener('mouseenter', function (e) { showTip(d, e); });
    btn.addEventListener('mousemove', moveTip);
    btn.addEventListener('mouseleave', function () { tip.hidden = true; });
    btn.addEventListener('focus', function () { centerOn(x); });
    wrap.appendChild(btn);
    wrap.appendChild(el('div', { cls: 'os-label' }, [el('b', { text: d.name }), el('span', { text: d.total + (d.total === 1 ? ' person' : ' people') })]));
    return wrap;
  }

  function showTip(d, e) {
    tip.innerHTML = '';
    tip.appendChild(el('b', { text: d.name }));
    TIERS.forEach(function (t) { tip.appendChild(el('div', { cls: 'row' }, [el('span', { text: TIER_LABEL[t] }), el('em', { text: String(d[t] || 0) })])); });
    var rated = (d.green || 0) + (d.amber || 0) + (d.red || 0);
    if (rated) {
      var bar = el('div', { cls: 'os-rag', style: 'margin-top:8px' });
      ['g', 'a', 'r'].forEach(function (k, i) { var v = [d.green, d.amber, d.red][i] || 0; bar.appendChild(el('i', { cls: k, style: 'width:' + (100 * v / rated) + '%' })); });
      tip.appendChild(bar);
    }
    tip.hidden = false; moveTip(e);
  }
  function moveTip(e) { tip.style.left = Math.min(window.innerWidth - 230, e.clientX + 18) + 'px'; tip.style.top = (e.clientY + 14) + 'px'; }

  function updateHud() {
    var people = 0, leads = 0, g = 0, a = 0, r = 0;
    depts.forEach(function (d) { people += d.total; leads += (d.executive || 0) + (d.hod || 0) + (d.supervisor || 0); g += d.green || 0; a += d.amber || 0; r += d.red || 0; });
    countUp($('hudDepts'), depts.length); countUp($('hudPeople'), people); countUp($('hudLeads'), leads);
    var tot = g + a + r || 1, bars = $('hudRag').children;
    setTimeout(function () { bars[0].style.width = (100 * g / tot) + '%'; bars[1].style.width = (100 * a / tot) + '%'; bars[2].style.width = (100 * r / tot) + '%'; }, 200);
  }

  /* ---------------- Camera ---------------- */
  function applyCam() {
    if (landed) return;
    world.style.transform = 'translate3d(' + cam.x.toFixed(1) + 'px,0,0)';
    window.dispatchEvent(new CustomEvent('space:pan', { detail: { x: -cam.x } }));
    var mv = $('osMiniView'), mm = $('osMini');
    if (mv && worldW) { var w = mm.clientWidth; mv.style.left = (w * -cam.x / worldW) + 'px'; mv.style.width = Math.max(14, w * viewport.clientWidth / worldW) + 'px'; }
  }
  function loop() {
    raf = 0;
    if (cam.dragging || landed) return;
    if (cam.target != null) {
      cam.x += (cam.target - cam.x) * 0.09;
      if (Math.abs(cam.target - cam.x) < 0.5) { cam.x = cam.target; cam.target = null; }
    } else {
      cam.x += cam.vx; cam.vx *= 0.93;
      if (cam.x > maxX) { cam.x += (maxX - cam.x) * 0.2; cam.vx *= 0.5; }
      if (cam.x < minX) { cam.x += (minX - cam.x) * 0.2; cam.vx *= 0.5; }
    }
    applyCam();
    if (cam.target != null || Math.abs(cam.vx) > 0.1 || cam.x > maxX + 0.5 || cam.x < minX - 0.5) raf = requestAnimationFrame(loop);
  }
  function kick() { if (!raf) raf = requestAnimationFrame(loop); }
  function centerOn(px) { cam.target = Math.max(minX, Math.min(maxX, viewport.clientWidth / 2 - px)); cam.vx = 0; kick(); }
  function hideHint() { var h = $('osHint'); if (h) h.classList.add('gone'); }

  function enableControls() {
    var startX = 0, startCam = 0, lastX = 0, lastT = 0;
    viewport.addEventListener('pointerdown', function (e) {
      if (landed || e.button !== 0) return;
      cam.dragging = true; cam.moved = false; cam.target = null; startX = lastX = e.clientX; startCam = cam.x; lastT = performance.now(); cam.vx = 0;
    });
    window.addEventListener('pointermove', function (e) {
      if (!cam.dragging) return;
      var dx = e.clientX - startX;
      if (Math.abs(dx) > 6 && !cam.moved) { cam.moved = true; viewport.classList.add('dragging'); tip.hidden = true; hideHint(); }
      if (!cam.moved) return;
      var nx = startCam + dx;
      if (nx > maxX) nx = maxX + (nx - maxX) * 0.35;
      if (nx < minX) nx = minX + (nx - minX) * 0.35;
      cam.x = nx; applyCam();
      var now = performance.now(); cam.vx = (e.clientX - lastX) / Math.max(1, now - lastT) * 16; lastX = e.clientX; lastT = now;
    });
    window.addEventListener('pointerup', function () {
      if (!cam.dragging) return;
      cam.dragging = false; viewport.classList.remove('dragging'); kick();
      setTimeout(function () { cam.moved = false; }, 0);
    });
    viewport.addEventListener('wheel', function (e) {
      if (landed) return;
      e.preventDefault(); hideHint(); cam.target = null;
      cam.vx -= (Math.abs(e.deltaX) > Math.abs(e.deltaY) ? e.deltaX : e.deltaY) * 0.06; kick();
    }, { passive: false });
    viewport.addEventListener('keydown', function (e) {
      if (landed) return;
      if (e.key === 'ArrowRight') { cam.vx -= 14; kick(); e.preventDefault(); }
      if (e.key === 'ArrowLeft') { cam.vx += 14; kick(); e.preventDefault(); }
    });
    $('osMini').addEventListener('click', function (e) {
      var r = this.getBoundingClientRect(); centerOn((e.clientX - r.left) / r.width * worldW);
    });
    window.addEventListener('resize', function () { if (!landed) drawUniverse(); else drawLinks(); });
  }

  function drawMinimap() {
    var mm = $('osMini'); if (!mm) return;
    mm.querySelectorAll('.dot').forEach(function (n) { n.remove(); });
    placed.forEach(function (p) {
      var c = paletteFor(p.d.name);
      mm.appendChild(el('span', { cls: 'dot', style: 'left:' + (100 * p.x / worldW) + '%;top:' + (100 * p.y / viewport.clientHeight) + '%;color:' + c[2] }));
    });
  }

  /* ---------------- Search: fly to a department ---------------- */
  function onFind(e) {
    var q = e.target.value.trim().toLowerCase();
    var first = null;
    world.querySelectorAll('.os-planet-wrap').forEach(function (w) {
      var hit = q && w.getAttribute('data-name').toLowerCase().indexOf(q) >= 0;
      w.classList.toggle('match', !!hit);
      if (hit && !first) first = w;
    });
    if (first) { var p = placed.find(function (x) { return x.d.name === first.getAttribute('data-name'); }); if (p) centerOn(p.x); }
    if (e.key === 'Enter' && first) land(first.getAttribute('data-name'));
  }

  /* ---------------- Landing on a department ---------------- */
  function land(name) {
    var p = placed.find(function (x) { return x.d.name === name; });
    if (!p || landed) return;
    tip.hidden = true; hideHint();
    landed = name;
    var vw = viewport.clientWidth, vh = viewport.clientHeight, s = 2.6;
    $('orgSpace').classList.add('landed');
    world.querySelectorAll('.os-planet-wrap').forEach(function (w) { w.classList.toggle('target', w.getAttribute('data-name') === name); });
    world.classList.add('focus', 'flying');
    world.style.transform = 'translate3d(' + (vw * 0.74 - p.x * s) + 'px,' + (vh * 0.42 - p.y * s) + 'px,0) scale(' + s + ')';
    window.dispatchEvent(new CustomEvent('space:pan', { detail: { x: p.x * 3 } }));
    var c = paletteFor(name);
    setTimeout(function () { openSystem(name, c); }, 850);
  }

  function takeOff() {
    system.classList.remove('enter'); system.classList.add('leave');
    card.hidden = true;
    setTimeout(function () {
      system.hidden = true; system.classList.remove('leave');
      landed = null;
      $('orgSpace').classList.remove('landed');
      world.classList.remove('focus');
      applyCam();
      setTimeout(function () { world.classList.remove('flying'); world.querySelectorAll('.target').forEach(function (w) { w.classList.remove('target'); }); }, 1100);
    }, 380);
  }

  function openSystem(name, c) {
    system.hidden = false; system.classList.remove('leave'); system.classList.add('enter');
    system.style.setProperty('--sys-glow', c[3]);
    var sp = $('osSysPlanet');
    sp.style.setProperty('--c1', c[0]); sp.style.setProperty('--c2', c[1]); sp.style.setProperty('--c3', c[2]); sp.style.setProperty('--glow', c[3]);
    $('osSysName').textContent = name;
    $('osSysMeta').textContent = 'Loading crew…';
    $('osSysRag').innerHTML = '';
    lanes.querySelectorAll('.os-lane').forEach(function (n) { n.remove(); });
    links.innerHTML = '';
    card.hidden = true;
    getJson(base + 'department?name=' + encodeURIComponent(name)).then(renderSystem)
      .catch(function (e) { $('osSysMeta').textContent = 'Could not load: ' + e.message; });
  }

  var people = {};
  function renderSystem(res) {
    people = {};
    var total = 0, g = 0, a = 0, r = 0;
    TIERS.forEach(function (t) { (res.tiers[t] || []).forEach(function (p) { p.tier = t; people[p.empId] = p; total++;
      if (p.readiness === 'Green') g++; else if (p.readiness === 'Amber') a++; else if (p.readiness === 'Red') r++; }); });
    $('osSysMeta').textContent = total + (total === 1 ? ' person' : ' people') + ' · click anyone to see who they report to';
    var rag = $('osSysRag');
    if (g) rag.appendChild(el('span', { cls: 'g', text: g + ' ready' }));
    if (a) rag.appendChild(el('span', { cls: 'a', text: a + ' developing' }));
    if (r) rag.appendChild(el('span', { cls: 'r', text: r + ' need training' }));

    TIERS.forEach(function (t, li) {
      var list = res.tiers[t] || [];
      var crew = el('div', { cls: 'os-crew' });
      // Large departments: show people in batches so a lane of hundreds stays fast and readable.
      var LIMIT = 48, shown = Math.min(list.length, LIMIT);
      list.forEach(function (p) { p.tier = t; });
      list.slice(0, shown).forEach(function (p, i) {
        var m = el('button', { type: 'button', cls: 'os-member', 'data-emp': p.empId, title: p.name + ' (' + p.empId + ')',
          style: 'animation-delay:' + (0.15 + li * 0.12 + Math.min(i, 30) * 0.025).toFixed(3) + 's' }, [
          el('span', { cls: 'os-avatar', style: '--rc:' + (RAG[p.readiness] || '#334155'), text: initials(p.name) }),
          el('span', { cls: 'nm', text: p.name }), el('span', { cls: 'id', text: p.empId })]);
        m.addEventListener('click', function () { select(p.empId); });
        crew.appendChild(m);
      });
      if (list.length > shown) {
        var more = el('button', { type: 'button', cls: 'os-more-orb', text: '+' + (list.length - shown) + ' more' });
        more.addEventListener('click', function () {
          var next = list.slice(shown, shown + LIMIT * 2);
          next.forEach(function (p) {
            var m = el('button', { type: 'button', cls: 'os-member in', 'data-emp': p.empId, title: p.name + ' (' + p.empId + ')' }, [
              el('span', { cls: 'os-avatar', style: '--rc:' + (RAG[p.readiness] || '#334155'), text: initials(p.name) }),
              el('span', { cls: 'nm', text: p.name }), el('span', { cls: 'id', text: p.empId })]);
            m.addEventListener('click', function () { select(p.empId); });
            crew.insertBefore(m, more);
          });
          shown += next.length;
          if (shown >= list.length) more.remove(); else more.textContent = '+' + (list.length - shown) + ' more';
          drawLinks();
        });
        crew.appendChild(more);
      }
      crew.appendChild(el('button', { type: 'button', cls: 'os-add-orb', style: 'animation-delay:' + (0.2 + li * 0.12) + 's',
        'aria-label': 'Add ' + TIER_ONE[t] + ' to ' + res.name, onclick: function () { personForm(res.name, t); } }, [el('i', { text: '+' }), el('span', { text: 'Add ' + TIER_ONE[t] })]));
      lanes.appendChild(el('div', { cls: 'os-lane ' + t, style: 'animation-delay:' + (li * 0.1) + 's' }, [
        el('div', { cls: 'os-lane-label' }, [el('b', { text: TIER_LABEL[t] }), el('span', { text: list.length + (list.length === 1 ? ' person' : ' people') })]),
        crew]));
    });
    setTimeout(drawLinks, 900);
  }

  function drawLinks() {
    if (!landed) return;
    var lr = lanes.getBoundingClientRect(), st = lanes.scrollTop;
    links.setAttribute('width', lanes.scrollWidth); links.setAttribute('height', lanes.scrollHeight);
    links.innerHTML = '';
    var pos = {};
    lanes.querySelectorAll('.os-member').forEach(function (m) {
      var av = m.querySelector('.os-avatar').getBoundingClientRect();
      pos[m.getAttribute('data-emp')] = { x: av.left - lr.left + av.width / 2, top: av.top - lr.top + st, bottom: av.bottom - lr.top + st };
    });
    Object.keys(people).forEach(function (id) {
      var p = people[id], boss = p.reportsTo && people[p.reportsTo];
      if (!boss || !pos[id] || !pos[p.reportsTo]) return;
      var a = pos[p.reportsTo], b = pos[id];
      if (b.top <= a.bottom) return; // only draw downwards
      var midY = (a.bottom + b.top) / 2;
      var path = document.createElementNS('http://www.w3.org/2000/svg', 'path');
      path.setAttribute('d', 'M' + a.x + ',' + a.bottom + ' C' + a.x + ',' + midY + ' ' + b.x + ',' + midY + ' ' + b.x + ',' + b.top);
      path.setAttribute('stroke', TIER_COLOR[boss.tier] || '#7dd3fc');
      path.setAttribute('data-from', p.reportsTo); path.setAttribute('data-to', id);
      links.appendChild(path);
    });
  }

  function select(empId) {
    var p = people[empId]; if (!p) return;
    var rel = {}; rel[p.reportsTo] = 1;
    Object.keys(people).forEach(function (id) { if (people[id].reportsTo === empId) rel[id] = 1; });
    lanes.querySelectorAll('.os-crew').forEach(function (c) { c.classList.add('has-sel'); });
    lanes.querySelectorAll('.os-member').forEach(function (m) {
      var id = m.getAttribute('data-emp'); m.classList.toggle('sel', id === empId); m.classList.toggle('rel', !!rel[id]);
    });
    links.querySelectorAll('path').forEach(function (l) { l.classList.toggle('hot', l.getAttribute('data-from') === empId || l.getAttribute('data-to') === empId); });
    var reports = Object.keys(rel).filter(function (id) { return id !== p.reportsTo; }).length;
    var boss = people[p.reportsTo];
    card.innerHTML = '';
    card.appendChild(el('button', { type: 'button', cls: 'os-card-close', 'aria-label': 'Close', text: '×', onclick: deselect }));
    card.appendChild(el('div', { cls: 'os-lane ' + p.tier, style: 'display:block;padding:0;border:0;animation:none' }, [
      el('span', { cls: 'os-avatar', style: '--rc:' + (RAG[p.readiness] || '#334155'), text: initials(p.name) })]));
    card.appendChild(el('h3', { text: p.name }));
    card.appendChild(el('div', { cls: 'sub', text: (p.designation || TIER_ONE[p.tier]) }));
    card.appendChild(el('dl', null, [
      el('dt', { text: 'ID' }), el('dd', { text: p.empId }),
      el('dt', { text: 'Level' }), el('dd', { text: TIER_ONE[p.tier] }),
      el('dt', { text: 'Reports to' }), el('dd', { text: boss ? boss.name + ' (' + boss.empId + ')' : (p.reportsTo || '—') }),
      el('dt', { text: 'Direct team' }), el('dd', { text: reports + (reports === 1 ? ' person' : ' people') }),
      el('dt', { text: 'Readiness' }), el('dd', { text: p.readiness || 'Not assessed yet', style: 'color:' + (RAG[p.readiness] || '#cbd5e1') })]));
    card.appendChild(el('a', { cls: 'qx-btn primary', href: '/admin/employees/' + p.id, text: 'Open staff record' }));
    card.hidden = false;
  }
  function deselect() {
    card.hidden = true;
    lanes.querySelectorAll('.has-sel').forEach(function (c) { c.classList.remove('has-sel'); });
    lanes.querySelectorAll('.sel, .rel').forEach(function (m) { m.classList.remove('sel', 'rel'); });
    links.querySelectorAll('.hot').forEach(function (l) { l.classList.remove('hot'); });
  }

  /* ---------------- Forms ---------------- */
  function openModal(node) { modalBody.innerHTML = ''; modalBody.appendChild(node); modal.hidden = false; var f = modalBody.querySelector('input:not([type=radio])'); if (f) f.focus(); }
  function closeModal() { modal.hidden = true; }
  function field(label, name, type, required, extra) {
    var input = el('input', Object.assign({ name: name, type: type || 'text', autocomplete: 'off' }, extra || {}));
    if (required) input.required = true;
    return el('div', null, [el('label', null, [label, required ? el('span', { cls: 'req', text: ' *' }) : null]), input]);
  }
  function deptForm() {
    var msg = el('span', { cls: 'qx-msg' });
    var form = el('form', null, [el('h2', { text: 'Add a department' }), el('p', { cls: 'hint', text: 'A new planet appears in the universe straight away; land on it to add its people.' }),
      el('div', { cls: 'os-form-grid' }, [el('div', { cls: 'full' }, [field('Department name', 'name', 'text', true, { maxlength: '120' })])]),
      el('div', { cls: 'qx-actions' }, [el('button', { type: 'submit', cls: 'qx-btn primary', text: 'Create planet' }), msg])]);
    form.addEventListener('submit', function (ev) {
      ev.preventDefault();
      var name = form.elements.name.value.trim();
      postJson(base + 'department', { name: name }).then(function (r) {
        if (!r.ok) { msg.className = 'qx-msg err'; msg.textContent = r.j.error || 'Could not add.'; return; }
        closeModal();
        if (landed) takeOff();
        setTimeout(function () {
          loadDepartments(function () { var p = placed.find(function (x) { return x.d.name === name; }); if (p) { centerOn(p.x); setTimeout(function () { land(name); }, 1300); } });
        }, landed ? 500 : 0);
      });
    });
    openModal(form);
  }
  function personForm(dept, tier) {
    var msg = el('span', { cls: 'qx-msg' });
    var pick = el('div', { cls: 'os-tier-pick' });
    TIERS.forEach(function (t) {
      var r = el('input', { type: 'radio', name: 'tier', value: t }); if (t === tier) r.checked = true;
      pick.appendChild(el('label', null, [r, el('span', { text: TIER_ONE[t] })]));
    });
    var form = el('form', null, [
      el('h2', { text: 'Add a person to ' + dept }),
      el('p', { cls: 'hint', text: 'Only the ID and a password are needed. They will be asked to change the password at first sign-in.' }),
      el('div', { cls: 'os-form-grid' }, [
        el('div', { cls: 'full' }, [el('label', { text: 'Level' }), pick]),
        field('Employee ID (made for you, you can change it)', 'empId', 'text', true, { maxlength: '40', placeholder: 'e.g. H-014' }),
        field('Password', 'password', 'password', true, { autocomplete: 'new-password' })
      ]),
      el('details', null, [el('summary', { text: 'More details (optional)' }), el('div', { cls: 'os-form-grid' }, [
        field('Full name', 'name'), field('Designation', 'designation'), field('Email', 'email', 'email'), field('Mobile', 'mobile', 'tel'),
        field('Reports to (ID)', 'reportsTo'), field('Role family code', 'roleFamilyCode', 'text', false, { maxlength: '8' })
      ])]),
      el('p', { cls: 'hint', style: 'margin-top:10px', text: 'Password: at least 10 characters with upper and lower case letters, a number and a symbol.' }),
      el('div', { cls: 'qx-actions' }, [el('button', { type: 'submit', cls: 'qx-btn primary', text: 'Add to crew' }),
        el('button', { type: 'button', cls: 'qx-btn', text: 'Cancel', onclick: closeModal }), msg])
    ]);
    var idTouched = false;
    function suggestId() {
      var t = (form.querySelector('input[name=tier]:checked') || {}).value || tier;
      getJson(base + 'next-id?tier=' + encodeURIComponent(t)).then(function (r) {
        var f = form.elements.empId;
        if (f && (!idTouched || !f.value)) { f.value = r.id; idTouched = false; }
      }).catch(function () { });
    }
    pick.addEventListener('change', suggestId);
    setTimeout(function () { var f = form.elements.empId; if (f) f.addEventListener('input', function () { idTouched = true; }); suggestId(); }, 0);
    form.addEventListener('submit', function (ev) {
      ev.preventDefault();
      var v = function (n) { var f = form.elements[n]; return f ? f.value : ''; };
      msg.className = 'qx-msg'; msg.textContent = 'Saving…';
      postJson(base + 'person', { department: dept, tier: v('tier'), empId: v('empId'), password: v('password'), name: v('name'),
        designation: v('designation'), email: v('email'), mobile: v('mobile'), reportsTo: v('reportsTo'), roleFamilyCode: v('roleFamilyCode') })
        .then(function (r) {
          if (!r.ok) { msg.className = 'qx-msg err'; msg.textContent = r.j.error || r.j.message || 'Could not add.'; return; }
          closeModal();
          getJson(base + 'departments').then(function (rows) { depts = rows; updateHud(); });
          openSystem(dept, paletteFor(dept));
        });
    });
    openModal(form);
  }

  document.addEventListener('DOMContentLoaded', function () {
    if (!$('orgSpace')) return;
    viewport = $('osViewport'); world = $('osWorld'); tip = $('osTip'); system = $('osSystem');
    lanes = $('osLanes'); links = $('osLinks'); card = $('osCard'); modal = $('osModal'); modalBody = $('osModalBody');
    $('osAddDept').addEventListener('click', deptForm);
    $('osBack').addEventListener('click', takeOff);
    $('osFind').addEventListener('input', onFind);
    $('osFind').addEventListener('keydown', function (e) { if (e.key === 'Enter') { e.preventDefault(); onFind(e); } });
    modal.addEventListener('click', function (e) { if (e.target.hasAttribute('data-close')) closeModal(); });
    document.addEventListener('keydown', function (e) {
      if (e.key !== 'Escape') return;
      if (!modal.hidden) closeModal(); else if (!card.hidden) deselect(); else if (landed) takeOff();
    });
    lanes.addEventListener('click', function (e) { if (e.target === lanes || e.target.classList.contains('os-crew')) deselect(); });
    enableControls();
    loadDepartments();
  });
})();
