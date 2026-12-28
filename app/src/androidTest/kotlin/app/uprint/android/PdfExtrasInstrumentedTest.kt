package app.uprint.android

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real Android PdfRenderer/PdfDocument round-trips for the 1.9.3 PDF extras:
 * watermark, footer page numbers, long-image export and book-spread split (LTR + RTL).
 */
@RunWith(AndroidJUnit4::class)
class PdfExtrasInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun makePdf(file: File, pages: Int, drawPage: (android.graphics.Canvas, Int, Int, Int) -> Unit = { c, _, w, h ->
        c.drawColor(Color.WHITE)
    }) {
        val doc = PdfDocument()
        try {
            for (i in 0 until pages) {
                val page = doc.startPage(PdfDocument.PageInfo.Builder(600, 800, i + 1).create())
                page.canvas.drawColor(Color.WHITE)
                drawPage(page.canvas, i, 600, 800)
                doc.finishPage(page)
            }
            file.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    private fun render(file: File, pageIndex: Int, dpi: Int = 72): Bitmap {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { renderer ->
                return renderer.openPage(pageIndex).use { page ->
                    val w = (page.width * dpi / 72f).roundToInt().coerceAtLeast(1)
                    val h = (page.height * dpi / 72f).roundToInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    bmp
                }
            }
        }
    }

    private fun pageCount(file: File): Int {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { return it.pageCount }
        }
    }

    private fun countPixels(bmp: Bitmap, predicate: (Int, Int, Int) -> Boolean): Int {
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        var n = 0
        for (i in px.indices) {
            val p = px[i]
            if (predicate(i % bmp.width, i / bmp.width, px[i])) n++
        }
        return n
    }

    private fun lum(pixel: Int): Int =
        (Color.red(pixel) * 299 + Color.green(pixel) * 587 + Color.blue(pixel) * 114) / 1000

    @Test
    fun watermarkStampsEveryPageAndBlankTextIsRejected() {
        val src = File(context.cacheDir, "extras-watermark-src.pdf")
        val out = File(context.cacheDir, "extras-watermark-out.pdf")
        try {
            makePdf(src, 2)
            var progress = 0f
            PdfExtras.addWatermark(src, out, "CONFIDENTIAL", alpha = 80, onProgress = { progress = it })
            assertEquals(1f, progress, 0.001f)
            assertEquals(2, pageCount(out))
            for (i in 0 until 2) {
                val bmp = render(out, i)
                try {
                    val inked = countPixels(bmp) { _, _, p -> lum(p) < 245 }
                    assertTrue("page $i has no watermark ink: $inked", inked > 500)
                } finally {
                    bmp.recycle()
                }
            }
            val untouched = File(context.cacheDir, "extras-watermark-bad.pdf")
            try {
                assertThrows(IllegalArgumentException::class.java) {
                    PdfExtras.addWatermark(src, untouched, "   ")
                }
                assertFalse("blank watermark must not write an output file", untouched.exists() && untouched.length() > 0)
            } finally {
                untouched.delete()
            }
        } finally {
            src.delete()
            out.delete()
        }
    }

    @Test
    fun pageNumbersUseTheChosenFooterCornerOnEveryPage() {
        val src = File(context.cacheDir, "extras-numbers-src.pdf")
        val out = File(context.cacheDir, "extras-numbers-out.pdf")
        try {
            makePdf(src, 3)
            var progress = 0f
            PdfExtras.addPageNumbers(src, out, PageNumberPosition.BOTTOM_RIGHT, includeTotal = true, onProgress = { progress = it })
            assertEquals(1f, progress, 0.001f)
            assertEquals(3, pageCount(out))
            for (i in 0 until 3) {
                val bmp = render(out, i)
                try {
                    val w = bmp.width
                    val h = bmp.height
                    val rightFooter = countPixels(bmp) { x, y, p ->
                        x >= (w * 0.60f).toInt() && y >= (h * 0.93f).toInt() && lum(p) < 190
                    }
                    val leftFooter = countPixels(bmp) { x, y, p ->
                        x < (w * 0.40f).toInt() && y >= (h * 0.93f).toInt() && lum(p) < 190
                    }
                    assertTrue("page $i has no page number in the right footer: $rightFooter", rightFooter > 20)
                    assertEquals("page $i has unexpected ink in the left footer", 0, leftFooter)
                } finally {
                    bmp.recycle()
                }
            }
        } finally {
            src.delete()
            out.delete()
        }
    }

    @Test
    fun longImageStitchesPagesTopToBottomWithGaps() {
        val src = File(context.cacheDir, "extras-long-src.pdf")
        val out = File(context.cacheDir, "extras-long-out.jpg")
        val colors = listOf(Color.rgb(220, 35, 35), Color.rgb(35, 195, 35), Color.rgb(35, 35, 220))
        try {
            // 300 x 400 point pages; targetWidth = 300 keeps each page 400 px tall + 12 px gaps.
            val doc = PdfDocument()
            try {
                colors.forEachIndexed { i, color ->
                    val page = doc.startPage(PdfDocument.PageInfo.Builder(300, 400, i + 1).create())
                    page.canvas.drawColor(color)
                    doc.finishPage(page)
                }
                src.outputStream().use { doc.writeTo(it) }
            } finally {
                doc.close()
            }

            var progress = 0f
            out.outputStream().use { stream ->
                PdfExtras.exportLongImage(
                    src, stream, targetWidth = 300, maxHeightPx = 5_000, gapPx = 12, quality = 90,
                    onProgress = { progress = it },
                )
            }
            assertEquals(1f, progress, 0.001f)
            assertTrue("long image was not written", out.length() > 0)
            val stitched = android.graphics.BitmapFactory.decodeFile(out.path)
            assertTrue("JPEG could not be decoded", stitched != null)
            try {
                assertEquals(300, stitched!!.width)
                assertEquals(3 * 400 + 2 * 12, stitched.height)
                val red = stitched.getPixel(150, 200)
                val green = stitched.getPixel(150, 412 + 200)
                val blue = stitched.getPixel(150, 824 + 200)
                val gap = stitched.getPixel(150, 406)
                assertTrue("top page is not red: $red", Color.red(red) > 170 && Color.green(red) < 90 && Color.blue(red) < 90)
                assertTrue("middle page is not green: $green", Color.green(green) > 140 && Color.red(green) < 90 && Color.blue(green) < 90)
                assertTrue("bottom page is not blue: $blue", Color.blue(blue) > 170 && Color.red(blue) < 90 && Color.green(blue) < 90)
                assertTrue("gap is not light grey: $gap", Color.red(gap) > 200 && Color.green(gap) > 200 && Color.blue(gap) > 200)
            } finally {
                stitched?.recycle()
            }
        } finally {
            src.delete()
            out.delete()
        }
    }

    @Test
    fun splitSpreadsCreatesTwoPagesPerSourceInLtrAndRtlOrder() {
        val src = File(context.cacheDir, "extras-split-src.pdf")
        val outLtr = File(context.cacheDir, "extras-split-ltr.pdf")
        val outRtl = File(context.cacheDir, "extras-split-rtl.pdf")
        try {
            val blue = Color.rgb(20, 40, 225)
            val red = Color.rgb(225, 35, 35)
            // Two wide pages, each with a blue left half and a red right half.
            makePdf(src, 2) { canvas, _, w, h ->
                canvas.drawRect(0f, 0f, w / 2f, h.toFloat(), Paint().apply { color = blue })
                canvas.drawRect(w / 2f, 0f, w.toFloat(), h.toFloat(), Paint().apply { color = red })
            }

            fun assertHalfColor(pageIndex: Int, expectBlue: Boolean, out: File, label: String) {
                val bmp = render(out, pageIndex)
                try {
                    val p = bmp.getPixel(bmp.width / 2, bmp.height / 2)
                    if (expectBlue) {
                        assertTrue("$label page $pageIndex should be blue: $p", Color.blue(p) > Color.red(p) + 100)
                    } else {
                        assertTrue("$label page $pageIndex should be red: $p", Color.red(p) > Color.blue(p) + 100)
                    }
                } finally {
                    bmp.recycle()
                }
            }

            val progressLtr = FloatArray(1)
            PdfExtras.splitSpreads(src, outLtr, splitRatio = 0.5f, rtl = false) { progressLtr[0] = it }
            assertEquals(1f, progressLtr[0], 0.001f)
            assertEquals(4, pageCount(outLtr))
            assertHalfColor(0, true, outLtr, "LTR")
            assertHalfColor(1, false, outLtr, "LTR")
            assertHalfColor(2, true, outLtr, "LTR")
            assertHalfColor(3, false, outLtr, "LTR")

            val progressRtl = FloatArray(1)
            PdfExtras.splitSpreads(src, outRtl, splitRatio = 0.5f, rtl = true) { progressRtl[0] = it }
            assertEquals(1f, progressRtl[0], 0.001f)
            assertEquals(4, pageCount(outRtl))
            assertHalfColor(0, false, outRtl, "RTL")
            assertHalfColor(1, true, outRtl, "RTL")
            assertHalfColor(2, false, outRtl, "RTL")
            assertHalfColor(3, true, outRtl, "RTL")
        } finally {
            src.delete()
            outLtr.delete()
            outRtl.delete()
        }
    }
}
