package com.example.cistercian

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Reads chunk pictures from files, ZIP archives, combined sheets, and photos or scans of printed pages.
 * Photos are straightened first: any rotation (90-degree turns are tried automatically), perspective
 * tilt and uneven lighting are handled. A photo needs one page per image, the whole page in view, and
 * all four corner brackets visible. Page layouts are tried in order of how well their shape matches.
 */
object Scan {
    private const val PW = Cistercian.PAGE_W
    private const val PH = Cistercian.PAGE_H
    private const val LW = Cistercian.LEGACY_W
    private const val LH = Cistercian.LEGACY_H
    private const val TW = Cistercian.TRI_W
    private const val TH = Cistercian.TRI_H
    /** Distance of each bracket's centre of mass from the page edges, in reference pixels. */
    private const val CC = 12.277777777777779

    private const val MAX_IMAGE_BYTES = 80_000_000
    private const val MAX_ZIP_ENTRY = 60_000_000
    private const val MAX_ZIP_TOTAL = 400_000_000L
    private const val MAX_ZIP_ENTRIES = 2000

    private fun refFor(w: Int, h: Int): Array<DoubleArray> = arrayOf(
        doubleArrayOf(CC, CC),
        doubleArrayOf(w - CC, CC),
        doubleArrayOf(w - CC, h - CC),
        doubleArrayOf(CC, h - CC)
    )

