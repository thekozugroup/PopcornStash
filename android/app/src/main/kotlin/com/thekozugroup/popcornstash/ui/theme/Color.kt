package com.thekozugroup.popcornstash.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/** Kozu Helm 33 shared ramps in sRGB. Media stays on a black stage. */
object PopcornPalette {
    val White = Color(0xFFFFFFFF)
    val Black = Color(0xFF000000)

    val Graphite50 = Color(0xFFFCFCFC)
    val Graphite100 = Color(0xFFF0F2F5)
    val Graphite200 = Color(0xFFDFE3E9)
    val Graphite300 = Color(0xFFC3CAD4)
    val Graphite400 = Color(0xFFA0A9B7)
    val Graphite500 = Color(0xFF7D8899)
    val Graphite600 = Color(0xFF5E6879)
    val Graphite700 = Color(0xFF45505F)
    val Graphite800 = Color(0xFF303946)
    val Graphite900 = Color(0xFF202732)
    val Graphite950 = Color(0xFF141A23)

    val Blue100 = Color(0xFFE9EFFF)
    val Blue300 = Color(0xFFABC1FF)
    val Blue700 = Color(0xFF3A50A7)
    val Blue900 = Color(0xFF1D2A57)
    val Violet600 = Color(0xFF8E51C4)
    val Gold300 = Color(0xFFEFBF37)

    val Emerald400 = Color(0xFFA7D5A4)
    val Emerald500 = Color(0xFF00BC7D)
    val Emerald700 = Color(0xFF31632D)
    val Amber400 = Color(0xFFFFB900)
    val Amber500 = Color(0xFFFE9A00)
    val Amber700 = Color(0xFFBB4D00)
    val Red400 = Color(0xFFFF6467)
    val Red500 = Color(0xFFFB2C36)
    val Red700 = Color(0xFFC10007)
}

/** Semantic colours. Names follow android/DESIGN.md; screens use these, never the palette. */
@Immutable
data class PopcornColors(
    val page: Color,
    val surface: Color,
    val subtle: Color,
    val divider: Color,
    val outline: Color,
    val fieldOutline: Color,
    val text: Color,
    val textMuted: Color,
    val accent: Color,
    val onAccent: Color,
    val link: Color,
    val tint: Color,
    val focus: Color,
    val navigationInk: Color,
    val mediaProgress: Color,
    val progressTrack: Color,
    val mediaHairline: Color,
    val mediaProgressTrack: Color,
    val stage: Color,
    val mediaControl: Color,
    val onMedia: Color,
    val badge: Color,
    val onBadge: Color,
    val toolbarShadow: Color,
    /** Tint keeps navigation labels readable over the darkest and brightest frames. */
    val glass: Color,
    val controlGlass: Color,
    /** The 1dp edge of the glass toolbar. */
    val glassEdge: Color,
    val connected: Color,
    val connectedDot: Color,
    val warning: Color,
    val warningDot: Color,
    val error: Color,
    val errorDot: Color,
    val isDark: Boolean,
)

val LightPopcornColors = PopcornColors(
    page = PopcornPalette.Graphite50,
    surface = PopcornPalette.White,
    subtle = PopcornPalette.Graphite100,
    divider = PopcornPalette.Graphite200,
    outline = PopcornPalette.Graphite300,
    fieldOutline = PopcornPalette.Graphite500,
    text = PopcornPalette.Graphite950,
    textMuted = PopcornPalette.Graphite600,
    accent = PopcornPalette.Blue700,
    onAccent = PopcornPalette.White,
    link = PopcornPalette.Blue700,
    tint = PopcornPalette.Blue100,
    focus = PopcornPalette.Violet600,
    navigationInk = PopcornPalette.Graphite950,
    mediaProgress = PopcornPalette.Blue300,
    progressTrack = PopcornPalette.Graphite100,
    mediaHairline = PopcornPalette.Graphite950.copy(alpha = 0.08f),
    mediaProgressTrack = PopcornPalette.Graphite950.copy(alpha = 0.9f),
    stage = PopcornPalette.Black,
    mediaControl = PopcornPalette.Graphite950.copy(alpha = 0.62f),
    onMedia = PopcornPalette.Graphite50,
    badge = PopcornPalette.Blue100,
    onBadge = PopcornPalette.Graphite950,
    toolbarShadow = PopcornPalette.Graphite950.copy(alpha = 0.18f),
    glass = PopcornPalette.White.copy(alpha = 0.52f),
    controlGlass = PopcornPalette.White.copy(alpha = 0.42f),
    glassEdge = PopcornPalette.Graphite950.copy(alpha = 0.1f),
    connected = PopcornPalette.Emerald700,
    connectedDot = PopcornPalette.Emerald500,
    warning = PopcornPalette.Amber700,
    warningDot = PopcornPalette.Amber500,
    error = PopcornPalette.Red700,
    errorDot = PopcornPalette.Red500,
    isDark = false,
)

