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
import app.uprint.core.DocumentCleaner
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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

    @Test fun applyEditMagicColorWhitensDimPaperAndKeepsStampBlue() {
        val w = 220
        val h = 260
        val src = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val g = 118 + x * 55 / w // uneven room light
            var c = Color.rgb((g + 12).coerceAtMost(255), (g + 3).coerceAtMost(255), (g - 10).coerceAtLeast(0))
            if (y in 50..54 || y in 120..124) c = Color.rgb(22, 22, 22)
            px[y * w + x] = c
        }
        src.setPixels(px, 0, w, 0, 0, w, h)
        val canvas = android.graphics.Canvas(src)
        canvas.drawRect(130f, 160f, 190f, 205f, Paint().apply { color = Color.rgb(25, 65, 215) })
        val out = try {
            applyEdit(src, PageEdit(enhance = IdCardSheet.Enhance.MAGIC))
        } finally {
            src.recycle()
        }
        try {
            assertTrue("Magic Color returned the untouched source", out !== src)
            val paper = out.getPixel(20, 20)
            assertEquals("paper red", 255, Color.red(paper))
            assertEquals("paper green", 255, Color.green(paper))
            assertEquals("paper blue", 255, Color.blue(paper))
            val ink = out.getPixel(80, 52)
            assertTrue("ink faded: ${Color.red(ink)}", Color.red(ink) < 100)
            val stamp = out.getPixel(155, 180)
            assertTrue("stamp lost blue: $stamp", Color.blue(stamp) > Color.red(stamp) + 80)
        } finally {
            out.recycle()
        }
    }

    @Test fun autoCropFindsDocumentContentAndApplyEditCropsToBox() {
        val w = 240
        val h = 300
        val src = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        src.eraseColor(Color.WHITE)
        val canvas = android.graphics.Canvas(src)
        canvas.drawRect(70f, 90f, 170f, 210f, Paint().apply { color = Color.rgb(25, 25, 25) })
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val box = DocumentCleaner.autoCrop(px, w, h)
        assertNotNull("auto crop found no content", box)
        val crop = android.graphics.RectF(
            box!![0] / w.toFloat(), box[1] / h.toFloat(),
            box[2] / w.toFloat(), box[3] / h.toFloat(),
        )
        val out = applyEdit(src, PageEdit(crop = crop))
        try {
            assertTrue("crop did not shrink width: ${out.width}", out.width < w)
            assertTrue("crop did not shrink height: ${out.height}", out.height < h)
            val center = out.getPixel(out.width / 2, out.height / 2)
            assertTrue("cropped page lost the dark block: $center", Color.red(center) < 80)
        } finally {
            src.recycle()
            out.recycle()
        }
    }
}
