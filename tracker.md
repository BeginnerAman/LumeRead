# LumeRead — Project Tracker

> Single source of truth for progress, audit scores, measurements, decisions, and releases.

## 1. Current Status
- **Active Release:** **`v1.3.1`** *(Released, Permanently Signed & Live in In-App Updater)*
- **Latest Release Page:** [v1.3.1](https://github.com/BeginnerAman/LumeRead/releases/tag/v1.3.1)
- **Repository:** https://github.com/BeginnerAman/LumeRead *(public)*
- **Updated Quality Score:** **`~9.9 / 10`** *(instant permission auto-scan + permanent signing + glass in-app updater)*

## 2. Release & Phase Log

| Phase / Version | Title | Status | Commit | CI Run | Release APK | Debug APK |
| --- | --- | --- | --- | --- | --- | --- |
| Phase 0 | Foundation, Specs & Repo Setup | Done | `5f9b313` | — | — | — |
| Phase 1 / `v0.1.1` | Android Skeleton & Cloud CI | Done | `f5ba029` | `50781933320` | `624,790 B` | `3,733,172 B` |
| Phase 2 | Unified Data & Glass Library UI | Done | `c5c30cf` | `50783122359` | *(test-only)* | — |
| Phase 3 | Native PDF Reader + Clickable Links | Done | `4668e1f` | `50783510431` | *(test-only)* | — |
| Phase 4 & 5 | Offline MD/TXT, KaTeX, Mermaid & ZIP | Done | `b68b034` | `50783950462` | *(test-only)* | — |
| Phase 6 / `v1.0.0` | Audit, Hardening & Release | Done | `b171b90` | `50784295659` | `2,111,144 B` | `5,418,637 B` |
| Patch `v1.0.1` | Context-Aware Add Pill & Import | Done | `b5774df` | `50788970464` | `2,113,328 B` | `5,423,233 B` |
| **`v1.1.0`** | **Full Audit Upgrade Bundle** | Done | `10ef6bc` | `50798300333` | `2,122,752 B` | `5,439,128 B` |
| **`v1.1.1`** | **Anti-Hang Large-PDF Hotfix** | Done | `2328a36` | `50801989877` | `2,126,540 B` | `5,447,832 B` |
| **`v1.2.0`** | **2 HIGH + 4 MEDIUM + Pro UX** | Done | `a488eef` | `52927076930` | `2,129,284 B` | `5,452,392 B` |
| **`v1.3.0`** | **Permanent Signing + Glass In-App Updater** | Done | `cb9c64f` | `52930921042` | `2,139,764 B` | `5,479,146 B` |
| **`v1.3.1`** | **Instant Permission Grant Auto-Scan** | Done | `6376bc2` | `52932651946` | **`2,140,004 B` (~2.04 MB)** | **`5,479,906 B` (~5.23 MB)** |

## 3. v1.1.0 Upgrade Matrix (All Done)

| ID | Item | Area | Status |
| --- | --- | --- | --- |
| PDF-01 | FlateDecode `/ObjStm` decompression in `PdfAnnotationParser` | PDF Links | Done |
| PDF-02 | Multi-step internal link back-jump stack (`PdfBackStack`, cap 5) | PDF UX | Done |
| PDF-03 | Optional subtle PDF link highlight overlay & toggle | PDF UX | Done |
| MD-01 | Raw HTML `<img src="./...">` rewrite inside ZIP + clean ZIP switch reset | MD/ZIP | Done |
| UX-01 | `OnBackPressedCallback` in `MainActivity` & `TextDocReaderActivity` | UX | Done |
| UX-02 | `pathPattern` intent filters (`*.md`, `*.markdown`, `*.mdown`, `*.zip`) | Android | Done |
| UX-03 | Share file helper (`FileProvider`) in Library & Readers | UX | Done |
| UX-04 | Batch Delete in Library multi-select bar | UX | Done |
| UX-05 | Slim landscape layout for `TextDocReaderActivity` + Enter-to-next-match | UX | Done |
| UX-06 | Stale deleted-file cache pruning on `onResume()` | Reliability | Done |
| SEC-01 | `onRenderProcessGone()` graceful low-RAM WebView recovery | Reliability | Done |
| PERF-01 | In-memory cache in `DocStore` avoiding redundant JSON parses | Perf | Done |

## 4. Measured Performance & Size Budget (`v1.1.0`)

| Metric | Target | Current (`v1.1.0`) |
| --- | --- | --- |
| Release APK Size | ≤ 3.5 MB | **`2,122,752 B` (~2.02 MB)** (+9 KB for 12 upgrades!) |
| Extra PDF / Link / ZIP Libraries | `0 KB` | `0 KB` |
| Margin-Crop Buffer Memory | `~8 KB` | `~8 KB` |
| Idle Background Services / Wake Locks | `0` | `0` |
| WebView Memory on Library / PDF | `0 MB` | `0 MB` |
| Unit Test Suites | All green | `8 / 8` passed |
