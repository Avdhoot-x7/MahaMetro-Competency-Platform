'use strict';
(function () {
  document.addEventListener('DOMContentLoaded', function () {
    document.querySelectorAll('[data-demo-emp]').forEach(function (btn) {
      btn.addEventListener('click', function () {
        var userEl = document.getElementById('username');
        var pwdEl = document.getElementById('password');
        if (userEl) userEl.value = btn.getAttribute('data-demo-emp') || '';
        if (pwdEl) pwdEl.value = btn.getAttribute('data-demo-pass') || '';
        if (userEl) userEl.focus();
      });
    });
  });
})();
