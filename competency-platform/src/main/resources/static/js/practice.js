'use strict';
(function () {
  function updateAnsweredCount() {
    var count = 0;
    document.querySelectorAll('.p-q-card').forEach(function (card) {
      var checked = card.querySelectorAll('input[type="radio"]:checked, input[type="checkbox"]:checked');
      var txt = card.querySelector('input[type="number"], input[type="text"], textarea, .seq-hidden-input, .match-hidden-input');
      if (checked.length > 0 || (txt && txt.value.trim().length > 0)) {
        count++;
      }
    });
    var el = document.getElementById('answeredCounter');
    if (el) el.textContent = String(count);
  }

  function movePracticeSeq(btn, dir) {
    var row = btn.closest('.seq-row');
    var wrap = btn.closest('.practice-seq-wrap');
    if (!row || !wrap) return;
    if (dir < 0 && row.previousElementSibling && row.previousElementSibling.classList.contains('seq-row')) {
      wrap.insertBefore(row, row.previousElementSibling);
    } else if (dir > 0 && row.nextElementSibling && row.nextElementSibling.classList.contains('seq-row')) {
      wrap.insertBefore(row.nextElementSibling, row);
    }
    var rows = wrap.querySelectorAll('.seq-row');
    rows.forEach(function (r, i) {
      var n = r.querySelector('.seq-num');
      if (n) n.textContent = String(i + 1);
    });
    var hidden = wrap.querySelector('.seq-hidden-input');
    if (hidden) {
      hidden.value = Array.from(rows).map(function (r) { return r.getAttribute('data-opt-id'); }).join(',');
    }
    updateAnsweredCount();
  }

  function syncPracticeMatch(sel) {
    var wrap = sel.closest('.practice-match-wrap');
    if (!wrap) return;
    var pairs = Array.from(wrap.querySelectorAll('.match-row'))
      .map(function (r) {
        var s = r.querySelector('.match-select');
        return r.getAttribute('data-opt-id') + '=' + (s ? s.value : '');
      })
      .filter(function (p) { return !p.endsWith('='); });
    var hidden = wrap.querySelector('.match-hidden-input');
    if (hidden) hidden.value = pairs.join('||');
    updateAnsweredCount();
  }

  document.addEventListener('DOMContentLoaded', function () {
    document.querySelectorAll('.p-q-card input[type="radio"], .p-q-card input[type="checkbox"]').forEach(function (inp) {
      inp.addEventListener('change', updateAnsweredCount);
    });
    document.querySelectorAll('.p-q-card input[type="number"], .p-q-card input[type="text"], .p-q-card textarea').forEach(function (inp) {
      inp.addEventListener('input', updateAnsweredCount);
    });
    document.querySelectorAll('[data-practice-seq-dir]').forEach(function (btn) {
      btn.addEventListener('click', function () {
        movePracticeSeq(btn, parseInt(btn.getAttribute('data-practice-seq-dir'), 10));
      });
    });
    document.querySelectorAll('.practice-match-wrap .match-select').forEach(function (sel) {
      sel.addEventListener('change', function () { syncPracticeMatch(sel); });
    });
    updateAnsweredCount();
  });
})();
