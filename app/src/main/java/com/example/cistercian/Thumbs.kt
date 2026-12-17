package com.example.cistercian

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.ByteArrayOutputStream

/** Small preview pictures of video logs. They are kept inside the encrypted titles and notes file, never next to the entry. */
object Thumbs {
    private const val WIDTH = 240

    fun fromFile(path: String): ByteArray? = make { it.setDataSource(path) }

    fun fromBytes(bytes: ByteArray): ByteArray? = make { it.setDataSource(BytesSource(bytes)) }

    private fun make(setup: (MediaMetadataRetriever) -> Unit): ByteArray? {
        val r = MediaMetadataRetriever()
        return try {
            setup(r)
            val bmp = r.getFrameAtTime(500_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: r.getFrameAtTime(0) ?: return null
            val h = (bmp.height.toLong() * WIDTH / bmp.width).toInt().coerceAtLeast(1)
            val small = Bitmap.createScaledBitmap(bmp, WIDTH, h, true)
            val out = ByteArrayOutputStream()
            small.compress(Bitmap.CompressFormat.JPEG, 70, out)
            if (small !== bmp) small.recycle()
            bmp.recycle()
            out.toByteArray()
        } catch (e: Exception) {
            null
        } finally {
            runCatching { r.release() }
        }
    }

    fun decode(bytes: ByteArray): ImageBitmap? = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
}
