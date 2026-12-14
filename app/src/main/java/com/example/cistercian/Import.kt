package com.example.cistercian

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.LocalDate
import java.time.LocalTime
import java.util.zip.ZipInputStream

class ImportSource(val uri: Uri, val name: String, val isZip: Boolean, val temp: java.io.File? = null)

/** Turns picked chunk images, sheets, photos or ZIP archives into a new entry in the journal folder. */
object Importer {
    private const val MAX_IMAGE = 80_000_000
    private const val MAX_ZIP_ENTRY = 60_000_000
    private const val MAX_ZIP_TOTAL = 400_000_000L
    private const val MAX_ZIP_ENTRIES = 2000

    private fun extOf(b: ByteArray): String = when {
        b.size > 3 && (b[0].toInt() and 255) == 0xFF && (b[1].toInt() and 255) == 0xD8 -> "jpg"
        b.size > 12 && b[0] == 'R'.code.toByte() && b[8] == 'W'.code.toByte() -> "webp"
        else -> "png"
    }

    private fun mimeOf(ext: String) = when (ext) {
        "jpg" -> "image/jpeg"
        "webp" -> "image/webp"
        else -> "image/png"
    }

    private fun isImageName(n: String): Boolean {
        val l = n.lowercase()
        return !l.startsWith(".") && (l.endsWith(".png") || l.endsWith(".jpg") || l.endsWith(".jpeg") || l.endsWith(".webp"))
    }

    private fun readStream(s: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(65536)
        var total = 0
        while (true) {
            val n = s.read(buf)
            if (n < 0) break
            total += n
            require(total <= limit) { "An image is too large" }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun forEachImage(ctx: android.content.Context, src: ImportSource, block: (String, ByteArray) -> Unit) {
        if (!src.isZip) {
            block(src.name, EntryOps.readLimited(ctx, src.uri, MAX_IMAGE))
            return
        }
        var entries = 0
        var total = 0L
        val input = ctx.contentResolver.openInputStream(src.uri) ?: error("Cannot open the ZIP")
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                if (!isImageName(e.name.substringAfterLast('/'))) continue
                entries++
                require(entries <= MAX_ZIP_ENTRIES) { "The ZIP holds too many images" }
                val bytes = readStream(zip, MAX_ZIP_ENTRY)
                total += bytes.size
                require(total <= MAX_ZIP_TOTAL) { "The ZIP is too large" }
                block(e.name, bytes)
            }
        }
    }

    /**
     * Reads every picked image, checks that together they form a complete set, and only then creates the entry
     * and stores copies of the images in it. Nothing is saved if the set is incomplete.
     */
    suspend fun import(
        ctx: android.content.Context,
        date: LocalDate,
        mode: Mode,
        sources: List<ImportSource>,
        onProgress: (String) -> Unit
    ): Result<DocumentFile> = withContext(Dispatchers.Default) {
        runCatching {
            val found = ArrayList<Chunk>()
            val accepted = HashSet<String>()
            val bad = ArrayList<String>()
            for ((i, src) in sources.withIndex()) {
                forEachImage(ctx, src) { name, bytes ->
                    onProgress("Reading $name...")
                    val chunks = try { Scan.readChunksBytes(bytes) } catch (e: Exception) { emptyList() }
                    if (chunks.isEmpty()) {
                        bad.add(name)
                    } else {
                        found.addAll(chunks)
                        accepted.add("$i|$name")
                    }
                }
            }
            val badNote = if (bad.isEmpty()) "" else "\nCould not read: " + bad.joinToString(", ")
            require(found.isNotEmpty()) { "No readable cipher images found.$badNote" }
            try {
                Cistercian.assemble(found)
            } catch (e: Exception) {
                throw IllegalArgumentException((e.message ?: "The cipher chunks are not a complete set") + badNote)
            }
            onProgress("Saving the entry...")
            val dir = JournalStore.newEntryDir(ctx, date, LocalTime.now(), mode)
                ?: error("Cannot create the entry folder. Check the journal folder in Tools.")
            try {
                var n = 0
                for ((i, src) in sources.withIndex()) {
                    forEachImage(ctx, src) { name, bytes ->
                        if ("$i|$name" in accepted) {
                            n++
                            val ext = extOf(bytes)
                            val f = dir.createFile(mimeOf(ext), "import_%02d.%s".format(n, ext))
                                ?: error("Cannot create a file in the entry folder")
                            ctx.contentResolver.openOutputStream(f.uri)!!.use { it.write(bytes) }
                        }
                    }
                }
            } catch (e: Exception) {
                dir.delete()
                throw e
            }
            dir
        }
    }
}

