package app.uprint.core

/**
 * Camera-document clean-up ("paper photo"): a phone photo of a sheet of paper has a dim, uneven
 * grey background (shadows, room light). Printed as 1-bit black/white that background turns into
 * thousands of black dots - a dark, dirty print that wastes most of the toner. This estimates the
 * paper brightness locally, divides it out and pushes the paper to white while ink stays black.
 *
 * Pure Kotlin over an 8-bit grey page buffer; used by the print rasteriser before dithering.
 */
object DocumentPhoto {
    /** Pixels at or above this are pure paper white, as in a clean digital page. */
    private const val PAPER_WHITE = 245
    /** A clean digital page has most of its content box pure white; a paper photo almost none. */
    private const val NEAR_WHITE_MAX_PERCENT = 30
    private const val MIN_MEDIAN = 85
    private const val MAX_MEDIAN = 240
    /** At least half the pixels must be bright enough to be paper or ink. */
    private const val BRIGHT_MIN_PERCENT = 50

    /**
     * True when the content box `[left,right) x [top,bottom)` looks like a dimly lit paper photo:
     * no large pure-white areas, a mid-bright grey median and most pixels bright enough to be paper
     * or ink. Clean digital pages (lots of pure white) and dark screenshots stay false.
     */
    fun isPaperPhoto(gray: ByteArray, w: Int, h: Int, left: Int, top: Int, right: Int, bottom: Int): Boolean {
        if (w <= 0 || h <= 0 || gray.size < w * h) return false
        val bw = right - left
        val bh = bottom - top
        if (bw < 24 || bh < 24) return false
        // A tiny inset (stamp/logo) is not a photographed page.
        if (bw.toLong() * bh * 100 < w.toLong() * h * 2) return false
        val hist = IntArray(256)
        var total = 0L
        for (y in top until bottom) {
            var i = y * w + left
            for (x in 0 until bw) hist[gray[i++].toInt() and 0xFF]++
            total += bw
        }
        if (total <= 0) return false
        var nearWhite = 0L
        for (v in PAPER_WHITE..255) nearWhite += hist[v]
        if (nearWhite * 100 > total * NEAR_WHITE_MAX_PERCENT) return false
        var acc = 0L
        var median = 255
        val half = total / 2
        for (v in 0..255) {
            acc += hist[v]
            if (acc > half) { median = v; break }
        }
        if (median < MIN_MEDIAN || median > MAX_MEDIAN) return false
        var bright = 0L
        for (v in 80..255) bright += hist[v]
        return bright * 100 >= total * BRIGHT_MIN_PERCENT
    }

    /**
     * Whitens the paper and darkens/sharpen ink inside `[left,right) x [top,bottom)` in place,
     * removing uneven lighting and shadows. Pixels outside the box are left untouched.
     * Uses the same shadow-removal + text-enhancement core as Magic Color ([DocumentCleaner])
     * so heavily shadowed photos do not leave grey blotches or fade faint ink.
     */
    fun clean(gray: ByteArray, w: Int, h: Int, left: Int, top: Int, right: Int, bottom: Int) {
        // Auto mode: picks the stronger faded-ink tone when faint old text is detected.
        DocumentCleaner.cleanGrayInPlace(gray, w, h, left, top, right, bottom, auto = true)
    }
}
