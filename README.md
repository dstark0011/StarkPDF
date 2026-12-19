# StarkPDF

[![Build APK](https://github.com/dstark0011/StarkPDF/actions/workflows/build.yml/badge.svg)](https://github.com/dstark0011/StarkPDF/actions/workflows/build.yml)

## ⬇️ [Download StarkPDF.apk (latest build)](https://github.com/dstark0011/StarkPDF/releases/download/latest/StarkPDF.apk)

The link above always points to the newest build of `main`. Open it on your Android phone, then tap the downloaded file to install.

A fast, no-fuss PDF viewer for Android.

StarkPDF opens PDFs quickly, scrolls smoothly, and stays out of your way. No ads, no accounts, no network access, and no heavy native libraries: it renders with Android's built-in PDF engine, so the APK is small and starts fast.

## Features

**Reading**
- Continuous vertical scrolling through every page, with momentum (fling) scrolling
- Pinch to zoom (up to 6×) and pan in any direction; pages re-render sharply when you stop zooming
- Double-tap to zoom in on a spot, double-tap again to fit the page width
- Tap anywhere to hide the toolbars and system bars for full-screen reading
- Fast scroller on the right edge for jumping through long documents, with a live page number
- Page counter at the bottom; tap it to jump to any page
- Night mode that inverts page colors for reading in the dark (remembered between sessions)
- Screen stays on while a document is open

**Signing**
- Tap ✏️ (or ⋮ → **Sign…**) to draw your signature with your finger
- Drag it into place and pull the corner dot to resize; add it to as many pages as you need
- **Save copy** writes a new, signed PDF and opens it. The original file is never changed
- Your signature is remembered, so signing the next document takes two taps
- The page's text and quality are kept; the signature is added on top as a transparent image

**Finding things**
- Full-text search with highlighted matches and next/previous navigation (see [Requirements](#requirements))

**Files**
- Open PDFs from the system file picker (local storage, Downloads, Google Drive, any document provider)
- Appears in **Open with** for PDFs in file managers, browsers and email apps
- Accepts PDFs **shared** from other apps
- Recent files list with page thumbnails, page count and the last time you read each one
- Reopens each document at the page where you left off
- Share and print the current document (printing sends the original PDF, so it is full quality)
- Password-protected PDFs (see [Requirements](#requirements))

**Feel**
- Material 3 design with dynamic colors from your wallpaper on Android 12+
- Light and dark themes that follow the system setting
- Edge-to-edge layout; handles rotation without reloading the document

## Requirements

| | |
|---|---|
| Minimum Android version | Android 8.0 (API 26) |
| Target Android version | Android 15 (API 35) |
| Search and password-protected PDFs | Android 15, or Android 12+ with current Google Play system updates (PdfRenderer SDK extension 13). On older devices StarkPDF tells you these features aren't available instead of failing silently. |

## Install

### Download the APK
| Build | Link |
|---|---|
| Latest (release build, recommended) | [StarkPDF.apk](https://github.com/dstark0011/StarkPDF/releases/download/latest/StarkPDF.apk) |
| Latest (debug build) | [StarkPDF-debug.apk](https://github.com/dstark0011/StarkPDF/releases/download/latest/StarkPDF-debug.apk) |
| Versioned releases | [Releases page](https://github.com/dstark0011/StarkPDF/releases) |
| Every CI run | [Actions](https://github.com/dstark0011/StarkPDF/actions/workflows/build.yml) → pick a run → **StarkPDF-apk** artifact (needs a GitHub login) |

1. Open the download link on your phone (or copy the APK to it).
2. Tap the file to install. Android will ask you to allow installs from your browser or file manager the first time.

The `latest` links are refreshed automatically every time `main` builds successfully. `StarkPDF.apk` is the optimized release build. `StarkPDF-debug.apk` installs side by side (package `com.starkpdf.viewer.debug`) and is useful for troubleshooting.

> Updates install over the previous version as long as every build is signed with the same key, which CI does once the signing secrets are set (see [Signing](#signing-a-release-build)). If Android says **App not installed**, the installed copy was signed with a different key: uninstall it once, then install the new APK.

### Build it yourself
You need JDK 17 and the Android SDK (Android Studio installs both).

```bash
git clone https://github.com/dstark0011/StarkPDF.git
cd StarkPDF
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug           # build and install on a connected device
./gradlew assembleRelease        # app/build/outputs/apk/release/app-release.apk
```

Or open the folder in Android Studio and press **Run**.

## How to use

| To… | Do this |
|---|---|
| Open a PDF | Tap **Open PDF**, or open a PDF from any other app and choose StarkPDF |
| Reopen a recent file | Tap it in the Recent list; it opens at the page you were on |
| Zoom | Pinch, or double-tap the spot you want to zoom into |
| Return to fit-width | Double-tap again, or ⋮ → **Fit to width** |
| Jump to a page | Tap the page counter at the bottom, or ⋮ → **Go to page** |
| Skim a long document | Scroll a little, then drag the bar that appears on the right edge |
| Search | Tap 🔍, type, press Search; use ▲ ▼ to move between matches |
| Read full screen | Tap the page once; tap again to bring the toolbar back |
| Sign | Tap ✏️, draw (or reuse) your signature, tap **Use**, drag it into place, tap **Place here**, then **Save copy** |
| Night mode | ⋮ → **Night mode** |
| Share or print | ⋮ → **Share** / **Print** |
| Remove from Recent | Tap ✕ on the item, or ⋮ → **Clear recent files** on the home screen |

## How it's built

StarkPDF is a single-activity Kotlin app using Jetpack Compose and Material 3.

```
app/src/main/java/com/starkpdf/viewer/
├── MainActivity.kt          Entry point: handles Open with / Share intents, file picker, dialogs
├── MainViewModel.kt         App state: open document, recents, search, night mode
├── pdf/PdfDoc.kt            PdfRenderer wrapper: open, render pages, search, bitmap cache
├── data/RecentsRepository.kt  Recent files, last page and settings (SharedPreferences + JSON)
├── sign/
│   ├── SignaturePad.kt      Draw / reuse a signature
│   ├── SignaturePlacer.kt   Drag-and-resize overlay for placing it on a page
│   └── PdfSigner.kt         Writes the signed copy with PdfBox-Android
└── ui/
    ├── HomeScreen.kt        Recent files list and empty state
    ├── ViewerScreen.kt      Toolbar, search bar, page counter, fast scroller, go-to dialog
    ├── PdfPages.kt          Zoomable, pannable continuous page list and its gestures
    ├── PdfActions.kt        Share and print
    └── theme/Theme.kt       Material 3 colors
```

### Why it's fast
- **Built-in renderer.** Pages are drawn by Android's `PdfRenderer`, so there's no bundled PDF engine to load for viewing. [PdfBox-Android](https://github.com/TomRoush/PdfBox-Android) is only used when you save a signed copy. Release builds are shrunk with R8.
- **Only visible pages are rendered.** Pages live in a `LazyColumn`, so a 1,000-page file costs about the same as a 10-page one. Page sizes are read once when the file opens so the scroll bar and page jumps are exact.
- **One render thread, cancellable work.** `PdfRenderer` isn't thread safe, so all rendering runs on a single dedicated thread. If you fling past a page before it renders, its job is cancelled instead of queuing up.
- **Memory-aware caching.** Rendered pages sit in an LRU cache sized to a quarter of the app's heap. While a sharper version renders after zooming, the previous bitmap is stretched so you never see a blank page.
- **Zoom by layout, not by scaling a picture.** Zooming changes the page layout size and keeps the point under your fingers fixed; once the gesture ends, the visible pages re-render at the new resolution (capped at about 12 megapixels per page to stay within memory).
- **Files that can't be read directly** (some cloud and email providers hand out streams) are copied to the app's cache once, then opened normally.

### Privacy
StarkPDF requests no permissions. It has no internet access, analytics or ads. It can only read files you choose or send to it. Recent files and your saved signature are stored on the device only, and removing one also releases StarkPDF's access to it.

## Signing a release build

### In GitHub Actions (recommended)
Add these four repository secrets under **Settings → Secrets and variables → Actions → New repository secret**:

| Secret | Value |
|---|---|
| `SIGNING_KEYSTORE_BASE64` | The keystore file, base64-encoded (`base64 -w0 release.jks`) |
| `SIGNING_STORE_PASSWORD` | Keystore password |
| `SIGNING_KEY_ALIAS` | Key alias |
| `SIGNING_KEY_PASSWORD` | Key password |

Every CI build is then signed with the same key, and each build's version code is the CI run number, so new APKs install as normal updates. Keep a backup of the keystore: if it's lost, future builds can't update installed copies.

### Locally
To sign with your own key, create `keystore.properties` in the project root (it's git-ignored):

```properties
storeFile=/absolute/path/to/your-release-key.jks
storePassword=••••••
keyAlias=starkpdf
keyPassword=••••••
```

Create a key with:

```bash
keytool -genkeypair -v -keystore starkpdf.jks -keyalg RSA -keysize 2048 -validity 10000 -alias starkpdf
```

Without `keystore.properties`, `assembleRelease` signs with the local debug key so the APK still installs.

## Continuous integration

`.github/workflows/build.yml` builds the debug and release APKs on every push and pull request and uploads them as the **StarkPDF-apk** artifact. Each successful build of `main` also replaces the rolling `latest` release, which is what the download links at the top of this README point to. Pushing a tag such as `v1.0.1` also creates a GitHub release with the APKs attached:

```bash
git tag v1.0.1 && git push origin v1.0.1
```

## Known limitations
- Text selection and copying aren't supported yet.
- Signatures are visual (an image of your handwritten signature), not cryptographic digital signatures with a certificate.
- Signing password-protected PDFs isn't supported yet.
- Forms, annotations and other editing aren't supported.
- Search and password-protected files depend on the device's PdfRenderer version (see [Requirements](#requirements)).
- At very high zoom on large pages, rendering is capped at about 12 megapixels per page, so text can look slightly soft past roughly 4× zoom.

## Roadmap ideas
- Text selection and copy
- Table of contents / bookmarks panel
- Page thumbnails grid
- Horizontal (page-by-page) reading mode
- Tile-based rendering for pin-sharp text at maximum zoom
