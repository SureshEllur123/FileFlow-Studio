package com.fileflow.studio.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.StatFs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

data class DownloadProgress(
    val downloadedBytes: Long,
    val totalBytes: Long,
    val etaSeconds: Long?,
    val statusMessage: String,
)

class ModelSourceNotConfiguredException(message: String) : Exception(message)
class InsufficientStorageException(message: String) : Exception(message)
class IntegrityVerificationException(message: String) : Exception(message)
class UnsafeArchiveException(message: String) : Exception(message)

/**
 * Real HTTPS model downloader using Android's built-in HttpURLConnection.
 * Zero third-party networking SDKs are added to keep the APK lightweight.
 *
 * Strictly enforces:
 * - Only runs when explicitly invoked by the user.
 * - Downloads only the selected model's verified files (never the full desktop zip).
 * - Rejects unconfigured entries and non-HTTPS URLs (including redirects).
 * - Supports HTTP Range resume for interrupted downloads.
 * - Verifies BOTH exact byte size AND SHA-256 checksum for every file.
 * - Defends against Zip-Slip traversal on legacy archive specs.
 */
class AiModelDownloader(private val context: Context) {

    fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun isMeteredConnection(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        return cm.isActiveNetworkMetered
    }

    suspend fun downloadVerifyAndExtract(
        spec: AiModelSpec,
        stagingRoot: File,
        onProgress: (DownloadProgress) -> Unit,
        onPhaseChange: (ModelInstallStatus, String) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        if (!spec.hasVerifiedSource) {
            throw ModelSourceNotConfiguredException(
                "Model source not configured yet. Supply verified HTTPS URLs, sizes, and SHA-256 checksums in model_manifest.json."
            )
        }

        stagingRoot.mkdirs()
        val totalExpectedBytes = spec.totalDownloadBytes
        val requiredBytes = totalExpectedBytes + spec.installedSizeBytes + (32L * 1024L * 1024L)
        val freeBytes = runCatching { StatFs(stagingRoot.absolutePath).availableBytes }.getOrDefault(0L)
        if (freeBytes in 1 until requiredBytes) {
            val needMb = requiredBytes / (1024L * 1024L)
            val availMb = freeBytes / (1024L * 1024L)
            throw InsufficientStorageException(
                "Not enough storage. Needs ~$needMb MB free, $availMb MB available."
            )
        }

        val extractDir = File(stagingRoot, "extracted")
        extractDir.deleteRecursively()

        if (spec.files.isNotEmpty()) {
            downloadPerFilePack(spec, stagingRoot, extractDir, totalExpectedBytes, onProgress, onPhaseChange)
        } else {
            downloadLegacyArchivePack(spec, stagingRoot, extractDir, onProgress, onPhaseChange)
        }
    }

