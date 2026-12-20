package app.uprint.android

import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.provider.DocumentsContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Queries the real SAF provider the way a file picker would. */
@RunWith(AndroidJUnit4::class)
class ScanDocumentsProviderInstrumentedTest {
    private fun makePdf(file: File) {
        val doc = PdfDocument()
        try {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
            page.canvas.drawColor(Color.WHITE)
            doc.finishPage(page)
            file.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    @Test
    fun rootsChildrenAndDocumentOpenAreReadable() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = ctx.contentResolver
        val authority = "${ctx.packageName}.documents"
        val store = ScanStore(ctx)
        val src = File(ctx.cacheDir, "provider-test.pdf").apply { makePdf(this) }
        val scan = store.importPdf(src, "Provider Test")
        try {
            resolver.query(DocumentsContract.buildRootsUri(authority), null, null, null, null)?.use { c ->
                assertTrue("at least one root", c.count >= 1)
                assertTrue(c.moveToFirst())
            }
            val children = resolver.query(DocumentsContract.buildChildDocumentsUri(authority, ScanDocIds.ROOT), null, null, null, null)?.use { c ->
                var found = false
                while (c.moveToNext()) {
                    if (c.getString(c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)) == ScanDocIds.scan(scan.name)) found = true
                }
                found
            }
            assertTrue("scan listed under the root", children == true)

            val uri = DocumentsContract.buildDocumentUri(authority, ScanDocIds.scan(scan.name))
            resolver.query(uri, null, null, null, null)?.use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(
                    scan.file.name,
                    c.getString(c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)),
                )
            }
            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
            assertTrue("document opens as a PDF", (bytes?.size ?: 0) > 0)
        } finally {
            store.delete(scan)
            src.delete()
        }
    }
}
