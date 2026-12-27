package com.example.cistercian

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File

private sealed interface AttachAction {
    class Decrypt(val item: AttachInfo) : AttachAction
    class Play(val item: AttachInfo) : AttachAction
    class ViewImage(val item: AttachInfo) : AttachAction
    class AddFile(val uri: Uri, val name: String) : AttachAction
    class AddLocal(val file: File, val tag: String, val kind: Int, val name: String) : AttachAction
    class Reprocess(val item: AttachInfo, val bg: BgSpec) : AttachAction
    class ShareDecoded(val item: AttachInfo) : AttachAction
}

private fun kb(size: Long) = if (size < 0) "" else " (" + maxOf(1L, size / 1024) + " KB)"

private fun isImageName(n: String): Boolean {
    val l = n.lowercase()
    return l.endsWith(".jpg") || l.endsWith(".jpeg") || l.endsWith(".png") || l.endsWith(".webp")
}

private fun decodeUpright(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2200) sample *= 2
    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val degrees = try {
        when (ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
    } catch (e: Exception) {
        0f
    }
    if (degrees == 0f) return bmp
    val m = Matrix().apply { postRotate(degrees) }
    return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
}

@Composable
private fun AttachedImage(name: String, bytes: ByteArray, onClose: () -> Unit) {
    val bmp by produceState<Bitmap?>(null, bytes) {
        value = withContext(Dispatchers.Default) { runCatching { decodeUpright(bytes) }.getOrNull() }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(name)
        val b = bmp
        if (b != null) {
            Image(b.asImageBitmap(), contentDescription = name, modifier = Modifier.fillMaxWidth(), contentScale = ContentScale.Fit)
        } else {
            Text("Loading...")
        }
        TextButton(onClick = onClose) { Text("Close picture") }
    }
}

