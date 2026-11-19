package com.example.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.example.data.preferences.AppThemeMode

private val KinariColorScheme = lightColorScheme(
    primary = KinariAccent,
    onPrimary = Color(0xFFFFFAF7),
    primaryContainer = KinariAccentContainer,
    onPrimaryContainer = KinariOnAccentContainer,
    secondary = Color(0xFF5D534A),
    onSecondary = Color(0xFFFFFAF5),
    secondaryContainer = Color(0xFFE7DFCF),
    onSecondaryContainer = KinariInk,
    tertiary = Color(0xFF4F6A57),
    onTertiary = Color.White,
    background = KinariBackground,
    onBackground = KinariInk,
    surface = KinariSurface,
    onSurface = KinariInk,
    surfaceVariant = KinariSurfaceVariant,
    onSurfaceVariant = KinariInkSecondary,
    surfaceContainer = KinariSurfaceContainer,
    surfaceContainerLow = KinariSurface,
    surfaceContainerHigh = KinariSurfaceVariant,
    outline = KinariOutline,
    outlineVariant = Color(0xFFE4DCCB)
)

private val WhiteColorScheme = lightColorScheme(
    primary = WhiteAccent,
    onPrimary = Color.White,
    primaryContainer = WhiteAccentContainer,
    onPrimaryContainer = WhiteOnAccentContainer,
    secondary = Color(0xFF565E66),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE8EAEC),
    onSecondaryContainer = WhiteInk,
    tertiary = Color(0xFF476A58),
    onTertiary = Color.White,
    background = WhiteBackground,
    onBackground = WhiteInk,
    surface = WhiteSurface,
    onSurface = WhiteInk,
    surfaceVariant = WhiteSurfaceVariant,
    onSurfaceVariant = WhiteInkSecondary,
    surfaceContainer = WhiteSurfaceContainer,
    surfaceContainerLow = WhiteSurface,
    surfaceContainerHigh = WhiteSurfaceVariant,
    outline = WhiteOutline,
    outlineVariant = Color(0xFFE8E5DF)
)

private val DarkColorScheme = darkColorScheme(
    primary = DarkAccent,
    onPrimary = Color(0xFF2E120C),
    primaryContainer = DarkAccentContainer,
    onPrimaryContainer = DarkOnAccentContainer,
    secondary = Color(0xFFB5ABA0),
    onSecondary = Color(0xFF26221E),
    secondaryContainer = Color(0xFF342F2A),
    onSecondaryContainer = DarkInk,
    tertiary = Color(0xFF88B498),
    onTertiary = Color(0xFF14261B),
    background = DarkBackground,
    onBackground = DarkInk,
    surface = DarkSurface,
    onSurface = DarkInk,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkInkSecondary,
    surfaceContainer = DarkSurfaceContainer,
    surfaceContainerLow = DarkSurface,
    surfaceContainerHigh = DarkSurfaceVariant,
    outline = DarkOutline,
    outlineVariant = Color(0xFF332E29)
)

@Composable
fun ShioriBunkoTheme(
    themeMode: AppThemeMode = AppThemeMode.KINARI,
    content: @Composable () -> Unit
) {
    val colorScheme = when (themeMode) {
        AppThemeMode.KINARI -> KinariColorScheme
        AppThemeMode.WHITE -> WhiteColorScheme
        AppThemeMode.DARK -> DarkColorScheme
    }
    val isDark = themeMode == AppThemeMode.DARK

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !isDark
            insetsController.isAppearanceLightNavigationBars = !isDark
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = ShioriTypography,
        content = content
    )
}
