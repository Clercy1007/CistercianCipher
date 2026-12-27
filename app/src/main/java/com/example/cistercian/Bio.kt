package com.example.cistercian

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps a small secret on this phone, locked behind a strong fingerprint or face scan. The secret is encrypted with an
 * Android key store key that the phone releases only for one successful scan. Two secrets are kept this way:
 * COVER holds the key for titles and notes (so the cover can open without typing the passphrase), and CARD holds the
 * key card. If fingerprints or faces are added or removed the phone destroys the key, and the stored secret is gone;
 * the passphrase and the saved key card image still work.
 */
object Bio {
    class Slot(val alias: String, val pref: String) {
        companion object {
            val COVER = Slot("journal_bio_cover", "bio_cover")
            val CARD = Slot("journal_bio_card", "bio_card")
            val TEST = Slot("journal_bio_test", "bio_test")
            val VAULT = Slot("journal_bio_vault", "bio_vault")

            /** A key profile's secrets, kept behind a scan. */
            fun profile(id: String) = Slot("journal_bio_p_$id", "bio_p_$id")
        }
    }

    /** Set by the self-test to see what the scan prompt reports. */
    @Volatile var trace: ((String) -> Unit)? = null
    @Volatile private var lastEnd = 0L

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("journal_bio", Context.MODE_PRIVATE)
    private fun keystore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun available(ctx: Context): Boolean =
        BiometricManager.from(ctx).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

    fun isStored(ctx: Context, slot: Slot): Boolean = prefs(ctx).contains(slot.pref)

    private fun aliasOf(ctx: Context, slot: Slot): String = prefs(ctx).getString(slot.pref + "_alias", null) ?: slot.alias

    fun remove(ctx: Context, slot: Slot) {
        runCatching { keystore().deleteEntry(slot.alias) }
        runCatching { keystore().deleteEntry(slot.alias + "_b") }
        prefs(ctx).edit().remove(slot.pref).remove(slot.pref + "_alias").apply()
    }

    private fun createKey(alias: String): SecretKey {
        val b = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
        if (Build.VERSION.SDK_INT >= 30) {
            b.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        } else {
            @Suppress("DEPRECATION")
            b.setUserAuthenticationValidityDurationSeconds(-1)
        }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(b.build())
        return kg.generateKey()
    }

    /** Waits until the previous scan prompt has fully gone (a prompt opened too early loses its result), then runs [action]. */
    private fun whenIdle(activity: FragmentActivity, since: Long, action: () -> Unit) {
        val now = System.currentTimeMillis()
        val showing = activity.supportFragmentManager.findFragmentByTag("androidx.biometric.BiometricFragment") != null
        val tooSoon = now - lastEnd < 600
        if ((showing || tooSoon) && now - since < 4000) {
            Handler(Looper.getMainLooper()).postDelayed({ whenIdle(activity, since, action) }, 100)
        } else {
            action()
        }
    }

    /** Shows one scan prompt. Exactly one of [ok] and [fail] is called, once. */
    internal fun promptCrypto(
        activity: FragmentActivity, title: String, subtitle: String, negative: String, crypto: BiometricPrompt.CryptoObject,
        ok: (BiometricPrompt.CryptoObject) -> Unit, fail: (String) -> Unit
    ) {
        var delivered = false
        fun deliver(block: () -> Unit) {
            if (delivered) return
            delivered = true
            lastEnd = System.currentTimeMillis()
            block()
        }
        val cb = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                trace?.invoke("Scan accepted")
                val co = result.cryptoObject
                deliver { if (co == null) fail("The scan did not unlock the key") else ok(co) }
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                trace?.invoke("Scan ended with code $errorCode: $errString")
                deliver { fail(errString.toString()) }
            }
        }
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setNegativeButtonText(negative)
            .build()
        whenIdle(activity, System.currentTimeMillis()) {
            try {
                trace?.invoke("Showing scan prompt")
                BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), cb)
                    .authenticate(info, crypto)
            } catch (e: Exception) {
                deliver { fail(e.message ?: "Could not show the scan prompt") }
            }
        }
    }

    private fun prompt(
        activity: FragmentActivity, title: String, subtitle: String, negative: String, cipher: Cipher,
        ok: (Cipher) -> Unit, fail: (String) -> Unit
    ) = promptCrypto(activity, title, subtitle, negative, BiometricPrompt.CryptoObject(cipher), { co ->
        val c = co.cipher
        if (c == null) fail("The scan did not unlock the key") else ok(c)
    }, fail)

    /**
     * Scans, then keeps [secret] behind the scan. Calls [done] once, with null on success or a message. A secret that was
     * already stored stays usable until the new one is safely saved.
     */
    fun store(activity: FragmentActivity, slot: Slot, secret: ByteArray, title: String, done: (String?) -> Unit) {
        val oldAlias = aliasOf(activity, slot)
        val newAlias = if (oldAlias.endsWith("_b")) slot.alias else slot.alias + "_b"
        try {
            runCatching { keystore().deleteEntry(newAlias) }
            val key = createKey(newAlias)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            prompt(activity, title, "Confirm to keep it on this phone", "Cancel", cipher, { c ->
                val problem: String? = try {
                    val blob = c.iv + c.doFinal(secret)
                    prefs(activity).edit()
                        .putString(slot.pref, Base64.encodeToString(blob, Base64.NO_WRAP))
                        .putString(slot.pref + "_alias", newAlias)
                        .apply()
                    if (oldAlias != newAlias) runCatching { keystore().deleteEntry(oldAlias) }
                    null
                } catch (e: Exception) {
                    runCatching { keystore().deleteEntry(newAlias) }
                    e.message ?: "Could not store the key"
                }
                done(problem)
            }, { msg ->
                runCatching { keystore().deleteEntry(newAlias) }
                done(msg)
            })
        } catch (e: Exception) {
            runCatching { keystore().deleteEntry(newAlias) }
            done(e.message ?: "Could not set up the key")
        }
    }

    /**
     * Scans, then returns the stored secret. Calls [done] once. The stored key is removed only when the phone says it is
     * permanently unusable (fingerprints or faces changed, or the key is gone), never for a passing problem.
     */
    fun load(
        activity: FragmentActivity, slot: Slot, title: String, negative: String,
        done: (secret: ByteArray?, error: String?) -> Unit
    ) {
        try {
            val blob = Base64.decode(prefs(activity).getString(slot.pref, null) ?: error("Nothing is stored"), Base64.NO_WRAP)
            val key = keystore().getKey(aliasOf(activity, slot), null) as? SecretKey
            if (key == null) {
                remove(activity, slot)
                done(null, "The stored key is gone, so it was removed. Use your passphrase or key card, then turn this on again.")
                return
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob.copyOfRange(0, 12)))
            prompt(activity, title, "Scan to continue", negative, cipher, { c ->
                val secret: ByteArray? = try {
                    c.doFinal(blob, 12, blob.size - 12)
                } catch (e: Exception) {
                    null
                }
                if (secret != null) done(secret, null) else done(null, "The scan worked but the stored key could not be read")
            }, { msg -> done(null, msg) })
        } catch (e: KeyPermanentlyInvalidatedException) {
            remove(activity, slot)
            done(null, "Your fingerprints or face changed, so the stored key was removed. Use your passphrase or key card, then turn this on again.")
        } catch (e: Exception) {
            done(null, "Could not start the scan (${e.message}). Nothing was removed.")
        }
    }
}
