package app.uprint.android

import java.io.File
import javax.crypto.AEADBadTagException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SyncEngineTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val key = SyncCrypto.newMasterKey()

    @Test
    fun backupHidesNamesAndRestoreReturnsThem() {
        val local = tmp.newFolder("local")
        File(local, "A Scan.pdf").writeBytes(ByteArray(1024) { it.toByte() })
        File(local, "B Scan.pdf").writeBytes(ByteArray(2048) { (it % 200).toByte() })
        val remote = FolderSyncStorage(tmp.newFolder("remote"))

        assertEquals(2, SyncEngine(local, remote, key).backup())
        val names = remote.list()
        assertEquals(2, names.size)
        assertFalse("file names must not leak", names.any { it.contains("Scan") || it.contains(".pdf") })

        // A second backup uploads nothing.
        assertEquals(0, SyncEngine(local, remote, key).backup())

        val restoredDir = tmp.newFolder("restored")
        assertEquals(2, SyncEngine(restoredDir, remote, key).restore())
        assertArrayEquals(File(local, "A Scan.pdf").readBytes(), File(restoredDir, "A Scan.pdf").readBytes())
        assertArrayEquals(File(local, "B Scan.pdf").readBytes(), File(restoredDir, "B Scan.pdf").readBytes())
    }

    @Test
    fun wrongKeyCannotRestore() {
        val local = tmp.newFolder("local")
        File(local, "x.pdf").writeBytes(ByteArray(64) { 1 })
        val remote = FolderSyncStorage(tmp.newFolder("remote"))
        SyncEngine(local, remote, key).backup()

        assertThrows(Exception::class.java) {
            SyncEngine(tmp.newFolder("restored"), remote, SyncCrypto.newMasterKey()).restore()
        }
    }

    @Test
    fun editedPdfReuploadsAndSidecarsRestore() {
        val local = tmp.newFolder("local")
        val pdf = File(local, "Doc.pdf").apply { writeBytes(ByteArray(128) { 1 }) }
        val meta = File(local, ".meta/Doc.pdf.json").apply { parentFile?.mkdirs(); writeText("""{"folder":"Work","tags":["tax"]}""") }
        val ocr = File(local, ".ocr/Doc.pdf.txt").apply { parentFile?.mkdirs(); writeText("Invoice 999") }
        val remote = FolderSyncStorage(tmp.newFolder("remote"))

        val engine = SyncEngine(local, remote, key)
        assertEquals(1, engine.backup())
        assertEquals(0, engine.backup())
        assertEquals(1, remote.list().size)

        // Modify the PDF content -> backup must detect digest change and re-upload.
        val updatedBytes = ByteArray(256) { 7 }
        pdf.writeBytes(updatedBytes)
        assertEquals(1, engine.backup())
        assertEquals(0, engine.backup())

        // Modify sidecar metadata -> backup must re-upload.
        meta.writeText("""{"folder":"Work/2026","tags":["tax"]}""")
        assertEquals(1, engine.backup())

        val restoredDir = tmp.newFolder("restored")
        assertEquals(1, SyncEngine(restoredDir, remote, key).restore())
        assertArrayEquals(updatedBytes, File(restoredDir, "Doc.pdf").readBytes())
        assertEquals(meta.readText(), File(restoredDir, ".meta/Doc.pdf.json").readText())
        assertEquals(ocr.readText(), File(restoredDir, ".ocr/Doc.pdf.txt").readText())
    }

    @Test
    fun unsafeFileNamesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { SyncEngine.safeFileName("../evil.pdf") }
        assertThrows(IllegalArgumentException::class.java) { SyncEngine.safeFileName("sub/file.pdf") }
        assertThrows(IllegalArgumentException::class.java) { SyncEngine.safeFileName(".hidden.pdf") }
        assertThrows(IllegalArgumentException::class.java) { SyncEngine.safeFileName("bad\\name.pdf") }
        assertEquals("Good Scan.pdf", SyncEngine.safeFileName("Good Scan.pdf"))
    }

    @Test
    fun keyringUnlocksWithPassphraseOrRecoveryKey() {
        val storage = FolderSyncStorage(tmp.newFolder("sync"))
        val keyring = SyncKeyring(storage)
        assertFalse(keyring.exists())

        val (master, recovery) = keyring.setup("my passphrase")
        assertTrue(keyring.exists())
        assertArrayEquals(master.encoded, keyring.unlock("my passphrase").encoded)
        assertArrayEquals(master.encoded, keyring.unlockWithRecovery(recovery).encoded)
        assertThrows(AEADBadTagException::class.java) { keyring.unlock("wrong") }
    }
}
