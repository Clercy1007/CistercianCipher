package com.example.cistercian

/** Arithmetic in GF(9973) (prime field) so every data and parity value fits the 9,999-symbol set. */
object GF {
    const val P = 9973
    private const val N1 = P - 1
    private val exp = IntArray(N1)
    private val log = IntArray(P)
    val G: Int

    private fun powMod(b: Int, e: Int): Int {
        var r = 1L
        var base = b.toLong() % P
        var k = e
        while (k > 0) {
            if (k and 1 == 1) r = r * base % P
            base = base * base % P
            k = k shr 1
        }
        return r.toInt()
    }

    init {
        val factors = intArrayOf(2, 3, 277) // 9972 = 4 * 9 * 277
        var g = 2
        while (!factors.all { powMod(g, N1 / it) != 1 }) g++
        G = g
        var x = 1
        for (i in 0 until N1) {
            exp[i] = x
            log[x] = i
            x = x * G % P
        }
    }

    fun md(x: Long): Int = Math.floorMod(x, P.toLong()).toInt()
    fun mul(a: Int, b: Int): Int = (a.toLong() * b % P).toInt()
    fun inv(x: Int): Int = exp[(N1 - log[x]) % N1]
    fun alpha(e: Long): Int = exp[Math.floorMod(e, N1.toLong()).toInt()]

    fun pmul(a: IntArray, b: IntArray): IntArray {
        val r = LongArray(a.size + b.size - 1)
        for (i in a.indices) for (j in b.indices) r[i + j] += a[i].toLong() * b[j]
        return IntArray(r.size) { md(r[it]) }
    }

    fun peval(p: IntArray, x: Int): Int {
        var r = 0L
        for (c in p) r = (r * x + c) % P
        return r.toInt()
    }
}

/** Reed-Solomon codec: nsym parity symbols per block of up to dblk data symbols (fixes nsym/2 errors per block). */
class RsCodec(val nsym: Int, val dblk: Int) {
    val f = dblk + nsym
    private val gen: IntArray = run {
        var g = intArrayOf(1)
        for (i in 1..nsym) g = GF.pmul(g, intArrayOf(1, GF.md(-GF.alpha(i.toLong()).toLong())))
        g
    }

    fun encode(data: IntArray): IntArray {
        val m = LongArray(data.size + nsym) { if (it < data.size) data[it].toLong() else 0L }
        for (i in data.indices) {
            val c = m[i]
            if (c != 0L) for (j in 1 until gen.size) m[i + j] = GF.md(m[i + j] - c * gen[j]).toLong()
        }
        return IntArray(data.size + nsym) { if (it < data.size) data[it] else GF.md(-m[it]) }
    }

    fun decode(received: IntArray): IntArray {
        val r = received.copyOf()
        val n = r.size
        val s = IntArray(nsym) { GF.peval(r, GF.alpha((it + 1).toLong())) }
        if (s.all { it == 0 }) return r.copyOf(n - nsym)
        var c = mutableListOf(1)
        var bp = mutableListOf(1)
        var l = 0
        var m = 1
        var b = 1
        for (k in 0 until nsym) {
            var d = s[k].toLong()
            for (i in 1..l) if (i < c.size) d += c[i].toLong() * s[k - i]
            val dd = GF.md(d)
            if (dd == 0) { m++; continue }
            val t = c.toMutableList()
            val coef = GF.mul(dd, GF.inv(b))
            while (c.size < bp.size + m) c.add(0)
            for ((i, x) in bp.withIndex()) c[i + m] = GF.md(c[i + m].toLong() - coef.toLong() * x)
            if (2 * l <= k) { l = k + 1 - l; bp = t; b = dd; m = 1 } else m++
        }
        while (c.size < l + 1) c.add(0)
        c = c.subList(0, l + 1).toMutableList()
        val pos = (0 until n).filter { i ->
            var sum = 0L
            for ((j, cj) in c.withIndex()) sum += cj.toLong() * GF.alpha(-i.toLong() * j)
            GF.md(sum) == 0
        }
        if (pos.size != l) throw IllegalStateException("uncorrectable")
        val om = LongArray(nsym)
        for (i in 0 until nsym) for ((j, cj) in c.withIndex()) if (i + j < nsym) om[i + j] += cj.toLong() * s[i]
        for (i in pos) {
            var o = 0L
            var dl = 0L
            for (j in 0 until nsym) o += GF.md(om[j]).toLong() * GF.alpha(-i.toLong() * j)
            for ((j, cj) in c.withIndex()) if (j > 0) dl += j.toLong() * cj * GF.alpha(-i.toLong() * (j - 1))
            val dli = GF.md(dl)
            if (dli == 0) throw IllegalStateException("uncorrectable")
            r[n - 1 - i] = GF.md(r[n - 1 - i] + GF.mul(GF.md(o), GF.inv(dli)).toLong())
        }
        for (j in 1..nsym) if (GF.peval(r, GF.alpha(j.toLong())) != 0) throw IllegalStateException("uncorrectable")
        return r.copyOf(n - nsym)
    }

    fun protect(v: IntArray): IntArray =
        v.toList().chunked(dblk).flatMap { encode(it.toIntArray()).toList() }.toIntArray()

    fun recover(v: IntArray): IntArray =
        v.toList().chunked(f).flatMap {
            if (it.size <= nsym) throw IllegalStateException("bad length")
            decode(it.toIntArray()).toList()
        }.toIntArray()
}

object ReedSolomon {
    const val P = GF.P
    /** 16 parity per 100 data symbols: Secure mode and key cards. */
    val STD = RsCodec(16, 100)
    /** 32 parity per 100 data symbols: Ultimate mode. */
    val STRONG = RsCodec(32, 100)
}
