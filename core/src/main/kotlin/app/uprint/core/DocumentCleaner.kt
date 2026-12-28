package app.uprint.core

import kotlin.math.pow

/**
 * Pure-Kotlin, on-device document clean-up for photographed paper (CamScanner "Magic Color" style):
 * removes uneven lighting/shadows, turns tinted/grey paper into exact #FFFFFF, keeps ink black and
 * strengthens/sharpen faint text, while preserving strongly coloured stamps, signatures, printed
 * red/blue lines and highlighters in their original colour.
 *
 * Works on an ARGB pixel array, so it runs on the JVM in unit tests and on Android without any
 * native library (keeping the APK small). A clearly colourful normal photo is left untouched.
 */
object DocumentCleaner {
    /** Average HSV saturation (0..255) above this is a normal colour photo, not a document. */
    private const val COLOUR_PHOTO_SATURATION = 65.0
    /** Per-pixel HSV saturation above this is coloured ink/stamp to keep unchanged. */
    private const val COLOUR_INK_SATURATION = 80

    /** Per-block percentile that represents local paper (ignores text strokes). */
    private const val BLOCK_PAPER_PERCENTILE = 60
    /**
     * Whole-image paper brightness anchor for blocks that are entirely dark ink. Deliberately low:
     * a heavily shadowed corner of real paper can be ~30% of the brightest paper, and clamping it
     * higher leaves grey blotches. Large solid dark areas still stay dark because their ratio to
     * this floor is low.
     */
    private const val PAPER_FLOOR_FACTOR = 0.35f
    private const val PAPER_FLOOR_MIN = 40f

    /** Range of the edge-preserving 3x3 bilateral filter on the normalised brightness (0..1). */
    private const val BILATERAL_RANGE = 0.25f

    /** Normalised darkness below this is paper texture/noise and becomes pure white. */
    private const val NOISE_FLOOR = 0.15f
    /** Normalised darkness at or above this becomes pure black ink. */
    private const val INK_FULL = 0.50f
    /** Gamma < 1 darkens faint/mid-tone ink (pencil, ballpoint) more than strong ink. */
    private const val INK_GAMMA = 0.50
    /** Unsharp-mask strength: strengthens and crisps text edges after tone mapping. */
    private const val SHARPEN_STRENGTH = 1.2f
    /** Stronger unsharp pass chosen automatically when the source photo looks soft/blurry. */
    private const val SHARPEN_STRENGTH_SOFT = 1.75f

    /** Normalised brightness limits used to tell strong ink, very faint ink and paper apart. */
    private const val STRONG_INK_MAX = 190
    private const val FAINT_INK_MIN = 205
    private const val FAINT_INK_MAX = 242

    /**
     * "Faded ink" mode: a lower noise floor and gentler full-ink point so very old or very faint
     * pencil/ballpoint marks (only ~10-20% darker than paper) become clearly readable. The
     * bilateral denoise keeps paper grain smooth enough for the lower floor.
     */
    private const val NOISE_FLOOR_FADED = 0.07f
    private const val INK_FULL_FADED = 0.36f
    private const val INK_GAMMA_FADED = 0.42
    private const val SHARPEN_STRENGTH_FADED = 1.5f

    /** Lookup table: normalised brightness byte (0..255) -> tone-mapped grey (0..255). */
    private val TONE = toneTable(NOISE_FLOOR, INK_FULL, INK_GAMMA)
    private val TONE_FADED = toneTable(NOISE_FLOOR_FADED, INK_FULL_FADED, INK_GAMMA_FADED)

    private fun toneTable(noiseFloor: Float, inkFull: Float, gamma: Double): IntArray = IntArray(256) { q ->
        val d = 1f - q / 255f
        if (d <= 0f) {
            255
        } else {
            val u = ((d - noiseFloor) / (inkFull - noiseFloor)).coerceIn(0f, 1f)
            (255f * (1f - u.toDouble().pow(gamma).toFloat()) + 0.5f).toInt().coerceIn(0, 255)
        }
    }

    /**
     * Cleans [argb] (width x height, ARGB_8888 pixels) in place, keeping natural photos untouched.
     *
     * @return true when the image was treated as a document and cleaned, false when it looks like a
     * colourful photo (or the input is invalid) and [argb] was left untouched.
     */
    fun cleanInPlace(argb: IntArray, w: Int, h: Int): Boolean = clean(argb, w, h, faded = false, auto = false)

    /**
     * Like [cleanInPlace] but with stronger recovery for old, faint pencil/ballpoint text
     * ("Faded ink"). Use when normal Magic Color still leaves writing pale; paper noise may
     * darken slightly more than in normal mode.
     */
    fun recoverFadedInPlace(argb: IntArray, w: Int, h: Int): Boolean = clean(argb, w, h, faded = true, auto = false)

    /**
     * Fully automatic clean-up used after scanning/importing and before printing: picks normal
     * Magic Color for an average page, switches to the stronger faded-ink tone automatically when
     * the page really contains faint isolated marks (old pencil/ballpoint/date), and sharpens a
     * little harder when the photo is soft/blurry. Colourful photos are still left untouched.
     */
    fun autoCleanInPlace(argb: IntArray, w: Int, h: Int): Boolean = clean(argb, w, h, faded = false, auto = true)

