# LumeRead — Phase-Wise Task List

> **Rule:** Every phase was built, tested, and verified before moving on. Normal pushes run fast unit tests only; APK builds run on `v*` release tags.

- **App / Repo:** `LumeRead` (`BeginnerAman/LumeRead`, public)
- **Local Folder:** `c:\Users\Aman\Downloads\Fun\LumeRead`
- **Build Method:** 100% Cloud Build via GitHub Actions (zero Android Studio / SDK / Gradle on laptop)
- **Core Stack:** Native Android Kotlin + XML ViewBinding, built-in `PdfRenderer`, lazy local `WebView` for Markdown/Text

---

## Phase 0 — Foundation, Specs & Public Repo Setup
- [x] Create `LumeRead` project directory inside `c:\Users\Aman\Downloads\Fun\`
- [x] Create `task.md`, `tracker.md`, `specs/architecture.md`, `.gitignore`, `README.md`
- [x] Create public GitHub repo `BeginnerAman/LumeRead` via `gh` CLI and push Phase 0 (`5f9b313`)

## Phase 1 — Android Project Skeleton & Cloud CI Build
- [x] Gradle Kotlin DSL setup (`AGP 8.7.3`, `Kotlin 2.0.21`, `Gradle 8.10.2`, `compileSdk 35`, `minSdk 24`, R8 minify + resource shrink)
- [x] `AndroidManifest.xml`, adaptive `LumeRead` icon, Apple-style glass color tokens (`values/` + `values-night/`)
- [x] `.github/workflows/build.yml` + `DocTypeTest.kt` (`f5ba029`)
- [x] **Test Gate Passed:** Run `50781933320` green (`v0.1.1` release APK `624,790` bytes)
- [x] Optimized CI so `main` pushes run **fast unit tests only**; APKs build on `v*` tags / manual dispatch

## Phase 2 — Unified Data Layer, Auto-Scan & Glass Library UI
- [x] Models: `DocItem`, `DocType`, `DocProgress`, `SortOrder`, `TypeFilterChip`, `CategoryChip`, `DocListRow`, `DocFormatters`
- [x] `LibraryFilterEngine` (pure Kotlin testable filter/sort/date-grouping/smart badge hiding)
- [x] `DocStore` (categories, assignments, pin, rename, PDF & MD/TXT progress, incremental scan cache)
- [x] `DocScanner` (MediaStore + All Files walk + SAF picker + safe delete)
- [x] Apple-style Glass Library UI (`MainActivity` portrait + landscape, `GlassDialogs`, adapters, rounded ripple masks)
- [x] **Test Gate Passed:** `LibraryFilterEngineTest` + XML/resource check + CI run `50783122359` green (1m 15s, APK skipped)

## Phase 3 — Native PDF Reader + Clickable Links Engine
- [x] `PdfReaderActivity` (portrait + landscape), `PdfPageRenderer` (bounded LRU + ~8 KB row margin crop + per-page `PageCropMeta`)
- [x] `PdfPageAdapter` (night contrast invert), `ZoomableRecyclerView` (pinch/double-tap zoom + fling + zoom-inverted tap coords)
- [x] Dual-path clickable links (0 KB extra lib): API 35+ native `getLinkContents()` / `getGotoLinks()` + API 24–34 `PdfAnnotationParser`
- [x] `PdfLinkHitTester` (zoom + pan + margin-crop + rotation aware) + `SafeUrlValidator` + floating `← Back to Pg X` pill
- [x] External `ACTION_VIEW` intent hardening
- [x] **Test Gate Passed:** `PdfLinkParserAndHitTestTest` + `SafeUrlValidatorTest` + CI run `50783510431` green (59s, APK skipped)

## Phase 4 — Offline Markdown & Text Reader Engine (Lazy WebView)
- [x] `TextDocReaderActivity` with lazy `WebView` + full teardown in `onDestroy()`
- [x] Self-hosted `ReadMD` core (`marked.esm.js`, `purify.es.mjs`, `highlight.esm.js`, `tokens.css`, `markdown.css`)
- [x] Strict `WebViewAssetLoader` virtual HTTPS origin, zero `file://` access, strict CSP, mandatory `DOMPurify`, `@JavascriptInterface` R8 keep rule
- [x] Working `#anchor` links, auto TOC (`h1`–`h4`), in-file search, Focus mode, Light/Dark/Sepia themes, font/line-spacing controls, code `Copy`, plain-text monospace mode, scroll auto-resume
- [x] **Test Gate Passed:** JS syntax check (`node --check` 3/3 OK) + XML check + CI run `50783950462` green (1m 7s, APK skipped)

## Phase 5 — Rich Markdown Content (KaTeX, Mermaid & ZIP Images)
- [x] Lazy `KaTeX` math renderer + fonts (`assets/reader/vendor/lazy/katex/`)
- [x] Lazy theme-aware `Mermaid` renderer (`assets/reader/vendor/lazy/mermaid.min.js`) with SVG `DOMPurify` pass
- [x] Native streaming `ZipDocResolver` (`java.util.zip`, 0 KB extra lib, Zip Slip guard, size caps, README priority)
- [x] `WebViewAssetLoader` `/zip/` image streaming handler + multi-file ZIP switcher
- [x] **Test Gate Passed:** `ZipDocResolverTest` + CI run `50783950462` green

## Phase 6 — Full Audit, Hardening, Polish & v1.0.0 Release
- [x] Static security, battery & performance audit (**0 issues**)
- [x] Hardened manifest (`allowBackup="false"`, `usesCleartextTraffic="false"`), bumped `versionName = "1.0.0"` (`versionCode = 2`)
- [x] Final professional `README.md`
- [x] Push `v1.0.0` tag, verify GitHub Actions build + published `LumeRead-release.apk` (`2,111,144 B` / ~2.01 MB) & `LumeRead-debug.apk` (`5,418,637 B` / ~5.17 MB)
