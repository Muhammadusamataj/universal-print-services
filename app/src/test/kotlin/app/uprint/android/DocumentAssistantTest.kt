package app.uprint.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentAssistantTest {
    private val sample = """
        Invoice INV-2024-0042
        Date: 12/03/2024
        Total: Rs 1,250.50
        Contact: ali.khan@example.com  +92 300 1234567
        More: https://example.com/docs
    """.trimIndent()

    @Test
    fun extractsCommonFields() {
        val r = DocumentAssistant.analyze(sample)
        assertTrue(r.fields.any { it.kind == FieldKind.DATE && it.value == "12/03/2024" })
        assertTrue(r.fields.any { it.kind == FieldKind.AMOUNT && it.value.contains("1,250.50") })
        assertTrue(r.fields.any { it.kind == FieldKind.EMAIL && it.value == "ali.khan@example.com" })
        assertTrue(r.fields.any { it.kind == FieldKind.PHONE })
        assertTrue(r.fields.any { it.kind == FieldKind.URL })
        assertTrue(r.fields.any { it.kind == FieldKind.ID && it.value.startsWith("INV") })
    }

    @Test
    fun deduplicatesRepeatedValues() {
        val r = DocumentAssistant.analyze("mail me@x.com again me@x.com and me@x.com")
        assertEquals(1, r.fields.count { it.kind == FieldKind.EMAIL })
    }

    @Test
    fun emptyTextHasNothing() {
        val r = DocumentAssistant.analyze("   \n  ")
        assertEquals(0, r.fields.size)
        assertEquals(0, r.lineCount)
        assertEquals(0, r.wordCount)
        assertEquals("", r.headline)
    }

    @Test
    fun urduTextIsCounted() {
        val r = DocumentAssistant.analyze("اردو متن یہاں ہے")
        assertEquals(4, r.wordCount)
        assertEquals(1, r.lineCount)
    }

    @Test
    fun headlineUsesTheFirstLines() {
        val r = DocumentAssistant.analyze(sample)
        assertTrue(r.headline.startsWith("Invoice INV-2024-0042"))
        assertTrue(r.headline.contains("Date:"))
    }

    @Test
    fun alternativeDateFormatsAreFound() {
        val r = DocumentAssistant.analyze("signed 2024-03-12 and Mar 12, 2024")
        assertTrue(r.fields.any { it.kind == FieldKind.DATE && it.value == "2024-03-12" })
        assertTrue(r.fields.any { it.kind == FieldKind.DATE && it.value.contains("Mar 12") })
    }
}
