package app.uprint.android

import java.io.File
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The data-key wrapping used by the authorized-cipher vault unlock. */
class VaultKeyringTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val authKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val dataKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun wrap(dir: File) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, authKey) }
        VaultKeyring.wrap(dir, dataKey, cipher)
    }

    @Test
    fun wrapsAndUnwrapsTheDataKey() {
        val dir = tmp.newFolder("vault")
        wrap(dir)
        assertTrue(VaultKeyring.exists(dir))

        val (iv, input) = VaultKeyring.openForUnwrap(dir)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, authKey, GCMParameterSpec(128, iv)) }
        assertArrayEquals(dataKey.encoded, VaultKeyring.unwrap(input, cipher).encoded)
    }

    @Test
    fun aForeignKeyCannotUnwrap() {
        val dir = tmp.newFolder("vault")
        wrap(dir)
        val (iv, input) = VaultKeyring.openForUnwrap(dir)
        val wrong = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, wrong, GCMParameterSpec(128, iv)) }
        assertThrows(Exception::class.java) { VaultKeyring.unwrap(input, cipher) }
    }

    @Test
    fun missingKeyringIsReported() {
        assertTrue(!VaultKeyring.exists(tmp.newFolder("empty")))
    }
}
