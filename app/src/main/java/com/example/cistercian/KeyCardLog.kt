package com.example.cistercian

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * An encrypted history of key card use: which card (by name and a short fingerprint), what it was used for, and whether
 * it worked. Kept in the app's private storage, encrypted with the same key as the titles and notes, so it can only be
 * read while the journal is unlocked. A card is identified by a fingerprint of its secret, never by the secret itself.
 */
object KeyCardLog {
    private const val FILE = "keycard_log.enc"
    private const val MAX_EVENTS = 2000
    private val MAGIC = "CJK1".toByteArray()
    private val rng = SecureRandom()

    class Event(val t: Long, val id: String, val op: String, val target: String, val ok: Boolean, val note: String)
    class Data(val names: MutableMap<String, String>, val events: MutableList<Event>)

    fun idOf(card: ByteArray): String {
        val d = MessageDigest.getInstance("SHA-256").digest("CJK-card-id".toByteArray() + card)
        return "KC-" + d.take(4).joinToString("") { "%02X".format(it) }
    }

    private fun file(ctx: Context) = File(ctx.filesDir, FILE)

    @Synchronized
    fun read(ctx: Context): Data {
        val key = Session.labelKey ?: return Data(HashMap(), ArrayList())
        val f = file(ctx)
        if (!f.exists()) return Data(HashMap(), ArrayList())
        return try {
            val b = f.readBytes()
            require(b.size > 4 + 12 + 16 && b.copyOfRange(0, 4).contentEquals(MAGIC))
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, b.copyOfRange(4, 16)))
            c.updateAAD(MAGIC)
            val o = JSONObject(String(c.doFinal(b, 16, b.size - 16), Charsets.UTF_8))
            val names = HashMap<String, String>()
            val no = o.optJSONObject("names")
            if (no != null) {
                val it = no.keys()
                while (it.hasNext()) { val k = it.next(); names[k] = no.optString(k) }
            }
            val events = ArrayList<Event>()
            val ea = o.optJSONArray("events") ?: JSONArray()
            for (i in 0 until ea.length()) {
                val j = ea.getJSONObject(i)
                events.add(Event(j.optLong("t"), j.optString("i"), j.optString("o"), j.optString("g"), j.optBoolean("k"), j.optString("n")))
            }
            Data(names, events)
        } catch (e: Exception) {
            Data(HashMap(), ArrayList())
        }
    }

    @Synchronized
    fun write(ctx: Context, d: Data) {
        val key = Session.labelKey ?: return
        val o = JSONObject()
        val no = JSONObject()
        for ((k, v) in d.names) no.put(k, v)
        o.put("names", no)
        val ea = JSONArray()
        for (e in d.events.takeLast(MAX_EVENTS)) {
            ea.put(JSONObject().put("t", e.t).put("i", e.id).put("o", e.op).put("g", e.target).put("k", e.ok).put("n", e.note))
        }
        o.put("events", ea)
        val nonce = ByteArray(12).also { rng.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        c.updateAAD(MAGIC)
        val blob = MAGIC + nonce + c.doFinal(o.toString().toByteArray(Charsets.UTF_8))
        val tmp = File(ctx.filesDir, "$FILE.tmp")
        tmp.writeBytes(blob)
        if (!tmp.renameTo(file(ctx))) {
            tmp.copyTo(file(ctx), overwrite = true)
            tmp.delete()
        }
    }

    /** Adds one line to the history. Does nothing when no key card was used or the journal is locked. */
    fun record(ctx: Context, card: ByteArray?, op: String, target: String, ok: Boolean, note: String = "") {
        if (card == null || Session.labelKey == null) return
        runCatching {
            synchronized(this) {
                val d = read(ctx)
                d.events.add(Event(System.currentTimeMillis(), idOf(card), op, target, ok, note.take(160)))
                write(ctx, d)
            }
        }
    }

    fun setName(ctx: Context, card: ByteArray, name: String) {
        if (name.isBlank() || Session.labelKey == null) return
        runCatching {
            synchronized(this) {
                val d = read(ctx)
                d.names[idOf(card)] = name.trim().take(60)
                write(ctx, d)
            }
        }
    }

    fun nameOf(ctx: Context, card: ByteArray): String? = read(ctx).names[idOf(card)]

    fun clear(ctx: Context) {
        file(ctx).delete()
    }
}

/** Shows the key card history, newest first. */
@Composable
fun KeyCardLogDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val data = remember(tick) { KeyCardLog.read(ctx) }
    val fmt = remember { SimpleDateFormat("MMM d, yyyy h:mm a", Locale.getDefault()) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Key card history") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (data.events.isEmpty()) Text("Nothing recorded yet. Uses of a key card appear here while the journal is unlocked.")
                for (e in data.events.asReversed().take(200)) {
                    val name = data.names[e.id]
                    val card = if (name != null) "$name (${e.id})" else "unnamed card (${e.id})"
                    Text(
                        fmt.format(Date(e.t)) + "\n" + card + "\n" + e.op + ": " + e.target + "\n" +
                            (if (e.ok) "Worked" else "Failed" + (if (e.note.isNotBlank()) ": " + e.note else ""))
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        dismissButton = { TextButton(onClick = { KeyCardLog.clear(ctx); tick++ }) { Text("Clear history") } }
    )
}
