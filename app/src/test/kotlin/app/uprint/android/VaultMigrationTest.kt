package app.uprint.android

import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VaultMigrationTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val oldKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val newKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun rekeysEntriesAndKeepsMetadata() {
        val dir = tmp.newFolder("vault")
        val src = tmp.newFile("a.pdf").apply { writeBytes(ByteArray(500) { it.toByte() }) }
        VaultStore(dir, oldKey).put(src, "a.pdf", folder = "IDs", tags = listOf("x"), ocr = "ocr text")

        assertEquals(1, VaultMigration.rekey(dir, oldKey, newKey))

        val moved = VaultStore(dir, newKey).list()
        assertEquals(1, moved.size)
        assertEquals("a.pdf", moved[0].name)
        assertEquals("IDs", moved[0].folder)
        assertEquals(listOf("x"), moved[0].tags)
        assertEquals("ocr text", moved[0].ocr)
        assertTrue("the old key must no longer read anything", VaultStore(dir, oldKey).list().isEmpty())
    }

    @Test
    fun emptyVaultIsANoOp() {
        assertEquals(0, VaultMigration.rekey(tmp.newFolder("vault"), oldKey, newKey))
    }
}
