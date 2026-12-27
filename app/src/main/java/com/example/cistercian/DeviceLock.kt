package com.example.cistercian

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.suspendCancellableCoroutine
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import kotlin.coroutines.resume

/**
 * Device-locked entries. A key that never leaves this phone's secure hardware (it can only compute with it, after a scan)
 * is mixed into the entry's encryption, so the entry can only be opened on this phone, with its passphrase.
 * Unlike Android's default, this key survives new fingerprints being added, so a new fingerprint does not destroy the
 * entries; it is destroyed by removing the screen lock, resetting the phone, or clearing the app's data.
 */
object DeviceLock {
    private const val ALIAS = "journal_device_lock_v1"
    private val CONTEXT = "CJ-DEVICE-LOCK-v1".toByteArray()

    private fun ks(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun create(): SecretKey {
        val b = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(false)
        if (Build.VERSION.SDK_INT >= 30) {
            b.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        } else {
            @Suppress("DEPRECATION")
            b.setUserAuthenticationValidityDurationSeconds(-1)
        }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
        kg.init(b.build())
        return kg.generateKey()
    }

    /** Scans, then calls [done] with this phone's device secret, or a message. A first use creates the key when [createKey] is true. */
    private fun secret(activity: FragmentActivity, createKey: Boolean, title: String, done: (ByteArray?, String?) -> Unit) {
        try {
            var key = ks().getKey(ALIAS, null) as? SecretKey
            if (key == null) {
                if (!createKey) {
                    done(null, "This entry is locked to the phone that made it, and this phone does not hold its key.")
                    return
                }
                key = create()
            }
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(key)
            Bio.promptCrypto(activity, title, "Scan to use this phone's device lock", "Cancel", BiometricPrompt.CryptoObject(mac), { co ->
                val m = co.mac
                if (m == null) done(null, "The scan did not unlock the device key") else done(m.doFinal(CONTEXT), null)
            }, { msg -> done(null, msg) })
        } catch (e: KeyPermanentlyInvalidatedException) {
            done(null, "The device key was destroyed (the screen lock was removed or changed). Entries locked to this phone cannot be opened.")
        } catch (e: Exception) {
            done(null, "Could not use the device key: ${e.message}")
        }
    }

    /**
     * The key card bytes to use for an operation. For an ordinary entry this is just [card]. For a device-locked entry it is
     * a mix of [card] and this phone's secret, which needs a scan. Call from the main thread.
     */
    suspend fun effectiveCard(activity: FragmentActivity, locked: Boolean, card: ByteArray?, createKey: Boolean): Result<ByteArray?> {
        if (!locked) return Result.success(card)
        return suspendCancellableCoroutine { cont ->
            secret(activity, createKey, if (createKey) "Lock this entry to this phone" else "Open a device-locked entry") { d, err ->
                if (d == null) {
                    cont.resume(Result.failure(IllegalStateException(err ?: "The scan did not work")))
                } else {
                    val md = MessageDigest.getInstance("SHA-256")
                    md.update("CJDL1".toByteArray())
                    md.update(d)
                    if (card != null) md.update(card)
                    d.fill(0)
                    cont.resume(Result.success(md.digest()))
                }
            }
        }
    }
}
