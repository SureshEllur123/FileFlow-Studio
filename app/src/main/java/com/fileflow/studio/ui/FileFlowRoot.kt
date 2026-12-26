package com.fileflow.studio.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fileflow.studio.data.model.ToolId
import com.fileflow.studio.ui.screens.AiUpscalerScreen
import com.fileflow.studio.ui.screens.HistoryScreen
import com.fileflow.studio.ui.screens.HomeScreen
import com.fileflow.studio.ui.screens.ScannerScreen
import com.fileflow.studio.ui.screens.SettingsScreen
import com.fileflow.studio.ui.screens.ToolsScreen
import com.fileflow.studio.ui.screens.workspace.ToolWorkspaceScreen

@Composable
fun FileFlowRoot(viewModel: MainViewModel) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val currentScreen by viewModel.currentScreen.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val queueTasks by viewModel.queueTasks.collectAsStateWithLifecycle()
    val activeResult by viewModel.activeResult.collectAsStateWithLifecycle()
    val activeError by viewModel.activeError.collectAsStateWithLifecycle()
    val toastMsg by viewModel.toastMessage.collectAsStateWithLifecycle()
    val cacheBytes by viewModel.cacheBytes.collectAsStateWithLifecycle()
    val outputsBytes by viewModel.outputsBytes.collectAsStateWithLifecycle()
    val tessPacks by viewModel.tessPacks.collectAsStateWithLifecycle()
    val optionalModels by viewModel.optionalModels.collectAsStateWithLifecycle()
    val aiModels by viewModel.aiModels.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(toastMsg) {
        toastMsg?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    when (val screen = currentScreen) {
        is AppScreen.Scanner -> {
            ScannerScreen(
                viewModel = viewModel,
                activeResult = activeResult,
                onBack = { viewModel.navigateBack() },
            )
        }

        is AppScreen.AiUpscaler -> {
            AiUpscalerScreen(
                viewModel = viewModel,
                activeResult = activeResult,
                activeError = activeError,
                queueTasks = queueTasks,
                onBack = { viewModel.navigateBack() },
                onOpenSettings = { viewModel.selectTab(NavTab.SETTINGS) },
                onOpenBicubicFallback = { viewModel.openTool(ToolId.IMG_ADJUST_ENHANCE) },
            )
        }

        is AppScreen.Workspace -> {
            ToolWorkspaceScreen(
                toolId = screen.toolId,
                settings = settings,
                viewModel = viewModel,
                activeResult = activeResult,
                activeError = activeError,
                queueTasks = queueTasks,
                onBack = { viewModel.navigateBack() },
                onOpenSettings = { viewModel.selectTab(NavTab.SETTINGS) },
            )
        }

        is AppScreen.Tabs -> {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val useRail = maxWidth >= 600.dp

                Scaffold(
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    bottomBar = {
                        if (!useRail) {
                            Column {
                                HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline)
                                NavigationBar(
                                    containerColor = MaterialTheme.colorScheme.background,
                                    tonalElevation = 0.dp,
                                    windowInsets = WindowInsets.navigationBars,
                                ) {
                                    NavTab.entries.forEach { tab ->
                                        val selected = selectedTab == tab
                                        NavigationBarItem(
                                            selected = selected,
                                            onClick = { viewModel.selectTab(tab) },
                                            modifier = Modifier.testTag("nav_${tab.name.lowercase()}"),
                                            icon = {
                                                Icon(
                                                    imageVector = navIcon(tab, selected),
                                                    contentDescription = tab.label,
                                                )
                                            },
                                            label = { Text(tab.label.uppercase(), style = MaterialTheme.typography.labelSmall) },
                                        )
                                    }
                                }
                            }
                        }
                    },
                ) { padding ->
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding),
                    ) {
                        if (useRail) {
                            NavigationRail(
                                containerColor = MaterialTheme.colorScheme.surface,
                                windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start),
                            ) {
                                Spacer(Modifier.height(16.dp))
                                NavTab.entries.forEach { tab ->
                                    val selected = selectedTab == tab
                                    NavigationRailItem(
                                        selected = selected,
                                        onClick = { viewModel.selectTab(tab) },
                                        modifier = Modifier.testTag("nav_${tab.name.lowercase()}"),
                                        icon = { Icon(navIcon(tab, selected), contentDescription = tab.label) },
                                        label = { Text(tab.label) },
                                    )
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            Box(modifier = Modifier.fillMaxSize().widthIn(max = 780.dp)) {
                                when (selectedTab) {
                                    NavTab.HOME -> HomeScreen(
                                        settings = settings,
                                        recentHistory = history.take(4),
                                        queueTasks = queueTasks,
                                        onOpenTool = { viewModel.openTool(it) },
                                        onToggleFavorite = { viewModel.toggleFavorite(it) },
                                        onNavigateToTools = { viewModel.selectTab(NavTab.TOOLS) },
                                        onNavigateToHistory = { viewModel.selectTab(NavTab.HISTORY) },
                                        onSearchClick = { viewModel.selectTab(NavTab.TOOLS) },
                                    )

                                    NavTab.TOOLS -> ToolsScreen(
                                        settings = settings,
                                        searchQuery = searchQuery,
                                        onSearchChange = { viewModel.updateSearch(it) },
                                        onOpenTool = { viewModel.openTool(it) },
                                        onToggleFavorite = { viewModel.toggleFavorite(it) },
                                    )

                                    NavTab.HISTORY -> HistoryScreen(
                                        history = history,
                                        queueTasks = queueTasks,
                                        onCancelTask = { viewModel.cancelTask(it) },
                                        onRetryTask = { viewModel.retryTask(it) },
                                        onDismissTask = { viewModel.dismissTask(it) },
                                        onShareOutput = { viewModel.shareOutput(it) },
                                        onSaveOutput = { out, uri -> viewModel.saveOutputToSaf(out, uri) },
                                        onOpenOutput = { viewModel.storage.openFileExternally(it.file, it.mimeType) },
                                        onDeleteHistory = { viewModel.deleteHistoryItem(it) },
                                        onClearAll = { viewModel.clearAllHistory() },
                                    )

                                    NavTab.SETTINGS -> SettingsScreen(
                                        settings = settings,
                                        cacheBytes = cacheBytes,
                                        outputsBytes = outputsBytes,
                                        tessPacks = tessPacks,
                                        optionalModels = optionalModels,
                                        aiModels = aiModels,
                                        onThemeChange = { viewModel.setThemeMode(it) },
                                        onFormatChange = { viewModel.setDefaultFormat(it) },
                                        onQualityChange = { viewModel.setDefaultQuality(it) },
                                        onAutoStripExifChange = { viewModel.setAutoStripExif(it) },
                                        onClearCache = { viewModel.clearTempCache() },
                                        onImportTessPack = { viewModel.importTessPack(it) },
                                        onImportOptionalModel = { viewModel.importOptionalModel(it) },
                                        onDeletePackFile = { viewModel.deletePackFile(it) },
                                        onCompatibilityFor = { viewModel.aiCompatibility(it) },
                                        onDownloadAiModel = { viewModel.startAiModelDownload(it) },
                                        onCancelAiModel = { viewModel.cancelAiModelDownload(it) },
                                        onDeleteAiModel = { viewModel.deleteAiModel(it) },
                                        onCheckAiUpdates = { viewModel.checkAiModelUpdates() },
                                        onUseUpscaler = { modelId ->
                                            viewModel.selectUpscalerModel(modelId)
                                            viewModel.openTool(ToolId.AI_SUPER_RES)
                                        },
                                        isMeteredNetwork = { viewModel.isMeteredNetwork() },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun navIcon(tab: NavTab, selected: Boolean) = when (tab) {
    NavTab.HOME -> if (selected) Icons.Filled.Home else Icons.Outlined.Home
    NavTab.TOOLS -> if (selected) Icons.Filled.Build else Icons.Outlined.Build
    NavTab.HISTORY -> if (selected) Icons.Filled.History else Icons.Outlined.History
    NavTab.SETTINGS -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
}
