package com.example.cistercian

import android.content.Context
import android.util.Base64
import org.bouncycastle.crypto.generators.SCrypt
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Titles and notes for entries, kept in one encrypted file in the app's private storage. The key comes from the
 * app passphrase and exists in memory only while the journal is unlocked. Entries themselves carry no labels:
 * a label is tied to an entry only by its path (year/month/day/entry folder name).
 */
object Labels {
    private const val FILE = "labels.enc"
    private const val EXPORT_DIR = "label_exports"
    private val MAGIC = "CJL1".toByteArray()
    private val XMAGIC = "CJX1".toByteArray()
    private val rng = SecureRandom()

    class Label(val title: String, val note: String, val thumb: String = "")

    private var cache: MutableMap<String, Label> = HashMap()

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("journal_labels", Context.MODE_PRIVATE)

    private fun salt(ctx: Context): ByteArray {
        val p = prefs(ctx)
        val s = p.getString("salt", null)
        if (s != null) return Base64.decode(s, Base64.NO_WRAP)
        val n = ByteArray(16).also { rng.nextBytes(it) }
        p.edit().putString("salt", Base64.encodeToString(n, Base64.NO_WRAP)).apply()
        return n
    }

    private fun kdf(pass: String, salt: ByteArray): ByteArray =
        SCrypt.generate(pass.toByteArray(Charsets.UTF_8), salt, 1 shl 15, 8, 1, 32)

