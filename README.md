# LumeRead

**Ultra-lightweight, privacy-first, native Android document reader for PDF, Markdown (`.md`), plain text (`.txt`), and `.zip` Markdown bundles.**

Built by combining the Apple-inspired glass UI and zero-bloat native PDF engine of **LumePDF** with the offline GitHub-style Markdown engine of **ReadMD** — all in a single fast app tuned for low battery, CPU, and RAM usage.

## Download
- **Latest Release:** [GitHub Releases](https://github.com/BeginnerAman/LumeRead/releases)
  - `LumeRead-release.apk` — Optimized R8 release build (recommended)
  - `LumeRead-debug.apk` — Debug build

## Key Features

| Area | What You Get |
| --- | --- |
| **Unified Glass Library** | Auto-scan (incremental cache) + manual SAF picker + Android **Open with** support. File-type pills (`All`, `PDF`, `MD`, `TXT`, `ZIP`), custom categories (smart redundant-badge hiding), date-wise grouping (*Today / Yesterday / This Week / Month*), pinning, custom labels, instant search, sort options, multi-select category move, and safe delete. |
| **Native PDF Reader** | Android built-in `PdfRenderer`, bounded LRU bitmap cache (`maxMemory()` overflow guard), zero-OOM ~8 KB single-row white-margin auto-crop, jump-free pinch & double-tap zoom, smooth 2D fling, night contrast mode, keep-screen-on, page scrubber, portrait + landscape layouts. |
| **Clickable PDF Links** | Dual-path **0 KB extra library** engine: native `PdfRenderer.Page.getLinkContents()` / `getGotoLinks()` on Android 15+, and a safe pure-Kotlin `/Annots` parser (`/URI`, `/Dest`, `/GoTo`, `/Rotate`) on Android 7–14. Accurate hit-testing across zoom, pan, and margin crop, plus a floating `← Back to Pg X` jump pill. |
| **Offline Markdown & Text Reader** | **Lazy `WebView`** (instantiated only for MD/TXT/ZIP and fully destroyed on exit so PDF/Library use 0 MB WebView RAM). Self-hosted `marked`, `DOMPurify`, and `highlight.js`. Unicode/Devanagari-safe `#anchor` links, auto TOC (`h1`–`h4`), in-file search with match counter, Focus Mode, Light/Dark/Sepia themes, font size (`13–24px`), line spacing (`1.5 / 1.7 / 1.9`), one-tap code `Copy`, plain-text monospace mode, and exact scroll-position auto-resume. |
| **Lazy Rich Content** | On-demand `KaTeX` math and theme-aware `Mermaid` diagrams (loaded **only** when a document contains math or `mermaid` blocks), plus native streaming `java.util.zip` support for `.zip` bundles with relative local images. |

## Privacy & Security
- **100% offline & zero backend:** Your files never leave your device.
- **Zero background overhead:** No services, trackers, analytics, or idle wake locks.
- **Hardened Android & WebView:** `allowBackup="false"`, `usesCleartextTraffic="false"`, external `ACTION_VIEW` intent hardening, `WebViewAssetLoader` virtual origin (`file://` disabled), mandatory `DOMPurify`, strict CSP (`script-src 'self'`), and strict URL scheme allowlist (`http`, `https`, `mailto`).
- **Safe ZIP handling:** Native `ZipDocResolver` blocks Zip Slip (`../`, absolute paths, backslashes) and enforces per-entry size caps.

## Architecture & Build
- **Stack:** Native Android Kotlin, XML ViewBinding, `PdfRenderer`, `androidx.webkit` (`WebViewAssetLoader`), `java.util.zip`, R8 minify + resource shrinking.
- **Docs:** [task.md](task.md) · [tracker.md](tracker.md) · [specs/architecture.md](specs/architecture.md)
- **Cloud CI (GitHub Actions):**
  - Every push to `main` runs **fast unit tests only** (`testDebugUnitTest`).
  - Version tags (`v*`) or manual `workflow_dispatch` build `LumeRead-release.apk` & `LumeRead-debug.apk` and publish to **GitHub Releases**.
