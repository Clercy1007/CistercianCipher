package com.example.cistercian

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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

@Composable
private fun ChunkImage(file: DocumentFile) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, file.uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                ctx.contentResolver.openInputStream(file.uri)?.use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
        }
    }
    val b = bmp
    if (b != null) {
        Image(b.asImageBitmap(), contentDescription = "Encoded chunk", modifier = Modifier.fillMaxWidth(), contentScale = ContentScale.Fit)
    } else {
        Text("Loading...")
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
    var decoded by remember(entry) { mutableStateOf<String?>(null) }
    var status by remember(entry) { mutableStateOf("") }
    var busy by remember(entry) { mutableStateOf(false) }
    var ask by remember(entry) { mutableStateOf(false) }
    var confirmDelete by remember(entry) { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onBack) { Text("< Back") }
            Row {
                TextButton(onClick = { scope.launch { pager.animateScrollToPage(0) } }) { Text("Message") }
                TextButton(
                    enabled = files.isNotEmpty(),
                    onClick = { scope.launch { pager.animateScrollToPage(1) } }
                ) { Text("Images") }
            }
        }
        Text(
            if (pager.currentPage == 0) "Message  |  swipe left for the encoded images"
            else "Chunk ${pager.currentPage} of ${files.size}  |  swipe to move",
            modifier = Modifier.padding(horizontal = 12.dp),
            fontWeight = FontWeight.Bold
        )
        HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth()) { page ->
            if (page == 0) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val d = decoded
                    if (d == null) {
                        Text("This entry is encrypted. Decode it to read it.")
                        Button(enabled = !busy, onClick = { ask = true }) { Text("Decode") }
                    } else {
                        SelectionContainer { Text(d) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onEdit(d) }) { Text("Edit as new entry") }
                            TextButton(onClick = { decoded = null }) { Text("Hide") }
                        }
                    }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (status.isNotEmpty()) Text(status)
                    if (entry.files > 0 || entry.voices > 0) {
                        Text("Attached: ${entry.files} file(s), ${entry.voices} voice memo(s). Opening them arrives in a later stage.")
                    }
                    TextButton(onClick = { confirmDelete = true }) { Text("Delete this entry") }
                }
            } else {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp)) {
                    ChunkImage(files[page - 1])
                }
            }
        }
    }

    if (ask) {
        PassphraseDialog(
            title = "Passphrase",
            encoding = false,
            mode = entry.mode,
            onOpenTools = { ask = false; onOpenTools() },
            onCancel = { ask = false },
            onDone = { pass, useCard ->
                ask = false
                busy = true
                status = "Decoding..."
                val card = if (useCard) Session.card else null
                scope.launch {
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
            text = { Text("The chunk images and any attachments in this entry's folder are removed. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        val ok = EntryOps.delete(entry)
                        if (ok) onDeleted() else status = "Could not delete the entry folder"
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
        )
    }
}
