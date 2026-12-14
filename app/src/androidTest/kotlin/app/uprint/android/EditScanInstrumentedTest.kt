package app.uprint.android

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class EditScanInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** Writes a one-page PDF with a black frame and a grey photo-like block, then edits it. */
    private fun samplePdf(): File {
        val file = File(context.cacheDir, "edit-test.pdf")
        val doc = PdfDocument()
        val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        page.canvas.drawColor(Color.WHITE)
        page.canvas.drawRect(40f, 40f, 555f, 802f, Paint().apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 6f })
        page.canvas.drawRect(200f, 300f, 500f, 500f, Paint().apply { color = Color.rgb(90, 120, 90) })
        doc.finishPage(page)
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
        return file
    }

    private fun nonWhitePixels(file: File): Int {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                assertEquals(1, r.pageCount)
                r.openPage(0).use { p ->
                    val b = Bitmap.createBitmap(p.width, p.height, Bitmap.Config.ARGB_8888)
                    b.eraseColor(Color.WHITE)
                    p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    val px = IntArray(b.width * b.height)
                    b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
                    b.recycle()
                    return px.count { it != Color.WHITE }
                }
            }
        }
    }

    @Test fun rewriteAppliesCropRotateAndFilterAndKeepsThePdfUsable() = runBlocking {
        val file = samplePdf()
        try {
            val before = nonWhitePixels(file)
            assertTrue("sample PDF is blank", before > 1000)
            var lastProgress = 0f
            // Keep the left half (the frame and part of the grey block), turn it a quarter, clean it up.
            writeEditedPdf(file, listOf(PageEdit(RectF(0f, 0f, 0.5f, 1f), rotate = 1, enhance = IdCardSheet.Enhance.CLEAN)), onProgress = { lastProgress = it })
            assertEquals(1f, lastProgress, 0.001f)
            val after = nonWhitePixels(file)
            assertTrue("edited page is blank", after > 1000)
        } finally {
            file.delete()
        }
    }

    @Test fun rewriteRunsTheAiStepForAiPages() = runBlocking {
        val file = samplePdf()
        try {
            var aiCalls = 0
            var lastProgress = 0f
            writeEditedPdf(file, listOf(PageEdit(enhance = IdCardSheet.Enhance.AI)), onProgress = { lastProgress = it }) { bmp, report ->
                aiCalls++
                report(0.5f)
                report(1f)
                bmp // the real model is covered by IdCardEnhanceInstrumentedTest
            }
            assertEquals(1, aiCalls)
            assertEquals(1f, lastProgress, 0.001f)
        } finally {
            file.delete()
        }
    }

    @Test fun applyEditReturnsTheSourceWhenNothingChanged() {
        val bmp = Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) }
        try {
            assertTrue(applyEdit(bmp, PageEdit()) === bmp)
            val rotated = applyEdit(bmp, PageEdit(rotate = 1))
            assertTrue(rotated !== bmp)
            assertEquals(bmp.height, rotated.width)
            assertEquals(bmp.width, rotated.height)
            rotated.recycle()
        } finally {
            bmp.recycle()
        }
    }
}
