package com.example.cistercian

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.LocalTime

/** Saving, reading and deleting entries in the chosen journal folder. */
object EntryOps {
    /** Chunk pictures of an entry in order; falls back to the sheet picture(s) if there are no single chunks. */
    fun chunkFiles(e: EntryInfo): List<DocumentFile> {
        val pngs = e.folder.listFiles()
            .filter { it.isFile && JournalStore.isImage(it.name ?: "") }
            .sortedBy { it.name }
        val chunks = pngs.filter { !(it.name ?: "").contains("sheet") }
        return chunks.ifEmpty { pngs }
    }

    suspend fun delete(e: EntryInfo): Boolean = withContext(Dispatchers.IO) { e.folder.delete() }

    fun readLimited(ctx: Context, uri: Uri, limit: Int): ByteArray {
        val input = ctx.contentResolver.openInputStream(uri) ?: error("Cannot open the file")
        return input.use { s ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16384)
            var total = 0
            while (true) {
                val n = s.read(buf)
                if (n < 0) break
                total += n
                require(total <= limit) { "File too large (limit ${limit / 1000} KB before compression)" }
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
    }

    private fun chunkName(i: Int, total: Int, shares: Int): String {
        val per = maxOf(1, total / shares)
        return if (shares > 1) {
            val w = maxOf(2, per.toString().length)
            "share_%02d_of_%02d_chunk_%s_of_%s.png".format(
                i / per + 1, shares, (i % per + 1).toString().padStart(w, '0'), per.toString().padStart(w, '0')
            )
        } else {
            val w = maxOf(2, total.toString().length)
            "chunk_${(i + 1).toString().padStart(w, '0')}_of_${total.toString().padStart(w, '0')}.png"
        }
    }

    private fun sheetName(p: Sheet.SheetPlan, shares: Int): String {
        val sb = StringBuilder("sheet")
        if (shares > 1) sb.append("_share_%02d_of_%02d".format(p.share + 1, shares))
        if (p.sheetsInShare > 1) sb.append("_${p.sheetInShare + 1}_of_${p.sheetsInShare}")
        return sb.append(".png").toString()
    }

    /** Encodes text (or, if [fileUri] is given, a file) and writes the chunk pictures into a new entry folder. */
    suspend fun save(
        ctx: Context,
        date: LocalDate,
        mode: Mode,
        text: String,
        fileUri: Uri?,
        fileName: String,
        pass: String,
        card: ByteArray?,
        withSheet: Boolean,
        sharesWanted: Int,
        deviceLocked: Boolean = false
    ): Result<DocumentFile> = withContext(Dispatchers.Default) {
        runCatching {
            val shares = if (mode == Mode.SECURE || mode == Mode.ULTIMATE) sharesWanted.coerceIn(1, 6) else 1
            val syms = if (fileUri != null) {
                val data = readLimited(ctx, fileUri, FileCodec.MAX_INPUT)
                when (mode) {
                    Mode.SECURE -> Cistercian.encodeFile(pass, fileName, data, card, shares)
                    Mode.ULTIMATE -> Cistercian.encodeUltimateFile(pass, fileName, data, card, shares)
                    else -> error("Files need Secure or Ultimate mode")
                }
            } else {
                when (mode) {
                    Mode.SECURE -> Cistercian.encodeMessage(pass, text, card, shares)
                    Mode.ULTIMATE -> Cistercian.encodeUltimate(pass, text, card, shares)
                    Mode.VISIBLE -> WordCodec.encodeVisible(text, pass)
                    Mode.PUZZLE -> Puzzle.encode(text, pass)
                }
            }
            val total = Cistercian.chunkCount(syms)
            val dir = JournalStore.newEntryDir(ctx, date, LocalTime.now(), mode, deviceLocked)
                ?: error("Cannot create the entry folder. Check the journal folder in Tools.")
            for (i in 0 until total) {
                val bmp = Cistercian.renderChunk(syms, shares, i, total)
                try {
                    val f = dir.createFile("image/png", chunkName(i, total, shares))
                        ?: error("Cannot create a file in the entry folder")
                    ctx.contentResolver.openOutputStream(f.uri)!!.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                } finally {
                    bmp.recycle()
                }
            }
            if (withSheet) {
                for (p in Sheet.plan(total, shares)) {
                    val f = dir.createFile("image/png", sheetName(p, shares)) ?: error("Cannot create the sheet file")
                    ctx.contentResolver.openOutputStream(f.uri)!!.buffered().use { out ->
                        Sheet.write(out, syms, shares, total, p) {}
                    }
                }
            }
            dir
        }
    }.also { r ->
        KeyCardLog.record(
            ctx, card, "Encoded entry",
            r.getOrNull()?.name ?: (if (fileUri != null) fileName else "text entry"),
            r.isSuccess, r.exceptionOrNull()?.message ?: ""
        )
    }

    suspend fun decode(ctx: Context, e: EntryInfo, pass: String, card: ByteArray?): Result<Decoded> =
        withContext(Dispatchers.Default) {
            runCatching {
                val files = chunkFiles(e)
                require(files.isNotEmpty()) { "This entry has no cipher images" }
                val found = ArrayList<Chunk>()
                for (f in files) found.addAll(Scan.readChunksAuto(ctx, f.uri))
                val a = Cistercian.assemble(found)
                when (e.mode) {
                    Mode.SECURE -> Cistercian.decodeMessage(a, pass, card)
                    Mode.ULTIMATE -> Cistercian.decodeUltimate(a, pass, card)
                    Mode.VISIBLE -> Decoded.Text(WordCodec.decodeVisible(a.symbols, pass))
                    Mode.PUZZLE -> Decoded.Text(Puzzle.decode(a.symbols, pass))
                }
            }
        }.also { r -> KeyCardLog.record(ctx, card, "Decoded entry", e.key, r.isSuccess, r.exceptionOrNull()?.message ?: "") }
}
