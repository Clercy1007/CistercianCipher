package com.example.cistercian

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Debug mode lives in memory only, so it ends whenever the app process restarts. */
object DebugMode {
    var on by mutableStateOf(false)
        private set

    fun enable() { on = true }
    fun disable() { on = false }
}

/** Asks for the app passphrase, or a fingerprint or face scan if one is set up, before debug mode is allowed. */
@Composable
fun DebugEnableDialog(onResult: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var pass by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val bioReady = remember { Bio.isStored(ctx, Bio.Slot.COVER) && Bio.available(ctx) }
    AlertDialog(
        onDismissRequest = { if (!busy) onResult(false) },
        title = { Text("Turn on debug mode") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Enter your app passphrase to allow screenshots and stop the journal from locking until the app restarts.")
                JournalPassField(pass, { pass = it }, "App passphrase")
                if (bioReady) {
                    Button(enabled = !busy, onClick = {
                        Bio.load(ctx as androidx.fragment.app.FragmentActivity, Bio.Slot.COVER, "Turn on debug mode", "Cancel") { key, err ->
                            if (key != null) {
                                key.fill(0)
                                onResult(true)
                            } else {
                                error = err ?: "The scan did not work"
                            }
                        }
                    }) { Text("Use fingerprint / face") }
                }
                if (error.isNotEmpty()) Text(error)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && pass.isNotEmpty(), onClick = {
                busy = true
                error = ""
                scope.launch {
                    val ok = withContext(Dispatchers.Default) { AppLock.verify(ctx, pass) }
                    busy = false
                    if (ok) onResult(true) else error = "Wrong passphrase"
                }
            }) { Text("Turn on") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { onResult(false) }) { Text("Cancel") } }
    )
}
