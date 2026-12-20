package app.uprint.android

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchTextTest {
    @Test
    fun collapsesWhitespaceAndCase() {
        assertEquals("hello world", searchNormalize("  Hello   WORLD \n"))
    }

    @Test
    fun unifiesArabicAndUrduLetters() {
        assertEquals(searchNormalize("کتاب علی"), searchNormalize("كتاب علي"))
    }

    @Test
    fun stripsArabicDiacriticsAndTatweel() {
        assertEquals("کتاب", searchNormalize("کِتَاب"))
        assertEquals("کتاب", searchNormalize("کتـاب"))
    }

    @Test
    fun removesZeroWidthCharacters() {
        assertEquals("abc", searchNormalize("a\u200Cb\u200Dc"))
    }

    @Test
    fun normalizesArabicIndicDigits() {
        assertEquals("123", searchNormalize("١٢٣"))
        assertEquals("123", searchNormalize("۱۲۳"))
    }

    @Test
    fun emptyStaysEmpty() {
        assertEquals("", searchNormalize(""))
        assertEquals("", searchNormalize("   "))
    }
}
