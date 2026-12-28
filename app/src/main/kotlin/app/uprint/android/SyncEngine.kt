package app.uprint.android

import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.SequenceInputStream
import java.security.MessageDigest
import java.util.Collections
import javax.crypto.SecretKey

/**
 * Encrypted backup of a scan folder into user-owned storage. The file content, original name,
 * and optional `.meta`/`.ocr` sidecars are inside the AES-GCM payload (v2 format); the remote
 * file name is only a hash of the local name, so the storage provider cannot read documents or
 * list their names. A local `.sync_index` tracks content digests so edited scans re-upload.
 */
class SyncEngine(private val localDir: File, private val storage: SyncStorage, private val key: SecretKey) {
    private val indexFile: File get() = File(localDir, INDEX_FILE)

    fun remoteName(localName: String): String = sha256(localName.toByteArray(Charsets.UTF_8)) + ".psenc"

    /** Uploads every local PDF that is new or changed (including `.meta`/`.ocr` edits). */
    fun backup(onProgress: (Int, Int) -> Unit = { _, _ -> }): Int {
        val files = localDir.listFiles { f -> f.isFile && f.extension == "pdf" }.orEmpty().sortedBy { it.name }
        val index = loadIndex().toMutableMap()
        var uploaded = 0
        files.forEachIndexed { i, f ->
            val remote = remoteName(f.name)
            val metaFile = File(localDir, ".meta/${f.name}.json")
            val ocrFile = File(localDir, ".ocr/${f.name}.txt")
            val metaBytes = if (metaFile.isFile) metaFile.readBytes() else ByteArray(0)
            val ocrBytes = if (ocrFile.isFile) ocrFile.readBytes() else ByteArray(0)
            val digest = combinedDigest(f, metaBytes, ocrBytes)
            if (!storage.exists(remote) || index[f.name] != digest) {
                val name = f.name.toByteArray(Charsets.UTF_8)
                val header = ByteArrayOutputStream().also { bytes ->
                    DataOutputStream(bytes).use {
                        it.writeInt(V2_MAGIC)
                        it.writeInt(name.size)
                        it.write(name)
                        it.writeLong(f.length())
                    }
                }.toByteArray()
                val trailer = ByteArrayOutputStream().also { bytes ->
                    DataOutputStream(bytes).use {
                        it.writeInt(metaBytes.size)
                        if (metaBytes.isNotEmpty()) it.write(metaBytes)
                        it.writeInt(ocrBytes.size)
                        if (ocrBytes.isNotEmpty()) it.write(ocrBytes)
                    }
                }.toByteArray()
                storage.write(remote) { out ->
                    val streams = Collections.enumeration(
                        listOf(ByteArrayInputStream(header), f.inputStream(), ByteArrayInputStream(trailer)),
                    )
                    SequenceInputStream(streams).use { combined ->
                        VaultFormat.encrypt(key, combined, out)
                    }
                }
                index[f.name] = digest
                uploaded++
            }
            onProgress(i + 1, files.size)
        }
        saveIndex(index)
        return uploaded
    }