    private fun seal(magic: ByteArray, header: ByteArray, key: ByteArray, plain: ByteArray): ByteArray {
        val nonce = ByteArray(12).also { rng.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        c.updateAAD(magic)
        return magic + header + nonce + c.doFinal(plain)
    }

    private fun unseal(magic: ByteArray, key: ByteArray, nonce: ByteArray, ct: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        c.updateAAD(magic)
        return c.doFinal(ct)
    }

    private fun toJson(map: Map<String, Label>): ByteArray {
        val o = JSONObject()
        for ((k, v) in map) {
            val j = JSONObject().put("t", v.title).put("n", v.note)
            if (v.thumb.isNotEmpty()) j.put("th", v.thumb)
            o.put(k, j)
        }
        return o.toString().toByteArray(Charsets.UTF_8)
    }

    private fun fromJson(bytes: ByteArray): MutableMap<String, Label> {
        val out = HashMap<String, Label>()
        val o = JSONObject(String(bytes, Charsets.UTF_8))
        val it = o.keys()
        while (it.hasNext()) {
            val k = it.next()
            val j = o.getJSONObject(k)
            out[k] = Label(j.optString("t"), j.optString("n"), j.optString("th"))
        }
        return out
    }

    private fun storeFile(ctx: Context) = File(ctx.filesDir, FILE)

    private fun readStore(ctx: Context, key: ByteArray): MutableMap<String, Label>? {
        val f = storeFile(ctx)
        if (!f.exists()) return HashMap()
        return try {
            val b = f.readBytes()
            require(b.size > 16 + 4 && b.copyOfRange(0, 4).contentEquals(MAGIC))
            fromJson(unseal(MAGIC, key, b.copyOfRange(4, 16), b.copyOfRange(16, b.size)))
        } catch (e: Exception) {
            null
        }
    }

    @Synchronized
    private fun persist(ctx: Context) {
        val key = Session.labelKey ?: error("The journal is locked")
        val tmp = File(ctx.filesDir, "$FILE.tmp")
        tmp.writeBytes(seal(MAGIC, ByteArray(0), key, toJson(cache)))
        val f = storeFile(ctx)
        if (!tmp.renameTo(f)) {
            tmp.copyTo(f, overwrite = true)
            tmp.delete()
        }
    }

    /** Called when the journal is unlocked with the app passphrase. A list that cannot be read is set aside, not erased. */
    @Synchronized
    fun unlock(ctx: Context, pass: String) = unlockWithKey(ctx, kdf(pass, salt(ctx)))

    /** Opens the list with an already known key, for example one released by a fingerprint scan. */
    @Synchronized
    fun unlockWithKey(ctx: Context, key: ByteArray) {
        Session.labelKey = key
        val loaded = readStore(ctx, key)
        if (loaded == null) {
            val f = storeFile(ctx)
            f.renameTo(File(ctx.filesDir, "$FILE.bak"))
            cache = HashMap()
        } else {
            cache = loaded
        }
    }

    /** Re-encrypts the list under a new app passphrase. */
    @Synchronized
    fun rekey(ctx: Context, oldPass: String, newPass: String) {
        val s = salt(ctx)
        val oldMap = readStore(ctx, kdf(oldPass, s))
        val newKey = kdf(newPass, s)
        Session.labelKey = newKey
        if (oldMap != null) cache = oldMap
        if (storeFile(ctx).exists() || cache.isNotEmpty()) persist(ctx)
    }

    @Synchronized fun dropCache() { cache = HashMap() }
    @Synchronized fun get(key: String): Label? = cache[key]
    @Synchronized fun count(): Int = cache.count { !it.key.startsWith(THUMB) }

    private const val THUMB = "thumb:"
    private fun thumbKey(entryKey: String, attach: String) = THUMB + entryKey + "/" + attach

    /** The preview picture (JPEG) of one video log in an entry, if there is one. */
    @Synchronized
    fun thumb(entryKey: String, attach: String): ByteArray? =
        cache[thumbKey(entryKey, attach)]?.thumb?.takeIf { it.isNotEmpty() }?.let { Base64.decode(it, Base64.NO_WRAP) }

    /** Any one preview picture of an entry, for the day list. */
    @Synchronized
    fun firstThumb(entryKey: String): ByteArray? {
        val prefix = THUMB + entryKey + "/"
        val e = cache.entries.filter { it.key.startsWith(prefix) }.minByOrNull { it.key } ?: return null
        return e.value.thumb.takeIf { it.isNotEmpty() }?.let { Base64.decode(it, Base64.NO_WRAP) }
    }

    @Synchronized
    fun setThumb(ctx: Context, entryKey: String, attach: String, jpeg: ByteArray) {
        if (Session.labelKey == null) return
        cache[thumbKey(entryKey, attach)] = Label("", "", Base64.encodeToString(jpeg, Base64.NO_WRAP))
        persist(ctx)
    }

    @Synchronized
    fun removeThumb(ctx: Context, entryKey: String, attach: String) {
        if (Session.labelKey == null) return
        if (cache.remove(thumbKey(entryKey, attach)) != null) persist(ctx)
    }

    @Synchronized
    fun removeThumbs(ctx: Context, entryKey: String) {
        if (Session.labelKey == null) return
        val prefix = THUMB + entryKey + "/"
        val ks = cache.keys.filter { it.startsWith(prefix) }
        if (ks.isNotEmpty()) {
            ks.forEach { cache.remove(it) }
            persist(ctx)
        }
    }

    @Synchronized
    fun set(ctx: Context, key: String, title: String, note: String) {
        if (title.isBlank() && note.isBlank()) cache.remove(key) else cache[key] = Label(title.trim(), note.trim())
        persist(ctx)
    }

    @Synchronized
    fun remove(ctx: Context, key: String) {
        if (cache.remove(key) != null) persist(ctx)
    }

    /** Removes every title and note from this app. Entries are not touched, and saved exports are kept. */
    @Synchronized
    fun clearAll(ctx: Context) {
        cache = HashMap()
        storeFile(ctx).delete()
    }

    fun exportDir(ctx: Context): File = File(ctx.filesDir, EXPORT_DIR).also { it.mkdirs() }

    fun listExports(ctx: Context): List<File> =
        (exportDir(ctx).listFiles()?.filter { it.name.endsWith(".cjx") } ?: emptyList()).sortedByDescending { it.name }

    /** Writes an encrypted copy of the list into the app's private folder. It has its own salt, so it opens on any install. */
    @Synchronized
    fun export(ctx: Context, pass: String): File {
        val s = ByteArray(16).also { rng.nextBytes(it) }
        val blob = seal(XMAGIC, s, kdf(pass, s), toJson(cache))
        val name = "labels_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".cjx"
        val f = File(exportDir(ctx), name)
        f.writeBytes(blob)
        return f
    }

    /** Decodes an exported list and merges it in. Imported titles replace existing ones for the same entry. */
    @Synchronized
    fun importFrom(ctx: Context, bytes: ByteArray, pass: String): Int {
        require(bytes.size > 4 + 16 + 12 + 16 && bytes.copyOfRange(0, 4).contentEquals(XMAGIC)) { "This is not a label export" }
        val s = bytes.copyOfRange(4, 20)
        val map = try {
            fromJson(unseal(XMAGIC, kdf(pass, s), bytes.copyOfRange(20, 32), bytes.copyOfRange(32, bytes.size)))
        } catch (e: Exception) {
            throw IllegalArgumentException("Wrong passphrase, or the file is damaged")
        }
        cache.putAll(map)
        persist(ctx)
        return map.size
    }
}
