package app.uprint.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A dark page is turned around before printing; a normal document page is not. */
class DarkPageTest {
    /** A [w]x[h] grey page from [fill]. */
    private fun page(w: Int = 10, h: Int = 10, fill: (Int, Int) -> Int) = ByteArray(w * h) { i -> fill(i % w, i / w).toByte() }

    @Test
    fun darkPagesAreDetected() {
        assertTrue("black screenshot", isDarkPage(page { _, _ -> 0 }))
        assertTrue("dark grey with white text", isDarkPage(page { x, _ -> if (x == 0) 255 else 24 }))
        // A dark screenshot inset in a white sheet is still dark when it covers most of it.
        assertTrue("inset dark screenshot", isDarkPage(page { x, y -> if (x in 2..8 && y in 2..8) 16 else 255 }))
    }

    @Test
    fun normalPagesAreNot() {
        assertFalse("white paper", isDarkPage(page { _, _ -> 255 }))
        assertFalse("black text on white", isDarkPage(page { x, _ -> if (x == 0) 0 else 250 }))
        assertFalse("small dark block", isDarkPage(page { x, _ -> if (x < 3) 0 else 255 }))
        assertFalse("mid grey", isDarkPage(page { _, _ -> 128 }))
        assertFalse("empty", isDarkPage(ByteArray(0)))
    }
}
