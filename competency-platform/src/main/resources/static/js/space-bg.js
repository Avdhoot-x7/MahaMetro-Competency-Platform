'use strict';
/*
 * Animated outer-space background shared by the organisation view and the question bank explorer.
 * One canvas: three depth layers of twinkling stars with mouse / pan parallax, a slowly drifting nebula,
 * and an occasional shooting star. Pauses when the tab is hidden; draws a still frame for reduced motion.
 * Other scripts can move the parallax with: window.dispatchEvent(new CustomEvent('space:pan', {detail: {x: px}}))
 */
(function () {
  var reduce = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;

  function start(canvas) {
    var ctx = canvas.getContext('2d');
    var dpr = Math.min(window.devicePixelRatio || 1, 1.5);
    var w = 0, h = 0, stars = [], nebula = null, shooting = null, nextShot = 3000;
    var mouseX = 0, mouseY = 0, curX = 0, curY = 0, panX = 0, curPan = 0, last = 0, t = 0, running = true;
    var LAYERS = [{ depth: 0.15, size: 0.7, count: 0.55 }, { depth: 0.4, size: 1.1, count: 0.3 }, { depth: 0.9, size: 1.7, count: 0.15 }];
    var TINTS = ['255,255,255', '200,225,255', '255,236,210', '190,210,255'];

    function resize() {
      // The canvas is fixed to the window, so the stars cover the screen however far the page scrolls.
      w = Math.max(1, window.innerWidth); h = Math.max(1, window.innerHeight);
      canvas.width = Math.round(w * dpr); canvas.height = Math.round(h * dpr);
      canvas.style.width = w + 'px'; canvas.style.height = h + 'px';
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      var total = Math.min(900, Math.round(w * h / 1700));
      stars = [];
      LAYERS.forEach(function (L, li) {
        for (var i = 0; i < total * L.count; i++) {
          stars.push({ x: Math.random() * (w + 400) - 200, y: Math.random() * h, layer: li, r: (Math.random() * 0.8 + 0.4) * L.size,
            tw: Math.random() * Math.PI * 2, sp: 0.5 + Math.random() * 1.8, tint: TINTS[(Math.random() * TINTS.length) | 0] });
        }
      });
      buildNebula();
    }

    function buildNebula() {
      nebula = document.createElement('canvas');
      nebula.width = Math.round(w * 0.5); nebula.height = Math.round(h * 0.5);
      var n = nebula.getContext('2d');
      var clouds = [[0.78, 0.12, 0.55, '56,189,248', 0.20], [0.1, 0.85, 0.6, '139,92,246', 0.22], [0.45, 0.45, 0.45, '30,64,175', 0.25],
        [0.95, 0.7, 0.35, '236,72,153', 0.10], [0.25, 0.2, 0.3, '14,165,233', 0.10]];
      clouds.forEach(function (c) {
        var g = n.createRadialGradient(c[0] * nebula.width, c[1] * nebula.height, 0, c[0] * nebula.width, c[1] * nebula.height, c[2] * nebula.width);
        g.addColorStop(0, 'rgba(' + c[3] + ',' + c[4] + ')');
        g.addColorStop(1, 'rgba(' + c[3] + ',0)');
        n.fillStyle = g; n.fillRect(0, 0, nebula.width, nebula.height);
      });
    }

    function shoot() {
      var fromLeft = Math.random() < 0.5;
      shooting = { x: fromLeft ? Math.random() * w * 0.5 : w * 0.5 + Math.random() * w * 0.5, y: Math.random() * h * 0.4,
        vx: (fromLeft ? 1 : -1) * (6 + Math.random() * 4), vy: 2.5 + Math.random() * 2, life: 0, max: 55 };
    }

    function frame(now) {
      if (!running) return;
      var dt = last ? Math.min(50, now - last) : 16; last = now; t += dt / 1000;
      curX += (mouseX - curX) * 0.04; curY += (mouseY - curY) * 0.04; curPan += (panX - curPan) * 0.08;
      ctx.clearRect(0, 0, w, h);

      // nebula drifts very slowly
      if (nebula) {
        ctx.globalAlpha = 1;
        var nx = Math.sin(t * 0.03) * 30 - curX * 8 - curPan * 0.03, ny = Math.cos(t * 0.025) * 20 - curY * 8;
        ctx.drawImage(nebula, nx - 40, ny - 40, w + 80, h + 80);
      }

      for (var i = 0; i < stars.length; i++) {
        var s = stars[i], L = LAYERS[s.layer];
        var x = s.x - curX * 30 * L.depth - curPan * L.depth * 0.25;
        var y = s.y - curY * 20 * L.depth;
        x = ((x % (w + 400)) + (w + 400)) % (w + 400) - 200;
        var a = 0.45 + 0.55 * Math.abs(Math.sin(t * s.sp + s.tw));
        ctx.fillStyle = 'rgba(' + s.tint + ',' + a.toFixed(3) + ')';
        ctx.beginPath(); ctx.arc(x, y, s.r, 0, 6.283); ctx.fill();
        if (s.r > 1.5 && a > 0.85) { // sparkle on the brightest stars
          ctx.fillStyle = 'rgba(' + s.tint + ',' + ((a - 0.85) * 2).toFixed(3) + ')';
          ctx.fillRect(x - s.r * 3, y - 0.3, s.r * 6, 0.6); ctx.fillRect(x - 0.3, y - s.r * 3, 0.6, s.r * 6);
        }
      }

      nextShot -= dt;
      if (!shooting && nextShot <= 0) { shoot(); nextShot = 5000 + Math.random() * 7000; }
      if (shooting) {
        var p = shooting; p.life++; p.x += p.vx; p.y += p.vy;
        var fade = 1 - p.life / p.max;
        var g = ctx.createLinearGradient(p.x, p.y, p.x - p.vx * 14, p.y - p.vy * 14);
        g.addColorStop(0, 'rgba(255,255,255,' + fade + ')'); g.addColorStop(1, 'rgba(125,211,252,0)');
        ctx.strokeStyle = g; ctx.lineWidth = 1.6; ctx.beginPath(); ctx.moveTo(p.x, p.y); ctx.lineTo(p.x - p.vx * 14, p.y - p.vy * 14); ctx.stroke();
        if (p.life >= p.max) shooting = null;
      }
      if (!reduce) requestAnimationFrame(frame);
    }

    window.addEventListener('resize', resize);
    window.addEventListener('mousemove', function (e) { mouseX = e.clientX / window.innerWidth - 0.5; mouseY = e.clientY / window.innerHeight - 0.5; });
    window.addEventListener('space:pan', function (e) { panX = (e.detail && e.detail.x) || 0; });
    document.addEventListener('visibilitychange', function () {
      running = !document.hidden;
      if (running && !reduce) { last = 0; requestAnimationFrame(frame); }
    });
    resize();
    requestAnimationFrame(frame);
  }

  document.addEventListener('DOMContentLoaded', function () {
    document.querySelectorAll('canvas.space-canvas').forEach(start);
  });
})();
