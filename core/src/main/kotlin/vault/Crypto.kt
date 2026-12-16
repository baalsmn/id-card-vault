package vault

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class KdfParams(val memoryKiB: Int = 65536, val iterations: Int = 3, val parallelism: Int = 1) {
    // Bounds stop a crafted backup file from exhausting the phone's memory or CPU.
    init {
        require(memoryKiB in 8..262144 && iterations in 1..10 && parallelism in 1..4) { "Unsupported KDF settings" }
    }
}

object Crypto {
    private val random = SecureRandom()
    private const val IV = 12

    fun randomBytes(n: Int) = ByteArray(n).also { random.nextBytes(it) }

    fun deriveKey(passphrase: CharArray, salt: ByteArray, p: KdfParams): ByteArray {
        val encoded = Charsets.UTF_8.encode(java.nio.CharBuffer.wrap(passphrase))
        val bytes = ByteArray(encoded.remaining()).also { encoded.get(it) }
        try {
            val gen = Argon2BytesGenerator()
            gen.init(
                Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                    .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                    .withSalt(salt).withMemoryAsKB(p.memoryKiB)
                    .withIterations(p.iterations).withParallelism(p.parallelism).build()
            )
            return ByteArray(32).also { gen.generateBytes(bytes, it) }
        } finally {
            bytes.fill(0)
            if (encoded.hasArray()) encoded.array().fill(0)
        }
    }

    fun recoveryKek(secret: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").run { update("idvault-recovery".toByteArray()); digest(secret) }

    /** AES-256-GCM with a fresh random nonce. Output: nonce || ciphertext || tag. */
    fun seal(key: ByteArray, plain: ByteArray, aad: ByteArray): ByteArray {
        val iv = randomBytes(IV)
        val c = cipher(Cipher.ENCRYPT_MODE, key, iv, aad)
        return ByteBuffer.allocate(IV + c.getOutputSize(plain.size)).put(iv).put(c.doFinal(plain)).array()
    }

    /** Throws if the key is wrong or anything was modified. */
    fun open(key: ByteArray, sealed: ByteArray, aad: ByteArray): ByteArray {
        require(sealed.size >= IV + 16) { "Data is truncated" }
        return cipher(Cipher.DECRYPT_MODE, key, sealed.copyOf(IV), aad).doFinal(sealed, IV, sealed.size - IV)
    }

    private fun cipher(mode: Int, key: ByteArray, iv: ByteArray, aad: ByteArray) =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            updateAAD(aad)
        }
}

/** 256-bit recovery key in Crockford base32, grouped for writing down. */
object RecoveryKey {
    private const val ABC = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    fun encode(bytes: ByteArray): String {
        val out = StringBuilder()
        var buf = 0
        var bits = 0
        for (b in bytes) {
            buf = (buf shl 8) or (b.toInt() and 0xff)
            bits += 8
            while (bits >= 5) { bits -= 5; out.append(ABC[(buf shr bits) and 31]) }
        }
        if (bits > 0) out.append(ABC[(buf shl (5 - bits)) and 31])
        return out.chunked(4).joinToString("-")
    }

    fun decode(text: String): ByteArray {
        val clean = text.uppercase().filter { it.isLetterOrDigit() }.replace('O', '0').replace('I', '1').replace('L', '1')
        require(clean.length == 52) { "A recovery key has 52 characters" }
        val out = ByteArray(32)
        var buf = 0
        var bits = 0
        var i = 0
        for (ch in clean) {
            val v = ABC.indexOf(ch)
            require(v >= 0) { "Invalid character in recovery key" }
            buf = ((buf shl 5) or v) and 0xffff
            bits += 5
            if (bits >= 8 && i < 32) { bits -= 8; out[i++] = (buf shr bits).toByte() }
        }
        return out
    }
}
