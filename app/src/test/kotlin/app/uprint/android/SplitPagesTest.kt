package app.uprint.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SplitPagesTest {
    @Test
    fun splitsInTheMiddle() {
        assertEquals((0..4).toList() to (5..9).toList(), splitIndexes(10, 5))
    }

    @Test
    fun edgesAreAllowed() {
        assertEquals(listOf(0) to (1..9).toList(), splitIndexes(10, 1))
        assertEquals((0..8).toList() to listOf(9), splitIndexes(10, 9))
    }

    @Test
    fun invalidPointsAreRejected() {
        assertNull(splitIndexes(10, 0))
        assertNull(splitIndexes(10, 10))
        assertNull(splitIndexes(1, 1))
        assertNull(splitIndexes(0, 0))
    }
}