    /** Restores encrypted files (and v2 `.meta`/`.ocr` sidecars) that are not on this phone. */
    fun restore(onProgress: (Int, Int) -> Unit = { _, _ -> }): Int {
        val remote = storage.list().filter { it.endsWith(".psenc") }
        val index = loadIndex().toMutableMap()
        var restored = 0
        remote.forEachIndexed { i, r ->
            storage.read(r).use { input ->
                VaultFormat.decryptStream(key, input).use { plain ->
                    val din = DataInputStream(BufferedInputStream(plain))
                    val first = din.readInt()
                    if (first == V2_MAGIC) {
                        val len = din.readInt()
                        require(len in 1..1024) { "Bad name header" }
                        val name = safeFileName(ByteArray(len).also { din.readFully(it) }.toString(Charsets.UTF_8))
                        val pdfLen = din.readLong()
                        require(pdfLen >= 0L) { "Bad PDF length" }
                        val target = safeTarget(name)
                        val wrotePdf = if (!target.exists()) {
                            try {
                                target.outputStream().use { copyExact(din, it, pdfLen) }
                                restored++
                                true
                            } catch (t: Throwable) {
                                target.delete()
                                throw t
                            }
                        } else {
                            skipExact(din, pdfLen)
                            false
                        }
                        val metaLen = din.readInt()
                        require(metaLen in 0..MAX_META_BYTES) { "Bad meta length" }
                        val metaBytes = if (metaLen > 0) ByteArray(metaLen).also { din.readFully(it) } else ByteArray(0)
                        if (metaBytes.isNotEmpty()) {
                            val metaTarget = File(localDir, ".meta/$name.json")
                            if (!metaTarget.exists()) {
                                metaTarget.parentFile?.mkdirs()
                                metaTarget.writeBytes(metaBytes)
                            }
                        }
                        val ocrLen = din.readInt()
                        require(ocrLen in 0..MAX_OCR_BYTES) { "Bad OCR length" }
                        val ocrBytes = if (ocrLen > 0) ByteArray(ocrLen).also { din.readFully(it) } else ByteArray(0)
                        if (ocrBytes.isNotEmpty()) {
                            val ocrTarget = File(localDir, ".ocr/$name.txt")
                            if (!ocrTarget.exists()) {
                                ocrTarget.parentFile?.mkdirs()
                                ocrTarget.writeBytes(ocrBytes)
                            }
                        }
                        if (wrotePdf) {
                            index[name] = combinedDigest(target, metaBytes, ocrBytes)
                        }
                    } else {
                        // Legacy v1 payload: plain filename + PDF bytes.
                        require(first in 1..1024) { "Bad name header" }
                        val name = safeFileName(ByteArray(first).also { din.readFully(it) }.toString(Charsets.UTF_8))
                        val target = safeTarget(name)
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
            }
            onProgress(i + 1, remote.size)
        }
        if (restored > 0) saveIndex(index)
        return restored
    }

    private fun safeTarget(name: String): File {
        val target = File(localDir, name)
        require(target.canonicalFile.parentFile == localDir.canonicalFile) { "Unsafe target path" }
        return target
    }

    private fun loadIndex(): Map<String, String> = runCatching {
        if (!indexFile.isFile) return emptyMap()
        val map = mutableMapOf<String, String>()
        indexFile.readLines(Charsets.UTF_8).forEach { line ->
            val tab = line.indexOf('\t')
            if (tab > 0 && tab < line.lastIndex) {
                val digest = line.substring(0, tab)
                val name = line.substring(tab + 1)
                map[name] = digest
            }
        }
        map
    }.getOrDefault(emptyMap())

    private fun saveIndex(map: Map<String, String>) {
        if (map.isEmpty()) return
        runCatching {
            val content = map.entries
                .sortedBy { it.key }
                .joinToString("\n") { (name, digest) -> "$digest\t$name" }
            indexFile.writeText(content, Charsets.UTF_8)
        }
    }

    companion object {
        private const val V2_MAGIC = -2
        private const val INDEX_FILE = ".sync_index"
        private const val MAX_META_BYTES = 1_048_576
        private const val MAX_OCR_BYTES = 10_485_760

        /** Rejects directory traversal, path separators, null bytes, and hidden dotfiles. */
        internal fun safeFileName(raw: String): String {
            val name = raw.trim()
            require(
                name.isNotEmpty() &&
                    !name.startsWith('.') &&
                    !name.contains('/') &&
                    !name.contains('\\') &&
                    !name.contains("..") &&
                    !name.contains('\u0000'),
            ) { "Unsafe file name: $raw" }
            return name
        }

        private fun combinedDigest(pdf: File, metaBytes: ByteArray, ocrBytes: ByteArray): String {
            val md = MessageDigest.getInstance("SHA-256")
            pdf.inputStream().buffered().use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            md.update(0)
            md.update(metaBytes)
            md.update(0)
            md.update(ocrBytes)
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        private fun copyExact(input: InputStream, out: java.io.OutputStream, length: Long) {
            val buf = ByteArray(16 * 1024)
            var left = length
            while (left > 0L) {
                val want = minOf(buf.size.toLong(), left).toInt()
                val n = input.read(buf, 0, want)
                require(n > 0) { "Unexpected end of sync stream" }
                out.write(buf, 0, n)
                left -= n
            }
        }

        private fun skipExact(input: InputStream, length: Long) {
            val buf = ByteArray(16 * 1024)
            var left = length
            while (left > 0L) {
                val want = minOf(buf.size.toLong(), left).toInt()
                val n = input.read(buf, 0, want)
                require(n > 0) { "Unexpected end of sync stream" }
                left -= n
            }
        }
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