/** Attached files, photos, voice memos and video logs of one entry: view, play, save, delete, and add more. */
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
    var voice by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }
    var video by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }
    var picture by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }
    var pendingSave by remember { mutableStateOf<Vault.Opened?>(null) }
    var deleteItem by remember { mutableStateOf<AttachInfo?>(null) }
    var camera by remember { mutableStateOf<CaptureKind?>(null) }
    var bgChoiceFor by remember { mutableStateOf<AttachInfo?>(null) }
    var shareFor by remember { mutableStateOf<AttachInfo?>(null) }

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
        for (item in items) {
            val label = when (item.kind) {
                Vault.KIND_VOICE -> "Voice memo "
                Vault.KIND_VIDEO -> if (item.bg) "Video log (background) " else "Video log "
                else -> "File "
            }
            val thumb = remember(entry.key, item.file.name, tick) {
                Labels.thumb(entry.key, item.file.name ?: "")?.let { Thumbs.decode(it) }
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (thumb != null) {
                        Image(thumb, contentDescription = "Video preview", modifier = Modifier.height(48.dp), contentScale = ContentScale.Fit)
                    }
                    Text(label + item.number + kb(item.size), Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (item.kind == Vault.KIND_FILE) {
                        TextButton(enabled = !busy, onClick = { action = AttachAction.ViewImage(item) }) { Text("View") }
                        TextButton(enabled = !busy, onClick = { action = AttachAction.Decrypt(item) }) { Text("Save") }
                    } else {
                        TextButton(enabled = !busy, onClick = { action = AttachAction.Play(item) }) { Text("Play") }
                        if (item.kind == Vault.KIND_VIDEO && !item.bg) {
                            TextButton(enabled = !busy, onClick = { bgChoiceFor = item }) { Text("Background") }
                        }
                    }
                    TextButton(enabled = !busy, onClick = { shareFor = item }) { Text("Share") }
                    TextButton(enabled = !busy, onClick = { deleteItem = item }) { Text("Delete") }
                }
            }
        }
        val pv = voice
        if (pv != null) {
            VoicePlayerCard(pv.first, pv.second) {
                pv.second.fill(0)
                voice = null
            }
        }
        val vv = video
        if (vv != null) {
            VideoPlayerCard(vv.first, vv.second) {
                vv.second.fill(0)
                video = null
            }
        }
        val pp = picture
        if (pp != null) {
            AttachedImage(pp.first, pp.second) {
                pp.second.fill(0)
                picture = null
            }
        }
        Text("Add to this entry (encrypted, passphrase required)")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !busy, onClick = { filePicker.launch(arrayOf("*/*")) }) { Text("Attach file") }
            Button(enabled = !busy, onClick = { camera = CaptureKind.PHOTO }) { Text("Take photo") }
        }
        Button(enabled = !busy, onClick = { camera = CaptureKind.VIDEO }) { Text("Record video log") }
        VoiceRecorderControls { f ->
            action = AttachAction.AddLocal(f, "voice", Vault.KIND_VOICE, Attachments.stamped("Voice memo", "m4a"))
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
                action = if (cam == CaptureKind.VIDEO) {
                    AttachAction.AddLocal(f, "video", Vault.KIND_VIDEO, Attachments.stamped("Video log", "mp4"))
                } else {
                    AttachAction.AddLocal(f, "file", Vault.KIND_FILE, Attachments.stamped("Photo", "jpg"))
                }
            }
        }
    }

    val choosing = bgChoiceFor
    if (choosing != null) {
        BackgroundChoiceDialog(
            onChoose = { spec -> bgChoiceFor = null; action = AttachAction.Reprocess(choosing, spec) },
            onCancel = { bgChoiceFor = null }
        )
    }

    val a = action
    if (a != null) {
        val adding = a is AttachAction.AddFile || a is AttachAction.AddLocal
        PassphraseDialog(
            title = if (adding) "Passphrase for the attachment" else "Passphrase",
            encoding = adding,
            mode = Mode.SECURE,
            deviceLocked = entry.deviceLocked,
            onOpenTools = { action = null; onOpenTools() },
            onCancel = {
                if (a is AttachAction.AddLocal) {
                    VoiceRecorder.wipe(a.file)
                    MaskStore.drop(a.file.absolutePath)
                }
                action = null
            },
            onDone = { pass, useCard ->
                action = null
                busy = true
                status = if (adding) "Encrypting..." else "Decrypting..."
                val baseCard = if (useCard) Session.card else null
                scope.launch {
                    val card = DeviceLock.effectiveCard(ctx as androidx.fragment.app.FragmentActivity, entry.deviceLocked, baseCard, false).getOrElse {
                        busy = false
                        status = it.message ?: "The device lock did not work"
                        return@launch
                    }
                    when (a) {
                        is AttachAction.Decrypt -> {
                            val r = withContext(Dispatchers.Default) {
                                runCatching { Attachments.openLogged(ctx, a.item.file.name ?: "attachment", ctx.contentResolver.openInputStream(a.item.file.uri)!!, pass, card) }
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
                        is AttachAction.ViewImage -> {
                            val r = withContext(Dispatchers.Default) {
                                runCatching {
                                    val o = Attachments.openLogged(ctx, a.item.file.name ?: "attachment", ctx.contentResolver.openInputStream(a.item.file.uri)!!, pass, card)
                                    if (!isImageName(o.name)) {
                                        o.stream.close()
                                        error("This file is not a picture. Use Save instead.")
                                    }
                                    Pair(o.name, o.stream.use { it.readBytes() })
                                }
                            }
                            busy = false
                            val v = r.getOrNull()
                            if (v != null) {
                                status = ""
                                picture = v
                            } else {
                                status = r.exceptionOrNull()?.message ?: "Could not decrypt"
                            }
                        }
                        is AttachAction.Play -> {
                            val r = withContext(Dispatchers.Default) {
                                runCatching {
                                    val o = Attachments.openLogged(ctx, a.item.file.name ?: "attachment", ctx.contentResolver.openInputStream(a.item.file.uri)!!, pass, card)
                                    Pair(o.name, o.stream.use { it.readBytes() })
                                }
                            }
                            busy = false
                            val v = r.getOrNull()
                            if (v != null) {
                                status = ""
                                if (a.item.kind == Vault.KIND_VIDEO) {
                                    video = v
                                    val nm = a.item.file.name ?: ""
                                    if (Labels.thumb(entry.key, nm) == null) {
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                val jpeg = Thumbs.fromBytes(v.second)
                                                if (jpeg != null) runCatching { Labels.setThumb(ctx, entry.key, nm, jpeg) }
                                            }
                                            tick++
                                        }
                                    }
                                } else {
                                    voice = v
                                }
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
                        is AttachAction.AddLocal -> {
                            val r = if (a.kind == Vault.KIND_VIDEO) {
                                Attachments.addVideo(ctx, entry.folder, entry.key, a.file, a.name, pass, card, Settings.keepOriginal) { msg -> status = msg }
                            } else {
                                Attachments.addLocal(ctx, entry.folder, a.file, a.tag, a.kind, a.name, pass, card)
                            }
                            VoiceRecorder.wipe(a.file)
                            busy = false
                            status = if (r.isSuccess) {
                                if (a.kind == Vault.KIND_VIDEO) (r.getOrNull() ?: "Saved ${a.name}") else "Saved ${a.name}"
                            } else {
                                r.exceptionOrNull()?.message ?: "Could not save it"
                            }
                            if (r.isSuccess) { tick++; onChanged() }
                        }
                        is AttachAction.ShareDecoded -> {
                            val r = withContext(Dispatchers.IO) {
                                runCatching {
                                    val o = Attachments.openLogged(ctx, a.item.file.name ?: "attachment", ctx.contentResolver.openInputStream(a.item.file.uri)!!, pass, card)
                                    val f = ShareUtil.newFile(ctx, o.name)
                                    f.outputStream().use { out -> o.stream.use { it.copyTo(out) } }
                                    Pair(o.name, f)
                                }
                            }
                            busy = false
                            val v = r.getOrNull()
                            if (v != null) {
                                status = "A decoded copy is shared from the app's cache and removed within an hour."
                                try {
                                    ShareUtil.shareFile(ctx, v.second, ShareUtil.mimeFor(v.first), "Share ${v.first}")
                                } catch (e: Exception) {
                                    status = e.message ?: "Could not open the share menu"
                                }
                            } else {
                                status = r.exceptionOrNull()?.message ?: "Could not decrypt"
                            }
                        }
                        is AttachAction.Reprocess -> {
                            val r = Attachments.reprocess(ctx, entry.folder, entry.key, a.item, a.bg, pass, card) { msg -> status = msg }
                            busy = false
                            status = if (r.isSuccess) (r.getOrNull() ?: "Saved") else (r.exceptionOrNull()?.message ?: "Could not replace the background")
                            if (r.isSuccess) { tick++; onChanged() }
                        }
                    }
                }
            }
        )
    }
    val sf = shareFor
    if (sf != null) {
        AlertDialog(
            onDismissRequest = { shareFor = null },
            title = { Text("Share this attachment") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Encoded shares the encrypted file exactly as stored. It stays protected, and only someone with the passphrase (and key card, if used) can open it.")
                    Text("Decoded asks for the passphrase and shares an unencrypted copy.")
                    Button(onClick = {
                        shareFor = null
                        try {
                            ShareUtil.shareUris(ctx, listOf(sf.file.uri), "application/octet-stream", "Share encrypted file")
                        } catch (e: Exception) {
                            status = "Could not open the share menu: ${e.message}"
                        }
                    }) { Text("Share encoded") }
                    Button(onClick = { shareFor = null; action = AttachAction.ShareDecoded(sf) }) { Text("Share decoded") }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { shareFor = null }) { Text("Cancel") } }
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
                        if (ok) runCatching { Labels.removeThumb(ctx, entry.key, d.file.name ?: "") }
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
