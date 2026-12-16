package com.example.cistercian

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.Segmenter
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

/** Thrown inside [VideoBackground.process] when the user chose to skip further improvement. */
class StopRequested : Exception("stopped")

/** Shared state for progressive quality steps: whether steps are running, and a request to skip the rest. */
object Progressive {
    @Volatile var stopRequested = false
    var active by androidx.compose.runtime.mutableStateOf(false)
}

/** The background chosen for a video log: type 1 color, 2 blur, 3 picture. */
class BgSpec(val type: Int, val color: Int, val picture: String, val fit: Int = 0)

val FIT_NAMES = listOf("Fill", "Whole", "Width", "Height", "Stretch")

/**
 * How a picture of size pw by ph is placed in a frame of size fw by fh. Returns source left, top, right, bottom followed by
 * destination left, top, right, bottom. Fit 0 fills the frame and crops, 1 shows the whole picture, 2 matches the width,
 * 3 matches the height, 4 stretches. Uncovered areas show the background color.
 */
fun fitRects(pw: Int, ph: Int, fw: Int, fh: Int, fit: Int): IntArray = when (fit) {
    4 -> intArrayOf(0, 0, pw, ph, 0, 0, fw, fh)
    0 -> {
        val s = maxOf(fw.toFloat() / pw, fh.toFloat() / ph)
        val sw = (fw / s).toInt().coerceAtMost(pw)
        val sh = (fh / s).toInt().coerceAtMost(ph)
        val sl = (pw - sw) / 2
        val st = (ph - sh) / 2
        intArrayOf(sl, st, sl + sw, st + sh, 0, 0, fw, fh)
    }
    1 -> {
        val s = minOf(fw.toFloat() / pw, fh.toFloat() / ph)
        val dw = (pw * s).toInt()
        val dh = (ph * s).toInt()
        val dl = (fw - dw) / 2
        val dt = (fh - dh) / 2
        intArrayOf(0, 0, pw, ph, dl, dt, dl + dw, dt + dh)
    }
    2 -> {
        val s = fw.toFloat() / pw
        val dh = (ph * s).toInt()
        if (dh <= fh) {
            val dt = (fh - dh) / 2
            intArrayOf(0, 0, pw, ph, 0, dt, fw, dt + dh)
        } else {
            val sh = (fh / s).toInt().coerceAtMost(ph)
            val st = (ph - sh) / 2
            intArrayOf(0, st, pw, st + sh, 0, 0, fw, fh)
        }
    }
    else -> {
        val s = fh.toFloat() / ph
        val dw = (pw * s).toInt()
        if (dw <= fw) {
            val dl = (fw - dw) / 2
            intArrayOf(0, 0, pw, ph, dl, 0, dl + dw, fh)
        } else {
            val sw = (fw / s).toInt().coerceAtMost(pw)
            val sl = (pw - sw) / 2
            intArrayOf(sl, 0, sl + sw, ph, 0, 0, fw, fh)
        }
    }
}

/** One low-resolution "how much is background" picture (255 = background), taken during recording. */
class MaskFrame(val tNs: Long, val data: ByteArray)

class MaskTrack {
    val frames = ArrayList<MaskFrame>()

    /** The mask at a time, blended between the two nearest frames; null if the track is empty. */
    fun at(tNs: Long): ByteArray? {
        if (frames.isEmpty()) return null
        var lo = 0
        var hi = frames.size - 1
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (frames[mid].tNs < tNs) lo = mid + 1 else hi = mid
        }
        val b = frames[lo]
        if (lo == 0 || frames[lo].tNs <= tNs) return b.data
        val a = frames[lo - 1]
        val span = (b.tNs - a.tNs).coerceAtLeast(1L)
        val f = ((tNs - a.tNs).toFloat() / span).coerceIn(0f, 1f)
        return ByteArray(a.data.size) { i ->
            (((a.data[i].toInt() and 255) * (1f - f) + (b.data[i].toInt() and 255) * f).toInt()).toByte()
        }
    }

    companion object { const val SIDE = 128 }
}

