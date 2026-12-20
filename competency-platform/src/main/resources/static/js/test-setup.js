'use strict';
/* Test set-up form: area tree with counts, live "available" count, department multi-select, window days <-> end date. */
(function () {
  var $ = function (id) { return document.getElementById(id); };
  var TYPE_NAMES = { single: 'Single answer', multi: 'Multiple answers', truefalse: 'True / false', match: 'Match pairs',
    sequence: 'Put in order', numeric: 'Numeric', sjt: 'Situation judgement', passage: 'Passage', fill_blank: 'Fill in the blank',
    short_text: 'Short answer', audio_response: 'Spoken answer' };
  var counts = {}, form;

  function el(tag, attrs, kids) {
    var e = document.createElement(tag);
    if (attrs) Object.keys(attrs).forEach(function (k) {
      if (k === 'text') e.textContent = attrs[k]; else if (k === 'cls') e.className = attrs[k]; else e.setAttribute(k, attrs[k]);
    });
    (kids || []).forEach(function (c) { if (c != null) e.appendChild(typeof c === 'string' ? document.createTextNode(c) : c); });
    return e;
  }
  function tokenFor(n) { return n.level === 'competency' ? 'C:' + n.code : n.level === 'sub' ? 'S:' + n.code : n.level === 'topic' ? 'T:' + n.id : 'ST:' + n.id; }

  /* ---- Area tree ---- */
  function nodeRow(n, depth) {
    var tok = tokenFor(n), c = counts[tok] || 0;
    var box = el('input', { type: 'checkbox', name: 'scope', value: tok, 'data-label': n.code + ' ' + n.name });
    var kids = n.children || [];
    var toggle = kids.length ? el('button', { type: 'button', cls: 'ts-tog', 'aria-expanded': 'false', 'aria-label': 'Open ' + n.name, text: '›' }) : el('span', { cls: 'ts-tog-sp' });
    var row = el('div', { cls: 'ts-node lvl-' + n.level + (c === 0 ? ' empty' : '') }, [
      toggle,
      el('label', null, [box, el('span', { cls: 'code', text: n.code }), el('span', { cls: 'nm', text: n.name })]),
      el('span', { cls: 'cnt', title: 'Approved exam questions', text: String(c) })
    ]);
    var wrap = el('div', { cls: 'ts-branch', 'data-depth': String(depth) }, [row]);
    if (kids.length) {
      var inner = el('div', { cls: 'ts-kids', hidden: '' });
      kids.forEach(function (k) { inner.appendChild(nodeRow(k, depth + 1)); });
      wrap.appendChild(inner);
      toggle.addEventListener('click', function () {
        var open = inner.hasAttribute('hidden'); if (open) inner.removeAttribute('hidden'); else inner.setAttribute('hidden', '');
        toggle.setAttribute('aria-expanded', open ? 'true' : 'false'); toggle.classList.toggle('open', open);
      });
    }
    box.addEventListener('change', function () {
      // Ticking a parent covers everything under it, so its children are switched off and greyed.
      if (inner) inner.querySelectorAll('input[name=scope]').forEach(function (x) { x.checked = false; x.disabled = box.checked; });
      refreshChosen(); refreshAvailable();
    });
    return wrap;
  }
  var inner;
  function buildTree(tree) {
    var host = $('tsTree'); host.innerHTML = '';
    tree.forEach(function (c) { inner = null; host.appendChild(nodeRow(c, 0)); });
  }
  function refreshChosen() {
    var host = $('tsChosen'); host.innerHTML = '';
    var picked = form.querySelectorAll('input[name=scope]:checked');
    if (!picked.length) { host.appendChild(el('span', { cls: 'ts-none', text: 'Nothing chosen yet.' })); return; }
    picked.forEach(function (b) {
      var chip = el('span', { cls: 'ts-chip' }, [b.getAttribute('data-label'), el('button', { type: 'button', 'aria-label': 'Remove', text: '×' })]);
      chip.querySelector('button').addEventListener('click', function () { b.checked = false; b.dispatchEvent(new Event('change')); });
      host.appendChild(chip);
    });
  }
  function onFind() {
    var q = $('tsFind').value.trim().toLowerCase();
    $('tsTree').querySelectorAll('.ts-branch').forEach(function (b) {
      var row = b.querySelector('.ts-node');
      var hit = !q || b.textContent.toLowerCase().indexOf(q) >= 0;
      b.style.display = hit ? '' : 'none';
      if (q && hit) { var k = b.querySelector(':scope > .ts-kids'); if (k && k.textContent.toLowerCase().indexOf(q) >= 0) k.removeAttribute('hidden'); }
      row.classList.toggle('hit', !!q && row.textContent.toLowerCase().indexOf(q) >= 0);
    });
  }

  /* ---- Live available count ---- */
  var availTimer;
  function params() {
    var scope = [], types = [], dods = [];
    form.querySelectorAll('input[name=scope]:checked').forEach(function (b) { scope.push(b.value); });
    if (!$('tsAllTypes').checked) form.querySelectorAll('input[name=qtypes]:checked').forEach(function (b) { types.push(b.value); });
    form.querySelectorAll('input[name=dods]:checked').forEach(function (b) { dods.push(b.value); });
    var p = 'scope=' + encodeURIComponent(scope.join(',')) + '&qtypes=' + encodeURIComponent(types.join(',')) + '&dods=' + encodeURIComponent(dods.join(','));
    if ($('tsTimeMin').value) p += '&timeMin=' + encodeURIComponent($('tsTimeMin').value);
    if ($('tsTimeMax').value) p += '&timeMax=' + encodeURIComponent($('tsTimeMax').value);
    return { q: p, scope: scope };
  }
  function refreshAvailable() {
    clearTimeout(availTimer);
    availTimer = setTimeout(function () {
      var p = params(), box = $('tsAvail');
      if (!p.scope.length) { box.className = 'ts-avail'; box.textContent = 'Choose an area to see how many questions are available.'; return; }
      fetch('/admin/tests/api/available?' + p.q, { credentials: 'same-origin', headers: { Accept: 'application/json' } })
        .then(function (r) { return r.json(); }).then(function (res) {
          var need = Number($('tsCount').value || 0), have = Number(res.available || 0);
          box.className = 'ts-avail ' + (have >= need ? 'ok' : 'short');
          var mins = Math.max(5, Math.ceil((res.avgSeconds || 60) * need / 60 * 1.1));
          box.innerHTML = '';
          box.appendChild(el('b', { text: have + ' questions available' }));
          box.appendChild(document.createTextNode(have >= need
            ? ' — enough for ' + need + '. Suggested duration about ' + mins + ' minutes.'
            : ' — the test needs ' + need + '. Choose more areas, relax the filters or lower the number.'));
          if (res.byType && res.byType.length) {
            box.appendChild(el('div', { cls: 'ts-bytype', text: res.byType.map(function (t) { return (TYPE_NAMES[t.type] || t.type) + ': ' + t.n; }).join(' · ') }));
          }
          $('tsDurNote').textContent = '0 = worked out from the questions\u2019 times (about ' + mins + ' min).';
        }).catch(function () { box.className = 'ts-avail'; box.textContent = 'Could not check availability.'; });
    }, 250);
  }

  /* ---- Departments multi-select ---- */
  function buildMulti(host, values) {
    var name = host.getAttribute('data-name'), empty = host.getAttribute('data-empty');
    var btn = el('button', { type: 'button', cls: 'ts-multi-btn', 'aria-expanded': 'false', text: empty });
    var menu = el('div', { cls: 'ts-multi-menu', hidden: '' });
    var find = el('input', { type: 'search', placeholder: 'Search…' });
    menu.appendChild(find);
    var list = el('div', { cls: 'ts-multi-list' });
    values.forEach(function (v) { list.appendChild(el('label', null, [el('input', { type: 'checkbox', name: name, value: v }), el('span', { text: v })])); });
    menu.appendChild(list);
    host.appendChild(btn); host.appendChild(menu);
    function label() {
      var on = Array.prototype.map.call(list.querySelectorAll('input:checked'), function (b) { return b.value; });
      btn.textContent = on.length ? (on.length <= 2 ? on.join(', ') : on.length + ' departments') : empty;
    }
    btn.addEventListener('click', function () { var open = menu.hasAttribute('hidden'); if (open) { menu.removeAttribute('hidden'); find.focus(); } else menu.setAttribute('hidden', ''); btn.setAttribute('aria-expanded', open); });
    list.addEventListener('change', label);
    find.addEventListener('input', function () { var q = find.value.toLowerCase(); list.querySelectorAll('label').forEach(function (l) { l.style.display = l.textContent.toLowerCase().indexOf(q) >= 0 ? '' : 'none'; }); });
    document.addEventListener('click', function (e) { if (!host.contains(e.target)) { menu.setAttribute('hidden', ''); btn.setAttribute('aria-expanded', 'false'); } });
  }

  /* ---- Window: days <-> closing date ---- */
  function toLocal(d) { var p = function (n) { return (n < 10 ? '0' : '') + n; }; return d.getFullYear() + '-' + p(d.getMonth() + 1) + '-' + p(d.getDate()) + 'T' + p(d.getHours()) + ':' + p(d.getMinutes()); }
  function wireWindow() {
    var start = $('tsStart'), days = $('tsDays'), end = $('tsEnd');
    function fromDays() { if (!start.value || !days.value) return; var d = new Date(start.value); d.setDate(d.getDate() + Number(days.value)); end.value = toLocal(d); }
    function fromEnd() { if (!start.value || !end.value) return; var ms = new Date(end.value) - new Date(start.value); if (ms > 0) days.value = Math.max(1, Math.round(ms / 86400000)); }
    days.addEventListener('input', fromDays);
    start.addEventListener('change', function () { if (days.value) fromDays(); else fromEnd(); });
    end.addEventListener('change', fromEnd);
  }

  document.addEventListener('DOMContentLoaded', function () {
    form = $('tsForm'); if (!form) return;
    // Test / Retest
    form.querySelectorAll('input[name=kind]').forEach(function (r) {
      r.addEventListener('change', function () { var re = form.querySelector('input[name=kind]:checked').value === 'T1'; $('tsRetestBox').hidden = !re; $('tsRetestOf').required = re; });
    });
    // Time presets
    form.querySelectorAll('input[name=timePreset]').forEach(function (r) {
      r.addEventListener('change', function () {
        var v = form.querySelector('input[name=timePreset]:checked').value;
        $('tsTimeCustom').hidden = v !== 'custom';
        if (v !== 'custom') { var p = v.split('-'); $('tsTimeMin').value = p[0] && p[0] !== '0' ? (Number(p[0]) + 1) : ''; $('tsTimeMax').value = p[1] || ''; }
        refreshAvailable();
      });
    });
    ['tsTimeMin', 'tsTimeMax', 'tsCount'].forEach(function (id) { $(id).addEventListener('input', refreshAvailable); });
    form.querySelectorAll('input[name=dods]').forEach(function (b) { b.addEventListener('change', refreshAvailable); });
    $('tsAllTypes').addEventListener('change', function () {
      form.querySelectorAll('input[name=qtypes]').forEach(function (b) { b.checked = $('tsAllTypes').checked; b.disabled = $('tsAllTypes').checked; });
      refreshAvailable();
    });
    $('tsFind').addEventListener('input', onFind);
    wireWindow();
    form.addEventListener('submit', function (e) {
      var msg = $('tsMsg');
      if (!$('tsTitle').value.trim()) { e.preventDefault(); msg.textContent = 'Give the test a name.'; $('tsTitle').focus(); return; }
      if (!form.querySelector('input[name=scope]:checked')) { e.preventDefault(); msg.textContent = 'Choose at least one area for the questions.'; return; }
      if (!$('tsRetestBox').hidden && !$('tsRetestOf').value) { e.preventDefault(); msg.textContent = 'Choose which test this is a retest of.'; return; }
      msg.textContent = 'Creating…';
    });

    fetch('/admin/tests/api/setup-data', { credentials: 'same-origin', headers: { Accept: 'application/json' } })
      .then(function (r) { return r.json(); }).then(function (d) {
        counts = d.counts || {};
        buildTree(d.tree || []);
        refreshChosen();
        var types = $('tsTypes');
        (d.types || []).forEach(function (t) {
          types.appendChild(el('label', { cls: 'ts-check' }, [el('input', { type: 'checkbox', name: 'qtypes', value: t, checked: '', disabled: '' }), ' ' + (TYPE_NAMES[t] || t)]));
        });
        types.querySelectorAll('input').forEach(function (b) { b.addEventListener('change', refreshAvailable); });
        buildMulti($('tsDepts'), d.departments || []);
        var re = $('tsRetestOf');
        (d.earlierTests || []).forEach(function (t) { re.appendChild(el('option', { value: String(t.id), text: t.code + ' — ' + t.title })); });
      }).catch(function () { $('tsTree').innerHTML = '<div class="ts-loading">Could not load the areas.</div>'; });
  });
})();
