package app.uprint.android

/**
 * Normalizes OCR text and search queries: lower case, collapsed whitespace, Urdu letter
 * variants unified (ي->ی, ك->ک, ه/ة->ہ), Arabic diacritics and tatweel removed, zero-width
 * marks dropped. Makes Urdu search tolerant of how a scanner/OCR spells the same word.
 */
internal fun searchNormalize(input: String): String {
    if (input.isEmpty()) return input
    val out = StringBuilder(input.length)
    var lastSpace = false
    for (ch in input) {
        val unified = when (ch) {
            '\u064A' -> '\u06CC' // Arabic yeh -> Urdu yeh
            '\u0643' -> '\u06A9' // Arabic kaf -> Urdu kaf
            '\u0647', '\u0629' -> '\u06C1' // heh / teh marbuta -> Urdu heh
            '\u200B', '\u200C', '\u200D', '\u200E', '\u200F', '\uFEFF' -> continue // zero-width marks
            in '\u0660'..'\u0669' -> ('0' + (ch.code - 0x0660)).toChar() // Arabic-Indic digits
            in '\u06F0'..'\u06F9' -> ('0' + (ch.code - 0x06F0)).toChar() // Extended Arabic-Indic (Urdu)
            else -> ch
        }
        val c = unified.lowercaseChar()
        if (c.code in 0x064B..0x0652 || c.code == 0x0670 || c.code == 0x0640) continue // harakat, tatweel
        if (c.isWhitespace()) {
            if (!lastSpace && out.isNotEmpty()) out.append(' ')
            lastSpace = true
        } else {
            out.append(c)
            lastSpace = false
        }
    }
    return out.toString().trim()
}
