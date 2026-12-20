'use strict';
/*
 * Floating preview of a test's fixed paper.
 * Two modes: "As candidates see it" (no answers) and "With answers" (correct option in green, why each wrong
 * option is wrong, and the solution). While the test is a draft: edit a question, remove it (the slot stays empty),
 * or put a question into an empty slot. The number of questions never changes.
 */
(function () {
  var root, data, idx = 0, mode = 'test', testId;
  var TYPE_NAMES = { single: 'Single answer', multi: 'Multiple answers', truefalse: 'True / false', sjt: 'Situation judgement' };

  function el(tag, attrs, kids) {
    var e = document.createElement(tag);
    if (attrs) Object.keys(attrs).forEach(function (k) {
      if (k === 'text') e.textContent = attrs[k]; else if (k === 'cls') e.className = attrs[k];
      else if (k.indexOf('on') === 0) e.addEventListener(k.substring(2), attrs[k]); else e.setAttribute(k, attrs[k]);
    });
    (kids || []).forEach(function (c) { if (c != null) e.appendChild(typeof c === 'string' ? document.createTextNode(c) : c); });
    return e;
  }
  function headers() {
    var h = { 'Content-Type': 'application/json', Accept: 'application/json' };
    var t = document.querySelector('meta[name="_csrf"]'), hn = document.querySelector('meta[name="_csrf_header"]');
    if (t && t.content) h[hn ? hn.content : 'X-CSRF-TOKEN'] = t.content;
    return h;
  }
  function post(url, body) {
    return fetch(url, { method: 'POST', credentials: 'same-origin', headers: headers(), body: JSON.stringify(body || {}) })
      .then(function (r) { return r.json().catch(function () { return {}; }).then(function (j) { return { ok: r.ok, j: j }; }); });
  }
  function base() { return '/admin/tests/' + testId + '/api/'; }

  function open() {
    root.hidden = false; document.body.style.overflow = 'hidden';
    load();
  }
  function close() { root.hidden = true; document.body.style.overflow = ''; }
  function load(keep) {
    root.querySelector('.pv-main').innerHTML = '<div class="ts-loading">Loading…</div>';
    fetch(base() + 'paper', { credentials: 'same-origin', headers: { Accept: 'application/json' } })
      .then(function (r) { if (!r.ok) throw new Error('HTTP ' + r.status); return r.json(); })
      .then(function (d) { data = d; if (!keep) idx = 0; render(); })
      .catch(function (e) { root.querySelector('.pv-main').textContent = 'Could not load the paper: ' + e.message; });
  }

  function render() {
    root.querySelector('.pv-title').textContent = data.title;
    root.querySelector('.pv-sub').textContent = data.code + ' · ' + data.kind + ' · ' + data.slots.length + ' questions · ' + data.durationMinutes + ' min'
      + (data.editable ? ' · draft (editable)' : ' · ' + data.status.toLowerCase() + ' (locked)');
    var grid = root.querySelector('.pv-nav-grid'); grid.innerHTML = '';
    data.slots.forEach(function (s, i) {
      grid.appendChild(el('button', { type: 'button', cls: (i === idx ? 'on ' : '') + (s.question ? '' : 'empty'), text: String(s.slot),
        title: s.question ? s.question.code : 'Empty slot', onclick: function () { idx = i; render(); } }));
    });
    var pr = root.querySelector('.pv-problems'); pr.innerHTML = '';
    (data.problems || []).forEach(function (p) { pr.appendChild(el('p', { text: p })); });
    var main = root.querySelector('.pv-main'); main.innerHTML = '';
    main.classList.toggle('pv-answers', mode === 'answers');
    var s = data.slots[idx];
    if (!s) return;
    if (!s.question) { main.appendChild(emptySlot(s)); return; }
    main.appendChild(questionCard(s));
  }

  function questionCard(s) {
    var q = s.question;
    var card = el('div', { cls: 'pv-q' });
    card.appendChild(el('div', { cls: 'pv-q-head' }, [
      el('b', { text: 'Question ' + s.slot + ' of ' + data.slots.length }),
      el('span', { cls: 'pv-tags' }, [el('span', { text: q.code }), el('span', { text: TYPE_NAMES[q.type] || q.type }),
        el('span', { text: 'DoD ' + (q.dod || '-') }), el('span', { text: q.seconds + ' s' })])
    ]));
    card.appendChild(el('div', { cls: 'pv-stem', text: q.stem }));
    var ul = el('ul', { cls: 'pv-opts' });
    q.options.forEach(function (o, i) {
      ul.appendChild(el('li', { cls: o.correct ? 'correct' : '' }, [el('span', { cls: 'k', text: String.fromCharCode(65 + i) }),
        el('div', null, [el('div', { text: o.text }), !o.correct && o.why ? el('div', { cls: 'why', text: 'Why it is wrong: ' + o.why }) : null])]));
    });
    card.appendChild(ul);
    if (mode === 'test' && q.options.length > 4) {
      card.appendChild(el('p', { cls: 'ts-hint', style: 'margin-top:10px', text: 'Each candidate sees the correct answer and 3 of the ' + (q.options.length - 1) + ' wrong ones, in a shuffled order.' }));
    }
    card.appendChild(el('div', { cls: 'pv-sol' }, [el('b', { text: 'Solution: ' }), q.solution || 'No solution written.']));
    if (data.editable) {
      var msg = el('span', { cls: 'pv-msg' });
      card.appendChild(el('div', { cls: 'pv-tools' }, [
        el('button', { type: 'button', cls: 'btn btn-outline btn-sm', text: 'Edit question', onclick: function () { editForm(card, s); } }),
        el('button', { type: 'button', cls: 'btn btn-outline btn-sm', text: 'Remove from test (slot stays empty)', onclick: function () {
          if (!window.confirm('Take question ' + s.slot + ' out of this test? The slot stays empty until you add another question.')) return;
          post(base() + 'slot/' + s.slot + '/clear').then(function (r) { if (r.ok) load(true); else { msg.className = 'pv-msg err'; msg.textContent = r.j.error || 'Could not remove.'; } });
        } }),
        msg]));
    }
    return card;
  }

  function editForm(card, s) {
    var q = s.question, form = el('div', { cls: 'pv-q pv-edit' });
    form.appendChild(el('b', { text: 'Edit question ' + s.slot + ' (' + q.code + ')' }));
    var stem = el('textarea', { rows: '4' }); stem.value = q.stem;
    form.appendChild(el('label', { text: 'Question' })); form.appendChild(stem);
    form.appendChild(el('label', { text: 'Answers (tick the correct one)' }));
    var multi = q.type === 'multi' || q.type === 'sjt';
    q.options.forEach(function (o) {
      var box = el('input', { type: multi ? 'checkbox' : 'radio', name: 'pvCorrect', 'data-id': String(o.id) }); box.checked = !!o.correct;
      var txt = el('input', { type: 'text', 'data-opt': String(o.id) }); txt.value = o.text;
      form.appendChild(el('div', { cls: 'row' }, [box, txt]));
    });
    var sol = el('textarea', { rows: '4' }); sol.value = q.solution || '';
    form.appendChild(el('label', { text: 'Solution (why the answer is right and each wrong one is wrong)' })); form.appendChild(sol);
    var msg = el('span', { cls: 'pv-msg' });
    form.appendChild(el('div', { cls: 'pv-tools' }, [
      el('button', { type: 'button', cls: 'btn btn-primary btn-sm', text: 'Save', onclick: function () {
        var opts = [];
        form.querySelectorAll('input[data-opt]').forEach(function (t) {
          var id = t.getAttribute('data-opt'); opts.push({ id: Number(id), text: t.value, correct: form.querySelector('input[data-id="' + id + '"]').checked });
        });
        msg.className = 'pv-msg'; msg.textContent = 'Saving…';
        post(base() + 'question/' + q.id, { stem: stem.value, solution: sol.value, options: opts }).then(function (r) {
          if (r.ok) load(true); else { msg.className = 'pv-msg err'; msg.textContent = r.j.error || 'Could not save.'; }
        });
      } }),
      el('button', { type: 'button', cls: 'btn btn-outline btn-sm', text: 'Cancel', onclick: render }), msg]));
    card.replaceWith(form);
  }

  function emptySlot(s) {
    var box = el('div', { cls: 'pv-empty' });
    box.appendChild(el('h4', { text: 'Slot ' + s.slot + ' is empty' }));
    box.appendChild(el('p', { text: data.editable ? 'Pick a question for this place. Only approved exam questions from this test\u2019s areas and filters are listed.'
      : 'This test is not a draft, so the paper cannot be changed.' }));
    if (!data.editable) return box;
    var find = el('input', { type: 'search', placeholder: 'Search by code or sub-competency…', style: 'max-width:360px; margin:0 auto;' });
    var list = el('div', { cls: 'pv-cands' }, [el('div', { cls: 'ts-loading', text: 'Loading…' })]);
    var msg = el('p', { cls: 'pv-msg' });
    function fetchList() {
      fetch(base() + 'candidates?q=' + encodeURIComponent(find.value), { credentials: 'same-origin', headers: { Accept: 'application/json' } })
        .then(function (r) { return r.json(); }).then(function (rows) {
          list.innerHTML = '';
          if (!rows.length) { list.appendChild(el('div', { cls: 'ts-loading', text: 'No more matching questions.' })); return; }
          rows.forEach(function (c) {
            list.appendChild(el('button', { type: 'button', onclick: function () {
              post(base() + 'slot/' + s.slot + '/fill', { questionId: c.id }).then(function (r) { if (r.ok) load(true); else { msg.className = 'pv-msg err'; msg.textContent = r.j.error || 'Could not add.'; } });
            } }, [el('b', { text: c.code }), el('span', { text: (c.sub || '') + ' · ' + (TYPE_NAMES[c.type] || c.type) + ' · DoD ' + (c.dod || '-') + ' · ' + c.secs + ' s' })]));
          });
        });
    }
    var t; find.addEventListener('input', function () { clearTimeout(t); t = setTimeout(fetchList, 250); });
    box.appendChild(find); box.appendChild(list); box.appendChild(msg);
    fetchList();
    return box;
  }

  function build() {
    root = el('div', { cls: 'pv', id: 'pvRoot', hidden: '' });
    root.innerHTML = '<div class="pv-back" data-close></div>'
      + '<div class="pv-win" role="dialog" aria-modal="true" aria-labelledby="pvTitle">'
      + '<div class="pv-bar"><h3 id="pvTitle"><span class="pv-title"></span><small class="pv-sub"></small></h3>'
      + '<div class="pv-mode" role="tablist"><button type="button" class="on" data-mode="test">As candidates see it</button><button type="button" data-mode="answers">With answers</button></div>'
      + '<button type="button" class="pv-x" data-close aria-label="Close">&times;</button></div>'
      + '<div class="pv-body"><nav class="pv-nav" aria-label="Questions"><div class="pv-nav-grid"></div><div class="pv-problems"></div></nav><div class="pv-main"></div></div></div>';
    document.body.appendChild(root);
    root.addEventListener('click', function (e) { if (e.target.hasAttribute('data-close')) close(); });
    root.querySelectorAll('.pv-mode button').forEach(function (b) {
      b.addEventListener('click', function () {
        mode = b.getAttribute('data-mode');
        root.querySelectorAll('.pv-mode button').forEach(function (x) { x.classList.toggle('on', x === b); });
        render();
      });
    });
    document.addEventListener('keydown', function (e) {
      if (root.hidden) return;
      if (e.key === 'Escape') close();
      if (e.target.tagName === 'INPUT' || e.target.tagName === 'TEXTAREA') return;
      if (e.key === 'ArrowRight' && data && idx < data.slots.length - 1) { idx++; render(); }
      if (e.key === 'ArrowLeft' && idx > 0) { idx--; render(); }
    });
  }

  document.addEventListener('DOMContentLoaded', function () {
    var btn = document.getElementById('pvOpen'); if (!btn) return;
    testId = btn.getAttribute('data-test');
    build();
    btn.addEventListener('click', open);
    if (btn.getAttribute('data-auto') === 'true') open();
  });
})();
