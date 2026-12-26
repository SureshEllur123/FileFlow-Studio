package com.fileflow.studio

import android.app.Application
import com.fileflow.studio.ai.AiModelManager
import com.fileflow.studio.ai.UpscalerEngine
import com.fileflow.studio.data.db.FileFlowDatabase
import com.fileflow.studio.data.db.HistoryRepository
import com.fileflow.studio.data.prefs.SettingsStore
import com.fileflow.studio.processing.DocumentConverter
import com.fileflow.studio.processing.FileStorageManager
import com.fileflow.studio.processing.ImageProcessor
import com.fileflow.studio.processing.OcrProcessor
import com.fileflow.studio.processing.PdfProcessor
import com.fileflow.studio.processing.ScannerProcessor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import java.util.concurrent.atomic.AtomicBoolean

class AppContainer(private val app: Application) {
    private val pdfBoxReady = AtomicBoolean(false)

    val storage by lazy { FileStorageManager(app) }
    val database by lazy { FileFlowDatabase.getInstance(app) }
    val historyRepository by lazy { HistoryRepository(database.historyDao()) }
    val settingsStore by lazy { SettingsStore(app) }
    val aiModelManager by lazy { AiModelManager(app) }
    val upscalerEngine by lazy { UpscalerEngine(app, storage, aiModelManager) }
    val imageProcessor by lazy { ImageProcessor(app, storage) }
    val pdfProcessor by lazy {
        ensurePdfBoxInitialized()
        PdfProcessor(app, storage)
    }
    val documentConverter by lazy {
        ensurePdfBoxInitialized()
        DocumentConverter(app, storage)
    }
    val scannerProcessor by lazy { ScannerProcessor(storage) }
    val ocrProcessor by lazy { OcrProcessor(app, storage) }

    fun ensurePdfBoxInitialized() {
        if (pdfBoxReady.compareAndSet(false, true)) {
            PDFBoxResourceLoader.init(app.applicationContext)
        }
    }
}

class FileFlowApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // Keep Application.onCreate instant & non-blocking so frame 1 renders immediately offline.
        container = AppContainer(this)
    }
}
