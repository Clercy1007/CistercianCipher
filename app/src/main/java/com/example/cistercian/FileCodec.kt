package com.example.cistercian

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * File container, stored inside the encrypted payload (so the filename is hidden too):
 * [kind][nameLen][name UTF-8][original size, 4 bytes big-endian][body]
 * kind 0 = stored, 1 = word-packed text (only used when it round-trips exactly), 2 = deflate.
 */
object FileCodec {
    /** Largest file read from storage, before compression. */
    const val MAX_INPUT = 2_000_000
    private const val MAX_ORIGINAL = 8_388_608

    fun cleanName(raw: String): String {
        val last = raw.substringAfterLast('/').substringAfterLast('\\')
        val s = last.filter { it.code >= 32 && it !in "\\/:*?\"<>|" }.trim().take(60)
        return if (s.isEmpty() || s == "." || s == "..") "file" else s
    }

    fun build(name: String, data: ByteArray): ByteArray {
        require(data.isNotEmpty()) { "The file is empty" }
        require(data.size <= MAX_INPUT) { "File too large (limit ${MAX_INPUT / 1000} KB before compression)" }
        var kind = 0
        var body = data
        val deflated = deflate(data)
        if (deflated.size < body.size) {
            kind = 2
            body = deflated
        }
        val words = textBody(data)
        if (words != null && words.size < body.size) {
            kind = 1
            body = words
        }
        val nameBytes = cleanName(name).toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        out.write(kind)
        out.write(nameBytes.size)
        out.write(nameBytes)
        out.write(data.size ushr 24)
        out.write(data.size ushr 16)
        out.write(data.size ushr 8)
        out.write(data.size)
        out.write(body)
        return out.toByteArray()
    }

    fun parse(c: ByteArray): Decoded.File {
        require(c.size >= 7) { "Damaged file data" }
        val kind = c[0].toInt() and 255
        val nl = c[1].toInt() and 255
        require(c.size >= 2 + nl + 4) { "Damaged file data" }
        val name = cleanName(String(c, 2, nl, Charsets.UTF_8))
        var o = 2 + nl
        val orig = ((c[o].toInt() and 255) shl 24) or ((c[o + 1].toInt() and 255) shl 16) or
            ((c[o + 2].toInt() and 255) shl 8) or (c[o + 3].toInt() and 255)
        o += 4
        require(orig in 1..MAX_ORIGINAL) { "Damaged file data" }
        val body = c.copyOfRange(o, c.size)
        val data = when (kind) {
            0 -> body
            1 -> WordCodec.detokenize(WordCodec.unpack(body)).toByteArray(Charsets.UTF_8)
            2 -> inflate(body, orig)
            else -> throw IllegalArgumentException("Unknown file format")
        }
        require(data.size == orig) { "Damaged file data" }
        return Decoded.File(name, data)
    }

    /** First part of the file as text, if it is valid UTF-8; otherwise null. */
    fun previewText(data: ByteArray, max: Int = 2000): String? = try {
        val dec = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val s = dec.decode(ByteBuffer.wrap(data)).toString()
        if (s.length > max) s.substring(0, max) + "\n..." else s
    } catch (e: CharacterCodingException) {
        null
    }

    /** Word-packed form of the file, only if it decodes back to exactly the same text. */
    private fun textBody(data: ByteArray): ByteArray? = try {
        val dec = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = dec.decode(ByteBuffer.wrap(data)).toString()
        val packed = WordCodec.pack(WordCodec.tokenize(text))
        val back = WordCodec.detokenize(WordCodec.unpack(packed))
        if (back == text) packed else null
    } catch (e: Exception) {
        null
    }

    private fun deflate(data: ByteArray): ByteArray {
        val d = Deflater(Deflater.BEST_COMPRESSION, true)
        d.setInput(data)
        d.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (!d.finished()) {
            val n = d.deflate(buf)
            out.write(buf, 0, n)
        }
        d.end()
        return out.toByteArray()
    }

    private fun inflate(body: ByteArray, origLen: Int): ByteArray {
        val inf = Inflater(true)
        inf.setInput(body + byteArrayOf(0))
        val out = ByteArray(origLen)
        var off = 0
        while (off < origLen) {
            val n = inf.inflate(out, off, origLen - off)
            if (n == 0 && (inf.finished() || inf.needsInput() || inf.needsDictionary())) break
            off += n
        }
        inf.end()
        require(off == origLen) { "Damaged file data" }
        return out
    }
}
