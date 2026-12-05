package app.uprint.core

/** Adapters may supply the full PDF or a compact PDF containing just requested pages. */
fun selectPages(source: PageSource, ranges: List<IntRange>?, originalCount: Int): PageSource {
    if (ranges.isNullOrEmpty() || ranges.any { it.first == 0 && it.last == Int.MAX_VALUE }) return source
    require(ranges.all { it.first >= 0 && it.last >= it.first }) { "Invalid page ranges" }
    if (originalCount <= 0) throw PrintException(ErrorKind.BAD_INPUT, "Cannot safely map page ranges without original page count")
    val indices = (0 until originalCount).filter { page -> ranges.any { page in it } }
    require(indices.isNotEmpty()) { "No requested pages" }
    if (source.pageCount == indices.size && source.pageCount != originalCount) return source
    require(source.pageCount == originalCount) { "PDF page count does not match requested ranges" }
    return object : PageSource {
        override val pageCount = indices.size
        override fun page(index: Int) = source.page(indices[index])
        override fun page(index: Int, cancel: CancellationToken) = source.page(indices[index], cancel)
        override val supportsColor get() = source.supportsColor
        override fun rgbPage(index: Int, dpi: Int, cancel: CancellationToken) = source.rgbPage(indices[index], dpi, cancel)
    }
}
