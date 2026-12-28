package app.uprint.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentPhotoTest {
    private fun page(w: Int, h: Int, fill: (Int, Int) -> Int) =
        ByteArray(w * h) { i -> fill(i % w, i / w).coerceIn(0, 255).toByte() }

    private fun at(p: ByteArray, w: Int, x: Int, y: Int) = p[y * w + x].toInt() and 0xFF

    @Test
    fun paperPhotoIsDetectedAndCleaned() {
        // Photo of a page with uneven lighting: 100 on the left to 190 on the right, black text lines,
        // and a pure white sheet margin around it (as when placed on A4).
        val w = 400
        val h = 500
        val p = page(w, h) { x, y ->
            when {
                x !in 30 until 370 || y !in 20 until 480 -> 255
                y in 100..104 || y in 200..204 || y in 300..304 || x in 150..154 -> 25
                else -> 100 + (x - 30) * 90 / 340
            }
        }
        assertTrue(DocumentPhoto.isPaperPhoto(p, w, h, 30, 20, 370, 480))
        DocumentPhoto.clean(p, w, h, 30, 20, 370, 480)
        // Paper becomes white everywhere, even on the dim side; ink stays black.
        for ((x, y) in listOf(40 to 60, 60 to 80, 200 to 250, 350 to 400, 60 to 450)) {
            assertTrue("paper at $x,$y is ${at(p, w, x, y)}", at(p, w, x, y) >= 240)
        }
        assertTrue("ink stayed light: ${at(p, w, 100, 102)}", at(p, w, 100, 102) <= 60)
        assertEquals("margin untouched", 255, at(p, w, 5, 5))
    }

    @Test
    fun deepShadowPaperStillTurnsWhite() {
        // Left side in heavy shadow (~85), right side normal paper (~200), one black text line.
        val w = 300
        val h = 300
        val p = page(w, h) { x, y -> if (y in 140..145) 30 else 85 + x * 115 / 300 }
        assertTrue(DocumentPhoto.isPaperPhoto(p, w, h, 0, 0, w, h))
        DocumentPhoto.clean(p, w, h, 0, 0, w, h)
        assertTrue("shadow side stayed grey: ${at(p, w, 20, 50)}", at(p, w, 20, 50) >= 235)
        assertTrue("ink faded: ${at(p, w, 100, 142)}", at(p, w, 100, 142) <= 80)
    }

    @Test
    fun largeSolidDarkAreaIsNotWhitened() {
        // A big solid black rectangle inside the photographed page must stay black.
        val w = 400
        val h = 400
        val p = page(w, h) { x, y -> if (x in 120..280 && y in 120..280) 20 else 170 }
        DocumentPhoto.clean(p, w, h, 0, 0, w, h)
        assertTrue("solid black centre turned white: ${at(p, w, 200, 200)}", at(p, w, 200, 200) <= 60)
        assertTrue("paper next to it not white: ${at(p, w, 40, 40)}", at(p, w, 40, 40) >= 240)
    }

    @Test
    fun wideShadowRangeWhitensPaperAndStrengthensFaintText() {
        // Notebook photo: bright top (~195) and deep shadow over the bottom (~65), faint pencil in
        // the bright part, dark ink in shadow. Old floor left grey blotches and pale pencil.
        val w = 360
        val h = 240
        val p = page(w, h) { x, y ->
            val fy = y.toFloat() / (h - 1)
            val base = when {
                fy < 0.25f -> 195f
                fy < 0.5f -> 195f - (fy - 0.25f) / 0.25f * 118f
                else -> 77f - (fy - 0.5f) / 0.5f * 10f
            }.toInt()
            when {
                y in 30..31 && x in 40..320 -> (base * 0.74f).toInt() // faint pencil
                y in 165..169 && x in 60..300 -> 22 // dark ink in deep shadow
                else -> base
            }
        }
        DocumentPhoto.clean(p, w, h, 0, 0, w, h)
        for (y in listOf(10, 20, 220, 230)) {
            for (x in listOf(30, 180, 330)) {
                assertTrue("paper at $x,$y is ${at(p, w, x, y)}", at(p, w, x, y) >= 245)
            }
        }
        val beforePencil = (195 * 0.74f).toInt()
        assertTrue("faint pencil not strengthened: before $beforePencil, after ${at(p, w, 150, 30)}",
            at(p, w, 150, 30) <= beforePencil - 25)
        assertTrue("shadow ink faded: ${at(p, w, 150, 167)}", at(p, w, 150, 167) <= 60)
    }

    @Test
    fun cleanDigitalPagesAreNotTreatedAsPaperPhotos() {
        val w = 400
        val h = 400
        // White page with black text: mostly pure white inside the content box.
        val digital = page(w, h) { x, y -> if (y % 40 < 5 && x in 30..370) 0 else 255 }
        assertFalse(DocumentPhoto.isPaperPhoto(digital, w, h, 30, 0, 371, 400))
        // Dark-mode screenshot: dark background.
        val dark = page(w, h) { _, y -> if (y % 40 < 5) 240 else 20 }
        assertFalse(DocumentPhoto.isPaperPhoto(dark, w, h, 0, 0, w, h))
        assertFalse(DocumentPhoto.isPaperPhoto(ByteArray(0), 0, 0, 0, 0, 0, 0))
    }
}
