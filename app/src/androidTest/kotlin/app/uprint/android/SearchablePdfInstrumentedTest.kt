package app.uprint.android

import android.graphics.Color
import android.graphics.pdf.PdfDocument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The invisible text layer must be extractable again for both scripts. */
@RunWith(AndroidJUnit4::class)
class SearchablePdfInstrumentedTest {
    @Test
    fun textLayerIsExtractableForLatinAndUrdu() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        PDFBoxResourceLoader.init(ctx)
        val src = File(ctx.cacheDir, "searchable-src.pdf")
        val out = File(ctx.cacheDir, "searchable-out.pdf")
        val doc = PdfDocument()
        try {
            repeat(2) { i ->
                val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, i + 1).create())
                page.canvas.drawColor(Color.WHITE)
                doc.finishPage(page)
            }
            src.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
        try {
            SearchablePdf.write(ctx, src, listOf("PRINTSCAN SEARCHABLE LATIN 12345", "اردو ٹیسٹ دستاویز"), out)
            PDDocument.load(out).use { d ->
                val text = PDFTextStripper().getText(d)
                assertTrue("Latin layer missing: $text", text.contains("PRINTSCAN") && text.contains("12345"))
                assertTrue("Urdu layer missing: $text", text.any { it.code in 0x0600..0x06FF })
            }
        } finally {
            src.delete()
            out.delete()
        }
    }
}
