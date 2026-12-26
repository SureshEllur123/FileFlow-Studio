package com.fileflow.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.fileflow.studio.processing.ImageOutFormat
import com.fileflow.studio.processing.ImageProcessor
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImageCompressionTest {

    @Test
    fun `compressToTargetSize shrinks image and produces valid output`() = runTest {
        val app = ApplicationProvider.getApplicationContext<FileFlowApp>()
        val processor = ImageProcessor(app, app.container.storage)

        // Build a synthetic noisy gradient test bitmap saved as high-quality PNG
        val bmp = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint()
        for (y in 0 until 600 step 4) {
            for (x in 0 until 800 step 4) {
                p.color = Color.rgb((x * 13 + y * 7) % 256, (y * 19 + x * 3) % 256, (x * y) % 256)
                c.drawRect(x.toFloat(), y.toFloat(), (x + 4).toFloat(), (y + 4).toFloat(), p)
            }
        }
        val inputFile = File(app.cacheDir, "test_large_input.png")
        FileOutputStream(inputFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()

        val targetBytes = 40L * 1024L // 40 KB target
        val result = processor.compressToTargetSize(
            uri = Uri.fromFile(inputFile),
            inputName = "test_large_input.png",
            inputBytes = inputFile.length(),
            targetBytes = targetBytes,
            format = ImageOutFormat.JPG,
            stripExif = true,
        ) { _, _ -> }

        val outFile = result.primaryFile!!.file
        assertTrue("Output file must exist", outFile.exists())
        assertTrue("Output must be non-empty", outFile.length() > 0L)
        assertTrue(
            "Expected compressed output (${outFile.length()}) <= original (${inputFile.length()})",
            outFile.length() < inputFile.length(),
        )
        assertTrue("Expected target met or closely approached", outFile.length() <= targetBytes * 1.15)
        inputFile.delete()
        outFile.delete()
    }
}
