package app.uprint.android

import android.graphics.Color
import android.graphics.pdf.PdfDocument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** Lossless page rotation and password protection on real PDFs. */
@RunWith(AndroidJUnit4::class)
class PdfProInstrumentedTest {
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
    fun rotationIsPersisted() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val f = File(ctx.cacheDir, "rotate-test.pdf").apply { makePdf(this) }
        try {
            PdfPro.rotatePage(ctx, f, 0)
            PDFBoxResourceLoader.init(ctx)
            PDDocument.load(f).use { doc -> assertEquals(90, doc.getPage(0).rotation) }
        } finally {
            f.delete()
        }
    }

    @Test
    fun passwordIsRequiredToOpen() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val src = File(ctx.cacheDir, "protect-src.pdf").apply { makePdf(this) }
        val out = File(ctx.cacheDir, "protect-out.pdf")
        try {
            PdfPro.protect(ctx, src, "secret", out)
            PDFBoxResourceLoader.init(ctx)
            try {
                PDDocument.load(out).close()
                fail("opened without a password")
            } catch (_: InvalidPasswordException) {
                // expected
            }
            PDDocument.load(out, "secret").use { doc -> assertEquals(1, doc.numberOfPages) }
        } finally {
            src.delete()
            out.delete()
        }
    }
}
