package app.uprint.android

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * Protects the vault's data key with an auth-bound key: `vault.key` is the data key encrypted
 * by a [Cipher] from [VaultAuthKey] (authorized by BiometricPrompt). Existing vault entries stay
 * readable because the data key itself never changes.
 */
internal object VaultKeyring {
    const val FILE = "vault.key"

    fun exists(dir: File): Boolean = File(dir, FILE).isFile

    /**
     * Opens the wrapped data key and returns its IV plus a stream positioned at the ciphertext.
     * The IV is used to build the Cipher that the biometric prompt authorizes.
     */
    fun openForUnwrap(dir: File): Pair<ByteArray, InputStream> {
        val input = File(dir, FILE).inputStream()
        return try {
            VaultFormat.readHeader(input) to input
        } catch (t: Throwable) {
            input.close()
            throw t
        }
    }

    /** Decrypts the data key with an already authorized cipher; closes [input]. */
    fun unwrap(input: InputStream, cipher: Cipher): SecretKey {
        val out = ByteArrayOutputStream()
        input.use { VaultFormat.decrypt(cipher, it, out) }
        return SecretKeySpec(out.toByteArray(), "AES")
    }

    /** Writes the data key encrypted with an authorized encrypt cipher. */
    fun wrap(dir: File, dataKey: SecretKey, cipher: Cipher) {
        dir.mkdirs()
        File(dir, FILE).outputStream().use { out ->
            VaultFormat.encrypt(cipher, dataKey.encoded.inputStream(), out)
        }
    }
}
