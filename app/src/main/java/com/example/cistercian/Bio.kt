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
    enum class Slot(val alias: String, val pref: String) {
        COVER("journal_bio_cover", "bio_cover"),
        CARD("journal_bio_card", "bio_card"),
        TEST("journal_bio_test", "bio_test")
    }

    /** Set by the self-test to see what the scan prompt reports. */
    @Volatile var trace: ((String) -> Unit)? = null
    @Volatile private var lastEnd = 0L

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("journal_bio", Context.MODE_PRIVATE)
    private fun keystore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun available(ctx: Context): Boolean =
        BiometricManager.from(ctx).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

    fun isStored(ctx: Context, slot: Slot): Boolean = prefs(ctx).contains(slot.pref)

    fun remove(ctx: Context, slot: Slot) {
        runCatching { keystore().deleteEntry(slot.alias) }
        prefs(ctx).edit().remove(slot.pref).apply()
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

    private fun prompt(
        activity: FragmentActivity, title: String, subtitle: String, negative: String, cipher: Cipher,
        ok: (Cipher) -> Unit, fail: (String) -> Unit
    ) {
        val cb = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                lastEnd = System.currentTimeMillis()
                trace?.invoke("Scan accepted")
                val c = result.cryptoObject?.cipher
                if (c == null) fail("The scan did not unlock the key") else ok(c)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                lastEnd = System.currentTimeMillis()
                trace?.invoke("Scan ended with code $errorCode: $errString")
                fail(errString.toString())
            }
        }
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setNegativeButtonText(negative)
            .build()
        // A prompt opened while the previous one is still closing loses its result, so wait for the old one to finish.
        val wait = (700L - (System.currentTimeMillis() - lastEnd)).coerceIn(0L, 700L)
        Handler(Looper.getMainLooper()).postDelayed({
            try {
                trace?.invoke("Showing scan prompt")
                BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), cb)
                    .authenticate(info, BiometricPrompt.CryptoObject(cipher))
            } catch (e: Exception) {
                fail(e.message ?: "Could not show the scan prompt")
            }
        }, wait)
    }

    /** Scans, then keeps [secret] behind the scan. Calls [done] with null on success, or a message. */
    fun store(activity: FragmentActivity, slot: Slot, secret: ByteArray, title: String, done: (String?) -> Unit) {
        try {
            runCatching { keystore().deleteEntry(slot.alias) }
            val key = createKey(slot.alias)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            prompt(activity, title, "Confirm to keep it on this phone", "Cancel", cipher, { c ->
                try {
                    val ct = c.doFinal(secret)
                    val blob = c.iv + ct
                    prefs(activity).edit().putString(slot.pref, Base64.encodeToString(blob, Base64.NO_WRAP)).apply()
                    done(null)
                } catch (e: Exception) {
                    remove(activity, slot)
                    done(e.message ?: "Could not store the key")
                }
            }, { msg ->
                remove(activity, slot)
                done(msg)
            })
        } catch (e: Exception) {
            remove(activity, slot)
            done(e.message ?: "Could not set up the key")
        }
    }

    /** Scans, then returns the stored secret. [negative] is the label of the button that skips the scan. */
    fun load(
        activity: FragmentActivity, slot: Slot, title: String, negative: String,
        done: (secret: ByteArray?, error: String?) -> Unit
    ) {
        try {
            val blob = Base64.decode(prefs(activity).getString(slot.pref, null) ?: error("Nothing is stored"), Base64.NO_WRAP)
            val key = keystore().getKey(slot.alias, null) as? SecretKey ?: error("The stored key is gone")
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob.copyOfRange(0, 12)))
            prompt(activity, title, "Scan to continue", negative, cipher, { c ->
                try {
                    done(c.doFinal(blob, 12, blob.size - 12), null)
                } catch (e: Exception) {
                    done(null, e.message ?: "Could not unlock the key")
                }
            }, { msg -> done(null, msg) })
        } catch (e: KeyPermanentlyInvalidatedException) {
            remove(activity, slot)
            done(null, "Your fingerprints or face changed, so the stored key was removed. Use your passphrase or key card, then turn this on again.")
        } catch (e: Exception) {
            remove(activity, slot)
            done(null, "The stored key could not be used and was removed (${e.message}). Use your passphrase or key card, then turn this on again.")
        }
    }
}
