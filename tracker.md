# LumeRead — Project Tracker

> Single source of truth for progress, measurements, decisions, and risks.

## 1. Current Status
- **Active Phase:** Complete — **`v1.0.1` Released**
- **Repository:** https://github.com/BeginnerAman/LumeRead *(public)*
- **Latest Release:** https://github.com/BeginnerAman/LumeRead/releases/tag/v1.0.1
- **Source Footprint:** 21 Kotlin source files, 6 JVM test suites, 3 offline JS modules, 59 XML resources
- **Static Audit:** `0` security / battery / performance issues

## 2. Phase Log

| Phase | Title | Status | Commit | CI Run | Result | APK Build |
| --- | --- | --- | --- | --- | --- | --- |
| Phase 0 | Foundation, Specs & Repo Setup | Done | `5f9b313` | — | Verified | — |
| Phase 1 | Android Skeleton & Cloud CI | Done | `f5ba029` | `50781933320` | Pass | `v0.1.1` (Release `624,790 B` / Debug `3,733,172 B`) |
| Phase 2 | Unified Data & Glass Library UI | Done | `c5c30cf` | `50783122359` | Pass (1m 15s) | Skipped (test-only) |
| Phase 3 | Native PDF Reader + Clickable Links | Done | `4668e1f` | `50783510431` | Pass (59s) | Skipped (test-only) |
| Phase 4 | Offline MD & TXT Engine (Lazy WebView) | Done | `b68b034` | `50783950462` | Pass (1m 7s) | Skipped (test-only) |
| Phase 5 | KaTeX, Mermaid & Native ZIP Images | Done | `b68b034` | `50783950462` | Pass (1m 7s) | Skipped (test-only) |
| Phase 6 | Audit, Hardening & v1.0.0 Release | Done | `b171b90` / `v1.0.0` | `50784295659` | Pass (2m 37s total) | Release `2,111,144 B` / Debug `5,418,637 B` |
| Patch v1.0.1 | Context-aware Add Pill & Category Import | Done | `b5774df` / `v1.0.1` | `50788970464` | Pass | Release **`2,113,328 B` (~2.02 MB)** / Debug **`5,423,233 B` (~5.17 MB)** |

## 3. Target Performance & Size Budget

| Metric | Target | Current |
| --- | --- | --- |
| Release APK Size (core skeleton, Phase 1) | ≤ 1.0 MB | `624,790 B` (~610 KB) |
| Release APK Size (full app + KaTeX + Mermaid) | ≤ 3.5 MB | **`2,111,144 B` (~2.01 MB)** ✅ |
| Idle Library Background Services / Wake Locks | `0` | `0` |
| Extra PDF Engine / Link Library | `0 KB` | `0 KB` (built-in `PdfRenderer` + pure-Kotlin `/Annots`) |
| Extra ZIP Library | `0 KB` | `0 KB` (built-in `java.util.zip`) |
| Margin-Crop Buffer Memory | `~8 KB` | `~8 KB` single-row buffer |
| WebView Memory on Library / PDF Session | `0 MB` | `0 MB` (lazy-created & destroyed) |
| Permanent CSS `will-change` declarations | `0` | `0` |

## 4. Key Architectural Decisions

| ID | Decision | Reason |
| --- | --- | --- |
| D-01 | Native Android Kotlin + XML ViewBinding | Smallest APK, lowest RAM/CPU/battery, proven `LumePDF` foundation |
| D-02 | `PdfRenderer` + bounded LRU cache + 8 KB row crop | Zero bloat, OOM-safe even on 2–3 GB RAM devices |
| D-03 | Dual-path PDF links (API 35+ native + API 24–34 Kotlin parser) | Clickable links on Android 7–15+ with 0 KB extra library |
| D-04 | Lazy `WebView` + `WebViewAssetLoader` | Full offline MD/TXT engine with 0 MB cost during Library/PDF use |
| D-05 | Lazy-loaded `KaTeX` & `Mermaid` | 0 ms / 0 MB runtime cost unless a doc uses math/diagrams |
| D-06 | Native `java.util.zip` instead of JS `fflate` | Saves ~89 KB raw JS, streams entries safely with Zip Slip guards |
| D-07 | Hardened defaults (`allowBackup="false"`, `usesCleartextTraffic="false"`, `DOMPurify`, CSP, `SafeUrlValidator`) | Defense-in-depth for untrusted external PDFs, MD, and ZIP files |
| D-08 | Test-only CI on `main`, APK builds on `v*` tags / manual dispatch | Fast ~1 min feedback per phase without wasting build time |
