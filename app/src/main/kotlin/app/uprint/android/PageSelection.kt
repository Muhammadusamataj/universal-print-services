package app.uprint.android

import app.uprint.core.parsePageRanges

/**
 * "1-3, 5" -> zero-based indexes [0, 1, 2, 4]. Blank means every page.
 * Null when the range is invalid for [pageCount] (the caller shows an error).
 */
internal fun extractPageIndexes(range: String, pageCount: Int): List<Int>? {
    if (pageCount <= 0) return null
    // The parser uses null for "every page"; extraction needs the concrete list.
    if (range.isBlank()) return (0 until pageCount).toList()
    return runCatching { parsePageRanges(range, pageCount)?.flatMap { it.toList() }?.takeIf { it.isNotEmpty() } }.getOrNull()
}
