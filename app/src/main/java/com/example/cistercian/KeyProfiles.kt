package com.example.cistercian

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The key manager: named key profiles, each holding a key card, a passphrase, or both. A profile's secrets are kept on this
 * phone behind a fingerprint or face scan, purely for convenience: messages are still encrypted with the passphrase and/or key
 * card themselves, so they open on any phone that has them. The list of profile names is kept in an encrypted file that
 * can only be read while the journal is unlocked.
 */
object KeyProfiles {
    private const val FILE = "key_profiles.enc"
    private val MAGIC = "CJK2".toByteArray()
    private val rng = SecureRandom()

    class Profile(val id: String, val name: String, val hasCard: Boolean, val hasPass: Boolean)
    class Keys(val card: ByteArray?, val pass: String?)
    private class Data(val defaultId: String, val profiles: List<Profile>)

    private fun file(ctx: Context) = File(ctx.filesDir, FILE)

    @Synchronized
    private fun read(ctx: Context): Data {
        val key = Session.labelKey ?: return Data("", emptyList())
        val f = file(ctx)
        if (!f.exists()) return Data("", emptyList())
        return try {
            val b = f.readBytes()
            require(b.size > 4 + 12 + 16 && b.copyOfRange(0, 4).contentEquals(MAGIC))
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, b.copyOfRange(4, 16)))
            c.updateAAD(MAGIC)
            val o = JSONObject(String(c.doFinal(b, 16, b.size - 16), Charsets.UTF_8))
            val arr = o.optJSONArray("profiles") ?: JSONArray()
            val list = ArrayList<Profile>()
            for (i in 0 until arr.length()) {
                val j = arr.getJSONObject(i)
                list.add(Profile(j.optString("id"), j.optString("name"), j.optBoolean("card"), j.optBoolean("pass")))
            }
            Data(o.optString("default"), list)
        } catch (e: Exception) {
            Data("", emptyList())
        }
    }

    @Synchronized
    private fun write(ctx: Context, d: Data) {
        val key = Session.labelKey ?: error("The journal is locked")
        val arr = JSONArray()
        for (p in d.profiles) arr.put(JSONObject().put("id", p.id).put("name", p.name).put("card", p.hasCard).put("pass", p.hasPass))
        val o = JSONObject().put("default", d.defaultId).put("profiles", arr)
        val nonce = ByteArray(12).also { rng.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        c.updateAAD(MAGIC)
        val tmp = File(ctx.filesDir, "$FILE.tmp")
        tmp.writeBytes(MAGIC + nonce + c.doFinal(o.toString().toByteArray(Charsets.UTF_8)))
        if (!tmp.renameTo(file(ctx))) {
            tmp.copyTo(file(ctx), overwrite = true)
            tmp.delete()
        }
    }

    fun list(ctx: Context): List<Profile> = read(ctx).profiles.filter { Bio.isStored(ctx, Bio.Slot.profile(it.id)) }

    fun defaultId(ctx: Context): String? = read(ctx).defaultId.ifEmpty { null }

    fun defaultProfile(ctx: Context): Profile? = defaultId(ctx)?.let { id -> list(ctx).firstOrNull { it.id == id } }

    fun setDefault(ctx: Context, id: String?) {
        val d = read(ctx)
        write(ctx, Data(id ?: "", d.profiles))
    }

    fun remove(ctx: Context, id: String) {
        Bio.remove(ctx, Bio.Slot.profile(id))
        val d = read(ctx)
        write(ctx, Data(if (d.defaultId == id) "" else d.defaultId, d.profiles.filter { it.id != id }))
    }

    private fun pack(card: ByteArray?, pass: String?): ByteArray {
        val c = card ?: ByteArray(0)
        val p = pass?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
        val flags = (if (card != null) 1 else 0) or (if (pass != null) 2 else 0)
        return byteArrayOf(flags.toByte(), (c.size shr 8).toByte(), (c.size and 255).toByte()) + c + p
    }

    private fun unpack(b: ByteArray): Keys {
        val flags = b[0].toInt()
        val n = ((b[1].toInt() and 255) shl 8) or (b[2].toInt() and 255)
        val card = if ((flags and 1) != 0) b.copyOfRange(3, 3 + n) else null
        val pass = if ((flags and 2) != 0) String(b, 3 + n, b.size - 3 - n, Charsets.UTF_8) else null
        return Keys(card, pass)
    }

    /** Scans, then saves a new profile. [done] gets null on success, or a message. The first profile becomes the default. */
    fun create(
        activity: androidx.fragment.app.FragmentActivity, name: String, card: ByteArray?, pass: String?, done: (String?) -> Unit
    ) {
        if (card == null && pass == null) { done("Choose a key card, a passphrase, or both"); return }
        val id = java.util.UUID.randomUUID().toString().take(12)
        val secret = pack(card, pass)
        Bio.store(activity, Bio.Slot.profile(id), secret, "Save the key profile \"$name\"") { err ->
            secret.fill(0)
            if (err != null) {
                done(err)
            } else {
                try {
                    val d = read(activity)
                    val p = Profile(id, name.trim().ifBlank { "Key profile" }.take(40), card != null, pass != null)
                    write(activity, Data(if (d.defaultId.isEmpty()) id else d.defaultId, d.profiles + p))
                    done(null)
                } catch (e: Exception) {
                    Bio.remove(activity, Bio.Slot.profile(id))
                    done(e.message ?: "Could not save the profile")
                }
            }
        }
    }

    /** Scans, then returns the profile's key card and/or passphrase. */
    fun load(activity: androidx.fragment.app.FragmentActivity, p: Profile, done: (Keys?, String?) -> Unit) {
        Bio.load(activity, Bio.Slot.profile(p.id), "Use the key \"${p.name}\"", "Cancel") { raw, err ->
            if (raw == null) {
                done(null, err)
            } else {
                val k = try { unpack(raw) } catch (e: Exception) { null }
                raw.fill(0)
                if (k == null) done(null, "The stored key could not be read") else done(k, null)
            }
        }
    }
}
