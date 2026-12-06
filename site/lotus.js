/* A lotus in 3D, drawn in characters: three rings of cupped petals and a seed pod, sampled as points with normals,
   turned and tilted each frame, lit, depth-tested per character cell and shaded with a character ramp. Ripples spread
   on the water under it. It assembles from scattered code glyphs, breathes, and scrambles under the pointer.
   Still under prefers-reduced-motion; paused while off screen or in a hidden tab. */
(() => {
  "use strict";
  const host = document.querySelector(".lotus-art");
  const canvas = host && host.querySelector("canvas");
  if (!canvas || !canvas.getContext) return;
  const ctx = canvas.getContext("2d");
  const root = document.documentElement;
  const still = matchMedia("(prefers-reduced-motion: reduce)");

  const RAMP = ".,-~:;=!*#$@";
  const CODE = "{}[]()<>/\\;:=+*#01$&%!?";
  const RINGS = [
    { n: 4, tilt: 0.14, length: 0.9, width: 0.3, base: 0.06, turn: 0 },
    { n: 6, tilt: 0.5, length: 1.05, width: 0.34, base: 0.1, turn: Math.PI / 6 },
    { n: 8, tilt: 0.95, length: 1.02, width: 0.33, base: 0.14, turn: Math.PI / 8 }
  ];
  const LIGHT = norm([-0.35, 0.85, -0.55]);
  const KIND = { petal: 0, tip: 1, pod: 2, seed: 3, water: 4, edge: 5 };

  let COLS = 72, ROWS = 38, cw = 8, ch = 14, fs = 13, dpr = 1;
  let colors = { dim: "#888", fg: "#000", lotus: "#e9729f", body: "#e9729f", font: "monospace" };
  let seeds = new Float32Array(0), zbuf = new Float32Array(0), lum = new Float32Array(0), kind = new Uint8Array(0);
  let start = performance.now(), pointer = null, visible = true, raf = 0, last = 0;

  function norm(v) {
    const l = Math.hypot(v[0], v[1], v[2]) || 1;
    return [v[0] / l, v[1] / l, v[2] / l];
  }

  /* The petal in its own frame: x across, y along, z outward from the flower's axis. Edges cup inward, the tip curls. */
  function petalPoint(u, v, ring) {
    const w = ring.width * Math.pow(Math.sin(Math.PI * Math.pow(u, 0.75)), 0.9) * (1 - 0.3 * u);
    return [v * w, ring.length * u, -0.45 * v * v * w - 0.12 * Math.pow(u, 3) * ring.length];
  }

  const model = (() => {
    const pts = [];
    RINGS.forEach((ring, r) => {
      for (let p = 0; p < ring.n; p++) {
        const az = ring.turn + p * 2 * Math.PI / ring.n;
        for (let iu = 1; iu < 46; iu++) {
          const u = iu / 46;
          for (let iv = 0; iv <= 18; iv++) {
            const v = iv / 9 - 1;
            const e = 0.01;
            const a = petalPoint(u, v, ring);
            const du = petalPoint(Math.min(1, u + e), v, ring).map((c, k) => c - a[k]);
            const dv = petalPoint(u, Math.min(1, v + e), ring).map((c, k) => c - a[k]);
            const n = norm([du[1] * dv[2] - du[2] * dv[1], du[2] * dv[0] - du[0] * dv[2], du[0] * dv[1] - du[1] * dv[0]]);
            pts.push([...a, ...n, r, az, Math.abs(v) > 0.86 || u > 0.95 ? KIND.edge : u > 0.64 ? KIND.tip : KIND.petal]);
          }
        }
      }
    });
    for (let i = 0; i < 900; i++) {
      const rr = 0.2 * Math.sqrt(i / 900), a = i * 2.39996;
      pts.push([rr * Math.cos(a), 0.3, rr * Math.sin(a), 0, 1, 0, -1, 0, i % 7 === 0 ? KIND.seed : KIND.pod]);
    }
    for (let i = 0; i < 360; i++) {
      const a = i / 360 * 2 * Math.PI, y = 0.08 + (i % 6) * 0.037;
      pts.push([0.2 * Math.cos(a), y, 0.2 * Math.sin(a), Math.cos(a), 0, Math.sin(a), -1, 0, KIND.pod]);
    }
    const out = new Float32Array(pts.length * 9);
    pts.forEach((p, i) => out.set(p, i * 9));
    return out;
  })();

  function readColors() {
    const s = getComputedStyle(root);
    colors = {
      dim: s.getPropertyValue("--fg-muted").trim() || "#888",
      fg: s.getPropertyValue("--fg").trim() || "#000",
      lotus: s.getPropertyValue("--lotus").trim() || "#e9729f",
      body: s.getPropertyValue("--lotus").trim() || "#e9729f",
      font: s.getPropertyValue("--font-mono").trim() || "monospace"
    };
  }

  function layout() {
    COLS = host.clientWidth < 420 ? 54 : 64;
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
    lum = new Float32Array(size);
    kind = new Uint8Array(size);
  }

  function render(time) {
    zbuf.fill(0);
    const spin = time * 0.32 + 0.6, look = 0.24 + 0.05 * Math.sin(time * 0.45);
    const cA = Math.cos(spin), sA = Math.sin(spin), cB = Math.cos(look), sB = Math.sin(look);
    const breathe = 1 + 0.06 * Math.sin(time * 0.9);
    const ringTrig = RINGS.map(r => {
      const t = r.tilt * breathe;
      return [Math.cos(t), Math.sin(t)];
    });
    const K2 = 4.2, K1 = COLS * 3.4, aspect = cw / ch, cx = COLS / 2, cy = ROWS * 0.62;
    const put = (X, Y, Z, l, k) => {
      const y2 = Y * cB + Z * sB, z2 = Z * cB - Y * sB + K2;
      const ooz = 1 / z2;
      const c = Math.round(cx + K1 * X * ooz * 0.5);
      const r = Math.round(cy - K1 * y2 * ooz * 0.5 * aspect);
      if (c < 0 || c >= COLS || r < 0 || r >= ROWS) return;
      const i = r * COLS + c;
      if (ooz > zbuf[i]) {
        zbuf[i] = ooz;
        lum[i] = l;
        kind[i] = k;
      }
    };
    for (let o = 0; o < model.length; o += 9) {
      let x = model[o], y = model[o + 1], z = model[o + 2];
      let nx = model[o + 3], ny = model[o + 4], nz = model[o + 5];
      const ring = model[o + 6], k = model[o + 8];
      if (ring >= 0) {
        const [ct, st] = ringTrig[ring], base = RINGS[ring].base, az = model[o + 7];
        const y1 = y * ct - z * st, z1 = y * st + z * ct + base;
        const ny1 = ny * ct - nz * st, nz1 = ny * st + nz * ct;
        const ca = Math.cos(az), sa = Math.sin(az);
        const x2 = x * ca + z1 * sa, z2 = -x * sa + z1 * ca;
        const nx2 = nx * ca + nz1 * sa, nz2 = -nx * sa + nz1 * ca;
        x = x2; y = y1; z = z2; nx = nx2; ny = ny1; nz = nz2;
      }
      const X = x * cA + z * sA, Z = -x * sA + z * cA;
      const NX = nx * cA + nz * sA, NZ = -nx * sA + nz * cA;
      const nY = ny * cB + NZ * sB, nZ = NZ * cB - ny * sB;
      const d = NX * LIGHT[0] + nY * LIGHT[1] + nZ * LIGHT[2];
      const l = k === KIND.seed ? 0.15 : k === KIND.edge ? 0.45 + 0.25 * Math.abs(d) : 0.1 + 0.8 * Math.abs(d) * (d < 0 ? 0.75 : 1);
      put(X, y, Z, l, k);
    }
    for (let ring = 0; ring < 3; ring++) {
      const radius = 0.4 + ((time * 0.13 + ring / 3) % 1) * 0.8;
      const fade = 1 - (radius - 0.4) / 0.8;
      const steps = Math.round(60 + radius * 120);
      for (let s = 0; s < steps; s++) {
        const a = s / steps * 2 * Math.PI;
        const x = radius * Math.cos(a), z = radius * Math.sin(a);
        put(x * cA + z * sA, -0.02, -x * sA + z * cA, 0.25 + 0.55 * fade, KIND.water);
      }
    }
  }

  function frame(now) {
    const time = still.matches ? 4 : (now - start) / 1000;
    const settled = still.matches ? Infinity : time;
    render(time);
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, COLS * cw, ROWS * ch);
    ctx.font = `${fs}px ${colors.font}`;
    ctx.textBaseline = "top";
    const passes = { dim: [], body: [], fg: [], lotus: [] };
    const pc = pointer && Math.round(pointer.x * COLS), pr = pointer && Math.round(pointer.y * ROWS);
    for (let r = 0; r < ROWS; r++) {
      for (let c = 0; c < COLS; c++) {
        const i = r * COLS + c;
        if (zbuf[i] === 0) continue;
        const k = kind[i];
        let v = lum[i], g;
        const reveal = 0.2 + seeds[i] * 0.8 + Math.hypot((c - COLS / 2) / COLS, (r - ROWS * 0.55) / ROWS) * 1.4;
        if (settled < reveal) {
          if (seeds[i] > 0.5 + 0.5 * (reveal - settled)) continue;
          g = CODE[(seeds[i] * 997 + time * 24) % CODE.length | 0];
          v = 0.4;
        } else if (k === KIND.water) {
          g = v > 0.55 ? "~" : "-";
        } else {
          g = RAMP[Math.min(RAMP.length - 1, Math.floor(v * RAMP.length))];
          if (!still.matches) {
            if (pointer && Math.hypot((c - pc) * 0.55, r - pr) < 4.5) {
              v = Math.min(1, v + 0.3);
              if (Math.random() < 0.5) g = CODE[Math.random() * CODE.length | 0];
            } else if (Math.random() < 0.004) {
              g = CODE[Math.random() * CODE.length | 0];
            }
          }
        }
        const pass = k === KIND.water ? "dim" : k === KIND.pod ? (v > 0.5 ? "fg" : "dim") : k === KIND.edge || k === KIND.seed ? "lotus" : "body";
        passes[pass].push(c * cw, r * ch, g, v);
      }
    }
    for (const key of ["dim", "body", "fg", "lotus"]) {
      const list = passes[key];
      ctx.fillStyle = colors[key];
      for (let n = 0; n < list.length; n += 4) {
        const v = list[n + 3];
        ctx.globalAlpha = Math.max(0.16, Math.min(1, key === "dim" ? v * 1.2 : key === "body" ? 0.2 + v * 0.75 : 0.3 + v * 0.8));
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
