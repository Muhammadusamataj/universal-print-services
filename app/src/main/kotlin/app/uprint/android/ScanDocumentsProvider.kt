package app.uprint.android

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.runBlocking

/** Document ids used by [ScanDocumentsProvider]; pure so they can be unit-tested. */
internal object ScanDocIds {
    const val ROOT = "root"
    private const val SCAN = "scan:"
    private const val FOLDER = "folder:"

    fun scan(name: String) = SCAN + name
    fun folder(name: String) = FOLDER + name
    fun isFolder(id: String) = id.startsWith(FOLDER)
    fun isScan(id: String) = id.startsWith(SCAN)

    /** The file or folder name, or null for the root. Everything after the first ':' is the name. */
    fun nameOf(id: String): String? = when {
        isFolder(id) -> id.removePrefix(FOLDER)
        isScan(id) -> id.removePrefix(SCAN)
        else -> null
    }
}

/**
 * Exposes the saved scans (and their virtual folders) to the Android document picker, so any app
 * can open a PrintScan Pro document. Read-only: the provider never deletes or creates files.
 */
class ScanDocumentsProvider : DocumentsProvider() {
    private val ctx get() = context!!

    private fun store() = ScanStore(ctx)

    // Scans without the (expensive) page counting that the in-app list does.
    private fun scans(): List<SavedScan> = store().dir.listFiles { f -> f.isFile && f.extension == "pdf" }.orEmpty()
        .sortedByDescending { it.lastModified() }
        .map { SavedScan(it, 0) }

    private fun meta(): Map<String, ScanMeta> = runBlocking { store().allMeta() }

    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(projection ?: DEFAULT_ROOT_PROJECTION)
        val row = cursor.newRow()
        row.put(projection, Root.COLUMN_ROOT_ID, ScanDocIds.ROOT)
        row.put(projection, Root.COLUMN_DOCUMENT_ID, ScanDocIds.ROOT)
        row.put(projection, Root.COLUMN_TITLE, ctx.getString(R.string.app_name))
        row.put(projection, Root.COLUMN_SUMMARY, ctx.getString(R.string.my_scans))
        row.put(projection, Root.COLUMN_MIME_TYPES, "application/pdf")
        row.put(projection, Root.COLUMN_FLAGS, Root.FLAG_LOCAL_ONLY or Root.FLAG_SUPPORTS_SEARCH)
        row.put(projection, Root.COLUMN_ICON, R.mipmap.ic_launcher)
        row.put(projection, Root.COLUMN_AVAILABLE_BYTES, ctx.filesDir.usableSpace)
        return cursor
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        addRow(cursor, projection, documentId)
        return cursor
    }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor {
        val cursor = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        val all = scans()
        val meta = meta()
        when {
            parentDocumentId == ScanDocIds.ROOT -> {
                meta.values.mapNotNull { it.folder }.distinct().sorted().forEach { addFolderRow(cursor, projection, it) }
                all.filter { meta[it.file.name]?.folder == null }.forEach { addScanRow(cursor, projection, it) }
            }
            ScanDocIds.isFolder(parentDocumentId) -> {
                val folder = ScanDocIds.nameOf(parentDocumentId)
                all.filter { meta[it.file.name]?.folder == folder }.forEach { addScanRow(cursor, projection, it) }
            }
        }
        return cursor
    }

    override fun querySearchDocuments(rootId: String, query: String, projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        val q = query.trim()
        val meta = meta()
        val ocr = runBlocking { store().allOcr() }
        scans().filter { s ->
            q.isEmpty() || s.name.contains(q, true) || meta[s.file.name]?.tags?.any { it.contains(q, true) } == true ||
                ocr[s.file.name]?.contains(q, true) == true
        }.forEach { addScanRow(cursor, projection, it) }
        return cursor
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean = when {
        parentDocumentId == ScanDocIds.ROOT -> true
        ScanDocIds.isFolder(parentDocumentId) -> {
            val folder = ScanDocIds.nameOf(parentDocumentId)
            val name = ScanDocIds.nameOf(documentId) ?: return false
            meta()[name]?.folder == folder
        }
        else -> false
    }

    override fun getDocumentType(documentId: String): String =
        if (ScanDocIds.isFolder(documentId)) Document.MIME_TYPE_DIR else "application/pdf"

    @Throws(FileNotFoundException::class)
    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        val file = fileFor(documentId) ?: throw FileNotFoundException("No such document: $documentId")
        if (mode != "r") throw FileNotFoundException("PrintScan Pro documents are read-only")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun fileFor(documentId: String): File? {
        val name = ScanDocIds.nameOf(documentId) ?: return null
        if (!ScanDocIds.isScan(documentId)) return null
        return File(store().dir, "$name.pdf").takeIf { it.isFile }
    }

    private fun addRow(cursor: MatrixCursor, projection: Array<out String>?, documentId: String) {
        when {
            documentId == ScanDocIds.ROOT -> cursor.newRow().put(projection, Document.COLUMN_DOCUMENT_ID, ScanDocIds.ROOT)
                .put(projection, Document.COLUMN_DISPLAY_NAME, ctx.getString(R.string.app_name))
                .put(projection, Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR)
                .put(projection, Document.COLUMN_FLAGS, 0)
            ScanDocIds.isFolder(documentId) -> addFolderRow(cursor, projection, ScanDocIds.nameOf(documentId) ?: "")
            else -> {
                val name = ScanDocIds.nameOf(documentId) ?: return
                scans().firstOrNull { it.file.nameWithoutExtension == name }?.let { addScanRow(cursor, projection, it) }
            }
        }
    }

    private fun addFolderRow(cursor: MatrixCursor, projection: Array<out String>?, folder: String) {
        cursor.newRow()
            .put(projection, Document.COLUMN_DOCUMENT_ID, ScanDocIds.folder(folder))
            .put(projection, Document.COLUMN_DISPLAY_NAME, folder)
            .put(projection, Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR)
            .put(projection, Document.COLUMN_FLAGS, 0)
            .put(projection, Document.COLUMN_ICON, R.drawable.ic_folder)
    }

    private fun addScanRow(cursor: MatrixCursor, projection: Array<out String>?, scan: SavedScan) {
        cursor.newRow()
            .put(projection, Document.COLUMN_DOCUMENT_ID, ScanDocIds.scan(scan.file.nameWithoutExtension))
            .put(projection, Document.COLUMN_DISPLAY_NAME, scan.file.name)
            .put(projection, Document.COLUMN_MIME_TYPE, "application/pdf")
            .put(projection, Document.COLUMN_SIZE, scan.file.length())
            .put(projection, Document.COLUMN_LAST_MODIFIED, scan.file.lastModified())
            .put(projection, Document.COLUMN_FLAGS, Document.FLAG_SUPPORTS_COPY)
    }

    companion object {
        private val DEFAULT_ROOT_PROJECTION = arrayOf(
            Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_MIME_TYPES,
            Root.COLUMN_FLAGS, Root.COLUMN_ICON, Root.COLUMN_SUMMARY, Root.COLUMN_AVAILABLE_BYTES,
        )
        private val DEFAULT_DOCUMENT_PROJECTION = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS, Document.COLUMN_ICON,
        )
    }
}

private fun MatrixCursor.RowBuilder.put(projection: Array<out String>?, column: String, value: Any?): MatrixCursor.RowBuilder {
    if (projection == null || projection.contains(column)) add(column, value)
    return this
}
