package app.uprint.android

import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Runs the real bundled ML Kit recognizer on a rendered PDF page (no network, no Activity). */
@RunWith(AndroidJUnit4::class)
class OcrInstrumentedTest {
    @Test
    fun readsTextFromARenderedPdf() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(ctx.cacheDir, "ocr-instrumented.pdf")
        val doc = PdfDocument()
        try {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
            page.canvas.drawColor(Color.WHITE)
            val paint = Paint().apply {
                color = Color.BLACK
                textSize = 36f
                isAntiAlias = true
            }
            page.canvas.drawText("PRINTSCAN OCR TEST", 60f, 200f, paint)
            page.canvas.drawText("Document page 12345", 60f, 280f, paint)
            doc.finishPage(page)
            file.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
        val text = try {
            runBlocking { OcrEngine.recognize(file) }
        } finally {
            file.delete()
        }
        assertTrue("OCR returned: $text", text.uppercase().contains("PRINTSCAN"))
        assertTrue("OCR returned: $text", text.contains("12345"))
    }
}
