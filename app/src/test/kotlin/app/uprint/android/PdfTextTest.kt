package app.uprint.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfTextTest {
    @Test
    fun shortOrPunctuationOnlyTextIsNotUsable() {
        assertFalse(documentTextIsUsable(""))
        assertFalse(documentTextIsUsable(" \n ?! "))
        assertFalse(documentTextIsUsable("12345"))
    }

    @Test
    fun realTextIsUsable() {
        assertTrue(documentTextIsUsable("Invoice 2026 total 123"))
        assertTrue(documentTextIsUsable("اردو دستاویز"))
    }
}
