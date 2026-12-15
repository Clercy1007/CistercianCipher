package com.example.cistercian

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

private enum class BevelKind { FILLED, PLATE, TEXT }

/**
 * Raised, lit-from-above buttons: a light-to-dark gradient, a bright top edge, a dark bottom edge and a soft shadow.
 * Pressing flips the lighting and sinks the button. These replace the stock Material buttons everywhere in the app,
 * because the same names are declared in this package.
 */
@Composable
private fun Bevel(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    kind: BevelKind,
    contentPadding: PaddingValues,
    content: @Composable RowScope.() -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val cs = MaterialTheme.colorScheme
    val dark = isDarkTheme()
    val base = when (kind) {
        BevelKind.FILLED -> cs.primary
        BevelKind.PLATE -> cs.surfaceVariant
        BevelKind.TEXT -> cs.surface
    }
    val fg = when (kind) {
        BevelKind.FILLED -> cs.onPrimary
        BevelKind.PLATE -> cs.onSurfaceVariant
        BevelKind.TEXT -> cs.primary
    }
    val up = listOf(base.tint(if (dark) 0.14f else 0.22f), base.shade(if (dark) 0.22f else 0.14f))
    val fill = Brush.verticalGradient(if (pressed) up.reversed() else up)
    val hi = Color.White.copy(alpha = if (dark) 0.28f else 0.6f)
    val lo = Color.Black.copy(alpha = if (dark) 0.6f else 0.35f)
    val rim = Brush.verticalGradient(if (pressed) listOf(lo, hi) else listOf(hi, lo))
    val shape = RoundedCornerShape(10.dp)
    val raised = if (kind == BevelKind.FILLED) 5.dp else 3.dp
    val elevation by animateDpAsState(if (pressed) 1.dp else raised, label = "elevation")
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, label = "scale")
    Row(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.45f
            }
            .shadow(elevation, shape)
            .clip(shape)
            .background(fill)
            .border(1.dp, rim, shape)
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .defaultMinSize(minHeight = 40.dp, minWidth = 48.dp)
            .padding(contentPadding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge) { content() }
        }
    }
}

@Composable
fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
    content: @Composable RowScope.() -> Unit
) = Bevel(onClick, modifier, enabled, BevelKind.FILLED, contentPadding, content)

@Composable
fun OutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
    content: @Composable RowScope.() -> Unit
) = Bevel(onClick, modifier, enabled, BevelKind.PLATE, contentPadding, content)

@Composable
fun TextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    content: @Composable RowScope.() -> Unit
) = Bevel(onClick, modifier, enabled, BevelKind.TEXT, contentPadding, content)
