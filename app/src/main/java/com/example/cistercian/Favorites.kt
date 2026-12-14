package com.example.cistercian

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Three standard passphrases for the lowest-security entries (Visible words and Puzzle). Each is encrypted with a
 * key held in the Android Keystore, so the stored data is useless on its own and cannot be moved to another device.
 */
object Favorites {
    const val SLOTS = 3
    private const val PREFS = "journal_favorites"
    private const val ALIAS = "journal_favorites_key"

    class Slot(val label: String, val pass: String)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    /** The saved slot, or null if it is empty or can no longer be decrypted (for example after a device restore). */
    fun get(ctx: Context, i: Int): Slot? {
        val p = prefs(ctx)
        val label = p.getString("label$i", null) ?: return null
        val blob = p.getString("blob$i", null) ?: return null
        return try {
            val raw = Base64.decode(blob, Base64.NO_WRAP)
            val iv = raw.copyOfRange(0, 12)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            Slot(label, String(c.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }
    }

    fun all(ctx: Context): List<Slot?> = (0 until SLOTS).map { get(ctx, it) }

    fun set(ctx: Context, i: Int, label: String, pass: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val ct = c.doFinal(pass.toByteArray(Charsets.UTF_8))
        prefs(ctx).edit()
            .putString("label$i", label)
            .putString("blob$i", Base64.encodeToString(c.iv + ct, Base64.NO_WRAP))
            .apply()
    }

    fun clear(ctx: Context, i: Int) {
        prefs(ctx).edit().remove("label$i").remove("blob$i").apply()
    }
}
