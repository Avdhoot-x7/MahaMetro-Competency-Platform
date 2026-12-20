'use strict';
(function () {
  function applyReviewFilter(mode) {
    var cards = document.querySelectorAll('.review-card[data-outcome], .ledger-card[data-outcome]');
    var shown = 0;
    cards.forEach(function (card) {
      var outcome = card.getAttribute('data-outcome');
      var visible = mode === 'all' || outcome === mode;
      card.style.display = visible ? '' : 'none';
      if (visible) shown++;
    });

    var countLabel = document.getElementById('reviewVisibleCount');
    if (countLabel) {
      countLabel.textContent = 'Showing ' + shown + ' of ' + cards.length + ' question(s)';
    }

    var emptyMsg = document.getElementById('reviewEmptyFilterMsg');
    if (emptyMsg) {
      emptyMsg.style.display = shown === 0 && cards.length > 0 ? 'block' : 'none';
    }

    document.querySelectorAll('[data-review-filter]').forEach(function (btn) {
      var active = btn.getAttribute('data-review-filter') === mode;
      btn.className = active ? 'btn btn-primary btn-sm' : 'btn btn-outline btn-sm';
      btn.setAttribute('aria-pressed', active ? 'true' : 'false');
    });
  }

  document.addEventListener('DOMContentLoaded', function () {
    document.querySelectorAll('[data-review-filter]').forEach(function (btn) {
      btn.addEventListener('click', function () {
        applyReviewFilter(btn.getAttribute('data-review-filter') || 'all');
      });
    });
    applyReviewFilter('all');
  });
})();
