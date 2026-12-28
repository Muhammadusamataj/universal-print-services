package app.uprint.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DocumentPrintCleanerInstrumentedTest {
    /** A synthetic phone photo of a page: uneven grey lighting, black text lines, a blue stamp. */
    private fun greyPaperPhoto(w: Int = 320, h: Int = 420): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val g = 105 + x * 70 / w // dim left side, brighter right
            // Warm beige paper tint, like a phone photo under room light.
            var c = Color.rgb((g + 12).coerceAtMost(255), (g + 3).coerceAtMost(255), (g - 10).coerceAtLeast(0))
            if (y in 60..64 || y in 200..204) c = Color.rgb(20, 20, 20)
            px[y * w + x] = c
        }
        b.setPixels(px, 0, w, 0, 0, w, h)
        Canvas(b).drawRect(40f, 300f, 120f, 340f, Paint().apply { color = Color.rgb(30, 60, 220) })
        return b
    }

    @Test
    fun cleansPaperToWhiteAndKeepsInkDarkAndStampColour() {
        val input = greyPaperPhoto()
        val out = DocumentPrintCleaner.autoCleanForPrint(input)
        assertNotNull(out)
        // Paper on the dim side becomes pure white.
        val paper = out.getPixel(10, 20)
        assertEquals(255, Color.red(paper))
        assertEquals(255, Color.green(paper))
        assertEquals(255, Color.blue(paper))
        // Text line stays black.
        val ink = out.getPixel(100, 62)
        assertTrue("ink not dark: ${Color.red(ink)},${Color.green(ink)},${Color.blue(ink)}", Color.red(ink) < 100)
        // Blue stamp keeps its colour instead of turning grey.
        val stamp = out.getPixel(80, 320)
        assertTrue("stamp lost colour: ${Color.red(stamp)},${Color.green(stamp)},${Color.blue(stamp)}",
            Color.blue(stamp) > Color.red(stamp) + 40)
        if (out !== input) out.recycle()
        input.recycle()
    }

    @Test
    fun colourfulPhotoIsLeftUntouched() {
        val w = 240
        val h = 240
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            px[y * w + x] = when ((x / 80 + y / 80) % 4) {
                0 -> Color.rgb(230, 30, 30)
                1 -> Color.rgb(30, 220, 30)
                2 -> Color.rgb(30, 30, 230)
                else -> Color.rgb(240, 210, 20)
            }
        }
        b.setPixels(px, 0, w, 0, 0, w, h)
        val out = DocumentPrintCleaner.autoCleanForPrint(b)
        assertSame("colour photo should not be cleaned", b, out)
        b.recycle()
    }
}
