package com.example.cistercian

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.time.LocalDate
import java.time.LocalTime

/** One saved entry: a folder holding the chunk images plus any attached files and voice memos. */
class EntryInfo(
    val folder: DocumentFile,
    val time: String,
    val mode: Mode,
    val chunks: Int,
    val files: Int,
    val voices: Int,
    val videos: Int,
    val key: String,
    /** Locked to the phone that made it: needs the passphrase and a scan on that phone. */
    val deviceLocked: Boolean = false
)

/**
 * Everything the journal saves goes into the folder the user picked, laid out as
 * CistercianJournal/YYYY/MM/DD/entry_HHmmss_mode/ . The date and mode are in the path so the calendar
 * can show entries without decrypting anything.
 */
object JournalStore {
    private const val PREFS = "journal_prefs"
    private const val K_TREE = "tree_uri"
    const val ROOT = "CistercianJournal"
    private val ENTRY = Regex("entry_(\\d{6})_(secure|ultimate|visible|puzzle)(_dev)?")

    /** 24-hour HHmmss from an entry folder name, as a 12-hour time with AM or PM. */
    private fun time12(hhmmss: String): String =
        LocalTime.of(hhmmss.substring(0, 2).toInt(), hhmmss.substring(2, 4).toInt())
            .format(java.time.format.DateTimeFormatter.ofPattern("h:mm a"))

    /** The hidden folder (a leading dot, plus a .nomedia marker) beside KeyCards that holds the password vault. */
    fun vaultDir(ctx: Context, create: Boolean): DocumentFile? {
        val r = root(ctx, create) ?: return null
        val d = child(r, ".vault", create) ?: return null
        if (create && d.findFile(".nomedia") == null) runCatching { d.createFile("application/octet-stream", ".nomedia") }
        return d
    }

    /** The folder inside the journal folder where key card images can be saved. */
    fun keyCardDir(ctx: Context, create: Boolean): DocumentFile? {
        val r = root(ctx, create) ?: return null
        return child(r, "KeyCards", create)
    }

    /** The path that ties a title and note to an entry. */
    fun keyFor(date: LocalDate, entryName: String): String =
        "%04d/%02d/%02d/%s".format(date.year, date.monthValue, date.dayOfMonth, entryName)

    fun isImage(n: String): Boolean {
        val l = n.lowercase()
        return l.endsWith(".png") || l.endsWith(".jpg") || l.endsWith(".jpeg") || l.endsWith(".webp")
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun treeUri(ctx: Context): Uri? = prefs(ctx).getString(K_TREE, null)?.let { Uri.parse(it) }

    fun setTree(ctx: Context, uri: Uri) {
        ctx.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        prefs(ctx).edit().putString(K_TREE, uri.toString()).apply()
    }

    private fun treeDoc(ctx: Context): DocumentFile? {
        val t = treeUri(ctx) ?: return null
        return DocumentFile.fromTreeUri(ctx, t)
    }

    /** True when a folder was chosen and the app can still read and write it. */
    fun folderOk(ctx: Context): Boolean {
        val d = treeDoc(ctx) ?: return false
        return d.exists() && d.canWrite()
    }

    fun folderLabel(ctx: Context): String? = treeDoc(ctx)?.name

    private fun child(parent: DocumentFile, name: String, create: Boolean): DocumentFile? {
        val f = parent.findFile(name)
        if (f != null && f.isDirectory) return f
        return if (create) parent.createDirectory(name) else null
    }

    private fun root(ctx: Context, create: Boolean): DocumentFile? {
        val base = treeDoc(ctx) ?: return null
        return child(base, ROOT, create)
    }

    fun dayDir(ctx: Context, date: LocalDate, create: Boolean): DocumentFile? {
        val r = root(ctx, create) ?: return null
        val y = child(r, "%04d".format(date.year), create) ?: return null
        val m = child(y, "%02d".format(date.monthValue), create) ?: return null
        return child(m, "%02d".format(date.dayOfMonth), create)
    }

    /** Creates the folder for a new entry (used by the entry screen in the next stage). */
    fun newEntryDir(ctx: Context, date: LocalDate, time: LocalTime, mode: Mode, deviceLocked: Boolean = false): DocumentFile? {
        val day = dayDir(ctx, date, true) ?: return null
        val name = "entry_%02d%02d%02d_%s".format(time.hour, time.minute, time.second, mode.name.lowercase()) + (if (deviceLocked) "_dev" else "")
        return day.createDirectory(name)
    }

    /** Day of month -> number of entries, for one month. Days with no entries are left out. */
    fun monthCounts(ctx: Context, year: Int, month: Int): Map<Int, Int> {
        val r = root(ctx, false) ?: return emptyMap()
        val y = child(r, "%04d".format(year), false) ?: return emptyMap()
        val m = child(y, "%02d".format(month), false) ?: return emptyMap()
        val out = HashMap<Int, Int>()
        for (d in m.listFiles()) {
            val day = d.name?.toIntOrNull() ?: continue
            if (!d.isDirectory) continue
            val n = d.listFiles().count { it.isDirectory && ENTRY.matches(it.name ?: "") }
            if (n > 0) out[day] = n
        }
        return out
    }

    fun entries(ctx: Context, date: LocalDate): List<EntryInfo> {
        val day = dayDir(ctx, date, false) ?: return emptyList()
        val list = ArrayList<EntryInfo>()
        for (e in day.listFiles()) {
            val name = e.name ?: continue
            val m = ENTRY.matchEntire(name) ?: continue
            if (!e.isDirectory) continue
            val hhmmss = m.groupValues[1]
            val mode = Mode.valueOf(m.groupValues[2].uppercase())
            var chunks = 0
            var files = 0
            var voices = 0
            var videos = 0
            for (f in e.listFiles()) {
                val fn = f.name ?: continue
                when {
                    isImage(fn) && !fn.contains("sheet") -> chunks++
                    fn.endsWith(".enc") && fn.contains("_voice") -> voices++
                    fn.endsWith(".enc") && fn.contains("_video") -> videos++
                    fn.endsWith(".enc") && fn.contains("_file") -> files++
                }
            }
            list.add(EntryInfo(e, time12(hhmmss), mode, chunks, files, voices, videos, keyFor(date, name), m.groupValues[3].isNotEmpty()))
        }
        return list.sortedBy { it.time }
    }
}
