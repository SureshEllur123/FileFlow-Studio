# FileFlow Studio — 100% Offline Android Utility

A lightweight, privacy-first native Android application (`com.fileflow.studio`) built with **Kotlin, Jetpack Compose, and Material 3**, designed with a **Nothing OS–inspired monochrome minimalist UI** (pure OLED black, crisp white, cool neutrals, stippled Canvas dot-matrix textures, hairline dividers, system monospace spaced labels, and one restrained `#D71921` red accent dot). Core tools and bundled English OCR work completely offline with **zero accounts**, **zero cloud/Firebase/analytics SDKs**, and **zero bundled fonts**.

## Measured Build Sizes (Real Gradle Output)

| Artifact | Measured Size | Contents |
|---|---|---|
| `app-debug.apk` | **46 MB** | `arm64-v8a` + `armeabi-v7a`, Tesseract 4.9.0 + `eng.traineddata` (4.0 MB), PDFBox-Android, CameraX, Room, optional AI model manager |
| `app-debug.aab` | **36 MB** | Same offline-first stack (Play Store splits per ABI for smaller downloads) |

- **No bundled `.ttf` fonts**: uses system `Monospace` (spaced uppercase labels) + `SansSerif`.
- **Backup hardened**: `android:allowBackup="false"` plus explicit `backup_rules.xml` and `data_extraction_rules.xml` excluding all databases, files, preferences, and downloaded models.
- **Permissions**:
  - `android.permission.CAMERA` (optional, requested at runtime for scanning).
  - `android.permission.INTERNET` and `android.permission.ACCESS_NETWORK_STATE` — requested **solely** for optional, user-initiated AI model downloads/updates (`AiModelDownloader` via Android's built-in `HttpURLConnection`, HTTPS-only). **Never** used for core tools, OCR, inference, analytics, ads, telemetry, or remote APIs.

## Optional Offline AI Model System (Real-ESRGAN NCNN v0.2.5.0)

FileFlow Studio includes a verified **download-once, run-offline** model manager for **Real-ESRGAN NCNN – Image Super Resolution** (**BSD-3-Clause** licence). No models are bundled inside the APK, and nothing downloads automatically.

- **Official provenance archive (docs only — never downloaded in-app)**:
  `https://github.com/xinntao/Real-ESRGAN/releases/download/v0.2.5.0/realesrgan-ncnn-vulkan-20220424-ubuntu.zip` (`46931474` bytes, SHA-256 `e5aa6eb131234b87c0c51f82b89390f5e3e642b7b70f2b9bbe95b6a285a40c96`).
- **In-app per-file mirror** (verified byte-for-byte against official v0.2.5.0 hashes):
  `https://huggingface.co/edgetools/realesrgan/resolve/main/<filename>`

| Model ID | Scale | Total Size | Purpose |
|---|---|---|---|
| `realesrgan-x4plus` *(recommended default)* | 4× native (opt. save at 2×) | **33.5 MB** (`33540549` B) | Best general photo quality |
| `realesr-animevideov3-x2` | 2× native | **1.3 MB** (`1250541` B) | Lightweight true 2× (anime / video-oriented) |
| `realesrgan-x4plus-anime` | 4× native (opt. save at 2×) | **9.0 MB** (`8973790` B) | Anime, line art, illustrations |
| `realesr-animevideov3-x4` | 4× native (opt. save at 2×) | **1.3 MB** (`1250445` B) | Lightweight 4× (anime / video-oriented) |

- **Storage Isolation**: Installed models persist under `filesDir/ai_models/installed/` with a dedicated registry (`installed_models.json`). Clearing temp cache or history never removes installed models, and deleting a model never touches user files.
- **Security**: HTTPS-only (rejects HTTP redirects), HTTP `Range` resume, exact byte-size + **SHA-256 verification** on every downloaded file before atomic installation.

### NCNN Android Vulkan SDK (Build-Time Fetch)

- **Verified SDK**: `https://github.com/Tencent/ncnn/releases/download/20240820/ncnn-20240820-android-vulkan.zip` (`21625585` bytes).
- **Native Engine**: `app/src/main/cpp/ncnn_bridge.cpp` implements real tiled Real-ESRGAN inference (`prepadding = 10`, replicate border clamping, Vulkan GPU with automatic CPU fallback, alpha preservation, and per-tile progress/cancellation callbacks).
- **Conditional Build**: `app/build.gradle.kts` automatically enables `externalNativeBuild` whenever `app/src/main/cpp/ncnn-android-vulkan/` is present. It is git-ignored so large SDK binaries are never committed.
- **GitHub Actions CI**: `.github/workflows/android-build.yml` installs NDK `26.3.11579264` + CMake `3.22.1`, downloads & size-checks `ncnn-20240820-android-vulkan.zip`, and compiles `libfileflow_ncnn.so` directly into the APK & AAB.
- **AI Studio Environment Note**: The AI Studio cloud container lacks Android NDK/CMake (`/opt/android/sdk/ndk` and `cmake` are not installed), so APKs built inside AI Studio omit `libfileflow_ncnn.so` and display an honest runtime notice if launched without the native library. FileFlow Studio never fakes AI upscaling.

## Offline OCR (Built In)

- **Engine**: `cz.adaptech.tesseract4android:tesseract4android:4.9.0` (single-threaded compact build).
- **Bundled Language**: `app/src/main/assets/tessdata/eng.traineddata` (`tessdata_fast` integerized LSTM, **4.0 MB**), lazily copied once to `filesDir/tessdata/` on first use.
- **Wired To**:
  - **Offline OCR Tool** (pick any image OR specific PDF page → extract text on background coroutine with progress & cancel → preview or save `.txt` via SAF).
  - **Document Scanner** (**Run Offline OCR (ENG)** directly on the perspective-corrected scanned page).
- **Additional Languages**: Import extra `.traineddata` packs manually via **Settings → Offline OCR Packs**. Nothing is ever downloaded automatically.

## Core Tools & Honest Limitations

- **Image Tools** (native Android `Bitmap`, `BitmapFactory`, `Canvas`, `ColorMatrix`, `ExifInterface`): Compress to target KB/MB, Resize with aspect lock, Convert (JPG/PNG/WEBP), Crop, Rotate/Flip, Watermark, Adjust & Enhance (brightness/contrast/saturation/grayscale/3×3 sharpen/3×3 denoise/bicubic upscale — clearly labeled conventional, not AI), EXIF Inspector & Strip, Batch Processing.
- **PDF Tools** (`pdfbox-android` + native `PdfRenderer`/`PdfDocument`): Merge, Split, Organize (reorder/rotate/delete/insert blank), Crop, Compress (rasterized DPI/JPEG), PDF↔Images, Page Numbers, Watermark, Protect (128-bit password), Unlock, Sign (drawn pad), Annotate, Permanent Redact (flattened bitmap), Compare, AcroForm Fill, Metadata inspect/edit/scrub.
- **Document Conversions** (pure-Kotlin `ZipInputStream`/`ZipOutputStream` + `XmlPullParser` + `PdfDocument`): PDF→TXT, PDF→DOCX, PDF→XLSX, PDF→PPTX, DOCX→PDF, XLSX→PDF, PPTX→PDF (pre-processing fidelity notice shown before lossy conversions).
- **HTML to PDF**: Uses a locked-down, sandboxed Android `WebView` **solely as an offline document converter** (`javaScriptEnabled = false`, `blockNetworkLoads = true`, `allowFileAccess = false`, `allowContentAccess = false`, and `WebResourceRequest` interception blocking all non-`data:`/`about:` URLs). The app UI itself is 100% native Jetpack Compose — not a WebView app.
- **Optional AI Features**: Model download/verification/management architecture is live; actual neural inference requires a verified model archive and the compiled NCNN native runtime described above.


## Building & Testing Locally

```bash
# Run local unit & Robolectric tests (privacy, launch, compression, OOXML)
./gradlew :app:testDebugUnitTest

# Build Debug APK (no secrets required)
./gradlew :app:assembleDebug

# Build Debug App Bundle (AAB, no secrets required)
./gradlew :app:bundleDebug

# Build Signed Release APK/AAB (only when KEYSTORE_PATH, STORE_PASSWORD, KEY_PASSWORD are set)
./gradlew :app:assembleRelease :app:bundleRelease
```

## GitHub Actions CI

`.github/workflows/android-build.yml` runs unit/Robolectric tests and builds `app-debug.apk` + `app-debug.aab` **with zero secrets required**. If `KEYSTORE_BASE64`, `STORE_PASSWORD`, and `KEY_PASSWORD` secrets are configured, it also builds and uploads signed release artifacts.
