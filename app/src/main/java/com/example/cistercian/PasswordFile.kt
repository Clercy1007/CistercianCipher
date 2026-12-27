package com.example.cistercian

import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The password archive file: a list of stored secrets, encrypted with the key card (AES-256-GCM, key derived from the card).
 * The contents are a versioned list of typed items, so more kinds of items (logins, notes, and so on) can be added later
 * without changing the file layout; a reader skips item types it does not know.
 */
object PasswordFile {
    private val MAGIC = "CJP1".toByteArray()
    const val TYPE_FAVORITE = "favorite"

    class Item(val type: String, val slot: Int, val label: String, val secret: String)

    private fun key(card: ByteArray): SecretKeySpec {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(card, "HmacSHA256"))
        return SecretKeySpec(mac.doFinal("CJP1-passwords".toByteArray()), "AES")
    }

    fun seal(card: ByteArray, items: List<Item>): ByteArray {
        val arr = JSONArray()
        for (i in items) arr.put(JSONObject().put("type", i.type).put("slot", i.slot).put("label", i.label).put("secret", i.secret))
        val root = JSONObject().put("format", "cj-passwords").put("version", 1).put("items", arr)
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(card), GCMParameterSpec(128, nonce))
        c.updateAAD(MAGIC)
        return MAGIC + nonce + c.doFinal(root.toString().toByteArray(Charsets.UTF_8))
    }

    fun open(card: ByteArray, data: ByteArray): List<Item> {
        require(data.size > 4 + 12 + 16 && data.copyOfRange(0, 4).contentEquals(MAGIC)) { "This is not a password archive file" }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(card), GCMParameterSpec(128, data.copyOfRange(4, 16)))
        c.updateAAD(MAGIC)
        val plain = try {
            c.doFinal(data, 16, data.size - 16)
        } catch (e: Exception) {
            throw IllegalArgumentException("Wrong key card, or the file is damaged")
        }
        val root = JSONObject(String(plain, Charsets.UTF_8))
        val arr = root.optJSONArray("items") ?: JSONArray()
        val out = ArrayList<Item>()
        for (n in 0 until arr.length()) {
            val j = arr.getJSONObject(n)
            out.add(Item(j.optString("type"), j.optInt("slot", n), j.optString("label"), j.optString("secret")))
        }
        return out
    }
}
