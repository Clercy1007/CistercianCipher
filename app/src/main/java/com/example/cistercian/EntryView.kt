package com.example.cistercian

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChunkImage(file: DocumentFile) {
    val ctx = LocalContext.current
    var askShare by remember { mutableStateOf(false) }
    var shareError by remember { mutableStateOf("") }
    val bmp by produceState<Bitmap?>(null, file.uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                ctx.contentResolver.openInputStream(file.uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2200) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                ctx.contentResolver.openInputStream(file.uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            }.getOrNull()
        }
    }
    val b = bmp
    if (b != null) {
        Image(
            b.asImageBitmap(),
            contentDescription = "Cipher chunk",
            modifier = Modifier.fillMaxWidth().combinedClickable(onClick = {}, onLongClick = { askShare = true }),
            contentScale = ContentScale.Fit
        )
    } else {
        Text("Loading...")
    }
    if (shareError.isNotEmpty()) Text(shareError)
    if (askShare) {
        AlertDialog(
            onDismissRequest = { askShare = false },
            title = { Text("Share this image?") },
            text = { Text("Opens Android's share menu so you can choose how to send this cipher image.") },
            confirmButton = {
                TextButton(onClick = {
                    askShare = false
                    try {
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = ctx.contentResolver.getType(file.uri) ?: "image/png"
                            putExtra(android.content.Intent.EXTRA_STREAM, file.uri)
                            clipData = android.content.ClipData.newRawUri("", file.uri)
                            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        val chooser = android.content.Intent.createChooser(send, "Share cipher image")
                        chooser.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        ctx.startActivity(chooser)
                        shareError = ""
                    } catch (e: Exception) {
                        shareError = "Could not open the share menu: ${e.message}"
                    }
                }) { Text("Share") }
            },
            dismissButton = { TextButton(onClick = { askShare = false }) { Text("Cancel") } }
        )
    }
}

