package com.example.cistercian

import android.content.Context
import org.bouncycastle.crypto.generators.SCrypt
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 9,999 symbols = 9,743 words (symbols 1..9743) + 256 byte values (symbols 9744..9999).
 * Token value = symbol - 1 (0..9998). Word tokens are 0..9742; byte b is token 9743 + b.
 * Control bytes: 0 = escape next byte (or END when followed by 3), 1 = capitalise next word, 2 = ALL CAPS next word.
 */
object WordCodec {
    const val NW = 9743
    const val ESC = 0
    const val CAP = 1
    const val UP = 2
    const val END = 3
    private val BASE = BigInteger.valueOf(9999)
    private val SEG = Regex("[A-Za-z]+|[^A-Za-z]+")
    private val rng = SecureRandom()

    private var wordsInternal: List<String>? = null
    private val index = HashMap<String, Int>()
    private val words: List<String> get() = wordsInternal ?: error("WordCodec.init not called")

    fun init(ctx: Context) {
        if (wordsInternal != null) return
        val list = ctx.assets.open("wordlist.txt").bufferedReader(Charsets.UTF_8).readLines()
            .map { it.trim() }.filter { it.isNotEmpty() }
        check(list.size == NW) { "wordlist must contain exactly $NW words" }
        list.forEachIndexed { i, w -> index[w] = i }
        wordsInternal = list
    }

    private fun isAsciiLetter(c: Char) = c in 'a'..'z' || c in 'A'..'Z'

    private fun shape(r: String): Int? {
        if (r.all { it in 'a'..'z' }) return 0
        if (r.length == 1 && r[0] in 'A'..'Z') return 1
        if (r.length > 1 && r.all { it in 'A'..'Z' }) return 2
        if (r[0] in 'A'..'Z' && r.substring(1).all { it in 'a'..'z' }) return 1
        return null
    }

    private fun wordTok(s: String): Pair<Int, Int>? {
        val sh = shape(s) ?: return null
        val i = index[s.lowercase()] ?: return null
        return Pair(sh, i)
    }

    fun tokenize(text: String): IntArray {
        val segs = SEG.findAll(text).map { it.value }.toList()
        val info = segs.map { s -> if (isAsciiLetter(s[0])) wordTok(s) else null }
        val out = ArrayList<Int>()
        for ((k, s) in segs.withIndex()) {
            val wt = info[k]
            if (wt != null) {
                if (wt.first != 0) out.add(NW + if (wt.first == 1) CAP else UP)
                out.add(wt.second)
                continue
            }
            if (s == " " && k > 0 && k < segs.size - 1 && info[k - 1] != null && info[k + 1] != null) continue
            for (b in s.toByteArray(Charsets.UTF_8)) {
                val v = b.toInt() and 255
                if (v <= 2) out.add(NW + ESC)
                out.add(NW + v)
            }
        }
        return out.toIntArray()
    }

    fun detokenize(t: IntArray): String {
        val out = ByteArrayOutputStream()
        var prev = false
        var pend = 0
        var i = 0
        loop@ while (i < t.size) {
            val v = t[i++]
            if (v < NW) {
                if (prev) out.write(32)
                var w = words[v]
                w = when (pend) {
                    1 -> w.replaceFirstChar { it.uppercaseChar() }
                    2 -> w.uppercase()
                    else -> w
                }
                out.write(w.toByteArray(Charsets.UTF_8))
                pend = 0
                prev = true
            } else {
                val b = v - NW
                if (b == ESC) {
                    if (i >= t.size) break@loop
                    val nb = t[i++] - NW
                    if (nb == END) break@loop
                    if (nb in 0..255) out.write(nb)
                    prev = false
                } else if (b == CAP || b == UP) {
                    if (prev) { out.write(32); prev = false }
                    pend = b
                } else if (b in 0..255) {
                    out.write(b)
                    prev = false
                }
            }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    // ---------- compact packing (secure mode): ~13.3 bits per token ----------
    fun pack(t: IntArray): ByteArray {
        var n = BigInteger.ONE
        for (x in t) n = n.multiply(BASE).add(BigInteger.valueOf(x.toLong()))
        val b = n.toByteArray()
        return if (b.size > 1 && b[0] == 0.toByte()) b.copyOfRange(1, b.size) else b
    }

    fun unpack(b: ByteArray): IntArray {
        var n = BigInteger(1, b)
        val d = ArrayList<Int>()
        while (n > BigInteger.ONE) {
            val qr = n.divideAndRemainder(BASE)
            d.add(qr[1].toInt())
            n = qr[0]
        }
        d.reverse()
        return d.toIntArray()
    }

    // ---------- visible (lower-security) mode ----------
    /** perm[token] = symbol (1..9999). Empty passphrase = identity (public codebook). */
    fun shufflePerm(pass: String): IntArray {
        val a = IntArray(9999) { it + 1 }
        if (pass.isEmpty()) return a
        val key = SCrypt.generate(
            pass.toByteArray(Charsets.UTF_8), "cistercian-visible-v1".toByteArray(Charsets.UTF_8),
            1 shl 14, 8, 1, 32
        )
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        var ctr = 0L
        val buf = ArrayDeque<Long>()
        fun u32(): Long {
            if (buf.isEmpty()) {
                val cb = ByteArray(8) { ((ctr shr (56 - 8 * it)) and 255L).toByte() }
                ctr++
                val d = mac.doFinal(cb)
                for (i in 0 until 32 step 4) {
                    buf.addLast(
                        ((d[i].toLong() and 255L) shl 24) or ((d[i + 1].toLong() and 255L) shl 16) or
                            ((d[i + 2].toLong() and 255L) shl 8) or (d[i + 3].toLong() and 255L)
                    )
                }
            }
            return buf.removeFirst()
        }
        fun uni(m: Int): Int {
            val lim = (4294967296L / m) * m
            var x = u32()
            while (x >= lim) x = u32()
            return (x % m).toInt()
        }
        for (i in a.size - 1 downTo 1) {
            val j = uni(i + 1)
            val t = a[i]; a[i] = a[j]; a[j] = t
        }
        return a
    }

    fun encodeVisible(text: String, pass: String): List<Int> {
        val tokens = ArrayList<Int>(tokenize(text).toList())
        if (tokens.size % Cistercian.PER_PAGE != 0) {
            tokens.add(NW + ESC)
            tokens.add(NW + END)
            while (tokens.size % Cistercian.PER_PAGE != 0) tokens.add(rng.nextInt(9999))
        }
        val perm = shufflePerm(pass)
        return tokens.map { perm[it] }
    }

    fun decodeVisible(symbols: List<Int>, pass: String): String {
        val perm = shufflePerm(pass)
        val inv = IntArray(10000)
        for (t in 0 until 9999) inv[perm[t]] = t
        val tokens = IntArray(symbols.size) { val s = symbols[it]; if (s in 1..9999) inv[s] else 0 }
        return detokenize(tokens)
    }
}
