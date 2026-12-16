package com.example.cistercian

/** The order the modes are always shown in, and their names. The enum constant names stay as they are in saved entries. */
val MODE_ORDER = listOf(Mode.VISIBLE, Mode.PUZZLE, Mode.SECURE, Mode.ULTIMATE)

fun Mode.label(): String = when (this) {
    Mode.VISIBLE -> "Word Cipher"
    Mode.PUZZLE -> "Letter Cipher"
    Mode.SECURE -> "Secure"
    Mode.ULTIMATE -> "Ultimate"
}

fun Mode.note(): String = when (this) {
    Mode.VISIBLE -> "Word Cipher: each word has its own symbol. Low security."
    Mode.PUZZLE -> "Letter Cipher: every character is one of many symbols. Low security."
    Mode.SECURE -> "Secure: encrypted (AES-256), compact. Needs a passphrase."
    Mode.ULTIMATE -> "Ultimate: stronger key stretching and error correction. Slower. Needs a passphrase."
}

/** The modes in display order, with the chosen default moved to the front. */
fun modesDefaultFirst(default: Mode): List<Mode> = listOf(default) + MODE_ORDER.filter { it != default }
