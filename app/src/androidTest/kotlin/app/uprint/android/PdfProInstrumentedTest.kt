package app.uprint.android

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** PDF pro tools on real PDFs: rotation, encryption, compression, destructive redaction. */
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

    @Test
    fun compressionShrinksAnImageHeavyPdf() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val src = File(ctx.cacheDir, "compress-src.pdf")
        val out = File(ctx.cacheDir, "compress-out.pdf")
        val noise = Bitmap.createBitmap(1200, 1600, Bitmap.Config.ARGB_8888)
        noise.setPixels(IntArray(1200 * 1600) { (it * 1103515245 + 12345) or (-0x1000000) }, 0, 1200, 0, 0, 1200, 1600)
        val doc = PdfDocument()
        try {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
            page.canvas.drawBitmap(noise, null, RectF(0f, 0f, 595f, 842f), null)
            doc.finishPage(page)
            src.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
            noise.recycle()
        }
        try {
            PdfPro.compress(ctx, src, out)
            assertTrue("compressed ${out.length()} should be < ${src.length()}", out.length() < src.length())
            PDFBoxResourceLoader.init(ctx)
            PDDocument.load(out).use { assertEquals(1, it.numberOfPages) }
        } finally {
            src.delete()
            out.delete()
        }
    }

    @Test
    fun pdfAExportHasArchivalStructure() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val src = File(ctx.cacheDir, "pdfa-src.pdf").apply { makePdf(this) }
        val out = File(ctx.cacheDir, "pdfa-out.pdf")
        try {
            PdfPro.exportPdfA(ctx, src, out)
            PDFBoxResourceLoader.init(ctx)
            PDDocument.load(out).use { d ->
                assertEquals(1, d.numberOfPages)
                assertTrue("missing output intent", d.documentCatalog.outputIntents.isNotEmpty())
                val meta = d.documentCatalog.metadata
                assertTrue("missing XMP metadata", meta != null)
                val xmp = meta.createInputStream().use { it.readBytes().toString(Charsets.UTF_8) }
                assertTrue("missing pdfaid part: $xmp", xmp.contains("<pdfaid:part>2</pdfaid:part>"))
                assertTrue("missing conformance: $xmp", xmp.contains("<pdfaid:conformance>B</pdfaid:conformance>"))
                assertTrue("pages must be image-only", d.getPage(0).resources?.fontNames?.toList().isNullOrEmpty())
            }
        } finally {
            src.delete()
            out.delete()
        }
    }

    @Test
    fun redactionDestroysTextAndPaintsBlack() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val f = File(ctx.cacheDir, "redact-test.pdf")
        val doc = PdfDocument()
        try {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
            page.canvas.drawColor(Color.WHITE)
            page.canvas.drawText("SECRET 12345", 80f, 400f, Paint().apply { color = Color.BLACK; textSize = 48f; isAntiAlias = true })
            doc.finishPage(page)
            f.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
        try {
            val rect = NormalizedRect(0.1f, 0.4f, 0.9f, 0.55f)
            PdfTools.annotatePage(f, 0) { c, w, h -> drawAnnotations(c, listOf(PageAnnotation.Redaction(1L, rect)), w, h) }
            PDFBoxResourceLoader.init(ctx)
            PDDocument.load(f).use { d -> assertFalse("redacted text must be gone", PDFTextStripper().getText(d).contains("SECRET")) }
            val bmp = PdfTools.renderPage(f, 0, 100)
            assertEquals(Color.BLACK, bmp.getPixel((bmp.width * 0.5f).toInt(), (bmp.height * 0.48f).toInt()))
            bmp.recycle()
        } finally {
            f.delete()
        }
    }
}