val DarkPopcornColors = PopcornColors(
    page = PopcornPalette.Graphite950,
    surface = PopcornPalette.Graphite900,
    subtle = PopcornPalette.Graphite800,
    divider = PopcornPalette.Graphite800,
    outline = PopcornPalette.Graphite700,
    fieldOutline = PopcornPalette.Graphite500,
    text = PopcornPalette.Graphite50,
    textMuted = PopcornPalette.Graphite300,
    accent = PopcornPalette.Blue300,
    onAccent = PopcornPalette.Graphite950,
    link = PopcornPalette.Blue300,
    tint = PopcornPalette.Blue900,
    focus = PopcornPalette.Gold300,
    navigationInk = PopcornPalette.Graphite50,
    mediaProgress = PopcornPalette.Blue300,
    progressTrack = PopcornPalette.Graphite900,
    mediaHairline = PopcornPalette.White.copy(alpha = 0.08f),
    mediaProgressTrack = PopcornPalette.Graphite950.copy(alpha = 0.9f),
    stage = PopcornPalette.Black,
    mediaControl = PopcornPalette.Graphite950.copy(alpha = 0.62f),
    onMedia = PopcornPalette.Graphite50,
    badge = PopcornPalette.Blue900,
    onBadge = PopcornPalette.Graphite50,
    toolbarShadow = PopcornPalette.Black.copy(alpha = 0.6f),
    glass = PopcornPalette.Graphite950.copy(alpha = 0.44f),
    controlGlass = PopcornPalette.Graphite950.copy(alpha = 0.34f),
    glassEdge = PopcornPalette.White.copy(alpha = 0.1f),
    connected = PopcornPalette.Emerald400,
    connectedDot = PopcornPalette.Emerald500,
    warning = PopcornPalette.Amber400,
    warningDot = PopcornPalette.Amber500,
    error = PopcornPalette.Red400,
    errorDot = PopcornPalette.Red500,
    isDark = true,
)

/** Maps the Popcorn colours onto Material roles so stock components match the app. */
fun PopcornColors.toColorScheme(): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = tint,
        onPrimaryContainer = text,
        inversePrimary = if (isDark) PopcornPalette.Blue700 else PopcornPalette.Blue300,
        secondary = text,
        onSecondary = page,
        secondaryContainer = tint,
        onSecondaryContainer = text,
        tertiary = text,
        onTertiary = page,
        tertiaryContainer = subtle,
        onTertiaryContainer = text,
        background = page,
        onBackground = text,
        surface = page,
        onSurface = text,
        surfaceVariant = subtle,
        onSurfaceVariant = textMuted,
        surfaceTint = page,
        inverseSurface = if (isDark) PopcornPalette.Graphite50 else PopcornPalette.Graphite900,
        inverseOnSurface = if (isDark) PopcornPalette.Graphite900 else PopcornPalette.Graphite50,
        error = error,
        onError = if (isDark) PopcornPalette.Graphite950 else PopcornPalette.White,
        errorContainer = error,
        onErrorContainer = if (isDark) PopcornPalette.Graphite950 else PopcornPalette.White,
        outline = outline,
        outlineVariant = divider,
        scrim = PopcornPalette.Graphite950,
        surfaceBright = surface,
        surfaceDim = page,
        surfaceContainer = surface,
        surfaceContainerHigh = surface,
        surfaceContainerHighest = surface,
        surfaceContainerLow = surface,
        surfaceContainerLowest = surface,
    )
}
