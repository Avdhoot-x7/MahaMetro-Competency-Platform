'use strict';
/* Review board: filter the section table by status and name. */
document.addEventListener('DOMContentLoaded', function () {
  var status = document.getElementById('rvStatus'), find = document.getElementById('rvFind'), table = document.getElementById('rvTable');
  if (!status || !table) return;
  function apply() {
    var s = status.value, q = (find.value || '').trim().toLowerCase();
    table.querySelectorAll('tbody tr[data-status]').forEach(function (tr) {
      var ok = !s || (s === 'waiting' ? Number(tr.getAttribute('data-waiting')) > 0 : tr.getAttribute('data-status') === s);
      if (ok && q) ok = tr.textContent.toLowerCase().indexOf(q) >= 0;
      tr.style.display = ok ? '' : 'none';
    });
  }
  status.addEventListener('change', apply);
  find.addEventListener('input', apply);
});
