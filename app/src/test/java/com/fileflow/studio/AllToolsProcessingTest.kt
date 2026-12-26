package com.fileflow.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.fileflow.studio.processing.CropAspect
import com.fileflow.studio.processing.ImageAdjustParams
import com.fileflow.studio.processing.ImageOutFormat
import com.fileflow.studio.processing.ImageProcessor
import com.fileflow.studio.processing.PdfProcessor
import com.fileflow.studio.processing.WatermarkPosition
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

/**
 * End-to-end tool exercise with real generated inputs, mirroring manual use:
 * pick image -> resize / compress / convert / crop / rotate / watermark /
 * enhance / strip metadata; pick PDFs -> merge / split.
 * Inputs are local files (file://), exactly what copy-on-pick now produces.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AllToolsProcessingTest {

    private fun makeImage(app: FileFlowApp, name: String = "picked_photo.jpg"): File {
        val bmp = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint()
        for (y in 0 until 480 step 8) for (x in 0 until 640 step 8) {
            p.color = Color.rgb((x * 3 + y) % 256, (y * 5 + x) % 256, (x + y * 2) % 256)
            c.drawRect(x.toFloat(), y.toFloat(), x + 8f, y + 8f, p)
        }
        val f = File(app.cacheDir, name)
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        bmp.recycle()
        return f
    }

    private fun makePdf(app: FileFlowApp, name: String, pages: Int): File {
        val f = File(app.cacheDir, name)
        PDDocument().use { doc ->
            repeat(pages) { doc.addPage(PDPage()) }
            doc.save(f)
        }
        return f
    }

    @Test
    fun `every image tool processes a picked local image`() = runTest {
        val app = ApplicationProvider.getApplicationContext<FileFlowApp>()
        val img = ImageProcessor(app, app.container.storage)
        val input = makeImage(app)
        val uri = Uri.fromFile(input)
        val bytes = input.length()

        // decode (the path that threw "Cannot read image stream")
        val decoded = img.decodeSampledBitmap(uri, 640)
        assertEquals(640, decoded.width); decoded.recycle()
        assertEquals(640 to 480, img.getImageDimensions(uri))

        val resized = img.resizeImage(uri, input.name, bytes, 320, 240, ImageOutFormat.JPG, 90, true) { _, _ -> }
        assertTrue(resized.primaryFile!!.file.length() > 0)
        assertEquals(320 to 240, img.getImageDimensions(Uri.fromFile(resized.primaryFile!!.file)))

        val compressed = img.compressToTargetSize(uri, input.name, bytes, 30L * 1024, ImageOutFormat.JPG, true) { _, _ -> }
        assertTrue(compressed.primaryFile!!.file.length() in 1..(30L * 1024 * 1.2).toLong())

        val png = img.convertFormat(uri, input.name, bytes, ImageOutFormat.PNG, 100, false) { _, _ -> }
        assertTrue(png.primaryFile!!.file.name.endsWith(".png"))

        val cropped = img.cropImage(uri, input.name, bytes, CropAspect.SQUARE, 0.8f, ImageOutFormat.JPG, 90) { _, _ -> }
        val cd = img.getImageDimensions(Uri.fromFile(cropped.primaryFile!!.file))!!
        assertEquals(cd.first, cd.second)

        val rotated = img.rotateFlipImage(uri, input.name, bytes, 90f, false, false, ImageOutFormat.JPG, 90) { _, _ -> }
        assertEquals(480 to 640, img.getImageDimensions(Uri.fromFile(rotated.primaryFile!!.file)))

        val marked = img.applyWatermark(uri, input.name, bytes, "FileFlow", 0.5f, 1f, WatermarkPosition.BOTTOM_RIGHT, ImageOutFormat.JPG, 90) { _, _ -> }
        assertTrue(marked.primaryFile!!.file.length() > 0)

        val enhanced = img.adjustAndEnhance(
            uri, input.name, bytes,
            ImageAdjustParams(brightness = 10f, contrast = 1.1f, saturation = 1.2f, sharpen = 0.5f, upscaleFactor = 2f),
            ImageOutFormat.JPG, 90,
        ) { _, _ -> }
        assertEquals(1280 to 960, img.getImageDimensions(Uri.fromFile(enhanced.primaryFile!!.file)))

        val stripped = img.stripExifMetadata(uri, input.name, bytes) { _, _ -> }
        assertTrue(stripped.primaryFile!!.file.length() > 0)
    }

    @Test
    fun `pdf merge and split process picked local pdfs`() = runTest {
        val app = ApplicationProvider.getApplicationContext<FileFlowApp>()
        val pdf = PdfProcessor(app, app.container.storage)
        val a = makePdf(app, "a.pdf", 2)
        val b = makePdf(app, "b.pdf", 3)

        val merged = pdf.mergePdfs(
            listOf(
                Uri.fromFile(a) to (a.name to a.length()),
                Uri.fromFile(b) to (b.name to b.length()),
            ),
        ) { _, _ -> }
        assertTrue(merged.primaryFile!!.file.length() > 0)
        PDDocument.load(merged.primaryFile!!.file).use { assertEquals(5, it.numberOfPages) }

        val split = pdf.splitPdf(Uri.fromFile(merged.primaryFile!!.file), "merged.pdf", merged.primaryFile!!.file.length(), "1-2,4") { _, _ -> }
        assertTrue(split.files.isNotEmpty())
        split.files.forEach { assertTrue(it.file.length() > 0) }
    }
}
