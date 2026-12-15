package com.example.cistercian

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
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

/** Leather-and-gold colors, in a light and a dark version. The choice is made in Tools (General). */
@Composable
fun JournalTheme(content: @Composable () -> Unit) {
    val dark = when (Settings.themeMode) {
        1 -> false
        2 -> true
        else -> isSystemInDarkTheme()
    }
    var scheme = if (dark) DarkColors else LightColors
    val main = Settings.mainColor
    val accent = Settings.accentColor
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
    MaterialTheme(colorScheme = scheme) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
    }
}

private fun onColorFor(c: Color): Color = if (c.luminance() > 0.5f) Color(0xFF1E140A) else Color.White
