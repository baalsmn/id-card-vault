package vault

import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.UUID

private const val VAULT_MAGIC = 0x49445631 // "IDV1"
private const val BACKUP_MAGIC = 0x49444231 // "IDB1"
private const val ORDER = "order"
private val ORDER_AAD = "order".toByteArray()
private const val MAX_BACKUP = 200 * 1024 * 1024
private const val MAX_CARDS = 1000

/**
 * A random data key (DEK) encrypts every card. The DEK is stored only in wrapped form:
 * once under the passphrase (Argon2id) and once under the recovery key.
 */
private class Header(
    val params: KdfParams,
    val salt: ByteArray,
    val byPassphrase: ByteArray,
    val byRecovery: ByteArray,
) {
    fun bytes(): ByteArray = ByteArrayOutputStream().also { bos ->
        DataOutputStream(bos).apply {
            writeInt(VAULT_MAGIC)
            writeInt(params.memoryKiB); writeInt(params.iterations); writeInt(params.parallelism)
            writeBlob(salt); writeBlob(byPassphrase); writeBlob(byRecovery)
        }
    }.toByteArray()

    fun unlock(passphrase: CharArray): ByteArray {
        val kek = Crypto.deriveKey(passphrase, salt, params)
        try {
            return Crypto.open(kek, byPassphrase, passAad(params, salt))
        } finally {
            kek.fill(0)
        }
    }

    fun unlockWithRecovery(key: String): ByteArray =
        Crypto.open(Crypto.recoveryKek(RecoveryKey.decode(key)), byRecovery, RECOVERY_AAD)

    companion object {
        val RECOVERY_AAD = "recovery".toByteArray()
        fun passAad(p: KdfParams, salt: ByteArray) =
            "pass:${p.memoryKiB}:${p.iterations}:${p.parallelism}:".toByteArray() + salt

        fun parse(bytes: ByteArray): Header {
            val d = DataInputStream(ByteArrayInputStream(bytes))
            require(d.readInt() == VAULT_MAGIC) { "Not a vault" }
            val p = KdfParams(d.readInt(), d.readInt(), d.readInt())
            return Header(p, d.readBlob(), d.readBlob(), d.readBlob())
        }

        fun wrap(dek: ByteArray, passphrase: CharArray, p: KdfParams, byRecovery: ByteArray): Header {
            val salt = Crypto.randomBytes(16)
            val kek = Crypto.deriveKey(passphrase, salt, p)
            try {
                return Header(p, salt, Crypto.seal(kek, dek, passAad(p, salt)), byRecovery)
            } finally {
                kek.fill(0)
            }
        }
    }
}

sealed class Secret {
    class Passphrase(val value: CharArray) : Secret()
    class Recovery(val key: String) : Secret()
}

class Vault(private val root: File) {
    private val dir = File(root, "vault")
    private val old = File(root, "vault.old")
    private val headerFile get() = File(dir, "header")

    init {
        // Finish or undo a restore that was interrupted.
        if (!dir.exists() && old.exists()) old.renameTo(dir)
        old.deleteRecursively()
        File(root, "vault.new").deleteRecursively()
    }

    fun exists() = headerFile.isFile

    /** Deletes the vault on this device and every card in it. */
    fun erase() { dir.deleteRecursively() }

    fun create(passphrase: CharArray, params: KdfParams = KdfParams()): Pair<Session, String> {
        check(!exists()) { "Vault already exists" }
        val dek = Crypto.randomBytes(32)
        val recovery = Crypto.randomBytes(32)
        val byRecovery = Crypto.seal(Crypto.recoveryKek(recovery), dek, Header.RECOVERY_AAD)
        File(dir, "items").mkdirs()
        writeAtomic(headerFile, Header.wrap(dek, passphrase, params, byRecovery).bytes())
        return Session(dek) to RecoveryKey.encode(recovery)
    }

    fun unlock(secret: Secret): Session = Session(dataKey(Header.parse(headerFile.readBytes()), secret))

    /** For biometric unlock, where the platform keystore hands back the data key. */
    fun unlockWithDataKey(dek: ByteArray): Session = Session(dek.copyOf()).also { it.cards() }

    /** Replaces the vault with the backup. The current vault is untouched unless the whole backup verifies. */
    fun restore(input: InputStream, secret: Secret): Session {
        val all = readLimited(input)
        val d = DataInputStream(ByteArrayInputStream(all))
        require(d.readInt() == BACKUP_MAGIC) { "Not a vault backup" }
        val headerBytes = d.readBlob()
        val dek = dataKey(Header.parse(headerBytes), secret)
        val body = Crypto.open(dek, d.readBytes(), headerBytes)
        val cards = DataInputStream(ByteArrayInputStream(body)).let { b ->
            val n = b.readInt()
            require(n in 0..MAX_CARDS) { "Corrupt backup" }
            List(n) { Card.read(b) }
        }
        body.fill(0)

        val staging = File(root, "vault.new").apply { deleteRecursively() }
        File(staging, "items").mkdirs()
        writeAtomic(File(staging, "header"), headerBytes)
        cards.forEach { writeCard(File(staging, "items"), dek, it) }
        writeOrder(staging, dek, cards.map { it.id }) // backups hold the cards in the user's order
        if (dir.exists()) check(dir.renameTo(old)) { "Could not replace vault" }
        check(staging.renameTo(dir)) { "Could not install restored vault" }
        old.deleteRecursively()
        return Session(dek)
    }

