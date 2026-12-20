'use strict';
(function () {
  var sortDir = {};

  function switchTab(panelId, btn) {
    document.querySelectorAll('.tab-panel').forEach(function (p) { p.classList.remove('active'); });
    document.querySelectorAll('.tab-btn').forEach(function (b) { b.classList.remove('active'); });
    var target = document.getElementById(panelId);
    if (target) target.classList.add('active');
    if (btn) btn.classList.add('active');
  }

  function filterHeatmap(type, btn) {
    document.querySelectorAll('#heatmap-filters button').forEach(function (b) {
      b.className = 'btn btn-outline btn-sm';
      b.style.borderRadius = '20px';
    });
    if (btn) {
      btn.className = 'btn btn-primary btn-sm';
      btn.style.borderRadius = '20px';
    }
    document.querySelectorAll('.heatmap-card').forEach(function (card) {
      var isSafety = card.getAttribute('data-safety') === 'true';
      var gap = parseInt(card.getAttribute('data-gap') || '0', 10);
      if (type === 'ALL') card.style.display = 'block';
      else if (type === 'SAFETY') card.style.display = (isSafety && gap > 0) ? 'block' : 'none';
      else if (type === 'GAPS') card.style.display = (gap > 0) ? 'block' : 'none';
      else if (type === 'MEETS') card.style.display = (gap === 0) ? 'block' : 'none';
    });
  }

  function toggleLedger(idx, forceOpen) {
    var drawer = document.getElementById('ledger-drawer-' + idx);
    var icon = document.getElementById('toggle-icon-' + idx);
    var btn = document.getElementById('toggle-btn-' + idx);
    if (!drawer) return;
    var shouldOpen = typeof forceOpen === 'boolean' ? forceOpen : !drawer.classList.contains('open');
    if (shouldOpen) {
      drawer.classList.add('open');
      if (icon) icon.innerText = '▼';
      if (btn) btn.innerText = 'Close ↑';
    } else {
      drawer.classList.remove('open');
      if (icon) icon.innerText = '▶';
      if (btn) btn.innerText = 'Details ↓';
    }
  }

  function expandAllLedgers(expand) {
    document.querySelectorAll('.comp-detail-drawer').forEach(function (drawer, idx) {
      toggleLedger(idx, expand);
    });
  }

  function filterRosterTable() {
    var inp = document.getElementById('rosterSearch');
    if (!inp) return;
    var q = inp.value.toLowerCase();
    document.querySelectorAll('#rosterTable tbody tr').forEach(function (row) {
      row.style.display = row.innerText.toLowerCase().includes(q) ? '' : 'none';
    });
  }

  function sortRosterTable(colIndex, isNumeric) {
    var table = document.getElementById('rosterTable');
    if (!table) return;
    var tbody = table.querySelector('tbody');
    var rows = Array.from(tbody.querySelectorAll('tr'));
    if (rows.length <= 1) return;
    sortDir[colIndex] = !sortDir[colIndex];
    var asc = sortDir[colIndex];
    rows.sort(function (a, b) {
      var aCell = a.children[colIndex] ? a.children[colIndex].innerText.trim() : '';
      var bCell = b.children[colIndex] ? b.children[colIndex].innerText.trim() : '';
      if (isNumeric) {
        var aNum = parseFloat(aCell.replace(/[^0-9.-]/g, '')) || 0;
        var bNum = parseFloat(bCell.replace(/[^0-9.-]/g, '')) || 0;
        return asc ? aNum - bNum : bNum - aNum;
      }
      return asc ? aCell.localeCompare(bCell) : bCell.localeCompare(aCell);
    });
    rows.forEach(function (r) { tbody.appendChild(r); });
  }

  async function testFullscreenPrecheck() {
    var badge = document.getElementById('fsStatusBadge');
    if (!badge) return;
    try {
      if (document.documentElement.requestFullscreen && !document.fullscreenElement) {
        await document.documentElement.requestFullscreen();
        badge.className = 'badge green';
        badge.textContent = 'Fullscreen ready';
        setTimeout(function () { if (document.fullscreenElement) document.exitFullscreen().catch(function () {}); }, 800);
      } else {
        badge.className = 'badge amber';
        badge.textContent = 'Mobile / Restricted Fullscreen (Allowed)';
      }
    } catch (e) {
      badge.className = 'badge amber';
      badge.textContent = 'Fallback window mode (Allowed)';
    }
  }

  async function testCameraPrecheck() {
    var badge = document.getElementById('camStatusBadge');
    if (!badge) return;
    if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
      badge.className = 'badge red';
      badge.textContent = 'No camera API detected';
      return;
    }
    try {
      var stream = await navigator.mediaDevices.getUserMedia({ video: true });
      stream.getTracks().forEach(function (t) { t.stop(); });
      badge.className = 'badge green';
      badge.textContent = 'Camera permission granted';
    } catch (e) {
      badge.className = 'badge red';
      badge.textContent = 'Camera blocked: allow in browser settings';
    }
  }

  function syncRateMethodUi() {
    var methodSel = document.getElementById('methodSel');
    var practicalWrap = document.getElementById('practicalScoreWrap');
    var scoreInp = document.getElementById('scoreInput');
    var ratingWrap = document.getElementById('ratingLevelWrap');
    var ratingSel = document.getElementById('ratingLevelSel');
    if (!methodSel || !practicalWrap || !ratingWrap) return;
    var isRating = methodSel.value === 'rating';
    practicalWrap.style.display = isRating ? 'none' : '';
    ratingWrap.style.display = isRating ? '' : 'none';
    if (scoreInp) scoreInp.required = !isRating;
    if (ratingSel) ratingSel.required = isRating;
  }

  document.addEventListener('DOMContentLoaded', function () {
    document.querySelectorAll('[data-tab-target]').forEach(function (btn) {
      btn.addEventListener('click', function () {
        var targetId = btn.getAttribute('data-tab-target');
        var tabBtnId = btn.getAttribute('data-tab-btn-id');
        var targetBtn = tabBtnId ? document.getElementById(tabBtnId) : btn;
        switchTab(targetId, targetBtn);
      });
    });

    var quickForm = document.getElementById('quickOfficialForm');
    if (quickForm) {
      quickForm.addEventListener('submit', function (e) {
        e.preventDefault();
        var sel = document.getElementById('officialSelect');
        if (sel && sel.value) {
          window.location.href = '/delivery/tests/' + encodeURIComponent(sel.value) + '/briefing';
        }
      });
    }

    var quickAssessmentForm = document.getElementById('quickAssessmentForm');
    if (quickAssessmentForm) {
      quickAssessmentForm.addEventListener('submit', function (e) {
        e.preventDefault();
        var sel = document.getElementById('assessmentQuickSelect');
        if (sel && sel.value) {
          window.location.href = '/delivery/tests/' + encodeURIComponent(sel.value) + '/briefing';
        }
      });
    }

    document.querySelectorAll('[data-heatmap-filter]').forEach(function (btn) {
      btn.addEventListener('click', function () {
        filterHeatmap(btn.getAttribute('data-heatmap-filter'), btn);
      });
    });

    document.querySelectorAll('[data-ledger-idx]').forEach(function (el) {
      el.addEventListener('click', function () {
        var idx = el.getAttribute('data-ledger-idx');
        var scrollRowId = el.getAttribute('data-scroll-row');
        toggleLedger(idx);
        if (scrollRowId) {
          var rowEl = document.getElementById(scrollRowId);
          if (rowEl) rowEl.scrollIntoView({ behavior: 'smooth', block: 'center' });
        }
      });
    });

    document.querySelectorAll('[data-expand-ledgers]').forEach(function (btn) {
      btn.addEventListener('click', function () {
        expandAllLedgers(btn.getAttribute('data-expand-ledgers') === 'true');
      });
    });

    var rosterSearch = document.getElementById('rosterSearch');
    if (rosterSearch) rosterSearch.addEventListener('input', filterRosterTable);

    document.querySelectorAll('[data-sort-col]').forEach(function (th) {
      th.addEventListener('click', function () {
        sortRosterTable(parseInt(th.getAttribute('data-sort-col'), 10), th.getAttribute('data-sort-num') === 'true');
      });
    });

    var btnFsPre = document.getElementById('btnCheckFs');
    if (btnFsPre) btnFsPre.addEventListener('click', testFullscreenPrecheck);

    var btnCamPre = document.getElementById('btnCheckCam');
    if (btnCamPre) btnCamPre.addEventListener('click', testCameraPrecheck);

    var methodSel = document.getElementById('methodSel');
    if (methodSel) {
      methodSel.addEventListener('change', syncRateMethodUi);
      syncRateMethodUi();
    }
  });
})();
