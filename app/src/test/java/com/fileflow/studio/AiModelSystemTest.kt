package com.fileflow.studio

import androidx.test.core.app.ApplicationProvider
import com.fileflow.studio.ai.AiModelDownloader
import com.fileflow.studio.ai.AiModelManifestLoader
import com.fileflow.studio.ai.AiModelManager
import com.fileflow.studio.ai.DeviceCapabilities
import com.fileflow.studio.ai.DeviceCompatibilityChecker
import com.fileflow.studio.ai.IntegrityVerificationException
import com.fileflow.studio.ai.ModelInstallStatus
import com.fileflow.studio.ai.UnsafeArchiveException
import com.fileflow.studio.ai.formatDecimalMb
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AiModelSystemTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `asset model manifest contains exact verified Real-ESRGAN v0_2_5_0 urls sizes and sha256 hashes`() {
        val context = ApplicationProvider.getApplicationContext<FileFlowApp>()
        val models = AiModelManifestLoader.loadFromAssets(context)
        assertEquals(4, models.size)

        val base = "https://huggingface.co/edgetools/realesrgan/resolve/main/"
        val expectedProvenanceUrl = "https://github.com/xinntao/Real-ESRGAN/releases/download/v0.2.5.0/realesrgan-ncnn-vulkan-20220424-ubuntu.zip"
        val expectedProvenanceSha = "e5aa6eb131234b87c0c51f82b89390f5e3e642b7b70f2b9bbe95b6a285a40c96"
        val expectedProvenanceSize = 46931474L

        fun assertModel(
            id: String,
            expectedNativeScale: Int,
            expectedTotalBytes: Long,
            expectedRecommended: Boolean,
            expectedFiles: List<Triple<String, Long, String>>,
        ) {
            val m = models.firstOrNull { it.id == id }
            assertNotNull("Missing model $id", m)
            m!!
            assertTrue("Model $id must be configured", m.configured)
            assertTrue("Model $id must have verified source", m.hasVerifiedSource)
            assertEquals("v0.2.5.0", m.version)
            assertEquals("BSD-3-Clause", m.license)
            assertEquals(expectedNativeScale, m.nativeScale)
            assertEquals(expectedRecommended, m.isRecommended)
            assertEquals(expectedTotalBytes, m.totalDownloadBytes)
            assertEquals(expectedProvenanceUrl, m.provenanceUrl)
            assertEquals(expectedProvenanceSha, m.provenanceSha256)
            assertEquals(expectedProvenanceSize, m.provenanceSizeBytes)
            assertEquals(expectedFiles.size, m.files.size)
            expectedFiles.forEachIndexed { i, (fname, size, sha) ->
                val f = m.files[i]
                assertEquals(fname, f.name)
                assertEquals(base + fname, f.url)
                assertEquals(size, f.sizeBytes)
                assertEquals(sha, f.sha256)
            }
        }

        assertModel(
            id = "realesrgan-x4plus",
            expectedNativeScale = 4,
            expectedTotalBytes = 33540549L,
            expectedRecommended = true,
            expectedFiles = listOf(
                Triple("realesrgan-x4plus.param", 116029L, "35330ececcea33b6c397a72548e788d5d53becee4734c50b7fada36e89f10a86"),
                Triple("realesrgan-x4plus.bin", 33424520L, "713ee713b0353afaa27976f0563a64a5043bd70b9bd8936c2e26e25ebcdbcddf"),
            ),
        )
        assertModel(
            id = "realesr-animevideov3-x2",
            expectedNativeScale = 2,
            expectedTotalBytes = 1250541L,
            expectedRecommended = false,
            expectedFiles = listOf(
                Triple("realesr-animevideov3-x2.param", 3173L, "b88ff4f00ebf019a7fdac17fdd45a7fd3665d37509efc5baf2e4da2e24420a04"),
                Triple("realesr-animevideov3-x2.bin", 1247368L, "548a36f9c3f4ab8da56cd3b13badf23968bee207b396dad14d04b830e5f2ab2d"),
            ),
        )
        assertModel(
            id = "realesrgan-x4plus-anime",
            expectedNativeScale = 4,
            expectedTotalBytes = 8973790L,
            expectedRecommended = false,
            expectedFiles = listOf(
                Triple("realesrgan-x4plus-anime.param", 30290L, "2b8fb6e0ae4d2d85704ca08c119a2f5ea40add4f2ecd512eb7f4cd44b6127ed4"),
                Triple("realesrgan-x4plus-anime.bin", 8943500L, "fe01c269cfd10cdef8e018ab66ebe750cf79c7af4d1f9c16c737e1295229bacc"),
            ),
        )
        assertModel(
            id = "realesr-animevideov3-x4",
            expectedNativeScale = 4,
            expectedTotalBytes = 1250445L,
            expectedRecommended = false,
            expectedFiles = listOf(
                Triple("realesr-animevideov3-x4.param", 3077L, "850a248e7c14c27e5bd8cf7265113a9441036a7db63963bb8aa5169d788a435e"),
                Triple("realesr-animevideov3-x4.bin", 1247368L, "548a36f9c3f4ab8da56cd3b13badf23968bee207b396dad14d04b830e5f2ab2d"),
            ),
        )

        assertEquals("33.5 MB", formatDecimalMb(33540549L))
        assertEquals("9.0 MB", formatDecimalMb(8973790L))
        assertEquals("1.3 MB", formatDecimalMb(1250541L))
        assertEquals("1.3 MB", formatDecimalMb(1250445L))
    }

    @Test
    fun `hasVerifiedSource rejects http urls and invalid sha256`() {
        val httpJson = """
            {
              "models": [{
                "id": "m1",
                "name": "Test",
                "downloadUrl": "http://example.com/model.zip",
                "sha256": "${"a".repeat(64)}",
                "downloadSizeBytes": 1000,
                "configured": true
              }]
            }
        """.trimIndent()
        val badShaJson = """
            {
              "models": [{
                "id": "m2",
                "name": "Test",
                "downloadUrl": "https://example.com/model.zip",
                "sha256": "1234",
                "downloadSizeBytes": 1000,
                "configured": true
              }]
            }
        """.trimIndent()
        val validJson = """
            {
              "models": [{
                "id": "m3",
                "name": "Test",
                "downloadUrl": "https://example.com/model.zip",
                "sha256": "${"a".repeat(64)}",
                "downloadSizeBytes": 1000,
                "configured": true
              }]
            }
        """.trimIndent()

        assertFalse(AiModelManifestLoader.parseJson(httpJson).first().hasVerifiedSource)
        assertFalse(AiModelManifestLoader.parseJson(badShaJson).first().hasVerifiedSource)
        assertTrue(AiModelManifestLoader.parseJson(validJson).first().hasVerifiedSource)
    }

    @Test
    fun `verifyFileIntegrity accepts valid file and deletes corrupted or wrong-size file`() {
        val good = tempFolder.newFile("good.bin")
        good.writeText("fileflow-offline-ai")
        val goodSha = AiModelDownloader.sha256Hex(good)
        AiModelDownloader.verifyFileIntegrity(good, good.length(), goodSha, "good.bin")
        assertTrue("Valid file must be retained", good.exists())

        val badShaFile = tempFolder.newFile("corrupt.bin")
        badShaFile.writeText("fileflow-offline-ai")
        try {
            AiModelDownloader.verifyFileIntegrity(badShaFile, badShaFile.length(), "0".repeat(64), "corrupt.bin")
            fail("Expected IntegrityVerificationException for SHA-256 mismatch")
        } catch (_: IntegrityVerificationException) {
            assertFalse("Corrupted file must be deleted", badShaFile.exists())
        }

        val wrongSizeFile = tempFolder.newFile("short.bin")
        wrongSizeFile.writeText("fileflow-offline-ai")
        try {
            AiModelDownloader.verifyFileIntegrity(wrongSizeFile, wrongSizeFile.length() + 5L, goodSha, "short.bin")
            fail("Expected IntegrityVerificationException for byte size mismatch")
        } catch (_: IntegrityVerificationException) {
            assertFalse("Wrong-size file must be deleted", wrongSizeFile.exists())
        }
    }

    @Test(expected = UnsafeArchiveException::class)
    fun `extractZipSafely blocks zip-slip path traversal`() {
        val zip = tempFolder.newFile("evil.zip")
        ZipOutputStream(FileOutputStream(zip)).use { zos ->
            zos.putNextEntry(ZipEntry("../escape.txt"))
            zos.write("bad".toByteArray())
            zos.closeEntry()
        }
        val dest = File(tempFolder.root, "extract")
        AiModelDownloader.extractZipSafely(zip, dest)
    }

    @Test
    fun `manager initializes verified models as NOT_INSTALLED and defaults selection to realesrgan-x4plus`() {
        val context = ApplicationProvider.getApplicationContext<FileFlowApp>()
        val manager = AiModelManager(context)
        assertEquals(AiModelManifestLoader.REAL_ESRGAN_X4PLUS_ID, manager.selectedUpscalerId.value)

        val states = manager.models.value
        assertTrue(states.all { it.status == ModelInstallStatus.NOT_INSTALLED })

        manager.selectUpscalerModel(AiModelManifestLoader.ANIME_VIDEO_X2_ID)
        assertEquals(AiModelManifestLoader.ANIME_VIDEO_X2_ID, manager.selectedUpscalerId.value)

        assertTrue(AiModelManager.isNewerVersion("v0.2.6.0", "v0.2.5.0"))
        assertFalse(AiModelManager.isNewerVersion("v0.2.5.0", "v0.2.5.0"))
    }

    @Test
    fun `compatibility checker flags low storage and unsupported abi`() {
        val spec = AiModelManifestLoader.parseJson(
            """
            {
              "models": [{
                "id": "sr",
                "name": "Real-ESRGAN",
                "supportedAbis": ["arm64-v8a"],
                "minRamMb": 3072,
                "minStorageMb": 200,
                "downloadSizeBytes": 33540549,
                "installedSizeBytes": 33540549
              }]
            }
            """.trimIndent()
        ).first()

        val lowDevice = DeviceCapabilities(
            totalRamMb = 2048,
            availableRamMb = 512,
            cpuCores = 4,
            supportedAbis = listOf("x86"),
            hasVulkanSupport = false,
            vulkanLevel = 0,
            freeStorageMb = 100,
        )
        val result = DeviceCompatibilityChecker.evaluate(spec, lowDevice)
        assertFalse(result.isCompatible)
        assertFalse(result.hasEnoughRam)
        assertFalse(result.hasEnoughStorage)
        assertFalse(result.hasCompatibleAbi)
    }
}
