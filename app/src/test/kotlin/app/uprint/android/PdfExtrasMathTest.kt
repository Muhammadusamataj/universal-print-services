package app.uprint.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfExtrasMathTest {
    @Test
    fun computeLongImageLayout_preservesAspectAndGaps() {
        val layout = PdfExtrasMath.computeLongImageLayout(
            sizes = listOf(600 to 800, 600 to 800),
            targetWidth = 1200,
            maxHeightPx = 10_000,
            gapPx = 10,
        )
        assertEquals(1200, layout.width)
        assertEquals(listOf(1600, 1600), layout.pageHeights)
        assertEquals(3210, layout.height)
    }

    @Test
    fun computeLongImageLayout_scalesDownWhenExceedingMaxHeight() {
        val layout = PdfExtrasMath.computeLongImageLayout(
            sizes = List(10) { 600 to 1000 },
            targetWidth = 1200,
            maxHeightPx = 10_000,
            gapPx = 10,
        )
        assertTrue(layout.height <= 10_020)
        assertTrue(layout.width < 1200)
        assertEquals(10, layout.pageHeights.size)
    }

    @Test
    fun formatPageNumber_respectsIncludeTotal() {
        assertEquals("1 / 5", PdfExtrasMath.formatPageNumber(0, 5, includeTotal = true))
        assertEquals("3", PdfExtrasMath.formatPageNumber(2, 5, includeTotal = false))
    }

    @Test
    fun spreadSplitOrder_respectsLtrAndRtlAndClampsRatio() {
        assertEquals(listOf(0 to 500, 500 to 1000), PdfExtrasMath.spreadSplitOrder(1000, 700, 0.5f, rtl = false))
        assertEquals(listOf(500 to 1000, 0 to 500), PdfExtrasMath.spreadSplitOrder(1000, 700, 0.5f, rtl = true))
        assertEquals(listOf(0 to 200, 200 to 1000), PdfExtrasMath.spreadSplitOrder(1000, 700, 0.01f, rtl = false))
    }

    @Test
    fun cropQuad_detectsFullAndComputesTargetSize() {
        val full = CropQuad()
        assertTrue(full.isFull)
        val tilted = full.withPoint(0, 0.1f, 0.1f).withPoint(1, 0.9f, 0.15f)
        assertFalse(tilted.isFull)
        val (w, h) = tilted.targetSize(1000, 1000)
        assertTrue(w in 800..1000)
        assertTrue(h in 850..1000)
    }

    @Test
    fun pdfLinePlacement_flipsYAxisAndClampsFontSize() {
        val line = OcrLine("Hello", left = 0.1f, top = 0.2f, right = 0.6f, bottom = 0.25f)
        val (x, y, fontSize) = SearchablePdf.pdfLinePlacement(line, pageWidth = 600f, pageHeight = 800f)
        assertEquals(60f, x, 0.01f)
        assertEquals(600f, y, 0.01f) // 800 * (1 - 0.25)
        assertEquals(34f, fontSize, 0.01f) // 0.05 * 800 * 0.85 = 34
        val tiny = SearchablePdf.pdfLinePlacement(OcrLine("x", 0f, 0.9f, 0.1f, 0.901f), 600f, 800f)
        assertEquals(6f, tiny.third, 0.01f)
    }
}
