package com.example.cistercian

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.bouncycastle.crypto.generators.SCrypt
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The open vault: its key and items, in memory only. Cleared when the journal locks. */
object VaultSession {
    @Volatile var key: ByteArray? = null
    @Volatile var flags: Int = 0
    @Volatile var salt: ByteArray = ByteArray(0)
    val items = mutableStateListOf<VaultItem>()
    var unlocked by mutableStateOf(false)
        private set

    fun open(k: ByteArray, f: Int, s: ByteArray, list: List<VaultItem>) {
        key = k
        flags = f
        salt = s
        items.clear()
        items.addAll(list)
        unlocked = true
    }

    fun lock() {
        key?.fill(0)
        key = null
        items.clear()
        unlocked = false
    }
}

/**
 * The password vault file: vault.cjv in a hidden .vault folder inside the journal folder, next to KeyCards, with the
 * previous version kept as vault.bak. It has its own passphrase and/or key card, independent of the app passphrase.
 * Layout: "CJV1", flags (1 = passphrase, 2 = key card), 16-byte salt, 12-byte nonce, then AES-256-GCM of the JSON with the
 * header as associated data. The key is scrypt of the passphrase mixed with the key card by HMAC-SHA256.
 */
object VaultStore {
    const val FLAG_PASS = 1
    const val FLAG_CARD = 2
    private const val MAIN = "vault.cjv"
    private const val BACK = "vault.bak"
    private val MAGIC = "CJV1".toByteArray()
    private val rng = SecureRandom()
    private val lock = Mutex()

    private fun readFile(ctx: Context, name: String): ByteArray? {
        val f = JournalStore.vaultDir(ctx, false)?.findFile(name) ?: return null
        return ctx.contentResolver.openInputStream(f.uri)?.use { it.readBytes() }
    }

    private fun writeFile(ctx: Context, name: String, bytes: ByteArray) {
        val d = JournalStore.vaultDir(ctx, true) ?: error("Choose the journal folder first (Tools, General)")
        val f = d.findFile(name) ?: d.createFile("application/octet-stream", name) ?: error("Cannot create the vault file")
        ctx.contentResolver.openOutputStream(f.uri, "wt")!!.use { it.write(bytes) }
    }

    fun exists(ctx: Context): Boolean {
        val d = JournalStore.vaultDir(ctx, false) ?: return false
        return d.findFile(MAIN) != null || d.findFile(BACK) != null
    }

    /** Which secrets the existing vault needs: FLAG_PASS and/or FLAG_CARD. */
    fun headerFlags(ctx: Context): Int {
        val b = readFile(ctx, MAIN) ?: readFile(ctx, BACK) ?: return 0
        return if (b.size > 5 && b.copyOfRange(0, 4).contentEquals(MAGIC)) b[4].toInt() else 0
    }

