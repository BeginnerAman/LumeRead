# LumeRead

**Ultra-lightweight, privacy-first, native Android document reader for PDF, Markdown (`.md`), plain text (`.txt`), and `.zip` Markdown bundles.**

Built to combine the crisp Apple-inspired glass UI and zero-bloat native PDF engine of **LumePDF** with the offline GitHub-style Markdown engine of **ReadMD** — all in a single fast app with minimal battery, CPU, and RAM usage.

## Planned Capabilities
- **Unified Library:** Auto-scan + manual file picker + Android **Open with** support, file-type filters (`All`, `PDF`, `MD`, `TXT`, `ZIP`), custom categories, date-wise grouping, sorting, search, safe delete, and auto-resume.
- **Native PDF Reader + Clickable Links:** Android built-in `PdfRenderer`, bounded LRU cache, zero-OOM ~8 KB row margin crop, pinch/double-tap zoom, night contrast mode, and dual-path clickable links (native API 35+ & pure-Kotlin `/Annots` parser for API 24–34).
- **Offline Markdown & Text Reader:** Lazy `WebView` with `marked`, `DOMPurify`, `highlight.js`, Unicode/Devanagari-safe `#anchor` links, auto TOC, in-file search, Focus Mode, Light/Dark/Sepia themes, code copy buttons, font/spacing controls, and plain-text mode.
- **Rich Content (Lazy-Loaded):** On-demand `KaTeX` math, theme-aware `Mermaid` diagrams, and streaming native `.zip` local-image resolution.
- **100% Cloud Built:** Built and unit-tested automatically on **GitHub Actions** (`release` & `debug` APKs published to GitHub Releases).

## Tracking
- See [task.md](task.md) for the phase-wise plan and test gates.
- See [tracker.md](tracker.md) for live progress, performance budget, decisions, and risks.
- See [specs/architecture.md](specs/architecture.md) for architecture and security design.

## Status
Currently in **Phase 0** (foundation, specs, and repository setup). Builds start in **Phase 1**.
