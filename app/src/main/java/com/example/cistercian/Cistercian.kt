package com.example.cistercian

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.generators.SCrypt
import org.bouncycastle.crypto.params.Argon2Parameters
import java.math.BigInteger
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class NeedCardException : Exception("This message needs its key card. Load it in the Tools tab first.")

/** One physical chunk: position (1-based), total chunks, number of shares, and its 100 symbols. */
class Chunk(val index: Int, val total: Int, val shares: Int, val symbols: IntArray)

/** Result of decoding: a text message or a recovered file. */
sealed class Decoded {
    class Text(val text: String) : Decoded()
    class File(val name: String, val data: ByteArray) : Decoded()
}

/** All chunks put back in order. shares > 1 means the symbols are n-of-n secret shares. */
class Assembled(val symbols: List<Int>, val shares: Int)

object Cistercian {
    const val COLS = 10
    const val ROWS = 10
    const val PER_PAGE = COLS * ROWS
    const val CW = 100
    const val CH = 140
    const val M = 30

    /** Chunk image: margin + header column + 10 grid columns + margin; 10 rows high. */
    const val PAGE_W = (COLS + 1) * CW + 2 * M
    const val PAGE_H = ROWS * CH + 2 * M

    /** Earlier layout (header ROW above the grid). Still readable. */
    const val LEGACY_W = COLS * CW + 2 * M
    const val LEGACY_H = 2 * M + (ROWS + 1) * CH

    /** Key card: a centred triangle, 1 symbol on the first row, 2 on the second, up to 8 rows (36 symbols). */
    const val TRI_ROWS = 8
    const val TRI_CAP = TRI_ROWS * (TRI_ROWS + 1) / 2
    const val TRI_W = TRI_ROWS * CW + 2 * M
    const val TRI_H = TRI_ROWS * CH + 2 * M

    private const val PAD = 64
    private const val ULT_PAD = 512
    private val BP = BigInteger.valueOf(ReedSolomon.P.toLong())
    private val rng = SecureRandom()

    /** Header column: [index-1, total-1, shares-1] + 7 parity symbols = 10 cells (fixes any 3 misread cells). */
    private val HDR = RsCodec(7, 3)
    /** Earlier row headers: 7 cells (4 parity) and 6 cells (no share count). */
    private val HDR3 = RsCodec(4, 3)
    private val HDR2 = RsCodec(4, 2)

    // Fill order within one 10x10 page: for each k, column k downward (rows k..9),
    // then row k rightward (columns k+1..9).
    private val ORDER: IntArray = IntArray(PER_PAGE).also { o ->
        var n = 0
        for (k in 0 until COLS) {
            for (r in k until ROWS) o[n++] = r * COLS + k
            for (c in k + 1 until COLS) o[n++] = k * COLS + c
        }
    }
    private val INV: IntArray = IntArray(PER_PAGE).also { inv ->
        for (i in 0 until PER_PAGE) inv[ORDER[i]] = i
    }

    // 0 top, 1 bottom, 2 diag (50,10)-(90,50), 3 diag (50,50)-(90,10), 4 right
    private val SEGS = arrayOf(
        intArrayOf(50, 10, 90, 10), intArrayOf(50, 50, 90, 50), intArrayOf(50, 10, 90, 50),
        intArrayOf(50, 50, 90, 10), intArrayOf(90, 10, 90, 50)
    )
    private val DIGITS = arrayOf(
        intArrayOf(), intArrayOf(0), intArrayOf(1), intArrayOf(2), intArrayOf(3),
        intArrayOf(0, 3), intArrayOf(4), intArrayOf(0, 4), intArrayOf(1, 4), intArrayOf(0, 1, 4)
    )

    private class Quad(val place: Int, val fx: Boolean, val fy: Boolean)

    private val QUADS = arrayOf(
        Quad(1, false, false), Quad(10, true, false), Quad(100, false, true), Quad(1000, true, true)
    )
    private val DIGIT_OF_MASK = IntArray(32).also { t ->
        for (d in 1..9) t[DIGITS[d].fold(0) { a, s -> a or (1 shl s) }] = d
    }

