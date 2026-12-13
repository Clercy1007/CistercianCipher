package com.example.cistercian

import android.content.Context
import android.util.Base64
import org.bouncycastle.crypto.generators.SCrypt
import java.security.MessageDigest
import java.security.SecureRandom

/** The passphrase that opens the journal past the cover. Only a salted scrypt hash is stored, never the passphrase. */
object AppLock {
    private const val PREFS = "journal_lock"
    private const val K_SALT = "salt"
    private const val K_HASH = "hash"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun derive(pass: String, salt: ByteArray): ByteArray =
        SCrypt.generate(pass.toByteArray(Charsets.UTF_8), salt, 1 shl 15, 8, 1, 32)

    fun isSet(ctx: Context): Boolean = prefs(ctx).contains(K_HASH)

    fun set(ctx: Context, pass: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = derive(pass, salt)
        prefs(ctx).edit()
            .putString(K_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(K_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
            .apply()
    }

    fun verify(ctx: Context, pass: String): Boolean {
        val p = prefs(ctx)
        val salt = Base64.decode(p.getString(K_SALT, null) ?: return false, Base64.NO_WRAP)
        val stored = Base64.decode(p.getString(K_HASH, null) ?: return false, Base64.NO_WRAP)
        return MessageDigest.isEqual(derive(pass, salt), stored)
    }

    /** Changes the passphrase. Needs the old one unless none has been set yet. */
    fun change(ctx: Context, old: String, new: String): Boolean {
        if (isSet(ctx) && !verify(ctx, old)) return false
        set(ctx, new)
        return true
    }
}
