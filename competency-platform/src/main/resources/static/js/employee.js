'use strict';
/* Employee pages: closable notices, the test helper bot, topic filters, answer filters, topic picker, study window. */
(function () {
  function $(sel, root) { return (root || document).querySelector(sel); }
  function $all(sel, root) { return Array.prototype.slice.call((root || document).querySelectorAll(sel)); }

  function closeNotice(n) {
    n.classList.remove('show');
    setTimeout(function () { n.hidden = true; }, 300);
  }

  /* Top notices: close with the cross, or swipe them left or right (finger or mouse). */
  function setupNotices() {
    $all('.float-notice').forEach(function (n) {
      requestAnimationFrame(function () { setTimeout(function () { n.classList.add('show'); }, 250); });
      var startX = null, startY = 0, dx = 0, pid = null;
      n.style.touchAction = 'pan-y';
      n.addEventListener('pointerdown', function (e) {
        if (e.target.closest('button, a')) return;
        startX = e.clientX; startY = e.clientY; dx = 0; pid = e.pointerId;
        try { n.setPointerCapture(pid); } catch (err) { /* old browser */ }
        n.classList.add('swiping');
      });
      n.addEventListener('pointermove', function (e) {
        if (startX === null || e.pointerId !== pid) return;
        dx = e.clientX - startX;
        if (Math.abs(e.clientY - startY) > Math.abs(dx) + 20) return;
        n.style.transform = 'translate(calc(-50% + ' + dx + 'px), 0)';
        n.style.opacity = String(Math.max(0.2, 1 - Math.abs(dx) / 220));
      });
      function end() {
        if (startX === null) return;
        startX = null;
        n.classList.remove('swiping');
        if (Math.abs(dx) > 70) {
          n.style.transition = 'transform .25s ease, opacity .25s ease';
          n.style.transform = 'translate(calc(-50% + ' + (dx > 0 ? 120 : -120) + 'vw), 0)';
          n.style.opacity = '0';
          setTimeout(function () { n.hidden = true; }, 260);
        } else {
          n.style.transform = '';
          n.style.opacity = '';
        }
      }
      n.addEventListener('pointerup', end);
      n.addEventListener('pointercancel', end);
    });
    $all('[data-close-notice]').forEach(function (btn) {
      btn.addEventListener('click', function () {
        var n = document.getElementById(btn.getAttribute('data-close-notice'));
        if (n) closeNotice(n);
      });
    });
  }

  /* Scroll to a section and pulse an orange ring round it. */
  function flashTarget(el) {
    el.scrollIntoView({ behavior: 'smooth', block: 'start' });
    el.classList.remove('flash-target');
    void el.offsetWidth;
    el.classList.add('flash-target');
  }

  /* Opening a page at #section (from the bot or a link): scroll there and pulse it. */
  function setupHashFlash() {
    if (!window.location.hash || window.location.hash.length < 2) return;
    var el = document.getElementById(decodeURIComponent(window.location.hash.substring(1)));
    if (el) setTimeout(function () { flashTarget(el); }, 250);
  }

  /* Helper bot: tap = act (tests: open the list; training: open the plan). Drag to move it; flick it past an
     edge and it flies away. It leaves by itself 10 seconds after the page opens and returns on reload. */
  function setupBot() {
    var bot = document.getElementById('testBot');
    if (!bot) return;
    var LIFE_MS = 10000;
    var gone = false, dragging = false, moved = false;
    var startX = 0, startY = 0, offX = 0, offY = 0, lastX = 0, lastY = 0, lastT = 0, vx = 0, vy = 0;

    // Leader bot: several lines of work, shown in turn (most urgent first); tap acts on the one showing.
    var bubbles = Array.prototype.slice.call(bot.querySelectorAll('.bot-bubble[data-href]'));
    var shown = 0, cycleTimer = null;
    function show(i) {
      if (!bubbles.length) return;
      bubbles[shown].hidden = true;
      shown = i % bubbles.length;
      var b = bubbles[shown];
      b.hidden = false;
      b.classList.remove('bot-swap'); void b.offsetWidth; b.classList.add('bot-swap');
      var angry = b.getAttribute('data-mood') !== 'happy';
      bot.classList.toggle('mood-angry', angry);
      bot.classList.toggle('mood-happy', !angry);
      var t = b.querySelector('b');
      if (t) bot.setAttribute('aria-label', t.textContent);
    }
    if (bubbles.length > 1) {
      cycleTimer = setInterval(function () { if (!dragging) show(shown + 1); }, 3300);
    }
    function goTo(href) {
      var hash = href.indexOf('#');
      var path = hash >= 0 ? href.substring(0, hash) : href;
      if (hash >= 0 && (path === '' || path === window.location.pathname)) {
        var target = document.getElementById(href.substring(hash + 1));
        if (target) { flashTarget(target); return; }
      }
      window.location.href = href;
    }

    function act() {
      if (bot.getAttribute('data-mode') === 'tasks') {
        if (bubbles.length) goTo(bubbles[shown].getAttribute('data-href') || '/');
        return;
      }
      if (bot.getAttribute('data-mode') === 'training') {
        var href = bot.getAttribute('data-href') || '/plans';
        window.location.href = href;
        return;
      }
      var tabBtn = document.getElementById('btn-tab-official');
      if (tabBtn) tabBtn.click();
      var list = document.getElementById('scheduledTests');
      if (!list) return;
      list.scrollIntoView({ behavior: 'smooth', block: 'start' });
      list.classList.remove('flash');
      void list.offsetWidth;
      list.classList.add('flash');
    }
    function leave(dx, dy) {
      if (gone) return;
      gone = true;
      clearTimeout(lifeTimer);
      if (cycleTimer) clearInterval(cycleTimer);
      if (dx || dy) {
        var len = Math.max(1, Math.sqrt(dx * dx + dy * dy));
        var dist = Math.max(window.innerWidth, window.innerHeight) * 1.2;
        bot.style.transition = 'transform .45s cubic-bezier(.3,.7,.4,1), opacity .45s';
        bot.style.transform = 'translate(' + (dx / len * dist) + 'px,' + (dy / len * dist) + 'px) rotate(' + (dx > 0 ? 540 : -540) + 'deg)';
        bot.style.opacity = '0';
      } else {
        bot.classList.add('bye');
      }
      setTimeout(function () { bot.hidden = true; }, 600);
    }
    var lifeTimer = setTimeout(function () { if (!dragging) leave(0, 0); else lifeTimer = setTimeout(function () { leave(0, 0); }, 1500); }, LIFE_MS);

    bot.addEventListener('pointerdown', function (e) {
      if (gone) return;
      dragging = true; moved = false;
      bot.style.animation = 'none';            // stop the slide-in so the position under the finger is exact
      var r = bot.getBoundingClientRect();
      startX = e.clientX; startY = e.clientY;
      offX = e.clientX - r.left; offY = e.clientY - r.top;
      lastX = e.clientX; lastY = e.clientY; lastT = performance.now(); vx = vy = 0;
      bot.setPointerCapture(e.pointerId);
      bot.classList.add('dragging');
    });
    bot.addEventListener('pointermove', function (e) {
      if (!dragging) return;
      if (!moved && Math.abs(e.clientX - startX) + Math.abs(e.clientY - startY) < 6) return;
      moved = true;
      var now = performance.now(), dt = Math.max(1, now - lastT);
      vx = (e.clientX - lastX) / dt; vy = (e.clientY - lastY) / dt;
      lastX = e.clientX; lastY = e.clientY; lastT = now;
      bot.style.left = (e.clientX - offX) + 'px';
      bot.style.top = (e.clientY - offY) + 'px';
      bot.style.right = 'auto'; bot.style.bottom = 'auto';
    });
    function endDrag(e) {
      if (!dragging) return;
      dragging = false;
      bot.classList.remove('dragging');
      if (!moved) { act(); return; }
      var r = bot.getBoundingClientRect();
      var cx = r.left + r.width / 2, cy = r.top + r.height / 2;
      var W = window.innerWidth, H = window.innerHeight;
      var outside = cx < 0 || cx > W || cy < 0 || cy > H;
      var fast = Math.sqrt(vx * vx + vy * vy) > 1.1;           // px per ms: a flick
      if (outside || fast) {
        leave(outside && !fast ? (cx - W / 2) : vx, outside && !fast ? (cy - H / 2) : vy);
        return;
      }
      // keep it fully on screen
      bot.style.left = Math.min(Math.max(4, r.left), W - r.width - 4) + 'px';
      bot.style.top = Math.min(Math.max(4, r.top), H - r.height - 4) + 'px';
    }
    bot.addEventListener('pointerup', endDrag);
    bot.addEventListener('pointercancel', function () { dragging = false; bot.classList.remove('dragging'); });
    bot.addEventListener('keydown', function (e) { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); act(); } });
  }

  /* My Results: All / To improve / Safety / Met. */
  function setupTopicFilters() {
    var bar = document.getElementById('topicFilters');
    if (!bar) return;
    bar.addEventListener('click', function (e) {
      var b = e.target.closest('[data-topic-filter]');
      if (!b) return;
      $all('[data-topic-filter]', bar).forEach(function (x) { x.classList.toggle('active', x === b); });
      var f = b.getAttribute('data-topic-filter');
      var shown = 0;
      $all('.topic-row').forEach(function (row) {
        var gap = parseInt(row.getAttribute('data-gap') || '0', 10);
        var safety = row.getAttribute('data-safety') === 'true';
        var assessed = row.getAttribute('data-assessed') === 'true';
        var ok = f === 'ALL' || (f === 'GAPS' && gap > 0) || (f === 'SAFETY' && safety && gap > 0) || (f === 'MEETS' && assessed && gap === 0);
        row.hidden = !ok;
        if (ok) shown++;
      });
      $all('.topic-group').forEach(function (g) {
        var any = $all('.topic-row', g).some(function (r) { return !r.hidden; });
        g.hidden = !any;
        if (any && f !== 'ALL') g.open = true;
      });
      var empty = document.getElementById('topicEmpty');
      if (empty) empty.hidden = shown > 0;
    });
  }

  /* My Results: tapping the Safety topics number shows only safety topics and scrolls to them. */
  function setupJumpTiles() {
    $all('[data-jump-filter]').forEach(function (tile) {
      tile.addEventListener('click', function () {
        var f = tile.getAttribute('data-jump-filter');
        var btn = document.querySelector('#topicFilters [data-topic-filter="' + f + '"]');
        if (!btn) return;
        btn.click();
        var target = document.querySelector('.topic-group:not([hidden])') || document.getElementById('topicFilters');
        var sec = document.querySelector('.topic-scores');
        (sec || target).scrollIntoView({ behavior: 'smooth', block: 'start' });
        if (target) {
          target.classList.remove('flash-target');
          void target.offsetWidth;
          target.classList.add('flash-target');
        }
      });
    });
  }

  /* IDP: search rows by topic name or by a percentage (test score or training score). */
  function setupIdpSearch() {
    var box = document.getElementById('idpSearch');
    var table = document.getElementById('idpTable');
    if (!box || !table) return;
    var rows = $all('.idp-tr[data-name]', table);
    var count = document.getElementById('idpSearchCount');
    var none = document.getElementById('idpNone');
    box.addEventListener('input', function () {
      var q = box.value.trim().toLowerCase();
      var num = q.replace(/%/g, '').trim();
      var isNum = /^\d{1,3}$/.test(num);
      var shown = 0;
      rows.forEach(function (r) {
        var ok = !q;
        if (!ok) {
          if (isNum) {
            ok = r.getAttribute('data-score') === num || r.getAttribute('data-train') === num
              || (r.getAttribute('data-score') || '').indexOf(num) === 0 || (r.getAttribute('data-train') || '').indexOf(num) === 0;
          }
          ok = ok || (r.getAttribute('data-name') || '').toLowerCase().indexOf(q) >= 0;
        }
        r.hidden = !ok;
        if (ok) shown++;
      });
      if (count) count.textContent = q ? shown + ' of ' + rows.length : '';
      if (none) none.hidden = shown > 0;
    });
  }

  /* Result page answers: All / Wrong / Correct. */
  function setupAnswerFilters() {
    var segs = $all('.answers [data-review-filter]');
    if (!segs.length) return;
    segs.forEach(function (b) {
      b.addEventListener('click', function () {
        segs.forEach(function (x) { x.classList.toggle('active', x === b); });
        var f = b.getAttribute('data-review-filter');
        var shown = 0;
        $all('.answers .ans-card').forEach(function (c) {
          var o = c.getAttribute('data-outcome');
          var ok = f === 'all' || o === f;
          c.hidden = !ok;
          if (ok) shown++;
        });
        var empty = document.getElementById('reviewEmptyFilterMsg');
        if (empty) empty.style.display = shown ? 'none' : 'block';
      });
    });
  }

  /* IDP topic picker: a short list under the button; tapping anywhere else closes it. */
  function setupPicker() {
    var btn = document.getElementById('pickerBtn');
    var list = document.getElementById('pickerList');
    if (!btn || !list) return;
    function close() { list.hidden = true; btn.setAttribute('aria-expanded', 'false'); }
    function choose(li) {
      var code = li.getAttribute('data-pick');
      document.getElementById('pickerText').textContent = li.getAttribute('data-name');
      $all('.idp-topic').forEach(function (p) { p.hidden = p.getAttribute('data-comp-code') !== code; });
      close();
    }
    btn.addEventListener('click', function (e) {
      e.stopPropagation();
      var open = list.hidden;
      list.hidden = !open;
      btn.setAttribute('aria-expanded', open ? 'true' : 'false');
    });
    $all('li[data-pick]', list).forEach(function (li) {
      li.addEventListener('click', function () { choose(li); });
      li.addEventListener('keydown', function (e) { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); choose(li); } });
    });
    document.addEventListener('click', function (e) { if (!e.target.closest('#topicPicker')) close(); });
    document.addEventListener('keydown', function (e) { if (e.key === 'Escape') close(); });
  }

  /* Study material window: opens over the page; the cross, Esc or a tap outside the box closes it. */
  function setupResourceWindows() {
    $all('[data-open-res]').forEach(function (btn) {
      btn.addEventListener('click', function () {
        var m = document.getElementById(btn.getAttribute('data-open-res'));
        if (m) { m.hidden = false; document.body.classList.add('modal-open'); }
      });
    });
    function closeAll() {
      $all('.res-modal').forEach(function (m) { m.hidden = true; });
      document.body.classList.remove('modal-open');
    }
    $all('.res-modal').forEach(function (m) {
      m.addEventListener('click', function (e) { if (e.target === m || e.target.closest('[data-close-res]')) closeAll(); });
    });
    document.addEventListener('keydown', function (e) { if (e.key === 'Escape') closeAll(); });
  }

  /* My Results: tests 5 at a time in the same space, newest first. */
  function setupTestPager() {
    var box = document.getElementById('testPages'), pager = document.getElementById('testPager');
    if (!box || !pager) return;
    var rows = $all('.test-result-row', box);
    var size = parseInt(box.getAttribute('data-page-size') || '5', 10), page = 0;
    var pages = Math.ceil(rows.length / size);
    var label = document.getElementById('testPagerLabel');
    var prev = pager.querySelector('[data-page-step="-1"]'), next = pager.querySelector('[data-page-step="1"]');
    function draw() {
      rows.forEach(function (r, i) { r.hidden = Math.floor(i / size) !== page; if (r.hidden) r.open = false; });
      var from = page * size + 1, to = Math.min(rows.length, from + size - 1);
      if (label) label.textContent = from + '-' + to + ' of ' + rows.length;
      prev.disabled = page === 0;
      next.disabled = page >= pages - 1;
    }
    pager.addEventListener('click', function (e) {
      var b = e.target.closest('[data-page-step]');
      if (!b || b.disabled) return;
      page = Math.max(0, Math.min(pages - 1, page + parseInt(b.getAttribute('data-page-step'), 10)));
      draw();
    });
    draw();
  }

  /* Small dropdowns (details.choose-drop) close when you tap anywhere else. */
  function setupDropdowns() {
    document.addEventListener('click', function (e) {
      $all('details.choose-drop[open]').forEach(function (d) { if (!d.contains(e.target)) d.open = false; });
    });
    document.addEventListener('keydown', function (e) {
      if (e.key === 'Escape') $all('details.choose-drop[open]').forEach(function (d) { d.open = false; });
    });
  }

  document.addEventListener('DOMContentLoaded', function () {
    setupDropdowns();
    setupTestPager();
    setupNotices();
    setupBot();
    setupHashFlash();
    setupTopicFilters();
    setupJumpTiles();
    setupIdpSearch();
    setupAnswerFilters();
    setupPicker();
    setupResourceWindows();
  });
})();
