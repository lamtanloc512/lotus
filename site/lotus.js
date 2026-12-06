/* A lotus in 3D, drawn in characters like a pencil study: three rings of cupped petals and a seed pod, sampled as
   points with normals, seen from the front, turning on its axis over ripples on the water. It blooms, holds, withers
   and blooms again; as it opens, a wave spreads from its heart over the water. A light fixed in the world shades each petal as the flower turns. Each character cell is depth-tested and drawn
   with a ramp by tone: dense glyphs for light on a dark page, for shade on a light one. It assembles from scattered
   code glyphs and scrambles under the pointer. Still under prefers-reduced-motion; paused off screen. */
(() => {
  "use strict";
  const host = document.querySelector(".lotus-art");
  const canvas = host && host.querySelector("canvas");
  if (!canvas || !canvas.getContext) return;
  const ctx = canvas.getContext("2d");
  const root = document.documentElement;
  const still = matchMedia("(prefers-reduced-motion: reduce)");

  const RAMP = " .,:-=+*#%@";
  const STROKES = " |-\\/";
  const CODE = "{}[]()<>/\\;:=+*#01$&%!?";
  const RINGS = [
    { n: 5, tilt: 0.16, length: 0.86, width: 0.3, base: 0.05, turn: 0 },
    { n: 7, tilt: 0.55, length: 1.0, width: 0.34, base: 0.09, turn: Math.PI / 7 },
    { n: 9, tilt: 1.0, length: 0.98, width: 0.33, base: 0.13, turn: Math.PI / 9 }
  ];
  const SUN = norm([-0.62, 0.72, -0.32]);
  const PITCH = 0.3, K2 = 4.4;
  const BUD = [-0.1, 0.02, 0.14], DELAY = [0.35, 0.15, 0], DROOP = [1.1, 1.05, 0.95], CYCLE = 14;
  const WAVE_AT = 6.2, WAVE_LIFE = 4;
  const KIND = { none: 0, petal: 1, pod: 2, seed: 3, ground: 4, wave: 5 };

  let COLS = 80, ROWS = 37, cw = 8, ch = 14, fs = 13, dpr = 1, dark = false;
  let colors = { fg: "#000", muted: "#888", lotus: "#e9729f", font: "monospace" };
  let seeds = new Float32Array(0), zbuf = new Float32Array(0), tone = new Float32Array(0);
  let kind = new Uint8Array(0), part = new Uint8Array(0), line = new Uint8Array(0);
  let start = performance.now(), life = 1, pointer = null, visible = true, raf = 0, last = 0;

  function norm(v) {
    const l = Math.hypot(v[0], v[1], v[2]) || 1;
    return [v[0] / l, v[1] / l, v[2] / l];
  }

  /* The petal in its own frame: x across, y along, z outward from the flower's axis. Edges cup inward, the tip curls. */
  function petalPoint(u, v, ring) {
    const w = ring.width * Math.pow(Math.sin(Math.PI * Math.pow(u, 0.75)), 0.9) * (1 - 0.3 * u);
    return [v * w, ring.length * u, -0.5 * v * v * w - 0.12 * Math.pow(u, 3) * ring.length];
  }

  /* Points as [x, y, z, nx, ny, nz, ring, azimuth, kind, occlusion, part]: a part is one petal, or the pod. */
  const STRIDE = 11;
  const model = (() => {
    const pts = [];
    RINGS.forEach((ring, r) => {
      for (let p = 0; p < ring.n; p++) {
        const az = ring.turn + p * 2 * Math.PI / ring.n;
        for (let iu = 1; iu < 56; iu++) {
          const u = iu / 56;
          for (let iv = 0; iv <= 24; iv++) {
            const v = iv / 12 - 1, e = 0.01;
            const a = petalPoint(u, v, ring);
            const du = petalPoint(Math.min(1, u + e), v, ring).map((c, k) => c - a[k]);
            const dv = petalPoint(u, Math.min(1, v + e), ring).map((c, k) => c - a[k]);
            const n = norm([du[1] * dv[2] - du[2] * dv[1], du[2] * dv[0] - du[0] * dv[2], du[0] * dv[1] - du[1] * dv[0]]);
            const occlusion = (0.35 + 0.65 * Math.min(1, u * 1.8)) * (1 - 0.18 * Math.abs(v) * (1 - u));
            pts.push([...a, ...n, r, az, KIND.petal, occlusion, 1 + r * 16 + p]);
          }
        }
      }
    });
    for (let i = 0; i < 1100; i++) {
      const rr = 0.21 * Math.sqrt(i / 1100), a = i * 2.39996;
      pts.push([rr * Math.cos(a), 0.3, rr * Math.sin(a), 0, 1, 0, -1, 0, i % 9 === 0 ? KIND.seed : KIND.pod, 1, 99]);
    }
    for (let i = 0; i < 480; i++) {
      const a = i / 480 * 2 * Math.PI, y = 0.06 + (i % 8) * 0.03;
      pts.push([0.21 * Math.cos(a), y, 0.21 * Math.sin(a), Math.cos(a), 0, Math.sin(a), -1, 0, KIND.pod, 0.5 + y, 99]);
    }
    const out = new Float32Array(pts.length * STRIDE);
    pts.forEach((p, i) => out.set(p, i * STRIDE));
    return out;
  })();

  function readColors() {
    const s = getComputedStyle(root);
    colors = {
      fg: s.getPropertyValue("--fg").trim() || "#000",
      muted: s.getPropertyValue("--fg-muted").trim() || "#888",
      lotus: s.getPropertyValue("--lotus").trim() || "#e9729f",
      font: s.getPropertyValue("--font-mono").trim() || "monospace"
    };
    ctx.fillStyle = "#000";
    ctx.fillStyle = colors.fg;
    const hex = /^#([0-9a-f]{6})$/i.exec(ctx.fillStyle);
    const rgb = hex ? [0, 2, 4].map(i => parseInt(hex[1].slice(i, i + 2), 16)) : (ctx.fillStyle.match(/\d+/g) || [0, 0, 0]).map(Number);
    dark = 0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2] > 128;
  }

  function layout() {
    COLS = host.clientWidth < 420 ? 62 : 80;
    ROWS = Math.round(COLS * 0.42);
    dpr = Math.min(window.devicePixelRatio || 1, 2);
    ctx.font = `100px ${colors.font}`;
    const ratio = ctx.measureText("M").width / 100 || 0.6;
    fs = host.clientWidth / (COLS * ratio);
    cw = fs * ratio;
    ch = fs * 1.16;
    canvas.width = Math.round(COLS * cw * dpr);
    canvas.height = Math.round(ROWS * ch * dpr);
    canvas.style.width = `${COLS * cw}px`;
    canvas.style.height = `${ROWS * ch}px`;
    const size = COLS * ROWS;
    seeds = new Float32Array(size);
    for (let i = 0; i < size; i++) seeds[i] = Math.random();
    zbuf = new Float32Array(size);
    tone = new Float32Array(size);
    kind = new Uint8Array(size);
    part = new Uint8Array(size);
    line = new Uint8Array(size);
  }

  function ease(x) {
    return x * x * (3 - 2 * x);
  }

  /* Where the flower is in its life at a time: a bud fades in, opens ring by ring from the centre outward, holds,
     then its petals droop past open as it fades; then a new bud. `open` runs 0 (bud) to 1 (open) to 1.6 (withered). */
  function bloom(time) {
    const t = time % CYCLE;
    if (t < 1.5) return { open: 0, alive: ease(t / 1.5) };
    if (t < 7) return { open: ease((t - 1.5) / 5.5), alive: 1 };
    if (t < 10) return { open: 1, alive: 1 };
    const w = ease((t - 10) / 4);
    return { open: 1 + 0.6 * w, alive: 1 - w };
  }

  function render(time) {
    zbuf.fill(0);
    kind.fill(KIND.none);
    part.fill(0);
    const spin = time * 0.3 + 0.5;
    const cA = Math.cos(spin), sA = Math.sin(spin), cB = Math.cos(PITCH), sB = Math.sin(PITCH);
    const { open, alive } = bloom(time);
    life = alive;
    const breathe = 1 + 0.04 * Math.sin(time * 0.9);
    const ringTrig = RINGS.map((r, n) => {
      const tilt = open <= 1
        ? BUD[n] + ease(Math.min(1, Math.max(0, (open - DELAY[n]) / (1 - DELAY[n])))) * (r.tilt * breathe - BUD[n])
        : r.tilt * breathe + (open - 1) * DROOP[n];
      return [Math.cos(tilt), Math.sin(tilt)];
    });
    const K1 = COLS * 3.0, sx = K1 * 0.5, sy = K1 * 0.5 * (cw / ch), cx = COLS / 2, cy = ROWS * 0.64;
    const Lx = SUN[0], Ly = SUN[1] * cB + SUN[2] * sB, Lz = SUN[2] * cB - SUN[1] * sB;
    const cell = (X, Y, Z) => {
      const y2 = Y * cB + Z * sB, z2 = Z * cB - Y * sB + K2;
      const c = Math.round(cx + sx * X / z2), r = Math.round(cy - sy * y2 / z2);
      return c < 0 || c >= COLS || r < 0 || r >= ROWS ? -1 : r * COLS + c;
    };

    for (let o = 0; o < model.length; o += STRIDE) {
      let x = model[o], y = model[o + 1], z = model[o + 2];
      let nx = model[o + 3], ny = model[o + 4], nz = model[o + 5];
      const ring = model[o + 6], k = model[o + 8];
      if (ring >= 0) {
        const [ct, st] = ringTrig[ring], az = model[o + 7];
        const y1 = y * ct - z * st, z1 = y * st + z * ct + RINGS[ring].base;
        const ny1 = ny * ct - nz * st, nz1 = ny * st + nz * ct;
        const ca = Math.cos(az), sa = Math.sin(az);
        const x2 = x * ca + z1 * sa, z2 = -x * sa + z1 * ca;
        const nx2 = nx * ca + nz1 * sa, nzz = -nx * sa + nz1 * ca;
        x = x2; y = y1; z = z2; nx = nx2; ny = ny1; nz = nzz;
      }
      const X = x * cA + z * sA, Z = -x * sA + z * cA;
      const NX = nx * cA + nz * sA, NZ = -nx * sA + nz * cA;

      const y2 = y * cB + Z * sB, z2 = Z * cB - y * sB + K2;
      const ooz = 1 / z2;
      const c = Math.round(cx + sx * X * ooz), r = Math.round(cy - sy * y2 * ooz);
      if (c < 0 || c >= COLS || r < 0 || r >= ROWS) continue;
      const i = r * COLS + c;
      if (ooz <= zbuf[i]) continue;
      let vx = NX, vy = ny * cB + NZ * sB, vz = NZ * cB - ny * sB;
      if (vz > 0) { vx = -vx; vy = -vy; vz = -vz; }
      const lambert = Math.max(0, vx * Lx + vy * Ly + vz * Lz);
      const rim = Math.pow(1 + vz, 3) * 0.12;
      zbuf[i] = ooz;
      kind[i] = k;
      part[i] = model[o + 10];
      tone[i] = k === KIND.seed ? 0.08 : Math.min(1, (0.1 + 0.85 * lambert) * model[o + 9] + rim);
    }

    contours();

    const ring = (radius, k, strength) => {
      const steps = Math.round(90 + radius * 160);
      for (let s = 0; s < steps; s++) {
        const a = s / steps * 2 * Math.PI, i = cell(radius * Math.cos(a), 0, radius * Math.sin(a));
        if (i < 0 || (kind[i] !== KIND.none && !(k === KIND.wave && kind[i] === KIND.ground))) continue;
        kind[i] = k;
        tone[i] = 0.5;
        zbuf[i] = strength;
      }
    };
    for (let n = 0; n < 2; n++) {
      const radius = 0.6 + ((time * 0.1 + n / 2) % 1) * 0.7;
      ring(radius, KIND.ground, 0.35 * (1 - (radius - 0.6) / 0.7));
    }
    const since = time % CYCLE - WAVE_AT;
    for (let n = 0; n < 3; n++) {
      const age = since - n * 0.35;
      if (age < 0 || age > WAVE_LIFE) continue;
      const radius = 0.25 + age * 0.55, fade = 1 - age / WAVE_LIFE;
      ring(radius, KIND.wave, fade * fade * (1 - n * 0.25));
    }
  }

  /* Marks the cells where a nearer part meets a farther one or the background, with the stroke that follows that edge. */
  function contours() {
    const LINES = " |-\\/";
    line.fill(0);
    const behind = (i, n) => part[n] !== part[i] && (part[n] === 0 || zbuf[n] < zbuf[i] - 0.002);
    for (let r = 1; r < ROWS - 1; r++) {
      for (let c = 1; c < COLS - 1; c++) {
        const i = r * COLS + c;
        if (!part[i]) continue;
        const h = behind(i, i - 1) || behind(i, i + 1), v = behind(i, i - COLS) || behind(i, i + COLS);
        if (!h && !v) continue;
        if (h && !v) line[i] = 1;
        else if (v && !h) line[i] = 2;
        else line[i] = behind(i, i - COLS - 1) || behind(i, i + COLS + 1) ? 4 : 3;
      }
    }
  }

  function frame(now) {
    const time = still.matches ? 8 : (now - start) / 1000 + 1;
    const settled = still.matches ? Infinity : time;
    render(time);
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, COLS * cw, ROWS * ch);
    ctx.font = `${fs}px ${colors.font}`;
    ctx.textBaseline = "top";
    const passes = { muted: [], fg: [], lotus: [] };
    const pc = pointer && Math.round(pointer.x * COLS), pr = pointer && Math.round(pointer.y * ROWS);
    for (let r = 0; r < ROWS; r++) {
      for (let c = 0; c < COLS; c++) {
        const i = r * COLS + c, k = kind[i];
        if (k === KIND.none) continue;
        const ink = dark ? tone[i] : 1 - tone[i];
        const stroke = line[i];
        let g = k === KIND.ground || k === KIND.wave ? "~" : stroke ? STROKES[stroke] : RAMP[Math.min(RAMP.length - 1, Math.round(ink * (RAMP.length - 1)))];
        let alpha = k === KIND.ground ? zbuf[i] * 0.6 : k === KIND.wave ? zbuf[i] : (stroke ? 0.95 : 0.12 + 0.6 * ink) * life;
        const reveal = 0.2 + seeds[i] * 0.8 + Math.hypot((c - COLS / 2) / COLS, (r - ROWS * 0.5) / ROWS) * 1.6;
        if (settled < reveal) {
          if (seeds[i] > 0.45 + 0.55 * (reveal - settled)) continue;
          g = CODE[(seeds[i] * 997 + time * 24) % CODE.length | 0];
        } else if (!still.matches && k !== KIND.ground && k !== KIND.wave) {
          if (pointer && Math.hypot((c - pc) * 0.55, r - pr) < 4.5) {
            if (Math.random() < 0.5) g = CODE[Math.random() * CODE.length | 0];
            alpha = Math.min(1, alpha + 0.3);
          } else if (Math.random() < 0.003) {
            g = CODE[Math.random() * CODE.length | 0];
          }
        }
        if (g === " ") continue;
        const pass = k === KIND.petal || k === KIND.seed || k === KIND.wave ? "lotus" : k === KIND.ground ? "muted" : "fg";
        passes[pass].push(c * cw, r * ch, g, alpha);
      }
    }
    for (const key of ["muted", "fg", "lotus"]) {
      const list = passes[key];
      ctx.fillStyle = colors[key];
      for (let n = 0; n < list.length; n += 4) {
        ctx.globalAlpha = Math.max(0.08, Math.min(1, list[n + 3]));
        ctx.fillText(list[n + 2], list[n], list[n + 1]);
      }
    }
    ctx.globalAlpha = 1;
  }

  function loop(now) {
    raf = 0;
    if (!visible || document.hidden) return;
    if (now - last >= 33) {
      last = now;
      frame(now);
    }
    if (!still.matches) raf = requestAnimationFrame(loop);
  }

  function kick() {
    if (!raf && visible && !document.hidden) raf = requestAnimationFrame(loop);
  }

  function repaint() {
    readColors();
    if (still.matches) frame(performance.now());
  }

  function redraw() {
    readColors();
    layout();
    if (still.matches) frame(performance.now());
    else kick();
  }

  canvas.addEventListener("pointermove", e => {
    const box = canvas.getBoundingClientRect();
    pointer = { x: (e.clientX - box.left) / box.width, y: (e.clientY - box.top) / box.height };
  });
  canvas.addEventListener("pointerleave", () => { pointer = null; });
  new IntersectionObserver(entries => {
    visible = entries[0].isIntersecting;
    kick();
  }).observe(host);
  document.addEventListener("visibilitychange", kick);
  new MutationObserver(repaint).observe(root, { attributes: true, attributeFilter: ["data-theme"] });
  matchMedia("(prefers-color-scheme: dark)").addEventListener("change", repaint);
  still.addEventListener("change", redraw);
  let resizing = 0;
  new ResizeObserver(() => {
    clearTimeout(resizing);
    resizing = setTimeout(redraw, 120);
  }).observe(host);
  redraw();
})();
