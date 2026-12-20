'use strict';
/* Employee pages: closable notices, the test helper bot, topic filters, answer filters, topic picker, study window. */
(function () {
  function $(sel, root) { return (root || document).querySelector(sel); }
  function $all(sel, root) { return Array.prototype.slice.call((root || document).querySelectorAll(sel)); }

  function setupNotices() {
    $all('.float-notice').forEach(function (n) {
      requestAnimationFrame(function () { setTimeout(function () { n.classList.add('show'); }, 250); });
    });
    $all('[data-close-notice]').forEach(function (btn) {
      btn.addEventListener('click', function () {
        var n = document.getElementById(btn.getAttribute('data-close-notice'));
        if (!n) return;
        n.classList.remove('show');
        setTimeout(function () { n.hidden = true; }, 300);
      });
    });
  }

  /* Bot: open the Scheduled assessments tab and scroll to the list (already sorted by time left). */
  function setupBot() {
    var bot = document.getElementById('testBot');
    if (!bot) return;
    bot.addEventListener('click', function () {
      var tabBtn = document.getElementById('btn-tab-official');
      if (tabBtn) tabBtn.click();
      var list = document.getElementById('scheduledTests');
      if (!list) return;
      list.scrollIntoView({ behavior: 'smooth', block: 'start' });
      list.classList.remove('flash');
      void list.offsetWidth;
      list.classList.add('flash');
    });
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

  document.addEventListener('DOMContentLoaded', function () {
    setupNotices();
    setupBot();
    setupTopicFilters();
    setupAnswerFilters();
    setupPicker();
    setupResourceWindows();
  });
})();
