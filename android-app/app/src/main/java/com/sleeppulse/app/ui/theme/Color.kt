package com.sleeppulse.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

@Immutable
data class AppColorPalette(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceLavender: Color,
    val surfaceSage: Color,
    val surfaceSand: Color,
    val surfaceApricot: Color,
    val surfaceRose: Color,
    val divider: Color,
    val inkPrimary: Color,
    val inkSecondary: Color,
    val inkMuted: Color,
    val accentSage: Color,
    val accentSageDark: Color,
    val accentLavender: Color,
    val accentAmber: Color,
    val accentApricot: Color,
    val accentRose: Color,
    val statusGreen: Color,
    val statusYellowMaintain: Color,
    val statusYellowRecover: Color,
    val statusRed: Color
)

/** Warm low-saturation cream & sage palette for calm morning reading. */
val LightAppPalette = AppColorPalette(
    isDark = false,
    background = Color(0xFFF7F5F0),
    surface = Color(0xFFEFECE5),
    surfaceElevated = Color(0xFFFAF8F4),
    surfaceLavender = Color(0xFFECE9F2),
    surfaceSage = Color(0xFFE6EFE8),
    surfaceSand = Color(0xFFF4ECDF),
    surfaceApricot = Color(0xFFF6E7DA),
    surfaceRose = Color(0xFFF4E3E2),
    divider = Color(0xFFE2DDD3),
    inkPrimary = Color(0xFF2B2A28),
    inkSecondary = Color(0xFF63605A),
    inkMuted = Color(0xFF8C877E),
    accentSage = Color(0xFF5A856A),
    accentSageDark = Color(0xFF3E634C),
    accentLavender = Color(0xFF746B8F),
    accentAmber = Color(0xFFC28A39),
    accentApricot = Color(0xFFC97343),
    accentRose = Color(0xFFBD5752),
    statusGreen = Color(0xFF4C8C64),
    statusYellowMaintain = Color(0xFFC58C38),
    statusYellowRecover = Color(0xFFD07442),
    statusRed = Color(0xFFC45550)
)

/** True OLED low-blue-light dark palette for bedtime viewing without melatonin suppression. */
val DarkOledAppPalette = AppColorPalette(
    isDark = true,
    background = Color(0xFF0C0F12),
    surface = Color(0xFF151920),
    surfaceElevated = Color(0xFF1C222B),
    surfaceLavender = Color(0xFF221F2D),
    surfaceSage = Color(0xFF16251D),
    surfaceSand = Color(0xFF262016),
    surfaceApricot = Color(0xFF2B1D15),
    surfaceRose = Color(0xFF2B181A),
    divider = Color(0xFF2A313C),
    inkPrimary = Color(0xFFEDEAE3),
    inkSecondary = Color(0xFFB3AFA6),
    inkMuted = Color(0xFF7D7B75),
    accentSage = Color(0xFF6FA884),
    accentSageDark = Color(0xFF8BC4A0),
    accentLavender = Color(0xFFA297C4),
    accentAmber = Color(0xFFDBA554),
    accentApricot = Color(0xFFE08C5C),
    accentRose = Color(0xFFE0736E),
    statusGreen = Color(0xFF5FB880),
    statusYellowMaintain = Color(0xFFE0A84E),
    statusYellowRecover = Color(0xFFE58852),
    statusRed = Color(0xFFE06660)
)

/** Static light defaults retained for non-Compose consumers (e.g., Glance widget). */
object PastelColors {
    val BackgroundCream = LightAppPalette.background
    val SurfaceOat = LightAppPalette.surface
    val SurfaceIvory = LightAppPalette.surfaceElevated
    val SurfaceLavender = LightAppPalette.surfaceLavender
    val SurfaceSage = LightAppPalette.surfaceSage
    val SurfaceSand = LightAppPalette.surfaceSand
    val SurfaceApricot = LightAppPalette.surfaceApricot
    val SurfaceRose = LightAppPalette.surfaceRose
    val DividerWarm = LightAppPalette.divider
    val InkPrimary = LightAppPalette.inkPrimary
    val InkSecondary = LightAppPalette.inkSecondary
    val InkMuted = LightAppPalette.inkMuted
    val AccentSage = LightAppPalette.accentSage
    val AccentSageDark = LightAppPalette.accentSageDark
    val AccentLavender = LightAppPalette.accentLavender
    val AccentAmber = LightAppPalette.accentAmber
    val AccentApricot = LightAppPalette.accentApricot
    val AccentRose = LightAppPalette.accentRose
    val StatusGreenDot = LightAppPalette.statusGreen
    val StatusYellowMaintainDot = LightAppPalette.statusYellowMaintain
    val StatusYellowRecoverDot = LightAppPalette.statusYellowRecover
    val StatusRedDot = LightAppPalette.statusRed
}
