package app.uprint.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.uprint.android.IdCardSheet.Enhance
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Runs the ID card clean-up on a real device: the classic presets, the AI upscale (model load + inference), and
 * saving / reading a template with its clean-up choice. The AI input and output are written as PNG files to the
 * app's external files folder so they can be pulled and looked at.
 */
@RunWith(AndroidJUnit4::class)
class IdCardEnhanceInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** A small made-up card (text, coloured header, portrait-like patch) to clean up. */
    private fun card(w: Int = 600, h: Int = 380): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb(232, 238, 228))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.rgb(22, 86, 60)
        c.drawRect(w * 0.04f, h * 0.05f, w * 0.96f, h * 0.22f, p)
        p.color = Color.WHITE; p.textSize = h * 0.07f; p.isFakeBoldText = true
        c.drawText("PAKISTAN TEST CARD", w * 0.08f, h * 0.16f, p)
        p.color = Color.rgb(40, 44, 40); p.isFakeBoldText = false; p.textSize = h * 0.055f
        c.drawText("Name: TEST USER", w * 0.06f, h * 0.36f, p)
        c.drawText("CNIC: 12345-6789012-3", w * 0.06f, h * 0.48f, p)
        c.drawText("DOB: 01-01-1990", w * 0.06f, h * 0.60f, p)
        p.shader = LinearGradient(w * 0.62f, h * 0.30f, w * 0.94f, h * 0.72f,
            intArrayOf(Color.rgb(120, 140, 160), Color.rgb(70, 80, 95)), null, Shader.TileMode.CLAMP)
        c.drawRect(w * 0.62f, h * 0.30f, w * 0.94f, h * 0.72f, p)
        p.shader = null
        p.color = Color.rgb(22, 86, 60); p.strokeWidth = h * 0.01f; p.style = Paint.Style.STROKE
        c.drawRect(w * 0.04f, h * 0.05f, w * 0.96f, h * 0.95f, p)
        return b
    }

    @Test fun classicPresetsKeepSizeAndChangePixels() {
        val src = card()
        assertSame(src, IdCardSheet.enhance(src, Enhance.ORIGINAL))
        assertSame(src, IdCardSheet.enhance(src, Enhance.AI))
        for (mode in listOf(Enhance.CLEAN, Enhance.MAGIC, Enhance.FADED, Enhance.GRAY, Enhance.B_W)) {
            val out = IdCardSheet.enhance(src, mode)
            assertEquals(mode.name, src.width, out.width)
            assertEquals(mode.name, src.height, out.height)
            val px = IntArray(out.width * out.height)
            out.getPixels(px, 0, out.width, 0, 0, out.width, out.height)
            assertTrue("$mode is empty", px.any { it != px[0] })
            if (mode == Enhance.B_W) assertTrue("$mode is not black and white", px.all {
                val r = Color.red(it); r == Color.green(it) && r == Color.blue(it) && (r == 0 || r == 255)
            })
            out.recycle()
        }
        src.recycle()
    }

    // A small card on purpose: the model is exercised on 2 tiles, so a real problem shows up quickly.
    @Test(timeout = 180_000) fun aiUpscaleRunsOnDeviceAndSavesBeforeAfter() = runBlocking {
        val src = card(240, 150)
        val ai = AiUpscaler(context)
        try {
            var progress = 0f
            val out = ai.upscale(src) { progress = it }
            assertTrue("AI output not larger: ${out.width}x${out.height}", out.width > src.width && out.height > src.height)
            assertEquals(1f, progress, 0.001f)
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            File(dir, "id_ai_in.png").outputStream().use { src.compress(Bitmap.CompressFormat.PNG, 100, it) }
            File(dir, "id_ai_out.png").outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
            out.recycle()
        } finally {
            ai.close()
            src.recycle()
        }
    }

    @Test fun templateKeepsCleanupChoice() = runBlocking {
        val store = ScanStore(context)
        val originals = listOf(card())
        val cleaned = originals.map { IdCardSheet.enhance(it, Enhance.CLEAN) }
        val scan = store.saveIdCardTemplate(originals, cleaned, 4, false, IdCardSheet.Layout.MULTI, Enhance.AI, "instrumented")
        try {
            assertTrue(scan.file.isFile)
            val t = store.templateOf(scan)
            assertNotNull(t)
            assertEquals(Enhance.AI, t!!.enhance)
            assertEquals(4, t.copies)
            assertEquals(IdCardSheet.Layout.MULTI, t.layout)
            assertEquals(1, t.sideFiles.size)
        } finally {
            store.delete(scan)
            originals.forEach { it.recycle() }
            cleaned.forEach { it.recycle() }
        }
    }
}
