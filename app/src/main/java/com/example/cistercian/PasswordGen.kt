package com.example.cistercian

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import java.security.SecureRandom
import kotlin.math.ln

/** Random password generation and a rough strength estimate. */
object PasswordGen {
    private val rng = SecureRandom()
    private const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"
    private const val UPPER_AMB = "IO"
    private const val LOWER = "abcdefghijkmnopqrstuvwxyz"
    private const val LOWER_AMB = "l"
    private const val DIGITS = "23456789"
    private const val DIGITS_AMB = "01"
    private const val SYMBOLS = "!@#$%^&*()-_=+[]{};:,.?/"

    private fun pools(upper: Boolean, lower: Boolean, digits: Boolean, symbols: Boolean, ambiguous: Boolean): List<String> {
        val p = ArrayList<String>()
        if (upper) p.add(UPPER + if (ambiguous) UPPER_AMB else "")
        if (lower) p.add(LOWER + if (ambiguous) LOWER_AMB else "")
        if (digits) p.add(DIGITS + if (ambiguous) DIGITS_AMB else "")
        if (symbols) p.add(SYMBOLS)
        return p
    }

    private fun pick(s: String): Char = s[rng.nextInt(s.length)]

    /** A password of [length] characters with at least one from each chosen group. Null if no group is chosen. */
    fun generate(length: Int, upper: Boolean, lower: Boolean, digits: Boolean, symbols: Boolean, ambiguous: Boolean): String? {
        val p = pools(upper, lower, digits, symbols, ambiguous)
        if (p.isEmpty()) return null
        val n = length.coerceIn(p.size, 128)
        val all = p.joinToString("")
        val chars = CharArray(n)
        for (i in p.indices) chars[i] = pick(p[i])
        for (i in p.size until n) chars[i] = pick(all)
        for (i in n - 1 downTo 1) {
            val j = rng.nextInt(i + 1)
            val t = chars[i]; chars[i] = chars[j]; chars[j] = t
        }
        return String(chars)
    }

    /** Roughly how many bits of guessing difficulty a password has, from its length and the kinds of characters it uses. */
    fun bits(pw: String): Double {
        if (pw.isEmpty()) return 0.0
        var pool = 0
        if (pw.any { it.isLowerCase() }) pool += 26
        if (pw.any { it.isUpperCase() }) pool += 26
        if (pw.any { it.isDigit() }) pool += 10
        if (pw.any { !it.isLetterOrDigit() }) pool += 32
        if (pool == 0) pool = 26
        return pw.length * ln(pool.toDouble()) / ln(2.0)
    }

    fun label(pw: String): String {
        val b = bits(pw)
        return when {
            pw.isEmpty() -> ""
            b < 40 -> "Weak"
            b < 60 -> "Fair"
            b < 80 -> "Strong"
            else -> "Very strong"
        }
    }
}

/** Copies secrets to the clipboard, marked sensitive, and clears them again after a while. */
object VaultClip {
    private const val CLEAR_MS = 30_000L
    private val handler = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null

    fun copy(ctx: Context, label: String, text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText(label, text)
        clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        cm.setPrimaryClip(clip)
        pending?.let { handler.removeCallbacks(it) }
        val r = Runnable {
            runCatching {
                val cur = cm.primaryClip?.getItemAt(0)?.text?.toString()
                if (cur == text) {
                    if (android.os.Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip() else cm.setPrimaryClip(ClipData.newPlainText("", ""))
                }
            }
        }
        pending = r
        handler.postDelayed(r, CLEAR_MS)
    }

    fun clearNow(ctx: Context) {
        pending?.let { handler.removeCallbacks(it) }
        pending?.run()
        pending = null
    }
}
