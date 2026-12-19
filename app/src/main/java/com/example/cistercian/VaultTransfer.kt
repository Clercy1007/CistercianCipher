package com.example.cistercian

import java.net.URI
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * An exported copy of the vault, encrypted under its own passphrase and/or key card (chosen at export), so it can be kept as a
 * backup or moved to another phone. Layout: "CJE1", flags, 16-byte salt, 12-byte nonce, AES-256-GCM of the vault JSON.
 */
object VaultExport {
    private val MAGIC = "CJE1".toByteArray()
    private val rng = SecureRandom()

    fun isExport(b: ByteArray): Boolean = b.size > 4 + 1 + 16 + 12 + 16 && b.copyOfRange(0, 4).contentEquals(MAGIC)

    fun flags(b: ByteArray): Int = b[4].toInt()

    fun seal(items: List<VaultItem>, pass: String?, card: ByteArray?): ByteArray {
        val flags = (if (pass != null) VaultStore.FLAG_PASS else 0) or (if (card != null) VaultStore.FLAG_CARD else 0)
        require(flags != 0) { "Choose a passphrase, a key card, or both" }
        val salt = ByteArray(16).also { rng.nextBytes(it) }
        val key = VaultStore.derive(pass, card, salt, flags, "CJE1-export")
        val header = MAGIC + byteArrayOf(flags.toByte()) + salt
        val nonce = ByteArray(12).also { rng.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        c.updateAAD(header)
        key.fill(0)
        return header + nonce + c.doFinal(VaultJson.write(items).toByteArray(Charsets.UTF_8))
    }

    fun open(b: ByteArray, pass: String?, card: ByteArray?): List<VaultItem> {
        require(isExport(b)) { "This is not an exported vault file" }
        val flags = flags(b)
        if ((flags and VaultStore.FLAG_PASS) != 0) require(pass != null) { "This file needs its passphrase" }
        if ((flags and VaultStore.FLAG_CARD) != 0) require(card != null) { "This file needs its key card" }
        val salt = b.copyOfRange(5, 21)
        val key = VaultStore.derive(
            if ((flags and VaultStore.FLAG_PASS) != 0) pass else null,
            if ((flags and VaultStore.FLAG_CARD) != 0) card else null, salt, flags, "CJE1-export"
        )
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, b.copyOfRange(21, 33)))
        c.updateAAD(b.copyOfRange(0, 21))
        key.fill(0)
        val plain = try {
            c.doFinal(b, 33, b.size - 33)
        } catch (e: Exception) {
            throw IllegalArgumentException("Wrong passphrase or key card, or the file is damaged")
        }
        return VaultJson.read(String(plain, Charsets.UTF_8))
    }
}

/** Reading and writing comma-separated files, the format most password managers can export and import. */
object Csv {
    fun quote(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    fun write(rows: List<List<String>>): String = rows.joinToString("\r\n") { r -> r.joinToString(",") { quote(it) } } + "\r\n"

    /** Splits text into rows of fields, handling quotes, doubled quotes and line breaks inside quotes. */
    fun parse(text0: String): List<List<String>> {
        val text = text0.removePrefix("\uFEFF")
        val first = text.lineSequence().firstOrNull() ?: ""
        val delim = listOf(',', ';', '\t').maxByOrNull { d -> first.count { it == d } }?.takeIf { first.contains(it) } ?: ','
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        fun endField() { row.add(sb.toString()); sb.setLength(0) }
        fun endRow() {
            endField()
            if (!(row.size == 1 && row[0].isEmpty())) rows.add(row)
            row = ArrayList()
        }
        while (i < text.length) {
            val ch = text[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') { sb.append('"'); i++ } else inQuotes = false
                } else {
                    sb.append(ch)
                }
            } else {
                when {
                    ch == '"' && sb.isEmpty() -> inQuotes = true
                    ch == delim -> endField()
                    ch == '\r' -> { if (i + 1 < text.length && text[i + 1] == '\n') i++; endRow() }
                    ch == '\n' -> endRow()
                    else -> sb.append(ch)
                }
            }
            i++
        }
        if (sb.isNotEmpty() || row.isNotEmpty()) endRow()
        return rows
    }
}

/** Turns CSV files from common password managers into vault items, and the vault into a plain CSV. */
object VaultCsv {
    private val TITLE = listOf("name", "title", "account", "account name", "entry", "label")
    private val URL = listOf("url", "website", "login_uri", "web site", "site", "login uri", "origin", "web address")
    private val USER = listOf("username", "login_username", "user", "login name", "login", "user name", "email", "e-mail")
    private val PASS = listOf("password", "login_password", "pass", "passwd")
    private val NOTES = listOf("note", "notes", "extra", "comments", "comment")
    private val TAGS = listOf("tags", "folder", "group", "grouping", "category")
    private val FAV = listOf("favorite", "fav", "favourite")
    private val TYPE = listOf("type")
    private val TOTP = listOf("totp", "login_totp", "otpauth", "one-time password", "otp")

