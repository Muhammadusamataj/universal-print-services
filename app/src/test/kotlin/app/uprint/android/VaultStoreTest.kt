package app.uprint.android

import java.io.File
import java.io.IOException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VaultStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun source(): File = tmp.newFile("scan.pdf").apply { writeBytes(ByteArray(4096) { (it % 251).toByte() }) }

    @Test
    fun encryptsRestoresAndDeletes() {
        val store = VaultStore(tmp.newFolder("vault"), key)
        val src = source()
        val entry = store.put(src, "scan.pdf")

        assertEquals("scan.pdf", entry.name)
        assertEquals(src.length(), entry.size)
        assertEquals(1, store.list().size)
        assertFalse("the vault file must not be plaintext", File(tmp.root, "vault/${entry.id}.enc").readBytes().contentEquals(src.readBytes()))

        val restored = File(tmp.root, "restored.pdf")
        store.restore(entry, restored)
        assertTrue(restored.readBytes().contentEquals(src.readBytes()))

        store.delete(entry)
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun tamperedCiphertextIsRejected() {
        val store = VaultStore(tmp.newFolder("vault"), key)
        val entry = store.put(source(), "scan.pdf")
        val enc = File(tmp.root, "vault/${entry.id}.enc")
        val bytes = enc.readBytes()
        bytes[bytes.size - 1] = (bytes.last().toInt() xor 1).toByte()
        enc.writeBytes(bytes)

        val target = File(tmp.root, "tampered.pdf")
        assertThrows(IOException::class.java) { store.restore(entry, target) }
        assertFalse(target.isFile && target.length() > 0)
    }

    @Test
    fun wrongKeyIsRejected() {
        val store = VaultStore(tmp.newFolder("vault"), key)
        val entry = store.put(source(), "scan.pdf")
        val other = VaultStore(File(tmp.root, "vault"), KeyGenerator.getInstance("AES").apply { init(256) }.generateKey())
        assertThrows(IOException::class.java) { other.restore(entry, File(tmp.root, "wrong.pdf")) }
    }
}
