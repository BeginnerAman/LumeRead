# LumeRead — Phase-Wise Task List

> **Rule:** Every phase must be built, tested, and verified **before** moving on. Always ask the user for approval after finishing a phase before starting the next phase.

- **App / Repo:** `LumeRead` (`BeginnerAman/LumeRead`, public)
- **Local Folder:** `c:\Users\Aman\Downloads\Fun\LumeRead`
- **Build Method:** 100% Cloud Build via GitHub Actions (zero Android Studio / SDK / Gradle on laptop)
- **Core Stack:** Native Android Kotlin + XML ViewBinding, built-in `PdfRenderer`, lazy local `WebView` for Markdown/Text

---

## Phase 0 — Foundation, Specs & Public Repo Setup
- [x] Create `LumeRead` project directory inside `c:\Users\Aman\Downloads\Fun\`
- [x] Create `task.md` (phase-wise checklist & test gates)
- [x] Create `tracker.md` (live status, size/RAM/battery budget, decisions, risks)
- [x] Create `specs/architecture.md` (architecture, package layout, security & performance design)
- [x] Create `.gitignore` and initial `README.md`
- [x] Create public GitHub repo `BeginnerAman/LumeRead` via `gh` CLI
- [x] Initialize git, commit Phase 0, push to `origin/main`
- **Test Gate:** Verify local files, git status clean, and public repo reachable via `gh repo view`.

---

## Phase 1 — Android Project Skeleton & Cloud CI Build
- [ ] Gradle Kotlin DSL setup (`settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `app/build.gradle.kts`, `proguard-rules.pro`)
- [ ] `AndroidManifest.xml` (`com.lumeread.app`, `minSdk = 24`, `targetSdk = 35`, `allowBackup="false"`, intent filters for PDF / MD / TXT / ZIP)
- [ ] Adaptive launcher icon + Apple-style glass color tokens (`values/` + `values-night/`) + minimal `MainActivity` shell
- [ ] `.github/workflows/build.yml` (JDK 17, Gradle 8.10.2, run unit tests, build R8 release + debug APKs, upload artifacts, publish GitHub Release)
- **Test Gate:** GitHub Actions workflow passes end-to-end (unit test task green + release & debug APKs published). Record exact APK sizes in `tracker.md`.

---

## Phase 2 — Unified Data Layer, Auto-Scan & Glass Library UI
- [ ] Models: `DocItem`, `DocType` (`PDF`, `MD`, `TXT`, `ZIP`), `DocCategory`, `SortOrder`, `LibraryState`
- [ ] `DocStore`: categories, pinned items, PDF page progress, MD/TXT scroll progress, incremental scan cache
- [ ] `DocScanner`: MediaStore + SAF picker support for `.pdf`, `.md`, `.markdown`, `.txt`, `.zip`
- [ ] Apple-style Glass Library UI (`MainActivity`, portrait + landscape):
  - [ ] Type filter chips (`All`, `PDF`, `MD`, `TXT`, `ZIP`)
  - [ ] Category chips with smart redundant-badge hiding
  - [ ] Date-wise grouping (*Today / Yesterday / This Week / Month*)
  - [ ] Instant search, sort dialog, spinning refresh button feedback, clean rounded ripple masks
  - [ ] Rename, pin/unpin, assign/multi-pick categories, safe delete with confirmation
- **Test Gate:** JVM unit tests for file-type detection, sorting, date grouping, and store serialization + GitHub Actions build green + APK check.

---

## Phase 3 — Native PDF Reader + Clickable Links Engine
- [ ] Port & upgrade `PdfReaderActivity`, `PdfPageRenderer`, `PdfPageAdapter`, `ZoomableRecyclerView` from `LumePDF`
- [ ] Built-in `PdfRenderer` + bounded LRU cache (`maxMemory()` overflow guard) + ~8 KB single-row white-margin auto-crop
- [ ] Pinch/double-tap zoom, page scrubber, night contrast mode, keep-screen-on, landscape layout
- [ ] **Clickable PDF Links Engine (0 KB extra dependency):**
  - [ ] API 35+: native `PdfRenderer.Page.getLinkContents()` + `getGotoLinks()`
  - [ ] API 24–34: pure-Kotlin PDF annotation parser (`/Annots`, `/Subtype /Link`, `/Rect`, `/A /URI`, `/Dest` & `/GoTo` internal jumps, safe FlateDecode/bounds/timeout guards)
  - [ ] Accurate tap hit-testing accounting for zoom scale, pan offset, crop offset, and page orientation
  - [ ] Safe URL scheme validation (`https:`, `http:`, `mailto:` only) + subtle back-jump pill after internal jumps
