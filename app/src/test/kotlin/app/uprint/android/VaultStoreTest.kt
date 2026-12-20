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

    @Test
    fun metadataIsEncryptedAndPreserved() {
        val root = tmp.newFolder("vault")
        val store = VaultStore(root, key)
        val entry = store.put(source(), "secret-name.pdf", folder = "IDs", tags = listOf("passport", "2026"), ocr = "some recognised text")

        val reloaded = VaultStore(root, key).list().first()
        assertEquals("secret-name.pdf", reloaded.name)
        assertEquals("IDs", reloaded.folder)
        assertEquals(listOf("passport", "2026"), reloaded.tags)
        assertEquals("some recognised text", reloaded.ocr)

        val metaBytes = File(root, entry.id + ".meta").readBytes()
        assertFalse(
            "the document name must not be readable on disk",
            metaBytes.toString(Charsets.ISO_8859_1).contains("secret-name"),
        )
    }

    @Test
    fun legacyPlaintextMetadataStillLists() {
        val root = tmp.newFolder("vault")
        File(root, "legacy.meta").writeText("1234\n99\n" + java.util.Base64.getEncoder().encodeToString("old.pdf".toByteArray()))
        val entry = VaultStore(root, key).list().first()
        assertEquals("old.pdf", entry.name)
        assertEquals(99L, entry.size)
    }
}
