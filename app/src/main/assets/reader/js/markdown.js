/* LumeRead Offline Markdown, Code, Table, Mermaid & KaTeX Engine */
import { Marked, Renderer } from "../vendor/marked.esm.js";
import DOMPurify from "../vendor/purify.es.mjs";
import hljs from "../vendor/highlight.esm.js";

const MAX_HLJS_BLOCK_BYTES = 32000;
const MAX_HLJS_AUTO_BYTES = 4000;
const MAX_TOTAL_HLJS_BYTES = 160000;
const SAFE_PROTOCOL_RE = /^(https?:|mailto:|#)/i;
const SAFE_IMAGE_RE = /^(https?:|data:image\/(png|jpe?g|gif|webp|svg\+xml);base64,|\/zip\/)/i;
let hooksRegistered = false;

function registerSanitizeHooks() {
  if (hooksRegistered) return;
  hooksRegistered = true;

  DOMPurify.addHook("uponSanitizeElement", (node) => {
    if (node.nodeType !== 1) return;
    if (node.tagName === "INPUT") {
      const type = (node.getAttribute("type") || "").toLowerCase();
      if (type !== "checkbox") node.remove();
      else node.setAttribute("disabled", "");
    }
  });

  DOMPurify.addHook("afterSanitizeAttributes", (node) => {
    if (node.tagName === "A") {
      const rawHref = (node.getAttribute("href") || "").trim();
      if (!rawHref) {
        node.removeAttribute("href");
        return;
      }
      if (rawHref.startsWith("#")) {
        node.removeAttribute("target");
        node.removeAttribute("rel");
        return;
      }
      if (/^(javascript|vbscript|data|file|intent|content):/i.test(rawHref)) {
        node.removeAttribute("href");
        return;
      }
      if (!SAFE_PROTOCOL_RE.test(rawHref)) {
        node.removeAttribute("href");
      }
    }

    if (node.tagName === "IMG") {
      const src = (node.getAttribute("src") || "").trim();
      if (!src || /^(javascript|vbscript|file|intent|content):/i.test(src) || !SAFE_IMAGE_RE.test(src)) {
        node.removeAttribute("src");
      }
      node.setAttribute("loading", "lazy");
      node.setAttribute("decoding", "async");
    }
  });
}

export function createHeadingSlug(rawText, slugCounts) {
  const plain = String(rawText || "")
    .replace(/<[^>]*>/g, "")
    .trim()
    .toLowerCase();

  let slug = plain
    .replace(/[^\p{L}\p{M}\p{N}\s-]/gu, "")
    .replace(/\s+/g, "-")
    .replace(/-+/g, "-")
    .replace(/^-|-$/g, "");

  if (!slug) slug = "section";

  const count = slugCounts.get(slug) || 0;
  slugCounts.set(slug, count + 1);
  return count === 0 ? slug : `${slug}-${count}`;
}

export function escapeHtml(value) {
  return String(value)
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

function extractPlainText(htmlString) {
  const tpl = document.createElement("template");
  tpl.innerHTML = htmlString;
  return tpl.content.textContent || "";
}

function resolveZipImagePath(src, zipBaseDir) {
  if (!zipBaseDir && zipBaseDir !== "") return src;
  const trimmed = (src || "").trim();
  if (!trimmed || /^(https?:|data:|#|\/)/i.test(trimmed)) return trimmed;

  const baseParts = zipBaseDir.split("/").filter(Boolean);
  const rawParts = trimmed.replace(/\\/g, "/").split("/");
  const stack = [...baseParts];
  for (const part of rawParts) {
    if (!part || part === ".") continue;
    if (part === "..") {
      if (stack.length === 0) return ""; // block traversal above zip root
      stack.pop();
    } else {
      stack.push(part);
    }
  }
  if (stack.length === 0) return "";
  return "https://appassets.androidplatform.net/zip/" + stack.map(encodeURIComponent).join("/");
}

function highlightCode(text, lang, budget) {
  const cleanLang = (lang || "").trim().split(/\s+/)[0].toLowerCase();
  if (text.length > MAX_HLJS_BLOCK_BYTES || budget.used + text.length > MAX_TOTAL_HLJS_BYTES) {
    return { html: escapeHtml(text), langLabel: cleanLang || "text" };
  }
  try {
    if (cleanLang && hljs.getLanguage(cleanLang)) {
      budget.used += text.length;
      return {
        html: hljs.highlight(text, { language: cleanLang, ignoreIllegals: true }).value,
        langLabel: cleanLang
      };
    }
    // Cap highlightAuto strictly to 4 KB to prevent multi-second CPU freezes on unlabeled code blocks
    if (!cleanLang && text.length <= MAX_HLJS_AUTO_BYTES) {
      budget.used += text.length;
      const auto = hljs.highlightAuto(text);
      return { html: auto.value, langLabel: auto.language || "text" };
    }
    return { html: escapeHtml(text), langLabel: cleanLang || "text" };
  } catch {
    return { html: escapeHtml(text), langLabel: cleanLang || "text" };
  }
}

export function sanitizeHtml(dirtyHtml) {
  registerSanitizeHooks();
  return DOMPurify.sanitize(dirtyHtml, {
    USE_PROFILES: { html: true },
    ADD_TAGS: ["input"],
    ADD_ATTR: ["id", "checked", "disabled", "type", "loading", "decoding", "aria-label"],
    FORBID_TAGS: ["script", "style", "iframe", "object", "embed", "form", "textarea", "select", "button"],
    FORBID_ATTR: ["style", "onerror", "onload", "onclick", "onmouseover"],
    ALLOW_UNKNOWN_PROTOCOLS: false
  });
}

export function sanitizeSvg(dirtySvg) {
  registerSanitizeHooks();
  return DOMPurify.sanitize(dirtySvg, {
    USE_PROFILES: { svg: true, svgFilters: true, html: true },
    ADD_TAGS: ["foreignObject"],
    FORBID_TAGS: ["script", "iframe", "object", "embed", "form", "textarea", "select"],
    FORBID_ATTR: ["onerror", "onload", "onclick", "onmouseover"],
    ALLOW_UNKNOWN_PROTOCOLS: false
  });
}

export function renderMarkdown(source, zipBaseDir = null) {
  const slugCounts = new Map();
  const toc = [];
  const hlBudget = { used: 0 };
  const renderer = new Renderer();
  const baseTable = Renderer.prototype.table;
  const baseImage = Renderer.prototype.image;

  renderer.heading = function ({ tokens, depth }) {
    const inlineHtml = this.parser.parseInline(tokens);
    const plainText = extractPlainText(inlineHtml).trim();
    const id = createHeadingSlug(plainText, slugCounts);
    if (depth >= 1 && depth <= 4) {
      toc.push({ id, text: plainText, depth });
    }
    return `<h${depth} id="${escapeHtml(id)}">${inlineHtml}<a class="heading-anchor" href="#${escapeHtml(id)}" aria-label="Link to section">#</a></h${depth}>\n`;
  };

  renderer.code = function ({ text, lang }) {
    const { html, langLabel } = highlightCode(text, lang, hlBudget);
    const safeLabel = escapeHtml(langLabel);
    const copyBtn = `<span class="copy-btn" role="button" tabindex="0" data-copy="1">Copy</span>`;
    const header = `<div class="code-block__header"><span class="code-block__lang">${safeLabel}</span>${copyBtn}</div>`;
    return `<div class="code-block">${header}<pre><code class="hljs language-${safeLabel}">${html}</code></pre></div>\n`;
  };

  renderer.table = function (token) {
    return `<div class="table-wrap">${baseTable.call(this, token)}</div>\n`;
  };

  renderer.image = function (token) {
    if (zipBaseDir !== null && token && token.href) {
      const resolved = resolveZipImagePath(token.href, zipBaseDir);
      return baseImage.call(this, { ...token, href: resolved });
    }
    return baseImage.call(this, token);
  };

  renderer.checkbox = function ({ checked }) {
    return `<input type="checkbox" disabled${checked ? " checked" : ""}>`;
  };

  // Rewrite raw HTML <img src="./..."> inside ZIP bundles too, then pass through DOMPurify safely
  const parser = new Marked({ gfm: true, breaks: false, renderer });
  let html = parser.parse(source);
  if (zipBaseDir !== null) {
    html = html.replace(/<img\b([^>]*?)\bsrc=(["'])([^"']+)\2/gi, (full, attrs, quote, rawSrc) => {
      const resolved = resolveZipImagePath(rawSrc, zipBaseDir);
      if (!resolved) return full;
      return `<img${attrs}src=${quote}${resolved}${quote}`;
    });
    html = html.replace(/src=(["'])https:\/\/appassets\.androidplatform\.net\/zip\//g, "src=$1/zip/");
  }
  const clean = sanitizeHtml(html).replace(
    /src=(["'])\/zip\//g,
    "src=$1https://appassets.androidplatform.net/zip/"
  );
  return { html: clean, toc };
}
