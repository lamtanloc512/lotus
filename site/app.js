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

  /* The diff demo */
  const OLD = [
    "package acme.http;",
    "",
    "import java.io.IOException;",
    "",
    "/** Sends requests over one transport. */",
    "public final class HttpClient {",
    "",
    "    private final Transport transport;",
    "",
    "    public HttpClient(Transport transport) {",
    "        this.transport = transport;",
    "    }",
    "",
    "    public Response send(Request request) throws IOException {",
    "        return transport.send(request);",
    "    }",
    "}"
  ];
  const NEW = [
    "package acme.http;",
    "",
    "import java.io.IOException;",
    "",
    "/** Sends requests over one transport, with retries. */",
    "public final class HttpClient {",
    "",
    "    private final Transport transport;",
    "    private final Retry retry;",
    "",
    "    public HttpClient(Transport transport, Retry retry) {",
    "        this.transport = transport;",
    "        this.retry = retry;",
    "    }",
    "",
    "    public Response send(Request request) throws IOException {",
    "        return retry.run(() -> transport.send(request));",
    "    }",
    "}"
  ];
  const ctx = (o, n) => ({ type: "ctx", o, n, h: -1 });
  const ROWS = [
    ctx(0, 0), ctx(1, 1), ctx(2, 2), ctx(3, 3),
    { type: "chg", o: 4, n: 4, h: 0 },
    ctx(5, 5), ctx(6, 6), ctx(7, 7),
    { type: "add", o: null, n: 8, h: 1 },
    { type: "ctx", o: 8, n: 9, h: 1 },
    { type: "chg", o: 9, n: 10, h: 1 },
    { type: "ctx", o: 10, n: 11, h: 1 },
    { type: "add", o: null, n: 12, h: 1 },
    ctx(11, 13), ctx(12, 14),
    ctx(13, 15),
    { type: "chg", o: 14, n: 16, h: 2 },
    ctx(15, 17), ctx(16, 18)
  ];
  const HUNKS = 3;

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
      layout: narrow.matches ? "unified" : "split",
      kept: Array(HUNKS).fill(true),
      open: null,
      queue: []
    };

    const rowHtml = (cls, nums, mark, html, key) =>
      `<div class="row ${cls}" data-key="${key}" tabindex="-1">${nums.map(n => `<span class="ln">${n ?? ""}</span>`).join("")}` +
      `<span class="mk">${mark}</span><span class="tx">${html}</span></div>`;
    const commented = key => state.queue.some(q => q.key === key) ? " commented" : "";
    const box = key => state.open === key
      ? `<div class="comment-box" data-for="${key}"><input type="text" aria-label="Comment on this line" placeholder="Comment on this line">` +
        `<button type="button" class="ed-btn quiet" data-act="cancel">Cancel</button><button type="button" class="ed-btn" data-act="add">Add to queue</button></div>`
      : "";

    function header(h, newLn) {
      const on = state.kept[h];
      const rs = ROWS.filter(x => x.h === h);
      const o0 = Math.min(...rs.filter(x => x.o !== null).map(x => x.o)) + 1;
      const oc = rs.filter(x => x.o !== null).length, nc = rs.filter(x => x.n !== null).length;
      return `<div class="hunk-head"><span>@@ -${o0},${oc} +${newLn + 1},${on ? nc : oc} @@</span><label class="hunk-keep grow">` +
        `<input type="checkbox" data-keep="${h}" ${on ? "checked" : ""}> Keep</label></div>`;
    }

    function renderSplit() {
      let html = "", newLn = 0;
      const pad = '<div class="row pad"><span class="ln"></span><span class="mk"></span><span class="tx"> </span></div>';
      ROWS.forEach((r, i) => {
        if (r.h >= 0 && ROWS.findIndex(x => x.h === r.h) === i) html += header(r.h, newLn);
        const on = r.h < 0 || state.kept[r.h];
        let left, right, keys = [];
        if (r.type === "ctx" || !on) {
          if (r.o === null) return;
          newLn++;
          const ko = `o${r.o}`, kn = `n${newLn}`;
          keys = [ko, kn];
          left = rowHtml("l" + commented(ko), [r.o + 1], " ", paint(OLD[r.o], null), ko);
          right = rowHtml("r" + commented(kn), [newLn], " ", paint(OLD[r.o], null), kn);
        } else if (r.type === "chg") {
          const [mo, mn] = changed(OLD[r.o], NEW[r.n]);
          newLn++;
          const ko = `o${r.o}`, kn = `n${newLn}`;
          keys = [ko, kn];
          left = rowHtml("l del" + commented(ko), [r.o + 1], "−", paint(OLD[r.o], mo, "w-del"), ko);
          right = rowHtml("r add" + commented(kn), [newLn], "+", paint(NEW[r.n], mn, "w-add"), kn);
        } else {
          newLn++;
          const kn = `n${newLn}`;
          keys = [kn];
          left = pad;
          right = rowHtml("r add" + commented(kn), [newLn], "+", paint(NEW[r.n], null), kn);
        }
        html += `<div class="srow">${left}${right}</div>` + keys.map(box).join("");
      });
      diff.innerHTML = `<div class="split"><div class="split-labels"><span>Before</span><span>After</span></div>${html}</div>`;
    }

    function renderUnified() {
      let html = "", newLn = 0;
      const firstOf = {};
      ROWS.forEach((r, i) => { if (r.h >= 0 && firstOf[r.h] === undefined) firstOf[r.h] = i; });
      ROWS.forEach((r, i) => {
        const on = r.h < 0 || state.kept[r.h];
        if (r.h >= 0 && firstOf[r.h] === i) html += header(r.h, newLn);
        if (r.type === "ctx" || !on) {
          if (r.o === null) return;
          newLn++;
          const key = `n${newLn}`;
          html += rowHtml(commented(key).trim(), [r.o + 1, newLn], " ", paint(OLD[r.o], null), key) + box(key);
          return;
        }
        if (r.type === "chg") {
          const [mo, mn] = changed(OLD[r.o], NEW[r.n]);
          const ko = `o${r.o}`;
          html += rowHtml("del" + commented(ko), [r.o + 1, null], "−", paint(OLD[r.o], mo, "w-del"), ko) + box(ko);
          newLn++;
          const kn = `n${newLn}`;
          html += rowHtml("add" + commented(kn), [null, newLn], "+", paint(NEW[r.n], mn, "w-add"), kn) + box(kn);
        } else if (r.type === "add") {
          newLn++;
          const kn = `n${newLn}`;
          html += rowHtml("add" + commented(kn), [null, newLn], "+", paint(NEW[r.n], null), kn) + box(kn);
        }
      });
      diff.innerHTML = `<div class="unified">${html}</div>`;
    }

    function counts() {
      let add = 0, del = 0, kept = 0;
      for (let h = 0; h < HUNKS; h++) {
        if (!state.kept[h]) continue;
        kept++;
        for (const r of ROWS) if (r.h === h) {
          if (r.type === "chg") { add++; del++; }
          if (r.type === "add") add++;
        }
      }
      $(".js-hunks", review).textContent = `${kept} of ${HUNKS} hunks`;
      $(".js-add", review).textContent = `+${add}`;
      $(".js-del", review).textContent = `−${del}`;
      const n = state.queue.length;
      $(".js-queue-label", review).lastChild.textContent = n ? ` ${n} comment${n > 1 ? "s" : ""} queued` : " No comments queued";
      $(".js-send", review).disabled = n === 0;
    }

    function render(focusKey) {
      if (state.layout === "split") renderSplit(); else renderUnified();
      $$("[data-layout]", review).forEach(b => b.setAttribute("aria-pressed", String(b.dataset.layout === state.layout)));
      counts();
      const input = $(".comment-box input", diff);
      if (input) input.focus();
      else if (focusKey) { const row = $(`.row[data-key="${focusKey}"]`, diff); if (row) row.focus(); }
    }

    review.addEventListener("click", e => {
      const layout = e.target.closest("[data-layout]");
      if (layout) { state.layout = layout.dataset.layout; state.open = null; render(); return; }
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
    review.addEventListener("change", e => {
      const t = e.target;
      const h = t.dataset.keep;
      if (h === undefined) return;
      state.kept[+h] = t.checked;
      state.open = null;
      render();
      const again = $(`[data-keep="${h}"]`, diff);
      if (again) again.focus();
    });
    diff.addEventListener("keydown", e => {
      const box = e.target.closest(".comment-box");
      if (box) {
        if (e.key === "Escape") { const key = box.dataset.for; state.open = null; render(key); }
        if (e.key === "Enter" && e.target.tagName === "INPUT") { e.preventDefault(); $('[data-act="add"]', box).click(); }
        return;
      }
      const rows = $$(state.layout === "split" ? ".row.r" : ".row:not(.pad)", diff);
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
    narrow.addEventListener("change", () => { state.layout = narrow.matches ? "unified" : "split"; render(); });
    render();
  }

  /* Tabs */
  const tabs = $$('[role="tab"]');
  function select(tab, focus) {
    tabs.forEach(t => {
      const on = t === tab;
      t.setAttribute("aria-selected", String(on));
      t.tabIndex = on ? 0 : -1;
      $("#" + t.getAttribute("aria-controls")).hidden = !on;
    });
    if (focus) tab.focus();
  }
  tabs.forEach((t, i) => {
    t.addEventListener("click", () => select(t));
    t.addEventListener("keydown", e => {
      const step = { ArrowRight: 1, ArrowLeft: -1 }[e.key];
      if (step) { e.preventDefault(); select(tabs[(i + step + tabs.length) % tabs.length], true); }
      if (e.key === "Home") { e.preventDefault(); select(tabs[0], true); }
      if (e.key === "End") { e.preventDefault(); select(tabs[tabs.length - 1], true); }
    });
  });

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
    { id: "linux-x86_64", os: "Linux", name: "Linux · x86_64", suffix: "-linux-x86_64.AppImage", tab: "tab-linux" },
    { id: "linux-aarch64", os: "Linux", name: "Linux · aarch64", suffix: "-linux-aarch64.AppImage", tab: "tab-linux" },
    { id: "windows-x64", os: "Windows", name: "Windows x64 · preview", suffix: "-windows-x64.zip", tab: "tab-win" }
  ];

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
    const res = await fetch(`https://api.github.com/repos/${REPO}/releases/latest`, { headers: { Accept: "application/vnd.github+json" } });
    if (res.status === 404) return null;
    if (!res.ok) throw new Error(String(res.status));
    return res.json();
  }

  (async () => {
    const mine = await detect();
    const target = TARGETS.find(t => t.id === mine);
    if (target) {
      $(".js-dl-for").textContent = `Detected: ${target.name}`;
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
    const version = (rel.tag_name || "").replace(/^v/, "");
    const asset = t => rel.assets.find(a => a.name.endsWith(t.suffix));
    rows.innerHTML = TARGETS.map(t => {
      const a = asset(t);
      const file = a ? `<a href="${a.browser_download_url}"><code>${esc(a.name)}</code></a>` : "<code>not in this release</code>";
      const size = a ? mb(a.size) : "—";
      return `<tr class="${t.id === mine ? "mine" : ""}"><td>${t.name}</td><td>${file}</td><td class="num">${size}</td></tr>`;
    }).join("");
    const sums = rel.assets.find(a => a.name === "SHA256SUMS");
    if (sums) $(".js-sums").href = sums.browser_download_url;
    $(".js-release-line").textContent = `Version ${version}, published ${new Date(rel.published_at).toLocaleDateString(undefined, { year: "numeric", month: "long", day: "numeric" })}. Each build carries its own Java runtime.`;
    const a = target && asset(target);
    if (a) {
      $$(".js-dl").forEach(link => { link.href = a.browser_download_url; });
      $$(".js-dl-label").forEach(s => { s.textContent = `Download for ${target.os}`; });
      const other = target.id === "macos-arm64" ? TARGETS[1] : target.id === "macos-x64" ? TARGETS[0] : null;
      const otherAsset = other && asset(other);
      $(".js-dl-meta").innerHTML = `${esc(target.name)} · ${mb(a.size)} · v${esc(version)}` +
        (otherAsset ? ` · <a href="${otherAsset.browser_download_url}">${other.id === "macos-x64" ? "Intel Mac?" : "Apple silicon?"}</a>` : "");
      $(".js-dl-note").textContent = `Version ${version} · ${target.name} · ${mb(a.size)}. Free and Apache-2.0.`;
    } else {
      $$(".js-dl").forEach(link => { link.href = "#download"; });
      $(".js-dl-meta").textContent = `Version ${version}: choose your build from the list.`;
    }
  })();
})();