    private suspend fun downloadPerFilePack(
        spec: AiModelSpec,
        stagingRoot: File,
        extractDir: File,
        totalExpectedBytes: Long,
        onProgress: (DownloadProgress) -> Unit,
        onPhaseChange: (ModelInstallStatus, String) -> Unit,
    ): File {
        extractDir.mkdirs()
        val overallStartMs = System.currentTimeMillis()
        var completedBytesBefore = 0L

        try {
            spec.files.forEachIndexed { idx, fileSpec ->
                if (!fileSpec.isValid) {
                    throw SecurityException("Invalid model file specification: ${fileSpec.name}")
                }
                currentCoroutineContext().ensureActive()

                val partFile = File(stagingRoot, "${fileSpec.name}.part")
                val finalFile = File(extractDir, fileSpec.name)
                val label = "(${idx + 1}/${spec.files.size}) ${fileSpec.name}"

                onPhaseChange(ModelInstallStatus.DOWNLOADING, "Downloading $label…")
                downloadSingleFileWithResume(
                    initialUrl = fileSpec.url,
                    expectedFileBytes = fileSpec.sizeBytes,
                    partFile = partFile,
                ) { fileDownloaded, _ ->
                    val aggDownloaded = (completedBytesBefore + fileDownloaded).coerceAtMost(totalExpectedBytes)
                    val elapsedSec = ((System.currentTimeMillis() - overallStartMs) / 1000.0).coerceAtLeast(0.2)
                    val speedBps = aggDownloaded / elapsedSec
                    val eta = if (totalExpectedBytes > aggDownloaded && speedBps > 1024.0) {
                        ((totalExpectedBytes - aggDownloaded) / speedBps).toLong().coerceAtLeast(1L)
                    } else null
                    onProgress(
                        DownloadProgress(
                            downloadedBytes = aggDownloaded,
                            totalBytes = totalExpectedBytes,
                            etaSeconds = eta,
                            statusMessage = "Downloading $label…",
                        )
                    )
                }

                currentCoroutineContext().ensureActive()
                onPhaseChange(ModelInstallStatus.VERIFYING, "Verifying SHA-256 of ${fileSpec.name}…")
                verifyFileIntegrity(partFile, fileSpec.sizeBytes, fileSpec.sha256, fileSpec.name)

                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }
                completedBytesBefore += fileSpec.sizeBytes
            }

            onProgress(
                DownloadProgress(
                    downloadedBytes = totalExpectedBytes,
                    totalBytes = totalExpectedBytes,
                    etaSeconds = 0L,
                    statusMessage = "All model files verified",
                )
            )
            onPhaseChange(ModelInstallStatus.INSTALLING, "Installing model files…")
            verifyRequiredFilesPresent(spec.requiredFiles, extractDir)
            return extractDir
        } catch (ce: CancellationException) {
            // Preserve .part files so interrupted downloads can resume.
            extractDir.deleteRecursively()
            throw ce
        } catch (e: Exception) {
            extractDir.deleteRecursively()
            throw e
        }
    }

    private suspend fun downloadLegacyArchivePack(
        spec: AiModelSpec,
        stagingRoot: File,
        extractDir: File,
        onProgress: (DownloadProgress) -> Unit,
        onPhaseChange: (ModelInstallStatus, String) -> Unit,
    ): File {
        val partFile = File(stagingRoot, "${spec.id}-${spec.version}.part")
        val archiveFile = File(stagingRoot, "${spec.id}-${spec.version}.archive")
        val startTimeMs = System.currentTimeMillis()
        try {
            onPhaseChange(ModelInstallStatus.DOWNLOADING, "Connecting securely…")
            downloadSingleFileWithResume(
                initialUrl = spec.downloadUrl,
                expectedFileBytes = spec.downloadSizeBytes,
                partFile = partFile,
            ) { downloaded, total ->
                val elapsedSec = ((System.currentTimeMillis() - startTimeMs) / 1000.0).coerceAtLeast(0.2)
                val speedBps = downloaded / elapsedSec
                val eta = if (total > downloaded && speedBps > 1024.0) {
                    ((total - downloaded) / speedBps).toLong().coerceAtLeast(1L)
                } else null
                onProgress(
                    DownloadProgress(
                        downloadedBytes = downloaded,
                        totalBytes = total,
                        etaSeconds = eta,
                        statusMessage = "Downloading model…",
                    )
                )
            }

            currentCoroutineContext().ensureActive()
            onPhaseChange(ModelInstallStatus.VERIFYING, "Verifying SHA-256 integrity…")
            verifyFileIntegrity(partFile, spec.downloadSizeBytes, spec.sha256, spec.id)

            if (archiveFile.exists()) archiveFile.delete()
            if (!partFile.renameTo(archiveFile)) {
                partFile.copyTo(archiveFile, overwrite = true)
                partFile.delete()
            }

            currentCoroutineContext().ensureActive()
            onPhaseChange(ModelInstallStatus.INSTALLING, "Extracting model files…")
            val maxExtractBytes = maxOf(spec.installedSizeBytes * 2L, spec.downloadSizeBytes * 4L, 512L * 1024L * 1024L)
            if (isZipFile(archiveFile)) {
                extractZipSafely(archiveFile, extractDir, maxExtractBytes)
                archiveFile.delete()
            } else {
                extractDir.mkdirs()
                val singleName = spec.requiredFiles.firstOrNull() ?: "${spec.id}.bin"
                archiveFile.copyTo(File(extractDir, singleName), overwrite = true)
                archiveFile.delete()
            }

            verifyRequiredFilesPresent(spec.requiredFiles, extractDir)
            return extractDir
        } catch (ce: CancellationException) {
            extractDir.deleteRecursively()
            throw ce
        } catch (e: Exception) {
            extractDir.deleteRecursively()
            archiveFile.delete()
            throw e
        }
    }

    private suspend fun downloadSingleFileWithResume(
        initialUrl: String,
        expectedFileBytes: Long,
        partFile: File,
        onBytes: (downloaded: Long, total: Long) -> Unit,
    ) {
        var existingBytes = if (partFile.exists()) partFile.length() else 0L
        if (expectedFileBytes > 0L && existingBytes == expectedFileBytes) {
            // Already fully downloaded from an earlier attempt; let caller verify SHA-256.
            onBytes(existingBytes, expectedFileBytes)
            return
        }
        if (expectedFileBytes > 0L && existingBytes > expectedFileBytes) {
            partFile.delete()
            existingBytes = 0L
        }

        val connection = openHttpsWithRedirects(initialUrl, existingBytes)
        try {
            val code = connection.responseCode
            val resumed = code == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0L
            if (code != HttpURLConnection.HTTP_OK && !resumed) {
                throw Exception("Server returned HTTP $code while downloading ${partFile.nameWithoutExtension}.")
            }

            if (!resumed && existingBytes > 0L) {
                partFile.delete()
                existingBytes = 0L
            }

            val contentLen = connection.contentLengthLong
            val totalBytes = when {
                resumed && contentLen > 0L -> existingBytes + contentLen
                contentLen > 0L -> contentLen
                else -> expectedFileBytes
            }

            var downloaded = existingBytes
            var lastEmitMs = 0L
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)

            connection.inputStream.use { input ->
                val out = if (resumed) {
                    RandomAccessFile(partFile, "rw").also { it.seek(existingBytes) }
                } else {
                    RandomAccessFile(partFile, "rw").also { it.setLength(0L) }
                }
                out.use { raf ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        raf.write(buffer, 0, read)
                        downloaded += read

                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= 150L) {
                            lastEmitMs = now
                            onBytes(downloaded, totalBytes)
                        }
                    }
                }
            }
            onBytes(downloaded, if (totalBytes > 0L) totalBytes else downloaded)
        } finally {
            connection.disconnect()
        }
    }

    private fun openHttpsWithRedirects(urlString: String, rangeStart: Long, maxRedirects: Int = 6): HttpURLConnection {
        var current = urlString
        repeat(maxRedirects + 1) {
            val url = URL(current)
            if (!url.protocol.equals("https", ignoreCase = true)) {
                throw SecurityException("Refused non-HTTPS connection or redirect: $current")
            }
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "FileFlowStudio-Android/1.0")
                if (rangeStart > 0L) {
                    setRequestProperty("Range", "bytes=$rangeStart-")
                }
            }
            conn.connect()
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) throw Exception("Redirect missing Location header.")
                current = URL(url, location).toString()
            } else {
                return conn
            }
        }
        throw Exception("Too many redirects while contacting model host.")
    }

    private fun verifyRequiredFilesPresent(requiredFiles: List<String>, extractDir: File) {
        if (requiredFiles.isNotEmpty()) {
            val missing = requiredFiles.filterNot { req -> findFileRecursively(extractDir, req) != null }
            if (missing.isNotEmpty()) {
                throw IntegrityVerificationException("Downloaded pack is missing required files: ${missing.joinToString(", ")}")
            }
        }
    }

    private fun isZipFile(file: File): Boolean {
        if (file.length() < 4) return false
        return runCatching {
            FileInputStream(file).use { fis ->
                val header = ByteArray(4)
                fis.read(header) == 4 && header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()
            }
        }.getOrDefault(false)
    }

    private fun findFileRecursively(root: File, name: String): File? {
        if (!root.exists()) return null
        return root.walkTopDown().firstOrNull { it.isFile && it.name.equals(name, ignoreCase = false) }
    }

    companion object {
        fun verifyFileIntegrity(
            file: File,
            expectedSizeBytes: Long,
            expectedSha256: String,
            displayName: String = file.name,
        ) {
            if (!file.exists()) {
                throw IntegrityVerificationException("Missing downloaded file: $displayName")
            }
            if (expectedSizeBytes > 0L && file.length() != expectedSizeBytes) {
                file.delete()
                throw IntegrityVerificationException(
                    "Size mismatch for $displayName (expected $expectedSizeBytes bytes, got ${file.length()} bytes)."
                )
            }
            val actualSha = sha256Hex(file)
            if (!actualSha.equals(expectedSha256, ignoreCase = true)) {
                file.delete()
                throw IntegrityVerificationException(
                    "SHA-256 mismatch for $displayName (expected ${expectedSha256.take(12)}…, got ${actualSha.take(12)}…)."
                )
            }
        }

        fun sha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { fis ->
                val buf = ByteArray(8192)
                var read: Int
                while (fis.read(buf).also { read = it } != -1) {
                    digest.update(buf, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun extractZipSafely(zipFile: File, destDir: File, maxTotalBytes: Long = 512L * 1024L * 1024L) {
            destDir.mkdirs()
            val canonicalDest = destDir.canonicalFile
            var totalExtracted = 0L
            val buffer = ByteArray(8192)

            ZipInputStream(FileInputStream(zipFile).buffered()).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val outFile = File(canonicalDest, entry.name)
                    val canonicalOut = outFile.canonicalFile
                    if (!canonicalOut.path.startsWith(canonicalDest.path + File.separator) &&
                        canonicalOut != canonicalDest
                    ) {
                        throw UnsafeArchiveException("Blocked unsafe ZIP entry path: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        canonicalOut.mkdirs()
                    } else {
                        canonicalOut.parentFile?.mkdirs()
                        FileOutputStream(canonicalOut).use { fos ->
                            var read: Int
                            while (zis.read(buffer).also { read = it } != -1) {
                                totalExtracted += read
                                if (totalExtracted > maxTotalBytes) {
                                    throw UnsafeArchiveException("Archive exceeded safe extraction limit.")
                                }
                                fos.write(buffer, 0, read)
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }
        }
    }
}