    /**
     * Quick check using the same rule as [cleanInPlace]: true when the image looks like a
     * document/paper photo rather than a clearly colourful normal photo (which is left untouched).
     */
    fun looksLikeDocument(argb: IntArray, w: Int, h: Int): Boolean {
        if (w <= 0 || h <= 0 || argb.size < w * h) return false
        val n = w * h
        var satSum = 0L
        var highSat = 0
        for (i in 0 until n) {
            val p = argb[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val mx = if (r > g) (if (r > b) r else b) else (if (g > b) g else b)
            val mn = if (r < g) (if (r < b) r else b) else (if (g < b) g else b)
            if (mx > 0) {
                val sat = ((mx - mn) * 255L) / mx
                satSum += sat
                if (sat > COLOUR_INK_SATURATION) highSat++
            }
        }
        return !(satSum.toDouble() / n > COLOUR_PHOTO_SATURATION && highSat * 4 > n)
    }

    private fun clean(argb: IntArray, w: Int, h: Int, faded: Boolean, auto: Boolean): Boolean {
        if (w <= 0 || h <= 0 || argb.size < w * h) return false
        val n = w * h
        // Two byte planes keep peak memory low even for 12 MP camera photos: `lum` first holds
        // luminance and scratch, `plane` ends up holding the final cleaned grey image.
        val lum = ByteArray(n)
        var satSum = 0L
        var highSat = 0
        for (i in 0 until n) {
            val p = argb[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            lum[i] = ((r * 299 + g * 587 + b * 114) / 1000).toByte()
            val mx = if (r > g) (if (r > b) r else b) else (if (g > b) g else b)
            val mn = if (r < g) (if (r < b) r else b) else (if (g < b) g else b)
            if (mx > 0) {
                val sat = ((mx - mn) * 255L) / mx
                satSum += sat
                if (sat > COLOUR_INK_SATURATION) highSat++
            }
        }
        // A colourful photo is mostly strongly saturated; tinted paper with a stamp/highlighter has
        // many moderately tinted pixels but only a small strongly coloured ink area.
        if (satSum.toDouble() / n > COLOUR_PHOTO_SATURATION && highSat * 4 > n) return false

        val plane = ByteArray(n)
        cleanGreyCore(lum, plane, w, h, faded, auto) { x, y ->
            val p = argb[y * w + x]
            (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
        }

        // Coloured pixels (stamps, printed red/blue lines, highlighter) stay exactly as they were.
        for (i in 0 until n) {
            val original = argb[i]
            val r = (original shr 16) and 0xFF
            val g = (original shr 8) and 0xFF
            val b = original and 0xFF
            val mx = if (r > g) (if (r > b) r else b) else (if (g > b) g else b)
            val mn = if (r < g) (if (r < b) r else b) else (if (g < b) g else b)
            val sat = if (mx > 0) ((mx - mn) * 255) / mx else 0
            if (sat > COLOUR_INK_SATURATION) continue
            val v = plane[i].toInt() and 0xFF
            argb[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        return true
    }

    /**
     * Grey-page version used by the print rasteriser's paper-photo clean-up: whitens paper,
     * darkens and sharpens text inside `[left,right) x [top,bottom)` of [gray] (0 = black,
     * 255 = white) in place. Pixels outside the box are left untouched.
     */
    fun cleanGrayInPlace(gray: ByteArray, w: Int, h: Int, left: Int, top: Int, right: Int, bottom: Int, auto: Boolean = false) {
        if (w <= 0 || h <= 0 || gray.size < w * h) return
        val l = left.coerceIn(0, w)
        val t = top.coerceIn(0, h)
        val r = right.coerceIn(0, w)
        val b = bottom.coerceIn(0, h)
        val bw = r - l
        val bh = b - t
        if (bw <= 0 || bh <= 0) return
        val lum = ByteArray(bw * bh)
        val plane = ByteArray(bw * bh)
        for (y in 0 until bh) {
            val src = (t + y) * w + l
            val dst = y * bw
            System.arraycopy(gray, src, lum, dst, bw)
        }
        cleanGreyCore(lum, plane, bw, bh, faded = false, auto = auto) { x, y ->
            gray[(t + y) * w + (l + x)].toInt() and 0xFF
        }
        for (y in 0 until bh) {
            val dst = (t + y) * w + l
            val src = y * bw
            System.arraycopy(plane, src, gray, dst, bw)
        }
    }

    /**
     * Core cleaner on a grey image: [lum] holds input luminance on entry (and is reused as scratch),
     * [plane] receives the final cleaned, sharpened grey image. 0 = black ink, 255 = white paper.
     */
    private fun cleanGreyCore(
        lum: ByteArray,
        plane: ByteArray,
        w: Int,
        h: Int,
        faded: Boolean,
        auto: Boolean = false,
        rawAt: ((Int, Int) -> Int)? = null,
    ) {
        val n = w * h

        // --- 1. Smooth local paper-brightness map (block grid) -------------------------------
        val block = chooseBlock(w, h)
        val gw = (w + block - 1) / block
        val gh = (h + block - 1) / block
        val raw = FloatArray(gw * gh)
        val hist = IntArray(256)
        for (gy in 0 until gh) {
            val y0 = gy * block
            val y1 = minOf(h, y0 + block)
            for (gx in 0 until gw) {
                val x0 = gx * block
                val x1 = minOf(w, x0 + block)
                hist.fill(0)
                var count = 0
                for (y in y0 until y1) {
                    var i = y * w + x0
                    for (x in x0 until x1) {
                        hist[lum[i++].toInt() and 0xFF]++
                        count++
                    }
                }
                raw[gy * gw + gx] = percentile(hist, count, BLOCK_PAPER_PERCENTILE).toFloat()
            }
        }
        // Whole-image paper anchor for blocks lying completely inside a large dark area.
        val all = IntArray(256)
        for (v in lum) all[v.toInt() and 0xFF]++
        val floor = maxOf(PAPER_FLOOR_MIN, percentile(all, n, 85) * PAPER_FLOOR_FACTOR)

        // Dilation one block: blocks covered mostly by thick ink borrow paper brightness from a
        // neighbour, so bold headings are not mistaken for shadowed paper and bleached.
        val dilated = FloatArray(gw * gh)
        for (gy in 0 until gh) {
            val y0 = maxOf(0, gy - 1)
            val y1 = minOf(gh - 1, gy + 1)
            for (gx in 0 until gw) {
                val x0 = maxOf(0, gx - 1)
                val x1 = minOf(gw - 1, gx + 1)
                var m = 0f
                for (yy in y0..y1) {
                    val row = yy * gw
                    for (xx in x0..x1) {
                        val v = raw[row + xx]
                        if (v > m) m = v
                    }
                }
                dilated[gy * gw + gx] = maxOf(m, floor)
            }
        }
        // Two 3x3 box passes smooth the grid so shadow gradients never show block edges.
        var src = dilated
        var dst = FloatArray(gw * gh)
        repeat(2) {
            for (gy in 0 until gh) {
                val y0 = maxOf(0, gy - 1)
                val y1 = minOf(gh - 1, gy + 1)
                for (gx in 0 until gw) {
                    val x0 = maxOf(0, gx - 1)
                    val x1 = minOf(gw - 1, gx + 1)
                    var sum = 0f
                    var cnt = 0
                    for (yy in y0..y1) {
                        val row = yy * gw
                        for (xx in x0..x1) {
                            sum += src[row + xx]
                            cnt++
                        }
                    }
                    dst[gy * gw + gx] = sum / cnt
                }
            }
            val t = src; src = dst; dst = t
        }
        val grid = src

        // --- 2. Normalise every pixel by its local paper brightness --------------------------
        val ix0 = IntArray(w)
        val ix1 = IntArray(w)
        val fx = FloatArray(w)
        for (x in 0 until w) {
            val g = ((x - (block - 1) * 0.5f) / block).coerceIn(0f, (gw - 1).toFloat())
            val i = g.toInt().coerceAtMost(gw - 1)
            ix0[x] = i
            ix1[x] = minOf(i + 1, gw - 1)
            fx[x] = g - i
        }
        for (y in 0 until h) {
            val gyf = ((y - (block - 1) * 0.5f) / block).coerceIn(0f, (gh - 1).toFloat())
            val gy0 = gyf.toInt().coerceAtMost(gh - 1)
            val gy1 = minOf(gy0 + 1, gh - 1)
            val wy = gyf - gy0
            val rowA = gy0 * gw
            val rowB = gy1 * gw
            val base = y * w
            for (x in 0 until w) {
                val a = grid[rowA + ix0[x]] * (1f - fx[x]) + grid[rowA + ix1[x]] * fx[x]
                val b = grid[rowB + ix0[x]] * (1f - fx[x]) + grid[rowB + ix1[x]] * fx[x]
                val bg = maxOf(1f, a * (1f - wy) + b * wy)
                val ratio = (lum[base + x].toInt() and 0xFF) / bg
                plane[base + x] = (ratio * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
            }
        }

        // --- 3. Edge-preserving denoise of the normalised brightness ------------------------
        // Deeply shadowed paper has visible sensor/JPEG noise; averaging only neighbours with a
        // similar value cleans paper grain without blurring ink edges. Output goes into `lum`.
        val range = (BILATERAL_RANGE * 255f).toInt().coerceAtLeast(1)
        for (y in 0 until h) {
            val ym = maxOf(0, y - 1)
            val yp = minOf(h - 1, y + 1)
            val rowC = y * w
            val rowM = ym * w
            val rowP = yp * w
            for (x in 0 until w) {
                val xm = maxOf(0, x - 1)
                val xp = minOf(w - 1, x + 1)
                val c = plane[rowC + x].toInt() and 0xFF
                var num = 0
                var den = 0
                // 3x3 neighbourhood; centre gets double weight.
                for (dy in 0..2) {
                    val row = when (dy) { 0 -> rowM; 1 -> rowC; else -> rowP }
                    for (dx in 0..2) {
                        val col = when (dx) { 0 -> xm; 1 -> x; else -> xp }
                        val nb = plane[row + col].toInt() and 0xFF
                        val diff = if (nb > c) nb - c else c - nb
                        val w0 = (range - diff).coerceAtLeast(0)
                        if (w0 == 0) continue
                        val wt = if (dy == 1 && dx == 1) w0 * 2 else w0
                        num += wt * nb
                        den += wt
                    }
                }
                lum[rowC + x] = ((num + den / 2) / den).coerceIn(0, 255).toByte()
            }
        }

        // --- 4. Tone curve: paper -> pure white, strong ink -> black, faint ink -> dark -----
        // Automatic mode finds genuine thin faint strokes (old pencil/ballpoint/date) and gives
        // ONLY those pixels the stronger faded-ink tone; the rest of the page stays on the
        // normal tone so shadows and paper grain still come out pure white. If too few faint
        // pixels are found the mask is null and the result matches normal Magic Color exactly.
        val faintMask = if (auto && !faded && rawAt != null) findFaintInkMask(lum, w, h, rawAt) else null
        val autoFaded = faintMask != null
        for (i in 0 until n) {
            val q = lum[i].toInt() and 0xFF
            val masked = faintMask != null &&
                ((faintMask[i ushr 6] ushr (i and 63)) and 1L) != 0L
            plane[i] = (if (faded || masked) TONE_FADED else TONE)[q].toByte()
        }
        // Soft/blurry photos get a slightly stronger unsharp pass; crisp scans stay gentle.
        val autoSoft = auto && !faded && isSoftOutput(plane, w, h)

        // --- 5. Unsharp mask on the tone-mapped grey image ----------------------------------
        // Horizontal pass of a 5-tap Gaussian (1 4 6 4 1)/16 into `lum` (reused buffer).
        for (y in 0 until h) {
            val base = y * w
            for (x in 0 until w) {
                val xm2 = if (x >= 2) x - 2 else 0
                val xm1 = if (x >= 1) x - 1 else 0
                val xp1 = if (x + 1 < w) x + 1 else w - 1
                val xp2 = if (x + 2 < w) x + 2 else w - 1
                val sum = (plane[base + xm2].toInt() and 0xFF) +
                    4 * (plane[base + xm1].toInt() and 0xFF) +
                    6 * (plane[base + x].toInt() and 0xFF) +
                    4 * (plane[base + xp1].toInt() and 0xFF) +
                    (plane[base + xp2].toInt() and 0xFF)
                lum[base + x] = ((sum + 8) / 16).toByte()
            }
        }
        // Vertical pass + sharpen, written back into `plane`.
        for (y in 0 until h) {
            val ym2 = (if (y >= 2) y - 2 else 0) * w
            val ym1 = (if (y >= 1) y - 1 else 0) * w
            val row = y * w
            val yp1 = (if (y + 1 < h) y + 1 else h - 1) * w
            val yp2 = (if (y + 2 < h) y + 2 else h - 1) * w
            for (x in 0 until w) {
                val i = row + x
                val hSum = (lum[ym2 + x].toInt() and 0xFF) +
                    4 * (lum[ym1 + x].toInt() and 0xFF) +
                    6 * (lum[i].toInt() and 0xFF) +
                    4 * (lum[yp1 + x].toInt() and 0xFF) +
                    (lum[yp2 + x].toInt() and 0xFF)
                val blur = hSum / 16f
                val v = plane[i].toInt() and 0xFF
                val strength = when {
                    faded -> SHARPEN_STRENGTH_FADED
                    autoSoft -> SHARPEN_STRENGTH_SOFT
                    autoFaded -> SHARPEN_STRENGTH_FADED
                    else -> SHARPEN_STRENGTH
                }
                val sharp = (v + strength * (v - blur) + 0.5f).toInt().coerceIn(0, 255)
                plane[i] = sharp.toByte()
            }
        }
    }

    /**
     * Finds thin, isolated faint strokes (old pencil/ballpoint/date, about 5-20% darker than
     * paper) and returns a bitset of the pixels to strengthen with the faded tone. Requires a
     * meaningful number of strokes on the page, clean paper on both sides in the normalised
     * plane AND genuine darker-than-paper contrast in the raw photo (which rejects smudges,
     * shadows and block-normalisation edge artefacts), and ignores marks next to bold/typed ink
     * (anti-aliasing / JPEG ringing). Returns null when the page has no real faded ink.
     */
    private fun findFaintInkMask(
        lum: ByteArray,
        w: Int,
        h: Int,
        rawAt: (Int, Int) -> Int,
    ): LongArray? {
        val n = w * h
        // Require a meaningful amount of genuine thin faint strokes: a few corner/edge pixels
        // of a smudge or shadow must not trigger the faded treatment.
        val minCount = maxOf(64, minOf(n / 1000, 8000))
        val seeds = LongArray((n + 63) ushr 6)
        var count = 0
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val i = row + x
                val v = lum[i].toInt() and 0xFF
                if (v < FAINT_INK_MIN || v > FAINT_INK_MAX) continue
                // Connected faint pixels only: rejects single-pixel sensor grain.
                if (!hasFaintNeighbour(lum, w, h, x, y)) continue
                if (!isThinFaintStroke(lum, w, h, x, y, rawAt(x, y), rawAt)) continue
                if (hasStrongNearby(lum, w, h, x, y)) continue
                seeds[i ushr 6] = seeds[i ushr 6] or (1L shl (i and 63))
                count++
            }
        }
        if (count < minCount) return null
        // One dilation step captures the anti-aliased edge rows of each faint stroke.
        val mask = seeds.copyOf()
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val i = row + x
                if (((seeds[i ushr 6] ushr (i and 63)) and 1L) != 0L) continue
                val v = lum[i].toInt() and 0xFF
                if (v < FAINT_INK_MIN || v > FAINT_INK_MAX) continue
                var near = false
                loop@ for (yy in maxOf(0, y - 1)..minOf(h - 1, y + 1)) {
                    val r = yy * w
                    for (xx in maxOf(0, x - 1)..minOf(w - 1, x + 1)) {
                        if (xx == x && yy == y) continue
                        val j = r + xx
                        if (((seeds[j ushr 6] ushr (j and 63)) and 1L) != 0L) { near = true; break@loop }
                    }
                }
                if (near) mask[i ushr 6] = mask[i ushr 6] or (1L shl (i and 63))
            }
        }
        return mask
    }

    private fun hasFaintNeighbour(lum: ByteArray, w: Int, h: Int, x: Int, y: Int): Boolean {
        val y0 = maxOf(0, y - 1)
        val y1 = minOf(h - 1, y + 1)
        val x0 = maxOf(0, x - 1)
        val x1 = minOf(w - 1, x + 1)
        for (yy in y0..y1) {
            val r = yy * w
            for (xx in x0..x1) {
                if (yy == y && xx == x) continue
                val nv = lum[r + xx].toInt() and 0xFF
                if (nv in FAINT_INK_MIN..FAINT_INK_MAX) return true
            }
        }
        return false
    }

    private fun hasStrongNearby(lum: ByteArray, w: Int, h: Int, x: Int, y: Int): Boolean {
        val y0 = maxOf(0, y - 4)
        val y1 = minOf(h - 1, y + 4)
        val x0 = maxOf(0, x - 4)
        val x1 = minOf(w - 1, x + 4)
        for (yy in y0..y1) {
            val r = yy * w
            for (xx in x0..x1) {
                if ((lum[r + xx].toInt() and 0xFF) < STRONG_INK_MAX) return true
            }
        }
        return false
    }

    /**
     * A thin faint stroke has clean paper (normalised >= 244) within 3 pixels on both sides
     * along one axis AND that paper is also brighter than the raw pixel in the original photo
     * (a real pencil line is a local dip; a smudge boundary or grid edge is not).
     */
    private fun isThinFaintStroke(
        lum: ByteArray,
        w: Int,
        h: Int,
        x: Int,
        y: Int,
        rawCenter: Int,
        rawAt: (Int, Int) -> Int,
    ): Boolean {
        fun normPaper(xx: Int, yy: Int): Boolean =
            xx >= 0 && yy >= 0 && xx < w && yy < h && (lum[yy * w + xx].toInt() and 0xFF) >= 244
        fun normFaint(xx: Int, yy: Int): Boolean {
            if (xx < 0 || yy < 0 || xx >= w || yy >= h) return false
            val v = lum[yy * w + xx].toInt() and 0xFF
            return v in FAINT_INK_MIN..FAINT_INK_MAX
        }
        fun rawPaper(xx: Int, yy: Int): Boolean =
            xx >= 0 && yy >= 0 && xx < w && yy < h && rawAt(xx, yy) >= rawCenter + 4
        // (dx,dy) is the direction across the stroke; (sx,sy) is along it. A real pen stroke
        // continues for several pixels along (sx,sy); a corner/edge artefact does not.
        fun axis(dx: Int, dy: Int, sx: Int, sy: Int): Boolean {
            var normA = false
            var normB = false
            var rawA = false
            var rawB = false
            for (d in 1..3) {
                val ax = x - d * dx
                val ay = y - d * dy
                val bx = x + d * dx
                val by = y + d * dy
                if (normPaper(ax, ay)) normA = true
                if (normPaper(bx, by)) normB = true
                if (rawPaper(ax, ay)) rawA = true
                if (rawPaper(bx, by)) rawB = true
            }
            if (!(normA && normB && rawA && rawB)) return false
            for (d in 2..4) {
                if (normFaint(x + d * sx, y + d * sy) || normFaint(x - d * sx, y - d * sy)) return true
            }
            return false
        }
        return axis(0, 1, 1, 0) || axis(1, 0, 0, 1) || axis(1, 1, 1, -1) || axis(1, -1, 1, 1)
    }

    /**
     * True when the tone-mapped page has mostly soft/graded ink transitions (blurry photo)
     * rather than crisp black/white edges. Sampled lightly so it costs almost nothing.
     */
    private fun isSoftOutput(plane: ByteArray, w: Int, h: Int): Boolean {
        if (w < 24 || h < 24) return false
        val step = maxOf(1, maxOf(w, h) / 700)
        var sum = 0L
        var cnt = 0
        var y = 1
        while (y < h) {
            val row = y * w
            var x = 1
            while (x < w) {
                val a = plane[row + x].toInt() and 0xFF
                val b = plane[row + x - 1].toInt() and 0xFF
                val lo = minOf(a, b)
                val hi = maxOf(a, b)
                // Only transitions touching ink; skip solid white paper and solid ink interiors.
                if (lo < 235 && hi > 20) {
                    sum += hi - lo
                    cnt++
                }
                x += step
            }
            y += step
        }
        if (cnt < 24) return false
        return sum.toDouble() / cnt < 78.0
    }

    /**
     * Detects only a real paper sheet resting on a contrasting background (Stage A of [autoCrop]).
     * Returns `[tlX, tlY, trX, trY, brX, brY, blX, blY]` normalised 0..1, or null when no contrasting
     * page boundary is found. Used for automatic perspective straightening of imported photos.
     */
    fun detectPaperQuad(argb: IntArray, w: Int, h: Int): FloatArray? {
        if (w <= 0 || h <= 0 || argb.size < w * h) return null
        return detectPageQuad(argb, w, h)
    }

    /**
     * Finds the bounding box of the document inside [argb] for an "Auto crop" action.
     * Stage A detects a paper sheet resting on a contrasting table/desk background (and returns its
     * tight bounding box with a small safety pad). Stage B falls back to a noise-resistant content
     * margin crop for white scanned pages with empty margins or dark content blocks.
     * Returns `[left, top, right, bottom]` (exclusive right/bottom) or null when blank/full-frame.
     */
    fun autoCrop(argb: IntArray, w: Int, h: Int): IntArray? {
        if (w <= 0 || h <= 0 || argb.size < w * h) return null
        detectPageQuad(argb, w, h)?.let { q ->
            val minX = minOf(q[0], q[2], q[4], q[6])
            val maxX = maxOf(q[0], q[2], q[4], q[6])
            val minY = minOf(q[1], q[3], q[5], q[7])
            val maxY = maxOf(q[1], q[3], q[5], q[7])
            val pad = maxOf(4, minOf(w, h) / 100)
            val l = (minX * w - pad).toInt().coerceIn(0, w - 1)
            val t = (minY * h - pad).toInt().coerceIn(0, h - 1)
            val r = (maxX * w + pad).toInt().coerceIn(l + 1, w)
            val b = (maxY * h + pad).toInt().coerceIn(t + 1, h)
            if (l == 0 && t == 0 && r == w && b == h) return null
            if (r - l < w / 10 && b - t < h / 10) return null
            return intArrayOf(l, t, r, b)
        }
        return autoCropContent(argb, w, h)
    }

    /**
     * Detects the 4 document corners as `[tlX, tlY, trX, trY, brX, brY, blX, blY]` normalized in
     * `0f..1f`. Uses Stage A (paper-on-background segmentation + edge line fitting) for angled
     * camera photos, falling back to Stage B (content-margin rectangle) on plain white pages.
     */
    fun detectQuad(argb: IntArray, w: Int, h: Int): FloatArray? {
        if (w <= 0 || h <= 0 || argb.size < w * h) return null
        detectPageQuad(argb, w, h)?.let { return it }
        val box = autoCropContent(argb, w, h) ?: return null
        val l = box[0].toFloat() / w
        val t = box[1].toFloat() / h
        val r = box[2].toFloat() / w
        val b = box[3].toFloat() / h
        return floatArrayOf(l, t, r, t, r, b, l, b)
    }

    /**
     * Stage A: finds a paper sheet resting on a contrasting background (dark/wooden/coloured desk).
     * Downscales to <= 200 px max side so it runs in a few milliseconds on any phone.
     */
    private fun detectPageQuad(argb: IntArray, w: Int, h: Int): FloatArray? {
        val maxSide = maxOf(w, h)
        val scale = if (maxSide > 200) 200f / maxSide else 1f
        val gw = (w * scale).toInt().coerceIn(24, w)
        val gh = (h * scale).toInt().coerceIn(24, h)
        val gn = gw * gh
        val rs = IntArray(gn)
        val gs = IntArray(gn)
        val bs = IntArray(gn)
        val lum = IntArray(gn)
        for (gy in 0 until gh) {
            val sy = (gy.toLong() * h / gh).toInt().coerceIn(0, h - 1)
            val srcRow = sy * w
            val dstRow = gy * gw
            for (gx in 0 until gw) {
                val sx = (gx.toLong() * w / gw).toInt().coerceIn(0, w - 1)
                val p = argb[srcRow + sx]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val i = dstRow + gx
                rs[i] = r; gs[i] = g; bs[i] = b
                lum[i] = (r * 299 + g * 587 + b * 114) / 1000
            }
        }

        // Sample outer 4% perimeter strip for background colour/spread.
        val stripX = maxOf(2, (gw * 0.04f).toInt())
        val stripY = maxOf(2, (gh * 0.04f).toInt())
        val bgRH = IntArray(256); val bgGH = IntArray(256); val bgBH = IntArray(256); val bgLH = IntArray(256)
        var bgN = 0
        for (y in 0 until gh) {
            val isEdgeY = y < stripY || y >= gh - stripY
            val row = y * gw
            for (x in 0 until gw) {
                if (!isEdgeY && x >= stripX && x < gw - stripX) continue
                val i = row + x
                bgRH[rs[i]]++; bgGH[gs[i]]++; bgBH[bs[i]]++; bgLH[lum[i]]++
                bgN++
            }
        }
        if (bgN == 0) return null
        val bgR = percentile(bgRH, bgN, 50)
        val bgG = percentile(bgGH, bgN, 50)
        val bgB = percentile(bgBH, bgN, 50)
        val bgLum = percentile(bgLH, bgN, 50)

        val distHist = IntArray(256)
        for (y in 0 until gh) {
            val isEdgeY = y < stripY || y >= gh - stripY
            val row = y * gw
            for (x in 0 until gw) {
                if (!isEdgeY && x >= stripX && x < gw - stripX) continue
                val i = row + x
                val d = ((kotlin.math.abs(rs[i] - bgR) + kotlin.math.abs(gs[i] - bgG) + kotlin.math.abs(bs[i] - bgB)) / 3).coerceIn(0, 255)
                distHist[d]++
            }
        }
        val bgSpread = percentile(distHist, bgN, 65)

        // Sample central 30%..70% region for page interior colour/brightness.
        val cx0 = (gw * 0.30f).toInt(); val cx1 = (gw * 0.70f).toInt()
        val cy0 = (gh * 0.30f).toInt(); val cy1 = (gh * 0.70f).toInt()
        val fgRH = IntArray(256); val fgGH = IntArray(256); val fgBH = IntArray(256); val fgLH = IntArray(256)
        var fgN = 0
        for (y in cy0 until cy1) {
            val row = y * gw
            for (x in cx0 until cx1) {
                val i = row + x
                fgRH[rs[i]]++; fgGH[gs[i]]++; fgBH[bs[i]]++; fgLH[lum[i]]++
                fgN++
            }
        }
        if (fgN == 0) return null
        val fgR = percentile(fgRH, fgN, 50)
        val fgG = percentile(fgGH, fgN, 50)
        val fgB = percentile(fgBH, fgN, 50)
        val fgLum = percentile(fgLH, fgN, 50)

        val lumDiff = kotlin.math.abs(fgLum - bgLum)
        val colorDiff = (kotlin.math.abs(fgR - bgR) + kotlin.math.abs(fgG - bgG) + kotlin.math.abs(fgB - bgB)) / 3
        if (lumDiff < 24 && colorDiff < 26) return null

        val colorThresh = maxOf(24, (bgSpread * 2.2f).toInt(), (colorDiff * 0.45f).toInt())
        val brightPaperOnDark = fgLum > bgLum + 24
        val lumThresh = bgLum + ((fgLum - bgLum) * 0.42f).toInt()
        val mask = BooleanArray(gn)
        for (i in 0 until gn) {
            val d = (kotlin.math.abs(rs[i] - bgR) + kotlin.math.abs(gs[i] - bgG) + kotlin.math.abs(bs[i] - bgB)) / 3
            mask[i] = d > colorThresh || (brightPaperOnDark && lum[i] > lumThresh)
        }

        // One pass of 3x3 morphological close bridges dark ink strokes inside the paper.
        val dilated = BooleanArray(gn)
        for (y in 0 until gh) {
            val y0 = maxOf(0, y - 1); val y1 = minOf(gh - 1, y + 1)
            for (x in 0 until gw) {
                val x0 = maxOf(0, x - 1); val x1 = minOf(gw - 1, x + 1)
                var any = false
                outer@ for (ny in y0..y1) {
                    val nr = ny * gw
                    for (nx in x0..x1) if (mask[nr + nx]) { any = true; break@outer }
                }
                dilated[y * gw + x] = any
            }
        }
        val closed = BooleanArray(gn)
        for (y in 0 until gh) {
            val y0 = maxOf(0, y - 1); val y1 = minOf(gh - 1, y + 1)
            for (x in 0 until gw) {
                val x0 = maxOf(0, x - 1); val x1 = minOf(gw - 1, x + 1)
                var all = true
                outer@ for (ny in y0..y1) {
                    val nr = ny * gw
                    for (nx in x0..x1) if (!dilated[nr + nx]) { all = false; break@outer }
                }
                closed[y * gw + x] = all
            }
        }

        // BFS to pick the largest connected component overlapping the central 50%x50% box.
        val ox0 = (gw * 0.25f).toInt(); val ox1 = (gw * 0.75f).toInt()
        val oy0 = (gh * 0.25f).toInt(); val oy1 = (gh * 0.75f).toInt()
        val label = IntArray(gn)
        val queue = IntArray(gn)
        var bestLabel = 0
        var bestArea = 0
        var nextLabel = 1
        for (y in oy0 until oy1) {
            for (x in ox0 until ox1) {
                val start = y * gw + x
                if (!closed[start] || label[start] != 0) continue
                val cur = nextLabel++
                var head = 0
                var tail = 0
                queue[tail++] = start
                label[start] = cur
                while (head < tail) {
                    val idx = queue[head++]
                    val ix = idx % gw
                    val iy = idx / gw
                    if (ix > 0 && closed[idx - 1] && label[idx - 1] == 0) { label[idx - 1] = cur; queue[tail++] = idx - 1 }
                    if (ix + 1 < gw && closed[idx + 1] && label[idx + 1] == 0) { label[idx + 1] = cur; queue[tail++] = idx + 1 }
                    if (iy > 0 && closed[idx - gw] && label[idx - gw] == 0) { label[idx - gw] = cur; queue[tail++] = idx - gw }
                    if (iy + 1 < gh && closed[idx + gw] && label[idx + gw] == 0) { label[idx + gw] = cur; queue[tail++] = idx + gw }
                }
                if (tail > bestArea) {
                    bestArea = tail
                    bestLabel = cur
                }
            }
        }
        if (bestLabel == 0) return null
        val areaRatio = bestArea.toFloat() / gn
        if (areaRatio < 0.08f || areaRatio > 0.96f) return null

        // Reject if component already covers >85% of every outer image edge.
        var topTouch = 0; var botTouch = 0; var leftTouch = 0; var rightTouch = 0
        for (x in 0 until gw) {
            if (label[x] == bestLabel) topTouch++
            if (label[(gh - 1) * gw + x] == bestLabel) botTouch++
        }
        for (y in 0 until gh) {
            if (label[y * gw] == bestLabel) leftTouch++
            if (label[y * gw + gw - 1] == bestLabel) rightTouch++
        }
        if (topTouch > gw * 0.85f && botTouch > gw * 0.85f && leftTouch > gh * 0.85f && rightTouch > gh * 0.85f) {
            return null
        }

        // Extract boundary pixels and initial extreme corners.
        val bx = ArrayList<Int>(gw + gh)
        val by = ArrayList<Int>(gw + gh)
        var tlX = 0f; var tlY = 0f; var minSum = Int.MAX_VALUE
        var trX = gw - 1f; var trY = 0f; var maxDiff = Int.MIN_VALUE
        var brX = gw - 1f; var brY = gh - 1f; var maxSum = Int.MIN_VALUE
        var blX = 0f; var blY = gh - 1f; var minDiff = Int.MAX_VALUE
        for (y in 0 until gh) {
            val row = y * gw
            for (x in 0 until gw) {
                if (label[row + x] != bestLabel) continue
                val onBorder = x == 0 || y == 0 || x == gw - 1 || y == gh - 1 ||
                    label[row + x - 1] != bestLabel || label[row + x + 1] != bestLabel ||
                    label[row - gw + x] != bestLabel || label[row + gw + x] != bestLabel
                if (!onBorder) continue
                bx.add(x); by.add(y)
                val s = x + y
                val d = x - y
                if (s < minSum) { minSum = s; tlX = x.toFloat(); tlY = y.toFloat() }
                if (d > maxDiff) { maxDiff = d; trX = x.toFloat(); trY = y.toFloat() }
                if (s > maxSum) { maxSum = s; brX = x.toFloat(); brY = y.toFloat() }
                if (d < minDiff) { minDiff = d; blX = x.toFloat(); blY = y.toFloat() }
            }
        }
        if (bx.size < 12) return null

        // Refine each edge with OLS line fit over the middle 65% of that edge's boundary pixels.
        val maxEdgeDist = maxOf(6f, minOf(gw, gh) * 0.08f)
        val topLine = fitEdgeLine(bx, by, tlX, tlY, trX, trY, horizontal = true, maxDist = maxEdgeDist)
        val botLine = fitEdgeLine(bx, by, blX, blY, brX, brY, horizontal = true, maxDist = maxEdgeDist)
        val leftLine = fitEdgeLine(bx, by, tlX, tlY, blX, blY, horizontal = false, maxDist = maxEdgeDist)
        val rightLine = fitEdgeLine(bx, by, trX, trY, brX, brY, horizontal = false, maxDist = maxEdgeDist)

        val rTL = intersectHV(topLine, leftLine)
        val rTR = intersectHV(topLine, rightLine)
        val rBR = intersectHV(botLine, rightLine)
        val rBL = intersectHV(botLine, leftLine)

        val rawQuad = floatArrayOf(
            tlX / (gw - 1).coerceAtLeast(1), tlY / (gh - 1).coerceAtLeast(1),
            trX / (gw - 1).coerceAtLeast(1), trY / (gh - 1).coerceAtLeast(1),
            brX / (gw - 1).coerceAtLeast(1), brY / (gh - 1).coerceAtLeast(1),
            blX / (gw - 1).coerceAtLeast(1), blY / (gh - 1).coerceAtLeast(1),
        )
        val candidate = if (rTL != null && rTR != null && rBR != null && rBL != null) {
            val invW = 1f / (gw - 1).coerceAtLeast(1)
            val invH = 1f / (gh - 1).coerceAtLeast(1)
            val q = floatArrayOf(
                rTL.first * invW, rTL.second * invH,
                rTR.first * invW, rTR.second * invH,
                rBR.first * invW, rBR.second * invH,
                rBL.first * invW, rBL.second * invH,
            )
            if (q.all { it in -0.02f..1.02f }) {
                for (i in q.indices) q[i] = q[i].coerceIn(0f, 1f)
                if (isConvexQuad(q) && quadArea(q) >= 0.08f) q else rawQuad
            } else rawQuad
        } else rawQuad

        if (!isConvexQuad(candidate) || quadArea(candidate) < 0.08f) return null
        // Reject if already hugging all 4 full-frame corners within 1.5%.
        val tol = 0.015f
        val nearFull = candidate[0] <= tol && candidate[1] <= tol &&
            candidate[2] >= 1f - tol && candidate[3] <= tol &&
            candidate[4] >= 1f - tol && candidate[5] >= 1f - tol &&
            candidate[6] <= tol && candidate[7] >= 1f - tol
        return if (nearFull) null else candidate
    }

    /** Fits `y = a*x + b` (when [horizontal]) or `x = a*y + b` (when vertical) using middle 65% of segment. */
    private fun fitEdgeLine(
        bx: List<Int>,
        by: List<Int>,
        x0: Float, y0: Float,
        x1: Float, y1: Float,
        horizontal: Boolean,
        maxDist: Float,
    ): Pair<Float, Float>? {
        val dx = x1 - x0
        val dy = y1 - y0
        val lenSq = dx * dx + dy * dy
        if (lenSq < 16f) return null
        val len = kotlin.math.sqrt(lenSq)
        var sx = 0.0; var sy = 0.0; var sxx = 0.0; var sxy = 0.0; var count = 0
        for (i in bx.indices) {
            val px = bx[i].toFloat()
            val py = by[i].toFloat()
            val t = ((px - x0) * dx + (py - y0) * dy) / lenSq
            if (t !in 0.175f..0.825f) continue
            val dist = kotlin.math.abs((px - x0) * dy - (py - y0) * dx) / len
            if (dist > maxDist) continue
            val u = if (horizontal) px.toDouble() else py.toDouble()
            val v = if (horizontal) py.toDouble() else px.toDouble()
            sx += u; sy += v; sxx += u * u; sxy += u * v; count++
        }
        if (count < 4) return null
        val denom = count * sxx - sx * sx
        if (kotlin.math.abs(denom) < 1e-6) return null
        val a = ((count * sxy - sx * sy) / denom).toFloat()
        val b = ((sy - a * sx) / count).toFloat()
        return a to b
    }

    /** Intersects `y = aH*x + bH` and `x = aV*y + bV`. */
    private fun intersectHV(hLine: Pair<Float, Float>?, vLine: Pair<Float, Float>?): Pair<Float, Float>? {
        if (hLine == null || vLine == null) return null
        val (aH, bH) = hLine
        val (aV, bV) = vLine
        val denom = 1f - aH * aV
        if (kotlin.math.abs(denom) < 0.05f) return null
        val x = (aV * bH + bV) / denom
        val y = aH * x + bH
        return x to y
    }

    private fun isConvexQuad(q: FloatArray): Boolean {
        for (i in 0 until 4) {
            val ax = q[(i * 2 + 2) % 8] - q[i * 2]
            val ay = q[(i * 2 + 3) % 8] - q[i * 2 + 1]
            val bx = q[(i * 2 + 4) % 8] - q[(i * 2 + 2) % 8]
            val by = q[(i * 2 + 5) % 8] - q[(i * 2 + 3) % 8]
            if (ax * by - ay * bx <= 0f) return false
        }
        return true
    }

    private fun quadArea(q: FloatArray): Float {
        var sum = 0f
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            sum += q[i * 2] * q[j * 2 + 1] - q[j * 2] * q[i * 2 + 1]
        }
        return kotlin.math.abs(sum) * 0.5f
    }

    /**
     * Stage B: noise-resistant content-margin crop for white scanned pages with blank margins.
     * Counts dark pixels per row/column so single-pixel dust specks near corners cannot ruin the box.
     */
    private fun autoCropContent(argb: IntArray, w: Int, h: Int): IntArray? {
        val n = w * h
        val hist = IntArray(256)
        val lum = ByteArray(n)
        for (i in 0 until n) {
            val p = argb[i]
            val l = (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
            lum[i] = l.toByte()
            hist[l]++
        }
        val paper = percentile(hist, n, 90)
        val threshold = minOf(235, maxOf(110, (paper * 0.72f).toInt()))
        val rowCount = IntArray(h)
        val colCount = IntArray(w)
        var anyDark = false
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if ((lum[row + x].toInt() and 0xFF) < threshold) {
                    rowCount[y]++
                    colCount[x]++
                    anyDark = true
                }
            }
        }
        if (!anyDark) return null
        val minRowDark = maxOf(2, w / 250)
        val minColDark = maxOf(2, h / 250)
        var top = (0 until h).firstOrNull { rowCount[it] >= minRowDark } ?: -1
        var bottom = (h - 1 downTo 0).firstOrNull { rowCount[it] >= minRowDark } ?: -1
        var left = (0 until w).firstOrNull { colCount[it] >= minColDark } ?: -1
        var right = (w - 1 downTo 0).firstOrNull { colCount[it] >= minColDark } ?: -1
        if (top < 0 || bottom < top || left < 0 || right < left) {
            // Fall back to any dark pixel when content is very thin (e.g., 1px line).
            top = (0 until h).first { rowCount[it] >= 1 }
            bottom = (h - 1 downTo 0).first { rowCount[it] >= 1 }
            left = (0 until w).first { colCount[it] >= 1 }
            right = (w - 1 downTo 0).first { colCount[it] >= 1 }
        }
        val margin = maxOf(4, minOf(w, h) / 40)
        val l = (left - margin).coerceAtLeast(0)
        val t = (top - margin).coerceAtLeast(0)
        val r = (right + 1 + margin).coerceAtMost(w)
        val b = (bottom + 1 + margin).coerceAtMost(h)
        if (l == 0 && t == 0 && r == w && b == h) return null
        if (r - l < w / 10 && b - t < h / 10) return null
        return intArrayOf(l, t, r, b)
    }

    /**
     * Small blocks (about 1% of the short side) let the background map follow gentle shadow
     * gradients without bleeding bright paper into a neighbouring dark area; the dilated map
     * is still wide enough to bridge ink strokes.
     */
    private fun chooseBlock(w: Int, h: Int): Int =
        (minOf(w, h) / 96).coerceIn(4, 16)

    private fun percentile(hist: IntArray, count: Int, percent: Int): Int {
        val target = (count.toLong() * percent + 99) / 100
        var acc = 0L
        for (v in 0..255) {
            acc += hist[v]
            if (acc >= target) return v
        }
        return 255
    }
}
