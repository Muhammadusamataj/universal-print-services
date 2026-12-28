package app.uprint.android

import java.io.File
import javax.crypto.SecretKey

/**
 * Moves every vault entry (and its encrypted metadata) from one data key to another.
 * This is the step that lets the vault switch to an auth-bound key without losing documents:
 * after it, only the key held by [VaultKeyring] can read the vault.
 */
internal object VaultMigration {
    /** Returns how many entries were moved. Safe to call with an empty vault. */
    fun rekey(dir: File, oldKey: SecretKey, newKey: SecretKey): Int {
        val oldEnc = oldKey.encoded
        val newEnc = newKey.encoded
        if (oldEnc != null && newEnc != null) {
            require(!oldEnc.contentEquals(newEnc)) { "Keys are identical" }
        }
        val old = VaultStore(dir, oldKey)
        val new = VaultStore(dir, newKey)
        var moved = 0
        old.list().forEach { entry ->
            val tmp = File.createTempFile("rekey", ".pdf", dir)
            try {
                old.restore(entry, tmp)
                new.put(tmp, entry.name, entry.folder, entry.tags, entry.ocr)
                old.delete(entry)
                moved++
            } finally {
                tmp.delete()
            }
        }
        return moved
    }
}