/**
 * One entry: the first page is the decoded message, then one page per encoded image. Swipe, or use the
 * Message and Images buttons, to move between them.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun EntryViewer(
    entry: EntryInfo,
    onBack: () -> Unit,
    onEdit: (String) -> Unit,
    onDeleted: () -> Unit,
    onOpenTools: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val files by produceState(emptyList<DocumentFile>(), entry) {
        value = withContext(Dispatchers.IO) { runCatching { EntryOps.chunkFiles(entry) }.getOrDefault(emptyList()) }
    }
    val pager = rememberPagerState(pageCount = { 1 + files.size })
    var status by remember(entry) { mutableStateOf("") }
    var decoded by remember(entry) { mutableStateOf<Decoded?>(null) }
    val fileSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { dest ->
        val d = decoded
        if (dest != null && d is Decoded.File) {
            status = try {
                ctx.contentResolver.openOutputStream(dest)!!.use { it.write(d.data) }
                "Saved ${d.name}"
            } catch (e: Exception) {
                "Save failed: ${e.message}"
            }
        }
    }
    var busy by remember(entry) { mutableStateOf(false) }
    var ask by remember(entry) { mutableStateOf(false) }
    var confirmDelete by remember(entry) { mutableStateOf(false) }
    var label by remember(entry) { mutableStateOf(Labels.get(entry.key)) }
    var editLabel by remember(entry) { mutableStateOf(false) }
    var shareAll by remember(entry) { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onBack) { Text("< Back") }
            Row {
                TextButton(onClick = { scope.launch { pager.animateScrollToPage(0) } }) { Text("Message") }
                TextButton(
                    enabled = files.isNotEmpty(),
                    onClick = { scope.launch { pager.animateScrollToPage(1) } }
                ) { Text("Cipher Images") }
            }
        }
        Text(
            if (pager.currentPage == 0) "Message  |  swipe left for the cipher images"
            else "Cipher chunk ${pager.currentPage} of ${files.size}  |  swipe to move",
            modifier = Modifier.padding(horizontal = 12.dp),
            fontWeight = FontWeight.Bold
        )
        HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth()) { page ->
            if (page == 0) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val lb = label
                    if (lb != null && (lb.title.isNotBlank() || lb.note.isNotBlank())) {
                        if (lb.title.isNotBlank()) Text(lb.title, fontWeight = FontWeight.Bold)
                        if (lb.note.isNotBlank()) Text(lb.note)
                    }
                    TextButton(onClick = { editLabel = true }) { Text(if (lb == null) "Add title and note" else "Edit title and note") }
                    val d = decoded
                    if (d == null) {
                        Text("This entry is encrypted. Decode it to read it.")
                        if (entry.deviceLocked) {
                            Text(
                                "THIS PHONE ONLY: this entry is locked to the phone that made it. It needs its passphrase and a fingerprint or face scan, and cannot be opened anywhere else.",
                                fontWeight = FontWeight.Bold, color = androidx.compose.material3.MaterialTheme.colorScheme.error
                            )
                        }
                        Button(enabled = !busy, onClick = { ask = true }) { Text("Decode") }
                    } else {
                        when (d) {
                            is Decoded.Text -> {
                                SelectionContainer { Text(d.text) }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { onEdit(d.text) }) { Text("Edit as new entry") }
                                    TextButton(onClick = { decoded = null }) { Text("Hide") }
                                }
                            }
                            is Decoded.File -> {
                                Text("File: ${d.name} (${d.data.size} bytes)")
                                val preview = FileCodec.previewText(d.data)
                                if (preview != null) SelectionContainer { Text(preview) }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { fileSaver.launch(d.name) }) { Text("Save file") }
                                    TextButton(onClick = { decoded = null }) { Text("Hide") }
                                }
                            }
                        }
                    }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (status.isNotEmpty()) Text(status)
                    AttachmentsSection(entry, onOpenTools = onOpenTools, onChanged = {})
                    TextButton(onClick = { confirmDelete = true }) { Text("Delete this entry") }
                }
            } else {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp)) {
                    TextButton(onClick = { shareAll = true }) { Text("Share all images (${files.size})") }
                    ChunkImage(files[page - 1])
                }
            }
        }
    }

    if (shareAll) {
        AlertDialog(
            onDismissRequest = { shareAll = false },
            title = { Text("Share all ${files.size} images") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Send every cipher image of this entry, either as separate pictures or packed into one ZIP file.")
                    Button(onClick = {
                        shareAll = false
                        try {
                            ShareUtil.shareUris(ctx, files.map { it.uri }, "image/png", "Share cipher images")
                        } catch (e: Exception) {
                            android.widget.Toast.makeText(ctx, "Could not open the share menu: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
                        }
                    }) { Text("Share each image") }
                    Button(onClick = {
                        shareAll = false
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { runCatching { ShareUtil.zipImages(ctx, files) } }
                            val z = r.getOrNull()
                            if (z == null) {
                                android.widget.Toast.makeText(ctx, "Could not make the ZIP: ${r.exceptionOrNull()?.message}", android.widget.Toast.LENGTH_LONG).show()
                            } else {
                                try {
                                    ShareUtil.shareFile(ctx, z, "application/zip", "Share cipher images ZIP")
                                } catch (e: Exception) {
                                    android.widget.Toast.makeText(ctx, e.message ?: "Could not share the ZIP", android.widget.Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }) { Text("Share as one ZIP") }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { shareAll = false }) { Text("Cancel") } }
        )
    }
    if (editLabel) {
        LabelDialog(
            initialTitle = label?.title ?: "",
            initialNote = label?.note ?: "",
            onSave = { t, n ->
                editLabel = false
                runCatching { Labels.set(ctx, entry.key, t, n) }
                label = Labels.get(entry.key)
            },
            onCancel = { editLabel = false }
        )
    }
    if (ask) {
        PassphraseDialog(
            title = "Passphrase",
            encoding = false,
            mode = entry.mode,
            deviceLocked = entry.deviceLocked,
            onOpenTools = { ask = false; onOpenTools() },
            onCancel = { ask = false },
            onDone = { pass, useCard ->
                ask = false
                busy = true
                status = "Decoding..."
                val baseCard = if (useCard) Session.card else null
                scope.launch {
                    val card = DeviceLock.effectiveCard(ctx as androidx.fragment.app.FragmentActivity, entry.deviceLocked, baseCard, false).getOrElse {
                        busy = false
                        status = it.message ?: "The device lock did not work"
                        return@launch
                    }
                    val r = EntryOps.decode(ctx, entry, pass, card)
                    busy = false
                    r.onSuccess { decoded = it; status = "" }.onFailure { status = it.message ?: "Error" }
                }
            }
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this entry?") },
            text = { Text("The cipher images and any attachments in this entry's folder are removed. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        val ok = EntryOps.delete(entry)
                        if (ok) { runCatching { Labels.remove(ctx, entry.key); Labels.removeThumbs(ctx, entry.key) }; onDeleted() } else status = "Could not delete the entry folder"
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
        )
    }
}
