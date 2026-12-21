# LumeRead — Phase-Wise Task List

> **Status:** `v1.0.1` released & audited (`8.6 / 10`). Building **`v1.1.0`** with all audit fixes & polish upgrades.

- **App / Repo:** `LumeRead` (`BeginnerAman/LumeRead`, public)
- **Local Folder:** `c:\Users\Aman\Downloads\Fun\LumeRead`
- **Build Method:** 100% Cloud Build via GitHub Actions (zero Android Studio / SDK / Gradle on laptop)

---

## Completed Milestones (v0.1.1 → v1.0.1)
- [x] **Phase 0:** Foundation, specs, `task.md`, `tracker.md`, public repo (`5f9b313`)
- [x] **Phase 1:** Android Kotlin skeleton + cloud CI (`v0.1.1`, Release `624,790 B`)
- [x] **Phase 2:** Unified data layer, incremental scan, Apple-glass library UI (`c5c30cf`)
- [x] **Phase 3:** Native PDF reader + dual-path clickable links (`4668e1f`)
- [x] **Phase 4 & 5:** Offline MD/TXT lazy `WebView`, `KaTeX`, `Mermaid`, native ZIP (`b68b034`)
- [x] **Phase 6:** Audit, hardening, `v1.0.0` release (`2,111,144 B`)
- [x] **Patch v1.0.1:** Context-aware Add pill, inline category Import, smart empty states (`2,113,328 B`)

---

## v1.1.0 — Full Audit Upgrade Checklist

### A. PDF Engine & Clickable Links
- [ ] **PDF-01:** Wire `safeInflate()` in `PdfAnnotationParser.kt` to decompress `/FlateDecode` `/ObjStm` compressed object streams (strict zip-bomb & bounds caps)
- [ ] **PDF-02:** Multi-step internal link back-jump stack (`PdfBackStack.kt`, max 5 jumps, stays visible cleanly instead of disappearing at 8s)
- [ ] **PDF-03:** Optional subtle **Link Highlight toggle** (`ic_link.xml` + lightweight `PdfLinkOverlayView.kt` inside `item_pdf_page.xml`)

### B. Markdown, Text & ZIP Reader
- [ ] **MD-01:** Rewrite raw HTML `<img src="./...">` inside ZIP bundles in `markdown.js` (safe DOM pass) + reset stale `tocItems`/`scrollPill` on ZIP switch
- [ ] **UX-05:** Slim landscape layout `res/layout-land/activity_text_reader.xml` + keyboard IME **Search/Enter** jumps to next match
- [ ] **SEC-01:** `onRenderProcessGone()` crash-safety override in `TextDocReaderActivity` WebViewClient (graceful recovery card)

### C. Library UX, Reliability & Performance
- [ ] **UX-01:** `OnBackPressedCallback` in both `MainActivity` (selection → search → exit) and `TextDocReaderActivity` (search → focus → exit)
- [ ] **UX-02:** `AndroidManifest.xml` `pathPattern` intent filters for `*.md`, `*.markdown`, `*.mdown`, `*.zip` when apps send `application/octet-stream`
- [ ] **UX-03:** **Share** action (`ShareHelper.kt` using `FileProvider` for local files + safe `content://` URI grant) in Library doc menu + PDF reader menu + MD/TXT reader settings
- [ ] **UX-04:** **Batch Delete** button (`btnSelDelete`) in `MainActivity` multi-select bar with confirmation dialog
- [ ] **UX-06:** Lightweight stale deleted-file pruning on `onResume()` for `filePath`-backed cached items
- [ ] **PERF-01:** In-memory cache inside `DocStore.kt` so repeated progress/metadata reads & writes skip redundant JSON parsing

### D. Tests, Version & Release
- [ ] Unit tests: `PdfObjStmParserTest` (compressed FlateDecode `/ObjStm`), `PdfBackStackTest` (push/pop/cap)
- [ ] Local validation: XML parse, drawable/color refs, `node --check` JS modules, static security/battery audit
- [ ] Bump `versionCode = 4`, `versionName = "1.1.0"`, update `README.md`, tag `v1.1.0`, push
- [ ] Verify GitHub Actions (`Fast Unit Tests & Checks` + `Build Release & Debug APKs`) & record exact `v1.1.0` APK sizes in `tracker.md`
