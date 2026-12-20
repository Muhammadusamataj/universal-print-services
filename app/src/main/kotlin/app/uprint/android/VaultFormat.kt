package app.uprint.android

import java.io.InputStream
import java.io.OutputStream
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Streaming AES-GCM container used by the vault and sync: "PSV1" + 12-byte IV + ciphertext
 * (the GCM tag is part of the ciphertext). Tampering fails authentication on read instead of
 * returning wrong data. Overloads that take a [Cipher] allow an auth-bound Keystore key
 * (BiometricPrompt CryptoObject) to be used for a single operation.
 */
internal object VaultFormat {
    private val MAGIC = byteArrayOf('P'.code.toByte(), 'S'.code.toByte(), 'V'.code.toByte(), '1'.code.toByte())
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    fun encrypt(key: SecretKey, input: InputStream, output: OutputStream) {
        encrypt(Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }, input, output)
    }

    /** Writes MAGIC + the cipher's IV + ciphertext. [cipher] must be an initialized encrypt cipher. */
    fun encrypt(cipher: Cipher, input: InputStream, output: OutputStream) {
        require(cipher.iv.size == IV_BYTES) { "Unexpected GCM IV" }
        output.write(MAGIC)
        output.write(cipher.iv)
        CipherOutputStream(output, cipher).use { out -> input.copyTo(out) }
    }

    /** Reads and validates the MAGIC header, returns the IV and leaves [input] at the ciphertext. */
    fun readHeader(input: InputStream): ByteArray {
        val magic = readExactly(input, MAGIC.size)
        require(magic.contentEquals(MAGIC)) { "Not a PrintScan vault file" }
        val iv = readExactly(input, IV_BYTES)
        require(iv.size == IV_BYTES) { "Truncated vault file" }
        return iv
    }

    fun decryptStream(key: SecretKey, input: InputStream): InputStream {
        val iv = readHeader(input)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv)) }
        return decryptStream(cipher, input)
    }

    fun decrypt(key: SecretKey, input: InputStream, output: OutputStream) {
        decryptStream(key, input).use { it.copyTo(output) }
    }

    /** Decrypts with an already initialized cipher (e.g. one authorized by BiometricPrompt). */
    fun decryptStream(cipher: Cipher, input: InputStream): InputStream = CipherInputStream(input, cipher)

    fun decrypt(cipher: Cipher, input: InputStream, output: OutputStream) {
        decryptStream(cipher, input).use { it.copyTo(output) }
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
