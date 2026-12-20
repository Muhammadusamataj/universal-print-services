package app.uprint.android

import java.io.File
import java.util.Base64
import java.util.UUID
import javax.crypto.SecretKey

/**
 * Encrypted document vault. Each entry is `<id>.enc` (AES-GCM via [VaultFormat]) plus a small
 * `<id>.meta` record with the display name, size and creation time. The key is injected so the
 * storage layer is unit-testable on the JVM; on Android it comes from the Keystore.
 */
class VaultStore(private val root: File, private val key: SecretKey) {
    data class Entry(val id: String, val name: String, val size: Long, val created: Long)

    fun list(): List<Entry> = root.listFiles { f -> f.isFile && f.extension == "meta" }.orEmpty()
        .mapNotNull { readMeta(it) }
        .sortedByDescending { it.created }

    fun put(source: File, name: String): Entry {
        root.mkdirs()
        val id = UUID.randomUUID().toString()
        File(root, "$id.enc").outputStream().use { out ->
            source.inputStream().use { input -> VaultFormat.encrypt(key, input, out) }
        }
        val entry = Entry(id, name, source.length(), System.currentTimeMillis())
        writeMeta(entry)
        return entry
    }

    fun restore(entry: Entry, target: File) {
        val enc = File(root, entry.id + ".enc")
        require(enc.isFile) { "Vault entry is missing" }
        target.parentFile?.mkdirs()
        try {
            target.outputStream().use { out -> enc.inputStream().use { input -> VaultFormat.decrypt(key, input, out) } }
        } catch (t: Throwable) {
            // AES-GCM may release plaintext before the tag is checked: never keep a failed restore.
            target.delete()
            throw t
        }
    }

    fun delete(entry: Entry) {
        File(root, entry.id + ".enc").delete()
        File(root, entry.id + ".meta").delete()
    }

    private fun readMeta(f: File): Entry? = runCatching {
        val lines = f.readText().lineSequence().toList()
        Entry(f.nameWithoutExtension, Base64.getDecoder().decode(lines[2]).toString(Charsets.UTF_8), lines[1].toLong(), lines[0].toLong())
    }.getOrNull()

    private fun writeMeta(e: Entry) {
        File(root, e.id + ".meta").writeText(
            listOf(e.created, e.size, Base64.getEncoder().encodeToString(e.name.toByteArray(Charsets.UTF_8))).joinToString("\n"),
        )
    }
}
