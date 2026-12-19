package com.example.cistercian

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class VaultField(val label: String, val value: String, val secret: Boolean)

/** One stored item. [type] is "login" or "note". Tags are comma separated. */
data class VaultItem(
    val id: String,
    val type: String,
    val title: String,
    val username: String,
    val password: String,
    val url: String,
    val notes: String,
    val tags: String,
    val fields: List<VaultField>,
    val favorite: Boolean,
    val created: Long,
    val modified: Long
)

object VaultTypes {
    const val LOGIN = "login"
    const val NOTE = "note"
}

fun newVaultId(): String = UUID.randomUUID().toString()

/** The vault's contents as versioned JSON, so later versions can add fields and item types without breaking old files. */
object VaultJson {
    fun write(items: List<VaultItem>): String {
        val arr = JSONArray()
        for (i in items) {
            val f = JSONArray()
            for (x in i.fields) f.put(JSONObject().put("l", x.label).put("v", x.value).put("s", x.secret))
            arr.put(
                JSONObject()
                    .put("id", i.id).put("type", i.type).put("title", i.title).put("user", i.username).put("pass", i.password)
                    .put("url", i.url).put("notes", i.notes).put("tags", i.tags).put("fields", f).put("fav", i.favorite)
                    .put("created", i.created).put("modified", i.modified)
            )
        }
        return JSONObject().put("format", "cj-vault").put("version", 1).put("items", arr).toString()
    }

    fun read(json: String): List<VaultItem> {
        val root = JSONObject(json)
        val arr = root.optJSONArray("items") ?: JSONArray()
        val out = ArrayList<VaultItem>()
        for (n in 0 until arr.length()) {
            val j = arr.getJSONObject(n)
            val fa = j.optJSONArray("fields") ?: JSONArray()
            val fields = ArrayList<VaultField>()
            for (k in 0 until fa.length()) {
                val f = fa.getJSONObject(k)
                fields.add(VaultField(f.optString("l"), f.optString("v"), f.optBoolean("s")))
            }
            out.add(
                VaultItem(
                    id = j.optString("id").ifBlank { newVaultId() },
                    type = j.optString("type", VaultTypes.LOGIN),
                    title = j.optString("title"), username = j.optString("user"), password = j.optString("pass"),
                    url = j.optString("url"), notes = j.optString("notes"), tags = j.optString("tags"),
                    fields = fields, favorite = j.optBoolean("fav"),
                    created = j.optLong("created"), modified = j.optLong("modified")
                )
            )
        }
        return out
    }
}
