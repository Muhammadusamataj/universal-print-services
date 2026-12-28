package app.uprint.android

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Scanned PDFs go through the same automatic clean-up as photos before they are saved: a dim,
 * shadowed paper page becomes white with crisp ink and keeps stamp colour; colourful/clean pages
 * and unreadable files are left byte-for-byte untouched so scanning can never be broken.
 */
@RunWith(AndroidJUnit4::class)
class ScanAutoCleanInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** Page 1: a dim grey paper photo with shadow gradient, black text lines and a blue stamp. */
    private fun drawGreyPage(doc: PdfDocument, number: Int) {
        val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, number).create())
        val c = page.canvas
        c.drawColor(Color.WHITE)
        val p = Paint()
        p.shader = LinearGradient(
            0f, 0f, 595f, 842f,
            intArrayOf(Color.rgb(120, 120, 115), Color.rgb(205, 202, 190)),
            null, Shader.TileMode.CLAMP,
        )
        c.drawRect(0f, 0f, 595f, 842f, p)
        p.shader = null
        p.color = Color.rgb(20, 20, 20)
        for (i in 0 until 8) c.drawRect(60f, 120f + i * 50f, 520f, 130f + i * 50f, p)
        p.color = Color.rgb(25, 60, 210)
        c.drawRect(300f, 650f, 360f, 700f, p)
        doc.finishPage(page)
    }

    /** A bright, saturated colour photo (not a paper document) that auto clean must not touch. */
    private fun drawColourPage(doc: PdfDocument, number: Int) {
        val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, number).create())
        val c = page.canvas
        c.drawColor(Color.WHITE)
        val p = Paint()
        val colors = intArrayOf(Color.rgb(230, 30, 30), Color.rgb(30, 210, 40), Color.rgb(30, 40, 225), Color.rgb(240, 205, 20))
        var i = 0
        for (row in 0 until 4) for (col in 0 until 4) {
            p.color = colors[i++ % colors.size]
            c.drawRect(col * 148f, row * 210f, col * 148f + 148f, row * 210f + 210f, p)
        }
        doc.finishPage(page)
    }

    private fun writePdf(file: File, greyPages: Int, colourPages: Int = 0) {
        val doc = PdfDocument()
        try {
            var n = 1
            repeat(greyPages) { drawGreyPage(doc, n++) }
            repeat(colourPages) { drawColourPage(doc, n++) }
            file.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    private fun pageCount(file: File): Int =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { it.pageCount }
        }

    private fun renderPage(file: File, index: Int = 0): Bitmap =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                r.openPage(index).use { p ->
                    val b = Bitmap.createBitmap(p.width, p.height, Bitmap.Config.ARGB_8888)
                    b.eraseColor(Color.WHITE)
                    p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    b
                }
            }
        }

    @Test fun greyScannedPageIsCleanedToWhiteAndKeepsInkAndStampColour() {
        val file = File(context.cacheDir, "scan-auto-grey.pdf")
        val tmp = File(file.parentFile, file.name + ".autoclean")
        try {
            writePdf(file, greyPages = 1)
            assertTrue("grey scan was not cleaned", ScanAutoClean.enhanceInPlace(file))
            assertEquals(1, pageCount(file))
            val bmp = renderPage(file)
            try {
                val paper = bmp.getPixel(30, 30)
                assertTrue(
                    "paper not white: ${Color.red(paper)},${Color.green(paper)},${Color.blue(paper)}",
                    Color.red(paper) >= 235 && Color.green(paper) >= 235 && Color.blue(paper) >= 235,
                )
                val ink = bmp.getPixel(200, 125)
                assertTrue("ink not dark: ${Color.red(ink)},${Color.green(ink)},${Color.blue(ink)}", Color.red(ink) < 110)
                val stamp = bmp.getPixel(330, 675)
                assertTrue(
                    "stamp lost colour: ${Color.red(stamp)},${Color.green(stamp)},${Color.blue(stamp)}",
                    Color.blue(stamp) > Color.red(stamp) + 60 && Color.blue(stamp) > 140,
                )
            } finally {
                bmp.recycle()
            }
        } finally {
            file.delete()
            tmp.delete()
        }
    }

    @Test fun colourOnlyScanIsLeftByteForByteUntouched() {
        val file = File(context.cacheDir, "scan-auto-colour.pdf")
        try {
            writePdf(file, greyPages = 0, colourPages = 1)
            val before = file.readBytes()
            assertFalse("colour photo page was wrongly cleaned", ScanAutoClean.enhanceInPlace(file))
            assertArrayEquals(before, file.readBytes())
            assertEquals(1, pageCount(file))
        } finally {
            file.delete()
        }
    }

    @Test fun multiPageScanKeepsEveryPageAndCleansTheGreyOne() {
        val file = File(context.cacheDir, "scan-auto-multi.pdf")
        val tmp = File(file.parentFile, file.name + ".autoclean")
        try {
            writePdf(file, greyPages = 1, colourPages = 1)
            assertTrue(ScanAutoClean.enhanceInPlace(file))
            assertEquals(2, pageCount(file))
            val first = renderPage(file, 0)
            val second = renderPage(file, 1)
            try {
                val paper = first.getPixel(30, 30)
                assertTrue(
                    "first page not cleaned: ${Color.red(paper)},${Color.green(paper)},${Color.blue(paper)}",
                    Color.red(paper) >= 235 && Color.green(paper) >= 235 && Color.blue(paper) >= 235,
                )
                // Page 2 is a saturated colour page and stays clearly coloured (not turned grey/white).
                val red = second.getPixel(60, 100)
                assertTrue("colour page turned grey", Color.red(red) > Color.green(red) + 80 && Color.red(red) > Color.blue(red) + 80)
            } finally {
                first.recycle()
                second.recycle()
            }
        } finally {
            file.delete()
            tmp.delete()
        }
    }

    @Test fun unreadableFileIsLeftUntouched() {
        val file = File(context.cacheDir, "scan-auto-broken.pdf")
        try {
            file.writeText("not a real pdf")
            val before = file.readBytes()
            assertFalse(ScanAutoClean.enhanceInPlace(file))
            assertArrayEquals(before, file.readBytes())
        } finally {
            file.delete()
        }
    }
}