    private fun idx(header: List<String>, names: List<String>): Int {
        for (n in names) {
            val i = header.indexOf(n)
            if (i >= 0) return i
        }
        return -1
    }

    private fun host(url: String): String = runCatching {
        val u = if (url.contains("://")) url else "https://$url"
        URI(u).host?.removePrefix("www.") ?: ""
    }.getOrDefault("")

    /** Items from a CSV. The columns are recognised by their headings, in the style of Chrome, Firefox, Bitwarden, 1Password, LastPass or KeePass. */
    fun parse(text: String): List<VaultItem> {
        val rows = Csv.parse(text)
        require(rows.size >= 2) { "That file has no rows to import" }
        val header = rows[0].map { it.trim().lowercase() }
        val ti = idx(header, TITLE)
        val ui = idx(header, URL)
        val ni = idx(header, USER)
        val pi = idx(header, PASS)
        val oi = idx(header, NOTES)
        val gi = idx(header, TAGS)
        val fi = idx(header, FAV)
        val yi = idx(header, TYPE)
        val xi = idx(header, TOTP)
        require(pi >= 0 || ni >= 0 || ti >= 0) { "I could not recognise the columns in that file. Expected headings such as name, url, username and password." }
        val now = System.currentTimeMillis()
        val out = ArrayList<VaultItem>()
        for (r in rows.drop(1)) {
            fun cell(i: Int): String = if (i >= 0 && i < r.size) r[i].trim() else ""
            val url = cell(ui).lineSequence().firstOrNull()?.trim() ?: ""
            val user = cell(ni)
            val pass = if (pi >= 0 && pi < r.size) r[pi] else ""
            val notes = if (oi >= 0 && oi < r.size) r[oi] else ""
            var title = cell(ti)
            if (title.isBlank()) title = host(url).ifBlank { user.ifBlank { "Imported item" } }
            val typeCell = cell(yi).lowercase()
            val isNote = typeCell.contains("note") || (user.isEmpty() && pass.isEmpty() && url.isEmpty() && notes.isNotEmpty())
            val fields = ArrayList<VaultField>()
            val totp = cell(xi)
            if (totp.isNotEmpty()) fields.add(VaultField("One-time password", totp, true))
            if (user.isEmpty() && pass.isEmpty() && url.isEmpty() && notes.isEmpty() && title == "Imported item") continue
            out.add(
                VaultItem(
                    id = newVaultId(), type = if (isNote) VaultTypes.NOTE else VaultTypes.LOGIN, title = title,
                    username = if (isNote) "" else user, password = if (isNote) "" else pass, url = if (isNote) "" else url,
                    notes = notes, tags = cell(gi), fields = fields,
                    favorite = cell(fi).lowercase().let { it == "1" || it == "true" || it == "yes" },
                    created = now, modified = now
                )
            )
        }
        require(out.isNotEmpty()) { "Nothing in that file could be imported" }
        return out
    }

    /** A plain, unencrypted CSV in the layout Chrome, Edge and Firefox accept: name, url, username, password, note. */
    fun write(items: List<VaultItem>): String {
        val rows = ArrayList<List<String>>()
        rows.add(listOf("name", "url", "username", "password", "note"))
        for (i in items) {
            val note = StringBuilder(i.notes)
            if (i.tags.isNotBlank()) note.append(if (note.isEmpty()) "" else "\n").append("Tags: ").append(i.tags)
            for (f in i.fields) note.append(if (note.isEmpty()) "" else "\n").append(f.label).append(": ").append(f.value)
            rows.add(listOf(i.title, i.url, i.username, i.password, note.toString()))
        }
        return Csv.write(rows)
    }

    private fun key(i: VaultItem) = i.title.lowercase() + "|" + i.username.lowercase() + "|" + i.url.lowercase() + "|" + i.password

    /** How many of [incoming] are already in the open vault (same title, username, web address and password). */
    fun countDuplicates(incoming: List<VaultItem>): Int {
        val have = VaultSession.items.map { key(it) }.toHashSet()
        return incoming.count { key(it) in have }
    }

    /** Adds items to the open vault. Returns (added, skipped as duplicates). The caller saves the vault afterwards. */
    fun merge(incoming: List<VaultItem>, skipDuplicates: Boolean): Pair<Int, Int> {
        val have = VaultSession.items.map { key(it) }.toHashSet()
        var added = 0
        var skipped = 0
        for (i in incoming) {
            if (skipDuplicates && key(i) in have) { skipped++; continue }
            VaultSession.items.add(i.copy(id = newVaultId()))
            have.add(key(i))
            added++
        }
        return Pair(added, skipped)
    }
}
