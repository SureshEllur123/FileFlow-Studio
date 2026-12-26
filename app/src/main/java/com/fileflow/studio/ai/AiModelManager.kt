package com.fileflow.studio.ai

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Manages optional offline AI models independently of temporary cache and history.
 * - Registry persists under filesDir/ai_models/installed_models.json.
 * - Installed model files live under filesDir/ai_models/installed/<modelId>/.
 * - Clearing temp cache or processing history NEVER removes installed models.
 */
class AiModelManager(
    private val context: Context,
    private val downloader: AiModelDownloader = AiModelDownloader(context),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val rootDir = File(context.filesDir, "ai_models").apply { mkdirs() }
    private val installedRoot = File(rootDir, "installed").apply { mkdirs() }
    private val stagingRoot = File(rootDir, "staging").apply { mkdirs() }
    private val registryFile = File(rootDir, "installed_models.json")

    val deviceCapabilities: DeviceCapabilities by lazy { DeviceCompatibilityChecker.probe(context) }

    private val specs: List<AiModelSpec> = AiModelManifestLoader.loadFromAssets(context)
    private val activeJobs = mutableMapOf<String, Job>()

    private val _models = MutableStateFlow(buildInitialStates())
    val models: StateFlow<List<ModelState>> = _models.asStateFlow()

    private val _selectedUpscalerId = MutableStateFlow(resolveDefaultUpscalerId())
    val selectedUpscalerId: StateFlow<String> = _selectedUpscalerId.asStateFlow()

    private val _lastCompletedInstallId = MutableStateFlow<String?>(null)
    val lastCompletedInstallId: StateFlow<String?> = _lastCompletedInstallId.asStateFlow()

    fun selectUpscalerModel(modelId: String) {
        if (specs.any { it.id == modelId && it.isUpscaler }) {
            _selectedUpscalerId.value = modelId
        }
    }

    fun consumeLastCompletedInstall() {
        _lastCompletedInstallId.value = null
    }

    fun isNetworkAvailable(): Boolean = downloader.isNetworkAvailable()
    fun isMeteredConnection(): Boolean = downloader.isMeteredConnection()

    fun compatibilityFor(spec: AiModelSpec): CompatibilityCheckResult =
        DeviceCompatibilityChecker.evaluate(spec, deviceCapabilities)

    fun stateFor(modelId: String): ModelState? = _models.value.firstOrNull { it.spec.id == modelId }

    fun installedDirectoryFor(modelId: String): File? {
        val record = readRegistry()[modelId] ?: return null
        val dir = File(record.installPath)
        return if (dir.exists() && dir.isDirectory && isInsideInstalledRoot(dir)) dir else null
    }

    fun totalInstalledBytes(): Long =
        readRegistry().values.sumOf { rec ->
            val f = File(rec.installPath)
            if (f.exists()) folderSize(f) else rec.installedSizeBytes
        }

    fun startDownload(modelId: String, onMessage: (String) -> Unit = {}) {
        val spec = specs.firstOrNull { it.id == modelId } ?: return
        if (!spec.hasVerifiedSource) {
            val msg = "Model source not configured yet."
            updateState(modelId) {
                it.copy(
                    status = ModelInstallStatus.NOT_CONFIGURED,
                    errorMessage = msg,
                    statusMessage = "Source not configured",
                )
            }
            onMessage(msg)
            return
        }

        if (activeJobs[modelId]?.isActive == true) return

        val compat = compatibilityFor(spec)
        if (!compat.hasEnoughStorage) {
            val msg = compat.issues.firstOrNull { it.contains("storage", ignoreCase = true) }
                ?: "Insufficient free storage to download this model."
            updateState(modelId) { it.copy(status = ModelInstallStatus.ERROR, errorMessage = msg) }
            onMessage(msg)
            return
        }

        if (!downloader.isNetworkAvailable()) {
            val msg = "No internet connection. Connect to download once, then use completely offline."
            updateState(modelId) { it.copy(status = ModelInstallStatus.ERROR, errorMessage = msg) }
            onMessage(msg)
            return
        }

        val job = scope.launch {
            val modelStaging = File(stagingRoot, spec.id).apply { mkdirs() }
            try {
                updateState(modelId) {
                    it.copy(
                        status = ModelInstallStatus.DOWNLOADING,
                        downloadedBytes = 0L,
                        totalBytes = spec.totalDownloadBytes,
                        etaSeconds = null,
                        statusMessage = "Starting secure download…",
                        errorMessage = null,
                    )
                }

                val extractedDir = downloader.downloadVerifyAndExtract(
                    spec = spec,
                    stagingRoot = modelStaging,
                    onProgress = { prog ->
                        updateState(modelId) {
                            it.copy(
                                status = ModelInstallStatus.DOWNLOADING,
                                downloadedBytes = prog.downloadedBytes,
                                totalBytes = prog.totalBytes,
                                etaSeconds = prog.etaSeconds,
                                statusMessage = prog.statusMessage,
                            )
                        }
                    },
                    onPhaseChange = { phase, msg ->
                        updateState(modelId) { it.copy(status = phase, statusMessage = msg) }
                    },
                )

                // Atomic promotion from staging to installed/<id>
                val targetDir = File(installedRoot, spec.id)
                val backupDir = File(installedRoot, "${spec.id}.bak")
                backupDir.deleteRecursively()
                if (targetDir.exists()) targetDir.renameTo(backupDir)

                val promoted = extractedDir.renameTo(targetDir)
                if (!promoted) {
                    extractedDir.copyRecursively(targetDir, overwrite = true)
                    extractedDir.deleteRecursively()
                }
                backupDir.deleteRecursively()
                modelStaging.deleteRecursively()

                val installedBytes = folderSize(targetDir)
                val record = InstalledModelRecord(
                    modelId = spec.id,
                    version = spec.version,
                    installPath = targetDir.absolutePath,
                    installedSizeBytes = installedBytes,
                    verifiedSha256 = spec.manifestDigest,
                    installedAt = System.currentTimeMillis(),
                )
                saveRecord(record)

                updateState(modelId) {
                    it.copy(
                        status = ModelInstallStatus.INSTALLED,
                        installedRecord = record,
                        downloadedBytes = spec.totalDownloadBytes,
                        totalBytes = spec.totalDownloadBytes,
                        etaSeconds = 0L,
                        statusMessage = "AI model installed – Available offline.",
                        errorMessage = null,
                    )
                }
                if (spec.isUpscaler) {
                    _selectedUpscalerId.value = spec.id
                }
                _lastCompletedInstallId.value = modelId
                onMessage("${spec.name} is verified and ready offline.")
            } catch (ce: CancellationException) {
                val restoredStatus = if (readRegistry().containsKey(modelId)) {
                    ModelInstallStatus.INSTALLED
                } else {
                    ModelInstallStatus.NOT_INSTALLED
                }
                updateState(modelId) {
                    it.copy(
                        status = restoredStatus,
                        etaSeconds = null,
                        statusMessage = "Download cancelled",
                        errorMessage = null,
                    )
                }
                throw ce
            } catch (e: Exception) {
                val err = e.message ?: "Download failed. Please retry."
                updateState(modelId) {
                    it.copy(
                        status = if (e is ModelSourceNotConfiguredException) ModelInstallStatus.NOT_CONFIGURED else ModelInstallStatus.ERROR,
                        etaSeconds = null,
                        statusMessage = "Failed",
                        errorMessage = err,
                    )
                }
                onMessage(err)
            } finally {
                activeJobs.remove(modelId)
            }
        }
        activeJobs[modelId] = job
    }

    fun cancelDownload(modelId: String) {
        activeJobs[modelId]?.cancel()
    }

    fun deleteModel(modelId: String, onMessage: (String) -> Unit = {}) {
        activeJobs[modelId]?.cancel()
        val spec = specs.firstOrNull { it.id == modelId } ?: return
        val record = readRegistry()[modelId]
        if (record != null) {
            val dir = File(record.installPath)
            if (isInsideInstalledRoot(dir)) {
                dir.deleteRecursively()
            }
            removeRecord(modelId)
        }
        File(stagingRoot, modelId).deleteRecursively()
        val nextStatus = if (spec.hasVerifiedSource) ModelInstallStatus.NOT_INSTALLED else ModelInstallStatus.NOT_CONFIGURED
        updateState(modelId) {
            ModelState(
                spec = spec,
                status = nextStatus,
                installedRecord = null,
                statusMessage = null,
                errorMessage = null,
            )
        }
        onMessage("Removed ${spec.name}. Your saved photos and files were not touched.")
    }

    fun checkForUpdates(): List<AiModelSpec> {
        val registry = readRegistry()
        return specs.filter { spec ->
            val rec = registry[spec.id] ?: return@filter false
            spec.hasVerifiedSource && isNewerVersion(spec.version, rec.version)
        }
    }

    fun refreshStatuses() {
        _models.value = buildInitialStates()
    }

    private fun resolveDefaultUpscalerId(): String {
        val registry = readRegistry()
        val installedUpscaler = specs.firstOrNull { it.isUpscaler && registry.containsKey(it.id) }
        return installedUpscaler?.id
            ?: specs.firstOrNull { it.isRecommended }?.id
            ?: AiModelManifestLoader.REAL_ESRGAN_X4PLUS_ID
    }

    private fun buildInitialStates(): List<ModelState> {
        val registry = readRegistry()
        return specs.map { spec ->
            val rec = registry[spec.id]
            val validDir = rec?.let { File(it.installPath) }?.takeIf { it.exists() && isInsideInstalledRoot(it) }
            val status = when {
                validDir != null && spec.hasVerifiedSource && isNewerVersion(spec.version, rec.version) ->
                    ModelInstallStatus.UPDATE_AVAILABLE
                validDir != null -> ModelInstallStatus.INSTALLED
                !spec.hasVerifiedSource -> ModelInstallStatus.NOT_CONFIGURED
                else -> ModelInstallStatus.NOT_INSTALLED
            }
            ModelState(
                spec = spec,
                status = status,
                installedRecord = if (validDir != null) rec else null,
                totalBytes = spec.totalDownloadBytes,
                statusMessage = if (validDir != null) "AI model installed – Available offline." else null,
            )
        }
    }

    private fun updateState(modelId: String, transform: (ModelState) -> ModelState) {
        _models.update { list ->
            list.map { if (it.spec.id == modelId) transform(it) else it }
        }
    }

    private fun readRegistry(): Map<String, InstalledModelRecord> {
        if (!registryFile.exists()) return emptyMap()
        return runCatching {
            val arr = JSONArray(registryFile.readText())
            buildMap {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val rec = InstalledModelRecord(
                        modelId = o.getString("modelId"),
                        version = o.getString("version"),
                        installPath = o.getString("installPath"),
                        installedSizeBytes = o.optLong("installedSizeBytes", 0L),
                        verifiedSha256 = o.optString("verifiedSha256", ""),
                        installedAt = o.optLong("installedAt", 0L),
                    )
                    put(rec.modelId, rec)
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun saveRecord(record: InstalledModelRecord) {
        val map = readRegistry().toMutableMap()
        map[record.modelId] = record
        writeRegistry(map)
    }

    private fun removeRecord(modelId: String) {
        val map = readRegistry().toMutableMap()
        map.remove(modelId)
        writeRegistry(map)
    }

    private fun writeRegistry(records: Map<String, InstalledModelRecord>) {
        val arr = JSONArray()
        records.values.forEach { rec ->
            arr.put(
                JSONObject().apply {
                    put("modelId", rec.modelId)
                    put("version", rec.version)
                    put("installPath", rec.installPath)
                    put("installedSizeBytes", rec.installedSizeBytes)
                    put("verifiedSha256", rec.verifiedSha256)
                    put("installedAt", rec.installedAt)
                }
            )
        }
        val tmp = File(rootDir, "installed_models.json.tmp")
        tmp.writeText(arr.toString(2))
        if (!tmp.renameTo(registryFile)) {
            tmp.copyTo(registryFile, overwrite = true)
            tmp.delete()
        }
    }

    private fun isInsideInstalledRoot(file: File): Boolean = runCatching {
        val rootPath = installedRoot.canonicalPath
        val targetPath = file.canonicalPath
        targetPath.startsWith(rootPath + File.separator)
    }.getOrDefault(false)

    private fun folderSize(dir: File): Long =
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    companion object {
        fun isNewerVersion(candidate: String, current: String): Boolean {
            val cClean = candidate.removePrefix("v").removePrefix("V")
            val rClean = current.removePrefix("v").removePrefix("V")
            val cParts = cClean.split(".").map { it.toIntOrNull() ?: 0 }
            val rParts = rClean.split(".").map { it.toIntOrNull() ?: 0 }
            val maxLen = maxOf(cParts.size, rParts.size)
            for (i in 0 until maxLen) {
                val c = cParts.getOrElse(i) { 0 }
                val r = rParts.getOrElse(i) { 0 }
                if (c != r) return c > r
            }
            return false
        }
    }
}
