package com.example.cistercian

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

private val LightColors = lightColorScheme(
    primary = Color(0xFF7A4A24),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE9C58F),
    onPrimaryContainer = Color(0xFF2B1706),
    secondary = Color(0xFF8C6B1F),
    onSecondary = Color.White,
    background = Color(0xFFF3E9D8),
    onBackground = Color(0xFF2A2118),
    surface = Color(0xFFFAF3E6),
    onSurface = Color(0xFF2A2118),
    surfaceVariant = Color(0xFFE6D8BF),
    onSurfaceVariant = Color(0xFF4A3D2C),
    outline = Color(0xFF8A7556)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFD9B45A),
    onPrimary = Color(0xFF2B1D05),
    primaryContainer = Color(0xFF5B4113),
    onPrimaryContainer = Color(0xFFF5DDA0),
    secondary = Color(0xFFC49A6C),
    onSecondary = Color(0xFF2B1A08),
    background = Color(0xFF17120E),
    onBackground = Color(0xFFEADFCF),
    surface = Color(0xFF211A14),
    onSurface = Color(0xFFEADFCF),
    surfaceVariant = Color(0xFF3A2F25),
    onSurfaceVariant = Color(0xFFD5C5AE),
    outline = Color(0xFF9A8667)
)

private val WhiteColors = lightColorScheme(
    primary = Color(0xFF7A4A24), onPrimary = Color.White,
    primaryContainer = Color(0xFFEFD9B8), onPrimaryContainer = Color(0xFF2B1706),
    secondary = Color(0xFF8C6B1F), onSecondary = Color.White,
    background = Color(0xFFFFFFFF), onBackground = Color(0xFF111111),
    surface = Color(0xFFFAFAFA), onSurface = Color(0xFF111111),
    surfaceVariant = Color(0xFFE9E9EC), onSurfaceVariant = Color(0xFF3A3A3F),
    outline = Color(0xFF8A8A90)
)

private val BlackColors = darkColorScheme(
    primary = Color(0xFFD9B45A), onPrimary = Color(0xFF2B1D05),
    primaryContainer = Color(0xFF5B4113), onPrimaryContainer = Color(0xFFF5DDA0),
    secondary = Color(0xFFC49A6C), onSecondary = Color(0xFF2B1A08),
    background = Color(0xFF0B0B0B), onBackground = Color(0xFFEDEDED),
    surface = Color(0xFF161616), onSurface = Color(0xFFEDEDED),
    surfaceVariant = Color(0xFF2A2A2A), onSurfaceVariant = Color(0xFFD0D0D0),
    outline = Color(0xFF8E8E8E)
)

private val OledColors = darkColorScheme(
    primary = Color(0xFFD9B45A), onPrimary = Color(0xFF2B1D05),
    primaryContainer = Color(0xFF5B4113), onPrimaryContainer = Color(0xFFF5DDA0),
    secondary = Color(0xFFC49A6C), onSecondary = Color(0xFF2B1A08),
    background = Color(0xFF000000), onBackground = Color(0xFFEDEDED),
    surface = Color(0xFF000000), onSurface = Color(0xFFEDEDED),
    surfaceVariant = Color(0xFF1C1C1C), onSurfaceVariant = Color(0xFFD0D0D0),
    outline = Color(0xFF7A7A7A)
)

private val MidnightColors = darkColorScheme(
    primary = Color(0xFF6FB1FC), onPrimary = Color(0xFF04213D),
    primaryContainer = Color(0xFF1B4672), onPrimaryContainer = Color(0xFFD3E6FF),
    secondary = Color(0xFF9FC3E8), onSecondary = Color(0xFF0B2239),
    background = Color(0xFF0D1B2A), onBackground = Color(0xFFE3ECF5),
    surface = Color(0xFF13263A), onSurface = Color(0xFFE3ECF5),
    surfaceVariant = Color(0xFF22405E), onSurfaceVariant = Color(0xFFC8D8E8),
    outline = Color(0xFF6B86A3)
)

private val SageColors = lightColorScheme(
    primary = Color(0xFF3F6B3A), onPrimary = Color.White,
    primaryContainer = Color(0xFFC8E0BF), onPrimaryContainer = Color(0xFF0E2A0B),
    secondary = Color(0xFF7A8F4F), onSecondary = Color.White,
    background = Color(0xFFE8EEE4), onBackground = Color(0xFF1D2A1C),
    surface = Color(0xFFF4F8F1), onSurface = Color(0xFF1D2A1C),
    surfaceVariant = Color(0xFFD3DEC9), onSurfaceVariant = Color(0xFF3A4A36),
    outline = Color(0xFF73866A)
)

private fun presetFor(mode: Int, systemDark: Boolean): ColorScheme {
    val m = if (mode == 0) (if (systemDark) 2 else 1) else mode
    return when (m) {
        2 -> DarkColors
        3 -> WhiteColors
        4 -> BlackColors
        5 -> OledColors
        6 -> MidnightColors
        7 -> SageColors
        else -> LightColors
    }
}

/**
 * The look of the app: a preset (Tools, General), then the user's own background, main, secondary and font colors on top.
 * Text colors on top of a chosen color flip between light and dark to stay readable, unless the user picked a font color.
 */
@Composable
fun JournalTheme(content: @Composable () -> Unit) {
    var scheme = presetFor(Settings.themeMode, isSystemInDarkTheme())
    val dark0 = scheme.background.luminance() < 0.5f
    val bgO = Settings.themeBg
    val main = Settings.mainColor
    val accent = Settings.accentColor
    val fontO = Settings.themeFont
    if (bgO != 0) {
        val b = Color(bgO)
        val dk = b.luminance() < 0.5f
        val toward = if (dk) Color.White else Color.Black
        val on = onColorFor(b)
        scheme = scheme.copy(
            background = b,
            surface = lerp(b, toward, 0.06f),
            surfaceVariant = lerp(b, toward, 0.14f),
            onBackground = on, onSurface = on, onSurfaceVariant = on
        )
    }
    val dark = if (bgO != 0) scheme.background.luminance() < 0.5f else dark0
    if (main != 0) {
        val c = Color(main)
        val container = lerp(c, scheme.surface, if (dark) 0.6f else 0.7f)
        scheme = scheme.copy(
            primary = c, onPrimary = onColorFor(c),
            primaryContainer = container, onPrimaryContainer = onColorFor(container)
        )
    }
    if (accent != 0) {
        val c = Color(accent)
        val plate = lerp(c, scheme.surface, if (dark) 0.78f else 0.68f)
        scheme = scheme.copy(
            secondary = c, onSecondary = onColorFor(c),
            surfaceVariant = plate, onSurfaceVariant = onColorFor(plate)
        )
    }
    if (fontO != 0) {
        val f = Color(fontO)
        scheme = scheme.copy(onBackground = f, onSurface = f, onSurfaceVariant = f)
    }
    MaterialTheme(colorScheme = scheme) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
    }
}

private fun onColorFor(c: Color): Color = if (c.luminance() > 0.5f) Color(0xFF1E140A) else Color.White
