package io.legado.app.inkpaper.design

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

data class InkColors(
    val bg: Color,
    val surface: Color,
    val surfaceSubtle: Color,
    val ink: Color,
    val inkSecondary: Color,
    val inkTertiary: Color,
    val line: Color,
    val chip: Color,
    val inkOnSolid: Color,
    val isDark: Boolean,
    val family: InkThemeFamily,
    val accent: Color,
    val accentSoft: Color,
    val highlightBg: Color,
    val readerMuted: Color,
    val useTonalPrimary: Boolean,
    val cardElevation: Dp,
)

val StudyLightColors = InkColors(
    bg = Color(0xFFF5F1E8),
    surface = Color(0xFFFCF9F2),
    surfaceSubtle = Color(0xFFEFEAE0),
    ink = Color(0xFF2A2520),
    inkSecondary = Color(0xFF6E645A),
    inkTertiary = Color(0xFF9A9084),
    line = Color(0xFFE3DACB),
    chip = Color(0xFFEAE3D5),
    inkOnSolid = Color(0xFFFCF9F2),
    isDark = false,
    family = InkThemeFamily.STUDY,
    accent = Color(0xFFB54935),
    accentSoft = Color(0x1CB54935),
    highlightBg = Color(0x24B54935),
    readerMuted = Color(0xFF93897C),
    useTonalPrimary = false,
    cardElevation = 2.dp,
)

val StudyDarkColors = InkColors(
    bg = Color(0xFF161412),
    surface = Color(0xFF211E1B),
    surfaceSubtle = Color(0xFF1C1916),
    ink = Color(0xFFE5DFD5),
    inkSecondary = Color(0xFF9E9589),
    inkTertiary = Color(0xFF736B62),
    line = Color(0xFF332E29),
    chip = Color(0xFF2B2723),
    inkOnSolid = Color(0xFF161412),
    isDark = true,
    family = InkThemeFamily.STUDY,
    accent = Color(0xFFD96B52),
    accentSoft = Color(0x29D96B52),
    highlightBg = Color(0x38D96B52),
    readerMuted = Color(0xFF7A7268),
    useTonalPrimary = false,
    cardElevation = 0.dp,
)

val GalleryLightColors = InkColors(
    bg = Color(0xFFF3F5F7),
    surface = Color(0xFFFFFFFF),
    surfaceSubtle = Color(0xFFECEFF2),
    ink = Color(0xFF16191D),
    inkSecondary = Color(0xFF616873),
    inkTertiary = Color(0xFF98A0AA),
    line = Color(0xFFE3E7EC),
    chip = Color(0xFFE8ECEF),
    inkOnSolid = Color(0xFFFFFFFF),
    isDark = false,
    family = InkThemeFamily.GALLERY,
    accent = Color(0xFF2C5E53),
    accentSoft = Color(0x1C2C5E53),
    highlightBg = Color(0x242C5E53),
    readerMuted = Color(0xFF8C949E),
    useTonalPrimary = false,
    cardElevation = 4.dp,
)

val GalleryDarkColors = InkColors(
    bg = Color(0xFF101214),
    surface = Color(0xFF1A1D21),
    surfaceSubtle = Color(0xFF15181B),
    ink = Color(0xFFE8EAED),
    inkSecondary = Color(0xFF9AA1AC),
    inkTertiary = Color(0xFF6C727A),
    line = Color(0xFF292E35),
    chip = Color(0xFF24282E),
    inkOnSolid = Color(0xFF101214),
    isDark = true,
    family = InkThemeFamily.GALLERY,
    accent = Color(0xFF5FA696),
    accentSoft = Color(0x295FA696),
    highlightBg = Color(0x385FA696),
    readerMuted = Color(0xFF6E757E),
    useTonalPrimary = false,
    cardElevation = 0.dp,
)

val TeahouseLightColors = InkColors(
    bg = Color(0xFFEFECE3),
    surface = Color(0xFFF6F3EB),
    surfaceSubtle = Color(0xFFE8E3D7),
    ink = Color(0xFF322F29),
    inkSecondary = Color(0xFF6D685E),
    inkTertiary = Color(0xFF918B7F),
    line = Color(0xFFDBD4C4),
    chip = Color(0xFFE3DECF),
    inkOnSolid = Color(0xFFF6F3EB),
    isDark = false,
    family = InkThemeFamily.TEAHOUSE,
    accent = Color(0xFF556E52),
    accentSoft = Color(0x21556E52),
    highlightBg = Color(0x2E556E52),
    readerMuted = Color(0xFF8C867A),
    useTonalPrimary = true,
    cardElevation = 1.dp,
)

