'use strict';
(function () {
  function csrfHeaders() {
    var h = { 'Content-Type': 'application/x-www-form-urlencoded' };
    var t = document.querySelector('meta[name="_csrf"]');
    var n = document.querySelector('meta[name="_csrf_header"]');
    if (t && n && t.content) h[n.content] = t.content;
    return h;
  }

  function showTab(name) {
    document.querySelectorAll('.auth-tab').forEach(function (b) {
      b.classList.toggle('active', b.getAttribute('data-auth-tab') === name);
    });
    document.querySelectorAll('.auth-pane').forEach(function (p) {
      p.hidden = p.getAttribute('data-auth-pane') !== name;
    });
  }

  var verified = { email: false, mobile: false };
  var verifiedValue = { email: '', mobile: '' };

  function inputFor(ch) { return document.getElementById(ch === 'email' ? 'regEmail' : 'regMobile'); }

  function setStatus(ch, text, kind) {
    var el = document.querySelector('[data-otp-status="' + ch + '"]');
    if (!el) return;
    el.textContent = text || '';
    el.className = 'otp-status' + (kind ? ' ' + kind : '');
  }

  function refreshSubmit() {
    var btn = document.getElementById('registerSubmit');
    if (!btn) return;
    var needE = btn.getAttribute('data-need-email') === 'true';
    var needM = btn.getAttribute('data-need-mobile') === 'true';
    btn.disabled = (needE && !verified.email) || (needM && !verified.mobile);
  }

  async function sendCode(ch, btn) {
    var inp = inputFor(ch);
    if (!inp || !inp.value.trim()) { setStatus(ch, ch === 'email' ? 'Enter your email address first.' : 'Enter your mobile number first.', 'bad'); return; }
    btn.disabled = true;
    setStatus(ch, 'Sending...', '');
    try {
      var body = new URLSearchParams({ channel: ch, target: inp.value.trim() });
      var r = await fetch('/access-requests/otp/send', { method: 'POST', headers: csrfHeaders(), body: body.toString() });
      var data = await r.json();
      if (data.ok) {
        document.querySelector('[data-otp-box="' + ch + '"]').hidden = false;
        var msg = data.message + (data.devCode ? ' Code: ' + data.devCode : '');
        setStatus(ch, msg, 'good');
        var codeInp = document.querySelector('[data-otp-code="' + ch + '"]');
        if (codeInp) codeInp.focus();
        var left = 45;
        btn.textContent = 'Resend in ' + left + 's';
        var t = setInterval(function () {
          left--;
          if (left <= 0) { clearInterval(t); btn.disabled = false; btn.textContent = 'Resend code'; }
          else btn.textContent = 'Resend in ' + left + 's';
        }, 1000);
      } else {
        setStatus(ch, data.message || 'Could not send the code.', 'bad');
        btn.disabled = false;
      }
    } catch (e) {
      setStatus(ch, 'Network problem. Please try again.', 'bad');
      btn.disabled = false;
    }
  }

  async function verifyCode(ch, btn) {
    var inp = inputFor(ch);
    var codeInp = document.querySelector('[data-otp-code="' + ch + '"]');
    if (!codeInp || !/^\d{6}$/.test(codeInp.value.trim())) { setStatus(ch, 'Enter the 6-digit code.', 'bad'); return; }
    btn.disabled = true;
    try {
      var body = new URLSearchParams({ channel: ch, target: inp.value.trim(), code: codeInp.value.trim() });
      var r = await fetch('/access-requests/otp/verify', { method: 'POST', headers: csrfHeaders(), body: body.toString() });
      var data = await r.json();
      if (data.ok) {
        verified[ch] = true;
        verifiedValue[ch] = inp.value.trim();
        document.querySelector('[data-otp-box="' + ch + '"]').hidden = true;
        var sendBtn = document.querySelector('[data-otp-send="' + ch + '"]');
        if (sendBtn) sendBtn.hidden = true;
        inp.readOnly = true;
        inp.classList.add('verified');
        setStatus(ch, (ch === 'email' ? 'Email' : 'Mobile number') + ' verified.', 'good');
      } else {
        setStatus(ch, data.message || 'That code is not right.', 'bad');
      }
    } catch (e) {
      setStatus(ch, 'Network problem. Please try again.', 'bad');
    }
    btn.disabled = false;
    refreshSubmit();
  }

  document.addEventListener('DOMContentLoaded', function () {
    document.querySelectorAll('[data-auth-tab]').forEach(function (el) {
      el.addEventListener('click', function (e) { e.preventDefault(); showTab(el.getAttribute('data-auth-tab')); });
    });
    var active = document.querySelector('.auth-tab.active');
    showTab(active ? active.getAttribute('data-auth-tab') : 'signin');

    document.querySelectorAll('[data-demo-emp]').forEach(function (btn) {
      btn.addEventListener('click', function () {
        document.getElementById('username').value = btn.getAttribute('data-demo-emp') || '';
        document.getElementById('password').value = btn.getAttribute('data-demo-pass') || '';
        document.getElementById('username').focus();
      });
    });

    document.querySelectorAll('[data-otp-send]').forEach(function (btn) {
      btn.addEventListener('click', function () { sendCode(btn.getAttribute('data-otp-send'), btn); });
    });
    document.querySelectorAll('[data-otp-verify]').forEach(function (btn) {
      btn.addEventListener('click', function () { verifyCode(btn.getAttribute('data-otp-verify'), btn); });
    });
    document.querySelectorAll('[data-otp-code]').forEach(function (inp) {
      inp.addEventListener('keydown', function (e) {
        if (e.key === 'Enter') { e.preventDefault(); verifyCode(inp.getAttribute('data-otp-code'), document.querySelector('[data-otp-verify="' + inp.getAttribute('data-otp-code') + '"]')); }
      });
    });
    refreshSubmit();
  });
})();