/** Keeps the live masks of a fresh recording until it is saved, keyed by the recording's temporary file. */
object MaskStore {
    class Captured(val bg: BgSpec, val track: MaskTrack?)

    private val map = ConcurrentHashMap<String, Captured>()
    fun put(path: String, bg: BgSpec, track: MaskTrack?) { map[path] = Captured(bg, track) }
    fun take(path: String): Captured? = map.remove(path)
    fun drop(path: String) { map.remove(path) }
    fun clear() = map.clear()
}

/**
 * Replaces the background of a recorded video, frame by frame, and writes a new MP4 (the audio is copied unchanged).
 * Each frame is decoded, blended with the background using a person mask, and re-encoded. The masks come from the
 * live recording when they are available, lined up with the video by a quick probe; otherwise every frame is segmented.
 */
object VideoBackground {
    private const val TIMEOUT = 10_000L
    private val SHIFT_STEP_NS = 33_000_000L

    private class MaskData(val bytes: ByteArray, val w: Int, val h: Int)

    private fun backness(conf: Float): Int {
        val t = (((1f - conf) - 0.2f) / 0.6f).coerceIn(0f, 1f)
        return (t * t * (3f - 2f * t) * 255f).toInt()
    }

    private fun readPlane(p: Image.Plane, w: Int, h: Int, out: ByteArray) {
        val buf = p.buffer
        val rs = p.rowStride
        val ps = p.pixelStride
        if (ps == 1) {
            for (y in 0 until h) {
                buf.position(y * rs)
                buf.get(out, y * w, w)
            }
        } else {
            for (y in 0 until h) for (x in 0 until w) out[y * w + x] = buf.get(y * rs + x * ps)
        }
    }

    private fun writePlane(p: Image.Plane, w: Int, h: Int, src: ByteArray) {
        val buf = p.buffer
        val rs = p.rowStride
        val ps = p.pixelStride
        if (ps == 1) {
            for (y in 0 until h) {
                buf.position(y * rs)
                buf.put(src, y * w, w)
            }
        } else {
            for (y in 0 until h) for (x in 0 until w) buf.put(y * rs + x * ps, src[y * w + x])
        }
    }

    private fun toNv21(y: ByteArray, u: ByteArray, v: ByteArray, w: Int, h: Int): ByteArray {
        val out = ByteArray(w * h + 2 * ((w + 1) / 2) * ((h + 1) / 2))
        System.arraycopy(y, 0, out, 0, w * h)
        var o = w * h
        for (i in u.indices) {
            out[o++] = v[i]
            out[o++] = u[i]
        }
        return out
    }

    private fun maskFrom(seg: Segmenter, input: InputImage): MaskData {
        val m = Tasks.await(seg.process(input))
        val buf = m.buffer
        buf.rewind()
        val bytes = ByteArray(m.width * m.height) { backness(buf.float).toByte() }
        return MaskData(bytes, m.width, m.height)
    }

