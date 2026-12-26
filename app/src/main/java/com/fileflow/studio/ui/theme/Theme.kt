package com.fileflow.studio.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

enum class ThemeMode { DARK, LIGHT, SYSTEM }

private val NothingDarkScheme = darkColorScheme(
    primary = NothingWhite,
    onPrimary = NothingBlack,
    primaryContainer = NothingDarkSurfaceHighest,
    onPrimaryContainer = NothingWhite,
    secondary = NothingDarkTextSecondary,
    onSecondary = NothingBlack,
    secondaryContainer = NothingDarkSurfaceHigh,
    onSecondaryContainer = NothingWhite,
    tertiary = NothingRed,
    onTertiary = Color.White,
    tertiaryContainer = NothingRedSoft,
    onTertiaryContainer = NothingWhite,
    background = NothingBlack,
    onBackground = NothingWhite,
    surface = NothingDarkSurface,
    onSurface = NothingWhite,
    surfaceVariant = NothingDarkSurfaceHigh,
    onSurfaceVariant = NothingDarkTextSecondary,
    surfaceContainerLowest = NothingBlack,
    surfaceContainerLow = NothingDarkSurface,
    surfaceContainer = NothingDarkSurfaceHigh,
    surfaceContainerHigh = NothingDarkSurfaceHighest,
    outline = NothingDarkBorder,
    outlineVariant = Color(0xFF1F1F1F),
    error = NothingRed,
    onError = Color.White,
    errorContainer = NothingRedSoft,
    onErrorContainer = NothingWhite,
)

private val NothingLightScheme = lightColorScheme(
    primary = NothingInk,
    onPrimary = Color.White,
    primaryContainer = NothingLightSurfaceHigh,
    onPrimaryContainer = NothingInk,
    secondary = NothingLightTextSecondary,
    onSecondary = Color.White,
    secondaryContainer = NothingLightSurfaceHigh,
    onSecondaryContainer = NothingInk,
    tertiary = NothingRed,
    onTertiary = Color.White,
    tertiaryContainer = NothingRedLightBg,
    onTertiaryContainer = NothingRed,
    background = NothingPaper,
    onBackground = NothingInk,
    surface = NothingLightSurface,
    onSurface = NothingInk,
    surfaceVariant = NothingLightSurfaceHigh,
    onSurfaceVariant = NothingLightTextSecondary,
    surfaceContainerLowest = NothingPaper,
    surfaceContainerLow = NothingLightSurface,
    surfaceContainer = NothingLightSurfaceHigh,
    surfaceContainerHigh = Color(0xFFE0E0DC),
    outline = NothingLightBorder,
    outlineVariant = Color(0xFFE4E4E0),
    error = NothingRed,
    onError = Color.White,
    errorContainer = NothingRedLightBg,
    onErrorContainer = NothingRed,
)

val AppShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(22.dp),
)

@Composable
fun FileFlowTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    content: @Composable () -> Unit,
) {
    val isDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (isDark) NothingDarkScheme else NothingLightScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