private fun importModeName(m: Mode) = when (m) {
    Mode.SECURE -> "Secure"
    Mode.ULTIMATE -> "Ultimate"
    Mode.VISIBLE -> "Words"
    Mode.PUZZLE -> "Puzzle"
}

/** The import panel: pick the mode, add images, sheets, photos or ZIPs, then check and import them as one entry. */
@Composable
fun ImportPanel(date: LocalDate, onDone: () -> Unit, onCancel: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(Mode.SECURE) }
    val sources = remember { mutableStateListOf<ImportSource>() }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var camera by remember { mutableStateOf<CaptureKind?>(null) }
    DisposableEffect(Unit) { onDispose { sources.forEach { s -> s.temp?.let { VoiceRecorder.wipe(it) } } } }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { list ->
        for (u in list) if (sources.none { it.uri == u }) sources.add(ImportSource(u, Attachments.describe(ctx, u).first, false))
    }
    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { list ->
        for (u in list) if (sources.none { it.uri == u }) sources.add(ImportSource(u, Attachments.describe(ctx, u).first, true))
    }

    val cam = camera
    if (cam != null) {
        CameraDialog(cam) { f ->
            camera = null
            if (f != null) sources.add(ImportSource(Uri.fromFile(f), "Camera photo " + (sources.size + 1), false, f))
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Import Cipher Images", fontWeight = FontWeight.Bold)
        Text(
            "Add the cipher images, sheets, photos or ZIPs of one entry, in any order. When they form a complete set " +
                "they are saved as a new entry on this day.",
            fontSize = 12.sp
        )
        androidx.compose.material3.OutlinedTextField(
            value = title, onValueChange = { title = it },
            label = { Text("Title (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        Text("Mode the cipher chunks were made with:")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (m in Mode.values()) {
                if (m == mode) {
                    Button(onClick = {}, modifier = Modifier.weight(1f), contentPadding = PaddingValues(2.dp)) {
                        Text(importModeName(m), fontSize = 12.sp, maxLines = 1)
                    }
                } else {
                    OutlinedButton(enabled = !busy, onClick = { mode = m }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(2.dp)) {
                        Text(importModeName(m), fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }
        Text("The images do not say which mode they use, so choose the one used to make them; a wrong choice will fail when you decode.", fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !busy, onClick = { imagePicker.launch("image/*") }) { Text("Add images") }
            Button(enabled = !busy, onClick = { zipPicker.launch(arrayOf("*/*")) }) { Text("Add ZIP") }
        }
        Button(enabled = !busy, onClick = { camera = CaptureKind.PHOTO }) { Text("Take a photo of a cipher chunk") }
        for (s in sources.toList()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text((if (s.isZip) "ZIP: " else "") + s.name, Modifier.weight(1f))
                TextButton(enabled = !busy, onClick = { sources.remove(s); s.temp?.let { VoiceRecorder.wipe(it) } }) { Text("Remove") }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                enabled = !busy && sources.isNotEmpty(),
                onClick = {
                    busy = true
                    status = "Reading..."
                    val list = sources.toList()
                    scope.launch {
                        val r = Importer.import(ctx, date, mode, list) { msg -> status = msg }
                        busy = false
                        if (r.isSuccess) {
                            val d = r.getOrNull()
                            if (d != null && title.isNotBlank()) runCatching { Labels.set(ctx, JournalStore.keyFor(date, d.name ?: ""), title, "") }
                            onDone()
                        } else status = r.exceptionOrNull()?.message ?: "Import failed"
                    }
                }
            ) { Text("Check and import") }
            TextButton(enabled = !busy, onClick = onCancel) { Text("Cancel") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (status.isNotEmpty()) Text(status)
    }
}
