package app.uprint.core

/** Converts 8-bit gray (0=black,255=white) bands to 1-bit pages. Band-wise so callers can cap memory. */
object Dither {
    enum class Mode { THRESHOLD, ORDERED }

    private val BAYER8 = intArrayOf(
        0, 32, 8, 40, 2, 34, 10, 42, 48, 16, 56, 24, 50, 18, 58, 26,
        12, 44, 4, 36, 14, 46, 6, 38, 60, 28, 52, 20, 62, 30, 54, 22,
        3, 35, 11, 43, 1, 33, 9, 41, 51, 19, 59, 27, 49, 17, 57, 25,
        15, 47, 7, 39, 13, 45, 5, 37, 63, 31, 55, 23, 61, 29, 53, 21,
    )

    /** Writes [bandH] rows of [gray] (stride = [w]) into [dst] starting at global row [yStart]. */
    fun band(gray: ByteArray, w: Int, bandH: Int, yStart: Int, dst: Mono1Page, mode: Mode, threshold: Int = 160) {
        val rb = dst.rowBytes
        for (r in 0 until bandH) {
            val y = yStart + r
            if (y >= dst.heightPx) break
            val rowOff = y * rb
            for (x in 0 until w) {
                val g = gray[r * w + x].toInt() and 0xFF
                val t = if (mode == Mode.THRESHOLD) threshold else ((BAYER8[(y and 7) * 8 + (x and 7)] * 4) + 2).coerceIn(1, 254)
                if (g < t) dst.data[rowOff + (x shr 3)] = (dst.data[rowOff + (x shr 3)].toInt() or (0x80 shr (x and 7))).toByte()
            }
        }
    }
}
