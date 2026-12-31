/* LumeRead Offline Reader Controller (talks strictly to NativeBridge) */
import { renderMarkdown } from "./markdown.js";
import { enhanceRichContent, renderMermaidBlocks } from "./rich.js";

const articleEl = document.getElementById("article");
const plainEl = document.getElementById("plain");

let currentTheme = "dark";
let isPlainMode = false;
let searchMarks = [];
let activeMarkIdx = -1;
let scrollTimer = null;

function bridge() {
  return window.NativeBridge || null;
}

function activeRoot() {
  return isPlainMode ? plainEl : articleEl;
}

function applyPrefs(prefs) {
  if (!prefs) return;
  if (prefs.theme) {
    currentTheme = prefs.theme;
    document.documentElement.setAttribute("data-theme", currentTheme);
    if (!isPlainMode && articleEl.querySelector(".mermaid-wrap")) {
      renderMermaidBlocks(articleEl, currentTheme).catch(() => {});
    }
  }
  if (prefs.fontSize) {
    document.documentElement.style.setProperty("--reader-font-size", `${prefs.fontSize}px`);
  }
  if (prefs.lineHeight) {
    document.documentElement.style.setProperty("--reader-line-height", String(prefs.lineHeight));
  }
  if (typeof prefs.focus === "boolean") {
    document.body.classList.toggle("is-focus", prefs.focus);
  }
  if (typeof prefs.txtMono === "boolean") {
    plainEl.classList.toggle("is-mono", prefs.txtMono);
    plainEl.classList.toggle("is-wrap", !prefs.txtMono);
  }
}

