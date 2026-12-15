package com.example.cistercian

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * An embossed frame: a raised rim lit from the top left, around a recessed panel with a darker inner edge.
 * The page itself never scrolls; content that is too tall scrolls inside its frame.
 */
@Composable
fun Frame(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    val dark = isDarkTheme()
    val outer = RoundedCornerShape(14.dp)
    val inner = RoundedCornerShape(10.dp)
    val hi = Color.White.copy(alpha = if (dark) 0.22f else 0.65f)
    val lo = Color.Black.copy(alpha = if (dark) 0.65f else 0.4f)
    val rim = Brush.linearGradient(listOf(cs.surfaceVariant.tint(if (dark) 0.1f else 0.3f), cs.surfaceVariant.shade(0.14f)))
    Column(
        modifier
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .shadow(4.dp, outer)
            .background(rim, outer)
            .border(1.5.dp, Brush.linearGradient(listOf(hi, lo)), outer)
            .padding(5.dp)
            .clip(inner)
            .background(cs.surface)
            .border(1.dp, Brush.linearGradient(listOf(lo, hi)), inner),
        content = content
    )
}