    private fun mx(x: Int, f: Boolean) = if (f) 100 - x else x
    private fun my(y: Int, f: Boolean) = if (f) 140 - y else y

    // ---------- drawing ----------
    private val paint = Paint().apply {
        color = Color.BLACK
        strokeWidth = 4f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
        isAntiAlias = true
    }
    private val fillPaint = Paint().apply {
        color = Color.BLACK
        style = Paint.Style.FILL
        isAntiAlias = false
    }

    private fun drawCell(c: Canvas, n: Int) {
        c.drawLine(50f, 10f, 50f, 130f, paint)
        for (q in QUADS) {
            val d = (n / q.place) % 10
            for (s in DIGITS[d]) {
                val g = SEGS[s]
                c.drawLine(
                    mx(g[0], q.fx).toFloat(), my(g[1], q.fy).toFloat(),
                    mx(g[2], q.fx).toFloat(), my(g[3], q.fy).toFloat(), paint
                )
            }
        }
    }

    private fun drawAtPx(c: Canvas, x: Int, y: Int, sym: Int) {
        c.save()
        c.translate(x.toFloat(), y.toFloat())
        drawCell(c, sym)
        c.restore()
    }

    private fun drawAt(c: Canvas, col: Int, row: Int, sym: Int) = drawAtPx(c, M + col * CW, M + row * CH, sym)

    /**
     * Thick corner brackets (arms 22 px long, 8 px thick) in the margin. Scan.kt finds their centres
     * to straighten photos; the centre of each bracket sits 12.2778 px from both nearest page edges.
     */
    private fun drawMarks(c: Canvas, w: Int, h: Int) {
        val ww = w.toFloat()
        val hh = h.toFloat()
        c.drawRect(4f, 4f, 26f, 12f, fillPaint); c.drawRect(4f, 4f, 12f, 26f, fillPaint)
        c.drawRect(ww - 26f, 4f, ww - 4f, 12f, fillPaint); c.drawRect(ww - 12f, 4f, ww - 4f, 26f, fillPaint)
        c.drawRect(4f, hh - 12f, 26f, hh - 4f, fillPaint); c.drawRect(4f, hh - 26f, 12f, hh - 4f, fillPaint)
        c.drawRect(ww - 26f, hh - 12f, ww - 4f, hh - 4f, fillPaint); c.drawRect(ww - 12f, hh - 26f, ww - 4f, hh - 4f, fillPaint)
    }

    fun chunkCount(symbols: List<Int>): Int = maxOf(1, (symbols.size + PER_PAGE - 1) / PER_PAGE)

