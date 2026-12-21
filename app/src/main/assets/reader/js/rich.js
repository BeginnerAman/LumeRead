/* Lazy-Loaded Optional Rich Content: Mermaid Diagrams & KaTeX Math */
import { sanitizeSvg } from "./markdown.js";

const DISPLAY_MATH_RE = /\$\$([\s\S]+?)\$\$/;
const INLINE_MATH_RE = /(^|[^\\$])\$(?!\s)([^$\n]+?)(?<!\s)\$(?!\$)/;

let katexPromise = null;
let mermaidPromise = null;
let mermaidCounter = 0;

function mapThemeToMermaid(theme) {
  if (theme === "light") return "default";
  if (theme === "sepia") return "neutral";
  return "dark";
}

function shouldSkipMathNode(node, root) {
  let parent = node.parentElement;
  while (parent && parent !== root) {
    const tag = parent.tagName;
    if (
      tag === "PRE" || tag === "CODE" || tag === "MARK" ||
      tag === "SCRIPT" || tag === "STYLE" ||
      parent.classList.contains("katex") ||
      parent.classList.contains("mermaid-wrap") ||
      parent.classList.contains("copy-btn") ||
      parent.classList.contains("heading-anchor") ||
      parent.classList.contains("code-block__header")
    ) return true;
    parent = parent.parentElement;
  }
  return false;
}

function loadStylesheetOnce(id, href) {
  if (document.getElementById(id)) return;
  const link = document.createElement("link");
  link.id = id;
  link.rel = "stylesheet";
  link.href = href;
  document.head.appendChild(link);
}

function loadKatex() {
  if (katexPromise) return katexPromise;
  loadStylesheetOnce("katex-css", "./vendor/lazy/katex/katex.min.css");
  katexPromise = import("../vendor/lazy/katex/katex.mjs").then((m) => m.default || m);
  katexPromise.catch(() => { katexPromise = null; });
  return katexPromise;
}

function loadMermaid() {
  if (mermaidPromise) return mermaidPromise;
  if (window.mermaid) {
    mermaidPromise = Promise.resolve(window.mermaid);
    return mermaidPromise;
  }
  mermaidPromise = new Promise((resolve, reject) => {
    const script = document.createElement("script");
    script.src = "./vendor/lazy/mermaid.min.js";
    script.defer = true;
    script.onload = () => window.mermaid ? resolve(window.mermaid) : reject(new Error("Mermaid missing"));
    script.onerror = () => { mermaidPromise = null; reject(new Error("Mermaid load failed")); };
    document.head.appendChild(script);
  });
  return mermaidPromise;
}

export function hasMermaidBlocks(article) {
  return Boolean(article.querySelector("code.language-mermaid"));
}

export function hasMathDelimiters(article) {
  const walker = document.createTreeWalker(article, NodeFilter.SHOW_TEXT, {
    acceptNode(node) {
      if (!node.nodeValue || !node.nodeValue.includes("$")) return NodeFilter.FILTER_SKIP;
      if (shouldSkipMathNode(node, article)) return NodeFilter.FILTER_REJECT;
      return NodeFilter.FILTER_ACCEPT;
    }
  });
  while (walker.nextNode()) {
    const v = walker.currentNode.nodeValue;
    if (DISPLAY_MATH_RE.test(v) || INLINE_MATH_RE.test(v)) return true;
  }
  return false;
}

function splitMathSegments(text) {
  const re = /(\$\$[\s\S]+?\$\$|(?<![\\$])\$(?!\s)[^$\n]+?(?<!\s)\$(?!\$))/g;
  const parts = [];
  let last = 0;
  let m;
  while ((m = re.exec(text)) !== null) {
    if (m.index > last) parts.push({ type: "text", value: text.slice(last, m.index) });
    const tok = m[0];
    if (tok.startsWith("$$") && tok.endsWith("$$")) {
      parts.push({ type: "math", display: true, value: tok.slice(2, -2).trim() });
    } else {
      parts.push({ type: "math", display: false, value: tok.slice(1, -1).trim() });
    }
    last = m.index + tok.length;
  }
  if (last < text.length) parts.push({ type: "text", value: text.slice(last) });
  return parts;
}

