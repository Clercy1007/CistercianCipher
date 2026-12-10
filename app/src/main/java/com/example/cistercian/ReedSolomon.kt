package com.example.cistercian

object ReedSolomon {
    const val P = 9973
    const val NSYM = 16
    const val DBLK = 100
    const val F = DBLK + NSYM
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

    private fun md(x: Long): Int = Math.floorMod(x, P.toLong()).toInt()
    private fun mul(a: Int, b: Int): Int = (a.toLong() * b % P).toInt()
    private fun inv(x: Int): Int = exp[(N1 - log[x]) % N1]
    private fun alpha(e: Long): Int = exp[Math.floorMod(e, N1.toLong()).toInt()]

    private fun pmul(a: IntArray, b: IntArray): IntArray {
        val r = LongArray(a.size + b.size - 1)
        for (i in a.indices) for (j in b.indices) r[i + j] += a[i].toLong() * b[j]
        return IntArray(r.size) { md(r[it]) }
    }

    private val GEN: IntArray = run {
        var g = intArrayOf(1)
        for (i in 1..NSYM) g = pmul(g, intArrayOf(1, md(-alpha(i.toLong()).toLong())))
        g
    }

    private fun peval(p: IntArray, x: Int): Int {
        var r = 0L
        for (c in p) r = (r * x + c) % P
        return r.toInt()
    }

    fun encode(data: IntArray): IntArray {
        val m = LongArray(data.size + NSYM) { if (it < data.size) data[it].toLong() else 0L }
        for (i in data.indices) {
            val c = m[i]
            if (c != 0L) for (j in 1 until GEN.size) m[i + j] = md(m[i + j] - c * GEN[j]).toLong()
        }
        return IntArray(data.size + NSYM) { if (it < data.size) data[it] else md(-m[it]) }
    }

    fun decode(received: IntArray): IntArray {
        val r = received.copyOf()
        val n = r.size
        val s = IntArray(NSYM) { peval(r, alpha((it + 1).toLong())) }
        if (s.all { it == 0 }) return r.copyOf(n - NSYM)
        var c = mutableListOf(1)
        var bp = mutableListOf(1)
        var l = 0
        var m = 1
        var b = 1
        for (k in 0 until NSYM) {
            var d = s[k].toLong()
            for (i in 1..l) if (i < c.size) d += c[i].toLong() * s[k - i]
            val dd = md(d)
            if (dd == 0) { m++; continue }
            val t = c.toMutableList()
            val coef = mul(dd, inv(b))
            while (c.size < bp.size + m) c.add(0)
            for ((i, x) in bp.withIndex()) c[i + m] = md(c[i + m].toLong() - coef.toLong() * x)
            if (2 * l <= k) { l = k + 1 - l; bp = t; b = dd; m = 1 } else m++
        }
        while (c.size < l + 1) c.add(0)
        c = c.subList(0, l + 1).toMutableList()
        val pos = (0 until n).filter { i ->
            var sum = 0L
            for ((j, cj) in c.withIndex()) sum += cj.toLong() * alpha(-i.toLong() * j)
            md(sum) == 0
        }
        if (pos.size != l) throw IllegalStateException("uncorrectable")
        val om = LongArray(NSYM)
        for (i in 0 until NSYM) for ((j, cj) in c.withIndex()) if (i + j < NSYM) om[i + j] += cj.toLong() * s[i]
        for (i in pos) {
            var o = 0L
            var dl = 0L
            for (j in 0 until NSYM) o += md(om[j]).toLong() * alpha(-i.toLong() * j)
            for ((j, cj) in c.withIndex()) if (j > 0) dl += j.toLong() * cj * alpha(-i.toLong() * (j - 1))
            val dli = md(dl)
            if (dli == 0) throw IllegalStateException("uncorrectable")
            r[n - 1 - i] = md(r[n - 1 - i] + mul(md(o), inv(dli)).toLong())
        }
        for (j in 1..NSYM) if (peval(r, alpha(j.toLong())) != 0) throw IllegalStateException("uncorrectable")
        return r.copyOf(n - NSYM)
    }

    fun protect(v: IntArray): IntArray =
        v.toList().chunked(DBLK).flatMap { encode(it.toIntArray()).toList() }.toIntArray()

    fun recover(v: IntArray): IntArray =
        v.toList().chunked(F).flatMap {
            if (it.size <= NSYM) throw IllegalStateException("bad length")
            decode(it.toIntArray()).toList()
        }.toIntArray()
}