function scrollToAnchor(rawHash) {
  const clean = decodeURIComponent((rawHash || "").replace(/^#/, ""));
  if (!clean) return;
  const target = document.getElementById(clean);
  if (!target) return;
  target.scrollIntoView({ behavior: "smooth", block: "start" });
  target.classList.remove("anchor-flash");
  void target.offsetWidth;
  target.classList.add("anchor-flash");
}

function clearSearch() {
  const root = activeRoot();
  const marks = root.querySelectorAll("mark.search-mark");
  marks.forEach((mark) => {
    const parent = mark.parentNode;
    if (!parent) return;
    parent.replaceChild(document.createTextNode(mark.textContent || ""), mark);
    parent.normalize();
  });
  searchMarks = [];
  activeMarkIdx = -1;
  bridge()?.onSearchCount?.(0, 0);
}

function setActiveMark(idx) {
  if (!searchMarks.length) {
    activeMarkIdx = -1;
    bridge()?.onSearchCount?.(0, 0);
    return;
  }
  if (activeMarkIdx >= 0 && searchMarks[activeMarkIdx]) {
    searchMarks[activeMarkIdx].classList.remove("search-mark--active");
  }
  activeMarkIdx = ((idx % searchMarks.length) + searchMarks.length) % searchMarks.length;
  const el = searchMarks[activeMarkIdx];
  el.classList.add("search-mark--active");
  el.scrollIntoView({ behavior: "smooth", block: "center" });
  bridge()?.onSearchCount?.(activeMarkIdx + 1, searchMarks.length);
}

function runSearch(query) {
  clearSearch();
  const q = (query || "").trim();
  if (!q) return;

  const lowerQ = q.toLowerCase();
  const root = activeRoot();
  const textNodes = [];
  const MAX_MARKS = 400;
  let estimatedMatches = 0;
  const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, {
    acceptNode(node) {
      if (estimatedMatches >= MAX_MARKS) return NodeFilter.FILTER_REJECT;
      if (!node.nodeValue || !node.nodeValue.toLowerCase().includes(lowerQ)) {
        return NodeFilter.FILTER_SKIP;
      }
      const p = node.parentElement;
      if (p && (p.classList.contains("copy-btn") || p.classList.contains("heading-anchor"))) {
        return NodeFilter.FILTER_REJECT;
      }
      return NodeFilter.FILTER_ACCEPT;
    }
  });
  while (walker.nextNode() && estimatedMatches < MAX_MARKS) {
    textNodes.push(walker.currentNode);
    estimatedMatches += 1;
  }

  for (const node of textNodes) {
    if (searchMarks.length >= MAX_MARKS) break;
    const text = node.nodeValue;
    const lower = text.toLowerCase();
    let idx = lower.indexOf(lowerQ);
    if (idx < 0) continue;

    const frag = document.createDocumentFragment();
    let last = 0;
    while (idx >= 0 && searchMarks.length < MAX_MARKS) {
      if (idx > last) frag.appendChild(document.createTextNode(text.slice(last, idx)));
      const mark = document.createElement("mark");
      mark.className = "search-mark";
      mark.textContent = text.slice(idx, idx + q.length);
      frag.appendChild(mark);
      searchMarks.push(mark);
      last = idx + q.length;
      idx = lower.indexOf(lowerQ, last);
    }
    if (last < text.length) frag.appendChild(document.createTextNode(text.slice(last)));
    node.parentNode?.replaceChild(frag, node);
  }
  if (searchMarks.length > 0) setActiveMark(0);
  else bridge()?.onSearchCount?.(0, 0);
}

function reportScrollProgress() {
  const maxScroll = Math.max(0, document.documentElement.scrollHeight - window.innerHeight);
  const y = Math.max(0, Math.round(window.scrollY || 0));
  const pct = maxScroll > 0 ? Math.min(100, Math.round((y / maxScroll) * 100)) : 0;
  bridge()?.onScrollProgress?.(pct, y);
}

window.addEventListener("scroll", () => {
  if (scrollTimer) clearTimeout(scrollTimer);
  scrollTimer = setTimeout(reportScrollProgress, 180);
}, { passive: true });

document.addEventListener("click", (e) => {
  const copyBtn = e.target.closest?.(".copy-btn");
  if (copyBtn) {
    const code = copyBtn.closest(".code-block")?.querySelector("pre code");
    if (code) {
      bridge()?.copyText?.(code.textContent || "");
      copyBtn.textContent = "Copied";
      copyBtn.classList.add("copy-btn--copied");
      setTimeout(() => {
        copyBtn.textContent = "Copy";
        copyBtn.classList.remove("copy-btn--copied");
      }, 1400);
    }
    return;
  }

  const link = e.target.closest?.("a[href]");
  if (link) {
    const href = link.getAttribute("href") || "";
    if (href.startsWith("#")) {
      e.preventDefault();
      scrollToAnchor(href);
      return;
    }
    e.preventDefault();
    bridge()?.openExternalUrl?.(href);
    return;
  }

  // Only toggle focus chrome when user tapped empty reading space (not selecting text)
  const sel = window.getSelection?.()?.toString();
  if (!sel && !e.target.closest?.("pre, code, table, summary")) {
    bridge()?.onSingleTap?.();
  }
});

window.LumeRead = {
  applyPrefs,
  scrollToAnchor,
  search: runSearch,
  nextMatch: () => setActiveMark(activeMarkIdx + 1),
  prevMatch: () => setActiveMark(activeMarkIdx - 1),
  clearSearch,
  restoreScroll(scrollY, scrollPct) {
    requestAnimationFrame(() => {
      if (scrollY > 0) {
        window.scrollTo(0, scrollY);
      } else if (scrollPct > 0) {
        const maxScroll = Math.max(0, document.documentElement.scrollHeight - window.innerHeight);
        window.scrollTo(0, Math.round((maxScroll * scrollPct) / 100));
      }
    });
  },
  boot() {
    const b = bridge();
    if (!b) return;
    try {
      const rawMeta = b.getDocMetaJson?.() || "{}";
      const meta = JSON.parse(rawMeta);
      const content = b.getDocContent?.() || "";
      isPlainMode = meta.mode === "txt";
      applyPrefs(meta.prefs || {});

      if (isPlainMode) {
        articleEl.hidden = true;
        plainEl.hidden = false;
        plainEl.textContent = content;
        b.onTocReady?.("[]");
      } else {
        plainEl.hidden = true;
        articleEl.hidden = false;
        const { html, toc } = renderMarkdown(content, meta.zipBaseDir ?? null);
        articleEl.innerHTML = html;
        b.onTocReady?.(JSON.stringify(toc));
        enhanceRichContent(articleEl, currentTheme).then(() => {
          if (meta.scrollY > 0 || meta.scrollPct > 0) {
            window.LumeRead.restoreScroll(meta.scrollY || 0, meta.scrollPct || 0);
          }
        });
      }

      if (meta.scrollY > 0 || meta.scrollPct > 0) {
        window.LumeRead.restoreScroll(meta.scrollY || 0, meta.scrollPct || 0);
        // Re-verify once after lazy images settle
        setTimeout(() => {
          window.LumeRead.restoreScroll(meta.scrollY || 0, meta.scrollPct || 0);
        }, 350);
      }
    } catch (err) {
      articleEl.hidden = true;
      plainEl.hidden = false;
      plainEl.textContent = "Unable to render this document safely.";
      b.onTocReady?.("[]");
    }
  }
};

window.LumeRead.boot();