async function renderMath(article) {
  if (!hasMathDelimiters(article)) return;
  const katex = await loadKatex();
  const nodes = [];
  const walker = document.createTreeWalker(article, NodeFilter.SHOW_TEXT, {
    acceptNode(node) {
      if (!node.nodeValue || !node.nodeValue.includes("$")) return NodeFilter.FILTER_SKIP;
      if (shouldSkipMathNode(node, article)) return NodeFilter.FILTER_REJECT;
      return NodeFilter.FILTER_ACCEPT;
    }
  });
  while (walker.nextNode()) nodes.push(walker.currentNode);

  nodes.forEach((node) => {
    const text = node.nodeValue;
    if (!DISPLAY_MATH_RE.test(text) && !INLINE_MATH_RE.test(text)) return;
    const segs = splitMathSegments(text);
    if (!segs.some((s) => s.type === "math")) return;

    const frag = document.createDocumentFragment();
    segs.forEach((seg) => {
      if (seg.type === "text" || !seg.value) {
        frag.appendChild(document.createTextNode(seg.value || ""));
        return;
      }
      const el = document.createElement(seg.display ? "div" : "span");
      el.className = seg.display ? "math-display" : "math-inline";
      try {
        katex.render(seg.value, el, { displayMode: seg.display, throwOnError: true, strict: "ignore", trust: false });
      } catch {
        el.textContent = seg.display ? `$$${seg.value}$$` : `$${seg.value}$`;
      }
      frag.appendChild(el);
    });
    if (node.parentNode) node.parentNode.replaceChild(frag, node);
  });
}

export async function renderMermaidBlocks(article, theme) {
  const blocks = Array.from(article.querySelectorAll(".code-block")).filter(
    (b) => b.dataset.mermaidSource || b.querySelector("code.language-mermaid")
  );
  if (!blocks.length) return;

  const mermaid = await loadMermaid();
  mermaid.initialize({
    startOnLoad: false,
    securityLevel: "strict",
    theme: mapThemeToMermaid(theme),
    fontFamily: "system-ui, -apple-system, sans-serif"
  });

  for (const block of blocks) {
    if (!block.dataset.mermaidSource) {
      const code = block.querySelector("code.language-mermaid");
      block.dataset.mermaidSource = code ? code.textContent || "" : "";
    }
    const source = block.dataset.mermaidSource.trim();
    if (!source) continue;

    let wrap = block.querySelector(".mermaid-wrap");
    if (!wrap) {
      wrap = document.createElement("div");
      wrap.className = "mermaid-wrap";
      block.appendChild(wrap);
    }
    const pre = block.querySelector("pre");
    mermaidCounter += 1;
    const renderId = `lr-mermaid-${mermaidCounter}`;
    try {
      const res = await mermaid.render(renderId, source);
      wrap.innerHTML = sanitizeSvg(res.svg);
      wrap.hidden = false;
      if (pre) pre.hidden = true;
    } catch {
      const tmp = document.getElementById(`d${renderId}`);
      if (tmp) tmp.remove();
      wrap.replaceChildren();
      wrap.hidden = true;
      if (pre) pre.hidden = false;
    }
  }
}

export async function enhanceRichContent(article, theme) {
  const needsMermaid = hasMermaidBlocks(article);
  const needsMath = hasMathDelimiters(article);
  if (!needsMermaid && !needsMath) return;

  const tasks = [];
  if (needsMath) tasks.push(renderMath(article).catch(() => {}));
  if (needsMermaid) tasks.push(renderMermaidBlocks(article, theme).catch(() => {}));
  await Promise.all(tasks);
}
