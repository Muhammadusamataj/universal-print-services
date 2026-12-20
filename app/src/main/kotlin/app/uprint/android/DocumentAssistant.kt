package app.uprint.android

enum class FieldKind { DATE, AMOUNT, EMAIL, PHONE, URL, ID }

data class DocumentField(val kind: FieldKind, val value: String)

data class DocumentInsights(
    val headline: String,
    val wordCount: Int,
    val lineCount: Int,
    val fields: List<DocumentField>,
)

/**
 * Offline-first document intelligence: a summary and structured fields from OCR text.
 * Pure Kotlin (no Android, no network, no model), so it always works and is unit-testable.
 * A generative engine (Gemini Nano / a LiteRT LLM) can be layered on top later; this is the
 * deterministic fallback every device gets.
 */
object DocumentAssistant {
    private val EMAIL = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val URL = Regex("""https?://[^\s<>"']+""")
    private val PHONE = Regex("""\+?\d[\d\s().-]{7,}\d""")
    private val AMOUNT = Regex("""(?i)(?:rs\.?|pkr|inr|usd|aed|sar|\$|€|£|₹)\s?\d[\d,]*(?:\.\d{1,2})?""")
    private val DATE = Regex(
        """\b(?:\d{1,2}[/.-]\d{1,2}[/.-]\d{2,4}|\d{4}-\d{2}-\d{2}|(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\.?\s+\d{1,2},?\s+\d{4})\b""",
        RegexOption.IGNORE_CASE,
    )
    private val ID = Regex("""\b(?:INV|CNIC|NTN|GST|PASSPORT)[-:/# ]?[A-Z0-9-]{4,}\b""", RegexOption.IGNORE_CASE)
    private val ORDER = listOf(FieldKind.DATE, FieldKind.AMOUNT, FieldKind.EMAIL, FieldKind.PHONE, FieldKind.URL, FieldKind.ID)
    private const val MAX_PER_KIND = 4

    fun analyze(raw: String): DocumentInsights {
        val text = raw.replace('\u0000', ' ').trim()
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val found = linkedMapOf<String, DocumentField>()

        fun add(kind: FieldKind, value: String) {
            val v = value.trim().trimEnd(',', '.', ';', ':')
            if (v.isNotEmpty()) found.putIfAbsent("$kind:$v", DocumentField(kind, v))
        }

        DATE.findAll(text).take(MAX_PER_KIND).forEach { add(FieldKind.DATE, it.value) }
        AMOUNT.findAll(text).take(MAX_PER_KIND).forEach { add(FieldKind.AMOUNT, it.value) }
        EMAIL.findAll(text).take(MAX_PER_KIND).forEach { add(FieldKind.EMAIL, it.value) }
        URL.findAll(text).take(MAX_PER_KIND).forEach { add(FieldKind.URL, it.value) }
        PHONE.findAll(text).map { it.value }.filter { v -> v.count { it.isDigit() } in 9..15 }
            .take(MAX_PER_KIND).forEach { add(FieldKind.PHONE, it) }
        ID.findAll(text).take(MAX_PER_KIND).forEach { add(FieldKind.ID, it.value) }

        val fields = ORDER.flatMap { kind ->
            found.values.filter { it.kind == kind }.distinctBy { it.value }.take(MAX_PER_KIND)
        }
        val headline = lines.take(2).joinToString(" ").take(180)
        return DocumentInsights(headline, wordCount(text), lines.size, fields)
    }

    private fun wordCount(text: String): Int = text.split(Regex("""\s+""")).count { w -> w.any { it.isLetterOrDigit() } }
}
