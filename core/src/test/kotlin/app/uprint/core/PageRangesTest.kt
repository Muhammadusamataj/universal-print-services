package app.uprint.core

import org.junit.Assert.*
import org.junit.Test

class PageRangesTest {
    @Test fun blankMeansAllPages() { assertNull(parsePageRanges("  ", 5)) }

    @Test fun singlesListsAndOpenEnds() {
        assertEquals(listOf(0..2, 4..4, 7..9), parsePageRanges("1-3, 5, 8-", 10))
        assertEquals(listOf(0..3), parsePageRanges("-4", 10))
        assertEquals(listOf(1..2), parsePageRanges("2–3", 10)) // en dash
        assertEquals(listOf(0..0, 2..2), parsePageRanges("1، 3", 3)) // Urdu comma
    }

    @Test fun endBeyondCountIsClamped() { assertEquals(listOf(2..4), parsePageRanges("3-99", 5)) }

    @Test fun rejectsBadInput() {
        for (bad in listOf("0", "a", "3-1", "-", "6", "1-2-3", ",")) {
            try { parsePageRanges(bad, 5); fail("accepted \"$bad\"") }
            catch (e: PrintException) { assertEquals(ErrorKind.BAD_INPUT, e.kind) }
        }
    }

    @Test fun worksWithSelectPages() {
        val src = object : PageSource {
            override val pageCount = 6
            override fun page(index: Int) = Mono1Page.blank(8, 1, 300).also { it.data[0] = index.toByte() }
        }
        val sel = selectPages(src, parsePageRanges("2,4-5", 6), 6)
        assertEquals(3, sel.pageCount)
        assertEquals(listOf(1, 3, 4), (0 until 3).map { sel.page(it).data[0].toInt() })
    }
}
