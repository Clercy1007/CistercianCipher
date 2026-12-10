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

object Cistercian {
    const val COLS = 10
    const val ROWS = 10
    const val PER_PAGE = COLS * ROWS
    const val CW = 100
    const val CH = 140
    const val M = 30
    private const val PAD = 64
    private const val ULT_PAD = 512
    private val BP = BigInteger.valueOf(ReedSolomon.P.toLong())
    private val rng = SecureRandom()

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

    /** Corner brackets in the margin: reserved for future camera scanning (alignment / deskew). */
    private fun drawMarks(c: Canvas, w: Int, h: Int) {
        val s = 20f
        val o = 8f
        val ww = w.toFloat()
        val hh = h.toFloat()
        c.drawLine(o, o, o + s, o, paint); c.drawLine(o, o, o, o + s, paint)
        c.drawLine(ww - o, o, ww - o - s, o, paint); c.drawLine(ww - o, o, ww - o, o + s, paint)
        c.drawLine(o, hh - o, o + s, hh - o, paint); c.drawLine(o, hh - o, o, hh - o - s, paint)
        c.drawLine(ww - o, hh - o, ww - o - s, hh - o, paint); c.drawLine(ww - o, hh - o, ww - o, hh - o - s, paint)
    }

    fun render(symbols: List<Int>): Bitmap {
        val pages = (symbols.size + PER_PAGE - 1) / PER_PAGE
        val totalRows = pages * ROWS
        val w = COLS * CW + 2 * M
        val h = totalRows * CH + 2 * M
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        drawMarks(c, w, h)
        for ((i, s) in symbols.withIndex()) {
            val page = i / PER_PAGE
            val idx = ORDER[i % PER_PAGE]
            val row = page * ROWS + idx / COLS
            val col = idx % COLS
            c.save()
            c.translate((M + col * CW).toFloat(), (M + row * CH).toFloat())
            drawCell(c, s)
            c.restore()
        }
        return bmp
    }

    // ---------- reading ----------
    fun readSymbols(bmp: Bitmap): List<Int> {
        require(bmp.width == COLS * CW + 2 * M) {
            "Image width must be ${COLS * CW + 2 * M}px (use the original PNG)"
        }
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

        val totalRows = (h - 2 * M) / CH
        val pages = totalRows / ROWS
        require(pages >= 1) { "Image is too small" }
        val out = IntArray(pages * PER_PAGE)
        for (row in 0 until pages * ROWS) {
            for (col in 0 until COLS) {
                val ox = M + col * CW
                val oy = M + row * CH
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
                val page = row / ROWS
                val idx = (row % ROWS) * COLS + col
                out[page * PER_PAGE + INV[idx]] = num
            }
        }
        val list = out.toMutableList()
        while (list.isNotEmpty() && list.last() == 0) list.removeAt(list.size - 1)
        return list
    }

    // ---------- symbols <-> bytes ----------
    private fun toSymbols(blob: ByteArray, rs: RsCodec): List<Int> {
        var n = BigInteger(1, blob)
        val d = ArrayList<Int>()
        while (n.signum() > 0) {
            val qr = n.divideAndRemainder(BP)
            d.add(qr[1].toInt())
            n = qr[0]
        }
        d.reverse()
        return rs.protect(d.toIntArray()).map { it + 1 }
    }

