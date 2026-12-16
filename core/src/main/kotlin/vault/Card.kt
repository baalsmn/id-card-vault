package vault

import java.io.DataInputStream
import java.io.DataOutputStream

class Card(
    val id: String,
    val title: String,
    val holder: String,
    val number: String,
    val expiry: String,
    val notes: String,
    val front: ByteArray,
    val back: ByteArray?,
) {
    internal fun write(out: DataOutputStream) {
        listOf(id, title, holder, number, expiry, notes).forEach { out.writeBlob(it.toByteArray()) }
        out.writeBlob(front)
        out.writeBlob(back ?: ByteArray(0))
    }

    companion object {
        internal fun read(input: DataInputStream): Card {
            val s = List(6) { String(input.readBlob()) }
            val front = input.readBlob()
            val back = input.readBlob()
            return Card(s[0], s[1], s[2], s[3], s[4], s[5], front, back.takeIf { it.isNotEmpty() })
        }
    }
}

internal const val MAX_BLOB = 32 * 1024 * 1024

internal fun DataOutputStream.writeBlob(b: ByteArray) {
    require(b.size <= MAX_BLOB) { "Item too large" }
    writeInt(b.size)
    write(b)
}

internal fun DataInputStream.readBlob(): ByteArray {
    val n = readInt()
    require(n in 0..MAX_BLOB) { "Corrupt data" }
    return ByteArray(n).also { readFully(it) }
}
