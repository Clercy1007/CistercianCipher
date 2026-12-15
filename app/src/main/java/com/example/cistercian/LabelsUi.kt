package com.example.cistercian

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Edit one entry's title and note. */
@Composable
fun LabelDialog(initialTitle: String, initialNote: String, onSave: (String, String) -> Unit, onCancel: () -> Unit) {
    var title by remember { mutableStateOf(initialTitle) }
    var note by remember { mutableStateOf(initialNote) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Title and note") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title, onValueChange = { title = it },
                    label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = note, onValueChange = { note = it },
                    label = { Text("Note") }, minLines = 3, maxLines = 6, modifier = Modifier.fillMaxWidth()
                )
                Text("Stored encrypted in this app only, not with the entry.")
            }
        },
        confirmButton = { TextButton(onClick = { onSave(title, note) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}

@Composable
private fun PassOnlyDialog(title: String, repeat: Boolean, confirm: String, onDone: (String) -> Unit, onCancel: () -> Unit) {
    var p1 by remember { mutableStateOf("") }
    var p2 by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                JournalPassField(p1, { p1 = it }, "Passphrase")
                if (repeat) JournalPassField(p2, { p2 = it }, "Repeat passphrase")
            }
        },
        confirmButton = {
            TextButton(enabled = p1.isNotEmpty() && (!repeat || p1 == p2), onClick = { onDone(p1) }) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}

/** Tools tab for the title and note list: export, import and clear. */
@Composable
fun LabelsTab() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    val count = remember(tick) { Labels.count() }
    val exports = remember(tick) { Labels.listExports(ctx) }
    var status by remember { mutableStateOf("") }
    var exportDialog by remember { mutableStateOf(false) }
    var importBytes by remember { mutableStateOf<ByteArray?>(null) }
    var clearConfirm by remember { mutableStateOf(false) }
    var copyFrom by remember { mutableStateOf<File?>(null) }

    val copier = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { dest ->
        val f = copyFrom
        copyFrom = null
        if (dest != null && f != null) {
            status = try {
                ctx.contentResolver.openOutputStream(dest)!!.use { it.write(f.readBytes()) }
                "Copy saved. Keep it somewhere safe and separate."
            } catch (e: Exception) {
                "Copy failed: ${e.message}"
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) {
            runCatching { ctx.contentResolver.openInputStream(u)!!.use { it.readBytes() } }
                .onSuccess { importBytes = it }
                .onFailure { status = "Could not read that file: ${it.message}" }
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Titles and Notes", fontWeight = FontWeight.Bold)
        Text(
            "$count title(s) or note(s) stored. They are encrypted with a key made from your app passphrase, kept only in this app, " +
                "and shown beside entries while the journal is unlocked. The entries themselves are not tagged."
        )
        Button(onClick = { exportDialog = true }) { Text("Export list") }
        Text(
            "An export is encrypted with its own passphrase (using your app passphrase is convenient) and stays in the app's " +
                "private folder until you save a copy elsewhere or delete it."
        )
        Text("Exports kept in the app", fontWeight = FontWeight.Bold)
        if (exports.isEmpty()) Text("None.")
        for (f in exports) {
            Text(f.name)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { copyFrom = f; copier.launch(f.name) }) { Text("Save a copy") }
                TextButton(onClick = { importBytes = f.readBytes() }) { Text("Import") }
                TextButton(onClick = { f.delete(); tick++ }) { Text("Delete") }
            }
        }
        Button(onClick = { picker.launch(arrayOf("*/*")) }) { Text("Import from a file") }
        Button(enabled = count > 0, onClick = { clearConfirm = true }) { Text("Clear list from this app") }
        Text(
            "Clearing removes every title and note from the app until you label new entries or import an old list. " +
                "Entries and saved exports are not affected."
        )
        if (status.isNotEmpty()) Text(status)
    }

    if (exportDialog) {
        PassOnlyDialog("Passphrase for the export", true, "Export", onDone = { pass ->
            exportDialog = false
            status = "Exporting..."
            scope.launch {
                val r = withContext(Dispatchers.Default) { runCatching { Labels.export(ctx, pass) } }
                status = if (r.isSuccess) "Exported to the app's private folder as ${r.getOrNull()?.name}." else (r.exceptionOrNull()?.message ?: "Export failed")
                tick++
            }
        }, onCancel = { exportDialog = false })
    }
    val ib = importBytes
    if (ib != null) {
        PassOnlyDialog("Passphrase of the export", false, "Import", onDone = { pass ->
            importBytes = null
            status = "Importing..."
            scope.launch {
                val r = withContext(Dispatchers.Default) { runCatching { Labels.importFrom(ctx, ib, pass) } }
                status = if (r.isSuccess) "Imported ${r.getOrNull()} title(s) and note(s)." else (r.exceptionOrNull()?.message ?: "Import failed")
                tick++
            }
        }, onCancel = { importBytes = null })
    }
    if (clearConfirm) {
        AlertDialog(
            onDismissRequest = { clearConfirm = false },
            title = { Text("Clear the list?") },
            text = { Text("All titles and notes are removed from this app. If you have not exported them, they cannot be recovered. Entries are not affected.") },
            confirmButton = {
                TextButton(onClick = {
                    clearConfirm = false
                    Labels.clearAll(ctx)
                    status = "List cleared."
                    tick++
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { clearConfirm = false }) { Text("Cancel") } }
        )
    }
}
