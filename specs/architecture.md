# LumeRead — Architecture & Standards

## 1. Product Goal
One ultra-lightweight, privacy-first, native Android document reader combining **LumePDF** (PDF organizer & reader with clickable links) and **ReadMD** (GitHub-style Markdown, plain text, math, diagrams, and ZIP-with-images reader) with Apple-inspired glass UI and minimal battery, CPU, and RAM usage.

## 2. High-Level Architecture

```text
                    ┌──────────────────────────┐
                    │   MainActivity (Glass)   │
                    │  All | PDF | MD | TXT    │
                    │  Categories / Search /   │
                    │  Date Groups / Sort      │
                    └────────────┬─────────────┘
                                 │
          ┌──────────────────────┴──────────────────────┐
          ▼                                             ▼
┌──────────────────────────┐              ┌───────────────────────────┐
│   PdfReaderActivity      │              │   TextDocReaderActivity   │
│  (Native PdfRenderer)    │              │     (Lazy WebView)        │
├──────────────────────────┤              ├───────────────────────────┤
│ • Bounded LRU Bitmap     │              │ • WebViewAssetLoader      │
│ • 8 KB Row Margin Crop   │              │   (virtual HTTPS origin)  │
│ • ZoomableRecyclerView   │              │ • marked + DOMPurify +    │
│ • Night Contrast Mode    │              │   highlight.js            │
│ • Clickable Links:       │              │ • Auto TOC + Anchor Links │
│   - API 35+ native       │              │ • In-file Search + Focus  │
│   - API 24–34 /Annots    │              │ • Light / Dark / Sepia    │
│ • Safe Back-Jump Pill    │              │ • Lazy KaTeX & Mermaid    │
└──────────────────────────┘              │ • Native ZipDocResolver   │
                                          └───────────────────────────┘
```

## 3. Target Package Layout

```text
LumeRead/
├── .github/workflows/build.yml        # Cloud unit tests + APK build + Release
├── task.md                            # Phase-wise checklist & gates
├── tracker.md                         # Progress, metrics, decisions, risks
├── specs/
│   └── architecture.md                # This file
├── app/
│   ├── build.gradle.kts               # Kotlin DSL, R8 minify, shrinkResources
│   ├── proguard-rules.pro
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── assets/reader/         # Offline ReadMD engine (core + lazy/)
│       │   ├── java/com/lumeread/app/
│       │   │   ├── MainActivity.kt
│       │   │   ├── PdfReaderActivity.kt
│       │   │   ├── TextDocReaderActivity.kt
│       │   │   ├── model/             # DocModels.kt
│       │   │   ├── data/              # DocStore.kt, DocScanner.kt, ZipDocResolver.kt
│       │   │   ├── pdf/               # PdfLinkExtractor.kt, PdfLinkHitTester.kt
│       │   │   ├── reader/            # SafeUrlValidator.kt, DocRouter.kt
│       │   │   └── ui/                # GlassDialogs, Adapters, PdfPageRenderer, ZoomableRecyclerView
│       │   └── res/                   # Glass drawables, layouts (portrait + land), themes, icons
│       └── test/java/com/lumeread/app/ # Fast JVM unit tests run in CI
```

## 4. Performance & Battery Rules
- **Zero idle overhead:** No foreground/background services, no WakeLocks (except optional reader keep-screen-on), no analytics or network calls.
- **Lazy heavy subsystems:** `WebView` is created *only* for MD/TXT/ZIP and destroyed on exit. `KaTeX` and `Mermaid` scripts load *only* when the document actually contains math delimiters or `mermaid` fences.
- **Bounded memory:** `PdfPageRenderer` uses an LRU bitmap cache guarded against `Int` overflow with `maxMemory().toLong()`. Margin cropping uses a single-row ~8 KB pixel buffer.
- **Incremental scan:** `DocStore` caches scanned metadata so reopening the app does not repeatedly perform full storage scans; manual refresh triggers a spinning-icon rescan.
- **Light UI compositing:** Frosted glass achieved with crisp layered XML drawables, subtle gradients, and clean rounded ripples — zero expensive real-time blur passes on scrolling lists.

## 5. Security & Privacy Standards
- **100% offline / zero backend:** Documents never leave the device.
- **Android backup off:** `android:allowBackup="false"` prevents stale paths from restoring onto a new device.
- **Intent hardening:** External `ACTION_VIEW` intents ignore all internal extras (`EXTRA_PATH`, `EXTRA_KEY`, etc.) and never pollute saved library progress.
- **WebView hardening:**
  - `allowFileAccess = false`, `allowContentAccess = false`, `allowFileAccessFromFileURLs = false`, `allowUniversalAccessFromFileURLs = false`
  - Assets served strictly via `WebViewAssetLoader` on `https://appassets.androidplatform.net/`
  - Mandatory `DOMPurify` sanitization before DOM insertion
  - Strict CSP (`script-src 'self'`)
  - Minimal `@JavascriptInterface` exposing only validated actions (open external URL, copy text, save scroll progress, report TOC/state)
- **URL allowlist:** External links from both PDF and MD allow only `http://`, `https://`, and `mailto:` (blocking `javascript:`, `file:`, `intent:`, `content:`, `data:`).
- **ZIP safety:** `ZipDocResolver` rejects path traversal (`..`, absolute paths, backslash escapes), enforces per-entry and total size caps, and streams image bytes directly without unpacking everything onto disk.

## 6. Build & CI Rules
- Local laptop stays clean: **no Android Studio, SDK, or Gradle required locally.**
- GitHub Actions (`ubuntu-latest`, JDK 17, Gradle 8.10.2) runs `./gradlew testDebugUnitTest assembleRelease assembleDebug` (using `gradle` CLI without requiring binary wrapper jars committed).
- Every release publishes `LumeRead-release.apk` (R8 optimized) and `LumeRead-debug.apk`.
