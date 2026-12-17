package com.example.cistercian

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The app's own file provider, so a different provider class does not clash with one that may already exist. */
class JournalShareProvider : FileProvider()

/** Helpers for the Android share menu. Files made for sharing live in the cache and are removed again after an hour. */
object ShareUtil {
    const val NEEDS_PROVIDER = "Sharing a file the app makes (a ZIP or a decoded copy) needs a one-time addition to the app's manifest. See Help, Sharing."

    private fun dir(ctx: Context): File = File(ctx.cacheDir, "share").also { it.mkdirs() }

    fun newFile(ctx: Context, name: String): File {
        val safe = name.replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "file" }
        val f = File(dir(ctx), safe)
        return if (f.exists()) File(dir(ctx), System.currentTimeMillis().toString() + "_" + safe) else f
    }

    fun cleanup(ctx: Context, maxAgeMs: Long = 3_600_000L) {
        val now = System.currentTimeMillis()
        File(ctx.cacheDir, "share").listFiles()?.forEach { if (now - it.lastModified() > maxAgeMs) runCatching { it.delete() } }
    }

    fun mimeFor(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    /** Opens the share menu for one or more content addresses that the app can already read. */
    fun shareUris(ctx: Context, uris: List<Uri>, mime: String, title: String) {
        val send = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply { putExtra(Intent.EXTRA_STREAM, uris[0]) }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply { putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris)) }
        }
        send.type = mime
        val clip = ClipData.newRawUri("", uris[0])
        for (i in 1 until uris.size) clip.addItem(ClipData.Item(uris[i]))
        send.clipData = clip
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val chooser = Intent.createChooser(send, title)
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(chooser)
    }

    /** Shares a file the app made in its cache, through the app's file provider. */
    fun shareFile(ctx: Context, f: File, mime: String, title: String) {
        val uri = try {
            FileProvider.getUriForFile(ctx, ctx.packageName + ".journalshare", f)
        } catch (e: IllegalArgumentException) {
            throw IllegalStateException(NEEDS_PROVIDER)
        }
        shareUris(ctx, listOf(uri), mime, title)
    }

    /** Packs cipher images into one ZIP in the cache. */
    fun zipImages(ctx: Context, files: List<DocumentFile>): File {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val out = newFile(ctx, "cipher_images_$stamp.zip")
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            val used = HashSet<String>()
            for (f in files) {
                var n = f.name ?: "image.png"
                if (!used.add(n)) { n = "${used.size}_$n"; used.add(n) }
                z.putNextEntry(ZipEntry(n))
                ctx.contentResolver.openInputStream(f.uri)?.use { it.copyTo(z) }
                z.closeEntry()
            }
        }
        return out
    }
}
