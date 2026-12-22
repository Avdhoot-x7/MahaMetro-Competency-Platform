'use strict';
(function () {
  document.addEventListener('click', function (e) {
    var confirmTarget = e.target.closest('button[data-confirm], a[data-confirm]');
    if (confirmTarget) {
      var msg = confirmTarget.getAttribute('data-confirm') || 'Are you sure?';
      if (!window.confirm(msg)) {
        e.preventDefault();
        return;
      }
    }

    var backBtn = e.target.closest('[data-history-back]');
    if (backBtn) {
      e.preventDefault();
      window.history.back();
      return;
    }

    var checkAll = e.target.closest('input[type="checkbox"][data-check-all]');
    if (checkAll) {
      var selector = checkAll.getAttribute('data-check-all');
      if (selector) {
        document.querySelectorAll(selector).forEach(function (box) {
          box.checked = checkAll.checked;
        });
      }
    }

    var navToggle = e.target.closest('#navToggleBtn');
    if (navToggle) {
      var menu = document.getElementById('primaryNavCollapse');
      if (menu) {
        var open = menu.classList.toggle('open');
        navToggle.setAttribute('aria-expanded', open ? 'true' : 'false');
      }
      return;
    }

    var dropBtn = e.target.closest('.nav-drop-btn');
    if (dropBtn) {
      var dd = dropBtn.closest('.nav-dropdown');
      var wasOpen = dd && dd.classList.contains('open');
      document.querySelectorAll('.nav-dropdown.open').forEach(function (el) {
        el.classList.remove('open');
        var b = el.querySelector('.nav-drop-btn');
        if (b) b.setAttribute('aria-expanded', 'false');
      });
      if (dd && !wasOpen) {
        dd.classList.add('open');
        dropBtn.setAttribute('aria-expanded', 'true');
      }
      return;
    }

    if (!e.target.closest('.nav-dropdown')) {
      document.querySelectorAll('.nav-dropdown.open').forEach(function (el) {
        el.classList.remove('open');
        var b = el.querySelector('.nav-drop-btn');
        if (b) b.setAttribute('aria-expanded', 'false');
      });
    }
  });

  document.addEventListener('submit', function (e) {
    var form = e.target;
    if (!form || form.tagName !== 'FORM') return;
    var msg = form.getAttribute('data-confirm');
    if (msg && !window.confirm(msg)) {
      e.preventDefault();
      return;
    }
    if (form.hasAttribute('data-disable-on-submit')) {
      form.querySelectorAll('button[type="submit"], input[type="submit"]').forEach(function (btn) {
        btn.disabled = true;
      });
    }
  });

  /* Swipe a message left or right to close it (save messages, alerts) on every page.
     The floating notices on employee pages have their own handler in employee.js. */
  function setupSwipeClose(n) {
    if (n.getAttribute('data-swipe-bound')) return;
    n.setAttribute('data-swipe-bound', '1');
    n.style.touchAction = 'pan-y';
    var startX = null, startY = 0, dx = 0, pid = null;
    n.addEventListener('pointerdown', function (e) {
      if (e.target.closest('button, a, input, select, textarea')) return;
      startX = e.clientX; startY = e.clientY; dx = 0; pid = e.pointerId;
      try { n.setPointerCapture(pid); } catch (err) { /* old browser */ }
      n.style.transition = 'none';
    });
    n.addEventListener('pointermove', function (e) {
      if (startX === null || e.pointerId !== pid) return;
      dx = e.clientX - startX;
      if (Math.abs(e.clientY - startY) > Math.abs(dx) + 20) return;
      n.style.transform = 'translateX(' + dx + 'px)';
      n.style.opacity = String(Math.max(0.2, 1 - Math.abs(dx) / 220));
    });
    function end() {
      if (startX === null) return;
      startX = null;
      if (Math.abs(dx) > 70) {
        n.style.transition = 'transform .22s ease, opacity .22s ease';
        n.style.transform = 'translateX(' + (dx > 0 ? 120 : -120) + 'vw)';
        n.style.opacity = '0';
        setTimeout(function () { n.hidden = true; n.style.display = 'none'; }, 230);
      } else {
        n.style.transition = 'transform .18s ease, opacity .18s ease';
        n.style.transform = '';
        n.style.opacity = '';
      }
    }
    n.addEventListener('pointerup', end);
    n.addEventListener('pointercancel', end);
  }

  document.addEventListener('DOMContentLoaded', function () {
    document.querySelectorAll('.flash-msg, .alert-ok, .alert.success, .alert.error, [data-swipe-close]').forEach(setupSwipeClose);
  });

  document.addEventListener('change', function (e) {
    var sel = e.target.closest('[data-submit-on-change]');
    if (sel && sel.form) {
      sel.form.submit();
    }
  });

  document.addEventListener('DOMContentLoaded', function () {
    document.querySelectorAll('img[data-hide-on-error]').forEach(function (img) {
      img.addEventListener('error', function () {
        var msg = img.getAttribute('data-error-text');
        if (msg && img.parentElement) {
          var span = document.createElement('span');
          span.style.color = '#64748b';
          span.style.fontSize = '13px';
          span.textContent = msg;
          img.parentElement.innerHTML = '';
          img.parentElement.appendChild(span);
        } else {
          img.style.display = 'none';
        }
      });
    });
  });
})();

/* Live countdowns: any element with class "countdown" and data-deadline (epoch ms) ticks down every second. */
(function () {
  function pad(n) { return n < 10 ? '0' + n : '' + n; }
  function tick() {
    var now = Date.now();
    document.querySelectorAll('.countdown[data-deadline]').forEach(function (el) {
      var d = parseInt(el.getAttribute('data-deadline'), 10);
      if (!d) { el.textContent = 'No closing date'; el.classList.add('none'); return; }
      var left = Math.floor((d - now) / 1000);
      if (left <= 0) { el.textContent = 'Closed'; el.classList.add('closed'); return; }
      var days = Math.floor(left / 86400), h = Math.floor(left % 86400 / 3600),
          m = Math.floor(left % 3600 / 60), s = left % 60;
      el.textContent = (days > 0 ? days + 'd ' : '') + pad(h) + ':' + pad(m) + ':' + pad(s) + ' left';
      el.classList.toggle('urgent', left < 86400);
    });
  }
  document.addEventListener('DOMContentLoaded', function () {
    if (document.querySelector('.countdown[data-deadline]')) { tick(); setInterval(tick, 1000); }
  });
})();
