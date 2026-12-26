package com.fileflow.studio.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fileflow.studio.FileFlowApp
import com.fileflow.studio.ai.AiModelSpec
import com.fileflow.studio.ai.CompatibilityCheckResult
import com.fileflow.studio.ai.DeviceCapabilities
import com.fileflow.studio.ai.ModelState
import com.fileflow.studio.data.model.HistoryEntity
import com.fileflow.studio.data.model.HistoryStatus
import com.fileflow.studio.data.model.LocalInputFile
import com.fileflow.studio.data.model.OutputFile
import com.fileflow.studio.data.model.ProcessedOutput
import com.fileflow.studio.data.model.QueueTask
import com.fileflow.studio.data.model.ToolCatalog
import com.fileflow.studio.data.model.ToolId
import com.fileflow.studio.data.prefs.UserSettings
import com.fileflow.studio.processing.FileStorageManager
import com.fileflow.studio.ui.theme.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

enum class NavTab(val label: String) {
    HOME("Home"),
    TOOLS("Tools"),
    HISTORY("History"),
    SETTINGS("Settings"),
}

sealed interface AppScreen {
    data object Tabs : AppScreen
    data class Workspace(val toolId: ToolId) : AppScreen
    data object Scanner : AppScreen
    data object AiUpscaler : AppScreen
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    val container = (application as FileFlowApp).container
    val storage = container.storage

