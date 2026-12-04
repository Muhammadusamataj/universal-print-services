package app.uprint.core

/**
 * Parses user page-range text such as "1-3, 5, 8-" (1-based, inclusive) into 0-based ranges.
 * Blank text means all pages (returns null). Open-ended "8-" runs to the last page.
 * Throws [PrintException] with [ErrorKind.BAD_INPUT] for malformed or out-of-range input.
 */
fun parsePageRanges(text: String, pageCount: Int): List<IntRange>? {
    val t = text.trim()
    if (t.isEmpty()) return null
    require(pageCount > 0) { "pageCount must be positive" }
    fun bad(msg: String): Nothing = throw PrintException(ErrorKind.BAD_INPUT, msg)
    val out = mutableListOf<IntRange>()
    for (part in t.split(',', '،')) {
        val p = part.trim()
        if (p.isEmpty()) continue
        val m = Regex("""^(\d{1,6})?\s*(-|–)?\s*(\d{1,6})?$""").matchEntire(p) ?: bad("Invalid page range: \"$p\"")
        val (a, dash, b) = m.destructured
        val start: Int; val end: Int
        when {
            dash.isEmpty() && a.isNotEmpty() && b.isEmpty() -> { start = a.toInt(); end = start }
            dash.isNotEmpty() && (a.isNotEmpty() || b.isNotEmpty()) -> {
                start = if (a.isEmpty()) 1 else a.toInt()
                end = if (b.isEmpty()) pageCount else b.toInt()
            }
            else -> bad("Invalid page range: \"$p\"")
        }
        if (start < 1 || end < start) bad("Invalid page range: \"$p\"")
        if (start > pageCount) bad("Page $start does not exist (document has $pageCount pages)")
        out += (start - 1)..(minOf(end, pageCount) - 1)
    }
    if (out.isEmpty()) bad("No pages selected")
    return out
}
