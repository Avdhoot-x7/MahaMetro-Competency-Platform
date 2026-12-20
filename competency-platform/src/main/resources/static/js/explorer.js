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
        var tr = rowIn(el('tr', { cls: 'clickable' }, [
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
        var tr = rowIn(el('tr', { cls: 'clickable' }, [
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
      el('th', { cls: 'hide-sm', text: 'Type' }), el('th', { cls: 'num hide-sm', text: 'DoD' }), el('th', { text: 'Status' })])]), tb]);
  }
  function questionRow(q) {
    var tr = el('tr', { cls: 'clickable' }, [
      el('td', null, [el('span', { cls: 'mono', text: q.code })]),
      el('td', null, [el('span', { text: q.text })]),
      el('td', { cls: 'hide-sm muted2', text: typeName(q.type) }),
      el('td', { cls: 'num hide-sm', text: q.dod != null ? String(q.dod) : '-' }),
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
      var shown = (page + 1) * res.pageSize;
      if (shown < res.total) {
        cell.appendChild(el('button', { type: 'button', cls: 'more', text: 'Show more (' + (res.total - shown) + ' left)',
          onclick: function (ev) { ev.stopPropagation(); loadQuestions(c, s, type, cell, page + 1); } }));
      }
    }).catch(function (e) { cell.innerHTML = '<div class="qx-empty">Could not load: ' + e.message + '</div>'; });
  }

  /* Search */
  var searchTimer;
  function onSearch(ev) {
    var q = ev.target.value.trim();
    clearTimeout(searchTimer);
    searchTimer = setTimeout(function () {
      if (q.length < 2) { showCompetencies(); return; }
      setCrumbs([{ label: 'All competencies', go: function () { ev.target.value = ''; showCompetencies(); } }, { label: 'Search: ' + q }]);
      stage.innerHTML = '<div class="qx-loading">Searching…</div>';
      getJson(base + 'search?q=' + encodeURIComponent(q)).then(function (items) {
        stage.innerHTML = '';
        if (!items.length) { stage.innerHTML = '<div class="qx-empty">Nothing matches “' + q.replace(/</g, '&lt;') + '”.</div>'; return; }
        stage.appendChild(el('div', { cls: 'table-responsive' }, [questionTable(items)]));
      }).catch(fail);
    }, 300);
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
      panel.appendChild(el('p', { cls: 'muted2', text: 'Approved exam items are sealed: their wording is used only to build papers and cannot be shown or edited here.' }));
      body.innerHTML = ''; body.appendChild(panel); return;
    }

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
    if (q.sourceRef) panel.appendChild(el('p', { cls: 'muted2', text: 'Source: ' + q.sourceRef }));

    if (editable) {
      var msg = el('span', { cls: 'qx-msg' });
      panel.appendChild(el('div', { cls: 'qx-actions' }, [
        el('button', { type: 'button', cls: 'qx-btn primary', text: 'Save changes', onclick: function () { save(q, panel, msg); } }),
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
    var payload = { stemEn: panel.querySelector('#qxStem').value, stemMr: (panel.querySelector('#qxStemMr') || {}).value,
      rationaleEn: (panel.querySelector('#qxRat') || {}).value, options: opts };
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

  function fail(e) { stage.innerHTML = '<div class="qx-empty">Could not load: ' + e.message + '</div>'; }

  document.addEventListener('DOMContentLoaded', function () {
    root = document.getElementById('explorer'); if (!root) return;
    stage = document.getElementById('qxStage'); crumbs = document.getElementById('qxCrumbs');
    modal = document.getElementById('qxModal'); body = document.getElementById('qxBody');
    canEditPage = root.getAttribute('data-can-edit') === 'true';
    document.getElementById('qxSearch').addEventListener('input', onSearch);
    modal.addEventListener('click', function (ev) { if (ev.target.hasAttribute('data-close')) closeModal(); });
    document.addEventListener('keydown', function (ev) { if (ev.key === 'Escape' && !modal.hidden) closeModal(); });
    showCompetencies();
  });
})();
