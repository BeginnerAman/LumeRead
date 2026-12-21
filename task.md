# LumeRead — Phase-Wise Task List

> **Status:** **`v1.1.0` Released & Verified** (all audit upgrades complete, release APK **`2,122,752 B` / ~2.02 MB**).

- **App / Repo:** `LumeRead` (`BeginnerAman/LumeRead`, public)
- **Local Folder:** `c:\Users\Aman\Downloads\Fun\LumeRead`
- **Build Method:** 100% Cloud Build via GitHub Actions (zero Android Studio / SDK / Gradle on laptop)

---

## Completed Milestones (v0.1.1 → v1.1.0)
- [x] **Phase 0:** Foundation, specs, `task.md`, `tracker.md`, public repo (`5f9b313`)
- [x] **Phase 1:** Android Kotlin skeleton + cloud CI (`v0.1.1`, Release `624,790 B`)
- [x] **Phase 2:** Unified data layer, incremental scan, Apple-glass library UI (`c5c30cf`)
- [x] **Phase 3:** Native PDF reader + dual-path clickable links (`4668e1f`)
- [x] **Phase 4 & 5:** Offline MD/TXT lazy `WebView`, `KaTeX`, `Mermaid`, native ZIP (`b68b034`)
- [x] **Phase 6:** Audit, hardening, `v1.0.0` release (`2,111,144 B`)
- [x] **Patch v1.0.1:** Context-aware Add pill, inline category Import, smart empty states (`2,113,328 B`)

---

## v1.1.0 — Full Audit Upgrade Checklist (All Complete)

### A. PDF Engine & Clickable Links
- [x] **PDF-01:** Wired `safeInflate()` in `PdfAnnotationParser.kt` for `/FlateDecode` `/ObjStm` compressed object streams
- [x] **PDF-02:** Multi-step internal link back-jump stack (`PdfBackStack.kt`, max 5 jumps)
- [x] **PDF-03:** Optional subtle **Link Highlight toggle** (`ic_link.xml` + `PdfLinkOverlayView.kt`)

### B. Markdown, Text & ZIP Reader
- [x] **MD-01:** Raw HTML `<img src="./...">` rewrite inside ZIP bundles + clean reset on ZIP switch
- [x] **UX-05:** Slim landscape layout `res/layout-land/activity_text_reader.xml` + IME Search/Enter jumps to next match
- [x] **SEC-01:** `onRenderProcessGone()` low-RAM WebView crash-safety recovery

### C. Library UX, Reliability & Performance
- [x] **UX-01:** `OnBackPressedCallback` in both `MainActivity` and `TextDocReaderActivity`
- [x] **UX-02:** `AndroidManifest.xml` `pathPattern` intent filters for `*.md`, `*.markdown`, `*.mdown`, `*.zip` (`application/octet-stream`)
- [x] **UX-03:** **Share** action (`ShareHelper.kt` via `FileProvider`) in Library + PDF reader + MD/TXT reader
- [x] **UX-04:** **Batch Delete** button (`btnSelDelete`) in `MainActivity` multi-select bar
- [x] **UX-06:** Stale deleted-file cache pruning on `onResume()`
- [x] **PERF-01:** In-memory cache inside `DocStore.kt` skipping redundant JSON parses

### D. Tests, Version & Release
- [x] Unit tests: `PdfObjStmParserTest` + `PdfBackStackTest` (8/8 test suites green)
- [x] Local validation: XML (62 files, 0 errors), JS syntax (3/3 OK), drawable/color refs OK
- [x] Released `v1.1.0` (`10ef6bc`, CI run `50798300333`) — Release **`2,122,752 B` (~2.02 MB)** / Debug **`5,439,128 B` (~5.19 MB)**
