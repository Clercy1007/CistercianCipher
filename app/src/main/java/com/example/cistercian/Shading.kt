package com.example.cistercian

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

internal fun Color.tint(f: Float): Color = lerp(this, Color.White, f)
internal fun Color.shade(f: Float): Color = lerp(this, Color.Black, f)

@Composable
internal fun isDarkTheme(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f
