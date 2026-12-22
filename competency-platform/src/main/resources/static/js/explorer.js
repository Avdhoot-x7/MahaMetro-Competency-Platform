'use strict';
/* Question bank explorer: competencies -> sub-competencies -> types -> questions -> pop-up. Data comes from small JSON calls. */
(function () {
  var root, stage, crumbs, modal, body, canEditPage;
  var base = '/questions/explorer/api/';
  var TYPE_NAMES = { single: 'Single answer', multi: 'Multiple answers', truefalse: 'True / false', match: 'Match pairs',
    sequence: 'Put in order', numeric: 'Numeric', sjt: 'Situation judgement', passage: 'Passage', fill_blank: 'Fill in the blank',
    short_text: 'Short answer', audio_response: 'Spoken answer' };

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
    return fetch(url, { credentials: 'same-origin', headers: { 'Accept': 'application/json' } })
      .then(function (r) { if (!r.ok) throw new Error('HTTP ' + r.status); return r.json(); });
  }
  function n(v) { return v == null ? 0 : Number(v); }
  function typeName(t) { return TYPE_NAMES[t] || t || '-'; }
  function pill(status) { return el('span', { cls: 'pill ' + (status || ''), text: status === 'APPROVED' ? 'Active' : (status || '-').replace('_', ' ').toLowerCase() }); }
  function bar(part, whole) {
    var w = whole > 0 ? Math.round(100 * part / whole) : 0, i = el('i');
    setTimeout(function () { i.style.width = w + '%'; }, 120);
    return el('div', { cls: 'bar', title: part + ' of ' + whole + ' active' }, [i]);
  }
  var CAT = { Behavioural: ['#7c3aed', '#ddd6fe', 'rgba(139,92,246,.6)'], Core: ['#0369a1', '#bae6fd', 'rgba(56,189,248,.6)'],
    Domain: ['#b45309', '#fde68a', 'rgba(245,158,11,.55)'], Functional: ['#0f766e', '#99f6e4', 'rgba(20,184,166,.55)'] };
  function orb(cat) { var c = CAT[cat] || ['#334155', '#cbd5e1', 'rgba(148,163,184,.5)']; return el('span', { cls: 'orb', style: '--c1:' + c[0] + ';--c2:' + c[1] + ';--glow:' + c[2] }); }
  function rowIn(tr, i) { tr.classList.add('row-in'); tr.style.animationDelay = Math.min(i, 25) * 0.035 + 's'; return tr; }
  function countUp(node, to) {
    var t0 = performance.now();
    (function step(now) { var k = Math.min(1, (now - t0) / 1100), e = 1 - Math.pow(1 - k, 3); node.textContent = Math.round(to * e).toLocaleString(); if (k < 1) requestAnimationFrame(step); })(t0);
  }
  var hudDone = false;
  function setCrumbs(parts) {
    crumbs.innerHTML = '';
    parts.forEach(function (p, i) {
      if (i > 0) crumbs.appendChild(el('span', { cls: 'sep', text: '/' }));
      crumbs.appendChild(p.go ? el('button', { type: 'button', text: p.label, onclick: p.go }) : el('span', { cls: 'here', text: p.label }));
    });
  }

  /* Level 1: competencies */
  function showCompetencies() {
    setCrumbs([{ label: 'All competencies' }]);
    stage.innerHTML = '<div class="qx-loading">Loading…</div>';
    getJson(base + 'competencies').then(function (rows) {
      var tb = el('tbody');
      if (!hudDone) {
        hudDone = true;
        var subs = 0, qs = 0, act = 0;
        rows.forEach(function (c) { subs += n(c.subs); qs += n(c.total); act += n(c.active); });
        countUp(document.getElementById('hudComp'), rows.length); countUp(document.getElementById('hudSubs'), subs);
        countUp(document.getElementById('hudQs'), qs); countUp(document.getElementById('hudActive'), act);
      }
      rows.forEach(function (c, idx) {
        var tr = rowIn(el('tr', { cls: 'clickable', 'data-level': 'competency' }, [
          el('td', null, [el('div', { cls: 'comp-cell' }, [el('span', { cls: 'chev', text: '›' }), orb(c.category),
            el('div', null, [el('b', { text: c.name }), el('div', { cls: 'muted2', text: c.code + ' · ' + (c.category || '') })])])]),
          el('td', { cls: 'num', text: String(n(c.subs)) }),
          el('td', { cls: 'num' }, [el('b', { text: String(n(c.total)) }), bar(n(c.active), n(c.total))]),
          el('td', { cls: 'num hide-sm', text: String(n(c.active)) })
        ]), idx);
        tr.addEventListener('click', function () { toggle(tr, function (cell) { loadSubs(c, cell); }); });
        tb.appendChild(tr);
      });
      stage.innerHTML = '';
      setTimeout(applyFilter, 0);
      stage.appendChild(el('div', { cls: 'table-responsive' }, [el('table', { cls: 'qx' }, [
        el('thead', null, [el('tr', null, [el('th', { text: 'Competency' }), el('th', { cls: 'num', text: 'Sub-competencies' }),
          el('th', { cls: 'num', text: 'Questions' }), el('th', { cls: 'num hide-sm', text: 'Active' })])]), tb])]));
    }).catch(fail);
  }

  /* opens/closes a nested row under tr */
  function toggle(tr, fill) {
    var next = tr.nextElementSibling;
    if (next && next.classList.contains('nest')) { next.remove(); tr.classList.remove('open'); return; }
    tr.classList.add('open');
    var cell = el('div', { cls: 'nest-wrap' }, [el('div', { cls: 'qx-loading', text: 'Loading…' })]);
    tr.parentNode.insertBefore(el('tr', { cls: 'nest' }, [el('td', { colspan: String(tr.children.length) }, [cell])]), tr.nextSibling);
    fill(cell);
  }

  /* Level 2: sub-competencies of a competency */
  function loadSubs(c, cell) {
    getJson(base + 'subs?competency=' + encodeURIComponent(c.code)).then(function (rows) {
      if (!rows.length) { cell.innerHTML = '<div class="qx-empty">No sub-competencies.</div>'; return; }
      var tb = el('tbody');
      rows.forEach(function (s, idx) {
        var tr = rowIn(el('tr', { cls: 'clickable', 'data-level': 'sub' }, [
          el('td', null, [el('span', { cls: 'chev', text: '›' }), el('span', { cls: 'mono', text: s.code === '-' ? '' : s.code + '  ' }), el('span', { text: s.name })]),
          el('td', { cls: 'num hide-sm', text: s.maxDod != null ? 'up to ' + s.maxDod : '-' }),
          el('td', { cls: 'num' }, [el('b', { text: String(n(s.total)) }), bar(n(s.active), n(s.total))]),
          el('td', { cls: 'num hide-sm', text: String(n(s.types)) })
        ]), idx);
        tr.addEventListener('click', function (ev) {
          ev.stopPropagation();
          if (n(s.total) === 0) return;
          toggle(tr, function (inner) {
            if (n(s.types) > 1) loadTypes(c, s, inner); else loadQuestions(c, s, '', inner, 0);
          });
        });
        tb.appendChild(tr);
      });
      cell.innerHTML = '';
      cell.appendChild(el('table', { cls: 'qx' }, [el('thead', null, [el('tr', null, [el('th', { text: 'Sub-competency' }),
        el('th', { cls: 'num hide-sm', text: 'DoD' }), el('th', { cls: 'num', text: 'Questions' }), el('th', { cls: 'num hide-sm', text: 'Types' })])]), tb]));
      setCrumbs([{ label: 'All competencies', go: showCompetencies }, { label: c.name }]);
      applyFilter();
    }).catch(function (e) { cell.innerHTML = '<div class="qx-empty">Could not load: ' + e.message + '</div>'; });
  }

  /* Level 3: question types inside a sub-competency */
  function loadTypes(c, s, cell) {
    getJson(base + 'types?competency=' + encodeURIComponent(c.code) + '&sub=' + encodeURIComponent(s.code)).then(function (rows) {
      var tb = el('tbody');
      rows.forEach(function (t, idx) {
        var tr = rowIn(el('tr', { cls: 'clickable' }, [
          el('td', null, [el('span', { cls: 'chev', text: '›' }), el('span', { text: typeName(t.type) })]),
          el('td', { cls: 'num' }, [el('b', { text: String(n(t.total)) })])
        ]), idx);
        tr.addEventListener('click', function (ev) { ev.stopPropagation(); toggle(tr, function (inner) { loadQuestions(c, s, t.type, inner, 0); }); });
        tb.appendChild(tr);
      });
      cell.innerHTML = '';
      cell.appendChild(el('table', { cls: 'qx' }, [el('thead', null, [el('tr', null, [el('th', { text: 'Question type' }), el('th', { cls: 'num', text: 'Questions' })])]), tb]));
    });
  }

  /* Level 4: questions */
  function questionTable(items) {
    var tb = el('tbody');
    items.forEach(function (q, i) { tb.appendChild(rowIn(questionRow(q), i)); });
    return el('table', { cls: 'qx' }, [el('thead', null, [el('tr', null, [el('th', { text: 'Code' }), el('th', { text: 'Question' }),
      el('th', { cls: 'hide-sm', text: 'Type' }), el('th', { cls: 'num hide-sm', text: 'DoD' }), el('th', { cls: 'num hide-sm', text: 'Time' }), el('th', { text: 'Status' })])]), tb]);
  }
  function questionRow(q) {
    var tr = el('tr', { cls: 'clickable' + (q.status === 'RETIRED' ? ' retired' : ''), 'data-level': 'q' }, [
      el('td', null, [el('span', { cls: 'mono', text: q.code })]),
      el('td', null, [el('span', { text: q.text })]),
      el('td', { cls: 'hide-sm muted2', text: typeName(q.type) }),
      el('td', { cls: 'num hide-sm', text: q.dod != null ? String(q.dod) : '-' }),
      el('td', { cls: 'num hide-sm', text: q.time != null ? q.time + ' s' : '-' }),
      el('td', null, [pill(q.status)])
    ]);
    tr.addEventListener('click', function (ev) { ev.stopPropagation(); openQuestion(q.id); });
    return tr;
  }
  function loadQuestions(c, s, type, cell, page) {
    var url = base + 'questions?competency=' + encodeURIComponent(c.code) + '&sub=' + encodeURIComponent(s.code)
      + '&type=' + encodeURIComponent(type || '') + '&page=' + page;
    getJson(url).then(function (res) {
      if (page === 0) { cell.innerHTML = ''; cell.appendChild(questionTable(res.items)); }
      else { var tb = cell.querySelector('tbody'); res.items.forEach(function (q) { tb.appendChild(questionRow(q)); }); }
      var old = cell.querySelector('.more'); if (old) old.remove();
      applyFilter();
      var shown = (page + 1) * res.pageSize;
      if (shown < res.total) {
        cell.appendChild(el('button', { type: 'button', cls: 'more', text: 'Show more (' + (res.total - shown) + ' left)',
          onclick: function (ev) { ev.stopPropagation(); loadQuestions(c, s, type, cell, page + 1); } }));
      }
    }).catch(function (e) { cell.innerHTML = '<div class="qx-empty">Could not load: ' + e.message + '</div>'; });
  }

  /* Search: filters only the rows that are open on screen, at the level picked under the box. */
  var scope = 'q';
  var LEVEL_NAMES = { competency: 'competencies', sub: 'sub-competencies', q: 'questions' };
  function applyFilter() {
    var input = document.getElementById('qxSearch'), note = document.getElementById('qxSearchNote');
    if (!input) return;
    var term = input.value.trim().toLowerCase();
    stage.querySelectorAll('tr.search-hide').forEach(function (r) { r.classList.remove('search-hide'); });
    stage.querySelectorAll('tr.search-hit').forEach(function (r) { r.classList.remove('search-hit'); });
    var results = document.getElementById('qxResults');
    if (results && scope !== 'q') { results.hidden = true; results.innerHTML = ''; }
    if (!term) { note.textContent = ''; if (results) { results.hidden = true; results.innerHTML = ''; } return; }
    if (scope === 'q') { searchBank(term, note, results); return; }
    var rows = stage.querySelectorAll('tr[data-level="' + scope + '"]');
    if (!rows.length) {
      note.textContent = scope === 'competency' ? 'Nothing loaded yet.'
        : (scope === 'sub' ? 'Open a competency first: only open rows are searched.' : 'Open a sub-competency first: only open rows are searched.');
      return;
    }
    var hits = 0;
    rows.forEach(function (r) {
      var match = r.textContent.toLowerCase().indexOf(term) >= 0;
      if (match) { hits++; r.classList.add('search-hit'); }
      else {
        r.classList.add('search-hide');
        var next = r.nextElementSibling;
        if (next && next.classList.contains('nest')) next.classList.add('search-hide');
      }
    });
    note.textContent = hits + ' of ' + rows.length + ' open ' + LEVEL_NAMES[scope] + ' match';
  }
  /* Question search runs on the server across the whole bank (not only the open rows). */
  var searchSeq = 0;
  function searchBank(term, note, results) {
    if (!results) return;
    if (term.length < 2) { note.textContent = 'Type at least 2 letters.'; results.hidden = true; return; }
    var my = ++searchSeq;
    note.textContent = 'Searching…';
    getJson(base + 'search?q=' + encodeURIComponent(term)).then(function (res) {
      if (my !== searchSeq) return;                       // a newer search has started
      results.innerHTML = '';
      var items = res.items || [];
      note.textContent = items.length === 0 ? 'No question matches "' + term + '".'
        : (items.length >= 50 ? 'First 50 matches; type more to narrow down.' : items.length + ' question(s) match.');
      if (!items.length) { results.hidden = true; return; }
      var head = el('div', { cls: 'qx-results-head' }, [
        el('b', { text: 'Search results' }),
        el('button', { type: 'button', cls: 'qx-btn', text: 'Clear', onclick: function () {
          var input = document.getElementById('qxSearch'); input.value = ''; applyFilter(); input.focus(); } })
      ]);
      results.appendChild(head);
      results.appendChild(questionTable(items));
      results.hidden = false;
    }).catch(function (e) { if (my === searchSeq) note.textContent = 'Search failed: ' + e.message; });
  }
  var searchTimer;
  function onSearch() { clearTimeout(searchTimer); searchTimer = setTimeout(applyFilter, 250); }
  function setScope(btn) {
    scope = btn.getAttribute('data-scope');
    document.querySelectorAll('.qx-scope button').forEach(function (b) {
      var on = b === btn; b.classList.toggle('on', on); b.setAttribute('aria-checked', on ? 'true' : 'false');
    });
    applyFilter();
  }

  /* Hierarchy tree (for drop-downs), loaded once */
  var treeCache = null;
  function loadTree(force) {
    if (treeCache && !force) return Promise.resolve(treeCache);
    return getJson(base + 'tree').then(function (t) { treeCache = t; return t; });
  }
  function findNode(list, code) { for (var i = 0; i < (list || []).length; i++) if (list[i].code === code) return list[i]; return null; }
  function selectEl(id, items, value, emptyLabel) {
    var sel = el('select', { id: id });
    sel.appendChild(el('option', { value: '', text: emptyLabel }));
    items.forEach(function (it) {
      var o = el('option', { value: String(it.id != null ? it.id : it.code), text: (it.code ? it.code + '  ' : '') + it.name });
      if (String(value) === String(it.id != null ? it.id : it.code)) o.selected = true;
      sel.appendChild(o);
    });
    return sel;
  }
  function postJson(url, payload) {
    var headers = { 'Content-Type': 'application/json', 'Accept': 'application/json' };
    var tokenMeta = document.querySelector('meta[name="_csrf"]'), headerMeta = document.querySelector('meta[name="_csrf_header"]');
    if (tokenMeta && tokenMeta.content) headers[headerMeta ? headerMeta.content : 'X-CSRF-TOKEN'] = tokenMeta.content;
    return fetch(url, { method: 'POST', credentials: 'same-origin', headers: headers, body: JSON.stringify(payload || {}) })
      .then(function (r) { return r.json().catch(function () { return {}; }).then(function (j) { return { ok: r.ok, j: j }; }); });
  }

  /* Add a competency / sub-competency / topic / sub-topic */
  function openAdd() {
    modal.hidden = false; document.body.style.overflow = 'hidden';
    body.innerHTML = '<div class="qx-loading">Loading…</div>';
    loadTree(true).then(function (tree) {
      var panel = el('div', { cls: 'qx-panel qx-form' });
      panel.appendChild(el('h2', { id: 'qxTitle', text: 'Add to the question structure' }));
      panel.appendChild(el('p', { cls: 'muted2', text: 'Competency → Sub-competency → Topic → Sub-topic. Codes are made for you.' }));
      var level = el('select', { id: 'addLevel' }, [el('option', { value: 'competency', text: 'Competency' }), el('option', { value: 'sub', text: 'Sub-competency' }),
        el('option', { value: 'topic', text: 'Topic' }), el('option', { value: 'subtopic', text: 'Sub-topic' })]);
      var parents = el('div', { cls: 'qx-grid' }), extra = el('div', { cls: 'qx-grid' });
      var name = el('input', { type: 'text', id: 'addName', placeholder: 'Name', maxlength: '200' });
      var msg = el('span', { cls: 'qx-msg' });
      function field(label, input) { return el('label', { cls: 'qx-field' }, [el('span', { text: label }), input]); }
      function redraw() {
        parents.innerHTML = ''; extra.innerHTML = '';
        var lv = level.value;
        if (lv !== 'competency') {
          var cSel = selectEl('addComp', tree, '', 'Choose competency');
          parents.appendChild(field('Competency', cSel));
          var sSel = null, tSel = null;
          var drawSub = function () {
            if (sSel) sSel.parentNode.remove(); if (tSel) { tSel.parentNode.remove(); tSel = null; }
            if (lv === 'sub') return;
            var c = findNode(tree, cSel.value);
            sSel = selectEl('addSub', c ? c.children : [], '', 'Choose sub-competency');
            parents.appendChild(field('Sub-competency', sSel));
            sSel.addEventListener('change', function () {
              if (tSel) { tSel.parentNode.remove(); tSel = null; }
              if (lv !== 'subtopic') return;
              var sc = c ? findNode(c.children, sSel.value) : null;
              tSel = selectEl('addTopic', sc ? sc.children : [], '', 'Choose topic');
              parents.appendChild(field('Topic', tSel));
            });
          };
          cSel.addEventListener('change', drawSub);
        }
        if (lv === 'competency') {
          extra.appendChild(field('Category', el('select', { id: 'addCat' }, ['Behavioural', 'Core', 'Domain', 'Functional'].map(function (c) { return el('option', { value: c, text: c }); }))));
        }
        if (lv === 'sub') {
          var d = el('select', { id: 'addDod' }); [1, 2, 3, 4, 5].forEach(function (k) { var o = el('option', { value: String(k), text: 'DoD up to ' + k }); if (k === 3) o.selected = true; d.appendChild(o); });
          extra.appendChild(field('Highest DoD', d));
        }
      }
      level.addEventListener('change', redraw);
      panel.appendChild(el('div', { cls: 'qx-grid' }, [field('What to add', level)]));
      panel.appendChild(parents); panel.appendChild(field('Name', name)); panel.appendChild(extra);
      panel.appendChild(el('div', { cls: 'qx-actions' }, [
        el('button', { type: 'button', cls: 'qx-btn primary', text: 'Add', onclick: function () {
          var lv = level.value, v = function (id) { var x = panel.querySelector('#' + id); return x ? x.value : ''; };
          var payload = { level: lv, name: name.value, category: v('addCat'), maxDod: Number(v('addDod') || 3) };
          if (lv === 'sub') payload.parent = v('addComp');
          if (lv === 'topic') payload.parent = v('addSub');
          if (lv === 'subtopic') payload.parentTopicId = Number(v('addTopic')) || null;
          msg.className = 'qx-msg'; msg.textContent = 'Saving…';
          postJson(base + 'node', payload).then(function (res) {
            if (res.ok) { msg.className = 'qx-msg ok'; msg.textContent = 'Added ' + res.j.created + '.'; name.value = ''; treeCache = null; hudDone = false; showCompetencies(); loadTree(true).then(function (t) { tree = t; }); }
            else { msg.className = 'qx-msg err'; msg.textContent = res.j.error || 'Could not add.'; }
          });
        } }),
        el('button', { type: 'button', cls: 'qx-btn', text: 'Close', onclick: closeModal }), msg]));
      redraw();
      body.innerHTML = ''; body.appendChild(panel); name.focus();
    }).catch(function (e) { body.innerHTML = '<div class="qx-empty">' + e.message + '</div>'; });
  }

  /* Pop-up */
  function openQuestion(id) {
    modal.hidden = false;
    document.body.style.overflow = 'hidden';
    body.innerHTML = '<div class="qx-loading">Loading…</div>';
    getJson(base + 'question/' + id).then(function (q) { renderQuestion(q); }).catch(function (e) { body.innerHTML = '<div class="qx-empty">' + e.message + '</div>'; });
  }
  function closeModal() { modal.hidden = true; document.body.style.overflow = ''; }

  function renderQuestion(q) {
    var editable = q.canEdit && canEditPage;
    var panel = el('div', { cls: 'qx-panel' });
    panel.appendChild(el('h2', { id: 'qxTitle', text: q.code }));
    panel.appendChild(el('div', { cls: 'qx-meta' }, [pill(q.status), el('span', { cls: 'pill', text: typeName(q.type) }),
      el('span', { cls: 'pill', text: 'DoD ' + (q.dod != null ? q.dod : '-') }), el('span', { cls: 'pill', text: (q.timeSeconds || 0) + ' s' }),
      el('span', { cls: 'pill', text: (q.pool || 'exam') + ' pool' }), q.sub ? el('span', { cls: 'pill', text: q.sub }) : null]));

    if (q.sealed) {
      panel.appendChild(el('p', { cls: 'qx-stem', text: q.stemEn }));
      panel.appendChild(el('p', { cls: 'muted2', text: 'This exam question is approved and live, so its wording is locked. Only the super admin can open or change it.' }));
      body.innerHTML = ''; body.appendChild(panel); return;
    }

    if (q.sealedButShown) {
      panel.appendChild(el('p', { cls: 'qx-note', text: 'Approved exam question. Other staff see it locked; as super admin you can see and change everything. Changes are recorded in the audit log.' }));
    }
    if (editable) panel.appendChild(placementEditor(q));
    panel.appendChild(el('div', { cls: 'qx-section', text: 'Question' }));
    var stemEl = editable ? el('textarea', { rows: '4', id: 'qxStem' }) : el('p', { cls: 'qx-stem' });
    if (editable) stemEl.value = q.stemEn || ''; else stemEl.textContent = q.stemEn || '';
    panel.appendChild(stemEl);
    if (q.stemMr || editable) {
      panel.appendChild(el('div', { cls: 'qx-section', text: 'Marathi' }));
      var mr = editable ? el('textarea', { rows: '3', id: 'qxStemMr' }) : el('p', { cls: 'qx-stem-mr' });
      if (editable) mr.value = q.stemMr || ''; else mr.textContent = q.stemMr || '';
      panel.appendChild(mr);
    }
    if (q.mediaUrl) {
      var media = q.mediaKind === 'video' ? el('video', { src: q.mediaUrl, controls: '' })
        : (q.mediaKind === 'audio' ? el('audio', { src: q.mediaUrl, controls: '' }) : el('img', { src: q.mediaUrl, alt: 'Question picture' }));
      panel.appendChild(el('div', { cls: 'qx-media' }, [media]));
    }
    if (q.options && q.options.length) {
      panel.appendChild(el('div', { cls: 'qx-section', text: editable ? 'Options (tick the correct answer)' : 'Options' }));
      var ul = el('ul', { cls: 'qx-opts' });
      q.options.forEach(function (o) {
        var li = el('li', { cls: o.correct ? 'correct' : '' });
        if (editable) {
          var box = el('input', { type: q.type === 'multi' || q.type === 'sjt' ? 'checkbox' : 'radio', name: 'qxCorrect', 'data-id': String(o.id) });
          box.checked = !!o.correct;
          var txt = el('input', { type: 'text', 'data-opt': String(o.id) }); txt.value = o.textEn || '';
          li.appendChild(box); li.appendChild(el('div', { style: 'flex:1' }, [txt, o.misconception ? el('small', { text: 'Why someone picks it: ' + o.misconception }) : null]));
        } else {
          li.appendChild(el('span', { text: o.correct ? '✓' : '•', style: 'color:' + (o.correct ? '#86efac' : '#64748b') }));
          li.appendChild(el('div', null, [el('span', { text: o.textEn + (o.match ? '  →  ' + o.match : '') }),
            o.textMr ? el('small', { text: o.textMr }) : null, o.misconception ? el('small', { text: 'Why someone picks it: ' + o.misconception }) : null]));
        }
        ul.appendChild(li);
      });
      panel.appendChild(ul);
    }
    panel.appendChild(el('div', { cls: 'qx-section', text: 'Explanation' }));
    var rat = editable ? el('textarea', { rows: '3', id: 'qxRat' }) : el('p', { cls: 'qx-stem-mr' });
    if (editable) rat.value = q.rationaleEn || ''; else rat.textContent = q.rationaleEn || '—';
    panel.appendChild(rat);
    panel.appendChild(el('div', { cls: 'qx-section', text: 'Solution (why the answer is right and each wrong option is wrong)' }));
    var sol = editable ? el('textarea', { rows: '4', id: 'qxSol' }) : el('p', { cls: 'qx-stem-mr' });
    if (editable) sol.value = q.solutionText || ''; else sol.textContent = q.solutionText || '—';
    panel.appendChild(sol);
    if (q.sourceRef) panel.appendChild(el('p', { cls: 'muted2', text: 'Source: ' + q.sourceRef }));

    if (editable) {
      var msg = el('span', { cls: 'qx-msg' });
      panel.appendChild(el('div', { cls: 'qx-actions' }, [
        el('button', { type: 'button', cls: 'qx-btn primary', text: 'Save changes', onclick: function () { save(q, panel, msg); } }),
        q.canRetire ? el('button', { type: 'button', cls: 'qx-btn danger', text: 'Retire question', onclick: function () { retire(q, msg); } }) : null,
        el('button', { type: 'button', cls: 'qx-btn', text: 'Close', onclick: closeModal }), msg]));
    } else if (!q.canEdit) {
      panel.appendChild(el('p', { cls: 'muted2', text: 'You can view this question. Editing is for the admin, Assessment Cell and reviewers.' }));
    }
    body.innerHTML = ''; body.appendChild(panel);
  }

  function save(q, panel, msg) {
    var opts = [];
    panel.querySelectorAll('input[data-opt]').forEach(function (t) {
      var id = t.getAttribute('data-opt');
      var box = panel.querySelector('input[data-id="' + id + '"]');
      opts.push({ id: Number(id), textEn: t.value, correct: box ? box.checked : null });
    });
    var val = function (id) { var x = panel.querySelector('#' + id); return x ? x.value : null; };
    var payload = { stemEn: val('qxStem'), stemMr: val('qxStemMr'), rationaleEn: val('qxRat'), solutionText: val('qxSol'), options: opts,
      dod: val('qxDod') ? Number(val('qxDod')) : null, timeSeconds: val('qxTime') ? Number(val('qxTime')) : null,
      sub: val('qxSub') == null ? null : val('qxSub'), topicId: val('qxTopic') ? Number(val('qxTopic')) : null,
      subTopicId: val('qxSubTopic') ? Number(val('qxSubTopic')) : null, pool: val('qxPool') };
    var headers = { 'Content-Type': 'application/json', 'Accept': 'application/json' };
    var tokenMeta = document.querySelector('meta[name="_csrf"]'), headerMeta = document.querySelector('meta[name="_csrf_header"]');
    if (tokenMeta && tokenMeta.content) headers[headerMeta ? headerMeta.content : 'X-CSRF-TOKEN'] = tokenMeta.content;
    msg.className = 'qx-msg'; msg.textContent = 'Saving…';
    fetch(base + 'question/' + q.id, { method: 'POST', credentials: 'same-origin', headers: headers, body: JSON.stringify(payload) })
      .then(function (r) { return r.json().then(function (j) { return { ok: r.ok, j: j }; }); })
      .then(function (res) {
        if (res.ok) { msg.className = 'qx-msg ok'; msg.textContent = 'Saved.'; }
        else { msg.className = 'qx-msg err'; msg.textContent = res.j.error || 'Could not save.'; }
      }).catch(function () { msg.className = 'qx-msg err'; msg.textContent = 'Could not save.'; });
  }

  /* DoD, time, pool and where the question sits (sub-competency / topic / sub-topic) */
  function placementEditor(q) {
    var box = el('div', { cls: 'qx-grid qx-place' });
    function field(label, input) { return el('label', { cls: 'qx-field' }, [el('span', { text: label }), input]); }
    var dod = el('select', { id: 'qxDod' }); [1, 2, 3, 4, 5].forEach(function (k) { var o = el('option', { value: String(k), text: 'DoD ' + k }); if (q.dod === k) o.selected = true; dod.appendChild(o); });
    var time = el('input', { type: 'number', id: 'qxTime', min: '10', max: '1800', step: '5' }); time.value = q.timeSeconds || 60;
    var pool = el('select', { id: 'qxPool' }, [el('option', { value: 'exam', text: 'Exam' }), el('option', { value: 'practice', text: 'Practice' })]);
    pool.value = q.pool === 'practice' ? 'practice' : 'exam';
    if (q.sealedButShown) pool.disabled = true;
    box.appendChild(field('Difficulty (DoD)', dod)); box.appendChild(field('Time (seconds)', time)); box.appendChild(field('Used for', pool));
    var subWrap = el('span'), topicWrap = el('span'), stWrap = el('span');
    box.appendChild(subWrap); box.appendChild(topicWrap); box.appendChild(stWrap);
    loadTree().then(function (tree) {
      var comp = findNode(tree, q.competency) || { children: [] };
      var sub = selectEl('qxSub', comp.children, q.sub || '', 'Not tagged');
      subWrap.appendChild(field('Sub-competency', sub));
      function drawTopics(keep) {
        topicWrap.innerHTML = ''; stWrap.innerHTML = '';
        var sc = findNode(comp.children, sub.value);
        var topics = sc ? sc.children : [];
        var t = selectEl('qxTopic', topics, keep ? q.topicId || '' : '', topics.length ? 'No topic' : 'No topics yet');
        topicWrap.appendChild(field('Topic', t));
        function drawSt(keep2) {
          stWrap.innerHTML = '';
          var tn = null; topics.forEach(function (x) { if (String(x.id) === t.value) tn = x; });
          var st = selectEl('qxSubTopic', tn ? tn.children : [], keep2 ? q.subTopicId || '' : '', tn && tn.children.length ? 'No sub-topic' : 'No sub-topics yet');
          stWrap.appendChild(field('Sub-topic', st));
        }
        t.addEventListener('change', function () { drawSt(false); });
        drawSt(keep);
      }
      sub.addEventListener('change', function () { drawTopics(false); });
      drawTopics(true);
    });
    return box;
  }

  function retire(q, msg) {
    var reason = window.prompt('Retire ' + q.code + '? It stays on record but is never used in a paper again. Reason (optional):', '');
    if (reason === null) return;
    msg.className = 'qx-msg'; msg.textContent = 'Retiring…';
    postJson(base + 'question/' + q.id + '/retire', { reason: reason }).then(function (res) {
      if (res.ok) { msg.className = 'qx-msg ok'; msg.textContent = 'Retired.'; }
      else { msg.className = 'qx-msg err'; msg.textContent = res.j.error || 'Could not retire.'; }
    });
  }

  function fail(e) { stage.innerHTML = '<div class="qx-empty">Could not load: ' + e.message + '</div>'; }

  document.addEventListener('DOMContentLoaded', function () {
    root = document.getElementById('explorer'); if (!root) return;
    stage = document.getElementById('qxStage'); crumbs = document.getElementById('qxCrumbs');
    modal = document.getElementById('qxModal'); body = document.getElementById('qxBody');
    canEditPage = root.getAttribute('data-can-edit') === 'true';
    document.getElementById('qxSearch').addEventListener('input', onSearch);
    document.querySelectorAll('.qx-scope button').forEach(function (b) { b.addEventListener('click', function () { setScope(b); }); });
    var addBtn = document.getElementById('qxAdd'); if (addBtn) addBtn.addEventListener('click', openAdd);
    modal.addEventListener('click', function (ev) { if (ev.target.hasAttribute('data-close')) closeModal(); });
    document.addEventListener('keydown', function (ev) { if (ev.key === 'Escape' && !modal.hidden) closeModal(); });
    showCompetencies();
  });
})();
