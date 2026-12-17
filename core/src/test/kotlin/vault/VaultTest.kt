package vault

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

class VaultTest {
    @get:Rule val tmp = TemporaryFolder()
    private val fast = KdfParams(memoryKiB = 1024, iterations = 1)
    private val pass = "correct horse battery".toCharArray()
    private fun vault(dir: File = tmp.newFolder()) = Vault(dir)
    private fun card(title: String = "SECRET-TITLE") =
        Card(UUID.randomUUID().toString(), title, "Test Person", "123456AB", "2030-01-02", "", byteArrayOf(1, 2, 3), null)

    private fun backup(s: Vault.Session) = ByteArrayOutputStream().also { s.export(it) }.toByteArray()

    @Test fun saveAndReopen() {
        val dir = tmp.newFolder()
        vault(dir).create(pass, fast).first.save(card())
        val c = vault(dir).unlock(Secret.Passphrase(pass)).cards().single()
        assertEquals("123456AB", c.number)
        assertArrayEquals(byteArrayOf(1, 2, 3), c.front)
    }

    @Test fun orderIsKeptAndSurvivesBackup() {
        val dir = tmp.newFolder()
        val s = vault(dir).create(pass, fast).first
        val a = card("A"); val b = card("B"); val c = card("C")
        listOf(a, b, c).forEach { s.save(it) }
        s.saveOrder(listOf(c.id, a.id, b.id))
        assertEquals(listOf("C", "A", "B"), vault(dir).unlock(Secret.Passphrase(pass)).cards().map { it.title })
        val d = card("D"); s.save(d)
        assertEquals(listOf("C", "A", "B", "D"), s.cards().map { it.title })
        val restored = vault().restore(backup(s).inputStream(), Secret.Passphrase(pass))
        assertEquals(listOf("C", "A", "B", "D"), restored.cards().map { it.title })
    }

    @Test fun eraseAllowsNewVault() {
        val dir = tmp.newFolder()
        vault(dir).create(pass, fast).first.save(card())
        vault(dir).erase()
        assertFalse(vault(dir).exists())
        assertTrue(vault(dir).create(pass, fast).first.cards().isEmpty())
    }

    @Test fun wrongPassphraseFails() {
        val v = vault()
        v.create(pass, fast)
        assertThrows(Exception::class.java) { v.unlock(Secret.Passphrase("wrong".toCharArray())) }
    }

    @Test fun nothingReadableOnDiskOrInBackup() {
        val dir = tmp.newFolder()
        val s = vault(dir).create(pass, fast).first
        s.save(card())
        val blobs = dir.walk().filter { it.isFile }.map { it.readBytes() }.toList() + backup(s)
        blobs.forEach {
            val text = String(it, Charsets.ISO_8859_1)
            assertFalse(text.contains("SECRET-TITLE"))
            assertFalse(text.contains("123456AB"))
        }
    }

    @Test fun recoveryKeyUnlocksEvenWhenTypedSloppily() {
        val v = vault()
        val (s, key) = v.create(pass, fast)
        s.save(card())
        assertEquals(1, v.unlock(Secret.Recovery(key.lowercase().replace("-", " "))).cards().size)
    }

    @Test fun recoveryKeyRoundTrip() = repeat(200) {
        val b = Crypto.randomBytes(32)
        assertArrayEquals(b, RecoveryKey.decode(RecoveryKey.encode(b)))
    }

    @Test fun backupRestoresOnNewPhone() {
        val (s, key) = vault().create(pass, fast)
        s.save(card("A")); s.save(card("B"))
        val data = backup(s)
        val fresh = vault()
        assertEquals(2, fresh.restore(data.inputStream(), Secret.Passphrase(pass)).cards().size)
        assertEquals(2, vault().restore(data.inputStream(), Secret.Recovery(key)).cards().size)
        assertTrue(fresh.exists())
    }

    @Test fun damagedBackupLeavesVaultAlone() {
        val v = vault()
        val s = v.create(pass, fast).first
        s.save(card("KEEP"))
        val good = backup(s)
        val flipped = good.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        for (bad in listOf(flipped, good.copyOf(good.size - 5), ByteArray(3))) {
            assertThrows(Exception::class.java) { v.restore(bad.inputStream(), Secret.Passphrase(pass)) }
        }
        assertEquals("KEEP", v.unlock(Secret.Passphrase(pass)).cards().single().title)
    }

    @Test fun swappedCardFilesAreRejected() {
        val dir = tmp.newFolder()
        val s = vault(dir).create(pass, fast).first
        val a = card("A"); val b = card("B")
        s.save(a); s.save(b)
        val items = File(dir, "vault/items")
        File(items, a.id).writeBytes(File(items, b.id).inputStream().use { it.readBytes() })
        assertThrows(Exception::class.java) { s.cards() }
    }

    @Test fun changePassphraseAndLock() {
        val v = vault()
        val (s, key) = v.create(pass, fast)
        s.changePassphrase(pass, "a brand new phrase".toCharArray())
        assertThrows(Exception::class.java) { v.unlock(Secret.Passphrase(pass)) }
        v.unlock(Secret.Passphrase("a brand new phrase".toCharArray()))
        v.unlock(Secret.Recovery(key))
        s.lock()
        assertThrows(IllegalStateException::class.java) { s.save(card()) }
    }

    @Test fun hostileSettingsAndIdsAreRefused() {
        assertThrows(IllegalArgumentException::class.java) { KdfParams(memoryKiB = Int.MAX_VALUE) }
        val s = vault().create(pass, fast).first
        assertThrows(IllegalArgumentException::class.java) {
            s.save(Card("../../x", "t", "", "", "", "", byteArrayOf(1), null))
        }
    }

    @Test fun newRecoveryKeyReplacesOld() {
        val v = vault()
        val (s, old) = v.create(pass, fast)
        assertThrows(Exception::class.java) { s.newRecoveryKey("wrong".toCharArray()) }
        val next = s.newRecoveryKey(pass)
        assertThrows(Exception::class.java) { v.unlock(Secret.Recovery(old)) }
        v.unlock(Secret.Recovery(next))
        v.unlock(Secret.Passphrase(pass))
    }

    @Test fun ocrGuesses() {
        val r = OcrParser.parse("SZEMÉLYAZONOSÍTÓ\n123456 AB\n01 02 1990\n15.03.2031")
        assertEquals(Suggestion("123456AB", "2031-03-15"), r)
        assertEquals(Suggestion("", ""), OcrParser.parse("HELLO 99.99.2020"))
    }
}
