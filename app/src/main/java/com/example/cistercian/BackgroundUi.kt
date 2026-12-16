package com.example.cistercian

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Choose a background for a new copy of an already saved video log. */
@Composable
fun BackgroundChoiceDialog(onChoose: (BgSpec) -> Unit, onCancel: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var pickColor by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) {
            scope.launch {
                val r = withContext(Dispatchers.IO) { runCatching { importBackground(ctx, u) } }
                val p = r.getOrNull()
                if (p != null) onChoose(BgSpec(3, Settings.bgColor, p, Settings.bgFit)) else msg = r.exceptionOrNull()?.message ?: "Could not use that picture"
            }
        }
    }
    if (pickColor) {
        ColorPickerDialog(
            title = "Background color",
            initial = Color(Settings.bgColor),
            onPick = { c ->
                Settings.setBgColor(ctx, c.toArgb())
                pickColor = false
                onChoose(BgSpec(1, c.toArgb(), ""))
            },
            onCancel = { pickColor = false }
        )
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("New background") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Make a new copy of this video log with a different background. The original is kept. Every frame is processed, so this takes a while.")
                Button(onClick = { pickColor = true }) { Text("Solid color") }
                Button(onClick = { onChoose(BgSpec(2, 0, "")) }) { Text("Blurred room") }
                Text("Picture fit (empty areas use the background color)")
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for ((i, label) in FIT_NAMES.withIndex()) {
                        val pad = PaddingValues(horizontal = 6.dp, vertical = 5.dp)
                        if (Settings.bgFit == i) Button(onClick = { Settings.setBgFit(ctx, i) }, contentPadding = pad) { Text(label) }
                        else OutlinedButton(onClick = { Settings.setBgFit(ctx, i) }, contentPadding = pad) { Text(label) }
                    }
                }
                Button(onClick = { picker.launch(arrayOf("image/*")) }) { Text("Picture") }
                if (msg.isNotEmpty()) Text(msg)
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}
