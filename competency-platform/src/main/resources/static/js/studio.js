'use strict';
(function () {
  var cfg = {};
  function loadConfig() {
    var form = document.getElementById('studioGenForm');
    if (form) {
      cfg.urlTestKey = form.getAttribute('data-url-test-key') || '/questions/api-keys/test';
      cfg.urlPreviewStudio = form.getAttribute('data-url-preview-studio') || '/questions/studio/preview';
    }
    var el = document.getElementById('studio-config');
    if (el) {
      try { Object.assign(cfg, JSON.parse(el.textContent || '{}')); } catch (e) {}
    }
  }

  function getCsrfHeaders() {
    var h = { 'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8' };
    var tokenEl = document.querySelector('meta[name="_csrf"]');
    var headerEl = document.querySelector('meta[name="_csrf_header"]');
    if (tokenEl && headerEl && tokenEl.content && headerEl.content) {
      h[headerEl.content] = tokenEl.content;
    }
    return h;
  }

  function syncVaultDefaults() {
    var sel = document.getElementById('vaultProvider');
    if (!sel) return;
    var opt = sel.options[sel.selectedIndex];
    if (opt) {
      var m = document.getElementById('vaultModel');
      var ep = document.getElementById('vaultEndpoint');
      if (m) m.placeholder = opt.getAttribute('data-model') || '';
      if (ep) ep.placeholder = opt.getAttribute('data-endpoint') || 'Default';
    }
  }

  function syncGenDefaults() {
    var sel = document.getElementById('genProvider');
    if (!sel) return;
    var opt = sel.options[sel.selectedIndex];
    if (opt) {
      var savedModel = opt.getAttribute('data-savedmodel');
      var defModel = opt.getAttribute('data-model');
      var m = document.getElementById('genModel');
      var ep = document.getElementById('genEndpoint');
      if (m) m.placeholder = savedModel || defModel || '';
      if (ep) ep.placeholder = opt.getAttribute('data-endpoint') || 'Default';
    }
  }

  function calibrateTimeForDod() {
    var dodEl = document.getElementById('genDod');
    var timeEl = document.getElementById('genTime');
    if (!dodEl || !timeEl) return;
    var dod = parseInt(dodEl.value || '4', 10);
    var times = { 1: 45, 2: 60, 3: 85, 4: 110, 5: 150 };
    timeEl.value = times[dod] || 90;
  }

  function updateGenerateGate() {
    var approvedInput = document.getElementById('previewApprovedInput');
    var bypassBox = document.getElementById('bypassPreviewBox');
    var genBtn = document.getElementById('btnGenerate');
    var gateHint = document.getElementById('previewGateHint');
    var previewOk = approvedInput && approvedInput.value === 'true';
    var bypassed = bypassBox && bypassBox.checked;
    var unlocked = previewOk || bypassed;
    if (genBtn) {
      genBtn.disabled = !unlocked;
      genBtn.title = unlocked ? 'Ready to generate batch' : 'Complete Step 1 Preview or tick Bypass Preview first';
    }
    if (gateHint) {
      gateHint.textContent = previewOk
        ? 'Preview Approved — ready for batch generation.'
        : (bypassed ? 'Preview bypassed — ready for direct generation.' : 'Preview Required: run Step 1 Preview first (or check Bypass Preview).');
      gateHint.style.color = unlocked ? '#166534' : '#b45309';
    }
  }

  function invalidatePreviewOnConfigChange() {
    var approvedInput = document.getElementById('previewApprovedInput');
    if (approvedInput) approvedInput.value = 'false';
    updateGenerateGate();
  }

  function escapeHtml(str) {
    return String(str == null ? '' : str).replace(/[&<>"']/g, function (ch) {
      return ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[ch];
    });
  }

  async function testKey(mode, triggerBtn) {
    var provider = document.getElementById(mode === 'vault' ? 'vaultProvider' : 'genProvider').value;
    var apiKey = document.getElementById(mode === 'vault' ? 'vaultApiKey' : 'genApiKey').value;
    var model = document.getElementById(mode === 'vault' ? 'vaultModel' : 'genModel').value;
    var endpoint = document.getElementById(mode === 'vault' ? 'vaultEndpoint' : 'genEndpoint').value;
    var resBox = document.getElementById(mode === 'vault' ? 'vaultTestResult' : 'genTestResult');

    if (triggerBtn) triggerBtn.disabled = true;
    resBox.style.display = 'block';
    resBox.style.background = '#eff6ff';
    resBox.style.color = '#0369a1';
    resBox.textContent = 'Testing live connection to ' + provider + '...';

    var params = new URLSearchParams();
    params.set('provider', provider);
    params.set('apiKey', apiKey);
    params.set('modelName', model);
    params.set('customEndpoint', endpoint);

    try {
      var resp = await fetch(cfg.urlTestKey || '/questions/api-keys/test', {
        method: 'POST',
        headers: getCsrfHeaders(),
        body: params.toString()
      });
      var ct = resp.headers.get('content-type') || '';
      if (!resp.ok || !ct.includes('application/json')) {
        throw new Error('HTTP ' + resp.status);
      }
      var data = await resp.json();
      resBox.style.background = data.ok ? '#ecfdf5' : '#fef2f2';
      resBox.style.color = data.ok ? '#166534' : '#991b1b';
      resBox.textContent = (data.ok ? 'OK: ' : 'FAILED: ') + (data.message || 'Checked');
    } catch (e) {
      resBox.style.background = '#fef2f2';
      resBox.style.color = '#991b1b';
      resBox.textContent = 'Request failed: ' + e.message;
    } finally {
      if (triggerBtn) triggerBtn.disabled = false;
    }
  }

  async function runPreview() {
    var panel = document.getElementById('previewPanel');
    var errBox = document.getElementById('previewError');
    var cardsBox = document.getElementById('previewCards');
    var metaBox = document.getElementById('previewMeta');
    var btn = document.getElementById('btnPreview');
    var regenBtn = document.getElementById('btnRegenPreview');
    var approvedInput = document.getElementById('previewApprovedInput');

    panel.style.display = 'block';
    errBox.style.display = 'none';
    cardsBox.innerHTML = '<div style="padding:14px; text-align:center; color:#0369a1;">Synthesizing high-rigor bilingual preview samples with selected engine, resources, and Weakness Loop...</div>';
    if (btn) btn.disabled = true;
    if (regenBtn) regenBtn.disabled = true;

    var form = document.getElementById('studioGenForm');
    var fd = new FormData(form);
    var params = new URLSearchParams();
    for (var pair of fd.entries()) {
      params.append(pair[0], pair[1]);
    }
    var wkBox = document.getElementById('genWeakness');
    if (wkBox && !wkBox.checked) {
      params.set('includeWeaknessLoop', 'false');
    }

    try {
      var resp = await fetch(cfg.urlPreviewStudio || '/questions/studio/preview', {
        method: 'POST',
        headers: getCsrfHeaders(),
        body: params.toString()
      });
      var ct = resp.headers.get('content-type') || '';
      if (!resp.ok || !ct.includes('application/json')) {
        cardsBox.innerHTML = '';
        errBox.style.display = 'block';
        errBox.textContent = 'Preview request failed (HTTP ' + resp.status + '). Please reload and try again.';
        return;
      }
      var data = await resp.json();
      if (!data.ok) {
        cardsBox.innerHTML = '';
        errBox.style.display = 'block';
        errBox.textContent = data.error || 'Preview generation failed.';
        return;
      }

      if (approvedInput) approvedInput.value = 'true';
      updateGenerateGate();

      metaBox.textContent = 'Engine: ' + data.provider + ' (' + data.model + ') · Weakness Telemetry Applied: ' + (data.weaknessApplied ? 'YES' : 'NO');
      cardsBox.innerHTML = '';
      (data.previews || []).forEach(function (item, idx) {
        var optsHtml = '';
        if (item.answerNumeric !== null && item.answerNumeric !== undefined) {
          optsHtml = '<div style="padding:8px; background:#f0fdf4; border:1px solid #16a34a; border-radius:6px; font-size:12.5px;"><b>Numeric Key:</b> '
            + escapeHtml(item.answerNumeric) + ' (&plusmn;' + escapeHtml(item.numericTolerance != null ? item.numericTolerance : 0) + ')</div>';
        } else if (item.acceptedAnswers) {
          optsHtml = '<div style="padding:8px; background:#f0fdf4; border:1px solid #16a34a; border-radius:6px; font-size:12.5px;"><b>Accepted Keywords:</b> '
            + escapeHtml(item.acceptedAnswers) + '</div>';
        } else {
          optsHtml = (item.options || []).map(function (o, oi) {
            var isSeq = o.seqPosition !== null && o.seqPosition !== undefined;
            var isMatch = Boolean(o.matchEn);
            var boxStyle = o.correct
              ? 'background:#f0fdf4; border:1px solid #16a34a;'
              : 'background:#f8fafc; border:1px solid #cbd5e1;';
            var tag = o.correct
              ? '<span class="badge green">CORRECT</span>'
              : (isSeq ? '<span class="badge blue">STEP ' + escapeHtml(o.seqPosition) + '</span>'
                : (isMatch ? '<span class="badge blue">PAIR</span>' : '<span class="badge">DISTRACTOR</span>'));
            var matchRight = isMatch ? ' &rarr; <b>' + escapeHtml(o.matchEn) + '</b>' : '';
            var misc = o.misconception ? '<div style="font-size:11px; color:#b45309; margin-top:2px;">Trap targeted: ' + escapeHtml(o.misconception) + '</div>' : '';
            var mr = o.textMr ? '<div style="font-size:12px; color:#475569;">' + escapeHtml(o.textMr) + '</div>' : '';
            return '<div style="padding:8px; ' + boxStyle + ' border-radius:6px; font-size:12.5px;"><b>' + (oi + 1) + '.</b> ' + tag + ' ' + escapeHtml(o.textEn) + matchRight + mr + misc + '</div>';
          }).join('');
        }

        var warnHtml = (item.qcWarnings && item.qcWarnings.length)
          ? '<div style="color:#b45309; font-size:12px; margin-top:6px;">QC Notices: ' + escapeHtml(item.qcWarnings.join('; ')) + '</div>' : '';

        var card = document.createElement('div');
        card.style.cssText = 'background:#fff; border:1px solid #cbd5e1; border-radius:8px; padding:14px;';
        card.innerHTML =
          '<div style="display:flex; gap:8px; flex-wrap:wrap; margin-bottom:6px;">' +
            '<span class="badge blue">Preview #' + (idx + 1) + '</span>' +
            '<span class="badge">' + escapeHtml(item.qtype) + '</span>' +
            '<span class="badge amber">DoD ' + escapeHtml(item.targetLevel) + ' · ' + escapeHtml(item.timeSeconds) + 's · ' + escapeHtml(item.bloom) + '</span>' +
          '</div>' +
          '<div style="font-weight:700; font-size:14.5px; margin-bottom:4px;">' + escapeHtml(item.stemEn) + '</div>' +
          '<div style="font-size:13px; color:#475569; margin-bottom:8px;">' + escapeHtml(item.stemMr) + '</div>' +
          '<div style="display:grid; grid-template-columns:repeat(auto-fit,minmax(230px,1fr)); gap:6px; margin-bottom:8px;">' + optsHtml + '</div>' +
          '<div style="font-size:12.5px; background:#f8fafc; padding:8px; border-radius:6px;"><b>Rationale:</b> ' + escapeHtml(item.rationaleEn) + '<br><span style="color:#475569;">' + escapeHtml(item.rationaleMr) + '</span></div>' +
          warnHtml;
        cardsBox.appendChild(card);
      });
      panel.scrollIntoView({ behavior: 'smooth' });
    } catch (e) {
      cardsBox.innerHTML = '';
      errBox.style.display = 'block';
      errBox.textContent = 'Network/server preview error: ' + e.message;
    } finally {
      if (btn) btn.disabled = false;
      if (regenBtn) regenBtn.disabled = false;
    }
  }

  document.addEventListener('DOMContentLoaded', function () {
    loadConfig();
    syncVaultDefaults();
    syncGenDefaults();
    updateGenerateGate();

    var vp = document.getElementById('vaultProvider');
    if (vp) vp.addEventListener('change', syncVaultDefaults);

    var gp = document.getElementById('genProvider');
    if (gp) gp.addEventListener('change', function () { syncGenDefaults(); invalidatePreviewOnConfigChange(); });

    var gd = document.getElementById('genDod');
    if (gd) gd.addEventListener('change', function () { calibrateTimeForDod(); invalidatePreviewOnConfigChange(); });

    ['genCompetency', 'genQtype', 'genSection', 'genResource'].forEach(function (id) {
      var el = document.getElementById(id);
      if (el) el.addEventListener('change', invalidatePreviewOnConfigChange);
    });

    var bypassBox = document.getElementById('bypassPreviewBox');
    if (bypassBox) bypassBox.addEventListener('change', updateGenerateGate);

    document.querySelectorAll('[data-test-key]').forEach(function (btn) {
      btn.addEventListener('click', function () {
        testKey(btn.getAttribute('data-test-key'), btn);
      });
    });

    document.querySelectorAll('[data-select-resource]').forEach(function (btn) {
      btn.addEventListener('click', function () {
        var rSel = document.getElementById('genResource');
        var sSel = document.getElementById('genSection');
        var cSel = document.getElementById('genCompetency');
        var rid = btn.getAttribute('data-rid');
        var sec = btn.getAttribute('data-sec');
        var comp = btn.getAttribute('data-comp');
        if (rSel && rid) rSel.value = String(rid);
        if (sSel && sec) {
          for (var i = 0; i < sSel.options.length; i++) {
            if (sSel.options[i].value === sec) sSel.value = sec;
          }
        }
        if (cSel && comp) cSel.value = comp;
        var form = document.getElementById('studioGenForm');
        if (form) form.scrollIntoView({ behavior: 'smooth' });
      });
    });

    var btnPrev = document.getElementById('btnPreview');
    if (btnPrev) btnPrev.addEventListener('click', runPreview);
    var btnRegen = document.getElementById('btnRegenPreview');
    if (btnRegen) btnRegen.addEventListener('click', runPreview);

    var studioForm = document.getElementById('studioGenForm');
    if (studioForm) {
      studioForm.addEventListener('submit', function () {
        var genBtn = document.getElementById('btnGenerate');
        var approveBtn = document.getElementById('btnApprovePreviewGen');
        if (genBtn) { genBtn.disabled = true; genBtn.textContent = 'Generating Batch...'; }
        if (approveBtn) { approveBtn.disabled = true; }
      });
    }
  });
})();