    private fun readStream(s: InputStream, limit: Int, message: String): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(65536)
        var total = 0
        while (true) {
            val n = s.read(buf)
            if (n < 0) break
            total += n
            require(total <= limit) { message }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** Reads the chunks in one image file: a chunk picture, a combined sheet, a key card, or a photo. */
    fun readChunksAuto(ctx: Context, uri: Uri): List<Chunk> {
        val input = ctx.contentResolver.openInputStream(uri) ?: error("Cannot read image")
        val data = input.use { readStream(it, MAX_IMAGE_BYTES, "The image file is too large") }
        return readChunksBytes(data)
    }

    /** Reads every readable chunk image inside a ZIP archive. Non-image files and folders are ignored. */
    fun readChunksFromZip(ctx: Context, uri: Uri): List<Chunk> {
        val out = ArrayList<Chunk>()
        var entries = 0
        var total = 0L
        val input = ctx.contentResolver.openInputStream(uri) ?: error("Cannot open the ZIP")
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                val name = e.name.substringAfterLast('/').lowercase()
                val isImage = name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".webp")
                if (name.startsWith(".") || !isImage) continue
                entries++
                require(entries <= MAX_ZIP_ENTRIES) { "The ZIP holds too many images" }
                val bytes = readStream(zip, MAX_ZIP_ENTRY, "An image in the ZIP is too large")
                total += bytes.size
                require(total <= MAX_ZIP_TOTAL) { "The ZIP is too large" }
                try {
                    out.addAll(readChunksBytes(bytes))
                } catch (ex: Exception) {
                    // not a chunk picture, or damaged: any gap is reported as a missing chunk later
                }
            }
        }
        require(out.isNotEmpty()) { "No readable chunk images found in that ZIP" }
        return out
    }

    fun readChunksBytes(data: ByteArray): List<Chunk> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        require(w > 0 && h > 0) { "Cannot read image" }

        // combined sheet: a grid of whole chunk pictures, with a white border round each (or none, in older sheets)
        for (g in intArrayOf(Sheet.GUTTER, 0)) {
            val cw = PW + 2 * g
            val ch = PH + 2 * g
            if (w % cw == 0 && h % ch == 0 && (g > 0 || w > cw || h > ch)) {
                val sheet = readSheet(data, w, h, g)
                if (sheet.isNotEmpty()) return sheet
            }
        }
        if (w == PW || w == LW || w == TW) {
            try {
                val opts = BitmapFactory.Options().apply {
                    inScaled = false
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val bmp = BitmapFactory.decodeByteArray(data, 0, data.size, opts)
                if (bmp != null) return Cistercian.readChunks(bmp)
            } catch (e: Exception) {
                // not a clean original; fall through to straightening
            }
        }
        var sample = 1
        while ((w / sample).toLong() * (h / sample) > 8_000_000L || max(w, h) / sample > 4000) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeByteArray(data, 0, data.size, opts) ?: error("Cannot read image")
        return straighten(bmp)
    }

    /** Reads a sheet one strip of chunks at a time; blank filler cells are skipped. [g] is the white border per chunk. */
    @Suppress("DEPRECATION")
    private fun readSheet(data: ByteArray, w: Int, h: Int, g: Int): List<Chunk> {
        val cw = PW + 2 * g
        val ch = PH + 2 * g
        val cols = w / cw
        val rows = h / ch
        val dec = BitmapRegionDecoder.newInstance(data, 0, data.size, false) ?: return emptyList()
        val out = ArrayList<Chunk>()
        try {
            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            for (r in 0 until rows) {
                val top = r * ch + g
                val band = dec.decodeRegion(Rect(0, top, w, top + PH), opts) ?: continue
                for (c in 0 until cols) {
                    val tile = Bitmap.createBitmap(band, c * cw + g, 0, PW, PH)
                    try {
                        out.addAll(Cistercian.readChunks(tile))
                    } catch (e: Exception) {
                        // blank filler cell, or a damaged chunk (reported as missing later)
                    }
                    tile.recycle()
                }
                band.recycle()
            }
        } finally {
            dec.recycle()
        }
        return out
    }

    // ---------- integral images ----------
    private fun integral(g: ByteArray, w: Int, h: Int): IntArray {
        val s = w + 1
        val ii = IntArray(s * (h + 1))
        for (y in 0 until h) {
            var row = 0
            for (x in 0 until w) {
                row += g[y * w + x].toInt() and 255
                ii[(y + 1) * s + (x + 1)] = ii[y * s + (x + 1)] + row
            }
        }
        return ii
    }

    private fun boxSum(ii: IntArray, w: Int, x0: Int, y0: Int, x1: Int, y1: Int): Int {
        val s = w + 1
        return ii[y1 * s + x1] - ii[y0 * s + x1] - ii[y1 * s + x0] + ii[y0 * s + x0]
    }

    private fun boxMean(ii: IntArray, w: Int, h: Int, x: Int, y: Int, r: Int): Double {
        val x0 = max(x - r, 0)
        val x1 = min(x + r + 1, w)
        val y0 = max(y - r, 0)
        val y1 = min(y + r + 1, h)
        return boxSum(ii, w, x0, y0, x1, y1).toDouble() / ((x1 - x0).toDouble() * (y1 - y0))
    }

    // ---------- main pipeline ----------
    private fun straighten(bmp: Bitmap): List<Chunk> {
        val w = bmp.width
        val h = bmp.height
        val gray = ByteArray(w * h)
        run {
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            for (i in px.indices) {
                val p = px[i]
                gray[i] = ((299 * ((p shr 16) and 255) + 587 * ((p shr 8) and 255) + 114 * (p and 255)) / 1000).toByte()
            }
        }
        bmp.recycle()
        val ii = integral(gray, w, h)
        val pts = findCorners(gray, ii, w, h)
            ?: throw IllegalArgumentException(
                "Could not find the four corner brackets. Show the whole page on a plain background, in good light."
            )

        // scale of the photo relative to a reference page, to pre-blur large photos before sampling
        var area = 0.0
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            area += a[0] * b[1] - b[0] * a[1]
        }
        area = abs(area) / 2.0
        val g = sqrt(area / ((PW - 2 * CC) * (PH - 2 * CC)))
        val pr = if (g >= 2.0) (g / 2).toInt() else 0
        val src: ByteArray = if (pr > 0) {
            ByteArray(w * h) { i -> boxMean(ii, w, h, i % w, i / w, pr).toInt().toByte() }
        } else gray

        // try the page shape that best matches the photographed quadrilateral first
        val wTop = hypot(pts[1][0] - pts[0][0], pts[1][1] - pts[0][1])
        val wBottom = hypot(pts[2][0] - pts[3][0], pts[2][1] - pts[3][1])
        val hLeft = hypot(pts[3][0] - pts[0][0], pts[3][1] - pts[0][1])
        val hRight = hypot(pts[2][0] - pts[1][0], pts[2][1] - pts[1][1])
        val qa = (wTop + wBottom) / (hLeft + hRight)
        val layouts = arrayOf(intArrayOf(PW, PH), intArrayOf(LW, LH), intArrayOf(TW, TH))
        val ordered = layouts.sortedBy { l ->
            val a = (l[0] - 2 * CC) / (l[1] - 2 * CC)
            min(abs(ln(qa / a)), abs(ln(qa * a)))
        }

        var lastError: Exception? = null
        for (layout in ordered) {
            val ref = refFor(layout[0], layout[1])
            for (k in 0 until 4) {
                val photo = Array(4) { pts[(it + k) % 4] }
                val hm = homography(ref, photo) ?: continue
                val rect = rectify(src, w, h, hm, layout[0], layout[1])
                try {
                    return Cistercian.readChunks(rect)
                } catch (e: Exception) {
                    lastError = e
                }
            }
        }
        throw IllegalArgumentException(
            "Could not read this photo after straightening (" + (lastError?.message ?: "unknown") +
                "). Try a sharper, evenly lit picture of the whole page."
        )
    }

    // ---------- corner bracket detection ----------
    private fun findCorners(gray: ByteArray, ii: IntArray, w: Int, h: Int): Array<DoubleArray>? {
        val f = max(1.0, max(w, h) / 1600.0)
        val sw = (w / f).toInt()
        val sh = (h / f).toInt()
        if (sw < 100 || sh < 100) return null
        val fx = w.toDouble() / sw
        val fy = h.toDouble() / sh

        val small = ByteArray(sw * sh)
        for (sy in 0 until sh) {
            val y0 = (sy * fy).toInt()
            val y1 = max(y0 + 1, min(h, ((sy + 1) * fy).toInt()))
            for (sx in 0 until sw) {
                val x0 = (sx * fx).toInt()
                val x1 = max(x0 + 1, min(w, ((sx + 1) * fx).toInt()))
                small[sy * sw + sx] = (boxSum(ii, w, x0, y0, x1, y1) / ((x1 - x0) * (y1 - y0))).toByte()
            }
        }

        val iis = integral(small, sw, sh)
        val r = max(15, min(sw, sh) / 12)
        val ink = BooleanArray(sw * sh)
        for (y in 0 until sh) for (x in 0 until sw) {
            val v = (small[y * sw + x].toInt() and 255).toDouble()
            val bg = boxMean(iis, sw, sh, x, y, r)
            ink[y * sw + x] = 255.0 * v / (bg * 1.05 + 1.0) < 128.0
        }

        val visited = BooleanArray(sw * sh)
        val queue = IntArray(sw * sh)
        val cands = ArrayList<DoubleArray>()
        for (start in 0 until sw * sh) {
            if (!ink[start] || visited[start]) continue
            var qh = 0
            var qt = 0
            queue[qt++] = start
            visited[start] = true
            var count = 0
            var sumX = 0.0
            var sumY = 0.0
            var minX = sw
            var maxX = -1
            var minY = sh
            var maxY = -1
            while (qh < qt) {
                val p = queue[qh++]
                val cx = p % sw
                val cy = p / sw
                count++
                sumX += cx
                sumY += cy
                if (cx < minX) minX = cx
                if (cx > maxX) maxX = cx
                if (cy < minY) minY = cy
                if (cy > maxY) maxY = cy
                for (dy in -1..1) for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = cx + dx
                    val ny = cy + dy
                    if (nx < 0 || ny < 0 || nx >= sw || ny >= sh) continue
                    val q = ny * sw + nx
                    if (ink[q] && !visited[q]) {
                        visited[q] = true
                        queue[qt++] = q
                    }
                }
            }
            if (minX == 0 || minY == 0 || maxX == sw - 1 || maxY == sh - 1) continue
            if (count < 12) continue
            val bw = maxX - minX + 1
            val bh = maxY - minY + 1
            val fill = count.toDouble() / (bw.toDouble() * bh)
            if (fill < 0.18 || bw.toDouble() / bh > 5.0 || bh.toDouble() / bw > 5.0) continue
            cands.add(doubleArrayOf((sumX / count + 0.5) * fx, (sumY / count + 0.5) * fy))
        }
        if (cands.size < 4) return null
        val tl = cands.minByOrNull { it[0] + it[1] }!!
        val br = cands.maxByOrNull { it[0] + it[1] }!!
        val tr = cands.maxByOrNull { it[0] - it[1] }!!
        val bl = cands.minByOrNull { it[0] - it[1] }!!
        val pts = arrayOf(tl, tr, br, bl)
        for (i in 0 until 4) for (j in i + 1 until 4) {
            if (abs(pts[i][0] - pts[j][0]) < 1.0 && abs(pts[i][1] - pts[j][1]) < 1.0) return null
        }
        return pts
    }

    // ---------- homography (4 point pairs, DLT) ----------
    /** Returns h[0..7] with h33 = 1, mapping src (reference) points to dst (photo) points. */
    private fun homography(src: Array<DoubleArray>, dst: Array<DoubleArray>): DoubleArray? {
        val a = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val x = src[i][0]
            val y = src[i][1]
            val u = dst[i][0]
            val v = dst[i][1]
            val r1 = a[2 * i]
            r1[0] = x; r1[1] = y; r1[2] = 1.0; r1[6] = -x * u; r1[7] = -y * u; r1[8] = u
            val r2 = a[2 * i + 1]
            r2[3] = x; r2[4] = y; r2[5] = 1.0; r2[6] = -x * v; r2[7] = -y * v; r2[8] = v
        }
        for (c in 0 until 8) {
            var piv = c
            for (r in c + 1 until 8) if (abs(a[r][c]) > abs(a[piv][c])) piv = r
            if (abs(a[piv][c]) < 1e-12) return null
            val tmp = a[c]; a[c] = a[piv]; a[piv] = tmp
            for (r in 0 until 8) {
                if (r == c) continue
                val m = a[r][c] / a[c][c]
                if (m == 0.0) continue
                for (k in c until 9) a[r][k] -= m * a[c][k]
            }
        }
        return DoubleArray(8) { a[it][8] / a[it][it] }
    }

    // ---------- warp, flatten lighting, binarise ----------
    private fun rectify(src: ByteArray, w: Int, h: Int, hm: DoubleArray, tw: Int, th: Int): Bitmap {
        val warped = ByteArray(tw * th)
        val maxU = w - 1.001
        val maxV = h - 1.001
        for (y in 0 until th) {
            val ys = y + 0.5
            for (x in 0 until tw) {
                val xs = x + 0.5
                val den = hm[6] * xs + hm[7] * ys + 1.0
                var u = (hm[0] * xs + hm[1] * ys + hm[2]) / den - 0.5
                var v = (hm[3] * xs + hm[4] * ys + hm[5]) / den - 0.5
                if (u < 0.0) u = 0.0 else if (u > maxU) u = maxU
                if (v < 0.0) v = 0.0 else if (v > maxV) v = maxV
                val x0 = u.toInt()
                val y0 = v.toInt()
                val fx = u - x0
                val fy = v - y0
                val i = y0 * w + x0
                val a = src[i].toInt() and 255
                val b = src[i + 1].toInt() and 255
                val c = src[i + w].toInt() and 255
                val d = src[i + w + 1].toInt() and 255
                val value = a * (1 - fx) * (1 - fy) + b * fx * (1 - fy) + c * (1 - fx) * fy + d * fx * fy
                warped[y * tw + x] = (value + 0.5).toInt().toByte()
            }
        }

        val wi = integral(warped, tw, th)
        val norm = IntArray(tw * th)
        val hist = IntArray(256)
        for (y in 0 until th) for (x in 0 until tw) {
            val v = (warped[y * tw + x].toInt() and 255).toDouble()
            val bg = boxMean(wi, tw, th, x, y, 40)
            val n = (255.0 * v / (bg * 1.08 + 1.0)).toInt().coerceIn(0, 255)
            norm[y * tw + x] = n
            hist[n]++
        }
        val cut = otsu(hist, tw * th).coerceIn(60, 200)
        val pixels = IntArray(tw * th) { if (norm[it] <= cut) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        return Bitmap.createBitmap(pixels, tw, th, Bitmap.Config.ARGB_8888)
    }

    private fun otsu(hist: IntArray, total: Int): Int {
        var sumAll = 0.0
        for (t in 0 until 256) sumAll += t * hist[t].toDouble()
        var wb = 0.0
        var sb = 0.0
        var best = -1.0
        var th = 128
        for (t in 0 until 256) {
            wb += hist[t]
            if (wb == 0.0) continue
            val wf = total - wb
            if (wf == 0.0) break
            sb += t * hist[t].toDouble()
            val mb = sb / wb
            val mf = (sumAll - sb) / wf
            val v = wb * wf * (mb - mf) * (mb - mf)
            if (v > best) {
                best = v
                th = t
            }
        }
        return th
    }
}
