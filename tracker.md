# LumeRead — Project Tracker

> Single source of truth for progress, audit scores, measurements, decisions, and releases.

## 1. Current Status
- **Active Release Track:** **`v1.1.0`** *(implementing all audit upgrades)*
- **Latest Published Release:** [v1.0.1](https://github.com/BeginnerAman/LumeRead/releases/tag/v1.0.1) (Release APK `2,113,328 B` / ~2.02 MB)
- **Repository:** https://github.com/BeginnerAman/LumeRead *(public)*
- **Audit Baseline (`v1.0.1`):** **`8.6 / 10`** → Target after `v1.1.0`: **`9.5+ / 10`**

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
| **`v1.1.0`** | **Full Audit Upgrade Bundle** | In Progress | pending | pending | pending | pending |

## 3. v1.1.0 Upgrade Matrix

| ID | Item | Area | Status |
| --- | --- | --- | --- |
| PDF-01 | FlateDecode `/ObjStm` decompression in `PdfAnnotationParser` | PDF Links | Pending |
| PDF-02 | Multi-step internal link back-jump stack (`PdfBackStack`, cap 5) | PDF UX | Pending |
| PDF-03 | Optional subtle PDF link highlight overlay & toggle | PDF UX | Pending |
| MD-01 | Raw HTML `<img src="./...">` rewrite inside ZIP + clean ZIP switch reset | MD/ZIP | Pending |
| UX-01 | `OnBackPressedCallback` in `MainActivity` & `TextDocReaderActivity` | UX | Pending |
| UX-02 | `pathPattern` intent filters (`*.md`, `*.markdown`, `*.mdown`, `*.zip`) | Android | Pending |
| UX-03 | Share file helper (`FileProvider`) in Library & Readers | UX | Pending |
| UX-04 | Batch Delete in Library multi-select bar | UX | Pending |
| UX-05 | Slim landscape layout for `TextDocReaderActivity` + Enter-to-next-match | UX | Pending |
| UX-06 | Stale deleted-file cache pruning on `onResume()` | Reliability | Pending |
| SEC-01 | `onRenderProcessGone()` graceful low-RAM WebView recovery | Reliability | Pending |
| PERF-01 | In-memory cache in `DocStore` avoiding redundant JSON parses | Perf | Pending |

## 4. Target Performance & Size Budget

| Metric | Target | Current (`v1.0.1`) |
| --- | --- | --- |
| Release APK Size | ≤ 3.5 MB | **`2,113,328 B` (~2.02 MB)** |
| Extra PDF / Link / ZIP Libraries | `0 KB` | `0 KB` |
| Margin-Crop Buffer Memory | `~8 KB` | `~8 KB` |
| Idle Background Services / Wake Locks | `0` | `0` |
| WebView Memory on Library / PDF | `0 MB` | `0 MB` |
