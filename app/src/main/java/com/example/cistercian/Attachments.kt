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

class AttachInfo(val file: DocumentFile, val kind: Int, val number: Int, val size: Long)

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
            out.add(AttachInfo(f, kind, num, f.length()))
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

    private fun store(
        ctx: Context,
        dir: DocumentFile,
        tag: String,
        kind: Int,
        name: String,
        input: java.io.InputStream,
        pass: String,
        card: ByteArray?
    ) {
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

    suspend fun addVoice(ctx: Context, dir: DocumentFile, file: File, pass: String, card: ByteArray?): Result<String> =
        addLocal(ctx, dir, file, "voice", Vault.KIND_VOICE, stamped("Voice memo", "m4a"), pass, card)

    suspend fun delete(a: AttachInfo): Boolean = withContext(Dispatchers.IO) { a.file.delete() }

    /** Copies the encrypted attachments of [from] into another entry folder, renamed to match it. */
    suspend fun copyAll(ctx: Context, from: EntryInfo, toDir: DocumentFile): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val newName = toDir.name ?: error("Cannot read the new entry folder")
                for (a in list(from)) {
                    val tag = when (a.kind) {
                        Vault.KIND_VOICE -> "voice"
                        Vault.KIND_VIDEO -> "video"
                        else -> "file"
                    }
                    val f = toDir.createFile("application/octet-stream", nextName(toDir, newName, tag))
                        ?: error("Cannot create a file in the new entry")
                    ctx.contentResolver.openInputStream(a.file.uri)!!.use { i ->
                        ctx.contentResolver.openOutputStream(f.uri)!!.use { o -> i.copyTo(o) }
                    }
                }
            }
        }
}
