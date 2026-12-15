package app.uprint.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Flattens real annotations into a real PDF, then reopens it and checks the pixels. */
@RunWith(AndroidJUnit4::class)
class PdfAnnotationInstrumentedTest {
    private fun createPdf(file: File, pages: Int) {
        val doc = PdfDocument()
        try {
            repeat(pages) { i ->
                val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, i + 1).create())
                page.canvas.drawColor(Color.WHITE)
                page.canvas.drawText("PAGE ${i + 1}", 40f, 60f, Paint().apply { color = Color.BLACK; textSize = 24f; isAntiAlias = true })
                doc.finishPage(page)
            }
            file.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    private fun darkPixels(bmp: Bitmap, left: Float, top: Float, right: Float, bottom: Float): Int {
        var n = 0
        for (y in (top * bmp.height).toInt() until (bottom * bmp.height).toInt()) {
            for (x in (left * bmp.width).toInt() until (right * bmp.width).toInt()) {
                if (Color.red(bmp.getPixel(x, y)) < 128) n++
            }
        }
        return n
    }

    @Test
    fun signatureIsFlattenedAndPersisted() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(ctx.cacheDir, "annotate-signature.pdf")
        createPdf(file, pages = 2)
        val sig = Bitmap.createBitmap(120, 40, Bitmap.Config.ARGB_8888)
        Canvas(sig).apply {
            val p = Paint().apply { color = Color.BLACK; strokeWidth = 6f; style = Paint.Style.STROKE }
            drawLine(5f, 30f, 60f, 10f, p)
            drawLine(60f, 10f, 115f, 32f, p)
        }
        try {
            PdfTools.annotatePage(file, 0) { c, w, h ->
                c.drawBitmap(sig, null, RectF(w * 0.2f, h * 0.2f, w * 0.6f, h * 0.3f), Paint(Paint.FILTER_BITMAP_FLAG))
            }
            // Reopening from disk proves persistence, not just an in-memory draw.
            assertEquals(2, PdfTools.pageCount(file))
            val first = PdfTools.renderPage(file, 0, 100)
            val second = PdfTools.renderPage(file, 1, 100)
            assertTrue("signature pixels missing on page 1", darkPixels(first, 0.2f, 0.2f, 0.6f, 0.3f) > 20)
            assertEquals("page 2 must stay untouched", 0, darkPixels(second, 0.2f, 0.2f, 0.6f, 0.3f))
            first.recycle()
            second.recycle()
        } finally {
            file.delete()
        }
    }

    @Test
    fun urduTextIsFlattenedAndPersisted() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(ctx.cacheDir, "annotate-urdu.pdf")
        createPdf(file, pages = 1)
        try {
            PdfTools.annotatePage(file, 0) { c, w, h ->
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = h * 0.05f }
                c.drawText("اردو متن 123", w * 0.1f, h * 0.8f, p)
            }
            assertEquals(1, PdfTools.pageCount(file))
            val bmp = PdfTools.renderPage(file, 0, 100)
            assertTrue("Urdu text was not flattened", darkPixels(bmp, 0.05f, 0.7f, 0.9f, 0.85f) > 5)
            bmp.recycle()
        } finally {
            file.delete()
        }
    }
}
