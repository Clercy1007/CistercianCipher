package com.example.cistercian

import org.bouncycastle.crypto.generators.SCrypt
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Puzzle mode: a homophonic character cipher. Every byte of the text owns a pool of symbols, sized in
 * proportion to how common that byte is in English text, so every symbol shows up about equally often.
 * Each time a byte is written, one symbol is picked at random from its pool. The passphrase (optional)
 * shuffles which symbols belong to which pool; with no passphrase the shuffle is still per-message random
 * but anyone with the app can undo it. This is a puzzle, not encryption: there is no integrity check.
 * Error correction (RS) is applied so printed or photographed chunks stay readable.
 */
object Puzzle {
    /** Symbol values 0..P-1, the alphabet the error correction works in. */
    private val N = ReedSolomon.P
    private const val END = 0xFF            // never occurs in valid UTF-8, so it can mark the end of the text
    private const val SALT_SYMS = 4
    const val MAX_BYTES = 20000
    private val rng = SecureRandom()

    private val WEIGHTS: IntArray = buildWeights()

    private fun buildWeights(): IntArray {
        val w = IntArray(256) { 2 }
        for (c in 32..126) w[c] = 5
        w[' '.code] = 1800
        val letters = "etaoinshrdlcumwfgypbvkjxqz"
        val freq = intArrayOf(
            889, 637, 574, 525, 490, 469, 441, 427, 420, 301, 280, 196, 196,
            168, 168, 154, 140, 140, 133, 105, 70, 56, 11, 11, 7, 5
        )
        for (i in letters.indices) {
            w[letters[i].code] = freq[i]
            w[letters[i].uppercaseChar().code] = maxOf(3, freq[i] / 25)
        }
        for (c in '0'..'9') w[c.code] = 20
        val punct = mapOf(
            ',' to 100, '.' to 100, '\'' to 40, '"' to 30, '-' to 30, '?' to 15, '!' to 15,
            ':' to 10, ';' to 10, '(' to 10, ')' to 10, '\n' to 50, '\t' to 5, '\r' to 5
        )
        for ((c, v) in punct) w[c.code] = v
        return w
    }

    /** Pool size per byte: 2 symbols each, the rest shared out by weight (largest remainder, ties by byte). */
    private fun poolSizes(): IntArray {
        val total = WEIGHTS.sum().toLong()
        val spare = N - 2 * 256
        val extra = IntArray(256)
        val rem = LongArray(256)
        var used = 0
        for (b in 0 until 256) {
            val prod = spare.toLong() * WEIGHTS[b]
            extra[b] = (prod / total).toInt()
            rem[b] = prod % total
            used += extra[b]
        }
        val order = (0 until 256).sortedWith(compareByDescending<Int> { rem[it] }.thenBy { it })
        var left = spare - used
        for (b in order) {
            if (left == 0) break
            extra[b]++
            left--
        }
        return IntArray(256) { 2 + extra[it] }
    }

    private val SIZES: IntArray = poolSizes()

    /** Deterministic random stream from a key: HMAC-SHA256 in counter mode. */
    private class Drbg(key: ByteArray) {
        private val mac = Mac.getInstance("HmacSHA256").also { it.init(SecretKeySpec(key, "HmacSHA256")) }
        private var counter = 0L
        private var block = ByteArray(0)
        private var pos = 0

        private fun nextWord(): Long {
            if (pos + 4 > block.size) {
                val c = ByteArray(8) { ((counter ushr (56 - 8 * it)) and 255L).toByte() }
                counter++
                block = mac.doFinal(c)
                pos = 0
            }
            val v = ((block[pos].toLong() and 255L) shl 24) or ((block[pos + 1].toLong() and 255L) shl 16) or
                ((block[pos + 2].toLong() and 255L) shl 8) or (block[pos + 3].toLong() and 255L)
            pos += 4
            return v
        }

        fun nextInt(bound: Int): Int {
            val limit = (4294967296L / bound) * bound
            while (true) {
                val v = nextWord()
                if (v < limit) return (v % bound).toInt()
            }
        }
    }

    private class Table(val perm: IntArray, val start: IntArray, val byteOf: IntArray)

    private fun table(pass: String, salt: IntArray): Table {
        val saltBytes = ByteArray(2 + 2 * SALT_SYMS)
        saltBytes[0] = 'p'.code.toByte()
        saltBytes[1] = 'z'.code.toByte()
        for (i in salt.indices) {
            saltBytes[2 + 2 * i] = (salt[i] shr 8).toByte()
            saltBytes[3 + 2 * i] = salt[i].toByte()
        }
        val key = SCrypt.generate(pass.toByteArray(Charsets.UTF_8), saltBytes, 1 shl 15, 8, 1, 32)
        val drbg = Drbg(key)
        val perm = IntArray(N) { it }
        for (i in N - 1 downTo 1) {
            val j = drbg.nextInt(i + 1)
            val t = perm[i]
            perm[i] = perm[j]
            perm[j] = t
        }
        val start = IntArray(256)
        val byteOf = IntArray(N)
        var acc = 0
        for (b in 0 until 256) {
            start[b] = acc
            for (k in 0 until SIZES[b]) byteOf[perm[acc + k]] = b
            acc += SIZES[b]
        }
        return Table(perm, start, byteOf)
    }

    private fun pick(t: Table, b: Int): Int = t.perm[t.start[b] + rng.nextInt(SIZES[b])]

    /** Text -> symbols (1..9973), padded with random filler so the chunks come out exactly full. */
    fun encode(text: String, pass: String): List<Int> {
        val bytes = text.toByteArray(Charsets.UTF_8)
        require(bytes.isNotEmpty()) { "Nothing to encode" }
        require(bytes.size <= MAX_BYTES) { "Message too long for puzzle mode (limit $MAX_BYTES bytes)" }
        val salt = IntArray(SALT_SYMS) { rng.nextInt(N) }
        val t = table(pass, salt)
        val digits = ArrayList<Int>()
        for (s in salt) digits.add(s)
        for (b in bytes) digits.add(pick(t, b.toInt() and 255))
        digits.add(pick(t, END))
        val rs = ReedSolomon.STD
        var n = digits.size
        var found = false
        for (tries in 0 until 5000) {
            if (rs.protect(IntArray(n)).size % Cistercian.PER_PAGE == 0) {
                found = true
                break
            }
            n++
        }
        check(found) { "Could not align the message to the grid" }
        while (digits.size < n) digits.add(rng.nextInt(N))
        return rs.protect(IntArray(n) { digits[it] }).map { it + 1 }
    }

    /** Symbols -> text. A wrong passphrase gives gibberish, not an error. */
    fun decode(symbols: List<Int>, pass: String): String {
        val v = ReedSolomon.STD.recover(IntArray(symbols.size) { (symbols[it] - 1).coerceIn(0, N - 1) })
        require(v.size > SALT_SYMS) { "This does not look like a puzzle message" }
        val salt = IntArray(SALT_SYMS) { v[it] }
        val t = table(pass, salt)
        val out = ByteArrayOutputStream()
        for (i in SALT_SYMS until v.size) {
            val b = t.byteOf[v[i]]
            if (b == END) break
            out.write(b)
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }
}
