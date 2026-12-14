package com.example.cistercian

import org.bouncycastle.crypto.generators.SCrypt
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.SequenceInputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypts attached files and voice memos: AES-256-GCM in 64 KB segments, key from the passphrase by scrypt
 * (optionally mixed with the key card). The original file name is stored inside the encrypted data.
 * File layout: "CJV1" | flags | salt(16) | nonce prefix(8) | encrypted segments.
 * Every segment is authenticated together with the header and a "last segment" flag, so cut-off files are detected.
 */
object Vault {
    private const val SEG = 65536
    private const val HEADER_LEN = 29
    private val MAGIC = byteArrayOf('C'.code.toByte(), 'J'.code.toByte(), 'V'.code.toByte(), '1'.code.toByte())
    private val rng = SecureRandom()

    const val KIND_FILE = 0
    const val KIND_VOICE = 1
    const val KIND_VIDEO = 2
    const val MAX_FILE = 50L * 1024 * 1024

    class Opened(val name: String, val kind: Int, val stream: InputStream)

    private fun deriveKey(pass: String, salt: ByteArray, card: ByteArray?): SecretKeySpec {
        var k = SCrypt.generate(pass.toByteArray(Charsets.UTF_8), salt, 1 shl 16, 8, 1, 32)
        if (card != null) {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(k, "HmacSHA256"))
            mac.update("CJV1-card".toByteArray(Charsets.UTF_8))
            k = mac.doFinal(card)
        }
        return SecretKeySpec(k, "AES")
    }

    private fun nonce(prefix: ByteArray, counter: Int): ByteArray {
        val n = ByteArray(12)
        System.arraycopy(prefix, 0, n, 0, 8)
        n[8] = (counter ushr 24).toByte()
        n[9] = (counter ushr 16).toByte()
        n[10] = (counter ushr 8).toByte()
        n[11] = counter.toByte()
        return n
    }

    private fun cipher(mode: Int, key: SecretKeySpec, nonce: ByteArray, header: ByteArray, last: Boolean): Cipher {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(mode, key, GCMParameterSpec(128, nonce))
        c.updateAAD(header + byteArrayOf(if (last) 1 else 0))
        return c
    }

    private fun readFully(s: InputStream, n: Int): ByteArray {
        val buf = ByteArray(n)
        var got = 0
        while (got < n) {
            val r = s.read(buf, got, n - got)
            if (r < 0) break
            got += r
        }
        return if (got == n) buf else buf.copyOf(got)
    }

    fun encrypt(input: InputStream, out: OutputStream, name: String, kind: Int, pass: String, card: ByteArray?) {
        val salt = ByteArray(16).also { rng.nextBytes(it) }
        val prefix = ByteArray(8).also { rng.nextBytes(it) }
        val flags = if (card != null) 1 else 0
        val header = MAGIC + byteArrayOf(flags.toByte()) + salt + prefix
        out.write(header)
        val key = deriveKey(pass, salt, card)
        var nameBytes = name.toByteArray(Charsets.UTF_8)
        if (nameBytes.size > 1000) nameBytes = nameBytes.copyOf(1000)
        val meta = ByteArrayOutputStream()
        meta.write(nameBytes.size shr 8)
        meta.write(nameBytes.size)
        meta.write(nameBytes)
        meta.write(kind)
        val src = SequenceInputStream(ByteArrayInputStream(meta.toByteArray()), input)
        var counter = 0
        var cur = readFully(src, SEG)
        while (true) {
            val next = readFully(src, SEG)
            val last = next.isEmpty()
            val c = cipher(Cipher.ENCRYPT_MODE, key, nonce(prefix, counter++), header, last)
            out.write(c.doFinal(cur))
            if (last) break
            cur = next
        }
        out.flush()
    }

    /** Opens an encrypted file. The returned stream gives the decrypted content, after the stored name and kind. */
    fun open(input: InputStream, pass: String, card: ByteArray?): Opened {
        val header = readFully(input, HEADER_LEN)
        if (header.size != HEADER_LEN || !header.copyOfRange(0, 4).contentEquals(MAGIC)) {
            throw IOException("This is not an encrypted journal file")
        }
        val needsCard = (header[4].toInt() and 1) != 0
        if (needsCard && card == null) throw IOException("This file needs its key card")
        val salt = header.copyOfRange(5, 21)
        val prefix = header.copyOfRange(21, 29)
        val key = deriveKey(pass, salt, if (needsCard) card else null)
        val s = DecStream(input, key, header, prefix)
        val d = DataInputStream(s)
        val len = d.readUnsignedShort()
        val nb = ByteArray(len)
        d.readFully(nb)
        val kind = d.readUnsignedByte()
        return Opened(String(nb, Charsets.UTF_8), kind, s)
    }

    private class DecStream(
        private val src: InputStream,
        private val key: SecretKeySpec,
        private val header: ByteArray,
        private val prefix: ByteArray
    ) : InputStream() {
        private var counter = 0
        private var buf = ByteArray(0)
        private var pos = 0
        private var ahead: ByteArray? = null
        private var done = false
        private var started = false

        private fun fill(): Boolean {
            if (done) return false
            val cur = if (!started) readFully(src, SEG + 16) else (ahead ?: ByteArray(0))
            started = true
            if (cur.isEmpty()) throw IOException("The encrypted file is cut short")
            val next = if (cur.size == SEG + 16) readFully(src, SEG + 16) else ByteArray(0)
            val last = next.isEmpty()
            try {
                val c = cipher(Cipher.DECRYPT_MODE, key, nonce(prefix, counter++), header, last)
                buf = c.doFinal(cur)
            } catch (e: GeneralSecurityException) {
                throw IOException("Wrong passphrase, or the file is damaged")
            }
            pos = 0
            ahead = next
            if (last) done = true
            return true
        }

        override fun read(): Int {
            while (pos >= buf.size) if (!fill()) return -1
            return buf[pos++].toInt() and 255
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (pos >= buf.size) if (!fill()) return -1
            val n = minOf(len, buf.size - pos)
            System.arraycopy(buf, pos, b, off, n)
            pos += n
            return n
        }

        override fun close() {
            buf.fill(0)
            src.close()
        }
    }
}
