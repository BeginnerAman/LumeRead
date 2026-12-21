# LumeRead — Project Tracker

> Single source of truth for progress, measurements, decisions, and risks. Updated at the end of every phase.

## 1. Current Status
- **Active Phase:** Phase 0 — Foundation, Specs & Public Repo Setup
- **Overall Progress:** Phase 0 complete (awaiting user approval for Phase 1)
- **Repository:** https://github.com/BeginnerAman/LumeRead *(public)*
- **Latest Release APK:** *(pending Phase 1)*

## 2. Phase Log

| Phase | Title | Status | Commit / Tag | Unit Tests | Release APK | Debug APK | User Approved Next |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Phase 0 | Foundation, Specs & Repo Setup | Done | initial | N/A (docs only) | N/A | N/A | Waiting |
| Phase 1 | Android Skeleton & Cloud CI | Pending | — | — | — | — | — |
| Phase 2 | Unified Data & Glass Library UI | Pending | — | — | — | — | — |
| Phase 3 | Native PDF Reader + Clickable Links | Pending | — | — | — | — | — |
| Phase 4 | Offline MD & TXT Engine (Lazy WebView) | Pending | — | — | — | — | — |
| Phase 5 | KaTeX, Mermaid & Native ZIP Images | Pending | — | — | — | — | — |
| Phase 6 | Audit, Hardening & v1.0.0 Release | Pending | — | — | — | — | — |

## 3. Target Performance & Size Budget

| Metric | Target | Current |
| --- | --- | --- |
| Release APK Size (core + lazy KaTeX & Mermaid) | ≤ 3.0 MB | TBD (Phase 1+) |
| Release APK Size (native core before Phase 5 assets) | ≤ 1.6 MB | TBD (Phase 1–4) |
| Idle Library Background Services / Wake Locks | `0` | `0` (by design) |
| Extra PDF Engine Library Size | `0 KB` (built-in `PdfRenderer` + pure-Kotlin `/Annots`) | `0 KB` |
| Extra ZIP Library Size | `0 KB` (built-in `java.util.zip`) | `0 KB` |
| Margin-Crop Buffer Memory | `~8 KB` single-row buffer | Planned (Phase 3) |
| WebView Memory on PDF-only Session | `0 MB` (never instantiated) | Planned (Phase 4) |

## 4. Key Architectural Decisions

| ID | Decision | Reason |
| --- | --- | --- |
| D-01 | Native Android Kotlin + XML ViewBinding (no Compose/Flutter) | Minimum APK size, lowest RAM/CPU/battery, matches proven `LumePDF` base (~815 KB) |
| D-02 | Reuse `LumePDF` `PdfRenderer` + LRU cache + 8 KB margin crop | Zero bloat, OOM-safe even on 2–3 GB RAM devices |
| D-03 | Dual-path PDF clickable links (API 35+ native + API 24–34 pure-Kotlin parser) | Works across Android 7–15+ with 0 KB extra library |
| D-04 | Lazy `WebView` + `WebViewAssetLoader` for MD/TXT/ZIP | Reuses proven `ReadMD` engine offline with zero RAM impact while on Library or PDF |
| D-05 | Bundle `KaTeX` & `Mermaid` as lazy-loaded assets | Loaded only when a doc actually uses math/diagrams; 0 ms cost otherwise |
| D-06 | Native `java.util.zip` instead of JS `fflate` | Saves ~89 KB raw JS, streams entries safely without loading full ZIP into RAM |
| D-07 | Strict security defaults (`allowBackup="false"`, `DOMPurify`, CSP, no `file://`, intent hardening, Zip Slip guard) | Safe for untrusted external PDFs, Markdown, and ZIP files |
| D-08 | GitHub Actions cloud builds only | Zero heavy SDK/Gradle/Android Studio installs on the user's laptop |

## 5. Risks & Mitigations

| Risk | Severity | Mitigation |
| --- | --- | --- |
| PDF `/Annots` parsing edge cases (compressed ObjStm, malformed xref, rotated pages) | Medium | Implement strict bounds/timeout, handle common FlateDecode + xref + `/Annots` + `/Dest`, fall back gracefully to normal reading (never crash) |
| `Mermaid` bundle size (~2.57 MB raw) | Low | Compresses strongly inside APK (~750 KB); remains lazy-loaded so runtime RAM/CPU cost is 0 when unused |
| `WebView` memory retention after closing MD reader | Medium | Detach from view hierarchy, call `stopLoading()`, `loadUrl("about:blank")`, `clearHistory()`, `removeAllViews()`, and `destroy()` in `onDestroy()` |
| Android Scoped Storage restrictions (Android 11–15) | Medium | Combine MediaStore auto-scan (with graceful permission flow) + SAF `ACTION_OPEN_DOCUMENT` manual picker + proper `ACTION_VIEW` filters |
| External malicious files (XSS in MD, Zip Slip in ZIP, spoofed PDF intent extras) | High | Mandatory `DOMPurify` + strict CSP, canonical path check in `ZipDocResolver`, ignore internal extras for `ACTION_VIEW` |
| Signing keystore drift across GitHub Action runs | Low | Cache fallback debug keystore cleanly + support optional release keystore via GitHub Secrets |

## 6. Reused Source Assets Inventory
- **From `BeginnerAman/LumePDF`:** Architecture, Apple-glass drawables/styles, `PdfPageRenderer`, `ZoomableRecyclerView`, `GlassDialogs`, `CategoryChipAdapter`, CI workflow structure.
- **From `BeginnerAman/ReadMD` (`c:\Users\Aman\Downloads\Fun\ReadMD`):**
  - Core vendor (`~286 KB` raw): `marked.esm.js` (97 KB), `purify.es.mjs` (62 KB), `highlight.esm.js` (127 KB)
  - Lazy vendor (`~3.47 MB` raw): `katex/` (~900 KB incl. fonts), `mermaid.min.js` (~2.57 MB)
  - Styling/logic patterns: `tokens.css`, `markdown.css`, Unicode/Devanagari-safe slugger, TOC scroll-spy, TreeWalker search.
