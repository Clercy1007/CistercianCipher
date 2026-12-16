package com.example.cistercian

import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The settings file: every option from Tools, encrypted with the key card (AES-256-GCM, the key derived from the card).
 * It holds no passphrases, favorites, titles, entries, key card or biometric keys.
 */
object SettingsFile {
    private val MAGIC = "CJS1".toByteArray()

    private fun key(card: ByteArray): SecretKeySpec {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(card, "HmacSHA256"))
        return SecretKeySpec(mac.doFinal("CJS1-settings".toByteArray()), "AES")
    }

    fun seal(card: ByteArray, json: JSONObject): ByteArray {
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(card), GCMParameterSpec(128, nonce))
        c.updateAAD(MAGIC)
        return MAGIC + nonce + c.doFinal(json.toString().toByteArray(Charsets.UTF_8))
    }

    fun open(card: ByteArray, data: ByteArray): JSONObject {
        require(data.size > 4 + 12 + 16 && data.copyOfRange(0, 4).contentEquals(MAGIC)) { "This is not a settings file" }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(card), GCMParameterSpec(128, data.copyOfRange(4, 16)))
        c.updateAAD(MAGIC)
        val plain = try {
            c.doFinal(data, 16, data.size - 16)
        } catch (e: Exception) {
            throw IllegalArgumentException("Wrong key card, or the file is damaged")
        }
        return JSONObject(String(plain, Charsets.UTF_8))
    }
}