    /** The key for a passphrase and/or key card. [context] keeps keys for different file kinds apart. */
    fun derive(pass: String?, card: ByteArray?, salt: ByteArray, flags: Int, context: String = "CJV1-master"): ByteArray {
        val base = if (pass != null) SCrypt.generate(pass.toByteArray(Charsets.UTF_8), salt, 1 shl 16, 8, 1, 32) else ByteArray(32)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(base, "HmacSHA256"))
        mac.update(context.toByteArray())
        mac.update(byteArrayOf(flags.toByte()))
        if (card != null) mac.update(card)
        return mac.doFinal()
    }

    private fun seal(key: ByteArray, flags: Int, salt: ByteArray, json: String): ByteArray {
        val header = MAGIC + byteArrayOf(flags.toByte()) + salt
        val nonce = ByteArray(12).also { rng.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        c.updateAAD(header)
        return header + nonce + c.doFinal(json.toByteArray(Charsets.UTF_8))
    }

    private fun unseal(key: ByteArray, b: ByteArray): String {
        require(b.size > 4 + 1 + 16 + 12 + 16 && b.copyOfRange(0, 4).contentEquals(MAGIC)) { "This is not a vault file" }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, b.copyOfRange(21, 33)))
        c.updateAAD(b.copyOfRange(0, 21))
        return String(c.doFinal(b, 33, b.size - 33), Charsets.UTF_8)
    }

    private fun flagsFor(pass: String?, card: ByteArray?): Int = (if (pass != null) FLAG_PASS else 0) or (if (card != null) FLAG_CARD else 0)

    /** Makes a new, empty vault protected by [pass] and/or [card]. */
    suspend fun create(ctx: Context, pass: String?, card: ByteArray?): Result<Unit> = withContext(Dispatchers.Default) {
        runCatching {
            require(pass != null || card != null) { "Choose a passphrase, a key card, or both" }
            lock.withLock {
                val flags = flagsFor(pass, card)
                val salt = ByteArray(16).also { rng.nextBytes(it) }
                val key = derive(pass, card, salt, flags)
                writeFile(ctx, MAIN, seal(key, flags, salt, VaultJson.write(emptyList())))
                VaultSession.open(key, flags, salt, emptyList())
            }
            KeyCardLog.record(ctx, card, "Created password vault", "vault", true)
        }
    }

    /** Opens the vault. Returns a note (such as a backup recovery) or an empty string. */
    suspend fun unlock(ctx: Context, pass: String?, card: ByteArray?): Result<String> = withContext(Dispatchers.Default) {
        val r = runCatching {
            lock.withLock {
                val main = readFile(ctx, MAIN)
                val back = readFile(ctx, BACK)
                val first = main ?: back ?: error("There is no vault yet")
                require(first.size > 21 && first.copyOfRange(0, 4).contentEquals(MAGIC)) { "The vault file is damaged" }
                val flags = first[4].toInt()
                val salt = first.copyOfRange(5, 21)
                if ((flags and FLAG_PASS) != 0) require(pass != null) { "This vault needs its passphrase" }
                if ((flags and FLAG_CARD) != 0) require(card != null) { "This vault needs its key card" }
                val key = derive(if ((flags and FLAG_PASS) != 0) pass else null, if ((flags and FLAG_CARD) != 0) card else null, salt, flags)
                var note = ""
                val json = try {
                    unseal(key, main ?: error("missing"))
                } catch (e: Exception) {
                    if (back != null) {
                        val j = try { unseal(key, back) } catch (e2: Exception) { throw IllegalArgumentException("Wrong passphrase or key card, or the vault is damaged") }
                        note = "The vault file was damaged, so the previous saved copy was opened."
                        j
                    } else {
                        throw IllegalArgumentException("Wrong passphrase or key card, or the vault is damaged")
                    }
                }
                VaultSession.open(key, flags, salt, VaultJson.read(json))
                note
            }
        }
        KeyCardLog.record(ctx, card, "Opened password vault", "vault", r.isSuccess, r.exceptionOrNull()?.message ?: "")
        r
    }

    /** Opens the current primary vault using a key released by Android Keystore. */
    fun openWithBiometricKey(ctx: Context, key: ByteArray): Result<Unit> = runCatching {
        check(lock.tryLock()) { "The vault is busy. Try again." }
        try {
            check(!VaultSession.unlocked) { "The vault is already open" }
            val bytes = readFile(ctx, MAIN) ?: error("The primary vault file is missing")
            val items = VaultJson.read(unseal(key, bytes))
            VaultSession.open(key.copyOf(), bytes[4].toInt(), bytes.copyOfRange(5, 21), items)
        } finally {
            lock.unlock()
        }
    }

    /** Saves the open vault, keeping the previous version as a backup copy. */
    suspend fun save(ctx: Context): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val key = VaultSession.key ?: error("The vault is locked")
            lock.withLock {
                val sealed = seal(key, VaultSession.flags, VaultSession.salt, VaultJson.write(VaultSession.items.toList()))
                val old = readFile(ctx, MAIN)
                if (old != null) writeFile(ctx, BACK, old)
                writeFile(ctx, MAIN, sealed)
            }
        }
    }

    /** Re-protects the open vault with a new passphrase and/or key card. */
    suspend fun changeProtection(ctx: Context, pass: String?, card: ByteArray?): Result<Unit> = withContext(Dispatchers.Default) {
        runCatching {
            require(pass != null || card != null) { "Choose a passphrase, a key card, or both" }
            require(VaultSession.unlocked) { "The vault is locked" }
            lock.withLock {
                val flags = flagsFor(pass, card)
                val salt = ByteArray(16).also { rng.nextBytes(it) }
                val key = derive(pass, card, salt, flags)
                val sealed = seal(key, flags, salt, VaultJson.write(VaultSession.items.toList()))
                val old = readFile(ctx, MAIN)
                if (old != null) writeFile(ctx, BACK, old)
                writeFile(ctx, MAIN, sealed)
                // the backup copy still has the old protection until the next save replaces it
                Bio.remove(ctx, Bio.Slot.VAULT)
                VaultSession.key?.fill(0)
                VaultSession.key = key
                VaultSession.flags = flags
                VaultSession.salt = salt
            }
            // write the backup again with the new protection too, so no copy keeps the old passphrase
            save(ctx)
            Unit
        }
    }

    /** Deletes the vault and its backup. This cannot be undone. */
    suspend fun erase(ctx: Context): Boolean = withContext(Dispatchers.IO) {
        VaultSession.lock()
        Bio.remove(ctx, Bio.Slot.VAULT)
        val d = JournalStore.vaultDir(ctx, false) ?: return@withContext true
        d.findFile(MAIN)?.delete()
        d.findFile(BACK)?.delete()
        true
    }
}
