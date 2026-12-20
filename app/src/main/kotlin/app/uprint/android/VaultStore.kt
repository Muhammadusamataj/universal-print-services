package app.uprint.android

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.UUID
import javax.crypto.SecretKey

/**
 * Encrypted document vault. Each entry is `<id>.enc` (AES-GCM via [VaultFormat]) plus an
 * encrypted `<id>.meta` record (display name, size, creation time, folder, tags, OCR text).
 * The key is injected so the storage layer is unit-testable on the JVM; on Android it comes
 * from the Keystore. Nothing readable about the document is stored in plaintext.
 */
class VaultStore(private val root: File, private val key: SecretKey) {
    data class Entry(
        val id: String,
        val name: String,
        val size: Long,
        val created: Long,
        val folder: String? = null,
        val tags: List<String> = emptyList(),
        val ocr: String? = null,
    )

    fun list(): List<Entry> = root.listFiles { f -> f.isFile && f.extension == "meta" }.orEmpty()
        .mapNotNull { readMeta(it) }
        .sortedByDescending { it.created }

    fun put(source: File, name: String, folder: String? = null, tags: List<String> = emptyList(), ocr: String? = null): Entry {
        root.mkdirs()
        val id = UUID.randomUUID().toString()
        File(root, "$id.enc").outputStream().use { out ->
            source.inputStream().use { input -> VaultFormat.encrypt(key, input, out) }
        }
        val entry = Entry(id, name, source.length(), System.currentTimeMillis(), folder, tags, ocr)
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

    // ---- Metadata (encrypted; legacy plaintext records are still readable) ----

    private fun readMeta(f: File): Entry? = runCatching {
        val raw = f.readBytes()
        val text = runCatching {
            val plain = ByteArrayOutputStream()
            VaultFormat.decrypt(key, raw.inputStream(), plain)
            plain.toString(Charsets.UTF_8.name())
        }.getOrElse { raw.toString(Charsets.UTF_8) } // v1.9.x wrote plaintext metadata
        val lines = text.lineSequence().toList()
        if (lines.firstOrNull() == "v1") {
            fun field(i: Int): String? = lines.getOrNull(i)?.takeIf { it != "-" }?.let { b64d(it) }
            Entry(
                id = f.nameWithoutExtension,
                name = field(3) ?: return@runCatching null,
                size = lines.getOrNull(2)?.toLongOrNull() ?: 0L,
                created = lines.getOrNull(1)?.toLongOrNull() ?: 0L,
                folder = field(4),
                tags = field(5)?.split('\u0001')?.filter { it.isNotBlank() } ?: emptyList(),
                ocr = field(6),
            )
        } else {
            Entry(
                id = f.nameWithoutExtension,
                name = Base64.getDecoder().decode(lines[2]).toString(Charsets.UTF_8),
                size = lines[1].toLong(),
                created = lines[0].toLong(),
            )
        }
    }.getOrNull()

    private fun writeMeta(e: Entry) {
        fun enc(s: String?): String = s?.takeIf { it.isNotEmpty() }?.let { Base64.getEncoder().encodeToString(it.toByteArray(Charsets.UTF_8)) } ?: "-"
        val text = listOf(
            "v1", e.created.toString(), e.size.toString(), enc(e.name), enc(e.folder),
            enc(e.tags.joinToString("\u0001")), enc(e.ocr),
        ).joinToString("\n")
        File(root, e.id + ".meta").outputStream().use { out ->
            VaultFormat.encrypt(key, text.toByteArray(Charsets.UTF_8).inputStream(), out)
        }
    }

    private fun b64d(s: String): String = Base64.getDecoder().decode(s).toString(Charsets.UTF_8)
}
