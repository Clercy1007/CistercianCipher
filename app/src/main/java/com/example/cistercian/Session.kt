package com.example.cistercian

/** Secrets kept in memory only. Cleared whenever the journal locks or the app is closed. */
object Session {
    @Volatile var card: ByteArray? = null
    @Volatile var remembered: String? = null

    fun clear() {
        card?.fill(0)
        card = null
        remembered = null
    }
}
