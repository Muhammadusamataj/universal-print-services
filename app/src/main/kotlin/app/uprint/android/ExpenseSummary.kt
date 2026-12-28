package app.uprint.android

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Parsed expense entry extracted from a receipt/bill's offline OCR text. */
data class ExpenseEntry(
    val fileName: String,
    val title: String,
    val dateIso: String,
    val monthKey: String,
    val currency: String,
    val amount: Double,
)

/**
 * Pure-Kotlin receipt/bill parser and CSV report builder (100% offline, JVM unit-testable).
 */
object ExpenseParser {
    private val TOTAL_KEYWORDS = listOf(
        "grand total", "net payable", "total amount", "amount due", "payable amount",
        "bill amount", "balance due", "total due", "net total", "total", "payable",
        "subtotal", "کل رقم", "ٹوٹل", "قابل ادا",
    )
    private val ISO_DATE_RE = Regex("""\b(20\d{2})[-/.](\d{1,2})[-/.](\d{1,2})\b""")
    private val DMY_DATE_RE = Regex("""\b(\d{1,2})[-/.](\d{1,2})[-/.](20\d{2})\b""")
    private val CURRENCY_AMOUNT_RE = Regex(
        """(?i)\b(PKR|Rs\.?|USD|EUR|GBP|AED|SAR|INR)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)|([$€£₹])\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""",
    )
    private val PLAIN_AMOUNT_RE = Regex("""(?<![\d.])([0-9]{1,3}(?:,[0-9]{3})+(?:\.[0-9]{1,2})?|[0-9]+(?:\.[0-9]{1,2})?)(?![\d.])""")

    fun parseReceipt(fileName: String, title: String, fallbackDateMs: Long, ocrText: String): ExpenseEntry? {
        if (ocrText.isBlank()) return null
        val lines = ocrText.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.isEmpty()) return null

        val dateIso = detectDateIso(ocrText) ?: SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(fallbackDateMs))
        val monthKey = dateIso.take(7)

        // 1. Prefer lines with total/payable keywords (highest priority keyword first).
        for (keyword in TOTAL_KEYWORDS) {
            val matching = lines.filter { it.lowercase(Locale.ROOT).contains(keyword) }
            for (line in matching.asReversed()) {
                val curMatch = CURRENCY_AMOUNT_RE.findAll(line).lastOrNull()
                if (curMatch != null) {
                    val parsed = extractCurrencyPair(curMatch)
                    if (parsed != null) {
                        return ExpenseEntry(fileName, title, dateIso, monthKey, parsed.first, parsed.second)
                    }
                }
                val num = PLAIN_AMOUNT_RE.findAll(line)
                    .mapNotNull { it.groupValues[1].replace(",", "").toDoubleOrNull() }
                    .filter { it in 0.5..100_000_000.0 && !looksLikeYear(it, line) }
                    .lastOrNull()
                if (num != null) {
                    val cur = detectCurrencyInText(line) ?: detectCurrencyInText(ocrText) ?: "PKR"
                    return ExpenseEntry(fileName, title, dateIso, monthKey, cur, num)
                }
            }
        }

        // 2. Fallback: largest explicit currency-prefixed amount anywhere in the receipt.
        val best = CURRENCY_AMOUNT_RE.findAll(ocrText)
            .mapNotNull { extractCurrencyPair(it) }
            .maxByOrNull { it.second }
            ?: return null
        return ExpenseEntry(fileName, title, dateIso, monthKey, best.first, best.second)
    }

    fun summarizeByCurrency(entries: List<ExpenseEntry>): Map<String, Double> =
        entries.groupBy { it.currency }
            .toSortedMap()
            .mapValues { (_, list) -> list.sumOf { it.amount } }

    fun summarizeByMonth(entries: List<ExpenseEntry>): Map<String, Map<String, Double>> =
        entries.groupBy { it.monthKey }
            .toSortedMap(reverseOrder())
            .mapValues { (_, list) -> summarizeByCurrency(list) }

    fun toCsv(entries: List<ExpenseEntry>): String = buildString {
        append('\uFEFF')
        append("Date,Title,Currency,Amount,File\r\n")
        entries.sortedByDescending { it.dateIso }.forEach { e ->
            append(csvCell(e.dateIso)).append(',')
            append(csvCell(e.title)).append(',')
            append(csvCell(e.currency)).append(',')
            append(String.format(Locale.US, "%.2f", e.amount)).append(',')
            append(csvCell(e.fileName)).append("\r\n")
        }
        val totals = summarizeByCurrency(entries)
        if (totals.isNotEmpty()) {
            append("\r\n")
            totals.forEach { (cur, sum) ->
                append("TOTAL,,").append(csvCell(cur)).append(',')
                append(String.format(Locale.US, "%.2f", sum)).append(",\r\n")
            }
        }
    }

    private fun detectDateIso(text: String): String? {
        ISO_DATE_RE.find(text)?.let { m ->
            val y = m.groupValues[1].toIntOrNull() ?: return@let
            val mo = m.groupValues[2].toIntOrNull() ?: return@let
            val d = m.groupValues[3].toIntOrNull() ?: return@let
            if (mo in 1..12 && d in 1..31) return String.format(Locale.US, "%04d-%02d-%02d", y, mo, d)
        }
        DMY_DATE_RE.find(text)?.let { m ->
            val d = m.groupValues[1].toIntOrNull() ?: return@let
            val mo = m.groupValues[2].toIntOrNull() ?: return@let
            val y = m.groupValues[3].toIntOrNull() ?: return@let
            if (mo in 1..12 && d in 1..31) return String.format(Locale.US, "%04d-%02d-%02d", y, mo, d)
        }
        return null
    }

    private fun extractCurrencyPair(m: MatchResult): Pair<String, Double>? {
        val rawCur = m.groupValues[1].ifEmpty { m.groupValues[3] }
        val rawNum = m.groupValues[2].ifEmpty { m.groupValues[4] }
        val value = rawNum.replace(",", "").toDoubleOrNull() ?: return null
        if (value <= 0.0 || value > 100_000_000.0) return null
        return normalizeCurrency(rawCur) to value
    }

    private fun detectCurrencyInText(text: String): String? {
        val t = text.uppercase(Locale.ROOT)
        return when {
            "PKR" in t || "RS." in t || Regex("""\bRS\b""").containsMatchIn(t) -> "PKR"
            "USD" in t || "$" in text -> "USD"
            "EUR" in t || "€" in text -> "EUR"
            "GBP" in t || "£" in text -> "GBP"
            "AED" in t -> "AED"
            "SAR" in t -> "SAR"
            "INR" in t || "₹" in text -> "INR"
            else -> null
        }
    }

    private fun normalizeCurrency(raw: String): String = when (raw.uppercase(Locale.ROOT).trimEnd('.')) {
        "RS", "PKR" -> "PKR"
        "$", "USD" -> "USD"
        "€", "EUR" -> "EUR"
        "£", "GBP" -> "GBP"
        "AED" -> "AED"
        "SAR" -> "SAR"
        "₹", "INR" -> "INR"
        else -> "PKR"
    }

    private fun looksLikeYear(v: Double, line: String): Boolean =
        v in 2015.0..2035.0 && v % 1.0 == 0.0 && (line.contains('/') || line.contains('-'))

    private fun csvCell(v: String): String =
        if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + v.replace("\"", "\"\"") + "\"" else v
}
