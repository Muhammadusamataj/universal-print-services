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
}