/* Topic / sub-topic drop-downs follow the chosen sub-competency; "Let AI decide" switches the seconds box off. */
(function () {
  document.addEventListener('DOMContentLoaded', function () {
    var aiTime = document.getElementById('genAiTime'), time = document.getElementById('genTime');
    if (aiTime && time) {
      var sync = function () { time.disabled = aiTime.checked; };
      aiTime.addEventListener('change', sync); sync();
    }
    var sub = document.getElementById('genSub'), topic = document.getElementById('genTopic'), st = document.getElementById('genSubTopic');
    if (!sub || !topic || !st) return;
    var tree = null;
    function fill(sel, items, empty) {
      sel.innerHTML = '';
      var o = document.createElement('option'); o.value = ''; o.textContent = empty; sel.appendChild(o);
      items.forEach(function (it) { var x = document.createElement('option'); x.value = String(it.id); x.textContent = it.code + '  ' + it.name; sel.appendChild(x); });
    }
    function subNode() {
      if (!tree || !sub.value) return null;
      for (var i = 0; i < tree.length; i++) for (var j = 0; j < tree[i].children.length; j++) if (tree[i].children[j].code === sub.value) return tree[i].children[j];
      return null;
    }
    function drawTopics() {
      var s = subNode();
      fill(topic, s ? s.children : [], s ? (s.children.length ? 'No topic' : 'No topics yet') : 'Pick a sub-competency first');
      fill(st, [], 'Pick a topic first');
    }
    topic.addEventListener('change', function () {
      var s = subNode(), t = null;
      (s ? s.children : []).forEach(function (x) { if (String(x.id) === topic.value) t = x; });
      fill(st, t ? t.children : [], t ? (t.children.length ? 'No sub-topic' : 'No sub-topics yet') : 'Pick a topic first');
    });
    sub.addEventListener('change', drawTopics);
    fetch('/questions/explorer/api/tree', { credentials: 'same-origin', headers: { Accept: 'application/json' } })
      .then(function (r) { return r.ok ? r.json() : []; }).then(function (t) { tree = t; drawTopics(); }).catch(function () { });
  });
})();