    private fun fromSymbols(syms: List<Int>, rs: RsCodec): ByteArray {
        val v = rs.recover(IntArray(syms.size) { (syms[it] - 1).coerceIn(0, ReedSolomon.P - 1) })
        var n = BigInteger.ZERO
        for (x in v) n = n.multiply(BP).add(BigInteger.valueOf(x.toLong()))
        val b = n.toByteArray()
        check(b[0].toInt() == 1) { "bad header" }
        return b.copyOfRange(1, b.size)
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(key, "HmacSHA256"))
        return m.doFinal(data)
    }

    // =====================================================================
    // SECURE mode: words/bytes -> packed -> AES-256-GCM (scrypt key) -> base 9973 -> RS(16) -> full pages
    // =====================================================================
    private fun key(pass: String, salt: ByteArray): ByteArray =
        SCrypt.generate(pass.toByteArray(Charsets.UTF_8), salt, 1 shl 17, 8, 1, 32)

    private val AAD = byteArrayOf(1)

    fun encodeMessage(pass: String, text: String): List<Int> {
        val t = WordCodec.pack(WordCodec.tokenize(text))
        require(t.size <= 65535) { "Message too long" }
        val salt = ByteArray(16).also { rng.nextBytes(it) }
        val k = key(pass, salt)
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
            cipher.updateAAD(AAD)
            val syms = toSymbols(byteArrayOf(1) + salt + nonce + cipher.doFinal(p), ReedSolomon.STD)
            if (syms.size % PER_PAGE == 0) return syms
        }
        throw IllegalStateException("Could not align padding to the grid")
    }

    fun decodeMessage(symbols: List<Int>, pass: String): String {
        val keys = HashMap<List<Byte>, ByteArray>()
        for (extra in 0..9) {
            try {
                val blob = fromSymbols(symbols + List(extra) { 1 }, ReedSolomon.STD)
                if (blob.size < 28 + 16 + 2) continue
                val salt = blob.copyOfRange(0, 16)
                val nonce = blob.copyOfRange(16, 28)
                val k = keys.getOrPut(salt.toList()) { key(pass, salt) }
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(k, "AES"), GCMParameterSpec(128, nonce))
                cipher.updateAAD(AAD)
                val p = cipher.doFinal(blob, 28, blob.size - 28)
                val n = ((p[0].toInt() and 255) shl 8) or (p[1].toInt() and 255)
                return WordCodec.detokenize(WordCodec.unpack(p.copyOfRange(2, 2 + n)))
            } catch (e: Exception) {
                // try next trailing-length guess
            }
        }
        throw IllegalArgumentException("Could not decode: wrong passphrase or damaged image")
    }

    // =====================================================================
    // ULTIMATE mode: Argon2id (128 MiB, 3 passes) + optional key card via HKDF,
    // AES-256-GCM, 512-byte padding buckets, RS(32), full pages.
    // Header (authenticated as AAD): [version=2][flags: 1 = key card required]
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

    fun encodeUltimate(pass: String, text: String, card: ByteArray?): List<Int> {
        val t = WordCodec.pack(WordCodec.tokenize(text))
        require(t.size <= 65535) { "Message too long" }
        val salt = ByteArray(16).also { rng.nextBytes(it) }
        val k = ultimateKey(pass, salt, card)
        val header = byteArrayOf(2, (if (card != null) 1 else 0).toByte())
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
            if (syms.size % PER_PAGE == 0) return syms
        }
        throw IllegalStateException("Could not align padding to the grid")
    }

    fun decodeUltimate(symbols: List<Int>, pass: String, card: ByteArray?): String {
        val keys = HashMap<List<Byte>, ByteArray>()
        for (extra in 0..9) {
            try {
                val blob = fromSymbols(symbols + List(extra) { 1 }, ReedSolomon.STRONG)
                if (blob.size < 2 + 16 + 12 + 16 + 2 || blob[0].toInt() != 2) continue
                val needCard = blob[1].toInt() == 1
                if (needCard && card == null) throw NeedCardException()
                val salt = blob.copyOfRange(2, 18)
                val nonce = blob.copyOfRange(18, 30)
                val k = keys.getOrPut(salt.toList()) { ultimateKey(pass, salt, if (needCard) card else null) }
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(k, "AES"), GCMParameterSpec(128, nonce))
                cipher.updateAAD(blob, 0, 2)
                val p = cipher.doFinal(blob, 30, blob.size - 30)
                val n = ((p[0].toInt() and 255) shl 8) or (p[1].toInt() and 255)
                return WordCodec.detokenize(WordCodec.unpack(p.copyOfRange(2, 2 + n)))
            } catch (e: NeedCardException) {
                throw e
            } catch (e: Exception) {
                // try next trailing-length guess
            }
        }
        throw IllegalArgumentException("Could not decode: wrong passphrase, missing/wrong key card, or damaged image")
    }

    // =====================================================================
    // KEY CARD: a random 256-bit key drawn as symbols (RS(16)), kept in memory only.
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
