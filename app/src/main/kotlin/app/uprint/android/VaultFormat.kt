package app.uprint.android

import java.io.InputStream
import java.io.OutputStream
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Streaming AES-GCM container used by the vault: "PSV1" + 12-byte IV + ciphertext (the GCM tag is
 * part of the ciphertext). Tampering fails authentication on read instead of returning wrong data.
 */
internal object VaultFormat {
    private val MAGIC = byteArrayOf('P'.code.toByte(), 'S'.code.toByte(), 'V'.code.toByte(), '1'.code.toByte())
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    fun encrypt(key: SecretKey, input: InputStream, output: OutputStream) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        output.write(MAGIC)
        output.write(cipher.iv)
        CipherOutputStream(output, cipher).use { out -> input.copyTo(out) }
    }

    fun decrypt(key: SecretKey, input: InputStream, output: OutputStream) {
        decryptStream(key, input).use { it.copyTo(output) }
    }

    /** The authenticated plaintext stream (magic and IV are consumed here). */
    fun decryptStream(key: SecretKey, input: InputStream): InputStream {
        val magic = readExactly(input, MAGIC.size)
        require(magic.contentEquals(MAGIC)) { "Not a PrintScan vault file" }
        val iv = readExactly(input, IV_BYTES)
        require(iv.size == IV_BYTES) { "Truncated vault file" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv)) }
        return CipherInputStream(input, cipher)
    }

    private fun readExactly(input: InputStream, n: Int): ByteArray {
        val b = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = input.read(b, off, n - off)
            if (r < 0) break
            off += r
        }
        return if (off == n) b else b.copyOf(off)
    }
}
