package app.uprint.android

import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.SequenceInputStream
import java.security.MessageDigest
import javax.crypto.SecretKey

/**
 * Encrypted backup of a scan folder into user-owned storage. The file content *and* its original
 * name are inside the AES-GCM payload; the remote file name is only a hash of the local name, so
 * the storage provider cannot read documents or list their names.
 */
class SyncEngine(private val localDir: File, private val storage: SyncStorage, private val key: SecretKey) {
    fun remoteName(localName: String): String = sha256(localName.toByteArray(Charsets.UTF_8)) + ".psenc"

    /** Uploads every local PDF that is not there yet; returns how many were uploaded. */
    fun backup(onProgress: (Int, Int) -> Unit = { _, _ -> }): Int {
        val files = localDir.listFiles { f -> f.isFile && f.extension == "pdf" }.orEmpty().sortedBy { it.name }
        var uploaded = 0
        files.forEachIndexed { i, f ->
            val remote = remoteName(f.name)
            if (!storage.exists(remote)) {
                val name = f.name.toByteArray(Charsets.UTF_8)
                val header = ByteArrayOutputStream().also { bytes ->
                    DataOutputStream(bytes).use { it.writeInt(name.size); it.write(name) }
                }.toByteArray()
                storage.write(remote) { out ->
                    VaultFormat.encrypt(key, SequenceInputStream(ByteArrayInputStream(header), f.inputStream()), out)
                }
                uploaded++
            }
            onProgress(i + 1, files.size)
        }
        return uploaded
    }

    /** Restores encrypted files that are not on this phone; returns how many were restored. */
    fun restore(onProgress: (Int, Int) -> Unit = { _, _ -> }): Int {
        val remote = storage.list().filter { it.endsWith(".psenc") }
        var restored = 0
        remote.forEachIndexed { i, r ->
            storage.read(r).use { input ->
                VaultFormat.decryptStream(key, input).use { plain ->
                    val din = DataInputStream(BufferedInputStream(plain))
                    val len = din.readInt()
                    require(len in 1..1024) { "Bad name header" }
                    val name = ByteArray(len).also { din.readFully(it) }.toString(Charsets.UTF_8)
                    val target = File(localDir, name)
                    if (!target.exists()) {
                        try {
                            target.outputStream().use { din.copyTo(it) }
                            restored++
                        } catch (t: Throwable) {
                            target.delete()
                            throw t
                        }
                    }
                }
            }
            onProgress(i + 1, remote.size)
        }
        return restored
    }
}

/**
 * Keyring stored in the sync folder: a public salt plus the master key wrapped by the passphrase
 * and by the recovery key. Losing both means the data cannot be recovered.
 */
class SyncKeyring(private val storage: SyncStorage) {
    fun exists(): Boolean = storage.exists(SALT) && storage.exists(WRAPPED_PASS)

    /** First setup: returns the master key and the one-time recovery key to show the user. */
    fun setup(passphrase: String): Pair<SecretKey, String> {
        val salt = SyncCrypto.newSalt()
        val master = SyncCrypto.newMasterKey()
        val recovery = SyncCrypto.newRecoveryKey()
        storage.write(SALT) { it.write(salt) }
        storage.write(WRAPPED_PASS) { it.write(SyncCrypto.wrap(master, passphrase, salt)) }
        storage.write(WRAPPED_RECOVERY) { it.write(SyncCrypto.wrap(master, recovery, salt)) }
        return master to recovery
    }

    fun unlock(passphrase: String): SecretKey = SyncCrypto.unwrap(read(WRAPPED_PASS), passphrase, read(SALT))

    fun unlockWithRecovery(recoveryKey: String): SecretKey = SyncCrypto.unwrap(read(WRAPPED_RECOVERY), recoveryKey, read(SALT))

    private fun read(name: String): ByteArray = storage.read(name).use { it.readBytes() }

    companion object {
        const val SALT = "psync.salt"
        const val WRAPPED_PASS = "psync.key"
        const val WRAPPED_RECOVERY = "psync.recovery"
    }
}

private fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
