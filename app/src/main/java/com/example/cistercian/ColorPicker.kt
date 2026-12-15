package com.example.cistercian

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp

private val PRESETS = listOf(
    0xFF7A4A24, 0xFFD9B45A, 0xFF8C1C13, 0xFF2E5E3E,
    0xFF1F4E79, 0xFF5B3A7A, 0xFF3A3A3A, 0xFFB5651D
).map { Color(it.toInt()) }

@Composable
private fun GradientSlider(value: Float, onChange: (Float) -> Unit, max: Float, colors: List<Color>) {
    Box(Modifier.fillMaxWidth().height(36.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(14.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(Brush.horizontalGradient(colors))
                .border(1.dp, Color.Black.copy(alpha = 0.4f), RoundedCornerShape(7.dp))
        )
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = 0f..max,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.Transparent,
                inactiveTrackColor = Color.Transparent
            )
        )
    }
}

private fun hexOf(c: Color): String = "%06X".format(c.toArgb() and 0xFFFFFF)

/** Pick a color with hue, saturation and brightness sliders, a hex box, or one of the preset swatches. */
@Composable
fun ColorPickerDialog(title: String, initial: Color, onPick: (Color) -> Unit, onCancel: () -> Unit) {
    val start = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(initial.toArgb(), it) } }
    var hue by remember { mutableFloatStateOf(start[0]) }
    var sat by remember { mutableFloatStateOf(start[1]) }
    var value by remember { mutableFloatStateOf(start[2]) }
    var hex by remember { mutableStateOf(hexOf(initial)) }
    val color = Color.hsv(hue.coerceIn(0f, 360f), sat.coerceIn(0f, 1f), value.coerceIn(0f, 1f))

    fun apply(c: Color) {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(c.toArgb(), hsv)
        hue = hsv[0]
        sat = hsv[1]
        value = hsv[2]
        hex = hexOf(c)
    }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { androidx.compose.material3.Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(color)
                        .border(1.dp, Color.Black.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                )
                Text("Hue")
                GradientSlider(hue, { hue = it; hex = hexOf(Color.hsv(hue.coerceIn(0f, 360f), sat, value)) }, 360f,
                    (0..6).map { Color.hsv(it * 60f, 1f, 1f) })
                Text("Saturation")
                GradientSlider(sat, { sat = it; hex = hexOf(Color.hsv(hue.coerceIn(0f, 360f), sat, value)) }, 1f,
                    listOf(Color.hsv(hue.coerceIn(0f, 360f), 0f, value), Color.hsv(hue.coerceIn(0f, 360f), 1f, value)))
                Text("Brightness")
                GradientSlider(value, { value = it; hex = hexOf(Color.hsv(hue.coerceIn(0f, 360f), sat, value)) }, 1f,
                    listOf(Color.Black, Color.hsv(hue.coerceIn(0f, 360f), sat, 1f)))
                OutlinedTextField(
                    value = hex,
                    onValueChange = { raw ->
                        val t = raw.uppercase().filter { it in "0123456789ABCDEF" }.take(6)
                        hex = t
                        if (t.length == 6) apply(Color(("FF$t").toLong(16).toInt()))
                    },
                    label = { Text("Hex color") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (p in PRESETS) {
                        Box(
                            Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(p)
                                .border(1.dp, Color.Black.copy(alpha = 0.4f), CircleShape)
                                .clickable { apply(p) }
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(color) }) { Text("Use this color") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}
