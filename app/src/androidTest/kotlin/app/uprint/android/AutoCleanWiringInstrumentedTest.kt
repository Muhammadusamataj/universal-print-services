package app.uprint.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * End-to-end checks that automatic clean-up is wired ON by default for all three entry points —
 * gallery/photo import to PDF, scanned (ML Kit) PDF saving, and ID card saving — and that the
 * Settings toggle persists and can switch it off.
 */
@RunWith(AndroidJUnit4::class)
class AutoCleanWiringInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** A phone photo of a dim, unevenly lit paper page with black text lines and a blue stamp. */
    private fun paperPhotoFile(name: String): File {
        val w = 400
        val h = 520
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val g = 115 + x * 65 / w
            var c = Color.rgb((g + 8).coerceAtMost(255), (g + 2).coerceAtMost(255), (g - 8).coerceAtLeast(0))
            if (y in 80..88 || y in 220..228) c = Color.rgb(22, 22, 22)
            px[y * w + x] = c
        }
        b.setPixels(px, 0, w, 0, 0, w, h)
        Canvas(b).drawRect(60f, 320f, 140f, 380f, Paint().apply { color = Color.rgb(25, 60, 210) })
        val f = File(context.cacheDir, name)
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        b.recycle()
        return f
    }

    /** A photo of a card: dark green header, dim grey-green paper and black text lines. */
    private fun cardPhotoFile(name: String): File {
        val w = 600
        val h = 380
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint()
        p.shader = LinearGradient(0f, 60f, 600f, 380f, intArrayOf(Color.rgb(146, 158, 146), Color.rgb(184, 192, 178)), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 600f, 380f, p)
        p.shader = null
        p.color = Color.rgb(22, 86, 60)
        c.drawRect(0f, 0f, 600f, 58f, p)
        p.color = Color.rgb(40, 44, 40)
        c.drawRect(35f, 100f, 330f, 116f, p)
        c.drawRect(35f, 150f, 300f, 166f, p)
        c.drawRect(35f, 200f, 340f, 216f, p)
        c.drawRect(35f, 250f, 260f, 266f, p)
        p.color = Color.rgb(70, 85, 110)
        c.drawRect(420f, 100f, 560f, 280f, p)
        val f = File(context.cacheDir, name)
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        b.recycle()
        return f
    }

    /** Writes a one-page scanned-style PDF with a dim grey sheet, ink lines and a blue stamp. */
    private fun writeGreyScanPdf(file: File) {
        val doc = PdfDocument()
        try {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
            val c = page.canvas
            val p = Paint()
            p.shader = LinearGradient(0f, 0f, 595f, 842f, intArrayOf(Color.rgb(120, 120, 115), Color.rgb(205, 202, 190)), null, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, 595f, 842f, p)
            p.shader = null
            p.color = Color.rgb(20, 20, 20)
            for (i in 0 until 8) c.drawRect(60f, 120f + i * 50f, 520f, 130f + i * 50f, p)
            p.color = Color.rgb(25, 60, 210)
            c.drawRect(300f, 650f, 360f, 700f, p)
            doc.finishPage(page)
            file.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    private fun renderFirstPage(file: File): Bitmap =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                r.openPage(0).use { p ->
                    val b = Bitmap.createBitmap(p.width, p.height, Bitmap.Config.ARGB_8888)
                    b.eraseColor(Color.WHITE)
                    p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    b
                }
            }
        }

    private fun bright(p: Int): Boolean =
        Color.red(p) >= 230 && Color.green(p) >= 230 && Color.blue(p) >= 230

    @Test fun importedPaperPhotoIsAutoCleanedButKeptGreyWhenOff() = runBlocking {
        val store = ScanStore(context)
        val input = paperPhotoFile("auto-import.jpg")
        val auto = store.saveImagesAsPdf(listOf(Uri.fromFile(input)), autoEnhance = true)
        val manual = store.saveImagesAsPdf(listOf(Uri.fromFile(input)), autoEnhance = false)
        try {
            val a = renderFirstPage(auto.file)
            val m = renderFirstPage(manual.file)
            try {
                assertEquals(595, a.width)
                assertEquals(842, a.height)
                // Inside the drawn photo (no ink here): auto clean turns dim paper pure white.
                val ap = a.getPixel(60, 100)
                val mp = m.getPixel(60, 100)
                assertTrue("auto import paper not white: ${Color.red(ap)},${Color.green(ap)},${Color.blue(ap)}", bright(ap))
                assertTrue(
                    "manual import paper should stay photo-grey: ${Color.red(mp)},${Color.green(mp)},${Color.blue(mp)}",
                    Color.red(mp) in 90..215,
                )
                // Black text line is darker/clean and the blue stamp keeps its colour.
                val aInk = a.getPixel(200, 175)
                assertTrue("auto import ink not dark: ${Color.red(aInk)},${Color.green(aInk)},${Color.blue(aInk)}", Color.red(aInk) < 90)
                val aStamp = a.getPixel(158, 547)
                assertTrue(
                    "auto import stamp lost colour: ${Color.red(aStamp)},${Color.green(aStamp)},${Color.blue(aStamp)}",
                    Color.blue(aStamp) > Color.red(aStamp) + 50,
                )
            } finally {
                a.recycle()
                m.recycle()
            }
        } finally {
            store.delete(auto)
            store.delete(manual)
            input.delete()
        }
    }

    @Test fun savedScanPdfIsAutoCleanedWhenOnAndOriginalWhenOff() = runBlocking {
        val store = ScanStore(context)
        val input = File(context.cacheDir, "auto-scan-input.pdf")
        writeGreyScanPdf(input)
        val originalBytes = input.readBytes()
        val auto = store.save(Uri.fromFile(input), null, autoClean = true)
        val manual = store.save(Uri.fromFile(input), null, autoClean = false)
        try {
            assertArrayEquals("autoClean=false must keep the scanner PDF untouched", originalBytes, manual.file.readBytes())
            val a = renderFirstPage(auto.file)
            val m = renderFirstPage(manual.file)
            try {
                val ap = a.getPixel(30, 30)
                val mp = m.getPixel(30, 30)
                assertTrue("saved scan not cleaned: ${Color.red(ap)},${Color.green(ap)},${Color.blue(ap)}", bright(ap))
                assertTrue(
                    "manual saved scan should stay grey: ${Color.red(mp)},${Color.green(mp)},${Color.blue(mp)}",
                    Color.red(mp) in 90..215,
                )
                assertTrue("auto scan thumbnail was not written", auto.thumb.isFile)
            } finally {
                a.recycle()
                m.recycle()
            }
        } finally {
            store.delete(auto)
            store.delete(manual)
            input.delete()
        }
    }

    @Test fun savedIdCardUsesMagicWhenAutoAndOriginalWhenOff() = runBlocking {
        val store = ScanStore(context)
        val input = cardPhotoFile("auto-card.jpg")
        val auto = store.saveIdCard(listOf(Uri.fromFile(input)), autoClean = true)
        val manual = store.saveIdCard(listOf(Uri.fromFile(input)), autoClean = false)
        try {
            assertEquals("auto ID card preset", IdCardSheet.Enhance.MAGIC, store.templateOf(auto)?.enhance)
            assertEquals("manual ID card preset", IdCardSheet.Enhance.ORIGINAL, store.templateOf(manual)?.enhance)
            val a = renderFirstPage(auto.file)
            val m = renderFirstPage(manual.file)
            try {
                // The card sits in the top-left real-size slot on A4. Auto Magic makes its paper white.
                val slot = Rect(45, 75, 280, 220)
                fun brightCount(b: Bitmap): Int {
                    var n = 0
                    for (y in slot.top until slot.bottom) for (x in slot.left until slot.right) if (bright(b.getPixel(x, y))) n++
                    return n
                }
                val autoBright = brightCount(a)
                val manualBright = brightCount(m)
                assertTrue("auto ID card not cleaner than manual: $autoBright vs $manualBright", autoBright > manualBright + 3000)
            } finally {
                a.recycle()
                m.recycle()
            }
        } finally {
            store.delete(auto)
            store.delete(manual)
            input.delete()
        }
    }

    @Test fun autoCleanSettingsDefaultOnAndTogglePersists() = runBlocking {
        assertTrue("auto clean must default to ON", Settings(onboardingDone = false, consent = Consent.UNKNOWN).autoEnhance)
        val settings = AppSettings(context)
        val original = settings.current().autoEnhance
        try {
            settings.setAutoEnhance(true)
            assertTrue(settings.current().autoEnhance)
            settings.setAutoEnhance(false)
            assertFalse("turning auto clean off was not saved", settings.current().autoEnhance)
            settings.setAutoEnhance(true)
            assertTrue(settings.current().autoEnhance)
        } finally {
            settings.setAutoEnhance(original)
        }
    }
}