    private fun newSegmenter(): Segmenter = Segmentation.getClient(
        SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.STREAM_MODE)
            .enableRawSizeMask()
            .build()
    )

    /** Finds how much later than the recording's start the video's first frame really began, by comparing a few probe frames. */
    private fun calibrate(input: File, track: MaskTrack, seg: Segmenter, durUs: Long): Long? {
        if (track.frames.size < 10 || durUs <= 0) return null
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(input.absolutePath)
            val shifts = (-3..24).map { it * SHIFT_STEP_NS }
            val errs = DoubleArray(shifts.size)
            var used = 0
            for (k in 1..5) {
                val tUs = durUs * k / 6
                val bmp = r.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST) ?: continue
                val md = try { maskFrom(seg, InputImage.fromBitmap(bmp, 0)) } catch (e: Exception) { null } ?: continue
                bmp.recycle()
                for ((si, s) in shifts.withIndex()) {
                    val st = track.at(tUs * 1000 + s) ?: continue
                    var e = 0L
                    for (j in 0 until 32) for (i in 0 until 32) {
                        val a = md.bytes[(j * md.h / 32) * md.w + (i * md.w / 32)].toInt() and 255
                        val b = st[(j * MaskTrack.SIDE / 32) * MaskTrack.SIDE + (i * MaskTrack.SIDE / 32)].toInt() and 255
                        e += Math.abs(a - b)
                    }
                    errs[si] += e.toDouble()
                }
                used++
            }
            if (used < 3) return null
            var best = 0
            for (i in errs.indices) if (errs[i] < errs[best]) best = i
            val mean = errs.average()
            return if (errs[best] < 0.75 * mean) shifts[best] else null
        } catch (e: Exception) {
            return null
        } finally {
            r.release()
        }
    }

    private fun rgbToYuv(px: IntArray, w: Int, h: Int): Triple<ByteArray, ByteArray, ByteArray> {
        val y = ByteArray(w * h)
        val cw = (w + 1) / 2
        val ch = (h + 1) / 2
        val u = ByteArray(cw * ch)
        val v = ByteArray(cw * ch)
        for (j in 0 until h) for (i in 0 until w) {
            val c = px[j * w + i]
            val r = (c shr 16) and 255
            val g = (c shr 8) and 255
            val b = c and 255
            y[j * w + i] = (16 + ((66 * r + 129 * g + 25 * b + 128) shr 8)).coerceIn(16, 235).toByte()
        }
        for (j in 0 until ch) for (i in 0 until cw) {
            var r = 0
            var g = 0
            var b = 0
            var n = 0
            for (dj in 0..1) for (di in 0..1) {
                val jj = (2 * j + dj).coerceAtMost(h - 1)
                val ii = (2 * i + di).coerceAtMost(w - 1)
                val c = px[jj * w + ii]
                r += (c shr 16) and 255
                g += (c shr 8) and 255
                b += c and 255
                n++
            }
            r /= n; g /= n; b /= n
            u[j * cw + i] = (128 + ((-38 * r - 74 * g + 112 * b + 128) shr 8)).coerceIn(16, 240).toByte()
            v[j * cw + i] = (128 + ((112 * r - 94 * g - 18 * b + 128) shr 8)).coerceIn(16, 240).toByte()
        }
        return Triple(y, u, v)
    }

    /** The static background (color or picture) in the video's own orientation, as Y, U and V planes. */
    private fun staticBackground(bg: BgSpec, fw: Int, fh: Int, rotation: Int): Triple<ByteArray, ByteArray, ByteArray> {
        val uw = if (rotation % 180 == 0) fw else fh
        val uh = if (rotation % 180 == 0) fh else fw
        val up = Bitmap.createBitmap(uw, uh, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(up)
        canvas.drawColor(bg.color or (0xFF shl 24))
        if (bg.type == 3) {
            val pic = BitmapFactory.decodeFile(bg.picture.substringBefore('?'))
            if (pic != null) {
                val r = fitRects(pic.width, pic.height, uw, uh, bg.fit)
                canvas.drawBitmap(pic, Rect(r[0], r[1], r[2], r[3]), Rect(r[4], r[5], r[6], r[7]), null)
                pic.recycle()
            }
        }
        val m = Matrix().apply { postRotate(((360 - rotation) % 360).toFloat()) }
        val frameOriented = if (rotation == 0) up else Bitmap.createBitmap(up, 0, 0, uw, uh, m, true)
        val px = IntArray(fw * fh)
        frameOriented.getPixels(px, 0, fw, 0, 0, fw, fh)
        return rgbToYuv(px, fw, fh)
    }

    /** Turns an upright mask into an alpha plane in the video's own orientation and size (255 = background). */
    private fun alphaFor(md: ByteArray, mw: Int, mh: Int, fw: Int, fh: Int, rotation: Int): ByteArray {
        val a8 = Bitmap.createBitmap(mw, mh, Bitmap.Config.ALPHA_8)
        a8.copyPixelsFromBuffer(ByteBuffer.wrap(md))
        val rotated = if (rotation == 0) a8 else Bitmap.createBitmap(
            a8, 0, 0, mw, mh, Matrix().apply { postRotate(((360 - rotation) % 360).toFloat()) }, true
        )
        val scaled = Bitmap.createScaledBitmap(rotated, fw, fh, true)
        val rb = scaled.rowBytes
        val bb = ByteBuffer.allocate(rb * fh)
        scaled.copyPixelsToBuffer(bb)
        val raw = bb.array()
        val out = ByteArray(fw * fh)
        for (y in 0 until fh) System.arraycopy(raw, y * rb, out, y * fw, fw)
        if (scaled !== rotated) scaled.recycle()
        if (rotated !== a8) rotated.recycle()
        a8.recycle()
        return out
    }

    private fun blurPlane(src: ByteArray, w: Int, h: Int, f: Int): ByteArray {
        val sw = (w + f - 1) / f
        val sh = (h + f - 1) / f
        val sum = IntArray(sw * sh)
        val cnt = IntArray(sw * sh)
        for (y in 0 until h) {
            val row = (y / f) * sw
            for (x in 0 until w) {
                sum[row + x / f] += src[y * w + x].toInt() and 255
                cnt[row + x / f]++
            }
        }
        val small = IntArray(sw * sh) { sum[it] / maxOf(1, cnt[it]) }
        val out = ByteArray(w * h)
        for (y in 0 until h) {
            val fy = (y + 0.5f) / f - 0.5f
            val y0 = fy.toInt().coerceIn(0, sh - 1)
            val y1 = (y0 + 1).coerceAtMost(sh - 1)
            val wy = (fy - y0).coerceIn(0f, 1f)
            for (x in 0 until w) {
                val fx = (x + 0.5f) / f - 0.5f
                val x0 = fx.toInt().coerceIn(0, sw - 1)
                val x1 = (x0 + 1).coerceAtMost(sw - 1)
                val wx = (fx - x0).coerceIn(0f, 1f)
                val top = small[y0 * sw + x0] * (1f - wx) + small[y0 * sw + x1] * wx
                val bot = small[y1 * sw + x0] * (1f - wx) + small[y1 * sw + x1] * wx
                out[y * w + x] = (top * (1f - wy) + bot * wy).toInt().toByte()
            }
        }
        return out
    }

    private fun blend(fg: ByteArray, bgp: ByteArray, alpha: ByteArray?, w: Int, h: Int, chroma: Boolean, out: ByteArray) {
        if (!chroma) {
            for (i in 0 until w * h) {
                val al = alpha!![i].toInt() and 255
                out[i] = if (al == 0) fg[i] else (((fg[i].toInt() and 255) * (255 - al) + (bgp[i].toInt() and 255) * al + 127) / 255).toByte()
            }
        } else {
            val cw = (w + 1) / 2
            val ch = (h + 1) / 2
            for (j in 0 until ch) for (i in 0 until cw) {
                val k = j * cw + i
                val ai = (2 * j).coerceAtMost(h - 1) * w + (2 * i).coerceAtMost(w - 1)
                val al = alpha!![ai].toInt() and 255
                out[k] = if (al == 0) fg[k] else (((fg[k].toInt() and 255) * (255 - al) + (bgp[k].toInt() and 255) * al + 127) / 255).toByte()
            }
        }
    }

    /** Writes [output] as [input] with its background replaced. Reports 0 to 100 through [onProgress]. */
    val QUALITY_NAMES = listOf("Fast", "Good", "High", "Maximum")
    private val QUALITY_MBPS = intArrayOf(3, 5, 8, 10)

    /**
     * Sharpens a person mask so it follows the real edges in the picture (a fast guided filter): the filter is worked out
     * on a [s] times smaller copy and applied to the full-size luma. Then the edge is tightened a little, which also pulls
     * the mask in from the old background's halo. Mask values are 255 for background.
     */
    private class Refiner(val w: Int, val h: Int, val s: Int) {
        val sw = w / s
        val sh = h / s
        private val n = sw * sh
        private val gi = FloatArray(n)
        private val gp = FloatArray(n)
        private val mI = FloatArray(n)
        private val mP = FloatArray(n)
        private val cII = FloatArray(n)
        private val cIP = FloatArray(n)
        private val pr = FloatArray(n)
        private val aa = FloatArray(n)
        private val bb = FloatArray(n)
        private val mA = FloatArray(n)
        private val mB = FloatArray(n)
        private val tmp = FloatArray(n)

        private fun box(src: FloatArray, dst: FloatArray, r: Int) {
            for (y in 0 until sh) {
                val row = y * sw
                var lo = 0
                var hi = minOf(r, sw - 1)
                var sum = 0f
                for (i in lo..hi) sum += src[row + i]
                for (x in 0 until sw) {
                    val nl = maxOf(0, x - r)
                    val nh = minOf(sw - 1, x + r)
                    while (hi < nh) { hi++; sum += src[row + hi] }
                    while (lo < nl) { sum -= src[row + lo]; lo++ }
                    tmp[row + x] = sum / (nh - nl + 1)
                }
            }
            for (x in 0 until sw) {
                var lo = 0
                var hi = minOf(r, sh - 1)
                var sum = 0f
                for (i in lo..hi) sum += tmp[i * sw + x]
                for (y in 0 until sh) {
                    val nl = maxOf(0, y - r)
                    val nh = minOf(sh - 1, y + r)
                    while (hi < nh) { hi++; sum += tmp[hi * sw + x] }
                    while (lo < nl) { sum -= tmp[lo * sw + x]; lo++ }
                    dst[y * sw + x] = sum / (nh - nl + 1)
                }
            }
        }

        fun refine(luma: ByteArray, alpha: ByteArray, r: Int, k: Float): ByteArray {
            val inv = 1f / (255f * s * s)
            for (y in 0 until sh) for (x in 0 until sw) {
                var sl = 0
                var sa = 0
                for (dy in 0 until s) for (dx in 0 until s) {
                    val idx = (y * s + dy) * w + (x * s + dx)
                    sl += luma[idx].toInt() and 255
                    sa += alpha[idx].toInt() and 255
                }
                gi[y * sw + x] = sl * inv
                gp[y * sw + x] = sa * inv
            }
            box(gi, mI, r)
            box(gp, mP, r)
            for (i in 0 until n) pr[i] = gi[i] * gi[i]
            box(pr, cII, r)
            for (i in 0 until n) pr[i] = gi[i] * gp[i]
            box(pr, cIP, r)
            val eps = 0.005f
            for (i in 0 until n) {
                val varI = cII[i] - mI[i] * mI[i]
                val cov = cIP[i] - mI[i] * mP[i]
                val a = cov / (varI + eps)
                aa[i] = a
                bb[i] = mP[i] - a * mI[i]
            }
            box(aa, mA, r)
            box(bb, mB, r)
            val out = ByteArray(w * h)
            for (y in 0 until h) {
                val fy = ((y + 0.5f) / s - 0.5f).coerceIn(0f, (sh - 1).toFloat())
                val y0 = fy.toInt()
                val y1 = minOf(y0 + 1, sh - 1)
                val wy = fy - y0
                for (x in 0 until w) {
                    val fx = ((x + 0.5f) / s - 0.5f).coerceIn(0f, (sw - 1).toFloat())
                    val x0 = fx.toInt()
                    val x1 = minOf(x0 + 1, sw - 1)
                    val wx = fx - x0
                    val i00 = y0 * sw + x0
                    val i01 = y0 * sw + x1
                    val i10 = y1 * sw + x0
                    val i11 = y1 * sw + x1
                    val a = (mA[i00] * (1f - wx) + mA[i01] * wx) * (1f - wy) + (mA[i10] * (1f - wx) + mA[i11] * wx) * wy
                    val b = (mB[i00] * (1f - wx) + mB[i01] * wx) * (1f - wy) + (mB[i10] * (1f - wx) + mB[i11] * wx) * wy
                    val q = a * ((luma[y * w + x].toInt() and 255) / 255f) + b
                    val t = ((q + 0.06f - 0.5f) * k + 0.5f).coerceIn(0f, 1f)
                    out[y * w + x] = (t * 255f).toInt().toByte()
                }
            }
            return out
        }
    }

    private fun makeEncoder(w: Int, h: Int, fps: Int, bitrate: Int): MediaCodec {
        fun fmt(extra: Boolean): MediaFormat {
            val f = MediaFormat.createVideoFormat("video/avc", w, h)
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            f.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            if (extra) {
                f.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                f.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
            }
            return f
        }
        var e = MediaCodec.createEncoderByType("video/avc")
        try {
            e.configure(fmt(true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        } catch (ex: Exception) {
            runCatching { e.release() }
            e = MediaCodec.createEncoderByType("video/avc")
            e.configure(fmt(false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
        return e
    }

    /**
     * Writes [output] as [input] with its background replaced. Reports 0 to 100 through [onProgress]. [quality] is 0 to 3
     * (see QUALITY_NAMES). Returns a one-line report of what was used and how long it took.
     */
    fun process(
        ctx: Context, input: File, output: File, bg: BgSpec, track: MaskTrack?,
        quality: Int = Settings.bgQuality, shouldStop: () -> Boolean = { false }, onProgress: (Int) -> Unit
    ): String {
        val t0 = android.os.SystemClock.elapsedRealtime()
        val level = quality.coerceIn(0, 3)
        var report = ""
        val ex = MediaExtractor()
        ex.setDataSource(input.absolutePath)
        var vIdx = -1
        var aIdx = -1
        for (i in 0 until ex.trackCount) {
            val mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
            if (vIdx < 0 && mime.startsWith("video/")) vIdx = i else if (aIdx < 0 && mime.startsWith("audio/")) aIdx = i
        }
        require(vIdx >= 0) { "No video found in the recording" }
        val vf = ex.getTrackFormat(vIdx)
        val rotation = if (vf.containsKey(MediaFormat.KEY_ROTATION)) vf.getInteger(MediaFormat.KEY_ROTATION) else 0
        val durUs = if (vf.containsKey(MediaFormat.KEY_DURATION)) vf.getLong(MediaFormat.KEY_DURATION) else 0L
        val fps = if (vf.containsKey(MediaFormat.KEY_FRAME_RATE)) vf.getInteger(MediaFormat.KEY_FRAME_RATE).coerceIn(10, 60) else 30
        val audioFormat = if (aIdx >= 0) ex.getTrackFormat(aIdx) else null
        ex.selectTrack(vIdx)
        vf.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)

        val seg = newSegmenter()
        var dec: MediaCodec? = null
        var enc: MediaCodec? = null
        var muxer: MediaMuxer? = null
        try {
            val gapOk = track != null && track.frames.size >= 10 &&
                (track.frames.last().tNs - track.frames.first().tNs) / (track.frames.size - 1) <= 110_000_000L
            val offsetNs: Long? = if (track != null && gapOk && level < 3) calibrate(input, track, seg, durUs) else null
            val useStored = offsetNs != null
            val maskNote = when {
                track == null -> "masks re-segmented (no live masks)"
                level >= 3 -> "masks re-segmented (Maximum)"
                !gapOk -> "masks re-segmented (live masks too sparse)"
                offsetNs == null -> "masks re-segmented (alignment check inconclusive)"
                else -> "live masks, offset ${offsetNs / 1_000_000} ms"
            }
            var refiner: Refiner? = null

            dec = MediaCodec.createDecoderByType(vf.getString(MediaFormat.KEY_MIME)!!)
            dec.configure(vf, null, null, 0)
            dec.start()
            muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer.setOrientationHint(rotation)

            val info = MediaCodec.BufferInfo()
            val einfo = MediaCodec.BufferInfo()
            var inputDone = false
            var decDone = false
            var muxStarted = false
            var encEos = false
            var vTrack = -1
            var aTrackIdx = -1
            var lastPts = 0L
            var frames = 0
            var fw = 0
            var fh = 0
            var y = ByteArray(0); var u = ByteArray(0); var v = ByteArray(0)
            var oy = ByteArray(0); var ou = ByteArray(0); var ov = ByteArray(0)
            var staticY: ByteArray? = null; var staticU: ByteArray? = null; var staticV: ByteArray? = null
            var prevMask: ByteArray? = null
            var prevDims = 0

            fun drainEnc() {
                val e = enc ?: return
                while (true) {
                    val oi = e.dequeueOutputBuffer(einfo, 0)
                    if (oi == MediaCodec.INFO_TRY_AGAIN_LATER) return
                    if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        vTrack = muxer!!.addTrack(e.outputFormat)
                        if (audioFormat != null) aTrackIdx = muxer!!.addTrack(audioFormat)
                        muxer!!.start()
                        muxStarted = true
                    } else if (oi >= 0) {
                        val buf = e.getOutputBuffer(oi)!!
                        if ((einfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) einfo.size = 0
                        if (einfo.size > 0 && muxStarted) {
                            buf.position(einfo.offset)
                            buf.limit(einfo.offset + einfo.size)
                            muxer!!.writeSampleData(vTrack, buf, einfo)
                        }
                        e.releaseOutputBuffer(oi, false)
                        if ((einfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            encEos = true
                            return
                        }
                    }
                }
            }

            fun nextEncInput(): Int {
                val e = enc!!
                while (true) {
                    val ei = e.dequeueInputBuffer(TIMEOUT)
                    if (ei >= 0) return ei
                    drainEnc()
                }
            }

            while (!encEos) {
                if (shouldStop()) throw StopRequested()
                if (!inputDone) {
                    val ii = dec.dequeueInputBuffer(TIMEOUT)
                    if (ii >= 0) {
                        val n = ex.readSampleData(dec.getInputBuffer(ii)!!, 0)
                        if (n < 0) {
                            dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            dec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                if (!decDone) {
                    val oi = dec.dequeueOutputBuffer(info, TIMEOUT)
                    if (oi >= 0) {
                        val eos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        if (info.size > 0) {
                            val img = dec.getOutputImage(oi)!!
                            if (enc == null) {
                                fw = img.width
                                fh = img.height
                                require(fw % 2 == 0 && fh % 2 == 0) { "This video size is not supported" }
                                val cw = fw / 2
                                val chh = fh / 2
                                y = ByteArray(fw * fh); u = ByteArray(cw * chh); v = ByteArray(cw * chh)
                                oy = ByteArray(fw * fh); ou = ByteArray(cw * chh); ov = ByteArray(cw * chh)
                                if (bg.type != 2) {
                                    val s = staticBackground(bg, fw, fh, rotation)
                                    staticY = s.first; staticU = s.second; staticV = s.third
                                }
                                if (level >= 1) refiner = Refiner(fw, fh, if (level == 1) 2 else 1)
                                val e = makeEncoder(fw, fh, fps, QUALITY_MBPS[level] * 1_000_000)
                                e.start()
                                enc = e
                            }
                            readPlane(img.planes[0], fw, fh, y)
                            readPlane(img.planes[1], fw / 2, fh / 2, u)
                            readPlane(img.planes[2], fw / 2, fh / 2, v)
                            img.close()

                            val md: MaskData = if (useStored) {
                                val raw = track!!.at(info.presentationTimeUs * 1000 + offsetNs!!)
                                MaskData(raw ?: ByteArray(MaskTrack.SIDE * MaskTrack.SIDE), MaskTrack.SIDE, MaskTrack.SIDE)
                            } else {
                                maskFrom(seg, InputImage.fromByteBuffer(ByteBuffer.wrap(toNv21(y, u, v, fw, fh)), fw, fh, rotation, InputImage.IMAGE_FORMAT_NV21))
                            }
                            val pm = prevMask
                            val mb = if (pm != null && prevDims == md.bytes.size) {
                                ByteArray(md.bytes.size) { i -> (((md.bytes[i].toInt() and 255) * 6 + (pm[i].toInt() and 255) * 4) / 10).toByte() }
                            } else {
                                md.bytes
                            }
                            prevMask = mb
                            prevDims = mb.size
                            val rough = alphaFor(mb, md.w, md.h, fw, fh, rotation)
                            val rf = refiner
                            val alpha = if (rf == null) rough else rf.refine(
                                y, rough, if (level == 1) 4 else 6, if (level == 1) 1.5f else if (level == 2) 1.8f else 2.0f
                            )

                            val by: ByteArray
                            val bu: ByteArray
                            val bv: ByteArray
                            if (bg.type == 2) {
                                by = blurPlane(y, fw, fh, 12)
                                bu = blurPlane(u, fw / 2, fh / 2, 6)
                                bv = blurPlane(v, fw / 2, fh / 2, 6)
                            } else {
                                by = staticY!!; bu = staticU!!; bv = staticV!!
                            }
                            blend(y, by, alpha, fw, fh, false, oy)
                            blend(u, bu, alpha, fw, fh, true, ou)
                            blend(v, bv, alpha, fw, fh, true, ov)

                            val ei = nextEncInput()
                            val image = enc!!.getInputImage(ei)!!
                            writePlane(image.planes[0], fw, fh, oy)
                            writePlane(image.planes[1], fw / 2, fh / 2, ou)
                            writePlane(image.planes[2], fw / 2, fh / 2, ov)
                            enc!!.queueInputBuffer(ei, 0, fw * fh * 3 / 2, info.presentationTimeUs, 0)
                            lastPts = info.presentationTimeUs
                            frames++
                            if (durUs > 0 && frames % 8 == 0) onProgress(((info.presentationTimeUs * 100) / durUs).toInt().coerceIn(0, 99))
                        }
                        dec.releaseOutputBuffer(oi, false)
                        if (eos) {
                            decDone = true
                            require(enc != null) { "The recording has no video frames" }
                            val ei = nextEncInput()
                            enc!!.queueInputBuffer(ei, 0, 0, lastPts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        }
                    }
                }
                drainEnc()
            }

            if (audioFormat != null && muxStarted) {
                val ax = MediaExtractor()
                try {
                    ax.setDataSource(input.absolutePath)
                    ax.selectTrack(aIdx)
                    val abuf = ByteBuffer.allocate(256 * 1024)
                    val ainfo = MediaCodec.BufferInfo()
                    while (true) {
                        abuf.clear()
                        val n = ax.readSampleData(abuf, 0)
                        if (n < 0) break
                        ainfo.set(0, n, ax.sampleTime, if ((ax.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                        muxer!!.writeSampleData(aTrackIdx, abuf, ainfo)
                        ax.advance()
                    }
                } finally {
                    ax.release()
                }
            }
            onProgress(100)
            val secs = (android.os.SystemClock.elapsedRealtime() - t0) / 1000
            report = "${QUALITY_NAMES[level]} quality, $maskNote, ${QUALITY_MBPS[level]} Mbps, $frames frames in $secs s"
        } finally {
            runCatching { dec?.stop() }
            runCatching { dec?.release() }
            runCatching { enc?.stop() }
            runCatching { enc?.release() }
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { ex.release() }
            runCatching { seg.close() }
        }
        return report
    }
}
