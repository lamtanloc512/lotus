(() => {
  "use strict";
  const $ = (s, r = document) => r.querySelector(s);
  const $$ = (s, r = document) => Array.from(r.querySelectorAll(s));
  const store = {
    get(k) { try { return localStorage.getItem(k); } catch { return null; } },
    set(k, v) { try { localStorage.setItem(k, v); } catch { /* storage off */ } }
  };

  /* Page theme */
  const root = document.documentElement;
  const toggle = $("#theme-toggle");
  const isDark = () => root.dataset.theme ? root.dataset.theme === "dark" : matchMedia("(prefers-color-scheme: dark)").matches;
  const labelToggle = () => toggle.setAttribute("aria-label", isDark() ? "Switch to light mode" : "Switch to dark mode");
  toggle.addEventListener("click", () => {
    root.dataset.theme = isDark() ? "light" : "dark";
    store.set("theme", root.dataset.theme);
    labelToggle();
  });
  matchMedia("(prefers-color-scheme: dark)").addEventListener("change", labelToggle);
  labelToggle();

  /* The diff demo: the file as a line diff ("s" same, "d" removed, "a" added) */
  const S = t => ["s", t], D = t => ["d", t], A = t => ["a", t];
  const OPS = [
    S("package acme.http;"), S(""), S("import java.io.IOException;"), S("import java.time.Duration;"), S(""),
    D("/** Sends requests over one transport. */"),
    A("/** Sends requests over one transport, with retries. */"),
    S("public final class HttpClient {"), S(""),
    S("    private final Transport transport;"),
    A("    private final Retry retry;"),
    S(""),
    D("    public HttpClient(Transport transport) {"),
    A("    public HttpClient(Transport transport, Retry retry) {"),
    S("        this.transport = transport;"),
    A("        this.retry = retry;"),
    S("    }"), S(""),
    S("    /** The transport requests go over. */"), S("    public Transport transport() {"), S("        return transport;"), S("    }"), S(""),
    S("    /** A request to {@code path} with no body. */"), S("    public Request get(String path) {"),
    S("        return Request.of(\"GET\", path);"), S("    }"), S(""),
    S("    /** A request to {@code path} carrying {@code body}. */"), S("    public Request post(String path, byte[] body) {"),
    S("        return Request.of(\"POST\", path, body);"), S("    }"), S(""),
    S("    /** How long a request may take before it fails. */"), S("    public Duration timeout() {"),
    S("        return transport.timeout();"), S("    }"), S(""),
    S("    /** Closes the transport; later requests fail. */"), S("    public void close() throws IOException {"),
    S("        transport.close();"), S("    }"), S(""),
    S("    public Response send(Request request) throws IOException {"),
    D("        return transport.send(request);"),
    A("        return retry.run(() -> transport.send(request));"),
    S("    }"), S("}")
  ];
  const CONTEXT = 3, STEP = 20, GUTTER = 56;
  const HUNK_OF = (() => {
    const of = Array(OPS.length).fill(-1);
    let i = 0, h = 0;
    while (i < OPS.length) {
      while (i < OPS.length && OPS[i][0] === "s") i++;
      if (i >= OPS.length) break;
      let start = Math.max(0, i - CONTEXT), end = i, quiet = 0;
      while (end < OPS.length && quiet <= 2 * CONTEXT) { quiet = OPS[end][0] === "s" ? quiet + 1 : 0; end++; }
      end = Math.min(OPS.length, end - Math.max(0, quiet - CONTEXT));
      for (let j = start; j < end; j++) of[j] = h;
      h++;
      i = end;
    }
    return of;
  })();
  const HUNKS = Math.max(...HUNK_OF) + 1;
  const KEYWORDS = new Set(("package import public private protected final class interface record static void return new " +
    "throws throw this int long boolean if else for while try catch var sealed permits switch case").split(" "));
  const TOKEN = /(\/\*.*?\*\/|\/\/.*$)|("(?:[^"\\]|\\.)*")|(\b\d+\b)|(\b[A-Za-z_]\w*\b)|(\s+|.)/g;
  function lex(text) {
    const out = [];
    let m;
    TOKEN.lastIndex = 0;
    while ((m = TOKEN.exec(text))) {
      const [all, com, str, num, word] = m;
      let cls = "";
      if (com) cls = "c";
      else if (str) cls = "s";
      else if (num) cls = "n";
      else if (word) {
        if (KEYWORDS.has(word)) cls = "k";
        else if (/^[A-Z]/.test(word)) cls = "t";
        else if (text[TOKEN.lastIndex] === "(") cls = "f";
      }
      out.push([all, cls]);
    }
    return out;
  }
  const esc = s => s.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");
  function paint(text, mark, markCls) {
    let html = "", at = 0;
    for (const [part, cls] of lex(text)) {
      const end = at + part.length;
      const cuts = [at, end];
      if (mark) for (const c of mark) if (c > at && c < end) cuts.push(c);
      cuts.sort((a, b) => a - b);
      for (let i = 0; i < cuts.length - 1; i++) {
        const a = cuts[i], b = cuts[i + 1];
        if (a === b) continue;
        let piece = esc(text.slice(a, b));
        if (cls) piece = `<span class="${cls}">${piece}</span>`;
        if (mark && a >= mark[0] && b <= mark[1]) piece = `<span class="${markCls}">${piece}</span>`;
        html += piece;
      }
      at = end;
    }
    return html || " ";
  }
  function changed(a, b) {
    let s = 0;
    while (s < a.length && s < b.length && a[s] === b[s]) s++;
    let ea = a.length, eb = b.length;
    while (ea > s && eb > s && a[ea - 1] === b[eb - 1]) { ea--; eb--; }
    return [[s, ea], [s, eb]];
  }


  const demo = $("#demo");
  if (demo) {
    const review = $(".review", demo);
    const diff = $("#diff");
    const narrow = matchMedia("(max-width: 720px)");
    const state = {
      chosen: "split",
      layout: narrow.matches ? "unified" : "split",
      kept: Array(HUNKS).fill(true),
      unfolded: {},
      open: null,
      queue: []
    };

    /* The lines as shown: a hunk not kept is drawn as it was before. Each has its kind, numbers and hunk. */
    function lines() {
      const out = [];
      let o = 0, n = 0;
      OPS.forEach(([k, t], i) => {
        const h = HUNK_OF[i];
        let kind = k;
        if (h >= 0 && !state.kept[h]) { if (k === "a") return; kind = "s"; }
        out.push({ k: kind, t, h, o: kind !== "a" ? ++o : null, n: kind !== "d" ? ++n : null });
      });
      return out;
    }

    /* The pieces in order: each hunk's lines, and each gap between with its unfolded top and bottom. */
    function pieces(all) {
      const out = [];
      let i = 0, gap = 0;
      while (i < all.length) {
        const h = all[i].h;
        let j = i;
        while (j < all.length && all[j].h === h) j++;
        if (h >= 0) out.push({ hunk: h, lines: all.slice(i, j) });
        else out.push({ gap: gap++, lines: all.slice(i, j), first: i === 0, last: j === all.length });
        i = j;
      }
      return out;
    }

    const rowHtml = (cls, nums, mark, html, key) =>
      `<div class="row ${cls}" data-key="${key}" tabindex="-1">${nums.map(n => `<span class="ln">${n ?? ""}</span>`).join("")}` +
      `<span class="mk">${mark}</span><span class="tx">${html}</span></div>`;
    const commented = key => state.queue.some(q => q.key === key) ? " commented" : "";
    const box = key => state.open === key
      ? `<div class="comment-box" data-for="${key}"><input type="text" aria-label="Comment on this line" placeholder="Comment on this line">` +
        `<button type="button" class="ed-btn quiet" data-act="cancel">Cancel</button><button type="button" class="ed-btn" data-act="add">Add to queue</button></div>`
      : "";
    const keyOf = l => l.k === "d" ? `o${l.o}` : `n${l.n}`;
    const ICON = {
      revert: '<path d="m6 17 5-5-5-5M13 17 18 12 13 7"/>',
      undo: '<path d="M9 14 4 9l5-5"/><path d="M4 9h10.5a5.5 5.5 0 0 1 0 11H11"/>',
      keep: '<path d="M20 6 9 17l-5-5"/>'
    };
    const act = (h, to, icon, label) => `<button type="button" class="hunk-act" data-hunk="${h}" data-to="${to}" ` +
      `aria-pressed="${to === "keep" ? state.kept[h] : !state.kept[h]}" aria-label="${label}" title="${label}">` +
      `<svg viewBox="0 0 24 24" aria-hidden="true">${ICON[icon]}</svg></button>`;
    const keep = h => act(h, "keep", "keep", "Keep this hunk");
    const revert = (h, icon) => act(h, "revert", icon, "Revert this hunk");

    /* Word marks for each removed line paired with the added line at the same place in its run. */
    function marks(ls) {
      const out = new Map();
      for (let i = 0; i < ls.length;) {
        if (ls[i].k === "s") { i++; continue; }
        const del = [], add = [];
        while (i < ls.length && ls[i].k !== "s") (ls[i].k === "d" ? del : add).push(ls[i++]);
        for (let j = 0; j < Math.min(del.length, add.length); j++) {
          const [a, b] = changed(del[j].t, add[j].t);
          out.set(del[j], a); out.set(add[j], b);
        }
      }
      return out;
    }

    function header(h, ls) {
      const o = ls.filter(l => l.o !== null), n = ls.filter(l => l.n !== null);
      const range = `@@ -${o[0]?.o ?? 0},${o.length} +${n[0]?.n ?? 0},${n.length} @@`;
      return `<div class="hunk-head"><span>${range}</span><span class="grow"></span>${state.layout === "unified" ? keep(h) + revert(h, "undo") : ""}</div>`;
    }

    function folded(p) {
      const u = state.unfolded[p.gap] || { top: 0, bottom: 0 };
      const total = p.lines.length;
      const top = p.first ? 0 : Math.min(u.top, total);
      const bottom = p.last ? 0 : Math.min(u.bottom, total - top);
      const hidden = total - top - bottom;
      if (hidden <= 0) return { top: p.lines, row: "", bottom: [] };
      const btn = (dir, label, icon) => `<button type="button" class="fold-btn" data-unfold="${p.gap}" data-dir="${dir}" aria-label="${label}" title="${label}">${icon}</button>`;
      const up = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="m5 12 7-7 7 7M12 19V5"/></svg>';
      const down = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 5v14M19 12l-7 7-7-7"/></svg>';
      const both = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="m7 15 5 5 5-5M7 9l5-5 5 5"/></svg>';
      let buttons = "";
      if (hidden <= STEP) buttons = btn("all", `Show ${hidden} hidden lines`, both);
      else {
        if (!p.last) buttons += btn("up", "Expand up", up);
        if (!p.first) buttons += btn("down", "Expand down", down);
      }
      const all = hidden > STEP ? `<button type="button" class="fold-all" data-unfold="${p.gap}" data-dir="all">Show all</button>` : "";
      const row = `<div class="fold">${buttons}<span>${hidden} lines hidden</span>${all}</div>`;
      return { top: p.lines.slice(0, top), row, bottom: p.lines.slice(total - bottom) };
    }

    function unifiedRows(ls) {
      const m = marks(ls);
      return ls.map(l => {
        const key = keyOf(l);
        const cls = l.k === "d" ? "del" : l.k === "a" ? "add" : "";
        const sign = l.k === "d" ? "−" : l.k === "a" ? "+" : " ";
        return rowHtml((cls + commented(key)).trim(), [l.o, l.n], sign, paint(l.t, m.get(l), l.k === "d" ? "w-del" : "w-add"), key) + box(key);
      }).join("");
    }

    function alignedRows(ls) {
      return ls.map(l => {
        const ko = `o${l.o}`, kn = `n${l.n}`;
        return `<div class="srow">${rowHtml("l" + commented(ko), [l.o], " ", paint(l.t), ko)}<div class="gutter"></div>` +
          `${rowHtml("r" + commented(kn), [l.n], " ", paint(l.t), kn)}</div>` + box(ko) + box(kn);
      }).join("");
    }

    /* Each run of changes: its rows on the left and on the right, counted from the top of the hunk. */
    function blocks(ls) {
      const out = [];
      let left = 0, right = 0;
      for (let i = 0; i < ls.length;) {
        if (ls[i].k === "s") { left++; right++; i++; continue; }
        let del = 0, add = 0;
        while (i < ls.length && ls[i].k !== "s") ls[i++].k === "d" ? del++ : add++;
        out.push({ left, del, right, add });
        left += del; right += add;
      }
      return out;
    }

    function ribbonRows(h, ls, row) {
      const m = marks(ls);
      const left = ls.filter(l => l.k !== "a"), right = ls.filter(l => l.k !== "d");
      const tall = Math.max(left.length, right.length);
      const side = (list, cls) => list.map(l => {
        const key = cls === "l" ? `o${l.o}` : `n${l.n}`;
        const kind = l.k === "d" ? " del" : l.k === "a" ? " add" : "";
        const sign = l.k === "d" ? "−" : l.k === "a" ? "+" : " ";
        return rowHtml(cls + kind + commented(key), [cls === "l" ? l.o : l.n], sign, paint(l.t, m.get(l), l.k === "d" ? "w-del" : "w-add"), key);
      }).join("");
      const mid = GUTTER / 2;
      const bands = blocks(ls).map(b => {
        const y1 = b.left * row, y2 = (b.left + b.del) * row, y3 = b.right * row, y4 = (b.right + b.add) * row;
        const kind = b.del === 0 ? "add" : b.add === 0 ? "del" : "chg";
        return `<path class="band ${kind}" d="M0 ${y1} C${mid} ${y1} ${mid} ${y3} ${GUTTER} ${y3} L${GUTTER} ${y4} C${mid} ${y4} ${mid} ${y2} 0 ${y2} Z"/>` +
          `<path class="edge ${kind}" d="M0 ${y1} C${mid} ${y1} ${mid} ${y3} ${GUTTER} ${y3}"/><path class="edge ${kind}" d="M${GUTTER} ${y4} C${mid} ${y4} ${mid} ${y2} 0 ${y2}"/>`;
      }).join("");
      const original = blocks(OPS.map(([k], i) => ({ k, h: HUNK_OF[i] })).filter(l => l.h === h))[0];
      const at = original ? Math.max(0, Math.min(Math.min(original.left, original.right) * row + (row - 18) / 2, tall * row - 18)) : 0;
      const svg = `<svg width="${GUTTER}" height="${tall * row}" style="width:${GUTTER}px;height:${tall * row}px" viewBox="0 0 ${GUTTER} ${tall * row}" aria-hidden="true">${bands}</svg>`;
      const notes = ls.map(l => (l.k !== "a" ? box(`o${l.o}`) : "") + (l.k !== "d" ? box(`n${l.n}`) : "")).join("");
      return `<div class="hunk-cols"><div class="col">${side(left, "l")}</div><div class="gutter" style="height:${tall * row}px">${svg}` +
        `<div class="gutter-acts" style="top:${at}px">${revert(h, "revert")}${keep(h)}</div></div><div class="col">${side(right, "r")}</div></div>${notes}`;
    }

    function rowHeight() {
      const v = parseFloat(getComputedStyle(diff).getPropertyValue("--row"));
      return Number.isFinite(v) && v > 0 ? v : 20;
    }

    function renderDiff() {
      const all = lines();
      const split = state.layout === "split";
      const row = rowHeight();
      let html = "";
      for (const p of pieces(all)) {
        if (p.hunk !== undefined) {
          html += header(p.hunk, p.lines) + (split ? ribbonRows(p.hunk, p.lines, row) : unifiedRows(p.lines));
        } else {
          const f = folded(p);
          const draw = split ? alignedRows : unifiedRows;
          html += draw(f.top) + f.row + draw(f.bottom);
        }
      }
      diff.innerHTML = split
        ? `<div class="split"><div class="split-labels"><span>Before</span><span></span><span>After</span></div>${html}</div>`
        : `<div class="unified">${html}</div>`;
    }

    function counts() {
      let add = 0, del = 0, kept = 0;
      for (let h = 0; h < HUNKS; h++) {
        if (!state.kept[h]) continue;
        kept++;
        OPS.forEach(([k], i) => { if (HUNK_OF[i] === h) { if (k === "a") add++; if (k === "d") del++; } });
      }
      $(".js-hunks", review).textContent = `${kept} of ${HUNKS} hunks`;
      $(".js-add", review).textContent = `+${add}`;
      $(".js-del", review).textContent = `−${del}`;
      const n = state.queue.length;
      $(".js-queue-label", review).lastChild.textContent = n ? ` ${n} comment${n > 1 ? "s" : ""} queued` : " No comments queued";
      $(".js-send", review).disabled = n === 0;
    }

    function render(focusKey) {
      renderDiff();
      $$("[data-layout]", review).forEach(b => b.setAttribute("aria-pressed", String(b.dataset.layout === state.layout)));
      counts();
      const input = $(".comment-box input", diff);
      if (input) input.focus();
      else if (focusKey) { const row = $(`.row[data-key="${focusKey}"]`, diff); if (row) row.focus(); }
    }

    review.addEventListener("click", e => {
      const hunk = e.target.closest("[data-hunk]");
      if (hunk) {
        const h = hunk.dataset.hunk, to = hunk.dataset.to;
        state.kept[+h] = to === "keep";
        state.open = null;
        render();
        const again = $(`[data-hunk="${h}"][data-to="${to}"]`, diff);
        if (again) again.focus();
        return;
      }
      const layout = e.target.closest("[data-layout]");
      if (layout) { state.layout = state.chosen = layout.dataset.layout; state.open = null; render(); return; }
      const unfold = e.target.closest("[data-unfold]");
      if (unfold) {
        const g = unfold.dataset.unfold, u = state.unfolded[g] || { top: 0, bottom: 0 };
        if (unfold.dataset.dir === "up") u.bottom += STEP;
        else if (unfold.dataset.dir === "down") u.top += STEP;
        else { u.top = 1e6; u.bottom = 0; }
        state.unfolded[g] = u;
        render();
        const next = $(`[data-unfold="${g}"][data-dir="${unfold.dataset.dir}"]`, diff) || $(`[data-unfold="${g}"]`, diff);
        if (next) next.focus(); else diff.focus();
        return;
      }
      const act = e.target.closest("[data-act]");
      if (act) {
        const boxEl = act.closest(".comment-box");
        const key = boxEl.dataset.for;
        if (act.dataset.act === "add") {
          const text = $("input", boxEl).value.trim();
          if (text) state.queue.push({ key, text });
        }
        state.open = null;
        render(key);
        return;
      }
      if (e.target.closest(".js-send")) {
        const n = state.queue.length;
        state.queue = [];
        render();
        const toast = $(".review-toast", review);
        toast.textContent = `Sent ${n} comment${n > 1 ? "s" : ""} to the agent. Its answer comes in the session.`;
        toast.classList.add("show");
        setTimeout(() => toast.classList.remove("show"), 2600);
        return;
      }
      const row = e.target.closest(".row");
      if (row && !e.target.closest(".comment-box")) {
        state.open = state.open === row.dataset.key ? null : row.dataset.key;
        render(row.dataset.key);
      }
    });
    diff.addEventListener("keydown", e => {
      const box = e.target.closest(".comment-box");
      if (box) {
        if (e.key === "Escape") { const key = box.dataset.for; state.open = null; render(key); }
        if (e.key === "Enter" && e.target.tagName === "INPUT") { e.preventDefault(); $('[data-act="add"]', box).click(); }
        return;
      }
      if (e.target.closest("button, input")) return;
      const rows = $$(state.layout === "split" ? ".row.r" : ".row", diff);
      const at = rows.indexOf(e.target.closest(".row"));
      if (e.key === "ArrowDown" || e.key === "ArrowUp") {
        e.preventDefault();
        const next = rows[Math.max(0, Math.min(rows.length - 1, at < 0 ? 0 : at + (e.key === "ArrowDown" ? 1 : -1)))];
        next?.focus();
      } else if ((e.key === "Enter" || e.key === " ") && at >= 0) {
        e.preventDefault();
        state.open = rows[at].dataset.key;
        render();
      }
    });

    $$("[data-theme-pick]", demo).forEach(b => b.addEventListener("click", () => {
      review.dataset.ed = b.dataset.themePick;
      $$("[data-theme-pick]", demo).forEach(x => x.setAttribute("aria-pressed", String(x === b)));
    }));
    narrow.addEventListener("change", () => {
      const next = narrow.matches ? "unified" : state.chosen;
      if (next !== state.layout) { state.layout = next; render(); }
    });
    render();
  }

  /* Tabs */
  function select(tab, focus) {
    $$('[role="tab"]', tab.closest('[role="tablist"]')).forEach(t => {
      const on = t === tab;
      t.setAttribute("aria-selected", String(on));
      t.tabIndex = on ? 0 : -1;
      $("#" + t.getAttribute("aria-controls")).hidden = !on;
    });
    if (focus) tab.focus();
  }
  $$('[role="tablist"]').forEach(list => {
    const tabs = $$('[role="tab"]', list);
    tabs.forEach((t, i) => {
      t.addEventListener("click", () => select(t));
      t.addEventListener("keydown", e => {
        const step = { ArrowRight: 1, ArrowLeft: -1 }[e.key];
        if (step) { e.preventDefault(); select(tabs[(i + step + tabs.length) % tabs.length], true); }
        if (e.key === "Home") { e.preventDefault(); select(tabs[0], true); }
        if (e.key === "End") { e.preventDefault(); select(tabs[tabs.length - 1], true); }
      });
    });
  });
  $$("[data-crew-open]").forEach(b => b.addEventListener("click", () => select($("#" + b.dataset.crewOpen), true)));

  /* Copy buttons */
  $$(".copy").forEach(b => b.addEventListener("click", async () => {
    const text = b.previousElementSibling.textContent;
    try { await navigator.clipboard.writeText(text); b.textContent = "Copied"; }
    catch { b.textContent = "Select and copy"; }
    setTimeout(() => { b.textContent = "Copy"; }, 1600);
  }));

  /* Downloads */
  const REPO = "lamtanloc512/lotus-ui";
  const TARGETS = [
    { id: "macos-arm64", os: "macOS", name: "macOS 12+ · Apple silicon", suffix: "-macos-arm64.zip", tab: "tab-mac" },
    { id: "macos-x64", os: "macOS", name: "macOS 12+ · Intel", suffix: "-macos-x64.zip", tab: "tab-mac" },
    { id: "linux-x86_64", os: "Linux", name: "Linux · x86_64", suffix: "-linux-x86_64.AppImage", tab: "tab-linux", preview: true },
    { id: "linux-aarch64", os: "Linux", name: "Linux · aarch64", suffix: "-linux-aarch64.AppImage", tab: "tab-linux", preview: true },
    { id: "windows-x64", os: "Windows", name: "Windows x64 · installer", suffix: "-windows-x64-setup.exe", fallback: "-windows-x64.zip", tab: "tab-win", preview: true },
    { id: "windows-x64-zip", os: "Windows", name: "Windows x64 · zip", suffix: "-windows-x64.zip", tab: "tab-win", preview: true }
  ];

  document.addEventListener("click", e => {
    const link = e.target.closest('a[href*="/releases/download/"]');
    if (!link || typeof window.umami?.track !== "function") return;
    const file = decodeURIComponent(link.pathname.split("/").pop());
    const build = TARGETS.find(t => file.endsWith(t.suffix));
    window.umami.track("download", { file, build: build ? build.id : file, from: link.closest("section")?.id || "page" });
  });

  async function detect() {
    const ua = navigator.userAgent;
    const uad = navigator.userAgentData;
    if (/iPhone|iPad|iPod|Android/i.test(ua) || (/Macintosh/.test(ua) && navigator.maxTouchPoints > 1)) return null;
    let os = uad?.platform || "";
    os = /Win/i.test(os || ua) ? "windows" : /Mac/i.test(os || ua) ? "macos" : /Linux|X11|CrOS/i.test(os || ua) ? "linux" : null;
    if (!os) return null;
    let arch = "";
    try { arch = (await uad?.getHighEntropyValues?.(["architecture"]))?.architecture || ""; } catch { arch = ""; }
    if (os === "windows") return "windows-x64";
    if (os === "linux") return /arm/i.test(arch) || /aarch64|arm64/i.test(ua) ? "linux-aarch64" : "linux-x86_64";
    if (arch) return /arm/i.test(arch) ? "macos-arm64" : "macos-x64";
    try {
      const gl = document.createElement("canvas").getContext("webgl");
      const info = gl && gl.getExtension("WEBGL_debug_renderer_info");
      const gpu = info ? gl.getParameter(info.UNMASKED_RENDERER_WEBGL) : "";
      if (/Intel/i.test(gpu)) return "macos-x64";
    } catch { /* no WebGL */ }
    return "macos-arm64";
  }

  const mb = bytes => `${Math.round(bytes / 1048576)} MB`;
  async function release() {
    const res = await fetch(`https://api.github.com/repos/${REPO}/releases?per_page=10`, { headers: { Accept: "application/vnd.github+json" } });
    if (res.status === 404) return null;
    if (!res.ok) throw new Error(String(res.status));
    const list = await res.json();
    return list.find(r => !r.draft && r.assets.length) || null;
  }

  (async () => {
    const mine = await detect();
    const target = TARGETS.find(t => t.id === mine);
    if (target) {
      $(".js-dl-for").textContent = `Detected: ${target.name}`;
      if (target.preview) $(".js-preview").hidden = false;
      const tab = $("#" + target.tab);
      if (tab) select(tab);
    }
    let rel;
    try { rel = await release(); } catch { return; }
    const rows = $(".js-rows");
    if (!rel) {
      $(".js-notice").hidden = false;
      $(".js-release-line").textContent = "The first release is being prepared. Meanwhile, build it from source.";
      $$(".js-dl").forEach(a => { a.href = "#download"; });
      $$(".js-dl-label").forEach(s => { s.textContent = "Get Lotuspad"; });
      $(".js-dl-meta").textContent = "No release published yet.";
      $(".js-dl-note").textContent = "Free and Apache-2.0. The first release is on its way.";
      select($("#tab-src"));
      rows.querySelectorAll("td.num").forEach(td => { td.textContent = "soon"; });
      return;
    }
    const version = (rel.tag_name || "").replace(/^v/, "").replace(/-beta\b/, " beta");
    const asset = t => rel.assets.find(a => a.name.endsWith(t.suffix))
      || (t.fallback && rel.assets.find(a => a.name.endsWith(t.fallback)));
    rows.innerHTML = TARGETS.filter(t => !t.fallback || rel.assets.some(a => a.name.endsWith(t.suffix))).map(t => {
      const a = asset(t);
      const file = a ? `<a href="${a.browser_download_url}"><code>${esc(a.name)}</code></a>` : "<code>not in this release</code>";
      const size = a ? mb(a.size) : "—";
      return `<tr class="${t.id === mine ? "mine" : ""}"><td>${t.name}${t.preview ? ' <span class="badge">Preview</span>' : ""}</td><td>${file}</td><td class="num">${size}</td></tr>`;
    }).join("");
    const sums = rel.assets.find(a => a.name === "SHA256SUMS");
    if (sums) $(".js-sums").href = sums.browser_download_url;
    $(".js-release-line").textContent = `Version ${version}, published ${new Date(rel.published_at).toLocaleDateString(undefined, { year: "numeric", month: "long", day: "numeric" })}. Each build carries its own Java runtime.`;
    const a = target && asset(target);
    const shown = a && (TARGETS.find(t => a.name.endsWith(t.suffix)) || target);
    if (a) {
      $$(".js-dl").forEach(link => { link.href = a.browser_download_url; });
      $$(".js-dl-label").forEach(s => { s.textContent = target.preview ? `Download the ${target.os} preview` : `Download for ${target.os}`; });
      const other = target.id === "macos-arm64" ? TARGETS[1] : target.id === "macos-x64" ? TARGETS[0] : null;
      const otherAsset = other && asset(other);
      $(".js-dl-meta").innerHTML = `${esc(shown.name)} · ${mb(a.size)} · v${esc(version)}` +
        (otherAsset ? ` · <a href="${otherAsset.browser_download_url}">${other.id === "macos-x64" ? "Intel Mac?" : "Apple silicon?"}</a>` : "");
      $(".js-dl-note").textContent = `Version ${version} · ${shown.name} · ${mb(a.size)}. ` +
        (target.preview ? "An early preview, not yet tested: expect bugs." : "Free and Apache-2.0.");
    } else {
      $$(".js-dl").forEach(link => { link.href = "#download"; });
      $(".js-dl-meta").textContent = `Version ${version}: choose your build from the list.`;
    }
  })();
})();
