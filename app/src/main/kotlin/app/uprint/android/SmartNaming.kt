package app.uprint.android

/**
 * Generates clean, filesystem-safe document titles from OCR text (headline + optional date/ID)
 * so users don't end up with dozens of "Scan 2026-12-26 14.30" files.
 */
object SmartNaming {
    private val BAD_CHARS = Regex("""[\\/:*?"<>|\n\r\t]+""")
    private val MULTI_SPACE = Regex("""\s+""")

    fun suggestName(ocrText: String?, fallback: String = "Document"): String {
        val raw = ocrText?.trim().orEmpty()
        if (raw.isEmpty()) return fallback

        val insights = DocumentAssistant.analyze(raw)
        val firstLine = raw.lines()
            .map { it.trim() }
            .firstOrNull { line -> line.length >= 3 && line.any { it.isLetter() } }
            .orEmpty()

        val idField = insights.fields.firstOrNull { it.kind == FieldKind.ID }?.value
        val dateField = insights.fields.firstOrNull { it.kind == FieldKind.DATE }?.value

        val parts = mutableListOf<String>()
        if (firstLine.isNotEmpty()) {
            parts += sanitize(firstLine).take(36).trim()
        } else if (idField != null) {
            parts += sanitize(idField)
        }
        if (dateField != null) {
            val cleanDate = sanitize(dateField).replace('/', '-')
            if (parts.none { it.contains(cleanDate) }) {
                parts += cleanDate
            }
        }

        val combined = parts.filter { it.isNotBlank() }.joinToString(" - ").take(64).trim()
        return combined.ifBlank { fallback }
    }

    fun sanitize(input: String): String = input
        .replace(BAD_CHARS, " ")
        .replace(MULTI_SPACE, " ")
        .trim()
        .trimStart('.')
}
