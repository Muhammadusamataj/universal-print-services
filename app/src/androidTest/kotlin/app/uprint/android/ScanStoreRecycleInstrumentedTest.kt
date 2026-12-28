package app.uprint.android

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device tests for the 1.9.3 document-manager additions: virtual subfolders + search/tag filters,
 * the 30-day Recycle Bin (metadata, OCR text and thumbnails preserved through restore), and purge.
 *
 * Uses an isolated files directory and an isolated DriveBackup preference file so no real scan
 * library or backup configuration on the phone is touched.
 */
@RunWith(AndroidJUnit4::class)
class ScanStoreRecycleInstrumentedTest {
    private val baseContext get() = InstrumentationRegistry.getInstrumentation().targetContext

    private class Isolated(val root: File, val context: Context)

    private fun isolated(): Isolated {
        val root = File(baseContext.cacheDir, "scan-store-test-${System.nanoTime()}").apply { mkdirs() }
        val base = baseContext
        val wrapped = object : ContextWrapper(base) {
            override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }
            override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
                base.getSharedPreferences("scan_store_test_isolated_$name", mode)
        }
        return Isolated(root, wrapped)
    }

    private fun writePdf(file: File, pages: Int = 1) {
        file.parentFile?.mkdirs()
        val doc = PdfDocument()
        try {
            for (i in 0 until pages) {
                val page = doc.startPage(PdfDocument.PageInfo.Builder(300, 400, i + 1).create())
                page.canvas.drawColor(Color.WHITE)
                page.canvas.drawText("Page ${i + 1}", 30f, 80f, Paint().apply {
                    color = Color.BLACK
                    textSize = 28f
                    isAntiAlias = true
                })
                doc.finishPage(page)
            }
            file.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    private fun addScan(store: ScanStore, name: String, pages: Int = 1): SavedScan {
        val file = File(store.dir, "$name.pdf")
        writePdf(file, pages)
        return SavedScan(file, pages)
    }

    private fun trashSlot(store: ScanStore, id: String): File = File(File(store.dir, ".trash"), id)

    @Test
    fun recycleBinRoundTripsPdfMetadataOcrThumbnailAndUsesUniqueNameOnCollision() {
        val iso = isolated()
        try {
            val store = ScanStore(iso.context)
            val scan = addScan(store, "Invoice 42", pages = 2)
            store.setMeta(scan, ScanMeta(folder = "Work/Invoices", tags = listOf("tax", "2026")))
            store.setOcrText(scan, "Invoice 42\nTotal Rs 5000")
            store.refresh(scan)
            assertTrue("refresh should create a thumbnail", scan.thumb.isFile)
            assertTrue(store.allMeta().containsKey(scan.file.name))
            assertEquals("Invoice 42\nTotal Rs 5000", store.ocrTextOf(scan))

            store.moveToTrash(scan)
            assertFalse("trashed PDF should leave My scans", scan.file.exists())
            assertTrue("trashed scan should not be listed", store.list().isEmpty())
            val entry = store.listTrash().single()
            assertEquals("Invoice 42", entry.name)
            assertEquals(2, PdfTools.pageCount(entry.pdf))
            assertTrue("trashed PDF should be in a trash slot", entry.pdf.parentFile?.parentFile == File(store.dir, ".trash"))

            val firstRestore = store.restoreFromTrash(entry)
            assertEquals("Invoice 42", firstRestore.name)
            assertTrue(firstRestore.file.isFile)
            assertEquals(2, firstRestore.pages)
            assertTrue("thumbnail should be restored", firstRestore.thumb.isFile)
            assertEquals(ScanMeta("Work/Invoices", listOf("tax", "2026")), store.metaOf(firstRestore))
            assertEquals("Invoice 42\nTotal Rs 5000", store.ocrTextOf(firstRestore))
            assertTrue("trash should be empty after restore", store.listTrash().isEmpty())
            assertEquals(listOf("Invoice 42"), store.list().map { it.name })

            // Delete it again, then create a new "Invoice 42" before restoring: restore must not overwrite it.
            store.moveToTrash(firstRestore)
            val secondEntry = store.listTrash().single()
            val other = addScan(store, "Invoice 42")
            val secondRestore = store.restoreFromTrash(secondEntry)
            assertEquals("Invoice 42 (2)", secondRestore.name)
            assertTrue(other.file.isFile)
            assertTrue(secondRestore.file.isFile)
            assertEquals("Invoice 42\nTotal Rs 5000", store.ocrTextOf(secondRestore))
            assertEquals(ScanMeta("Work/Invoices", listOf("tax", "2026")), store.metaOf(secondRestore))
            assertNull("new file should not inherit the restored scan's OCR", store.ocrTextOf(other))
        } finally {
            iso.root.deleteRecursively()
        }
    }

    @Test
    fun recycleBinPurgesItemsOlderThan30DaysAndSupportsForeverAndEmpty() {
        val iso = isolated()
        try {
            val store = ScanStore(iso.context)
            val keep = addScan(store, "Keep")
            val aged = addScan(store, "Aged out")
            val forever = addScan(store, "Delete forever")
            listOf(keep, aged, forever).forEach { store.moveToTrash(it) }
            assertEquals(setOf("Keep", "Aged out", "Delete forever"), store.listTrash().map { it.name }.toSet())

            val agedEntry = store.listTrash().single { it.name == "Aged out" }
            val agedInfo = File(trashSlot(store, agedEntry.id), "entry.json")
            agedInfo.writeText(
                JSONObject(agedInfo.readText())
                    .put("deletedAt", System.currentTimeMillis() - 31L * 86_400_000L)
                    .toString(),
            )
            val afterPurge = store.listTrash(30)
            assertEquals(listOf("Delete forever", "Keep"), afterPurge.map { it.name }.sorted())
            assertFalse("expired trash slot should be deleted", trashSlot(store, agedEntry.id).exists())

            val foreverEntry = afterPurge.single { it.name == "Delete forever" }
            val foreverSlot = trashSlot(store, foreverEntry.id)
            store.deleteTrashForever(foreverEntry)
            assertFalse("permanent delete should remove slot", foreverSlot.exists())
            assertEquals(listOf("Keep"), store.listTrash().map { it.name })

            store.emptyTrash()
            assertTrue(store.listTrash().isEmpty())
            assertEquals(0, File(store.dir, ".trash").listFiles().orEmpty().size)

            // A slot with a missing PDF is corrupt and must be cleaned up instead of crashing the Recycle Bin.
            val corruptSlot = File(File(store.dir, ".trash"), "corrupt-slot").apply { mkdirs() }
            File(corruptSlot, "entry.json").writeText("""{"name":"Broken","deletedAt":${System.currentTimeMillis()}}""")
            assertTrue(store.listTrash().isEmpty())
            assertFalse(corruptSlot.exists())
        } finally {
            iso.root.deleteRecursively()
        }
    }

    @Test
    fun subfolderPathsExposeParentsAndVisibleFiltersDescendantsSearchAndTags() {
        val iso = isolated()
        try {
            val store = ScanStore(iso.context)
            val invoice = addScan(store, "Invoice Deep")
            val receipt = addScan(store, "Receipt Work")
            val root = addScan(store, "Loose Note")
            store.setMeta(invoice, ScanMeta("Work/Invoices/2026", listOf("tax", "client-a")))
            store.setMeta(receipt, ScanMeta("Work/Receipts", listOf("tax")))
            store.setMeta(root, ScanMeta(null, listOf("personal")))

            val scans = store.list()
            val base = DocumentManagerState(scans = scans, meta = store.allMeta(), ocr = mapOf(invoice.file.name to "paid 5000"))
            assertTrue(base.folders.containsAll(listOf("Work", "Work/Invoices", "Work/Invoices/2026", "Work/Receipts")))
            assertEquals(listOf("client-a", "personal", "tax"), base.tags)

            assertEquals(3, base.visible.size)
            assertEquals(setOf(invoice.name), base.copy(folder = "Work/Invoices/2026").visible.map { it.name }.toSet())
            assertEquals(setOf(invoice.name), base.copy(folder = "Work/Invoices").visible.map { it.name }.toSet())
            assertEquals(setOf(receipt.name), base.copy(folder = "Work/Receipts").visible.map { it.name }.toSet())
            assertEquals(setOf(invoice.name, receipt.name), base.copy(folder = "Work").visible.map { it.name }.toSet())
            assertEquals(setOf(invoice.name), base.copy(query = "paid 5000").visible.map { it.name }.toSet())
            assertEquals(setOf(invoice.name, receipt.name), base.copy(tag = "tax").visible.map { it.name }.toSet())
            assertEquals(setOf(invoice.name), base.copy(folder = "Work/Invoices", tag = "client-a").visible.map { it.name }.toSet())
            assertEquals(setOf(invoice.name), base.copy(folder = "Work", query = "5000").visible.map { it.name }.toSet())
            assertTrue(base.copy(folder = "Work", query = "personal").visible.isEmpty())

            // Moving a scan updates the virtual folder list straight away.
            store.moveToFolder(listOf(root), "Work/Misc")
            val moved = base.copy(meta = store.allMeta())
            assertNotNull(moved.folders.firstOrNull { it == "Work/Misc" })
            assertEquals(setOf(root.name), moved.copy(folder = "Work/Misc").visible.map { it.name }.toSet())
            store.moveToFolder(listOf(root), null)
            assertNull(store.metaOf(root).folder)
        } finally {
            iso.root.deleteRecursively()
        }
    }
}