val TeahouseDarkColors = InkColors(
    bg = Color(0xFF171A16),
    surface = Color(0xFF20241F),
    surfaceSubtle = Color(0xFF1C201B),
    ink = Color(0xFFD6D9D0),
    inkSecondary = Color(0xFF8F9489),
    inkTertiary = Color(0xFF6F756B),
    line = Color(0xFF323830),
    chip = Color(0xFF292E28),
    inkOnSolid = Color(0xFF171A16),
    isDark = true,
    family = InkThemeFamily.TEAHOUSE,
    accent = Color(0xFF88A882),
    accentSoft = Color(0x2988A882),
    highlightBg = Color(0x3888A882),
    readerMuted = Color(0xFF72786E),
    useTonalPrimary = true,
    cardElevation = 0.dp,
)

fun resolveInkColors(family: InkThemeFamily, isDark: Boolean): InkColors = when (family) {
    InkThemeFamily.STUDY -> if (isDark) StudyDarkColors else StudyLightColors
    InkThemeFamily.GALLERY -> if (isDark) GalleryDarkColors else GalleryLightColors
    InkThemeFamily.TEAHOUSE -> if (isDark) TeahouseDarkColors else TeahouseLightColors
}

@Deprecated("Use resolveInkColors instead")
@Suppress("DEPRECATION")
val PaperColors: InkColors = StudyLightColors

@Deprecated("Use resolveInkColors instead")
@Suppress("DEPRECATION")
val MistColors: InkColors = GalleryLightColors

@Deprecated("Use resolveInkColors instead")
@Suppress("DEPRECATION")
val InkNightColors: InkColors = StudyDarkColors

@Deprecated("Use resolveInkColors instead")
@Suppress("DEPRECATION")
val AmoledColors: InkColors = StudyDarkColors

@Deprecated("Use resolveInkColors instead")
@Suppress("DEPRECATION")
fun InkThemePreset.toColors(): InkColors = when (this) {
    InkThemePreset.PAPER -> PaperColors
    InkThemePreset.MIST -> MistColors
    InkThemePreset.INK_NIGHT -> InkNightColors
    InkThemePreset.AMOLED -> AmoledColors
}

val LocalInkColors = staticCompositionLocalOf { StudyLightColors }
val LocalInkSerifFont = staticCompositionLocalOf<FontFamily> { FontFamily.Serif }

object InkTheme {
    val colors: InkColors
        @Composable get() = LocalInkColors.current

    val serifFont: FontFamily
        @Composable get() = LocalInkSerifFont.current
}

@Composable
fun rememberWenKaiFontFamily(): FontFamily {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            FontFamily(Font("font/LXGWWenKai-Regular.ttf", context.assets))
        }.getOrElse {
            FontFamily.Serif
        }
    }
}

private fun inkMaterialScheme(colors: InkColors): ColorScheme {
    val dark = colors.isDark
    val primary = colors.accent
    val onPrimary = colors.inkOnSolid
    return if (dark) {
        darkColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = colors.accentSoft,
            onPrimaryContainer = colors.ink,
            secondary = colors.inkSecondary,
            onSecondary = colors.inkOnSolid,
            secondaryContainer = colors.chip,
            onSecondaryContainer = colors.ink,
            tertiary = colors.accent,
            onTertiary = onPrimary,
            background = colors.bg,
            onBackground = colors.ink,
            surface = colors.surface,
            onSurface = colors.ink,
            surfaceVariant = colors.chip,
            onSurfaceVariant = colors.inkSecondary,
            outline = colors.line,
            outlineVariant = colors.line,
        )
    } else {
        lightColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = colors.accentSoft,
            onPrimaryContainer = colors.ink,
            secondary = colors.inkSecondary,
            onSecondary = colors.inkOnSolid,
            secondaryContainer = colors.chip,
            onSecondaryContainer = colors.ink,
            tertiary = colors.accent,
            onTertiary = onPrimary,
            background = colors.bg,
            onBackground = colors.ink,
            surface = colors.surface,
            onSurface = colors.ink,
            surfaceVariant = colors.chip,
            onSurfaceVariant = colors.inkSecondary,
            outline = colors.line,
            outlineVariant = colors.line,
        )
    }
}

@Composable
fun InkPaperTheme(
    content: @Composable () -> Unit,
) {
    val prefs by InkThemeController.prefs.collectAsStateWithLifecycle()
    val systemDark = isSystemInDarkTheme()
    val isDark = when (prefs.appearanceMode) {
        InkAppearanceMode.SYSTEM -> systemDark
        InkAppearanceMode.LIGHT -> false
        InkAppearanceMode.DARK -> true
    }
    val colors = resolveInkColors(prefs.family, isDark)
    val serifFont = rememberWenKaiFontFamily()
    val materialScheme = inkMaterialScheme(colors)

    CompositionLocalProvider(
        LocalInkColors provides colors,
        LocalInkSerifFont provides serifFont,
    ) {
        MaterialTheme(
            colorScheme = materialScheme,
            content = content,
        )
    }
}
