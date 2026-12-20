package app.uprint.android

/** The two page-index lists for a split after [atPage], or null when the point is invalid. */
internal fun splitIndexes(pageCount: Int, atPage: Int): Pair<List<Int>, List<Int>>? {
    if (pageCount < 2 || atPage !in 1 until pageCount) return null
    return (0 until atPage).toList() to (atPage until pageCount).toList()
}
