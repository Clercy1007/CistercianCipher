package com.example.cistercian

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.LocalDate

private fun shortName(m: Mode) = when (m) {
    Mode.SECURE -> "Secure"
    Mode.ULTIMATE -> "Ultimate"
    Mode.VISIBLE -> "Words"
    Mode.PUZZLE -> "Puzzle"
}

private fun modeNote(m: Mode) = when (m) {
    Mode.SECURE -> "Secure: encrypted (AES-256), compact. Needs a passphrase."
    Mode.ULTIMATE -> "Ultimate: stronger key stretching and error correction. Slower. Needs a passphrase."
    Mode.VISIBLE -> "Words: each word has its own symbol. Low security."
    Mode.PUZZLE -> "Puzzle: every character is one of many symbols. Low security."
}

/** The new-entry panel: mode buttons above a long text box. Saving asks for the passphrase. */
@Composable
fun NewEntryPanel(
    date: LocalDate,
    initialText: String,
    initialMode: Mode,
    replace: EntryInfo?,
    onSaved: () -> Unit,
    onCancel: () -> Unit,
    onOpenTools: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(initialMode) }
    var text by remember { mutableStateOf(initialText) }
    var sheet by remember { mutableStateOf(false) }
    var deleteOld by remember { mutableStateOf(true) }
    var ask by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (m in Mode.values()) {
                if (m == mode) {
                    Button(onClick = {}, modifier = Modifier.weight(1f), contentPadding = PaddingValues(2.dp)) {
                        Text(shortName(m), fontSize = 12.sp, maxLines = 1)
                    }
                } else {
                    OutlinedButton(onClick = { mode = m }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(2.dp)) {
                        Text(shortName(m), fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }
        Text(modeNote(mode), fontSize = 12.sp)
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("Entry") },
            modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp)
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = sheet, onCheckedChange = { sheet = it })
            Text("Also save a printable sheet")
        }
        if (replace != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = deleteOld, onCheckedChange = { deleteOld = it })
                Text("Delete the original entry after saving")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(enabled = text.isNotBlank() && !busy, onClick = { ask = true }) { Text("Encode and save") }
            TextButton(enabled = !busy, onClick = onCancel) { Text("Cancel") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (status.isNotEmpty()) Text(status)
    }

    if (ask) {
        PassphraseDialog(
            title = "Passphrase for this entry",
            encoding = true,
            mode = mode,
            onOpenTools = { ask = false; onOpenTools() },
            onCancel = { ask = false },
            onDone = { pass, useCard ->
                ask = false
                busy = true
                status = "Encoding..."
                val card = if (useCard) Session.card else null
                scope.launch {
                    val r = EntryOps.save(ctx, date, mode, text, pass, card, sheet)
                    busy = false
                    r.onSuccess {
                        if (replace != null && deleteOld) EntryOps.delete(replace)
                        onSaved()
                    }.onFailure { status = it.message ?: "Error" }
                }
            }
        )
    }
}
