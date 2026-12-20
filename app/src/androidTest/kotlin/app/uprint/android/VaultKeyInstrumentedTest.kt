package app.uprint.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Proves the real Android Keystore key can encrypt and decrypt vault files on this device. */
@RunWith(AndroidJUnit4::class)
class VaultKeyInstrumentedTest {
    @Test
    fun keystoreKeyRoundTrips() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(ctx.filesDir, "vault-keystore-test").apply { deleteRecursively(); mkdirs() }
        val src = File(ctx.cacheDir, "vault-keystore-src.bin").apply { writeBytes(ByteArray(2048) { (it % 253).toByte() }) }
        val out = File(ctx.cacheDir, "vault-keystore-out.bin")
        try {
            val store = VaultStore(root, VaultKey.get())
            val entry = store.put(src, "vault-keystore-src.bin")
            store.restore(entry, out)
            assertTrue(out.readBytes().contentEquals(src.readBytes()))

            // A second key handle must resolve to the same Keystore alias and read the entry again.
            val reopened = VaultStore(root, VaultKey.get())
            assertTrue(reopened.list().any { it.id == entry.id })
            reopened.restore(reopened.list().first { it.id == entry.id }, out)
            assertTrue(out.readBytes().contentEquals(src.readBytes()))
        } finally {
            root.deleteRecursively()
            src.delete()
            out.delete()
        }
    }
}
