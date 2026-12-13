package com.example.cistercian

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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

private sealed interface AttachAction {
    class Decrypt(val item: AttachInfo) : AttachAction
    class Play(val item: AttachInfo) : AttachAction
    class AddFile(val uri: Uri, val name: String) : AttachAction
    class AddVoice(val file: File) : AttachAction
}

private fun kb(size: Long) = if (size < 0) "" else " (" + maxOf(1L, size / 1024) + " KB)"

/** Attached files and voice memos of one entry: decrypt and save, play, delete, and add more. */
@Composable
fun AttachmentsSection(entry: EntryInfo, onOpenTools: () -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    val items by produceState(emptyList<AttachInfo>(), entry, tick) {
        value = withContext(Dispatchers.IO) { runCatching { Attachments.list(entry) }.getOrDefault(emptyList()) }
    }
    var action by remember { mutableStateOf<AttachAction?>(null) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var player by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }
    var pendingSave by remember { mutableStateOf<Vault.Opened?>(null) }
    var deleteItem by remember { mutableStateOf<AttachInfo?>(null) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) {
            val (n, s) = Attachments.describe(ctx, u)
            if (s > Vault.MAX_FILE) status = "\"$n\" is larger than 50 MB." else action = AttachAction.AddFile(u, n)
        }
    }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { dest ->
        val o = pendingSave
        pendingSave = null
        if (o != null) {
            if (dest == null) {
                runCatching { o.stream.close() }
            } else {
                busy = true
                status = "Saving ${o.name}..."
                scope.launch {
                    val r = withContext(Dispatchers.IO) {
                        runCatching {
                            ctx.contentResolver.openOutputStream(dest)!!.use { out -> o.stream.use { it.copyTo(out) } }
                        }
                    }
                    busy = false
                    status = if (r.isSuccess) "Saved ${o.name}" else (r.exceptionOrNull()?.message ?: "Save failed")
                }
            }
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Attachments", fontWeight = FontWeight.Bold)
        if (items.isEmpty()) Text("None yet.")
        for (it in items) {
            val voice = it.kind == Vault.KIND_VOICE
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text((if (voice) "Voice memo " else "File ") + it.number + kb(it.size), Modifier.weight(1f))
                if (voice) {
                    TextButton(enabled = !busy, onClick = { action = AttachAction.Play(it) }) { Text("Play") }
                } else {
                    TextButton(enabled = !busy, onClick = { action = AttachAction.Decrypt(it) }) { Text("Save") }
                }
                TextButton(enabled = !busy, onClick = { deleteItem = it }) { Text("Delete") }
            }
        }
        val p = player
        if (p != null) {
            VoicePlayerCard(p.first, p.second) {
                p.second.fill(0)
                player = null
            }
        }
        Text("Add to this entry (encrypted, passphrase required)")
        Button(enabled = !busy, onClick = { filePicker.launch(arrayOf("*/*")) }) { Text("Attach file") }
        VoiceRecorderControls { action = AttachAction.AddVoice(it) }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (status.isNotEmpty()) Text(status)
    }

    val a = action
    if (a != null) {
        val adding = a is AttachAction.AddFile || a is AttachAction.AddVoice
        PassphraseDialog(
            title = if (adding) "Passphrase for the attachment" else "Passphrase",
            encoding = adding,
            mode = Mode.SECURE,
            onOpenTools = { action = null; onOpenTools() },
            onCancel = {
                if (a is AttachAction.AddVoice) VoiceRecorder.wipe(a.file)
                action = null
            },
            onDone = { pass, useCard ->
                action = null
                busy = true
                status = if (adding) "Encrypting..." else "Decrypting..."
                val card = if (useCard) Session.card else null
                scope.launch {
                    when (a) {
                        is AttachAction.Decrypt -> {
                            val r = withContext(Dispatchers.Default) {
                                runCatching { Vault.open(ctx.contentResolver.openInputStream(a.item.file.uri)!!, pass, card) }
                            }
                            busy = false
                            val o = r.getOrNull()
                            if (o != null) {
                                status = ""
                                pendingSave = o
                                saver.launch(o.name)
                            } else {
                                status = r.exceptionOrNull()?.message ?: "Could not decrypt"
                            }
                        }
                        is AttachAction.Play -> {
                            val r = withContext(Dispatchers.Default) {
                                runCatching {
                                    val o = Vault.open(ctx.contentResolver.openInputStream(a.item.file.uri)!!, pass, card)
                                    Pair(o.name, o.stream.use { it.readBytes() })
                                }
                            }
                            busy = false
                            val v = r.getOrNull()
                            if (v != null) {
                                status = ""
                                player = v
                            } else {
                                status = r.exceptionOrNull()?.message ?: "Could not decrypt"
                            }
                        }
                        is AttachAction.AddFile -> {
                            val r = Attachments.addFromUri(ctx, entry.folder, a.uri, pass, card)
                            busy = false
                            status = if (r.isSuccess) "Attached ${a.name}" else (r.exceptionOrNull()?.message ?: "Could not attach")
                            if (r.isSuccess) { tick++; onChanged() }
                        }
                        is AttachAction.AddVoice -> {
                            val r = Attachments.addVoice(ctx, entry.folder, a.file, pass, card)
                            VoiceRecorder.wipe(a.file)
                            busy = false
                            status = if (r.isSuccess) "Voice memo saved" else (r.exceptionOrNull()?.message ?: "Could not save the memo")
                            if (r.isSuccess) { tick++; onChanged() }
                        }
                    }
                }
            }
        )
    }
    val d = deleteItem
    if (d != null) {
        AlertDialog(
            onDismissRequest = { deleteItem = null },
            title = { Text("Delete this attachment?") },
            text = { Text("The encrypted file is removed from the entry folder. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    deleteItem = null
                    scope.launch {
                        val ok = Attachments.delete(d)
                        status = if (ok) "Deleted" else "Could not delete the file"
                        tick++
                        onChanged()
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleteItem = null }) { Text("Cancel") } }
        )
    }
}
