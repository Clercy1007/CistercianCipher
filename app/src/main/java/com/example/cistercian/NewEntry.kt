package com.example.cistercian

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Checkbox
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import java.io.File
import java.time.LocalDate

class PendingFile(val uri: Uri, val name: String, val size: Long, val temp: File? = null, val kind: Int = Vault.KIND_FILE)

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
    val activity = ctx as androidx.fragment.app.FragmentActivity
    var mode by remember { mutableStateOf(initialMode) }
    var text by remember { mutableStateOf(initialText) }
    var sheet by remember { mutableStateOf(false) }
    var deleteOld by remember { mutableStateOf(true) }
    var ask by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var finished by remember { mutableStateOf(false) }
    var camera by remember { mutableStateOf<CaptureKind?>(null) }
    var title by remember { mutableStateOf(Labels.get(replace?.key ?: "")?.title ?: "") }
    var note by remember { mutableStateOf(Labels.get(replace?.key ?: "")?.note ?: "") }
    val files = remember { mutableStateListOf<PendingFile>() }
    val voices = remember { mutableStateListOf<File>() }
    val hasAttachments = files.isNotEmpty() || voices.isNotEmpty()

    val advFiles = remember { Settings.advFiles(ctx) }
    val advShares = remember { Settings.advShares(ctx) }
    val strong = mode == Mode.SECURE || mode == Mode.ULTIMATE
    var shares by remember { mutableIntStateOf(1) }
    var deviceLock by remember { mutableStateOf(replace?.deviceLocked ?: false) }
    var confirmLock by remember { mutableStateOf(false) }
    var asFile by remember { mutableStateOf(false) }
    var contentUri by remember { mutableStateOf<Uri?>(null) }
    var contentName by remember { mutableStateOf("") }
    var contentSize by remember { mutableStateOf(-1L) }
    val useFile = asFile && strong && advFiles
    val nShares = if (strong && advShares) shares else 1

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) {
            val (n, s) = Attachments.describe(ctx, u)
            if (s > Vault.MAX_FILE) status = "\"$n\" is larger than 50 MB." else files.add(PendingFile(u, n, s))
        }
    }
    val contentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) {
            val (n, s) = Attachments.describe(ctx, u)
            contentUri = u
            contentName = n
            contentSize = s
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            voices.forEach { VoiceRecorder.wipe(it) }
            files.forEach { f -> f.temp?.let { VoiceRecorder.wipe(it); MaskStore.drop(it.absolutePath) } }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (m in modesDefaultFirst(Settings.defaultMode)) {
                if (m == mode) {
                    Button(onClick = {}, modifier = Modifier.weight(1f), contentPadding = PaddingValues(2.dp)) {
                        Text(m.label(), fontSize = 11.sp, maxLines = 2, lineHeight = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                } else {
                    OutlinedButton(onClick = { mode = m }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(2.dp)) {
                        Text(m.label(), fontSize = 11.sp, maxLines = 2, lineHeight = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
            }
        }
        Text(mode.note(), fontSize = 12.sp)
        if (strong && (Bio.available(ctx) || replace?.deviceLocked == true)) {
            val forced = replace != null
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = deviceLock,
                    enabled = !forced && !finished && !busy,
                    onCheckedChange = { if (it) confirmLock = true else deviceLock = false }
                )
                Text(
                    "Lock this entry to this phone (this phone only)", Modifier.weight(1f),
                    color = androidx.compose.material3.MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold
                )
            }
            if (deviceLock) {
                Text(
                    "Only this phone can ever open this entry, using its passphrase and a fingerprint or face scan. If the phone is lost, " +
                        "reset or replaced, or its screen lock is removed, the entry is gone for good, and copies of its images cannot be " +
                        "opened anywhere else.",
                    fontSize = 12.sp, color = androidx.compose.material3.MaterialTheme.colorScheme.error
                )
            }
            if (forced) Text("An edited copy keeps the original's setting.", fontSize = 12.sp)
        }

        if (strong && advShares) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (shares == 1) "Random shares: off" else "Random shares: $shares")
                OutlinedButton(onClick = { if (shares > 1) shares-- }, contentPadding = PaddingValues(8.dp)) { Text("-") }
                OutlinedButton(onClick = { if (shares < 6) shares++ }, contentPadding = PaddingValues(8.dp)) { Text("+") }
            }
            if (shares > 1) {
                Text("The entry is split into $shares shares. All of them are needed to read it, and each alone reveals nothing.", fontSize = 12.sp)
            }
        }
        if (strong && advFiles) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = !asFile, onClick = { asFile = false })
                Text("Text")
                RadioButton(selected = asFile, onClick = { asFile = true })
                Text("File as the entry")
            }
        }
        OutlinedTextField(
            value = title, onValueChange = { title = it },
            label = { Text("Title (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = note, onValueChange = { note = it },
            label = { Text("Note (optional)") }, minLines = 2, maxLines = 4, modifier = Modifier.fillMaxWidth()
        )
        if (useFile) {
            Button(onClick = { contentPicker.launch(arrayOf("*/*")) }) { Text("Choose file") }
            Text(
                if (contentUri == null) "No file chosen. Small text files work best."
                else "Selected: $contentName" + (if (contentSize >= 0) " ($contentSize bytes)" else "")
            )
        } else {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("Entry") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp)
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = sheet, onCheckedChange = { sheet = it })
            Text("Also save a printable sheet")
        }

        Text("Attachments (encrypted with this entry's passphrase)")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(enabled = !busy && !finished, onClick = { filePicker.launch(arrayOf("*/*")) }) { Text("Attach file") }
            Button(enabled = !busy && !finished, onClick = { camera = CaptureKind.PHOTO }) { Text("Take photo") }
        }
        Button(enabled = !busy && !finished, onClick = { camera = CaptureKind.VIDEO }) { Text("Record video log") }
        if (!busy && !finished) VoiceRecorderControls { voices.add(it) }
        for (f in files.toList()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(f.name + (if (f.size >= 0) " (" + maxOf(1L, f.size / 1024) + " KB)" else ""), Modifier.weight(1f))
                TextButton(enabled = !busy && !finished, onClick = { files.remove(f); f.temp?.let { VoiceRecorder.wipe(it); MaskStore.drop(it.absolutePath) } }) { Text("Remove") }
            }
        }
        for ((i, v) in voices.toList().withIndex()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Voice memo " + (i + 1), Modifier.weight(1f))
                TextButton(enabled = !busy && !finished, onClick = { voices.remove(v); VoiceRecorder.wipe(v) }) { Text("Remove") }
            }
        }
        if (replace != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = deleteOld, onCheckedChange = { deleteOld = it })
                Text("Delete the original entry after saving")
            }
        }
        val ready = if (useFile) contentUri != null else text.isNotBlank()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (finished) {
                Button(onClick = onSaved) { Text("Done") }
            } else {
                Button(enabled = ready && !busy, onClick = { ask = true }) { Text("Encode and save") }
                TextButton(enabled = !busy, onClick = onCancel) { Text("Cancel") }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (status.isNotEmpty()) Text(status)
if (busy && Progressive.active) TextButton(onClick = { Progressive.stopRequested = true }) { Text("Keep this version, skip further improvement") }
    }

    val cam = camera
    if (cam != null) {
        CameraDialog(cam) { f ->
            camera = null
            if (f != null) {
                val video = cam == CaptureKind.VIDEO
                files.add(
                    PendingFile(
                        Uri.fromFile(f),
                        Attachments.stamped(if (video) "Video log" else "Photo", if (video) "mp4" else "jpg"),
                        f.length(), f, if (video) Vault.KIND_VIDEO else Vault.KIND_FILE
                    )
                )
            }
        }
    }
    if (confirmLock) {
        AlertDialog(
            onDismissRequest = { confirmLock = false },
            title = { Text("Lock to this phone?") },
            text = {
                Text(
                    "A device-locked entry can only ever be opened on this phone, with its passphrase and a fingerprint or face scan. " +
                        "If you lose, reset or replace the phone, or remove its screen lock, the entry and its attachments cannot be " +
                        "recovered, even by you. Keep a copy elsewhere if you may need it."
                )
            },
            confirmButton = { TextButton(onClick = { deviceLock = true; confirmLock = false }) { Text("Lock it to this phone") } },
            dismissButton = { TextButton(onClick = { confirmLock = false }) { Text("Cancel") } }
        )
    }
    if (ask) {
        PassphraseDialog(
            title = "Passphrase for this entry",
            encoding = true,
            mode = mode,
            requireText = hasAttachments,
            requirePass = deviceLock && strong,
            onOpenTools = { ask = false; onOpenTools() },
            onCancel = { ask = false },
            onDone = { pass, useCard ->
                ask = false
                busy = true
                status = "Encoding..."
                val baseCard = if (useCard) Session.card else null
                scope.launch {
                    val lockNow = deviceLock && strong
                    val card = DeviceLock.effectiveCard(activity, lockNow, baseCard, true).getOrElse {
                        busy = false
                        status = it.message ?: "The device lock did not work"
                        return@launch
                    }
                    val r = EntryOps.save(
                        ctx, date, mode, text,
                        if (useFile) contentUri else null, contentName,
                        pass, card, sheet, nShares, lockNow
                    )
                    val dir = r.getOrNull()
                    if (dir == null) {
                        busy = false
                        status = r.exceptionOrNull()?.message ?: "Error"
                        return@launch
                    }
                    if (title.isNotBlank() || note.isNotBlank()) {
                        runCatching { Labels.set(ctx, JournalStore.keyFor(date, dir.name ?: ""), title, note) }
                    }
                    var problems = ""
                    val total = files.size + voices.size
                    var n = 0
                    for (f in files.toList()) {
                        n++
                        status = "Encrypting attachment $n of $total..."
                        val tmp = f.temp
                        val ar = if (tmp != null && f.kind == Vault.KIND_VIDEO) {
                            Attachments.addVideo(ctx, dir, JournalStore.keyFor(date, dir.name ?: ""), tmp, f.name, pass, card, Settings.keepOriginal) { msg -> status = msg }
                        } else if (tmp != null) {
                            Attachments.addLocal(ctx, dir, tmp, "file", f.kind, f.name, pass, card)
                        } else {
                            Attachments.addFromUri(ctx, dir, f.uri, pass, card)
                        }
                        if (tmp != null) VoiceRecorder.wipe(tmp)
                        if (ar.isFailure) problems += f.name + ": " + (ar.exceptionOrNull()?.message ?: "failed") + "\n"
                        else if (f.kind == Vault.KIND_VIDEO && ar.getOrNull()?.startsWith("The background could not") == true) problems += ar.getOrNull() + "\n"
                    }
                    for (v in voices.toList()) {
                        n++
                        status = "Encrypting attachment $n of $total..."
                        val ar = Attachments.addVoice(ctx, dir, v, pass, card)
                        VoiceRecorder.wipe(v)
                        if (ar.isFailure) problems += "Voice memo: " + (ar.exceptionOrNull()?.message ?: "failed") + "\n"
                    }
                    voices.clear()
                    files.clear()
                    var keepOld = false
                    if (replace != null && deleteOld) {
                        val cr = Attachments.copyAll(ctx, replace, dir, JournalStore.keyFor(date, dir.name ?: ""))
                        if (cr.isSuccess) {
                            EntryOps.delete(replace)
                            runCatching { Labels.remove(ctx, replace.key); Labels.removeThumbs(ctx, replace.key) }
                        } else {
                            keepOld = true
                            problems += "The original entry was kept because its attachments could not be copied.\n"
                        }
                    }
                    busy = false
                    if (problems.isEmpty() && !keepOld) {
                        onSaved()
                    } else {
                        finished = true
                        status = "Entry saved, but:\n" + problems
                    }
                }
            }
        )
    }
}
