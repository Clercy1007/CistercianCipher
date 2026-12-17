package com.example.cistercian

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class AttachInfo(val file: DocumentFile, val kind: Int, val number: Int, val size: Long, val bg: Boolean = false)

/** Encrypted files and voice memos stored beside an entry's chunk images, named after the entry. */
object Attachments {
    fun describe(ctx: Context, uri: Uri): Pair<String, Long> {
        var name = "file"
        var size = -1L
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (ni >= 0) name = c.getString(ni) ?: name
                val si = c.getColumnIndex(OpenableColumns.SIZE)
                if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
            }
        }
        return Pair(name, size)
    }

    fun list(e: EntryInfo): List<AttachInfo> {
        val out = ArrayList<AttachInfo>()
        for (f in e.folder.listFiles().sortedBy { it.name }) {
            val n = f.name ?: continue
            if (!n.endsWith(".enc")) continue
            val kind = when {
                n.contains("_voice") -> Vault.KIND_VOICE
                n.contains("_video") -> Vault.KIND_VIDEO
                n.contains("_file") -> Vault.KIND_FILE
                else -> continue
            }
            val num = Regex("(\\d+)\\.enc$").find(n)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            out.add(AttachInfo(f, kind, num, f.length(), n.contains("_videobg")))
        }
        return out
    }

    private fun nextName(dir: DocumentFile, entryName: String, tag: String): String {
        var i = 1
        while (true) {
            val candidate = "%s_%s%02d.enc".format(entryName, tag, i)
            if (dir.findFile(candidate) == null) return candidate
            i++
        }
    }

    private fun storeCore(
        ctx: Context,
        dir: DocumentFile,
        tag: String,
        kind: Int,
        name: String,
        input: java.io.InputStream,
        pass: String,
        card: ByteArray?
    ): DocumentFile {
        val entryName = dir.name ?: error("Cannot read the entry folder")
        val f = dir.createFile("application/octet-stream", nextName(dir, entryName, tag))
            ?: error("Cannot create the attachment file")
        try {
            ctx.contentResolver.openOutputStream(f.uri)!!.buffered().use { out ->
                Vault.encrypt(input, out, name, kind, pass, card)
            }
        } catch (e: Exception) {
            f.delete()
            throw e
        }
        return f
    }

    private fun store(
        ctx: Context, dir: DocumentFile, tag: String, kind: Int, name: String,
        input: java.io.InputStream, pass: String, card: ByteArray?
    ): DocumentFile {
        return try {
            storeCore(ctx, dir, tag, kind, name, input, pass, card).also {
                KeyCardLog.record(ctx, card, "Encrypted attachment", name, true)
            }
        } catch (e: Exception) {
            KeyCardLog.record(ctx, card, "Encrypted attachment", name, false, e.message ?: "")
            throw e
        }
    }

    /** Opens an encrypted attachment and, if a key card is involved, records whether it worked. */
    fun openLogged(ctx: Context, fileName: String, input: java.io.InputStream, pass: String, card: ByteArray?): Vault.Opened {
        return try {
            Vault.open(input, pass, card).also { KeyCardLog.record(ctx, card, "Opened attachment", it.name, true) }
        } catch (e: Exception) {
            KeyCardLog.record(ctx, card, "Opened attachment", fileName, false, e.message ?: "")
            throw e
        }
    }

    private fun thumbOf(ctx: Context, entryKey: String, doc: DocumentFile, path: String) {
        try {
            val jpeg = Thumbs.fromFile(path)
            val n = doc.name
            if (jpeg != null && n != null) Labels.setThumb(ctx, entryKey, n, jpeg)
        } catch (e: Exception) {
            // a missing preview is not a problem
        }
    }

    suspend fun addFromUri(ctx: Context, dir: DocumentFile, uri: Uri, pass: String, card: ByteArray?): Result<String> =
        withContext(Dispatchers.Default) {
            runCatching {
                val (name, size) = describe(ctx, uri)
                require(size < 0 || size <= Vault.MAX_FILE) { "\"$name\" is larger than 50 MB" }
                ctx.contentResolver.openInputStream(uri)!!.use { input ->
                    store(ctx, dir, "file", Vault.KIND_FILE, name, input, pass, card)
                }
                name
            }
        }

    fun stamped(prefix: String, ext: String): String =
        prefix + " " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HHmm")) + "." + ext

    /** Encrypts a local temporary file (voice memo, photo or video log) into the entry folder. */
    suspend fun addLocal(
        ctx: Context, dir: DocumentFile, file: File, tag: String, kind: Int, name: String, pass: String, card: ByteArray?
    ): Result<String> = withContext(Dispatchers.Default) {
        runCatching {
            FileInputStream(file).use { input -> store(ctx, dir, tag, kind, name, input, pass, card) }
            name
        }
    }

    /**
     * Saves a fresh video log. If a background was chosen when it was recorded, the background is replaced first
     * (slow, with progress) and the result is saved as a second attachment. The original is kept only if [keepOriginal]
     * is on, or if the replacement failed.
     */
    suspend fun addVideo(
        ctx: Context, dir: DocumentFile, entryKey: String, file: File, name: String, pass: String, card: ByteArray?,
        keepOriginal: Boolean, onProgress: (String) -> Unit
    ): Result<String> = withContext(Dispatchers.Default) {
        runCatching {
            val cap = MaskStore.take(file.absolutePath)
            if (cap == null) {
                val doc0 = FileInputStream(file).use { store(ctx, dir, "video", Vault.KIND_VIDEO, name, it, pass, card) }
                thumbOf(ctx, entryKey, doc0, file.absolutePath)
                return@runCatching "Saved $name"
            }
            val target = Settings.bgQuality.coerceIn(0, 3)
            val steps = if (Settings.progressive && target > 0) (0..target).toList() else listOf(target)
            val bgName = name.removeSuffix(".mp4") + " (background).mp4"
            Progressive.stopRequested = false
            Progressive.active = steps.size > 1
            var current: DocumentFile? = null
            var failure: String? = null
            var stepNote = ""
            var report = ""
            var doneLevel = -1
            try {
                for ((si, lvl) in steps.withIndex()) {
                    if (si > 0 && Progressive.stopRequested) break
                    val out = File(ctx.cacheDir, "memo_bg_" + System.nanoTime() + ".mp4")
                    val label = if (steps.size > 1) "Step ${si + 1} of ${steps.size} (${VideoBackground.QUALITY_NAMES[lvl]})" else "Replacing the background"
                    try {
                        onProgress("$label: 0%")
                        report = VideoBackground.process(ctx, file, out, cap.bg, cap.track, lvl, { si > 0 && Progressive.stopRequested }) { pct ->
                            onProgress("$label: $pct%")
                        }
                        onProgress("Encrypting...")
                        val doc = FileInputStream(out).use { store(ctx, dir, "videobg", Vault.KIND_VIDEO, bgName, it, pass, card) }
                        thumbOf(ctx, entryKey, doc, out.absolutePath)
                        current?.let { old -> old.name?.let { n -> runCatching { Labels.removeThumb(ctx, entryKey, n) } }; old.delete() }
                        current = doc
                        doneLevel = lvl
                    } catch (e: StopRequested) {
                        break
                    } catch (e: Exception) {
                        if (current == null) failure = e.message ?: "unknown problem" else stepNote = " The next step failed (${e.message}), so the earlier version was kept."
                        break
                    } finally {
                        VoiceRecorder.wipe(out)
                    }
                }
            } finally {
                Progressive.active = false
                Progressive.stopRequested = false
            }
            if (current != null) {
                if (keepOriginal) {
                    val docO = FileInputStream(file).use { store(ctx, dir, "video", Vault.KIND_VIDEO, name, it, pass, card) }
                    thumbOf(ctx, entryKey, docO, file.absolutePath)
                }
                val stopped = if (steps.size > 1 && doneLevel < target && stepNote.isEmpty()) " Stopped at ${VideoBackground.QUALITY_NAMES[doneLevel]} quality." else ""
                val base = if (keepOriginal) "Saved the video log with the new background, and the original" else "Saved the video log with the new background only"
                "$base ($report).$stopped$stepNote"
            } else {
                val docF = FileInputStream(file).use { store(ctx, dir, "video", Vault.KIND_VIDEO, name, it, pass, card) }
                thumbOf(ctx, entryKey, docF, file.absolutePath)
                "The background could not be replaced (${failure ?: "stopped"}), so the original video log was saved instead"
            }
        }
    }

    /** Decrypts a saved video log, replaces its background, and saves the result as a new attachment. The original stays. */
    suspend fun reprocess(
        ctx: Context, dir: DocumentFile, entryKey: String, item: AttachInfo, bg: BgSpec, pass: String, card: ByteArray?, onProgress: (String) -> Unit
    ): Result<String> = withContext(Dispatchers.Default) {
        runCatching {
            val plain = File(ctx.cacheDir, "memo_re_" + System.nanoTime() + ".mp4")
            val out = File(ctx.cacheDir, "memo_bg_" + System.nanoTime() + ".mp4")
            try {
                val o = openLogged(ctx, item.file.name ?: "video", ctx.contentResolver.openInputStream(item.file.uri)!!, pass, card)
                plain.outputStream().use { w -> o.stream.use { it.copyTo(w) } }
                onProgress("Replacing the background: 0%")
                val report = VideoBackground.process(ctx, plain, out, bg, null) { pct -> onProgress("Replacing the background: $pct%") }
                onProgress("Encrypting...")
                val bgName = o.name.removeSuffix(".mp4").removeSuffix(" (background)") + " (background).mp4"
                val docR = FileInputStream(out).use { store(ctx, dir, "videobg", Vault.KIND_VIDEO, bgName, it, pass, card) }
                thumbOf(ctx, entryKey, docR, out.absolutePath)
                "Saved $bgName ($report)"
            } finally {
                VoiceRecorder.wipe(plain)
                VoiceRecorder.wipe(out)
            }
        }
    }

    suspend fun addVoice(ctx: Context, dir: DocumentFile, file: File, pass: String, card: ByteArray?): Result<String> =
        addLocal(ctx, dir, file, "voice", Vault.KIND_VOICE, stamped("Voice memo", "m4a"), pass, card)

    suspend fun delete(a: AttachInfo): Boolean = withContext(Dispatchers.IO) { a.file.delete() }

    /** Copies the encrypted attachments of [from] into another entry folder, renamed to match it. */
    suspend fun copyAll(ctx: Context, from: EntryInfo, toDir: DocumentFile, toKey: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val newName = toDir.name ?: error("Cannot read the new entry folder")
                for (a in list(from)) {
                    val tag = when {
                        a.bg -> "videobg"
                        a.kind == Vault.KIND_VOICE -> "voice"
                        a.kind == Vault.KIND_VIDEO -> "video"
                        else -> "file"
                    }
                    val f = toDir.createFile("application/octet-stream", nextName(toDir, newName, tag))
                        ?: error("Cannot create a file in the new entry")
                    ctx.contentResolver.openInputStream(a.file.uri)!!.use { i ->
                        ctx.contentResolver.openOutputStream(f.uri)!!.use { o -> i.copyTo(o) }
                    }
                    runCatching {
                        val th = Labels.thumb(from.key, a.file.name ?: "")
                        if (th != null) Labels.setThumb(ctx, toKey, f.name ?: "", th)
                    }
                }
            }
        }
}
