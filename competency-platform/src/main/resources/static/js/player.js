'use strict';
(function () {
  var cfg = {};
  var deadlineEpochMs = 0;
  var offline = false;          // true while saves or check-ins are failing
  var retryTimer = null;
  function markOffline() {
    offline = true;
    clearTimeout(retryTimer);
    retryTimer = setTimeout(function () { saveAnswerImmediate(); }, 4000);   // keep retrying the unsaved answer
  }
  function markOnline() { offline = false; clearTimeout(retryTimer); }
  window.addEventListener('online', function () { saveAnswerImmediate(); });
  var seqTouched = false;
  var initialAnsweredCount = 0;
  var currentWasInitiallyAnswered = false;
  var hasAudioMedia = false;

  var startedQuestionAt = Date.now();
  var lastSavedTimeSentSec = 0;
  var saveTimer = null;
  var submittingOrEnded = false;
  var navigating = false;
  var lastViolationMs = 0;
  var lastActivityMs = Date.now();
  var inactivityWarned = false;
  var mediaRecorder = null;
  var audioChunks = [];

  var examUnlockedOnce = false;
  var fullscreenRejectedByBrowser = false;
  var baselineWidth = 0;
  var baselineHeight = 0;
  var blurCheckTimer = null;

  // Strict proctoring state (Phase 4)
  var cameraReady = false;          // true once the camera is on and the server has a photo
  var cameraStream = null;
  var snapshotTimer = null;
  var pausedUntilMs = 0;            // paper locked until this time after reaching the alert limit
  var pauseTimer = null;
  var SNAPSHOT_EVERY_MS = 20000;
  var HEARTBEAT_EVERY_MS = 15000;

  function loadConfig() {
    var shell = document.getElementById('examShell');
    if (shell) {
      cfg = {
        attemptId: Number(shell.getAttribute('data-attempt-id') || '0'),
        currentPos: Number(shell.getAttribute('data-current-pos') || '1'),
        totalItems: Number(shell.getAttribute('data-total-items') || '1'),
        questionId: shell.getAttribute('data-question-id') ? Number(shell.getAttribute('data-question-id')) : null,
        renderMode: shell.getAttribute('data-render-mode') || 'RADIO',
        savedSelected: shell.getAttribute('data-saved-selected') || '',
        savedText: shell.getAttribute('data-saved-text') || '',
        responseMediaId: shell.getAttribute('data-response-media-id') || '',
        isPractice: shell.getAttribute('data-is-practice') === 'true',
        requireFullscreen: shell.getAttribute('data-require-fs') === 'true',
        requireCamera: shell.getAttribute('data-require-cam') === 'true',
        allowBack: shell.getAttribute('data-allow-back') !== 'false',
        remainingSeconds: Number(shell.getAttribute('data-remaining-seconds') || '3600'),
        answeredCount: Number(shell.getAttribute('data-answered-count') || '0'),
        needsStartPhoto: shell.getAttribute('data-needs-start-photo') === 'true',
        pausedSeconds: Number(shell.getAttribute('data-paused-seconds') || '0'),
        displayLang: shell.getAttribute('data-display-lang') || 'EN'
      };
    }
    var el = document.getElementById('player-config');
    if (el) {
      try { Object.assign(cfg, JSON.parse(el.textContent || '{}')); } catch (e) {}
    }
    deadlineEpochMs = Date.now() + (Math.max(0, Number(cfg.remainingSeconds || 0)) * 1000);
    var selStr = cfg.savedSelected || '';
    var txtStr = cfg.savedText || '';
    hasAudioMedia = Boolean(cfg.responseMediaId);
    seqTouched = Boolean(selStr.trim().length > 0);
    initialAnsweredCount = Number(cfg.answeredCount || 0);
    currentWasInitiallyAnswered = Boolean(selStr.trim().length > 0 || txtStr.trim().length > 0 || hasAudioMedia);
    startedQuestionAt = Date.now();
    lastSavedTimeSentSec = 0;
  }

  function csrfHeaders(isFormUrlEncoded) {
    var h = {};
    if (isFormUrlEncoded) {
      h['Content-Type'] = 'application/x-www-form-urlencoded;charset=UTF-8';
    }
    var tokenEl = document.querySelector('meta[name="_csrf"]');
    var headerEl = document.querySelector('meta[name="_csrf_header"]');
    if (tokenEl && headerEl && tokenEl.content && headerEl.content) {
      h[headerEl.content] = tokenEl.content;
    }
    return h;
  }

  function gatherResponse() {
    var selectedOptions = '';
    var answeredText = '';
    var mode = cfg.renderMode || 'RADIO';
    if (mode === 'RADIO') {
      var r = document.querySelector('input[name="optRadio"]:checked');
      if (r) selectedOptions = r.value;
    } else if (mode === 'MULTI') {
      selectedOptions = Array.from(document.querySelectorAll('input[name="optCheck"]:checked'))
        .map(function (c) { return c.value; }).join(',');
    } else if (mode === 'SEQUENCE') {
      if (seqTouched) {
        selectedOptions = Array.from(document.querySelectorAll('.seq-row'))
          .map(function (row) { return row.getAttribute('data-opt-id'); }).join(',');
      }
    } else if (mode === 'MATCH') {
      var pairs = Array.from(document.querySelectorAll('.match-row'))
        .map(function (row) {
          var sel = row.querySelector('.match-select');
          return row.getAttribute('data-opt-id') + '=' + (sel ? sel.value : '');
        })
        .filter(function (p) { return !p.endsWith('='); });
      if (pairs.length > 0) answeredText = pairs.join('||');
    } else {
      var inp = document.getElementById('answeredTextInput');
      if (inp) answeredText = inp.value;
    }
    return { selectedOptions: selectedOptions, answeredText: answeredText };
  }

  function updateLiveAnsweredCounter(hasAns) {
    var total = Number(cfg.totalItems || 1);
    var newCount = Math.max(0, Math.min(total, initialAnsweredCount - (currentWasInitiallyAnswered ? 1 : 0) + (hasAns ? 1 : 0)));
    var badge = document.getElementById('answeredBadge');
    if (badge) badge.textContent = 'Answered: ' + newCount + '/' + total;
    var modalEl = document.getElementById('modalAnsweredCount');
    if (modalEl) modalEl.textContent = String(newCount);
  }

  function showToast(msg, isError) {
    var toast = document.getElementById('statusToast');
    if (!toast) return;
    toast.textContent = msg;
    toast.style.display = 'block';
    toast.style.background = isError ? '#fef2f2' : '#f0fdf4';
    toast.style.color = isError ? '#991b1b' : '#166534';
    toast.style.border = isError ? '1px solid #fecaca' : '1px solid #bbf7d0';
  }

  function sendBehaviorEvent(kind, value, useBeacon) {
    var url = '/delivery/attempts/' + cfg.attemptId + '/behavior-event';
    var params = new URLSearchParams();
    params.set('kind', kind);
    if (cfg.questionId) params.set('itemId', String(cfg.questionId));
    params.set('value', value || '');
    if (useBeacon && navigator.sendBeacon) {
      var tokenEl = document.querySelector('meta[name="_csrf"]');
      if (tokenEl && tokenEl.content) params.set('_csrf', tokenEl.content);
      navigator.sendBeacon(url, params);
      return Promise.resolve();
    }
    return fetch(url, {
      method: 'POST',
      headers: csrfHeaders(true),
      body: params.toString(),
      keepalive: true
    }).catch(function () {});
  }

  /* Returns 'saved', 'refused' (server said no: stay on this question) or 'offline' (kept for retry). */
  async function saveAnswerImmediate() {
    if (submittingOrEnded) return 'saved';
    var res = gatherResponse();
    var hasAns = Boolean((res.selectedOptions && res.selectedOptions.trim()) || (res.answeredText && res.answeredText.trim()) || hasAudioMedia);
    updateLiveAnsweredCounter(hasAns);
    var elapsedTotal = Math.floor((Date.now() - startedQuestionAt) / 1000);
    var delta = Math.max(0, elapsedTotal - lastSavedTimeSentSec);
    lastSavedTimeSentSec += delta;

    var lbl = document.getElementById('saveStateLabel');
    if (lbl) lbl.textContent = 'Saving...';

    var params = new URLSearchParams();
    params.set('position', String(cfg.currentPos));
    params.set('selectedOptions', res.selectedOptions);
    params.set('answeredText', res.answeredText);
    params.set('timeSpentSeconds', String(delta));

    try {
      var resp = await fetch('/delivery/attempts/' + cfg.attemptId + '/answer', {
        method: 'POST',
        headers: csrfHeaders(true),
        body: params.toString(),
        keepalive: true
      });
      if (resp.ok) {
        var data = await resp.json();
        if (data.redirectUrl) {
          triggerAutoSubmitOverlay('Time Expired', 'Your exam deadline elapsed and responses were submitted.', data.redirectUrl);
          return 'saved';
        }
        if (data.ok === false) {
          if (lbl) lbl.textContent = 'Not saved';
          showToast(data.error || 'Answer not saved.', true);
          return 'refused';
        }
        if (lbl) lbl.textContent = 'Saved';
        var toast = document.getElementById('statusToast');
        if (toast) toast.style.display = 'none';
        markOnline();
        return 'saved';
      }
      if (lbl) lbl.textContent = 'Save error - retrying';
      if (resp.status === 403 || resp.status === 401) {
        showToast('Your session has ended. Please sign in again; answers saved so far are kept.', true);
        return 'refused';
      }
      markOffline();
      return 'offline';
    } catch (e) {
      if (lbl) lbl.textContent = 'Offline - your answer will be saved when the connection returns';
      markOffline();
      return 'offline';
    }
  }

  function handleOptionChange() {
    lastActivityMs = Date.now();
    clearTimeout(saveTimer);
    saveAnswerImmediate();
  }

  function debouncedTextSave() {
    lastActivityMs = Date.now();
    clearTimeout(saveTimer);
    saveTimer = setTimeout(function () { saveAnswerImmediate(); }, 450);
  }

  function renumberSeq() {
    document.querySelectorAll('#sequenceContainer .seq-row .seq-num')
      .forEach(function (el, idx) { el.textContent = String(idx + 1); });
  }

  function moveSeq(btn, dir) {
    seqTouched = true;
    lastActivityMs = Date.now();
    var row = btn.closest('.seq-row');
    var container = document.getElementById('sequenceContainer');
    if (dir < 0 && row.previousElementSibling && row.previousElementSibling.classList.contains('seq-row')) {
      container.insertBefore(row, row.previousElementSibling);
    } else if (dir > 0 && row.nextElementSibling && row.nextElementSibling.classList.contains('seq-row')) {
      container.insertBefore(row.nextElementSibling, row);
    }
    renumberSeq();
    saveAnswerImmediate();
  }

  /**
   * Switches between exam questions via in-place AJAX DOM swap so the browser
   * document never reloads and Fullscreen Mode stays locked continuously.
   */
  async function navigateToPos(pos) {
    var pNum = parseInt(pos, 10);
    if (isNaN(pNum) || navigating || submittingOrEnded) return;
    if (!cfg.allowBack && pNum < cfg.currentPos) return;
    navigating = true;
    var targetUrl = '/delivery/attempts/' + cfg.attemptId + '?pos=' + encodeURIComponent(pNum);
    try {
      clearTimeout(saveTimer);
      var saved = await saveAnswerImmediate();
      if (saved === 'refused') { navigating = false; return; }   // stay here; the reason is on screen
      await sendBehaviorEvent('item_leave', String(cfg.currentPos), false);

      var resp = await fetch(targetUrl, {
        headers: { 'X-Requested-With': 'XMLHttpRequest' },
        credentials: 'same-origin'
      });
      if (!resp.ok) {
        window.location.href = targetUrl;
        return;
      }
      var finalPath = '';
      try { finalPath = new URL(resp.url).pathname; } catch (e) {}
      if (finalPath && finalPath.indexOf('/summary') >= 0) {
        window.location.href = resp.url;
        return;
      }

      var html = await resp.text();
      var doc = new DOMParser().parseFromString(html, 'text/html');
      var newShell = doc.getElementById('examShell');
      var curShell = document.getElementById('examShell');
      if (!newShell || !curShell) {
        window.location.href = targetUrl;
        return;
      }

      Array.from(newShell.attributes).forEach(function (attr) {
        curShell.setAttribute(attr.name, attr.value);
      });
      curShell.innerHTML = newShell.innerHTML;

      if (window.history && window.history.replaceState) {
        window.history.replaceState(null, '', targetUrl);
      }

      loadConfig();
      bindQuestionUi();
      var currentPal = curShell.querySelector('.pal-btn.current');
      if (currentPal && currentPal.scrollIntoView) {
        currentPal.scrollIntoView({ behavior: 'smooth', inline: 'center', block: 'nearest' });
      }
      window.scrollTo({ top: 0, behavior: 'smooth' });
    } catch (e) {
      window.location.href = targetUrl;
    } finally {
      navigating = false;
    }
  }

  async function executeFinalSubmit(timeoutReached) {
    submittingOrEnded = true;
    unmaskExam();
    closeModal('confirmSubmitModal');
    closeModal('fsGateModal');
    var res = gatherResponse();
    var elapsedTotal = Math.floor((Date.now() - startedQuestionAt) / 1000);
    var delta = Math.max(0, elapsedTotal - lastSavedTimeSentSec);
    lastSavedTimeSentSec += delta;
    var params = new URLSearchParams();
    params.set('position', String(cfg.currentPos));
    params.set('selectedOptions', res.selectedOptions);
    params.set('answeredText', res.answeredText);
    params.set('timeSpentSeconds', String(delta));
    try {
      var resp = await fetch('/delivery/attempts/' + cfg.attemptId + '/submit-async', {
        method: 'POST',
        headers: csrfHeaders(true),
        body: params.toString()
      });
      if (resp.ok) {
        var data = await resp.json();
        var target = data.redirectUrl || ('/delivery/attempts/' + cfg.attemptId + '/summary' + (timeoutReached ? '?timeout=true' : ''));
        if (timeoutReached) {
          triggerAutoSubmitOverlay('Time Expired', 'Countdown reached zero. Paper submitted cleanly.', target);
        } else {
          window.location.href = target;
        }
        return;
      }
      if (!timeoutReached) {
        submittingOrEnded = false;
        showToast('Submission failed (HTTP ' + resp.status + '). Please retry.', true);
        return;
      }
    } catch (e) {
      if (!timeoutReached) {
        submittingOrEnded = false;
        showToast('Network error submitting assessment. Please check connection and retry.', true);
        return;
      }
    }
    window.location.href = '/delivery/attempts/' + cfg.attemptId + '/summary' + (timeoutReached ? '?timeout=true' : '');
  }

  async function saveAndExitHome() {
    navigating = true;
    clearTimeout(saveTimer);
    await saveAnswerImmediate();
    window.location.href = '/';
  }

  // Pop-up from the top at 15, 10, 5 and 1 minute left. Each shows once per test, even across questions.
  var timeAlertTimer = null;
  function timeWarnings(diffSec) {
    if (diffSec <= 0) return;
    var marks = [900, 600, 300, 60];
    var key = 'mm_timewarn_' + cfg.attemptId;
    var shown = '';
    try { shown = sessionStorage.getItem(key) || ''; } catch (e) { shown = ''; }
    var due = null;
    for (var i = 0; i < marks.length; i++) {
      if (diffSec <= marks[i] && shown.indexOf('|' + marks[i] + '|') < 0) due = marks[i];
    }
    if (due === null) return;
    // Mark this and every larger mark as shown, so a late page load shows only the latest warning.
    marks.forEach(function (m) { if (m >= due && shown.indexOf('|' + m + '|') < 0) shown += '|' + m + '|'; });
    try { sessionStorage.setItem(key, shown); } catch (e) {}
    var el = document.getElementById('timeAlert');
    if (!el) return;
    el.textContent = due === 60 ? 'Less than 1 minute left - finish your answer' : (due / 60) + ' minutes remaining';
    el.classList.toggle('amber', due >= 600);
    el.hidden = false;
    requestAnimationFrame(function () { el.classList.add('show'); });
    clearTimeout(timeAlertTimer);
    timeAlertTimer = setTimeout(function () {
      el.classList.remove('show');
      setTimeout(function () { el.hidden = true; }, 400);
    }, 5000);
  }

  function startClock() {
    var tick = function () {
      if (submittingOrEnded) return;
      var timerEl = document.getElementById('examTimer');
      var diffSec = Math.max(0, Math.floor((deadlineEpochMs - Date.now()) / 1000));
      if (timerEl) {
        var hrs = Math.floor(diffSec / 3600);
        var mins = Math.floor((diffSec % 3600) / 60);
        var secs = diffSec % 60;
        timerEl.textContent = (hrs > 0 ? String(hrs).padStart(2, '0') + ':' : '') +
          String(mins).padStart(2, '0') + ':' + String(secs).padStart(2, '0');
        // Colour by time left: amber under 15 min, red under 5 min, glowing red in the last minute.
        timerEl.classList.toggle('t-amber', diffSec <= 900 && diffSec > 300);
        timerEl.classList.toggle('t-red', diffSec <= 300 && diffSec >= 60);
        timerEl.classList.toggle('t-glow', diffSec < 60);
      }
      timeWarnings(diffSec);
      // While disconnected the server gives back the lost time, so do not end the test locally.
      if (diffSec === 0 && !submittingOrEnded && !offline) {
        executeFinalSubmit(true);
      }
      // More than 3 minutes without any activity is logged for the proctor to review (once per idle spell).
      var idleMs = Date.now() - lastActivityMs;
      if (idleMs < 180000) {
        inactivityWarned = false;
      } else if (!inactivityWarned) {
        inactivityWarned = true;
        sendBehaviorEvent('inactivity_alert', '3m_idle_pos_' + cfg.currentPos, false);
        showToast('No activity for 3 minutes. This is noted for the proctor.', true);
      }
    };
    tick();
    setInterval(tick, 1000);
  }

  function startHeartbeat() {
    setInterval(async function () {
      if (submittingOrEnded) return;
      try {
        var resp = await fetch('/delivery/attempts/' + cfg.attemptId + '/heartbeat', {
          method: 'POST',
          headers: csrfHeaders(true)
        });
        if (!resp.ok) return;
        var data = await resp.json();
        var wasOffline = offline;
        markOnline();
        if (wasOffline) saveAnswerImmediate();
        if (typeof data.remainingSeconds === 'number') {
          deadlineEpochMs = Date.now() + (Math.max(0, data.remainingSeconds) * 1000);
        }
        if (data.redirectUrl) {
          triggerAutoSubmitOverlay('Session Closed', 'Assessment ended on server.', data.redirectUrl);
          return;
        }
        if (typeof data.pausedSeconds === 'number' && data.pausedSeconds > 0) {
          startPause(data.pausedSeconds, null);
        }
      } catch (ignored) { offline = true; }
    }, HEARTBEAT_EVERY_MS);
  }

  function isSoftKeyboardActive() {
    var el = document.activeElement;
    if (!el) return false;
    var tag = el.tagName ? el.tagName.toLowerCase() : '';
    return (tag === 'input' || tag === 'textarea' || tag === 'select') && document.hasFocus();
  }

  function supportsFullscreenApi() {
    return Boolean(document.documentElement.requestFullscreen);
  }

  function isCoarseMobileDevice() {
    return Boolean(window.matchMedia && window.matchMedia('(pointer: coarse)').matches && screen.width <= 1024);
  }

  function isMultiWindowDetected() {
    if (cfg.isPractice) return false;
    // Sudden shrink below baseline once unlocked (catches split-screen & floating browser resize on all devices)
    if (examUnlockedOnce && baselineWidth > 0 && baselineHeight > 0) {
      if (window.innerWidth < baselineWidth * 0.78) return true;
      if (!isSoftKeyboardActive() && window.innerHeight < baselineHeight * 0.65) return true;
    }
    // Mobile portrait/landscape split-screen width check on physical touch screens
    if (isCoarseMobileDevice()) {
      var minDim = Math.min(screen.availWidth || screen.width, screen.availHeight || screen.height);
      if (window.innerWidth < minDim * 0.78) return true;
    }
    return false;
  }

  function maskExam(title, msg) {
    if (cfg.isPractice || submittingOrEnded) return;
    var wrap = document.getElementById('examContentWrap');
    if (wrap) wrap.classList.add('exam-masked');
    var t = document.getElementById('fsGateTitle');
    var m = document.getElementById('fsGateMsg');
    if (t && title) t.textContent = title;
    if (m && msg) m.textContent = msg;
    openModal('fsGateModal');
  }

  function unmaskExam() {
    if (!cfg.isPractice && !submittingOrEnded) {
      // The server also refuses answers in both cases; hiding the questions just makes that clear.
      if (cfg.requireCamera && !cameraReady) {
        var w1 = document.getElementById('examContentWrap');
        if (w1) w1.classList.add('exam-masked');
        openModal('cameraGateModal');
        return;
      }
      if (Date.now() < pausedUntilMs) {
        var w2 = document.getElementById('examContentWrap');
        if (w2) w2.classList.add('exam-masked');
        openModal('pauseModal');
        return;
      }
    }
    var wrap = document.getElementById('examContentWrap');
    if (wrap) wrap.classList.remove('exam-masked');
  }

  function startPause(seconds, message) {
    if (cfg.isPractice || submittingOrEnded || seconds <= 0) return;
    pausedUntilMs = Math.max(pausedUntilMs, Date.now() + seconds * 1000);
    var msgEl = document.getElementById('pauseMsg');
    if (msgEl && message) msgEl.textContent = message;
    closeModal('proctorWarningModal');
    var wrap = document.getElementById('examContentWrap');
    if (wrap) wrap.classList.add('exam-masked');
    openModal('pauseModal');
    clearInterval(pauseTimer);
    var paint = function () {
      var left = Math.max(0, Math.ceil((pausedUntilMs - Date.now()) / 1000));
      var c = document.getElementById('pauseCountdown');
      if (c) c.textContent = String(left);
      if (left <= 0) {
        clearInterval(pauseTimer);
        closeModal('pauseModal');
        enforceFullscreenOrFocusGate(true);
      }
    };
    paint();
    pauseTimer = setInterval(paint, 500);
  }

  async function enterExamFullscreen() {
    if (supportsFullscreenApi() && !document.fullscreenElement) {
      try {
        await document.documentElement.requestFullscreen();
      } catch (e) {
        return false;
      }
    }
    return !supportsFullscreenApi() || Boolean(document.fullscreenElement);
  }

  function recordBaselineDimensions() {
    baselineWidth = Math.max(baselineWidth, window.innerWidth);
    baselineHeight = Math.max(baselineHeight, window.innerHeight);
  }

  async function logViolation(kind, detail) {
    if (cfg.isPractice || submittingOrEnded || navigating) return;
    var now = Date.now();
    var quiet = (kind === 'copy' || kind === 'paste' || kind === 'camera_blocked');
    if (!quiet && (now - lastViolationMs < 2500)) return;
    if (!quiet) lastViolationMs = now;

    if (!quiet && kind !== 'camera_off') {
      maskExam('Focus / Window Integrity Alert', 'Assessment hidden while outside fullscreen or while another window/app is active.');
    }

    var params = new URLSearchParams();
    params.set('kind', kind);
    params.set('detail', detail || '');
    try {
      var resp = await fetch('/delivery/attempts/' + cfg.attemptId + '/event', {
        method: 'POST',
        headers: csrfHeaders(true),
        body: params.toString(),
        keepalive: true
      });
      if (!resp.ok) return;
      var outcome = await resp.json();
      var badge = document.getElementById('proctorCounterBadge');
      if (badge && outcome.tabSwitches !== undefined) {
        badge.textContent = 'Focus Alerts: ' + outcome.tabSwitches + ' / ' + outcome.maxAllowed;
        badge.className = 'badge ' + (outcome.tabSwitches >= outcome.maxAllowed ? 'red' : 'amber');
      }
      if (cfg.requireCamera && kind !== 'camera_blocked') {
        var v = document.getElementById('proctorVideo');
        if (v) captureSnapshot(v, 'violation');
      }
      if (outcome.action === 'AUTO_SUBMITTED') {
        submittingOrEnded = true;
        triggerAutoSubmitOverlay('Proctoring Limit Exceeded', outcome.message, outcome.redirectUrl);
      } else if (outcome.action === 'PAUSE') {
        closeModal('fsGateModal');
        startPause(60, outcome.message);
      } else if (outcome.action === 'WARN') {
        closeModal('fsGateModal');
        var wt = document.getElementById('proctorWarningText');
        if (wt) wt.textContent = outcome.message;
        openModal('proctorWarningModal');
      }
    } catch (ignored) {}
  }

  function enforceFullscreenOrFocusGate(initialEntry) {
    if (cfg.isPractice || submittingOrEnded || navigating) return;
    if (document.hidden) {
      if (!initialEntry && examUnlockedOnce) {
        logViolation('tab_hidden', 'Browser tab hidden or switched to another app');
      }
      maskExam('Tab / App Switched', 'Return cleanly to the assessment window to resume.');
      return;
    }
    if (!document.hasFocus()) {
      if (!initialEntry && examUnlockedOnce) {
        logViolation('blur', 'Floating window, notification shade, or external app took focus');
      }
      maskExam('Assessment Focus Paused', 'Close floating windows or overlays and tap below to resume inside fullscreen.');
      return;
    }
    if (isMultiWindowDetected()) {
      if (!initialEntry && examUnlockedOnce) {
        logViolation('blur', 'Android split-screen or resized floating window detected');
      }
      maskExam('Split-Screen / Floating Window Blocked', 'Maximize your browser out of split-screen or floating mode, then tap below to resume.');
      return;
    }
    if (cfg.requireFullscreen && supportsFullscreenApi() && !fullscreenRejectedByBrowser && !document.fullscreenElement) {
      if (!initialEntry && examUnlockedOnce) {
        logViolation('fullscreen_exit', 'Exited fullscreen assessment view');
      }
      maskExam('Fullscreen Mode Required', 'Tap the button below to lock this assessment in Fullscreen Mode before viewing questions.');
      return;
    }
    if (!examUnlockedOnce) {
      examUnlockedOnce = true;
      recordBaselineDimensions();
    }
    closeModal('fsGateModal');
    unmaskExam();
  }

  function openModal(id) {
    var el = document.getElementById(id);
    if (el) el.classList.add('open');
  }

  function closeModal(id) {
    var el = document.getElementById(id);
    if (el) el.classList.remove('open');
  }

  function triggerAutoSubmitOverlay(title, msg, url) {
    submittingOrEnded = true;
    unmaskExam();
    closeModal('fsGateModal');
    closeModal('proctorWarningModal');
    closeModal('confirmSubmitModal');
    closeModal('exitHomeModal');
    var t = document.getElementById('autoSubmitTitle');
    var m = document.getElementById('autoSubmitMsg');
    var l = document.getElementById('autoSubmitLink');
    if (t) t.textContent = title;
    if (m) m.textContent = msg;
    if (l) l.href = url;
    openModal('autoSubmitModal');
    setTimeout(function () { window.location.href = url; }, 1200);
  }

  function showCameraGate(title, msg) {
    var t = document.getElementById('cameraGateTitle');
    var m = document.getElementById('cameraGateMsg');
    if (t && title) t.textContent = title;
    if (m && msg) m.textContent = msg;
    var wrap = document.getElementById('examContentWrap');
    if (wrap) wrap.classList.add('exam-masked');
    openModal('cameraGateModal');
  }

  function waitForVideo(vid) {
    return new Promise(function (resolve) {
      if (vid.videoWidth) { resolve(); return; }
      var done = false;
      vid.addEventListener('loadeddata', function () { if (!done) { done = true; resolve(); } }, { once: true });
      setTimeout(function () { if (!done) { done = true; resolve(); } }, 4000);
    });
  }

  async function initCamera() {
    var vid = document.getElementById('proctorVideo');
    var lbl = document.getElementById('camStateText');
    if (!vid) return;
    cameraReady = false;
    showCameraGate('Camera check', 'Starting your camera. Allow camera access when the browser asks. Questions appear once your photo is taken.');
    if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
      showCameraGate('Camera required', 'This browser cannot use a camera. Use Chrome or Edge on a computer with a webcam.');
      return;
    }
    try {
      if (cameraStream) cameraStream.getTracks().forEach(function (t) { t.stop(); });
      cameraStream = await navigator.mediaDevices.getUserMedia({ video: { width: 320, height: 240 } });
      vid.srcObject = cameraStream;
      cameraStream.getVideoTracks().forEach(function (track) {
        track.addEventListener('ended', function () {
          if (submittingOrEnded) return;
          cameraReady = false;
          if (lbl) lbl.textContent = 'Camera off';
          logViolation('camera_off', 'Camera was switched off or unplugged');
          showCameraGate('Camera stopped', 'Your camera stopped. Questions are hidden until it is back on.');
        });
      });
      await waitForVideo(vid);
      var ok = await captureSnapshot(vid, cfg.needsStartPhoto ? 'start' : 'periodic');
      if (!ok) {
        showCameraGate('Camera check failed', 'Your photo could not be sent. Check the network and try again.');
        return;
      }
      cfg.needsStartPhoto = false;
      cameraReady = true;
      if (lbl) lbl.textContent = 'Camera on';
      closeModal('cameraGateModal');
      clearInterval(snapshotTimer);
      snapshotTimer = setInterval(function () { captureSnapshot(vid, 'periodic'); }, SNAPSHOT_EVERY_MS);
      enforceFullscreenOrFocusGate(true);
    } catch (e) {
      if (lbl) lbl.textContent = 'Camera unavailable';
      showCameraGate('Camera required', 'This test needs your webcam. Allow camera access in the browser (camera icon in the address bar), then press the button below.');
    }
  }

  /** Very dark or flat pictures usually mean the lens is covered. Checked on the device; only the result is sent. */
  function looksBlocked(ctx, w, h) {
    try {
      var data = ctx.getImageData(0, 0, w, h).data;
      var sum = 0, sumSq = 0, n = 0;
      for (var i = 0; i < data.length; i += 16) {
        var y = 0.299 * data[i] + 0.587 * data[i + 1] + 0.114 * data[i + 2];
        sum += y; sumSq += y * y; n++;
      }
      if (!n) return false;
      var mean = sum / n;
      var variance = sumSq / n - mean * mean;
      return mean < 18 || variance < 40;
    } catch (e) {
      return false;
    }
  }

  function captureSnapshot(vid, purpose) {
    return new Promise(function (resolve) {
      if (submittingOrEnded || !vid || !vid.videoWidth) { resolve(false); return; }
      var canvas = document.createElement('canvas');
      canvas.width = 320;
      canvas.height = 240;
      var ctx = canvas.getContext('2d');
      ctx.drawImage(vid, 0, 0, 320, 240);
      if (purpose === 'periodic' && looksBlocked(ctx, 320, 240)) {
        logViolation('camera_blocked', 'Camera picture very dark or blank');
      }
      canvas.toBlob(function (blob) {
        if (!blob) { resolve(false); return; }
        var fd = new FormData();
        fd.append('file', blob, 'snapshot.jpg');
        fd.append('purpose', purpose || 'periodic');
        fetch('/delivery/attempts/' + cfg.attemptId + '/snapshot', {
          method: 'POST',
          headers: csrfHeaders(false),
          body: fd
        }).then(function (r) { resolve(r.ok); }).catch(function () { resolve(false); });
      }, 'image/jpeg', 0.7);
    });
  }

  function applyDisplayLanguage() {
    var mrBlocks = document.querySelectorAll('.stem-mr, .opt-mr-text');
    mrBlocks.forEach(function (el) {
      el.style.fontWeight = '700';
      el.style.color = '#0f172a';
    });
  }

  function setupReviewMarkButton() {
    var markBtn = document.getElementById('btnMarkReview');
    if (!markBtn) return;
    var key = 'mm_review_marks_' + cfg.attemptId;
    var marks = [];
    try { marks = JSON.parse(sessionStorage.getItem(key) || '[]'); } catch (e) { marks = []; }

    function paintPaletteMarks() {
      document.querySelectorAll('.pal-btn[data-target-pos]').forEach(function (a) {
        var pos = Number(a.getAttribute('data-target-pos'));
        if (marks.indexOf(pos) >= 0) {
          a.classList.add('marked-review');
        } else {
          a.classList.remove('marked-review');
        }
      });
      var isMarked = marks.indexOf(Number(cfg.currentPos)) >= 0;
      markBtn.textContent = isMarked ? 'Marked for Review (Clear)' : 'Mark for Review';
      markBtn.className = isMarked ? 'btn btn-warning btn-sm' : 'btn btn-outline btn-sm';
    }

    paintPaletteMarks();
    markBtn.addEventListener('click', function () {
      var pos = Number(cfg.currentPos);
      var idx = marks.indexOf(pos);
      if (idx >= 0) {
        marks.splice(idx, 1);
      } else {
        marks.push(pos);
        sendBehaviorEvent('mark_review', String(pos), false);
      }
      try { sessionStorage.setItem(key, JSON.stringify(marks)); } catch (e) {}
      paintPaletteMarks();
    });
  }

  async function uploadAudioBlob(blob, filename) {
    var statusEl = document.getElementById('audioUploadStatus');
    if (statusEl) statusEl.textContent = 'Uploading audio response...';
    var fd = new FormData();
    fd.append('file', blob, filename);
    try {
      var resp = await fetch('/delivery/attempts/' + cfg.attemptId + '/items/' + cfg.currentPos + '/audio', {
        method: 'POST',
        headers: csrfHeaders(false),
        body: fd
      });
      var data = await resp.json();
      if (!resp.ok || !data.ok) {
        if (statusEl) statusEl.textContent = 'Audio upload failed: ' + (data.error || resp.status);
        return;
      }
      hasAudioMedia = true;
      updateLiveAnsweredCounter(true);
      var player = document.getElementById('audioResponsePlayer');
      if (player) {
        player.src = data.url;
        player.style.display = 'block';
        player.load();
      }
      if (statusEl) statusEl.textContent = 'Audio response saved to attempt.';
    } catch (e) {
      if (statusEl) statusEl.textContent = 'Audio upload error: ' + e.message;
    }
  }

  function setupAudioControls() {
    var btnRecord = document.getElementById('btnAudioRecord');
    var btnStop = document.getElementById('btnAudioStop');
    var fileInput = document.getElementById('audioFileInput');
    var statusEl = document.getElementById('audioUploadStatus');
    if (!btnRecord && !fileInput) return;

    if (btnRecord) {
      btnRecord.addEventListener('click', async function () {
        if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia || typeof MediaRecorder === 'undefined') {
          if (statusEl) statusEl.textContent = 'Microphone recording unavailable; use the audio file upload below.';
          return;
        }
        try {
          var stream = await navigator.mediaDevices.getUserMedia({ audio: true });
          audioChunks = [];
          mediaRecorder = new MediaRecorder(stream);
          mediaRecorder.ondataavailable = function (ev) { if (ev.data && ev.data.size > 0) audioChunks.push(ev.data); };
          mediaRecorder.onstop = function () {
            stream.getTracks().forEach(function (t) { t.stop(); });
            var blob = new Blob(audioChunks, { type: mediaRecorder.mimeType || 'audio/webm' });
            uploadAudioBlob(blob, 'oral-response.webm');
          };
          mediaRecorder.start();
          btnRecord.disabled = true;
          if (btnStop) btnStop.disabled = false;
          if (statusEl) statusEl.textContent = 'Recording in progress... Click Stop & Save when finished.';
        } catch (e) {
          if (statusEl) statusEl.textContent = 'Microphone permission denied; upload an audio file instead.';
        }
      });
    }

    if (btnStop) {
      btnStop.addEventListener('click', function () {
        if (mediaRecorder && mediaRecorder.state === 'recording') {
          mediaRecorder.stop();
        }
        if (btnRecord) btnRecord.disabled = false;
        btnStop.disabled = true;
      });
    }

    if (fileInput) {
      fileInput.addEventListener('change', function () {
        if (fileInput.files && fileInput.files[0]) {
          uploadAudioBlob(fileInput.files[0], fileInput.files[0].name || 'oral-upload.webm');
        }
      });
    }
  }

  function bindQuestionUi() {
    if (cfg.renderMode === 'SEQUENCE' && cfg.savedSelected) {
      var container = document.getElementById('sequenceContainer');
      if (container) {
        var ids = cfg.savedSelected.split(',').map(function (s) { return s.trim(); }).filter(Boolean);
        var rows = Array.from(container.querySelectorAll('.seq-row'));
        ids.forEach(function (id) {
          var match = rows.find(function (r) { return r.getAttribute('data-opt-id') === id; });
          if (match) container.appendChild(match);
        });
        renumberSeq();
      }
    }

    if (cfg.renderMode === 'MATCH' && cfg.savedText) {
      var map = {};
      cfg.savedText.split('||').forEach(function (p) {
        var eq = p.indexOf('=');
        if (eq > 0) map[p.substring(0, eq).trim()] = p.substring(eq + 1).trim();
      });
      document.querySelectorAll('.match-row').forEach(function (row) {
        var oid = row.getAttribute('data-opt-id');
        var sel = row.querySelector('.match-select');
        if (sel && map[oid]) sel.value = map[oid];
      });
    }

    applyDisplayLanguage();

    document.querySelectorAll('#examShell [data-target-pos]').forEach(function (btn) {
      btn.addEventListener('click', function (e) {
        e.preventDefault();
        navigateToPos(btn.getAttribute('data-target-pos'));
      });
    });

    document.querySelectorAll('input[name="optRadio"], input[name="optCheck"], .match-select').forEach(function (el) {
      el.addEventListener('change', handleOptionChange);
    });

    var txtInput = document.getElementById('answeredTextInput');
    if (txtInput) {
      txtInput.addEventListener('input', debouncedTextSave);
    }

    document.querySelectorAll('[data-seq-dir]').forEach(function (btn) {
      btn.addEventListener('click', function () {
        moveSeq(btn, parseInt(btn.getAttribute('data-seq-dir'), 10));
      });
    });

    var btnFs = document.getElementById('btnFullscreen');
    if (btnFs) btnFs.addEventListener('click', async function () {
      await enterExamFullscreen();
      enforceFullscreenOrFocusGate(false);
    });

    var btnExitHome = document.getElementById('btnExitHome');
    if (btnExitHome) btnExitHome.addEventListener('click', function () { openModal('exitHomeModal'); });

    var btnOpenSubmit = document.getElementById('btnOpenSubmitModal');
    if (btnOpenSubmit) btnOpenSubmit.addEventListener('click', function () {
      var ansText = (document.getElementById('answeredBadge') || {}).textContent || '';
      var m = ansText.match(/Answered:\s*(\d+)/);
      var modalEl = document.getElementById('modalAnsweredCount');
      if (m && modalEl) modalEl.textContent = m[1];
      fillReviewLists();
      openModal('confirmSubmitModal');
    });

    setupReviewMarkButton();
    setupAudioControls();
    setupExamHallTools();
  }

  // ---- Phase 5: exam-hall tools (language view, text size, review list, keyboard) ----

  function setupExamHallTools() {
    var shell = document.getElementById('examShell');
    if (!shell) return;
    var current = shell.classList.contains('lang-mr') ? 'MR' : (shell.classList.contains('lang-both') ? 'BOTH' : 'EN');
    paintLangButtons(current);
    document.querySelectorAll('[data-lang-choice]').forEach(function (btn) {
      btn.addEventListener('click', function () { setDisplayLang(btn.getAttribute('data-lang-choice')); });
    });
    applyFontStep(0);
    document.querySelectorAll('[data-font-step]').forEach(function (btn) {
      btn.addEventListener('click', function () { applyFontStep(Number(btn.getAttribute('data-font-step'))); });
    });
  }

  function paintLangButtons(lang) {
    document.querySelectorAll('[data-lang-choice]').forEach(function (b) {
      b.classList.toggle('active', b.getAttribute('data-lang-choice') === lang);
    });
  }

  function setDisplayLang(lang) {
    var shell = document.getElementById('examShell');
    if (!shell) return;
    shell.classList.remove('lang-en', 'lang-mr', 'lang-both');
    shell.classList.add(lang === 'MR' ? 'lang-mr' : (lang === 'BOTH' ? 'lang-both' : 'lang-en'));
    paintLangButtons(lang);
    var params = new URLSearchParams();
    params.set('lang', lang);
    fetch('/delivery/attempts/' + cfg.attemptId + '/lang', {
      method: 'POST', headers: csrfHeaders(true), body: params.toString()
    }).catch(function () {});
  }

  function applyFontStep(step) {
    var key = 'mm_font_' + cfg.attemptId;
    var level = 0;
    try { level = Number(sessionStorage.getItem(key) || '0'); } catch (e) { level = 0; }
    level = Math.max(0, Math.min(2, level + step));
    try { sessionStorage.setItem(key, String(level)); } catch (e) {}
    var shell = document.getElementById('examShell');
    if (!shell) return;
    shell.classList.remove('font-lg', 'font-xl');
    if (level === 1) shell.classList.add('font-lg');
    if (level === 2) shell.classList.add('font-xl');
  }

  function reviewChip(pos) {
    var canJump = cfg.allowBack || Number(pos) >= Number(cfg.currentPos);
    var el = document.createElement(canJump ? 'a' : 'span');
    el.className = 'pal-btn';
    el.textContent = String(pos);
    if (canJump) {
      el.href = '#';
      el.addEventListener('click', function (e) {
        e.preventDefault();
        closeModal('confirmSubmitModal');
        navigateToPos(String(pos));
      });
    }
    return el;
  }

  function fillReviewLists() {
    var unanswered = [];
    document.querySelectorAll('.palette-bar .pal-btn').forEach(function (b) {
      var pos = Number(b.getAttribute('data-target-pos') || b.textContent);
      if (!pos) return;
      var isCurrent = b.classList.contains('current');
      var answered = b.classList.contains('answered') || (isCurrent && currentWasAnsweredNow());
      if (!answered && unanswered.indexOf(pos) < 0) unanswered.push(pos);
    });
    var marks = [];
    try { marks = JSON.parse(sessionStorage.getItem('mm_review_marks_' + cfg.attemptId) || '[]'); } catch (e) { marks = []; }
    var uWrap = document.getElementById('reviewUnansweredWrap');
    var uList = document.getElementById('reviewUnansweredList');
    var mWrap = document.getElementById('reviewMarkedWrap');
    var mList = document.getElementById('reviewMarkedList');
    if (uList) { uList.innerHTML = ''; unanswered.sort(function (a, b) { return a - b; }).forEach(function (p) { uList.appendChild(reviewChip(p)); }); }
    if (mList) { mList.innerHTML = ''; marks.sort(function (a, b) { return a - b; }).forEach(function (p) { mList.appendChild(reviewChip(p)); }); }
    if (uWrap) uWrap.style.display = unanswered.length ? 'block' : 'none';
    if (mWrap) mWrap.style.display = marks.length ? 'block' : 'none';
  }

  function currentWasAnsweredNow() {
    var res = gatherResponse();
    return Boolean((res.selectedOptions && res.selectedOptions.trim()) || (res.answeredText && res.answeredText.trim()) || hasAudioMedia);
  }

  function handleExamKeys(e) {
    if (submittingOrEnded || navigating || e.ctrlKey || e.metaKey || e.altKey) return;
    var tag = (e.target && e.target.tagName) || '';
    if (tag === 'INPUT' && (e.target.type === 'text' || e.target.type === 'number') || tag === 'TEXTAREA' || tag === 'SELECT') return;
    if (document.querySelector('.psu-modal-backdrop.open')) return;
    var key = e.key;
    if (/^[1-9]$/.test(key)) {
      var inputs = document.querySelectorAll('#responseArea input[name="optRadio"], #responseArea input[name="optCheck"]');
      var idx = Number(key) - 1;
      if (inputs[idx]) {
        e.preventDefault();
        if (inputs[idx].type === 'radio') inputs[idx].checked = true; else inputs[idx].checked = !inputs[idx].checked;
        inputs[idx].dispatchEvent(new Event('change', { bubbles: true }));
      }
      return;
    }
    var lower = key.toLowerCase();
    if (lower === 'n' || key === 'ArrowRight') {
      if (Number(cfg.currentPos) < Number(cfg.totalItems)) { e.preventDefault(); navigateToPos(String(Number(cfg.currentPos) + 1)); }
    } else if ((lower === 'p' || key === 'ArrowLeft') && cfg.allowBack) {
      if (Number(cfg.currentPos) > 1) { e.preventDefault(); navigateToPos(String(Number(cfg.currentPos) - 1)); }
    } else if (lower === 'm') {
      var mb = document.getElementById('btnMarkReview');
      if (mb) { e.preventDefault(); mb.click(); }
    }
  }

  async function restoreFullscreenAndResume(modalToClose) {
    if (cfg.requireFullscreen && supportsFullscreenApi()) {
      var fsOk = await enterExamFullscreen();
      if (!fsOk && !document.fullscreenElement) {
        if (!fullscreenRejectedByBrowser) {
          fullscreenRejectedByBrowser = true;
          sendBehaviorEvent('fullscreen_restricted', 'browser_or_webview_blocked_fullscreen', false);
        }
      } else if (document.fullscreenElement) {
        fullscreenRejectedByBrowser = false;
      }
    }
    setTimeout(function () {
      if (document.hidden || !document.hasFocus()) {
        maskExam('Focus Still Inactive', 'Tap inside the exam screen and close any floating apps to resume.');
        return;
      }
      if (isMultiWindowDetected()) {
        maskExam('Split-Screen / Floating Window Active', 'Exit split-screen or close floating windows and tap below.');
        return;
      }
      if (cfg.requireFullscreen && supportsFullscreenApi() && !fullscreenRejectedByBrowser && !document.fullscreenElement) {
        maskExam('Fullscreen Required', 'Allow Fullscreen Mode to unlock and continue your exam.');
        return;
      }
      examUnlockedOnce = true;
      recordBaselineDimensions();
      if (modalToClose) closeModal(modalToClose);
      closeModal('fsGateModal');
      unmaskExam();
    }, 180);
  }

  document.addEventListener('DOMContentLoaded', function () {
    loadConfig();
    bindQuestionUi();
    document.addEventListener('keydown', handleExamKeys);

    var btnEnterFsGate = document.getElementById('btnEnterFsGate');
    if (btnEnterFsGate) btnEnterFsGate.addEventListener('click', function () {
      restoreFullscreenAndResume('fsGateModal');
    });

    var btnDismissProctor = document.getElementById('btnDismissProctorModal');
    if (btnDismissProctor) btnDismissProctor.addEventListener('click', function () {
      restoreFullscreenAndResume('proctorWarningModal');
    });

    var btnConfirmSubmit = document.getElementById('btnConfirmFinalSubmit');
    if (btnConfirmSubmit) btnConfirmSubmit.addEventListener('click', function () { executeFinalSubmit(false); });

    var btnSaveExit = document.getElementById('btnSaveExitHome');
    if (btnSaveExit) btnSaveExit.addEventListener('click', saveAndExitHome);

    document.querySelectorAll('[data-close-modal]').forEach(function (btn) {
      btn.addEventListener('click', function () {
        closeModal(btn.getAttribute('data-close-modal'));
      });
    });

    ['mousemove', 'keydown', 'click', 'touchstart'].forEach(function (evName) {
      document.addEventListener(evName, function () { lastActivityMs = Date.now(); });
    });

    document.addEventListener('visibilitychange', function () {
      if (document.hidden && examUnlockedOnce && !cfg.isPractice && !submittingOrEnded && !navigating) {
        logViolation('tab_hidden', 'Browser tab hidden or app switched');
      }
    });

    window.addEventListener('blur', function () {
      if (!examUnlockedOnce || cfg.isPractice || submittingOrEnded || navigating) return;
      clearTimeout(blurCheckTimer);
      blurCheckTimer = setTimeout(function () {
        if (!document.hasFocus() && examUnlockedOnce && !submittingOrEnded && !navigating) {
          logViolation('blur', 'Window lost focus (floating app, sidebar, or app switcher opened)');
        }
      }, 150);
    });

    document.addEventListener('fullscreenchange', function () {
      if (cfg.requireFullscreen && !document.fullscreenElement && !submittingOrEnded && !navigating && examUnlockedOnce && !fullscreenRejectedByBrowser) {
        logViolation('fullscreen_exit', 'Exited fullscreen assessment view');
      } else if (document.fullscreenElement) {
        fullscreenRejectedByBrowser = false;
        recordBaselineDimensions();
      }
    });

    window.addEventListener('resize', function () {
      if (!cfg.isPractice && examUnlockedOnce && isMultiWindowDetected()) {
        logViolation('blur', 'Window resized into split-screen or floating view');
      }
    });

    // Continuous watchdog catches floating-window overlays (e.g. Gemini floating bar) even when visibilityState stays visible
    if (!cfg.isPractice) {
      setInterval(function () {
        if (submittingOrEnded || navigating || !examUnlockedOnce) return;
        if (!document.hasFocus()) {
          logViolation('blur', 'Focus lost to floating window or external app');
        } else if (isMultiWindowDetected()) {
          logViolation('blur', 'Split-screen or floating browser window active');
        } else if (cfg.requireFullscreen && supportsFullscreenApi() && !fullscreenRejectedByBrowser && !document.fullscreenElement) {
          logViolation('fullscreen_exit', 'Fullscreen mode exited');
        }
      }, 650);
    }

    document.addEventListener('contextmenu', function (e) { if (!cfg.isPractice) e.preventDefault(); });
    document.addEventListener('copy', function (e) {
      if (!cfg.isPractice) {
        logViolation('copy', 'Copy blocked/detected');
        if (!isSoftKeyboardActive()) e.preventDefault();
      }
    });
    document.addEventListener('paste', function (e) {
      if (!cfg.isPractice) {
        logViolation('paste', 'Paste blocked/detected');
        if (!isSoftKeyboardActive()) e.preventDefault();
      }
    });

    startClock();
    startHeartbeat();
    var btnRetryCam = document.getElementById('btnRetryCamera');
    if (btnRetryCam) btnRetryCam.addEventListener('click', function () { initCamera(); });
    if (cfg.requireCamera && !cfg.isPractice) initCamera();
    if (cfg.pausedSeconds > 0) startPause(cfg.pausedSeconds, null);

    // Try automatic fullscreen immediately; if browser blocks auto-fullscreen on redirect, keep content masked behind 1-tap gate
    if (cfg.requireFullscreen && !cfg.isPractice) {
      enterExamFullscreen().finally(function () {
        setTimeout(function () { enforceFullscreenOrFocusGate(true); }, 150);
      });
    } else {
      examUnlockedOnce = true;
      recordBaselineDimensions();
    }
  });
})();
