package com.example.cistercian

import android.content.Context
import java.security.SecureRandom
import kotlin.math.ln

/** Random-word passphrases drawn from the 9,743-word list (about 13.25 bits per word). */
object Passphrase {
    private var list: List<String>? = null
    private val rng = SecureRandom()

    fun generate(ctx: Context, n: Int): String {
        val w = list ?: ctx.assets.open("wordlist.txt").bufferedReader(Charsets.UTF_8).readLines()
            .map { it.trim() }.filter { it.isNotEmpty() }.also { list = it }
        return (1..n).joinToString(" ") { w[rng.nextInt(w.size)] }
    }

    fun bits(words: Int): Int = Math.round(words * ln(9743.0) / ln(2.0)).toInt()
}