    val settings: StateFlow<UserSettings> = container.settingsStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserSettings())

    val history: StateFlow<List<HistoryEntity>> = container.historyRepository.allHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _selectedTab = MutableStateFlow(NavTab.HOME)
    val selectedTab: StateFlow<NavTab> = _selectedTab.asStateFlow()

    private val _currentScreen = MutableStateFlow<AppScreen>(AppScreen.Tabs)
    val currentScreen: StateFlow<AppScreen> = _currentScreen.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _queueTasks = MutableStateFlow<List<QueueTask>>(emptyList())
    val queueTasks: StateFlow<List<QueueTask>> = _queueTasks.asStateFlow()

    private val _activeResult = MutableStateFlow<ProcessedOutput?>(null)
    val activeResult: StateFlow<ProcessedOutput?> = _activeResult.asStateFlow()

    private val _activeError = MutableStateFlow<String?>(null)
    val activeError: StateFlow<String?> = _activeError.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _cacheBytes = MutableStateFlow(storage.tempCacheSizeBytes())
    val cacheBytes: StateFlow<Long> = _cacheBytes.asStateFlow()

    private val _outputsBytes = MutableStateFlow(storage.outputsSizeBytes())
    val outputsBytes: StateFlow<Long> = _outputsBytes.asStateFlow()

    private val _tessPacks = MutableStateFlow(storage.listInstalledTessPacks())
    val tessPacks: StateFlow<List<File>> = _tessPacks.asStateFlow()

    private val _optionalModels = MutableStateFlow(storage.listInstalledOptionalModels())
    val optionalModels: StateFlow<List<File>> = _optionalModels.asStateFlow()

    val aiModels: StateFlow<List<ModelState>> = container.aiModelManager.models
    val selectedUpscalerId: StateFlow<String> = container.aiModelManager.selectedUpscalerId
    val lastCompletedAiInstallId: StateFlow<String?> = container.aiModelManager.lastCompletedInstallId
    val deviceCapabilities: DeviceCapabilities get() = container.aiModelManager.deviceCapabilities

    private val activeJobs = mutableMapOf<String, Job>()
    private val retryBlocks = mutableMapOf<String, suspend (onProgress: (Float, String) -> Unit) -> ProcessedOutput>()

    fun selectUpscalerModel(modelId: String) = container.aiModelManager.selectUpscalerModel(modelId)
    fun aiCompatibility(spec: AiModelSpec): CompatibilityCheckResult = container.aiModelManager.compatibilityFor(spec)
    fun isMeteredNetwork(): Boolean = container.aiModelManager.isMeteredConnection()
    fun isNetworkAvailable(): Boolean = container.aiModelManager.isNetworkAvailable()
    fun consumeLastCompletedAiInstall() = container.aiModelManager.consumeLastCompletedInstall()

    fun startAiModelDownload(modelId: String) {
        container.aiModelManager.startDownload(modelId) { msg -> showMessage(msg) }
    }

    fun cancelAiModelDownload(modelId: String) {
        container.aiModelManager.cancelDownload(modelId)
        showMessage("Model download cancelled.")
    }

    fun deleteAiModel(modelId: String) {
        container.aiModelManager.deleteModel(modelId) { msg -> showMessage(msg) }
    }

    fun checkAiModelUpdates() {
        val updates = container.aiModelManager.checkForUpdates()
        if (updates.isEmpty()) {
            showMessage("All installed models are up to date with the local manifest.")
        } else {
            showMessage("Updates available: ${updates.joinToString { it.name }}")
        }
    }

    fun selectTab(tab: NavTab) {
        _selectedTab.value = tab
        _currentScreen.value = AppScreen.Tabs
    }

    fun openTool(toolId: ToolId) {
        _activeResult.value = null
        _activeError.value = null
        when (toolId) {
            ToolId.DOC_SCANNER -> _currentScreen.value = AppScreen.Scanner
            ToolId.AI_SUPER_RES -> _currentScreen.value = AppScreen.AiUpscaler
            else -> _currentScreen.value = AppScreen.Workspace(toolId)
        }
    }

    fun navigateBack() {
        _activeResult.value = null
        _activeError.value = null
        _currentScreen.value = AppScreen.Tabs
    }

    fun updateSearch(query: String) {
        _searchQuery.value = query
    }

    fun clearActiveResult() {
        _activeResult.value = null
        _activeError.value = null
    }

    fun showMessage(msg: String) {
        _toastMessage.value = msg
    }

    fun consumeMessage() {
        _toastMessage.value = null
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { container.settingsStore.setThemeMode(mode) }
    }

    fun setDefaultFormat(fmt: String) {
        viewModelScope.launch { container.settingsStore.setDefaultFormat(fmt) }
    }

    fun setDefaultQuality(q: Int) {
        viewModelScope.launch { container.settingsStore.setDefaultQuality(q) }
    }

    fun setAutoStripExif(enabled: Boolean) {
        viewModelScope.launch { container.settingsStore.setAutoStripExif(enabled) }
    }

    fun toggleFavorite(toolId: ToolId) {
        viewModelScope.launch { container.settingsStore.toggleFavorite(toolId) }
    }

    fun clearTempCache() {
        val freed = storage.clearTempCache()
        refreshStorageStats()
        showMessage("Cleared ${FileStorageManager.formatBytes(freed)} of temporary cache.")
    }

    fun refreshStorageStats() {
        _cacheBytes.value = storage.tempCacheSizeBytes()
        _outputsBytes.value = storage.outputsSizeBytes()
        _tessPacks.value = storage.listInstalledTessPacks()
        _optionalModels.value = storage.listInstalledOptionalModels()
    }

    fun importTessPack(uri: Uri) {
        viewModelScope.launch {
            runCatching { storage.importPackToDir(uri, storage.tessDataDir) }
                .onSuccess {
                    refreshStorageStats()
                    showMessage("Imported language pack: ${it.name}")
                }
                .onFailure { showMessage(it.message ?: "Failed to import language pack.") }
        }
    }

    fun deletePackFile(file: File) {
        file.delete()
        refreshStorageStats()
        showMessage("Removed ${file.name}")
    }

    fun importOptionalModel(uri: Uri) {
        viewModelScope.launch {
            runCatching { storage.importPackToDir(uri, storage.optionalModelsDir) }
                .onSuccess {
                    refreshStorageStats()
                    showMessage("Imported offline pack: ${it.name}")
                }
                .onFailure { showMessage(it.message ?: "Failed to import model pack.") }
        }
    }

    /**
     * Copy every picked file into app-private cache immediately, while the
     * picker URI grant is definitely alive. Photo-picker / SAF grants are
     * temporary and were expiring before processing ran, causing
     * "Cannot read image stream" in every tool. Tools then read a local file.
     */
    suspend fun inspectInputs(uris: List<Uri>): List<LocalInputFile> =
        uris.map { uri ->
            val meta = storage.queryInputMetadata(uri)
            runCatching {
                val ext = meta.displayName.substringAfterLast('.', "bin").lowercase()
                val local = storage.copyUriToTempFile(uri, "picked", ext)
                meta.copy(uri = Uri.fromFile(local), sizeBytes = if (meta.sizeBytes > 0) meta.sizeBytes else local.length())
            }.getOrDefault(meta)
        }

    fun saveOutputToSaf(output: OutputFile, destinationUri: Uri) {
        viewModelScope.launch {
            val ok = storage.saveFileToUri(output.file, destinationUri)
            showMessage(if (ok) "Saved ${output.displayName}" else "Could not save file to selected location.")
        }
    }

    fun shareOutput(output: OutputFile) {
        storage.shareOutput(output)
    }

    fun deleteHistoryItem(item: HistoryEntity) {
        viewModelScope.launch {
            item.outputPath?.let { runCatching { File(it).delete() } }
            container.historyRepository.deleteById(item.id)
            refreshStorageStats()
        }
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            container.historyRepository.clearAll()
            refreshStorageStats()
            showMessage("Local processing history cleared.")
        }
    }

    fun runToolJob(
        toolId: ToolId,
        inputSummary: String,
        block: suspend (onProgress: (Float, String) -> Unit) -> ProcessedOutput,
    ) {
        val spec = ToolCatalog.find(toolId)
        val taskId = UUID.randomUUID().toString()
        retryBlocks[taskId] = block
        _activeResult.value = null
        _activeError.value = null

        val initialTask = QueueTask(
            id = taskId,
            toolId = toolId,
            toolTitle = spec.title,
            status = HistoryStatus.RUNNING,
            progress = 0.05f,
            statusMessage = "Starting locally…",
            inputSummary = inputSummary,
        )
        _queueTasks.update { listOf(initialTask) + it.take(19) }

        val job = viewModelScope.launch {
            val historyId = container.historyRepository.insert(
                HistoryEntity(
                    toolId = toolId.name,
                    toolTitle = spec.title,
                    category = spec.category.label,
                    inputNames = inputSummary,
                    inputTotalBytes = 0L,
                    status = HistoryStatus.RUNNING,
                    summary = "Processing locally…",
                )
            )
            try {
                val result = block { prog, msg ->
                    _queueTasks.update { list ->
                        list.map { if (it.id == taskId) it.copy(progress = prog.coerceIn(0f, 1f), statusMessage = msg) else it }
                    }
                }
                _activeResult.value = result
                _queueTasks.update { list ->
                    list.map {
                        if (it.id == taskId) it.copy(
                            status = HistoryStatus.COMPLETED,
                            progress = 1f,
                            statusMessage = result.summary,
                        ) else it
                    }
                }
                val first = result.primaryFile
                container.historyRepository.update(
                    HistoryEntity(
                        id = historyId,
                        toolId = toolId.name,
                        toolTitle = spec.title,
                        category = spec.category.label,
                        inputNames = inputSummary,
                        inputTotalBytes = result.inputTotalBytes,
                        outputPath = first?.file?.absolutePath,
                        outputDisplayName = first?.displayName,
                        outputMimeType = first?.mimeType,
                        outputBytes = result.totalOutputBytes,
                        status = HistoryStatus.COMPLETED,
                        summary = result.summary,
                        durationMs = result.durationMs,
                    )
                )
                refreshStorageStats()
            } catch (ce: CancellationException) {
                _queueTasks.update { list ->
                    list.map {
                        if (it.id == taskId) it.copy(status = HistoryStatus.CANCELLED, statusMessage = "Cancelled by user") else it
                    }
                }
                container.historyRepository.update(
                    HistoryEntity(
                        id = historyId,
                        toolId = toolId.name,
                        toolTitle = spec.title,
                        category = spec.category.label,
                        inputNames = inputSummary,
                        inputTotalBytes = 0L,
                        status = HistoryStatus.CANCELLED,
                        summary = "Cancelled",
                    )
                )
                storage.clearTempCache()
                refreshStorageStats()
                throw ce
            } catch (e: Exception) {
                val err = e.message ?: "Local processing failed."
                _activeError.value = err
                _queueTasks.update { list ->
                    list.map {
                        if (it.id == taskId) it.copy(status = HistoryStatus.FAILED, statusMessage = "Failed", errorMessage = err) else it
                    }
                }
                container.historyRepository.update(
                    HistoryEntity(
                        id = historyId,
                        toolId = toolId.name,
                        toolTitle = spec.title,
                        category = spec.category.label,
                        inputNames = inputSummary,
                        inputTotalBytes = 0L,
                        status = HistoryStatus.FAILED,
                        summary = "Failed",
                        errorMessage = err,
                    )
                )
                refreshStorageStats()
            } finally {
                activeJobs.remove(taskId)
            }
        }
        activeJobs[taskId] = job
    }

    fun cancelTask(taskId: String) {
        activeJobs[taskId]?.cancel()
    }

    fun retryTask(taskId: String) {
        val task = _queueTasks.value.find { it.id == taskId } ?: return
        val block = retryBlocks[taskId] ?: run {
            showMessage("Open ${task.toolTitle} to pick files and re-run.")
            return
        }
        runToolJob(task.toolId, task.inputSummary, block)
    }

    fun dismissTask(taskId: String) {
        activeJobs[taskId]?.cancel()
        _queueTasks.update { it.filterNot { t -> t.id == taskId } }
        retryBlocks.remove(taskId)
    }
}
