package app.uprint.core

/** Converts 8-bit gray (0=black,255=white) bands to 1-bit pages. Band-wise so callers can cap memory. */
object Dither {
    enum class Mode { THRESHOLD, ORDERED, ERROR_DIFFUSION }

    private val BAYER8 = intArrayOf(
        0, 32, 8, 40, 2, 34, 10, 42, 48, 16, 56, 24, 50, 18, 58, 26,
        12, 44, 4, 36, 14, 46, 6, 38, 60, 28, 52, 20, 62, 30, 54, 22,
        3, 35, 11, 43, 1, 33, 9, 41, 51, 19, 59, 27, 49, 17, 57, 25,
        15, 47, 7, 39, 13, 45, 5, 37, 63, 31, 55, 23, 61, 29, 53, 21,
    )

    /**
     * Writes [bandH] rows of [gray] (stride = [w]) into [dst] starting at global row [yStart].
     * [Mode.ERROR_DIFFUSION] needs the state of [ErrorDiffusion] instead (its error crosses bands).
     */
    fun band(gray: ByteArray, w: Int, bandH: Int, yStart: Int, dst: Mono1Page, mode: Mode, threshold: Int = 160) {
        require(mode != Mode.ERROR_DIFFUSION) { "Use ErrorDiffusion for error diffusion" }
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

    /**
     * Floyd-Steinberg error diffusion for one page, band by band: every pixel's rounding error is spread to its
     * neighbours, so photos, ID cards and grey patterns keep their tones instead of turning into a dot grid
     * (ordered) or a black blob (threshold). The error of the last row is carried into the next band, so band
     * edges have no seam.
     */
    class ErrorDiffusion {
        /** Error of the first row of the next band. */
        private var carry: IntArray? = null

        /** Writes [bandH] rows of [gray] (stride = [w]) into [dst] starting at global row [yStart]. */
        fun band(gray: ByteArray, w: Int, bandH: Int, yStart: Int, dst: Mono1Page) {
            if (w <= 0) return
            val rb = dst.rowBytes
            var err = carry?.copyOf(w) ?: IntArray(w)
            var next = IntArray(w)
            for (r in 0 until bandH) {
                val y = yStart + r
                if (y >= dst.heightPx) break
                java.util.Arrays.fill(next, 0)
                val rowOff = y * rb
                val row = r * w
                val moreRows = y + 1 < dst.heightPx
                for (x in 0 until w) {
                    val v = ((gray[row + x].toInt() and 0xFF) + err[x]).coerceIn(0, 255)
                    val black = v < 128
                    if (black) dst.data[rowOff + (x shr 3)] = (dst.data[rowOff + (x shr 3)].toInt() or (0x80 shr (x and 7))).toByte()
                    val e = v - if (black) 0 else 255
                    if (x + 1 < w) err[x + 1] += e * 7 / 16
                    if (moreRows) {
                        if (x > 0) next[x - 1] += e * 3 / 16
                        next[x] += e * 5 / 16
                        if (x + 1 < w) next[x + 1] += e / 16
                    }
                }
                val t = err; err = next; next = t
            }
            carry = err
        }
    }
}
