package com.fileflow.studio.data.model

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.graphics.vector.ImageVector

enum class ToolCategory(val label: String) {
    ALL("All"),
    PDF("PDF"),
    IMAGE("Image"),
    CONVERT("Convert"),
    SCAN_OCR("Scan & OCR"),
    OPTIONAL_AI("Optional AI"),
}

enum class SupportLevel(val badge: String) {
    READY("Local"),
    BASIC("Basic"),
    OPTIONAL_PACK("Pack Req."),
}

enum class ToolId {
    // Image tools
    IMG_COMPRESS,
    IMG_RESIZE,
    IMG_CONVERT,
    IMG_CROP,
    IMG_ROTATE_FLIP,
    IMG_WATERMARK,
    IMG_ADJUST_ENHANCE,
    IMG_METADATA_EXIF,
    IMG_BATCH,

    // PDF tools
    PDF_MERGE,
    PDF_SPLIT,
    PDF_ORGANIZE,
    PDF_CROP,
    PDF_COMPRESS,
    PDF_TO_IMAGES,
    IMG_TO_PDF,
    PDF_PAGE_NUMBERS,
    PDF_WATERMARK,
    PDF_PROTECT,
    PDF_UNLOCK,
    PDF_SIGN,
    PDF_ANNOTATE,
    PDF_REDACT,
    PDF_COMPARE,
    PDF_FORM_FILL,
    PDF_METADATA,

    // Offline conversions
    PDF_EXTRACT_TEXT,
    PDF_TO_DOCX,
    PDF_TO_PPTX,
    PDF_TO_XLSX,
    DOCX_TO_PDF,
    XLSX_TO_PDF,
    PPTX_TO_PDF,
    HTML_TO_PDF,

    // Scanner & OCR
    DOC_SCANNER,
    OFFLINE_OCR,

    // Optional offline AI packs (never faked)
    AI_SUPER_RES,
    AI_BG_REMOVE,
    AI_SUMMARIZE,
    AI_TRANSLATE,
}

data class ToolSpec(
    val id: ToolId,
    val title: String,
    val subtitle: String,
    val category: ToolCategory,
    val icon: ImageVector,
    val supportLevel: SupportLevel = SupportLevel.READY,
    val fidelityNote: String? = null,
    val isQuickAction: Boolean = false,
)

