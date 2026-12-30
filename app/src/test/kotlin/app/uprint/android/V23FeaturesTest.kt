package app.uprint.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V23FeaturesTest {
    @Test
    fun renderOptionsDeriveGridFromNUp() {
        assertEquals(1, RenderOptions().rows)
        assertEquals(1, RenderOptions().cols)
        val two = RenderOptions(nUp = 2)
        assertEquals(2, two.rows)
        assertEquals(1, two.cols)
        assertEquals(2, two.effectiveNUp)
        val four = RenderOptions(nUp = 4)
        assertEquals(2, four.rows)
        assertEquals(2, four.cols)
        val eight = RenderOptions(nUp = 8)
        assertEquals(4, eight.rows)
        assertEquals(2, eight.cols)
        assertEquals(8, eight.effectiveNUp)
    }

    @Test
    fun renderOptionsSupportCustomRawAndColumnGrids() {
        val grid = RenderOptions(nUp = 2, gridRows = 1, gridCols = 2)
        assertEquals(1, grid.rows)
        assertEquals(2, grid.cols)
        assertEquals(2, grid.effectiveNUp)
        val wide = RenderOptions(nUp = 8, gridRows = 4, gridCols = 2)
        assertEquals(4, wide.rows)
        assertEquals(2, wide.cols)
        assertEquals(8, wide.effectiveNUp)
    }

    @Test
    fun renderOptionsDefaultsPreserveLegacyBehaviour() {
        val o = RenderOptions()
        assertEquals(ScaleMode.FIT, o.scale)
        assertEquals(1, o.nUp)
        assertTrue(o.cutLines)
        assertFalse(o.landscape)
        assertEquals(-1f, o.marginMm)
    }

    @Test(expected = IllegalArgumentException::class)
    fun renderOptionsRejectInvalidGrid() {
        RenderOptions(nUp = 4, gridRows = 2, gridCols = 3)
    }

    @Test
    fun builtInPrintPresetsCoverVoucherAndGridLayouts() {
        val names = PrintPresets.builtIn.map { it.name }
        assertTrue(names.any { it.contains("2 vouchers") })
        assertTrue(names.any { it.contains("full page") })
        assertTrue(names.any { it.contains("Grid 1x2") })
        assertTrue(names.any { it.contains("Grid 2x2") })
        assertTrue(names.any { it.contains("Grid 4x2") })

        val vouchers = PrintPresets.builtIn.first { it.name.contains("2 vouchers") }
        assertEquals(ScaleMode.HALF_PACK, vouchers.scale)
        assertTrue(vouchers.isHalfMode)
        assertTrue(vouchers.cutLines)

        val grid4x2 = PrintPresets.builtIn.first { it.name.contains("4x2") }
        assertEquals(4, grid4x2.rows)
        assertEquals(2, grid4x2.cols)
        assertEquals(8, grid4x2.nUp)
        assertFalse(grid4x2.isHalfMode)
    }
}