- [ ] External `ACTION_VIEW` intent hardening (ignore internal extras; don't pollute library progress)
- **Test Gate:** JVM unit tests for PDF link parser (external URI, internal `/Dest`, malformed/truncated PDF safety, coordinate hit-test under zoom/crop) + GitHub Actions green + APK size check.

---

## Phase 4 — Offline Markdown & Text Reader Engine (Lazy WebView)
- [ ] `TextDocReaderActivity` with lazy `WebView` (created only when opening MD/TXT/ZIP, cleanly destroyed in `onDestroy()`)
- [ ] Bundle proven `ReadMD` core assets (`marked.esm.js`, `purify.es.mjs`, `highlight.esm.js`, `markdown.css`, Unicode/Devanagari-safe slugger)
- [ ] Strict `WebViewAssetLoader` virtual origin (`https://appassets.androidplatform.net/`), zero `file://` access, strict CSP, mandatory `DOMPurify`
- [ ] Working internal `#anchor` links (smooth scroll with sticky bar offset) + validated external link handoff
- [ ] Auto TOC drawer (`h1`–`h4`) with scroll-spy highlight
- [ ] In-file search with inline highlights, match count, prev/next navigation
- [ ] Focus mode, Light / Dark / Sepia themes (zero-flash pre-paint), font size (`14px`–`22px`), line spacing (`1.5`/`1.7`/`1.9`)
- [ ] One-tap code block `Copy` button via native `ClipboardManager` bridge
- [ ] Clean plain-text mode for `.txt` files (fast rendering, monospace/prose toggle, wrap toggle)
- [ ] Exact scroll position save/resume via `DocStore`
- **Test Gate:** JS syntax & asset integrity checks + JVM unit tests for URL/scheme validation and document routing + GitHub Actions green + APK size check.

---

## Phase 5 — Rich Markdown Content (KaTeX, Mermaid & ZIP Images)
- [ ] Lazy `KaTeX` math renderer (`assets/reader/lazy/katex/`) — loads **only** when math delimiters exist
- [ ] Lazy `Mermaid` diagram renderer (`assets/reader/lazy/mermaid.min.js`) — loads **only** when `mermaid` blocks exist, theme-aware (Light/Dark/Sepia)
- [ ] Native streaming `ZipDocResolver` (`java.util.zip.ZipFile` / `ZipInputStream`) — 0 KB extra lib, strict Zip Slip (`../`) & size guards, relative image streaming via `WebViewAssetLoader`
- [ ] Support opening `.zip` bundles containing `.md` + local images (auto-select `README.md`, single `.md`, or show picker if multiple)
- **Test Gate:** Verify zero lazy-asset loading on plain MD/TXT/PDF + JVM unit tests for `ZipDocResolver` (nested paths, traversal blocked, size limit, README priority) + GitHub Actions green + APK size check.

---

## Phase 6 — Full Audit, Hardening, Polish & v1.0.0 Release
- [ ] Security & privacy audit (intents, CSP, WebView settings, Zip Slip, `allowBackup="false"`, zero background services/trackers)
- [ ] Battery / CPU / RAM audit (LRU bounds, bitmap recycling, `WebView` teardown, incremental scan, zero permanent `will-change`/heavy blur)
- [ ] Visual polish pass (ripples, safe insets, portrait + landscape, empty/error states, Light/Dark/Sepia consistency)
- [ ] Final professional `README.md` with release link, feature table, architecture, privacy, and build info
- [ ] Publish `v1.0.0` GitHub Release with verified `LumeRead-release.apk` & `LumeRead-debug.apk`
- **Test Gate:** All unit tests green, release APK verified & downloadable from GitHub Releases, `task.md` & `tracker.md` finalized at 100%.