object ToolCatalog {
    val all: List<ToolSpec> = listOf(
        // Scanner & OCR
        ToolSpec(
            id = ToolId.DOC_SCANNER,
            title = "Document Scanner",
            subtitle = "CameraX capture, edge crop, perspective fix & PDF",
            category = ToolCategory.SCAN_OCR,
            icon = Icons.Outlined.DocumentScanner,
            isQuickAction = true,
        ),
        ToolSpec(
            id = ToolId.OFFLINE_OCR,
            title = "Offline OCR",
            subtitle = "Extract text from photos or PDF pages (Tesseract ENG built in)",
            category = ToolCategory.SCAN_OCR,
            icon = Icons.Outlined.TextSnippet,
            supportLevel = SupportLevel.READY,
            fidelityNote = "English (eng) fast LSTM data (~4 MB) is bundled locally in the APK and runs 100% offline. Import additional .traineddata packs in Settings for other languages.",
        ),

        // Quick & Core PDF Tools
        ToolSpec(
            id = ToolId.PDF_MERGE,
            title = "Merge PDF",
            subtitle = "Combine multiple PDFs locally in chosen order",
            category = ToolCategory.PDF,
            icon = Icons.Outlined.MergeType,
            isQuickAction = true,
        ),
        ToolSpec(
            id = ToolId.IMG_TO_PDF,
            title = "Images to PDF",
            subtitle = "Turn JPG, PNG, or WEBP photos into a clean PDF",
            category = ToolCategory.PDF,
            icon = Icons.Outlined.PictureAsPdf,
            isQuickAction = true,
        ),
        ToolSpec(
            id = ToolId.PDF_SPLIT,
            title = "Split PDF",
            subtitle = "Extract page ranges or split every N pages",
            category = ToolCategory.PDF,
            icon = Icons.Outlined.ContentCut,
        ),
        ToolSpec(
            id = ToolId.PDF_ORGANIZE,
            title = "Organize Pages",
            subtitle = "Reorder, rotate, delete, or insert blank/PDF pages",
            category = ToolCategory.PDF,
            icon = Icons.Outlined.DashboardCustomize,
        ),
        ToolSpec(
            id = ToolId.PDF_COMPRESS,
            title = "Compress PDF",
            subtitle = "Shrink size via local page DPI & JPEG re-encoding",
            category = ToolCategory.PDF,
            icon = Icons.Outlined.Compress,
            fidelityNote = "Re-encodes pages as compressed bitmaps to shrink image-heavy PDFs. Vector text becomes rasterized during compression.",
        ),
        ToolSpec(
            id = ToolId.PDF_TO_IMAGES,
            title = "PDF to JPG / PNG",
            subtitle = "Render pages locally at selectable resolution",
            category = ToolCategory.PDF,
            icon = Icons.Outlined.PhotoLibrary,
        ),
        ToolSpec(
            id = ToolId.PDF_CROP,
            title = "Crop PDF",
            subtitle = "Trim page margins evenly with CropBox controls",
            category = ToolCategory.PDF,
            icon = Icons.Outlined.Crop,
        ),
        ToolSpec(
            id = ToolId.PDF_PAGE_NUMBERS,
            title = "Page Numbers",
            subtitle = "Stamp clean numbering in header or footer",
            category = ToolCategory.PDF,
            icon = Icons.Outlined.FormatListNumbered,
        ),
        ToolSpec(
            id = ToolId.PDF_WATERMARK,
            title = "PDF Watermark",
            subtitle = "Overlay translucent diagonal or centered text",
            category = ToolCategory.PDF,
            icon = Icons.Outlined.BrandingWatermark,
        ),
        ToolSpec(
            id = ToolId.PDF_PROTECT,
            title = "Protect PDF",
            subtitle = "Encrypt with user & owner passwords (AES-128)",
            category = ToolCategory.PDF,
            icon = Icons.Outlined.Lock,
        ),
        ToolSpec(
            id = ToolId.PDF_UNLOCK,
            title = "Unlock PDF",
            subtitle = "Remove password using your supplied credentials",
            category = ToolCategory.PDF,
            icon = Icons.Outlined.LockOpen,
        ),
        ToolSpec(
            id = ToolId.PDF_SIGN,
            title = "Sign PDF",
            subtitle = "Draw your signature and stamp it onto any page",
            category = ToolCategory.PDF,
            icon = Icons.Outlined.Draw,
        ),
        ToolSpec(
            id = ToolId.PDF_ANNOTATE,
            title = "Annotate PDF",
            subtitle = "Add text notes or translucent highlight boxes",
            category = ToolCategory.PDF,
            icon = Icons.Outlined.EditNote,
        ),
        ToolSpec(
            id = ToolId.PDF_REDACT,
            title = "Redact PDF",
            subtitle = "Permanently burn opaque black bars over regions",
            category = ToolCategory.PDF,
            icon = Icons.Outlined.VisibilityOff,
            fidelityNote = "Redacted pages are flattened to raster bitmaps after drawing opaque bars so hidden underlying text cannot be copied or extracted.",
        ),
        ToolSpec(
            id = ToolId.PDF_COMPARE,
            title = "Compare PDFs",
            subtitle = "Diff page count and extracted text locally",
            category = ToolCategory.PDF,
            icon = Icons.Outlined.CompareArrows,
        ),
        ToolSpec(
            id = ToolId.PDF_FORM_FILL,
            title = "Fill PDF Form",
            subtitle = "Read and edit real AcroForm interactive fields",
            category = ToolCategory.PDF,
            icon = Icons.Outlined.Assignment,
            supportLevel = SupportLevel.BASIC,
        ),
        ToolSpec(
            id = ToolId.PDF_METADATA,
            title = "PDF Metadata",
            subtitle = "Inspect, edit, or scrub title, author & producer tags",
            category = ToolCategory.PDF,
            icon = Icons.Outlined.Info,
        ),

        // Image Tools
        ToolSpec(
            id = ToolId.IMG_COMPRESS,
            title = "Compress to KB/MB",
            subtitle = "Hit an exact target file size in KB or MB",
            category = ToolCategory.IMAGE,
            icon = Icons.Outlined.PhotoSizeSelectLarge,
            isQuickAction = true,
        ),
        ToolSpec(
            id = ToolId.IMG_RESIZE,
            title = "Resize Image",
            subtitle = "Custom pixel width/height, presets & aspect lock",
            category = ToolCategory.IMAGE,
            icon = Icons.Outlined.AspectRatio,
        ),
        ToolSpec(
            id = ToolId.IMG_CONVERT,
            title = "Convert Format",
            subtitle = "Switch between JPG, PNG, and WEBP locally",
            category = ToolCategory.IMAGE,
            icon = Icons.Outlined.Transform,
        ),
        ToolSpec(
            id = ToolId.IMG_CROP,
            title = "Crop Image",
            subtitle = "Free, 1:1, 4:3, 16:9, or A4 ratio framing",
            category = ToolCategory.IMAGE,
            icon = Icons.Outlined.CropOriginal,
        ),
        ToolSpec(
            id = ToolId.IMG_ROTATE_FLIP,
            title = "Rotate & Flip",
            subtitle = "90°/180°/270° rotation plus horizontal/vertical flip",
            category = ToolCategory.IMAGE,
            icon = Icons.Outlined.RotateRight,
        ),
        ToolSpec(
            id = ToolId.IMG_WATERMARK,
            title = "Image Watermark",
            subtitle = "Stamp custom text with opacity, size & corner",
            category = ToolCategory.IMAGE,
            icon = Icons.Outlined.Style,
        ),
        ToolSpec(
            id = ToolId.IMG_ADJUST_ENHANCE,
            title = "Adjust & Enhance",
            subtitle = "Brightness, contrast, sharpen, denoise & upscale",
            category = ToolCategory.IMAGE,
            icon = Icons.Outlined.Tune,
            fidelityNote = "Uses conventional deterministic local algorithms (ColorMatrix, 3×3 convolution sharpen, box denoise, bicubic interpolation) — not AI.",
        ),
        ToolSpec(
            id = ToolId.IMG_METADATA_EXIF,
            title = "EXIF Inspector & Strip",
            subtitle = "Read camera/GPS tags and save a clean copy",
            category = ToolCategory.IMAGE,
            icon = Icons.Outlined.VerifiedUser,
        ),
        ToolSpec(
            id = ToolId.IMG_BATCH,
            title = "Batch Process",
            subtitle = "Resize, compress, convert or strip EXIF on many photos",
            category = ToolCategory.IMAGE,
            icon = Icons.Outlined.Collections,
        ),

        // Offline Document Conversions
        ToolSpec(
            id = ToolId.PDF_EXTRACT_TEXT,
            title = "PDF to Text (.txt)",
            subtitle = "Extract selectable text cleanly offline",
            category = ToolCategory.CONVERT,
            icon = Icons.Outlined.Article,
        ),
        ToolSpec(
            id = ToolId.PDF_TO_DOCX,
            title = "PDF to DOCX",
            subtitle = "Editable Word document from extracted PDF text",
            category = ToolCategory.CONVERT,
            icon = Icons.Outlined.Description,
            supportLevel = SupportLevel.BASIC,
            fidelityNote = "Exports extracted editable text paragraphs into a valid .docx file. Complex multi-column layouts, embedded fonts, and graphics are not preserved.",
        ),
        ToolSpec(
            id = ToolId.PDF_TO_PPTX,
            title = "PDF to PPTX",
            subtitle = "Page-based slides with rendered visuals & notes",
            category = ToolCategory.CONVERT,
            icon = Icons.Outlined.Slideshow,
            supportLevel = SupportLevel.BASIC,
            fidelityNote = "Places each PDF page as a high-res slide image inside a valid .pptx deck with extracted text stored in speaker notes.",
        ),
        ToolSpec(
            id = ToolId.PDF_TO_XLSX,
            title = "PDF Tables to XLSX",
            subtitle = "Parse text rows & columns into an Excel sheet",
            category = ToolCategory.CONVERT,
            icon = Icons.Outlined.TableChart,
            supportLevel = SupportLevel.BASIC,
            fidelityNote = "Splits extracted text lines on tabs or multiple spaces into spreadsheet cells. Complex merged cells or scanned tables need manual review.",
        ),
        ToolSpec(
            id = ToolId.DOCX_TO_PDF,
            title = "DOCX to PDF",
            subtitle = "Local XML parser rendering text into A4 PDF",
            category = ToolCategory.CONVERT,
            icon = Icons.Outlined.FilePresent,
            supportLevel = SupportLevel.BASIC,
            fidelityNote = "Reads plain paragraphs, headings, and basic bold runs directly from document.xml without an office engine. Tables, images, and custom fonts are simplified.",
        ),
        ToolSpec(
            id = ToolId.XLSX_TO_PDF,
            title = "XLSX to PDF",
            subtitle = "Render spreadsheet grid cells onto landscape PDF",
            category = ToolCategory.CONVERT,
            icon = Icons.Outlined.GridOn,
            supportLevel = SupportLevel.BASIC,
            fidelityNote = "Renders the first sheet's cell values as a clean paginated grid. Formulas use cached values; charts and macros are ignored.",
        ),
        ToolSpec(
            id = ToolId.PPTX_TO_PDF,
            title = "PPTX to PDF",
            subtitle = "Extract slide text onto 16:9 widescreen PDF pages",
            category = ToolCategory.CONVERT,
            icon = Icons.Outlined.CoPresent,
            supportLevel = SupportLevel.BASIC,
            fidelityNote = "Extracts slide titles and bullet text into clean dark/light slides. Embedded media, animations, and vector themes are not rendered.",
        ),
        ToolSpec(
            id = ToolId.HTML_TO_PDF,
            title = "HTML to PDF",
            subtitle = "Offline sandboxed renderer (no network access)",
            category = ToolCategory.CONVERT,
            icon = Icons.Outlined.Code,
            fidelityNote = "Renders local HTML with JavaScript and all network requests blocked. Remote stylesheets or images will not load.",
        ),

        // Optional AI Extension Placeholders (strictly honest, zero mocking)
        ToolSpec(
            id = ToolId.AI_SUPER_RES,
            title = "AI Image Upscaler",
            subtitle = "Optional one-time Real-ESRGAN NCNN model (2x / 4x offline)",
            category = ToolCategory.OPTIONAL_AI,
            icon = Icons.Outlined.AutoAwesome,
            supportLevel = SupportLevel.OPTIONAL_PACK,
            fidelityNote = "Optional downloadable offline model. Core app never requires internet; inference runs strictly on-device when installed.",
        ),
        ToolSpec(
            id = ToolId.AI_BG_REMOVE,
            title = "AI Background Removal",
            subtitle = "Requires optional user-imported segmentation pack",
            category = ToolCategory.OPTIONAL_AI,
            icon = Icons.Outlined.LayersClear,
            supportLevel = SupportLevel.OPTIONAL_PACK,
            fidelityNote = "Not simulated or cloud-processed. Import a compatible offline segmentation pack in Settings to enable.",
        ),
        ToolSpec(
            id = ToolId.AI_SUMMARIZE,
            title = "AI Summarization",
            subtitle = "Requires optional on-device LLM model pack",
            category = ToolCategory.OPTIONAL_AI,
            icon = Icons.Outlined.Summarize,
            supportLevel = SupportLevel.OPTIONAL_PACK,
            fidelityNote = "No cloud LLM or bundled weights are included. Use PDF to Text to extract full content locally.",
        ),
        ToolSpec(
            id = ToolId.AI_TRANSLATE,
            title = "AI Translation",
            subtitle = "Requires optional offline translation model pack",
            category = ToolCategory.OPTIONAL_AI,
            icon = Icons.Outlined.Translate,
            supportLevel = SupportLevel.OPTIONAL_PACK,
            fidelityNote = "Zero network calls. Translation requires manually importing an offline model pack in Settings.",
        ),
    )

    fun find(id: ToolId): ToolSpec = all.first { it.id == id }
    val quickActions: List<ToolSpec> = all.filter { it.isQuickAction }
}