    /** Draws one chunk (0-based page [p] of [total]). Streaming callers keep only one bitmap alive at a time. */
    fun renderChunk(symbols: List<Int>, shares: Int, p: Int, total: Int): Bitmap {
        val bmp = Bitmap.createBitmap(PAGE_W, PAGE_H, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        drawMarks(c, PAGE_W, PAGE_H)
        val hdr = HDR.protect(intArrayOf(p, total - 1, shares - 1))
        for (k in hdr.indices) drawAt(c, 0, k, hdr[k] + 1)
        for (i in 0 until PER_PAGE) {
            val gi = p * PER_PAGE + i
            if (gi >= symbols.size) break
            val idx = ORDER[i]
            drawAt(c, 1 + idx % COLS, idx / COLS, symbols[gi])
        }
        return bmp
    }

    /** All chunks at once. Only for small sets; messages and files use renderChunk. */
    fun renderChunks(symbols: List<Int>, shares: Int = 1): List<Bitmap> {
        val total = chunkCount(symbols)
        return (0 until total).map { renderChunk(symbols, shares, it, total) }
    }

    /** x of cell [j] in triangle row [r]: rows are centred, each row one half-cell further in than the one below. */
    private fun triX(r: Int, j: Int) = M + (TRI_ROWS - 1 - r) * CW / 2 + j * CW

    /** Key card picture: symbols laid out row by row in a centred triangle (1, 2, 3 ... symbols per row). */
    fun renderCard(symbols: List<Int>): Bitmap {
        require(symbols.size <= TRI_CAP) { "Key card has too many symbols" }
        val bmp = Bitmap.createBitmap(TRI_W, TRI_H, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        drawMarks(c, TRI_W, TRI_H)
        var i = 0
        for (r in 0 until TRI_ROWS) {
            for (j in 0..r) {
                if (i >= symbols.size) return bmp
                drawAtPx(c, triX(r, j), M + r * CH, symbols[i++])
            }
        }
        return bmp
    }

    // ---------- reading ----------
    private class Ink(val ink: BooleanArray, val w: Int, val h: Int) {
        fun hit(x: Int, y: Int): Boolean {
            for (yy in maxOf(y - 2, 0)..minOf(y + 2, h - 1))
                for (xx in maxOf(x - 2, 0)..minOf(x + 2, w - 1))
                    if (ink[yy * w + xx]) return true
            return false
        }

        fun along(x1: Int, y1: Int, x2: Int, y2: Int): Boolean {
            var n = 0
            for (k in 1..9) if (hit(x1 + (x2 - x1) * k / 10, y1 + (y2 - y1) * k / 10)) n++
            return n >= 8
        }

        fun cell(ox: Int, oy: Int): Int {
            var num = 0
            for (q in QUADS) {
                var mask = 0
                for (s in 0 until 5) {
                    val g = SEGS[s]
                    if (along(ox + mx(g[0], q.fx), oy + my(g[1], q.fy), ox + mx(g[2], q.fx), oy + my(g[3], q.fy)))
                        mask = mask or (1 shl s)
                }
                num += DIGIT_OF_MASK[mask] * q.place
            }
            return num
        }
    }

    private fun inkOf(bmp: Bitmap): Ink {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val ink = BooleanArray(w * h) {
            val p = px[it]
            val a = p ushr 24
            val r = (((p shr 16) and 255) * a + 255 * (255 - a)) / 255
            val g = (((p shr 8) and 255) * a + 255 * (255 - a)) / 255
            val b = ((p and 255) * a + 255 * (255 - a)) / 255
            (299 * r + 587 * g + 114 * b) / 1000 < 128
        }
        return Ink(ink, w, h)
    }

    /** Corrects and validates a header. Blank cells are never valid, which rejects empty pages. */
    private fun decodeHeader(raw: IntArray, cells: Int, rs: RsCodec, maxBlank: Int): IntArray? {
        if ((0 until cells).count { raw[it] == 0 } > maxBlank) return null
        val v = try {
            rs.recover(IntArray(cells) { (raw[it] - 1).coerceIn(0, ReedSolomon.P - 1) })
        } catch (e: Exception) {
            return null
        }
        val idx = v[0] + 1
        val total = v[1] + 1
        val shares = if (v.size > 2) v[2] + 1 else 1
        if (idx !in 1..total || shares < 1 || total % shares != 0) return null
        return intArrayOf(idx, total, shares)
    }

    private const val HEADER_ERROR = "Could not read a chunk header. Is the image complete and clear?"

    /** Current layout: header column at the left of the page. */
    private fun readHeaderColumn(ink: Ink, oy0: Int): IntArray {
        val raw = IntArray(ROWS) { ink.cell(M, oy0 + M + it * CH) }
        return decodeHeader(raw, ROWS, HDR, 3) ?: throw IllegalArgumentException(HEADER_ERROR)
    }

    /** Earlier layout: header row above the grid. */
    private fun readHeaderRow(ink: Ink, oy0: Int): IntArray {
        val raw = IntArray(7) { ink.cell(M + it * CW, oy0 + M) }
        return decodeHeader(raw, 7, HDR3, 2) ?: decodeHeader(raw, 6, HDR2, 2)
            ?: throw IllegalArgumentException(HEADER_ERROR)
    }

    /** Triangular key card. It has no header, so the error correction itself confirms the picture is right way up. */
    private fun readCard(ink: Ink): List<Chunk> {
        val syms = IntArray(TRI_CAP)
        var i = 0
        for (r in 0 until TRI_ROWS) for (j in 0..r) syms[i++] = ink.cell(triX(r, j), M + r * CH)
        decodeCard(syms.toList())
        return listOf(Chunk(1, 1, 1, syms))
    }

    /** Reads every chunk found in one image (a single chunk, or several stacked vertically). */
    fun readChunks(bmp: Bitmap): List<Chunk> {
        val ink = inkOf(bmp)
        val w = bmp.width
        val h = bmp.height
        if (w == TRI_W && h == TRI_H) return readCard(ink)
        if (w == PAGE_W && h > 0 && h % PAGE_H == 0) {
            return (0 until h / PAGE_H).map { j ->
                val oy0 = j * PAGE_H
                val hd = readHeaderColumn(ink, oy0)
                val syms = IntArray(PER_PAGE)
                for (r in 0 until ROWS) for (c in 0 until COLS)
                    syms[INV[r * COLS + c]] = ink.cell(M + (1 + c) * CW, oy0 + M + r * CH)
                Chunk(hd[0], hd[1], hd[2], syms)
            }
        }
        if (w == LEGACY_W && h > 0 && h % LEGACY_H == 0) {
            return (0 until h / LEGACY_H).map { j ->
                val oy0 = j * LEGACY_H
                val hd = readHeaderRow(ink, oy0)
                val syms = IntArray(PER_PAGE)
                for (r in 0 until ROWS) for (c in 0 until COLS)
                    syms[INV[r * COLS + c]] = ink.cell(M + c * CW, oy0 + M + (1 + r) * CH)
                Chunk(hd[0], hd[1], hd[2], syms)
            }
        }
        // Oldest layout (no headers): grids stacked with one shared margin.
        if (w == LEGACY_W && h > 2 * M && (h - 2 * M) % (ROWS * CH) == 0) {
            val pages = (h - 2 * M) / (ROWS * CH)
            val out = IntArray(pages * PER_PAGE)
            for (row in 0 until pages * ROWS) for (col in 0 until COLS) {
                val page = row / ROWS
                out[page * PER_PAGE + INV[(row % ROWS) * COLS + col]] = ink.cell(M + col * CW, M + row * CH)
            }
            val list = out.toMutableList()
            while (list.isNotEmpty() && list.last() == 0) list.removeAt(list.size - 1)
            return listOf(Chunk(1, 1, 1, list.toIntArray()))
        }
        throw IllegalArgumentException("Unrecognised image size. Use the original PNG files or a clear photo of a whole chunk.")
    }

    /** Puts chunks in order (any scan order works) and requires every chunk to be present. */
    fun assemble(chunks: List<Chunk>): Assembled {
        require(chunks.isNotEmpty()) { "No images selected" }
        val total = chunks[0].total
        val shares = chunks[0].shares
        require(chunks.all { it.total == total && it.shares == shares }) {
            "These images belong to different messages (chunk totals differ)"
        }
        val byIdx = HashMap<Int, Chunk>()
        for (c in chunks) byIdx.putIfAbsent(c.index, c)
        val missing = (1..total).filter { it !in byIdx }
        require(missing.isEmpty()) {
            "Missing chunk(s) ${missing.joinToString(", ")} of $total. Add the remaining images."
        }
        val out = ArrayList<Int>()
        for (i in 1..total) out.addAll(byIdx[i]!!.symbols.toList())
        if (shares == 1) while (out.isNotEmpty() && out.last() == 0) out.removeAt(out.size - 1)
        return Assembled(out, shares)
    }

    fun readSymbols(bmp: Bitmap): List<Int> = assemble(readChunks(bmp)).symbols

    // ---------- symbols <-> bytes ----------
    private fun digitsOf(blob: ByteArray): IntArray {
        var n = BigInteger(1, blob)
        val d = ArrayList<Int>()
        while (n.signum() > 0) {
            val qr = n.divideAndRemainder(BP)
            d.add(qr[1].toInt())
            n = qr[0]
        }
        d.reverse()
        return d.toIntArray()
    }

    private fun toSymbols(blob: ByteArray, rs: RsCodec): List<Int> =
        rs.protect(digitsOf(blob)).map { it + 1 }

    private fun fromSymbols(syms: List<Int>, rs: RsCodec): ByteArray {
        val v = rs.recover(IntArray(syms.size) { (syms[it] - 1).coerceIn(0, ReedSolomon.P - 1) })
        var n = BigInteger.ZERO
        for (x in v) n = n.multiply(BP).add(BigInteger.valueOf(x.toLong()))
        val b = n.toByteArray()
        check(b[0].toInt() == 1) { "bad header" }
        return b.copyOfRange(1, b.size)
    }

    // ---------- n-of-n secret sharing (each share alone is uniformly random) ----------
    /** Splits the encrypted digits into [shares] additive shares mod 9973; all are needed to rebuild. */
    private fun makeShares(syms: List<Int>, shares: Int, rs: RsCodec): List<Int> {
        if (shares <= 1) return syms
        val digits = rs.recover(IntArray(syms.size) { syms[it] - 1 })
        val last = digits.copyOf()
        val parts = ArrayList<IntArray>()
        for (s in 0 until shares - 1) {
            val r = IntArray(digits.size) { rng.nextInt(ReedSolomon.P) }
            for (i in last.indices) last[i] = Math.floorMod(last[i] - r[i], ReedSolomon.P)
            parts.add(r)
        }
        parts.add(last)
        return parts.flatMap { part -> rs.protect(part).map { it + 1 } }
    }

    private fun unshare(syms: List<Int>, shares: Int, rs: RsCodec): List<Int> {
        if (shares <= 1) return syms
        require(syms.size % shares == 0) { "Damaged chunk set" }
        val per = syms.size / shares
        var acc = IntArray(0)
        for (s in 0 until shares) {
            val part = rs.recover(IntArray(per) { (syms[s * per + it] - 1).coerceIn(0, ReedSolomon.P - 1) })
            if (s == 0) acc = IntArray(part.size)
            require(part.size == acc.size) { "Damaged chunk set" }
            for (i in part.indices) acc[i] = (acc[i] + part[i]) % ReedSolomon.P
        }
        return rs.protect(acc).map { it + 1 }
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(key, "HmacSHA256"))
        return m.doFinal(data)
    }

    private fun tooBig(file: Boolean, size: Int) =
        if (file) "File too large: after compression it is $size bytes; the limit is 65,535 bytes" else "Message too long"

    // =====================================================================
    // SECURE mode: packed bytes -> AES-256-GCM (scrypt key, optionally mixed with a key card)
    // -> base 9973 -> RS(16) -> full chunks.
    // Authenticated type tag (AAD): 1 = text, 4 = file, 2 = text + key card, 5 = file + key card.
    // =====================================================================
    private fun key(pass: String, salt: ByteArray): ByteArray =
        SCrypt.generate(pass.toByteArray(Charsets.UTF_8), salt, 1 shl 17, 8, 1, 32)

    /** Mixes the key card into the passphrase key. Only used when a card is required. */
    private fun mixCard(baseKey: ByteArray, card: ByteArray): ByteArray =
        hmac(card, baseKey + "cistercian-secure-v1 key card".toByteArray(Charsets.UTF_8))

    private fun secureSeal(pass: String, t: ByteArray, card: ByteArray?, file: Boolean, shares: Int): List<Int> {
        require(t.size <= 65535) { tooBig(file, t.size) }
        val tag = (if (file) 4 else 1) + (if (card != null) 1 else 0)
        val aad = byteArrayOf(tag.toByte())
        val salt = ByteArray(16).also { rng.nextBytes(it) }
        val base0 = key(pass, salt)
        val k = if (card != null) mixCard(base0, card) else base0
        val len = 2 + t.size
        val base = len + (PAD - len % PAD) % PAD
        for (extra in 0 until 600) {
            val p = ByteArray(base + extra)
            p[0] = (t.size shr 8).toByte()
            p[1] = t.size.toByte()
            System.arraycopy(t, 0, p, 2, t.size)
            val fill = ByteArray(p.size - len).also { rng.nextBytes(it) }
            System.arraycopy(fill, 0, p, len, fill.size)
            val nonce = ByteArray(12).also { rng.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(k, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(aad)
            val syms = toSymbols(byteArrayOf(1) + salt + nonce + cipher.doFinal(p), ReedSolomon.STD)
            if (syms.size % PER_PAGE == 0) return makeShares(syms, shares, ReedSolomon.STD)
        }
        throw IllegalStateException("Could not align padding to the grid")
    }

    fun encodeMessage(pass: String, text: String, card: ByteArray? = null, shares: Int = 1): List<Int> =
        secureSeal(pass, WordCodec.pack(WordCodec.tokenize(text)), card, false, shares)

    fun encodeFile(pass: String, name: String, data: ByteArray, card: ByteArray? = null, shares: Int = 1): List<Int> =
        secureSeal(pass, FileCodec.build(name, data), card, true, shares)

    fun decodeMessage(a: Assembled, pass: String, card: ByteArray? = null): Decoded {
        val symbols = unshare(a.symbols, a.shares, ReedSolomon.STD)
        val keys = HashMap<List<Byte>, ByteArray>()
        for (extra in 0..9) {
            try {
                val blob = fromSymbols(symbols + List(extra) { 1 }, ReedSolomon.STD)
                if (blob.size < 28 + 16 + 2) continue
                val salt = blob.copyOfRange(0, 16)
                val nonce = blob.copyOfRange(16, 28)
                val baseKey = keys.getOrPut(salt.toList()) { key(pass, salt) }
                val cardKey = if (card != null) mixCard(baseKey, card) else null
                for (kind in intArrayOf(1, 4, 2, 5)) {
                    val k = (if (kind == 2 || kind == 5) cardKey else baseKey) ?: continue
                    val p: ByteArray = (try {
                        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(k, "AES"), GCMParameterSpec(128, nonce))
                        cipher.updateAAD(byteArrayOf(kind.toByte()))
                        cipher.doFinal(blob, 28, blob.size - 28)
                    } catch (e: Exception) {
                        null
                    }) ?: continue
                    val n = ((p[0].toInt() and 255) shl 8) or (p[1].toInt() and 255)
                    val body = p.copyOfRange(2, 2 + n)
                    return if (kind == 4 || kind == 5) FileCodec.parse(body)
                    else Decoded.Text(WordCodec.detokenize(WordCodec.unpack(body)))
                }
            } catch (e: Exception) {
                // try next trailing-length guess
            }
        }
        throw IllegalArgumentException(
            "Could not decode: wrong passphrase or damaged image. " +
                if (card == null) "If a key card was required, load it in the Tools tab first." else "Check that this is the right key card."
        )
    }

    // =====================================================================
    // ULTIMATE mode: Argon2id (128 MiB, 3 passes) + optional key card via HKDF,
    // AES-256-GCM, 512-byte padding buckets, RS(32), full chunks.
    // Header (authenticated as AAD): [version=2][flags: bit0 = key card required, bit1 = file]
    // =====================================================================
    private fun argon2id(pass: String, salt: ByteArray): ByteArray {
        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withIterations(3)
            .withMemoryAsKB(131072)
            .withParallelism(1)
            .withSalt(salt)
            .build()
        val gen = Argon2BytesGenerator()
        gen.init(params)
        val out = ByteArray(32)
        gen.generateBytes(pass.toByteArray(Charsets.UTF_8), out)
        return out
    }

    private fun ultimateKey(pass: String, salt: ByteArray, card: ByteArray?): ByteArray {
        val ikm = argon2id(pass, salt)
        val prk = hmac(card ?: ByteArray(32), ikm)
        return hmac(prk, "cistercian-ultimate-v1 aes-256-gcm".toByteArray(Charsets.UTF_8) + byteArrayOf(1))
    }

    private fun ultimateSeal(pass: String, t: ByteArray, card: ByteArray?, file: Boolean, shares: Int): List<Int> {
        require(t.size <= 65535) { tooBig(file, t.size) }
        val salt = ByteArray(16).also { rng.nextBytes(it) }
        val k = ultimateKey(pass, salt, card)
        val flags = (if (card != null) 1 else 0) or (if (file) 2 else 0)
        val header = byteArrayOf(2, flags.toByte())
        val len = 2 + t.size
        val base = len + (ULT_PAD - len % ULT_PAD) % ULT_PAD
        for (extra in 0 until 4000) {
            val p = ByteArray(base + extra)
            p[0] = (t.size shr 8).toByte()
            p[1] = t.size.toByte()
            System.arraycopy(t, 0, p, 2, t.size)
            val fill = ByteArray(p.size - len).also { rng.nextBytes(it) }
            System.arraycopy(fill, 0, p, len, fill.size)
            val nonce = ByteArray(12).also { rng.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(k, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(header)
            val syms = toSymbols(byteArrayOf(1) + header + salt + nonce + cipher.doFinal(p), ReedSolomon.STRONG)
            if (syms.size % PER_PAGE == 0) return makeShares(syms, shares, ReedSolomon.STRONG)
        }
        throw IllegalStateException("Could not align padding to the grid")
    }

    fun encodeUltimate(pass: String, text: String, card: ByteArray?, shares: Int = 1): List<Int> =
        ultimateSeal(pass, WordCodec.pack(WordCodec.tokenize(text)), card, false, shares)

    fun encodeUltimateFile(pass: String, name: String, data: ByteArray, card: ByteArray?, shares: Int = 1): List<Int> =
        ultimateSeal(pass, FileCodec.build(name, data), card, true, shares)

    fun decodeUltimate(a: Assembled, pass: String, card: ByteArray?): Decoded {
        val symbols = unshare(a.symbols, a.shares, ReedSolomon.STRONG)
        val keys = HashMap<List<Byte>, ByteArray>()
        for (extra in 0..9) {
            try {
                val blob = fromSymbols(symbols + List(extra) { 1 }, ReedSolomon.STRONG)
                if (blob.size < 2 + 16 + 12 + 16 + 2 || blob[0].toInt() != 2) continue
                val flags = blob[1].toInt()
                val needCard = (flags and 1) != 0
                val isFile = (flags and 2) != 0
                if (needCard && card == null) throw NeedCardException()
                val salt = blob.copyOfRange(2, 18)
                val nonce = blob.copyOfRange(18, 30)
                val k = keys.getOrPut(salt.toList()) { ultimateKey(pass, salt, if (needCard) card else null) }
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(k, "AES"), GCMParameterSpec(128, nonce))
                cipher.updateAAD(blob, 0, 2)
                val p = cipher.doFinal(blob, 30, blob.size - 30)
                val n = ((p[0].toInt() and 255) shl 8) or (p[1].toInt() and 255)
                val body = p.copyOfRange(2, 2 + n)
                return if (isFile) FileCodec.parse(body)
                else Decoded.Text(WordCodec.detokenize(WordCodec.unpack(body)))
            } catch (e: NeedCardException) {
                throw e
            } catch (e: Exception) {
                // try next trailing-length guess
            }
        }
        throw IllegalArgumentException("Could not decode: wrong passphrase, missing/wrong key card, or damaged image")
    }

    // =====================================================================
    // KEY CARD: a random 256-bit key drawn as symbols (RS(16)) in a triangle, kept in memory only.
    // =====================================================================
    fun newCardKey(): ByteArray = ByteArray(32).also { rng.nextBytes(it) }

    fun encodeCard(key: ByteArray): List<Int> = toSymbols(byteArrayOf(1) + key, ReedSolomon.STD)

    fun decodeCard(symbols: List<Int>): ByteArray {
        for (extra in 0..3) {
            try {
                val k = fromSymbols(symbols + List(extra) { 1 }, ReedSolomon.STD)
                if (k.size == 32) return k
            } catch (e: Exception) {
                // try next guess
            }
        }
        throw IllegalArgumentException("Could not read key card image")
    }
}
