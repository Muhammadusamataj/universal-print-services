package app.uprint.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Pictures in, one PDF page per picture out: the right page shape and the right way up. */
@RunWith(AndroidJUnit4::class)
class ImagePdfInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** A JPEG of [w] x [h] pixels: a coloured block on white. */
    private fun picture(name: String, w: Int, h: Int): File {
        val f = File(context.cacheDir, name)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.WHITE)
        c.drawRect(w * 0.1f, h * 0.1f, w * 0.9f, h * 0.9f, Paint().apply { color = Color.rgb(40, 90, 160) })
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        b.recycle()
        return f
    }

    private fun pages(file: File, block: (PdfRenderer) -> Unit) {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use(block) }
    }

    @Test fun onePagePerPictureWithMatchingOrientation() {
        val files = listOf(picture("img-tall.jpg", 300, 500), picture("img-wide.jpg", 600, 200))
        val out = File(context.cacheDir, "pictures.pdf")
        try {
            var progress = 0f
            ImagePdf.write(context, files.map { Uri.fromFile(it) }, out) { progress = it }
            assertEquals(1f, progress, 0.001f)
            pages(out) { r ->
                assertEquals(2, r.pageCount)
                r.openPage(0).use { p ->
                    assertTrue("tall picture on a wide page: ${p.width}x${p.height}", p.height > p.width)
                    val b = Bitmap.createBitmap(p.width, p.height, Bitmap.Config.ARGB_8888)
                    b.eraseColor(Color.WHITE)
                    p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val px = IntArray(b.width * b.height)
                    b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
                    b.recycle()
                    assertTrue("page is blank", px.any { it != Color.WHITE })
                }
                r.openPage(1).use { p ->
                    assertTrue("wide picture on a tall page: ${p.width}x${p.height}", p.width > p.height)
                }
            }
        } finally {
            out.delete()
            files.forEach { it.delete() }
        }
    }

    @Test fun exifRotationIsApplied() {
        val f = picture("img-rotated.jpg", 400, 200) // camera photos are often stored sideways…
        val out = File(context.cacheDir, "rotated.pdf")
        try {
            ExifInterface(f.path).apply { // …with the upright direction in the EXIF tag.
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                saveAttributes()
            }
            ImagePdf.write(context, listOf(Uri.fromFile(f)), out)
            pages(out) { r ->
                r.openPage(0).use { p ->
                    assertTrue("EXIF rotation ignored: ${p.width}x${p.height}", p.height > p.width)
                }
            }
        } finally {
            out.delete()
            f.delete()
        }
    }
}
