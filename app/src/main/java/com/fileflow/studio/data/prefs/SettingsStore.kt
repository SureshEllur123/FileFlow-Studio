package com.fileflow.studio.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.fileflow.studio.data.model.ToolId
import com.fileflow.studio.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.fileFlowPrefs by preferencesDataStore(name = "fileflow_settings")

data class UserSettings(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val defaultImageFormat: String = "JPG",
    val defaultQuality: Int = 82,
    val autoStripExif: Boolean = false,
    val favoriteToolIds: Set<String> = setOf(
        ToolId.DOC_SCANNER.name,
        ToolId.PDF_MERGE.name,
        ToolId.IMG_COMPRESS.name,
        ToolId.IMG_TO_PDF.name,
    ),
)

class SettingsStore(private val context: Context) {
    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DEFAULT_FORMAT = stringPreferencesKey("default_image_format")
        val DEFAULT_QUALITY = intPreferencesKey("default_quality")
        val AUTO_STRIP_EXIF = booleanPreferencesKey("auto_strip_exif")
        val FAVORITES = stringSetPreferencesKey("favorite_tools")
    }

    val settingsFlow: Flow<UserSettings> = context.fileFlowPrefs.data.map { prefs ->
        val theme = runCatching {
            ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.DARK.name)
        }.getOrDefault(ThemeMode.DARK)
        val defaultFavs = setOf(
            ToolId.DOC_SCANNER.name,
            ToolId.PDF_MERGE.name,
            ToolId.IMG_COMPRESS.name,
            ToolId.IMG_TO_PDF.name,
        )
        UserSettings(
            themeMode = theme,
            defaultImageFormat = prefs[Keys.DEFAULT_FORMAT] ?: "JPG",
            defaultQuality = prefs[Keys.DEFAULT_QUALITY] ?: 82,
            autoStripExif = prefs[Keys.AUTO_STRIP_EXIF] ?: false,
            favoriteToolIds = prefs[Keys.FAVORITES] ?: defaultFavs,
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.fileFlowPrefs.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setDefaultFormat(format: String) {
        context.fileFlowPrefs.edit { it[Keys.DEFAULT_FORMAT] = format }
    }

    suspend fun setDefaultQuality(quality: Int) {
        context.fileFlowPrefs.edit { it[Keys.DEFAULT_QUALITY] = quality.coerceIn(10, 100) }
    }

    suspend fun setAutoStripExif(enabled: Boolean) {
        context.fileFlowPrefs.edit { it[Keys.AUTO_STRIP_EXIF] = enabled }
    }

    suspend fun toggleFavorite(toolId: ToolId) {
        context.fileFlowPrefs.edit { prefs ->
            val current = (prefs[Keys.FAVORITES] ?: setOf(
                ToolId.DOC_SCANNER.name,
                ToolId.PDF_MERGE.name,
                ToolId.IMG_COMPRESS.name,
                ToolId.IMG_TO_PDF.name,
            )).toMutableSet()
            if (!current.add(toolId.name)) {
                current.remove(toolId.name)
            }
            prefs[Keys.FAVORITES] = current
        }
    }
}
