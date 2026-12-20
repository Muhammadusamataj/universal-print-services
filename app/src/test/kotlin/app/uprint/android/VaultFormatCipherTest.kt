package app.uprint.android

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** The cipher-based path used by a BiometricPrompt CryptoObject. */
class VaultFormatCipherTest {
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val plain = ByteArray(4096) { (it % 251).toByte() }

    private fun encryptWithCipher(): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        return ByteArrayOutputStream().also { VaultFormat.encrypt(cipher, plain.inputStream(), it) }.toByteArray()
    }

    @Test
    fun cipherBasedRoundTrip() {
        val input = ByteArrayInputStream(encryptWithCipher())
        val iv = VaultFormat.readHeader(input)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv)) }
        val out = ByteArrayOutputStream()
        VaultFormat.decrypt(cipher, input, out)
        assertArrayEquals(plain, out.toByteArray())
    }

    @Test
    fun tamperedCiphertextIsRejected() {
        val bytes = encryptWithCipher()
        bytes[bytes.size - 1] = (bytes.last().toInt() xor 1).toByte()
        val input = ByteArrayInputStream(bytes)
        val iv = VaultFormat.readHeader(input)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv)) }
        assertThrows(Exception::class.java) { VaultFormat.decrypt(cipher, input, ByteArrayOutputStream()) }
    }

    @Test
    fun aForeignKeyIsRejected() {
        val input = ByteArrayInputStream(encryptWithCipher())
        val iv = VaultFormat.readHeader(input)
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, other, GCMParameterSpec(128, iv)) }
        assertThrows(Exception::class.java) { VaultFormat.decrypt(cipher, input, ByteArrayOutputStream()) }
    }
}
