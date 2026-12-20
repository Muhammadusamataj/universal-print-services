package app.uprint.android

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * End-to-end sync keys. A random master key encrypts the files; it is wrapped separately by a
 * passphrase-derived key and by a recovery key. Only the public salt and the wrapped blobs are
 * stored in the sync folder, so neither the passphrase nor the recovery key ever leaves the phone.
 */
object SyncCrypto {
    private const val ITERATIONS = 310_000
    private const val KEY_BITS = 256
    private const val IV = 12
    private const val TAG_BITS = 128

    fun newSalt(): ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }

    fun newMasterKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(KEY_BITS) }.generateKey()

    /** High-entropy fallback if the passphrase is forgotten. Shown to the user exactly once. */
    fun newRecoveryKey(): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })

    fun deriveKek(secret: String, salt: ByteArray): SecretKey {
        val spec = PBEKeySpec(secret.toCharArray(), salt, ITERATIONS, KEY_BITS)
        try {
            val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(raw, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    /** IV + AES-GCM ciphertext of the master key, encrypted with a key derived from [secret]. */
    fun wrap(master: SecretKey, secret: String, salt: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, deriveKek(secret, salt)) }
        return c.iv + c.doFinal(master.encoded)
    }

    fun unwrap(wrapped: ByteArray, secret: String, salt: ByteArray): SecretKey {
        require(wrapped.size > IV) { "Wrapped key is truncated" }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, deriveKek(secret, salt), GCMParameterSpec(TAG_BITS, wrapped.copyOfRange(0, IV)))
        }
        return SecretKeySpec(c.doFinal(wrapped.copyOfRange(IV, wrapped.size)), "AES")
    }
}
