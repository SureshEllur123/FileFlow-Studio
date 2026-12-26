package com.fileflow.studio.ai

import android.content.Context
import org.json.JSONObject
import java.util.Locale

data class ModelFileSpec(
    val name: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
) {
    val isValid: Boolean
        get() = name.isNotBlank() &&
            !name.contains("..") &&
            !name.contains("/") &&
            !name.contains("\\") &&
            url.startsWith("https://", ignoreCase = true) &&
            sizeBytes > 0L &&
            isValidSha256(sha256)
}

data class AiModelSpec(
    val id: String,
    val name: String,
    val displayTitle: String,
    val version: String,
    val description: String,
    val usageNote: String = "",
    val category: String,
    val isRecommended: Boolean = false,
    val nativeScale: Int = 4,
    val downloadUrl: String = "",
    val sha256: String = "",
    val downloadSizeBytes: Long = 0L,
    val installedSizeBytes: Long = 0L,
    val supportedScales: List<Int> = emptyList(),
    val supportedAbis: List<String> = emptyList(),
    val minRamMb: Int = 2048,
    val minStorageMb: Int = 128,
    val engineType: String = "ncnn-vulkan",
    val requiredFiles: List<String> = emptyList(),
    val files: List<ModelFileSpec> = emptyList(),
    val license: String = "Unknown",
    val provenanceUrl: String = "",
    val provenanceSha256: String = "",
    val provenanceSizeBytes: Long = 0L,
    val configured: Boolean = false,
) {
    val totalDownloadBytes: Long
        get() = if (files.isNotEmpty()) files.sumOf { it.sizeBytes } else downloadSizeBytes

    /** True only when configured and either all per-file specs OR legacy single-archive fields are verified HTTPS + SHA-256. */
    val hasVerifiedSource: Boolean
        get() = configured && if (files.isNotEmpty()) {
            files.all { it.isValid }
        } else {
            downloadUrl.startsWith("https://", ignoreCase = true) &&
                isValidSha256(sha256) &&
                downloadSizeBytes > 0L
        }

    val isUpscaler: Boolean get() = category == "upscaling"
    val manifestDigest: String
        get() = if (files.isNotEmpty()) files.joinToString(",") { "${it.name}:${it.sha256.lowercase()}" } else sha256.lowercase()
}

data class InstalledModelRecord(
    val modelId: String,
    val version: String,
    val installPath: String,
    val installedSizeBytes: Long,
    val verifiedSha256: String,
    val installedAt: Long,
)

enum class ModelInstallStatus {
    NOT_CONFIGURED,
    NOT_INSTALLED,
    DOWNLOADING,
    VERIFYING,
    INSTALLING,
    INSTALLED,
    UPDATE_AVAILABLE,
    ERROR,
}

data class ModelState(
    val spec: AiModelSpec,
    val status: ModelInstallStatus,
    val installedRecord: InstalledModelRecord? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = spec.totalDownloadBytes,
    val etaSeconds: Long? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
) {
    val progress: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

private fun isValidSha256(value: String): Boolean =
    value.length == 64 && value.all { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' }

fun formatDecimalMb(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / 1_000_000.0
    // Round up slightly at 1.25 MB -> 1.3 MB, 33.54 -> 33.5 MB, 8.97 -> 9.0 MB
    return if (mb >= 1.0) {
        String.format(Locale.US, "%.1f MB", mb)
    } else {
        String.format(Locale.US, "%.0f KB", bytes / 1_000.0)
    }
}

object AiModelManifestLoader {
    const val MANIFEST_ASSET_PATH = "models/model_manifest.json"
    const val REAL_ESRGAN_X4PLUS_ID = "realesrgan-x4plus"
    const val ANIME_VIDEO_X2_ID = "realesr-animevideov3-x2"
    const val REAL_ESRGAN_X4PLUS_ANIME_ID = "realesrgan-x4plus-anime"
    const val ANIME_VIDEO_X4_ID = "realesr-animevideov3-x4"
    const val REAL_ESRGAN_ID = REAL_ESRGAN_X4PLUS_ID

    fun loadFromAssets(context: Context): List<AiModelSpec> = runCatching {
        val raw = context.assets.open(MANIFEST_ASSET_PATH).bufferedReader().use { it.readText() }
        parseJson(raw)
    }.getOrDefault(emptyList())

    fun parseJson(jsonText: String): List<AiModelSpec> {
        val root = JSONObject(jsonText)
        val arr = root.getJSONArray("models")
        return List(arr.length()) { idx ->
            val obj = arr.getJSONObject(idx)
            val scalesArr = obj.optJSONArray("supportedScales")
            val abisArr = obj.optJSONArray("supportedAbis")
            val reqFilesArr = obj.optJSONArray("requiredFiles")
            val filesArr = obj.optJSONArray("files")

            val parsedFiles = if (filesArr != null) {
                List(filesArr.length()) { fi ->
                    val fo = filesArr.getJSONObject(fi)
                    ModelFileSpec(
                        name = fo.getString("name").trim(),
                        url = fo.getString("url").trim(),
                        sizeBytes = fo.getLong("sizeBytes"),
                        sha256 = fo.getString("sha256").trim().lowercase(),
                    )
                }
            } else {
                emptyList()
            }

            val dlSize = obj.optLong("downloadSizeBytes", 0L).let {
                if (it > 0L) it else parsedFiles.sumOf { f -> f.sizeBytes }
            }
            val instSize = obj.optLong("installedSizeBytes", 0L).let {
                if (it > 0L) it else dlSize
            }

            AiModelSpec(
                id = obj.getString("id"),
                name = obj.getString("name"),
                displayTitle = obj.optString("displayTitle", obj.getString("name")),
                version = obj.optString("version", "1.0.0"),
                description = obj.optString("description", ""),
                usageNote = obj.optString("usageNote", ""),
                category = obj.optString("category", "general"),
                isRecommended = obj.optBoolean("isRecommended", false),
                nativeScale = obj.optInt("nativeScale", 4),
                downloadUrl = obj.optString("downloadUrl", "").trim(),
                sha256 = obj.optString("sha256", "").trim().lowercase(),
                downloadSizeBytes = dlSize,
                installedSizeBytes = instSize,
                supportedScales = if (scalesArr != null) List(scalesArr.length()) { scalesArr.getInt(it) } else emptyList(),
                supportedAbis = if (abisArr != null) List(abisArr.length()) { abisArr.getString(it) } else emptyList(),
                minRamMb = obj.optInt("minRamMb", 2048),
                minStorageMb = obj.optInt("minStorageMb", 128),
                engineType = obj.optString("engineType", "ncnn-vulkan"),
                requiredFiles = if (reqFilesArr != null) List(reqFilesArr.length()) { reqFilesArr.getString(it) } else parsedFiles.map { it.name },
                files = parsedFiles,
                license = obj.optString("license", "Unknown"),
                provenanceUrl = obj.optString("provenanceUrl", "").trim(),
                provenanceSha256 = obj.optString("provenanceSha256", "").trim().lowercase(),
                provenanceSizeBytes = obj.optLong("provenanceSizeBytes", 0L),
                configured = obj.optBoolean("configured", false),
            )
        }
    }
}
