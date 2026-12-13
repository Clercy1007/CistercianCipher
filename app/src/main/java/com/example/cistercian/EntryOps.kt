package com.example.cistercian

import android.content.Context
import android.graphics.Bitmap
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime

/** Saving, reading and deleting entries in the chosen journal folder. */
object EntryOps {
    /** Chunk pictures of an entry in order; falls back to the sheet picture(s) if there are no single chunks. */
    fun chunkFiles(e: EntryInfo): List<DocumentFile> {
        val pngs = e.folder.listFiles()
            .filter { it.isFile && (it.name ?: "").endsWith(".png") }
            .sortedBy { it.name }
        val chunks = pngs.filter { !(it.name ?: "").contains("sheet") }
        return chunks.ifEmpty { pngs }
    }

    suspend fun delete(e: EntryInfo): Boolean = withContext(Dispatchers.IO) { e.folder.delete() }

    suspend fun save(
        ctx: Context,
        date: LocalDate,
        mode: Mode,
        text: String,
        pass: String,
        card: ByteArray?,
        withSheet: Boolean
    ): Result<String> = withContext(Dispatchers.Default) {
        runCatching {
            val syms = when (mode) {
                Mode.SECURE -> Cistercian.encodeMessage(pass, text, card, 1)
                Mode.ULTIMATE -> Cistercian.encodeUltimate(pass, text, card, 1)
                Mode.VISIBLE -> WordCodec.encodeVisible(text, pass)
                Mode.PUZZLE -> Puzzle.encode(text, pass)
            }
            val total = Cistercian.chunkCount(syms)
            val dir = JournalStore.newEntryDir(ctx, date, LocalTime.now(), mode)
                ?: error("Cannot create the entry folder. Check the journal folder in Tools.")
            val width = maxOf(2, total.toString().length)
            for (i in 0 until total) {
                val bmp = Cistercian.renderChunk(syms, 1, i, total)
                try {
                    val name = "chunk_${(i + 1).toString().padStart(width, '0')}_of_${total.toString().padStart(width, '0')}.png"
                    val f = dir.createFile("image/png", name) ?: error("Cannot create a file in the entry folder")
                    ctx.contentResolver.openOutputStream(f.uri)!!.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                } finally {
                    bmp.recycle()
                }
            }
            if (withSheet) {
                val plans = Sheet.plan(total, 1)
                for ((k, p) in plans.withIndex()) {
                    val nm = "sheet" + (if (plans.size > 1) "_${k + 1}_of_${plans.size}" else "") + ".png"
                    val f = dir.createFile("image/png", nm) ?: error("Cannot create the sheet file")
                    ctx.contentResolver.openOutputStream(f.uri)!!.buffered().use { out ->
                        Sheet.write(out, syms, 1, total, p) {}
                    }
                }
            }
            "Saved $total chunk(s)" + (if (withSheet) " and a printable sheet" else "")
        }
    }

    suspend fun decode(ctx: Context, e: EntryInfo, pass: String, card: ByteArray?): Result<String> =
        withContext(Dispatchers.Default) {
            runCatching {
                val files = chunkFiles(e)
                require(files.isNotEmpty()) { "This entry has no chunk images" }
                val found = ArrayList<Chunk>()
                for (f in files) found.addAll(Scan.readChunksAuto(ctx, f.uri))
                val a = Cistercian.assemble(found)
                val d = when (e.mode) {
                    Mode.SECURE -> Cistercian.decodeMessage(a, pass, card)
                    Mode.ULTIMATE -> Cistercian.decodeUltimate(a, pass, card)
                    Mode.VISIBLE -> Decoded.Text(WordCodec.decodeVisible(a.symbols, pass))
                    Mode.PUZZLE -> Decoded.Text(Puzzle.decode(a.symbols, pass))
                }
                when (d) {
                    is Decoded.Text -> d.text
                    is Decoded.File -> "(This entry holds a file named ${d.name}, not text.)"
                }
            }
        }
}
