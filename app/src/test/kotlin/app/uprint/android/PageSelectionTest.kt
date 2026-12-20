package app.uprint.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageSelectionTest {
    @Test
    fun mapsRangesToZeroBasedIndexes() {
        assertEquals(listOf(0, 1, 2, 4), extractPageIndexes("1-3, 5", 10))
    }

    @Test
    fun blankMeansAllPages() {
        assertEquals((0 until 10).toList(), extractPageIndexes("", 10))
    }

    @Test
    fun singlePagesWork() {
        assertEquals(listOf(0, 1), extractPageIndexes("1,2", 10))
    }

    @Test
    fun invalidRangesAreRejected() {
        assertNull(extractPageIndexes("abc", 10))
        assertNull(extractPageIndexes("1-3", 0))
    }
}
