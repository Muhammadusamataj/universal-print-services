package app.uprint.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The bitmap wrapper really warps pixels and keeps the page geometry. */
@RunWith(AndroidJUnit4::class)
class BookDewarpInstrumentedTest {
    @Test
    fun warpsABitmapAndKeepsDimensions() {
        val w = 300
        val h = 120
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        canvas.drawLine(150f, 0f, 150f, h.toFloat(), Paint().apply { color = Color.BLACK; strokeWidth = 8f })
        canvas.drawLine(250f, 0f, 250f, h.toFloat(), Paint().apply { color = Color.RED; strokeWidth = 4f })
        val out = BookDewarp.warpBitmap(bmp, DewarpParams(0.5f, 0.7f))
        try {
            assertEquals(w, out.width)
            assertEquals(h, out.height)
            val row = IntArray(w)
            out.getPixels(row, 0, w, 0, h / 2, w, 1)
            // The spine stays put; the outer line moves toward it as the page is unrolled.
            assertEquals(Color.BLACK, row[150])
            val redX = row.indexOfFirst { Color.red(it) > 200 && Color.green(it) < 80 }
            assertTrue("red line should move toward the spine, found at $redX", redX in 1 until 250)
        } finally {
            if (out !== bmp) out.recycle()
            bmp.recycle()
        }
    }
}
