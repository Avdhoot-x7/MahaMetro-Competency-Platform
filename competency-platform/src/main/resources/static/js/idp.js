'use strict';
(function () {
  function showSelectedTopicCard(compCode) {
    var cards = document.querySelectorAll('.idp-topic-panel[data-comp-code]');
    if (!cards.length) return;
    cards.forEach(function (card) {
      var match = card.getAttribute('data-comp-code') === compCode;
      card.style.display = match ? 'block' : 'none';
    });
  }

  function toggleWrongPanel(panelId, btn, forceOpen) {
    var panel = document.getElementById(panelId);
    if (!panel) return;
    var currentlyOpen = panel.style.display !== 'none';
    var openNext = typeof forceOpen === 'boolean' ? forceOpen : !currentlyOpen;
    panel.style.display = openNext ? 'block' : 'none';
    if (btn) {
      var openText = btn.getAttribute('data-open-label') || 'Hide Wrong Questions';
      var closedText = btn.getAttribute('data-closed-label') || 'View Wrong Questions';
      btn.textContent = openNext ? openText : closedText;
    }
  }

  document.addEventListener('DOMContentLoaded', function () {
    var sel = document.getElementById('idpTopicSelect');
    if (sel) {
      showSelectedTopicCard(sel.value);
      sel.addEventListener('change', function () {
        showSelectedTopicCard(sel.value);
      });
    }

    document.querySelectorAll('[data-toggle-wrong]').forEach(function (btn) {
      btn.addEventListener('click', function () {
        toggleWrongPanel(btn.getAttribute('data-toggle-wrong'), btn);
      });
    });

    document.querySelectorAll('[data-expand-all-wrong]').forEach(function (btn) {
      btn.addEventListener('click', function () {
        var openAll = btn.getAttribute('data-expand-all-wrong') === 'true';
        document.querySelectorAll('[data-toggle-wrong]').forEach(function (toggleBtn) {
          toggleWrongPanel(toggleBtn.getAttribute('data-toggle-wrong'), toggleBtn, openAll);
        });
      });
    });
  });
})();
