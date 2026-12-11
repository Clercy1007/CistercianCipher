package com.example.cistercian

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max

/**
 * Combines chunk pictures into one PNG "sheet": a near-square grid of chunks, written strip by strip
 * so only one row of chunks is ever in memory. Sheets are plain 8-bit greyscale PNGs.
 */
object Sheet {
    /** Most chunks on one sheet. Longer sets are split into several near-square sheets. */
    const val MAX_TILES = 25

    class SheetPlan(
        val share: Int,
        val sheetInShare: Int,
        val sheetsInShare: Int,
        val indices: List<Int>,
        val cols: Int,
        val rows: Int
    )

    /** Grid (cols, rows) whose picture is closest to square for [n] chunks, avoiding empty cells where possible. */
    fun layout(n: Int): Pair<Int, Int> {
        val pw = Cistercian.PAGE_W.toDouble()
        val ph = Cistercian.PAGE_H.toDouble()
        var bestCols = 1
        var bestRows = n
        var bestScore = Double.MAX_VALUE
        for (cols in 1..n) {
            val rows = (n + cols - 1) / cols
            val score = abs(ln((cols * pw) / (rows * ph))) + 0.15 * (cols * rows - n) / n
            if (score < bestScore) {
                bestScore = score
                bestCols = cols
                bestRows = rows
            }
        }
        return Pair(bestCols, bestRows)
    }

    /** One sheet per share (if shares are on), split further when a share has more than MAX_TILES chunks. */
    fun plan(total: Int, shares: Int): List<SheetPlan> {
        val per = max(1, total / shares)
        val plans = ArrayList<SheetPlan>()
        for (s in 0 until shares) {
            val base = s * per
            val k = (per + MAX_TILES - 1) / MAX_TILES
            var start = 0
            for (j in 0 until k) {
                val remainingSheets = k - j
                val size = (per - start + remainingSheets - 1) / remainingSheets
                val idx = (0 until size).map { base + start + it }
                val (c, r) = layout(size)
                plans.add(SheetPlan(s, j, k, idx, c, r))
                start += size
            }
        }
        return plans
    }

    /** Renders and writes one sheet to [out]. [onTile] is called after each chunk is drawn. */
    fun write(out: OutputStream, symbols: List<Int>, shares: Int, total: Int, plan: SheetPlan, onTile: () -> Unit) {
        val pw = Cistercian.PAGE_W
        val ph = Cistercian.PAGE_H
        val w = plan.cols * pw
        val h = plan.rows * ph
        val png = PngGrayWriter(out, w, h)
        val row = ByteArray(1 + w)
        val px = IntArray(pw * ph)
        for (r in 0 until plan.rows) {
            val tiles = Array(plan.cols) { ByteArray(pw * ph).also { t -> java.util.Arrays.fill(t, 255.toByte()) } }
            for (c in 0 until plan.cols) {
                val i = r * plan.cols + c
                if (i >= plan.indices.size) continue
                val bmp = Cistercian.renderChunk(symbols, shares, plan.indices[i], total)
                bmp.getPixels(px, 0, pw, 0, 0, pw, ph)
                bmp.recycle()
                val g = tiles[c]
                for (k in px.indices) {
                    val p = px[k]
                    g[k] = ((299 * ((p shr 16) and 255) + 587 * ((p shr 8) and 255) + 114 * (p and 255)) / 1000).toByte()
                }
                onTile()
            }
            for (y in 0 until ph) {
                for (c in 0 until plan.cols) System.arraycopy(tiles[c], y * pw, row, 1 + c * pw, pw)
                png.addRow(row, row.size)
            }
        }
        png.finish()
    }

    /** Minimal streaming PNG writer: 8-bit greyscale, no interlacing, filter type 0 on every row. */
    class PngGrayWriter(private val out: OutputStream, private val width: Int, private val height: Int) {
        private val deflater = Deflater(6)
        private val buf = ByteArray(65536)
        private val pending = ByteArrayOutputStream()
        private val idat = byteArrayOf(0x49, 0x44, 0x41, 0x54)

        init {
            out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
            val hdr = ByteArrayOutputStream()
            writeInt(hdr, width)
            writeInt(hdr, height)
            hdr.write(8)
            hdr.write(0)
            hdr.write(0)
            hdr.write(0)
            hdr.write(0)
            val h = hdr.toByteArray()
            writeChunk(byteArrayOf(0x49, 0x48, 0x44, 0x52), h, h.size)
        }

        /** [row] must start with the filter byte 0, then [width] grey values. */
        fun addRow(row: ByteArray, len: Int) {
            deflater.setInput(row, 0, len)
            while (!deflater.needsInput()) {
                val n = deflater.deflate(buf)
                if (n > 0) collect(n)
            }
        }

        fun finish() {
            deflater.finish()
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n > 0) collect(n)
            }
            deflater.end()
            flushPending()
            writeChunk(byteArrayOf(0x49, 0x45, 0x4E, 0x44), ByteArray(0), 0)
            out.flush()
        }

        private fun collect(n: Int) {
            pending.write(buf, 0, n)
            if (pending.size() >= 65536) flushPending()
        }

        private fun flushPending() {
            if (pending.size() == 0) return
            val data = pending.toByteArray()
            pending.reset()
            writeChunk(idat, data, data.size)
        }

        private fun writeChunk(type: ByteArray, data: ByteArray, len: Int) {
            val crc = CRC32()
            crc.update(type)
            crc.update(data, 0, len)
            writeInt(out, len)
            out.write(type)
            out.write(data, 0, len)
            writeInt(out, crc.value.toInt())
        }

        private fun writeInt(o: OutputStream, v: Int) {
            o.write(v ushr 24)
            o.write(v ushr 16)
            o.write(v ushr 8)
            o.write(v)
        }
    }
}
