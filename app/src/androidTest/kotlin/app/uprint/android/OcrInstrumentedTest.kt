package app.uprint.android

import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Runs the real bundled recognizers on rendered PDF pages (no network, no Activity). */
@RunWith(AndroidJUnit4::class)
class OcrInstrumentedTest {
    private fun writePdf(file: File, textSize: Float, lines: List<String>) {
        val doc = PdfDocument()
        try {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
            page.canvas.drawColor(Color.WHITE)
            val paint = Paint().apply {
                color = Color.BLACK
                this.textSize = textSize
                isAntiAlias = true
            }
            lines.forEachIndexed { i, line -> page.canvas.drawText(line, 60f, 200f + i * (textSize + 40f), paint) }
            doc.finishPage(page)
            file.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    @Test
    fun readsTextFromARenderedPdf() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(ctx.cacheDir, "ocr-instrumented.pdf")
        writePdf(file, 36f, listOf("PRINTSCAN OCR TEST", "Document page 12345"))
        val text = try {
            runBlocking { OcrEngine.recognize(ctx, file, OcrLanguage.LATIN) }
        } finally {
            file.delete()
        }
        assertTrue("OCR returned: $text", text.uppercase().contains("PRINTSCAN"))
        assertTrue("OCR returned: $text", text.contains("12345"))
    }

    @Test
    fun allBundledTesseractModelsArePackaged() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val codes = OcrLanguage.entries.mapNotNull { it.tessCode }
        assertTrue("expected the Urdu model plus more", codes.size >= 2)
        codes.forEach { code ->
            ctx.assets.open("tessdata/$code.traineddata").use { assertTrue("$code model is empty", it.readBytes().isNotEmpty()) }
        }
    }

    @Test
    fun urduModelReadsAPage() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(ctx.cacheDir, "ocr-urdu.pdf")
        writePdf(file, 64f, listOf("اردو ٹیسٹ دستاویز", "پرنٹ اسکین پرو"))
        val text = try {
            runBlocking { OcrEngine.recognize(ctx, file, OcrLanguage.URDU) }
        } finally {
            file.delete()
        }
        assertTrue("Urdu OCR returned nothing", text.isNotBlank())
    }

    @Test
    fun regionOcrReadsOnlyTheSelectedPartOfAPage() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(ctx.cacheDir, "ocr-region.pdf")
        val doc = PdfDocument()
        try {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
            page.canvas.drawColor(Color.WHITE)
            val paint = Paint().apply { color = Color.BLACK; textSize = 44f; isAntiAlias = true }
            page.canvas.drawText("TOP AREA INVOICE 7788", 50f, 180f, paint)
            page.canvas.drawText("BOTTOM FOOTER TEXT 4455", 50f, 700f, paint)
            doc.finishPage(page)
            file.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
        try {
            val top = runBlocking {
                OcrEngine.recognizeRegion(ctx, file, 0, android.graphics.RectF(0f, 0f, 1f, 0.38f), OcrLanguage.LATIN)
            }
            val bottom = runBlocking {
                OcrEngine.recognizeRegion(ctx, file, 0, android.graphics.RectF(0f, 0.65f, 1f, 1f), OcrLanguage.LATIN)
            }
            val topUpper = top.uppercase()
            val bottomUpper = bottom.uppercase()
            assertTrue("top region OCR returned: $top", topUpper.contains("INVOICE") || topUpper.contains("7788"))
            assertFalse("top region leaked footer text: $top", topUpper.contains("FOOTER") || topUpper.contains("4455"))
            assertTrue("bottom region OCR returned: $bottom", bottomUpper.contains("FOOTER") || bottomUpper.contains("4455"))
            assertFalse("bottom region leaked header text: $bottom", bottomUpper.contains("INVOICE") || bottomUpper.contains("7788"))
        } finally {
            file.delete()
        }
    }
}
