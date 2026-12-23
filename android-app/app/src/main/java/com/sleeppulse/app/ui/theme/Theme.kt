package com.sleeppulse.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.sleeppulse.app.data.prefs.ThemeMode
import java.time.LocalTime

val LocalAppColors = staticCompositionLocalOf { LightAppPalette }

object AppTheme {
    val colors: AppColorPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalAppColors.current
}

private fun buildMaterialColorScheme(p: AppColorPalette) = if (p.isDark) {
    darkColorScheme(
        primary = p.accentSage,
        onPrimary = Color(0xFF0E1A12),
        primaryContainer = p.surfaceSage,
        onPrimaryContainer = p.inkPrimary,
        secondary = p.accentLavender,
        onSecondary = Color(0xFF14111E),
        secondaryContainer = p.surfaceLavender,
        onSecondaryContainer = p.inkPrimary,
        tertiary = p.accentApricot,
        onTertiary = Color(0xFF20120A),
        tertiaryContainer = p.surfaceApricot,
        onTertiaryContainer = p.inkPrimary,
        background = p.background,
        onBackground = p.inkPrimary,
        surface = p.background,
        onSurface = p.inkPrimary,
        surfaceVariant = p.surface,
        onSurfaceVariant = p.inkSecondary,
        surfaceContainerLowest = p.surfaceElevated,
        surfaceContainerLow = p.background,
        surfaceContainer = p.surface,
        surfaceContainerHigh = p.surfaceElevated,
        outline = p.divider,
        outlineVariant = p.divider,
        inverseSurface = Color(0xFFECEAE4),
        inverseOnSurface = Color(0xFF14161D),
        inversePrimary = Color(0xFF3E6D50),
        error = p.accentRose,
        onError = Color(0xFF220B0A),
        errorContainer = p.surfaceRose,
        onErrorContainer = p.inkPrimary
    )
} else {
    lightColorScheme(
        primary = p.accentSage,
        onPrimary = p.surfaceElevated,
        primaryContainer = p.surfaceSage,
        onPrimaryContainer = p.inkPrimary,
        secondary = p.accentLavender,
        onSecondary = p.surfaceElevated,
        secondaryContainer = p.surfaceLavender,
        onSecondaryContainer = p.inkPrimary,
        tertiary = p.accentApricot,
        onTertiary = p.surfaceElevated,
        tertiaryContainer = p.surfaceApricot,
        onTertiaryContainer = p.inkPrimary,
        background = p.background,
        onBackground = p.inkPrimary,
        surface = p.background,
        onSurface = p.inkPrimary,
        surfaceVariant = p.surface,
        onSurfaceVariant = p.inkSecondary,
        surfaceContainerLowest = p.surfaceElevated,
        surfaceContainerLow = p.background,
        surfaceContainer = p.surface,
        surfaceContainerHigh = Color(0xFFE7E2D8),
        outline = p.divider,
        outlineVariant = p.divider,
        inverseSurface = Color(0xFF2B2A28),
        inverseOnSurface = Color(0xFFFAF8F4),
        inversePrimary = Color(0xFF8CC5A0),
        error = p.accentRose,
        onError = p.surfaceElevated,
        errorContainer = p.surfaceRose,
        onErrorContainer = p.inkPrimary
    )
}

private fun buildTypography(p: AppColorPalette) = Typography(
    headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, color = p.inkPrimary),
    titleLarge = TextStyle(fontSize = 19.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, color = p.inkPrimary),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = p.inkPrimary),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, color = p.inkPrimary),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 23.sp, fontWeight = FontWeight.Normal, color = p.inkPrimary),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp, fontWeight = FontWeight.Normal, color = p.inkSecondary),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal, color = p.inkMuted),
    labelLarge = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun SleepPulseTheme(
    themeMode: ThemeMode = ThemeMode.AUTO_NIGHT,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.AUTO_NIGHT -> {
            val hour = LocalTime.now().hour
            systemDark || hour >= 21 || hour < 7
        }
    }
    val palette = if (useDark) DarkOledAppPalette else LightAppPalette

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !useDark
            insetsController.isAppearanceLightNavigationBars = !useDark
        }
    }

    CompositionLocalProvider(LocalAppColors provides palette) {
        MaterialTheme(
            colorScheme = buildMaterialColorScheme(palette),
            typography = buildTypography(palette),
            content = content
        )
    }
}
