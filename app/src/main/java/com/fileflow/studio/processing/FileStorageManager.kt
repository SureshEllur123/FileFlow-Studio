package com.fileflow.studio.processing

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.fileflow.studio.data.model.LocalInputFile
import com.fileflow.studio.data.model.OutputFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.DecimalFormat
import java.util.UUID

class FileStorageManager(private val context: Context) {

    /** Open any picked URI: local file, content stream, or file descriptor fallback. */
    fun openUriInput(uri: Uri): java.io.InputStream? {
        if (uri.scheme == "file") {
            val f = File(uri.path ?: return null)
            return if (f.exists()) f.inputStream() else null
        }
        return runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
            ?: runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")?.let {
                    android.os.ParcelFileDescriptor.AutoCloseInputStream(it)
                }
            }.getOrNull()
    }

    val tempDir: File
        get() = File(context.cacheDir, "ff_temp").apply { mkdirs() }

    val outputDir: File
        get() = File(context.filesDir, "ff_outputs").apply { mkdirs() }

    val tessDataDir: File
        get() = File(context.filesDir, "tessdata").apply { mkdirs() }

    val optionalModelsDir: File
        get() = File(context.filesDir, "optional_models").apply { mkdirs() }

    fun createTempFile(prefix: String, extension: String): File {
        val cleanExt = extension.trimStart('.')
        return File(tempDir, "${prefix}_${UUID.randomUUID().toString().take(8)}.$cleanExt")
    }

    fun createOutputFile(displayName: String): File {
        val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val unique = "${System.currentTimeMillis() % 100000}_$safeName"
        return File(outputDir, unique)
    }

    suspend fun queryInputMetadata(uri: Uri): LocalInputFile = withContext(Dispatchers.IO) {
        var name = "file_${System.currentTimeMillis() % 10000}"
        var size = 0L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) name = cursor.getString(nameIdx)
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
            }
        }
        val mime = context.contentResolver.getType(uri) ?: guessMimeFromName(name)
        LocalInputFile(uri = uri, displayName = name, sizeBytes = size, mimeType = mime)
    }

    suspend fun copyUriToTempFile(uri: Uri, prefix: String = "in", defaultExt: String = "bin"): File =
        withContext(Dispatchers.IO) {
            val meta = queryInputMetadata(uri)
            val ext = meta.displayName.substringAfterLast('.', defaultExt).lowercase()
            val dest = createTempFile(prefix, ext)
            openUriInput(uri)?.use { input ->
                FileOutputStream(dest).use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
            } ?: error("Unable to open selected file locally. Please pick it again.")
            dest
        }

    fun copyUriToTempFileSync(uri: Uri, prefix: String = "pdf_q", ext: String = "pdf"): File {
        val dest = createTempFile(prefix, ext)
        openUriInput(uri)?.use { input ->
            FileOutputStream(dest).use { output -> input.copyTo(output, bufferSize = 32 * 1024) }
        } ?: error("Unable to open selected file locally. Please pick it again.")
        return dest
    }

    suspend fun saveFileToUri(source: File, destinationUri: Uri): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openOutputStream(destinationUri, "w")?.use { output ->
                    source.inputStream().use { input ->
                        input.copyTo(output, bufferSize = 32 * 1024)
                    }
                } ?: return@runCatching false
                true
            }.getOrDefault(false)
        }

    suspend fun importPackToDir(uri: Uri, targetDir: File): File = withContext(Dispatchers.IO) {
        val meta = queryInputMetadata(uri)
        val safe = meta.displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val dest = File(targetDir, safe)
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dest).use { output -> input.copyTo(output) }
        } ?: error("Unable to read selected pack file.")
        dest
    }

    fun listInstalledTessPacks(): List<File> =
        tessDataDir.listFiles()?.filter { it.isFile }?.sortedBy { it.name } ?: emptyList()

    fun listInstalledOptionalModels(): List<File> =
        optionalModelsDir.listFiles()?.filter { it.isFile }?.sortedBy { it.name } ?: emptyList()

    fun shareOutput(outputFile: OutputFile) {
        shareFile(outputFile.file, outputFile.mimeType, outputFile.displayName)
    }

    fun shareFile(file: File, mimeType: String, title: String = file.name) {
        if (!file.exists()) return
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Share locally").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun openFileExternally(file: File, mimeType: String) {
        if (!file.exists()) return
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun tempCacheSizeBytes(): Long = folderSize(tempDir)
    fun outputsSizeBytes(): Long = folderSize(outputDir)

    fun clearTempCache(): Long {
        val before = folderSize(tempDir)
        tempDir.listFiles()?.forEach { it.deleteRecursively() }
        return before
    }

    fun cleanupTempFiles(vararg files: File?) {
        files.forEach { f ->
            runCatching {
                if (f != null && f.exists() && f.canonicalPath.startsWith(tempDir.canonicalPath)) {
                    f.delete()
                }
            }
        }
    }

    private fun folderSize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    companion object {
        private val df = DecimalFormat("#.##")

        fun formatBytes(bytes: Long): String {
            if (bytes <= 0L) return "0 B"
            val kb = 1024.0
            val mb = kb * 1024.0
            val gb = mb * 1024.0
            return when {
                bytes >= gb -> "${df.format(bytes / gb)} GB"
                bytes >= mb -> "${df.format(bytes / mb)} MB"
                bytes >= kb -> "${df.format(bytes / kb)} KB"
                else -> "$bytes B"
            }
        }

        fun guessMimeFromName(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
            "pdf" -> "application/pdf"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "txt" -> "text/plain"
            "html", "htm" -> "text/html"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            else -> "application/octet-stream"
        }

        fun formatSavingsPercent(beforeBytes: Long, afterBytes: Long): String {
            if (beforeBytes <= 0L) return ""
            val pct = ((beforeBytes - afterBytes) * 100.0 / beforeBytes)
            return if (pct >= 0) "-${df.format(pct)}%" else "+${df.format(-pct)}%"
        }
    }
}
