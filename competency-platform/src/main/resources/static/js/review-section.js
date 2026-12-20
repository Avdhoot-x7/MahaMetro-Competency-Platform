'use strict';
(function () {
  function submitBulkAction(actionName) {
    var singleInput = document.getElementById('singleIdInput');
    var actionInput = document.getElementById('actionOverrideInput');
    var form = document.getElementById('reviewActionForm');
    if (singleInput) singleInput.value = '';
    if (actionInput) actionInput.value = actionName;
    if (form) form.submit();
  }

  function submitSingle(questionId, actionName) {
    var rowComment = document.getElementById('rowComment-' + questionId);
    var bulkComment = document.getElementById('bulkCommentInput');
    if (bulkComment && rowComment && rowComment.value && rowComment.value.trim() !== '') {
      bulkComment.value = rowComment.value.trim();
    }
    var singleInput = document.getElementById('singleIdInput');
    var actionInput = document.getElementById('actionOverrideInput');
    var form = document.getElementById('reviewActionForm');
    if (singleInput) singleInput.value = questionId;
    if (actionInput) actionInput.value = actionName;
    if (form) form.submit();
  }

  document.addEventListener('DOMContentLoaded', function () {
    document.querySelectorAll('[data-bulk-action]').forEach(function (btn) {
      btn.addEventListener('click', function () {
        var confirmMsg = btn.getAttribute('data-bulk-confirm');
        if (confirmMsg && !window.confirm(confirmMsg)) return;
        submitBulkAction(btn.getAttribute('data-bulk-action'));
      });
    });

    document.querySelectorAll('[data-single-action]').forEach(function (btn) {
      btn.addEventListener('click', function () {
        var confirmMsg = btn.getAttribute('data-single-confirm');
        if (confirmMsg && !window.confirm(confirmMsg)) return;
        submitSingle(btn.getAttribute('data-single-id'), btn.getAttribute('data-single-action'));
      });
    });
  });
})();
