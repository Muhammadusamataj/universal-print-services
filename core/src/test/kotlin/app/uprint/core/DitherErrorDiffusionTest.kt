package app.uprint.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DitherErrorDiffusionTest {
    private fun page(w: Int, h: Int) = Mono1Page.blank(w, h, 300)

    private fun blackCount(p: Mono1Page) = (0 until p.heightPx).sumOf { y ->
        (0 until p.widthPx).count { x -> (p.data[y * p.rowBytes + (x shr 3)].toInt() and (0x80 shr (x and 7))) != 0 }
    }

    @Test fun midGreyGivesAboutHalfThePixels() {
        val w = 32; val h = 32
        val p = page(w, h)
        Dither.ErrorDiffusion().band(ByteArray(w * h) { 128.toByte() }, w, h, 0, p)
        val black = blackCount(p)
        assertTrue("black=$black", black in (w * h / 3)..(w * h * 2 / 3))
    }

    @Test fun plainWhiteAndBlackStayTheSame() {
        val w = 16; val h = 8
        val white = page(w, h)
        Dither.ErrorDiffusion().band(ByteArray(w * h) { 255.toByte() }, w, h, 0, white)
        assertEquals(0, blackCount(white))
        val black = page(w, h)
        Dither.ErrorDiffusion().band(ByteArray(w * h) { 0.toByte() }, w, h, 0, black)
        assertEquals(w * h, blackCount(black))
    }

    @Test fun bandsJoinWithoutASeam() {
        val w = 24; val h = 16
        val gray = ByteArray(w * h) { i -> ((i * 37) % 256).toByte() }
        val whole = page(w, h)
        Dither.ErrorDiffusion().band(gray, w, h, 0, whole)
        val split = page(w, h)
        val d = Dither.ErrorDiffusion()
        d.band(gray.copyOfRange(0, w * 7), w, 7, 0, split)
        d.band(gray.copyOfRange(w * 7, w * h), w, h - 7, 7, split)
        assertTrue("band boundary changed the output", whole.data.contentEquals(split.data))
    }
}
