# AdobeBetter

A native Android document browser, viewer, and editor built with Kotlin and Jetpack Compose, designed to fix common mobile PDF reader pain points.

## Features

- **Full Phone Folder Browser & Reliable Previews**: Browse internal storage (`Downloads`, `Documents`, `Pictures`, `DCIM`), add external/SAF folders, create folders, search, sort, and view reliable previews generated via Android `PdfRenderer` + Apache PDFBox fallback + EXIF-aware image decoding + live text previews.
- **Zero Duplicate Listings + Duplicate Manager**: Canonicalizes Android storage aliases (`/sdcard`, `/storage/self/primary`, `/storage/emulated/0`) and hashes same-size files (SHA-256) so duplicate listings can be hidden automatically or reviewed and deleted cleanly.
- **Universal Per-File Settings**: Every PDF, image, and text file supports persistent per-file settings (custom display name, reading mode, page color filter including Dark Invert / Sepia / High Contrast, default zoom, orientation lock, keep screen on, remember reading position, extra rotation, favorites/pins, tags, notes, and save behavior).
- **Separate Android Document Windows**: Opens each document in its own independent Android window (`FLAG_ACTIVITY_NEW_DOCUMENT` + Recents + split-screen) alongside an in-app **Open Windows** switcher bar.
- **Full Editing & Separate Exports**:
  - **PDF**: Edit existing text blocks or add new text boxes (with bundled Liberation Sans Unicode TTF supporting English, Czech, and Russian), draw/highlight strokes, insert/replace/remove/edit embedded images, rotate/reorder/insert/delete pages, save in place or as a copy, extract embedded images individually or all at once (PNG/JPEG), extract text to `.txt`, export selected pages as a separate PDF, or export a page as PNG.
  - **Images**: Rotate, flip, crop presets, brightness/contrast/saturation adjustments, movable Unicode text overlays, freehand drawing, save as PNG/JPEG/WebP or export as PDF.
  - **Text**: Edit UTF-8 text/Markdown/JSON/CSV files with undo/redo, find & replace all, monospace/word-wrap toggles, and export as PDF.
- **Multi-Language Support**: Full **English**, **Czech (Čeština)**, and **Russian (Русский)** localization switchable live from Settings.
- **In-App GitHub Updater**: Tap **Settings → Updates (GitHub) → Check for Updates** to query GitHub Releases, review release notes, download the release APK with progress, and trigger Android package installation.

## Building Locally

```bash
./gradlew testDebugUnitTest assembleDebug
```

The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.

## Publishing Releases for In-App Updates

Push a semantic version tag (e.g. `v1.1.0`):

```bash
git tag v1.1.0
git push origin v1.1.0
```

The included GitHub Actions workflow builds and attaches `AdobeBetter-v1.1.0.apk` to the GitHub Release so the in-app **Check for Updates** button detects and prompts users to download it.

## Attribution

- **PDFBox-Android** (`com.tom-roush:pdfbox-android`) — Apache License 2.0
- **Liberation Sans** fonts — SIL Open Font License (OFL)