    inner class Session internal constructor(private val dek: ByteArray) {
        private var closed = false
        // Each operation works on its own copy, so lock() cannot zero a key that is in use.
        @Synchronized
        private fun key(): ByteArray {
            check(!closed) { "Vault is locked" }
            return dek.copyOf()
        }

        fun dataKeyCopy() = key()

        /** Replaces the recovery key; the old one stops working on this phone (not in old backups). */
        fun newRecoveryKey(passphrase: CharArray): String {
            val h = Header.parse(headerFile.readBytes())
            h.unlock(passphrase).fill(0)
            val recovery = Crypto.randomBytes(32)
            val wrapped = Crypto.seal(Crypto.recoveryKek(recovery), key(), Header.RECOVERY_AAD)
            writeAtomic(headerFile, Header(h.params, h.salt, h.byPassphrase, wrapped).bytes())
            return RecoveryKey.encode(recovery)
        }

        /** Cards in the order the user arranged them; cards not yet placed go last, by title. */
        fun cards(): List<Card> {
            val all = File(dir, "items").listFiles().orEmpty()
                .filter { !it.name.endsWith(".tmp") }
                .map { readCard(it) }
                .sortedBy { it.title.lowercase() }
            val rank = order().withIndex().associate { (i, id) -> id to i }
            return all.sortedBy { rank[it.id] ?: Int.MAX_VALUE }
        }

        /** Remembers the card order. Stored encrypted, like the cards. */
        fun saveOrder(ids: List<String>) = writeOrder(dir, key(), ids)

        private fun order(): List<String> {
            val f = File(dir, ORDER)
            if (!f.isFile) return emptyList()
            return try {
                String(Crypto.open(key(), f.readBytes(), ORDER_AAD)).split('\n').filter { it.isNotEmpty() }
            } catch (e: Exception) {
                emptyList() // a damaged order file only loses the arrangement
            }
        }

        fun save(card: Card) = writeCard(File(dir, "items"), key(), card)

        fun delete(id: String) {
            key()
            itemFile(File(dir, "items"), id).delete()
        }

        /** One authenticated, encrypted blob; card count and contents are not visible. */
        fun export(out: OutputStream) {
            val headerBytes = headerFile.readBytes()
            val body = ByteArrayOutputStream()
            DataOutputStream(body).apply {
                val all = cards()
                writeInt(all.size)
                all.forEach { it.write(this) }
            }
            val plain = body.toByteArray()
            val sealed = Crypto.seal(key(), plain, headerBytes)
            DataOutputStream(out).apply {
                writeInt(BACKUP_MAGIC)
                writeBlob(headerBytes)
                write(sealed)
                flush()
            }
            plain.fill(0)
        }

        fun changePassphrase(current: CharArray, next: CharArray) {
            val h = Header.parse(headerFile.readBytes())
            h.unlock(current).fill(0)
            writeAtomic(headerFile, Header.wrap(key(), next, h.params, h.byRecovery).bytes())
        }

        @Synchronized
        fun lock() {
            closed = true
            dek.fill(0)
        }

        private fun readCard(f: File): Card {
            val plain = Crypto.open(key(), f.readBytes(), aad(f.name))
            return Card.read(DataInputStream(ByteArrayInputStream(plain))).also { plain.fill(0) }
        }
    }

    private fun dataKey(h: Header, secret: Secret) = when (secret) {
        is Secret.Passphrase -> h.unlock(secret.value)
        is Secret.Recovery -> h.unlockWithRecovery(secret.key)
    }

    // The file name is bound into the ciphertext so card files cannot be swapped.
    private fun aad(id: String) = "card:$id".toByteArray()

    private fun itemFile(items: File, id: String): File {
        require(UUID.fromString(id).toString() == id) { "Bad card id" }
        return File(items, id)
    }

    private fun writeOrder(vaultDir: File, dek: ByteArray, ids: List<String>) =
        writeAtomic(File(vaultDir, ORDER), Crypto.seal(dek, ids.joinToString("\n").toByteArray(), ORDER_AAD))

    private fun writeCard(items: File, dek: ByteArray, card: Card) {
        val bos = ByteArrayOutputStream()
        card.write(DataOutputStream(bos))
        val plain = bos.toByteArray()
        items.mkdirs()
        writeAtomic(itemFile(items, card.id), Crypto.seal(dek, plain, aad(card.id)))
        plain.fill(0)
    }

    private fun writeAtomic(target: File, data: ByteArray) {
        target.parentFile?.mkdirs()
        val tmp = File(target.path + ".tmp")
        FileOutputStream(tmp).use { it.write(data); it.fd.sync() }
        Files.move(tmp.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }

    private fun readLimited(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(65536)
        while (true) {
            val n = input.read(buf)
            if (n < 0) return out.toByteArray()
            require(out.size() + n <= MAX_BACKUP) { "Backup is too large" }
            out.write(buf, 0, n)
        }
    }
}
