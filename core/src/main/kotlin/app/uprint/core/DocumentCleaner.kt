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
    /** OmniFix: light-grey fold/crease shadows are whitened when they form long neutral bands. */
    private const val FOLD_SHADOW_MIN = 80
    private const val FOLD_SHADOW_MAX = 242
    private const val FOLD_STRONG_INK = 88
    /** Edge finger/clip eraser: intrusion may reach up to this fraction of the shorter side. */
    private const val EDGE_INTRUSION_MARGIN = 0.18f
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
    /** Gentler unsharp pass for soft low-res photos (e.g. WhatsApp) so fine Urdu strokes stay crisp. */
    private const val SHARPEN_STRENGTH_SOFT_LOWRES = 0.80f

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
    /** Crisper table for real 500–1099px phone/WhatsApp photos so fine Urdu strokes do not bloat. */
    private val TONE_CRISP = toneTable(0.17f, 0.55f, 0.65)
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
    fun cleanInPlace(argb: IntArray, w: Int, h: Int): Boolean =
        clean(argb, w, h, faded = false, auto = false, omni = false)

    /**
     * Like [cleanInPlace] but with stronger recovery for old, faint pencil/ballpoint text
     * ("Faded ink"). Use when normal Magic Color still leaves writing pale; paper noise may
     * darken slightly more than in normal mode.
     */
    fun recoverFadedInPlace(argb: IntArray, w: Int, h: Int): Boolean =
        clean(argb, w, h, faded = true, auto = false, omni = false)

    /**
     * Fully automatic clean-up used after scanning/importing and before printing: picks normal
     * Magic Color for an average page, switches to the stronger faded-ink tone automatically when
     * the page really contains faint isolated marks (old pencil/ballpoint/date), and sharpens a
     * little harder when the photo is soft/blurry. Colourful photos are still left untouched.
     */
    fun autoCleanInPlace(argb: IntArray, w: Int, h: Int): Boolean =
        clean(argb, w, h, faded = false, auto = true, omni = false)

    /**
     * OmniFix: the strongest automatic document filter. In addition to automatic Magic Color and
     * faded-ink recovery, long soft neutral shadows left by paper folds, creases and wrinkles are
     * detected and whitened so the page looks flat and new, while crisp text, table rules and
     * coloured stamps/signatures are preserved. Colourful photos are still left untouched.
     */
    fun omniFixInPlace(argb: IntArray, w: Int, h: Int): Boolean =
        clean(argb, w, h, faded = false, auto = true, omni = true)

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

    /**
     * Document check on the interior only (outer 18% border ignored), so a finger/hand holding
     * a page corner cannot make a document look like a colourful photo before it is erased.
     */
    private fun looksLikeDocumentInterior(argb: IntArray, w: Int, h: Int): Boolean {
        if (w <= 0 || h <= 0 || argb.size < w * h) return false
        val mx = (w * EDGE_INTRUSION_MARGIN).toInt()
        val my = (h * EDGE_INTRUSION_MARGIN).toInt()
        val x0 = mx.coerceAtMost(w / 4)
        val x1 = (w - mx).coerceAtLeast(w - w / 4)
        val y0 = my.coerceAtMost(h / 4)
        val y1 = (h - my).coerceAtLeast(h - h / 4)
        var satSum = 0L
        var highSat = 0
        var n = 0
        for (y in y0 until y1) {
            val row = y * w
            for (x in x0 until x1) {
                val p = argb[row + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val mxC = maxOf(r, g, b)
                val mnC = minOf(r, g, b)
                if (mxC > 0) {
                    val sat = ((mxC - mnC) * 255L) / mxC
                    satSum += sat
                    if (sat > COLOUR_INK_SATURATION) highSat++
                }
                n++
            }
        }
        if (n == 0) return looksLikeDocument(argb, w, h)
        return !(satSum.toDouble() / n > COLOUR_PHOTO_SATURATION && highSat * 4 > n)
    }

    /** Skin-tone test (YCbCr range + warm RGB ratio) used to find fingers/thumbs on paper edges. */
    internal fun isSkinTone(r: Int, g: Int, b: Int): Boolean {
        val mx = maxOf(r, g, b)
        val mn = minOf(r, g, b)
        // Dark brown desks/furniture (~RGB 65,48,36) must not be mistaken for skin.
        if (mx < 85) return false
        val sat = (mx - mn) * 255f / mx
        if (sat < 26f) return false
        if (r - g < 12 || r - b < 22) return false
        val cb = 128f + (-0.168736f * r - 0.331264f * g + 0.5f * b)
        val cr = 128f + (0.5f * r - 0.418688f * g - 0.081312f * b)
        return cr in 135f..182f && cb in 70f..134f
    }

    /**
     * Edge Finger / Clip Eraser: detects skin-tone fingers/thumbs and compact dark clips/objects
     * overlapping the outer paper boundary (connected to the image border inside the outer 18%
     * margin) and inpaints them with the surrounding paper colour so they disappear before
     * cropping/cleaning. Interior stamps/signatures and thin table rules are never touched.
     * Returns true when at least one intrusion was erased.
     */
    fun eraseEdgeIntrusionsInPlace(argb: IntArray, w: Int, h: Int): Boolean {
        if (w < 24 || h < 24 || argb.size < w * h) return false
        val n = w * h
        val margin = (minOf(w, h) * EDGE_INTRUSION_MARGIN).toInt().coerceAtLeast(12)
        val mx = margin.coerceAtMost(w / 2 - 1)
        val my = margin.coerceAtMost(h / 2 - 1)
        val clipMargin = (minOf(w, h) * 0.10f).toInt().coerceAtLeast(10)
        val clipMx = clipMargin.coerceAtMost(w / 2 - 1)
        val clipMy = clipMargin.coerceAtMost(h / 2 - 1)
        val paperColor = estimatePaperColour(argb, w, h)
        val pr = (paperColor shr 16) and 0xFF
        val pg = (paperColor shr 8) and 0xFF
        val pb = paperColor and 0xFF

        fun imgLum(p: Int): Int = (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
        fun imgSat(p: Int): Int {
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val mxC = maxOf(r, g, b)
            val mnC = minOf(r, g, b)
            return if (mxC > 0) ((mxC - mnC) * 255) / mxC else 0
        }
        fun inMargin(x: Int, y: Int): Boolean = x < mx || x >= w - mx || y < my || y >= h - my
        fun inClipMargin(x: Int, y: Int): Boolean = x < clipMx || x >= w - clipMx || y < clipMy || y >= h - clipMy
        // kind cache: 0 = unknown, 1 = background/other, 2 = skin, 3 = clip; +4 marks visited.
        val kindCache = ByteArray(n)
        fun classify(x: Int, y: Int): Int {
            val p = argb[y * w + x]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            if (isSkinTone(r, g, b)) return 2
            // Clip / dark object: strictly inside the tighter 10% border, dark neutral, and
            // locally solid across a 5x5 patch (>=80%) so thin 1-5px printed text/stamps never match.
            if (inClipMargin(x, y) && imgSat(p) < 55 && imgLum(p) < 115) {
                var solid = 0
                var total = 0
                val y0 = maxOf(0, y - 2); val y1 = minOf(h - 1, y + 2)
                val x0 = maxOf(0, x - 2); val x1 = minOf(w - 1, x + 2)
                for (yy in y0..y1) {
                    val row = yy * w
                    for (xx in x0..x1) {
                        total++
                        val q = argb[row + xx]
                        if (imgSat(q) < 65 && imgLum(q) < 135) solid++
                    }
                }
                if (solid * 10 >= total * 8) return 3
            }
            return 1
        }
        fun kindAt(x: Int, y: Int): Int {
            val i = y * w + x
            val c = kindCache[i].toInt() and 3
            if (c != 0) return c
            val k = classify(x, y)
            kindCache[i] = ((kindCache[i].toInt() and 4) or k).toByte()
            return k
        }

        val paperPacked = (0xFF shl 24) or (pr shl 16) or (pg shl 8) or pb
        val cap = minOf(n, (n * 0.22f).toInt().coerceAtLeast(4096))
        val queue = IntArray(cap)
        val maxSkinArea = (n * 0.20f).toInt().coerceAtLeast(64)
        val maxClipArea = (n * 0.06f).toInt().coerceAtLeast(48)
        var removedAny = false

        fun flood(startX: Int, startY: Int) {
            val start = startY * w + startX
            if ((kindCache[start].toInt() and 4) != 0) return
            val startKind = kindAt(startX, startY)
            if (startKind <= 1) {
                kindCache[start] = (kindCache[start].toInt() or 4).toByte()
                return
            }
            var head = 0
            var tail = 0
            var aborted = false
            var hasSkin = startKind == 2
            var minX = startX; var maxX = startX; var minY = startY; var maxY = startY
            kindCache[start] = (kindCache[start].toInt() or 4).toByte()
            queue[tail++] = start
            while (head < tail) {
                val idx = queue[head++]
                val x = idx % w
                val y = idx / w
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                var d = 0
                while (d < 4) {
                    val nx = x + when (d) { 0 -> -1; 1 -> 1; else -> 0 }
                    val ny = y + when (d) { 2 -> -1; 3 -> 1; else -> 0 }
                    d++
                    if (nx < 0 || nx >= w || ny < 0 || ny >= h || !inMargin(nx, ny)) continue
                    val ni = ny * w + nx
                    if ((kindCache[ni].toInt() and 4) != 0) continue
                    val k = kindAt(nx, ny)
                    if (k <= 1) {
                        kindCache[ni] = (kindCache[ni].toInt() or 4).toByte()
                        continue
                    }
                    if (k == 2) hasSkin = true
                    if (tail >= cap) { aborted = true; break }
                    kindCache[ni] = (kindCache[ni].toInt() or 4).toByte()
                    queue[tail++] = ni
                }
                if (aborted) break
            }
            if (aborted) return
            val area = tail
            val bw = maxX - minX + 1
            val bh = maxY - minY + 1
            val accepted = if (hasSkin) {
                area <= maxSkinArea
            } else {
                // Compact solid clip/object only: reject desk strips, thin text strokes, and sparse markings.
                area <= maxClipArea &&
                    minOf(bw, bh) >= 12 &&
                    area.toLong() * 100L >= bw.toLong() * bh.toLong() * 45L &&
                    maxOf(bw, bh) <= minOf(w, h) * 0.42f
            }
            if (!accepted) return
            for (k in 0 until tail) {
                argb[queue[k]] = paperPacked
                removedAny = true
            }
            // Clean 1-px non-white halo of partially covered boundary pixels of the removed blob.
            for (k in 0 until tail) {
                val idx = queue[k]
                val x = idx % w
                val y = idx / w
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny !in 0 until h) continue
                    for (dx in -1..1) {
                        val nx = x + dx
                        if (nx !in 0 until w || !inMargin(nx, ny)) continue
                        val ni = ny * w + nx
                        if ((kindCache[ni].toInt() and 4) != 0) continue
                        val q = argb[ni]
                        if (imgLum(q) < 205 && imgSat(q) < 70) argb[ni] = paperPacked
                    }
                }
            }
        }

        // Start floods only from the actual outer image border; interior text/stamps that merely
        // sit inside the outer margin band must never be seeded.
        for (x in 0 until w) {
            flood(x, 0)
            flood(x, h - 1)
        }
        for (y in 1 until h - 1) {
            flood(0, y)
            flood(w - 1, y)
        }
        return removedAny
    }

    private fun estimatePaperColour(argb: IntArray, w: Int, h: Int): Int {
        val n = w * h
        val lumHist = IntArray(256)
        for (i in 0 until n) {
            val p = argb[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            lumHist[(r * 299 + g * 587 + b * 114) / 1000]++
        }
        val p70 = percentile(lumHist, n, 70)
        val hr = IntArray(256); val hg = IntArray(256); val hb = IntArray(256)
        var count = 0
        for (i in 0 until n) {
            val p = argb[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val l = (r * 299 + g * 587 + b * 114) / 1000
            if (l < p70) continue
            if (isSkinTone(r, g, b)) continue
            val mx = maxOf(r, g, b)
            val mn = minOf(r, g, b)
            if (mx > 0 && (mx - mn) * 255 / mx > 80) continue
            hr[r]++; hg[g]++; hb[b]++
            count++
        }
        if (count < 16) return 0xFFFFFFFF.toInt()
        return (0xFF shl 24) or (percentile(hr, count, 50) shl 16) or
            (percentile(hg, count, 50) shl 8) or percentile(hb, count, 50)
    }

    private fun clean(argb: IntArray, w: Int, h: Int, faded: Boolean, auto: Boolean, omni: Boolean): Boolean {
        if (w <= 0 || h <= 0 || argb.size < w * h) return false
        val n = w * h
        // Zero-touch auto mode: fingers/thumbs and clips overlapping the outer page border are
        // erased before clean-up. The decision uses the page interior so a hand in the corner
        // cannot make a document look like a colourful photo (or vice versa).
        if (omni) {
            if (!looksLikeDocumentInterior(argb, w, h)) return false
            eraseEdgeIntrusionsInPlace(argb, w, h)
        } else if (looksLikeDocument(argb, w, h) == false) {
            return false
        }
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

        // Compute whole-image paper tint factors from bright paper pixels (lum >= p70) so slightly
        // tinted low-light blue/red stamps can be told apart from shadowed paper reliably.
        val lumHist = IntArray(256)
        for (v in lum) lumHist[v.toInt() and 0xFF]++
        val p70 = percentile(lumHist, n, 70)
        val rPaperH = IntArray(256); val gPaperH = IntArray(256); val bPaperH = IntArray(256)
        var paperCount = 0
        for (i in 0 until n) {
            val l = lum[i].toInt() and 0xFF
            if (l < p70) continue
            val p = argb[i]
            rPaperH[(p shr 16) and 0xFF]++
            gPaperH[(p shr 8) and 0xFF]++
            bPaperH[p and 0xFF]++
            paperCount++
        }
        val paperR = if (paperCount > 0) percentile(rPaperH, paperCount, 50).toFloat() else 200f
        val paperG = if (paperCount > 0) percentile(gPaperH, paperCount, 50).toFloat() else 200f
        val paperB = if (paperCount > 0) percentile(bPaperH, paperCount, 50).toFloat() else 200f
        val paperL = maxOf(1f, (paperR * 299f + paperG * 587f + paperB * 114f) / 1000f)
        val tR = (paperR / paperL).coerceIn(0.7f, 1.4f)
        val tG = (paperG / paperL).coerceIn(0.7f, 1.4f)
        val tB = (paperB / paperL).coerceIn(0.7f, 1.4f)

        val plane = ByteArray(n)
        cleanGreyCore(
            lum, plane, w, h, faded, auto, omni,
            rawAt = { x, y ->
                val p = argb[y * w + x]
                (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
            },
            neutralAt = { x, y ->
                val p = argb[y * w + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val mx = maxOf(r, g, b)
                val mn = minOf(r, g, b)
                mx == 0 || ((mx - mn) * 255) / mx < 60
            },
        )

        // Coloured pixels (stamps, printed red/blue lines, highlighter) stay vivid.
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
            if (v < 232 && sat >= 36) {
                val cr = r / tR
                val cg = g / tG
                val cb = b / tB
                val cMax = maxOf(cr, cg, cb)
                val cMin = minOf(cr, cg, cb)
                val chroma = cMax - cMin
                val relSat = chroma / maxOf(cMax, 1f)
                if (chroma >= 22f && relSat >= 0.20f) {
                    val nr = cr / cMax
                    val ng = cg / cMax
                    val nb = cb / cMax
                    val boost = 1.85f
                    val br = (1f - (1f - nr) * boost).coerceIn(0f, 1f)
                    val bg = (1f - (1f - ng) * boost).coerceIn(0f, 1f)
                    val bb = (1f - (1f - nb) * boost).coerceIn(0f, 1f)
                    val targetL = (0.52f + 0.42f * (v / 255f)).coerceIn(0.48f, 0.90f)
                    val or = (br * targetL * 255f).toInt().coerceIn(0, 255)
                    val og = (bg * targetL * 255f).toInt().coerceIn(0, 255)
                    val ob = (bb * targetL * 255f).toInt().coerceIn(0, 255)
                    argb[i] = (0xFF shl 24) or (or shl 16) or (og shl 8) or ob
                    continue
                }
            }
            argb[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        return true
    }

    /**
     * Grey-page version used by the print rasteriser's paper-photo clean-up: whitens paper,
     * darkens and sharpens text inside `[left,right) x [top,bottom)` of [gray] (0 = black,
     * 255 = white) in place. Pixels outside the box are left untouched.
     */
    fun cleanGrayInPlace(gray: ByteArray, w: Int, h: Int, left: Int, top: Int, right: Int, bottom: Int, auto: Boolean = false, omni: Boolean = false) {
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
        cleanGreyCore(lum, plane, bw, bh, faded = false, auto = auto, omni = omni) { x, y ->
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
        omni: Boolean = false,
        neutralAt: ((Int, Int) -> Boolean)? = null,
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

        // --- 2b. OmniFix: erase soft fold/crease shadows left on the normalised page --------
        if (omni) whitenFoldShadows(plane, w, h, neutralAt)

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
        val useCrispLowRes = auto && !faded && !autoFaded && minOf(w, h) in 500..1099
        val baseTone = if (useCrispLowRes) TONE_CRISP else TONE
        for (i in 0 until n) {
            val q = lum[i].toInt() and 0xFF
            val masked = faintMask != null &&
                ((faintMask[i ushr 6] ushr (i and 63)) and 1L) != 0L
            plane[i] = (if (faded || masked) TONE_FADED else baseTone)[q].toByte()
        }
        // Soft/blurry photos get a slightly stronger unsharp pass; crisp scans stay gentle.
        val autoSoft = auto && !faded && isSoftOutput(plane, w, h)
        val softLowRes = (autoSoft && minOf(w, h) < 1100) || useCrispLowRes

        // --- 5. Unsharp mask on the tone-mapped grey image ----------------------------------
        if (softLowRes) {
            // Tighter 3-tap blur (1 2 1)/4 + gentler strength keeps thin Urdu Nastaliq strokes crisp.
            for (y in 0 until h) {
                val base = y * w
                for (x in 0 until w) {
                    val xm1 = if (x >= 1) x - 1 else 0
                    val xp1 = if (x + 1 < w) x + 1 else w - 1
                    val sum = (plane[base + xm1].toInt() and 0xFF) +
                        2 * (plane[base + x].toInt() and 0xFF) +
                        (plane[base + xp1].toInt() and 0xFF)
                    lum[base + x] = ((sum + 2) / 4).toByte()
                }
            }
            for (y in 0 until h) {
                val ym1 = (if (y >= 1) y - 1 else 0) * w
                val row = y * w
                val yp1 = (if (y + 1 < h) y + 1 else h - 1) * w
                for (x in 0 until w) {
                    val i = row + x
                    val hSum = (lum[ym1 + x].toInt() and 0xFF) +
                        2 * (lum[i].toInt() and 0xFF) +
                        (lum[yp1 + x].toInt() and 0xFF)
                    val blur = hSum / 4f
                    val v = plane[i].toInt() and 0xFF
                    val sharp = (v + SHARPEN_STRENGTH_SOFT_LOWRES * (v - blur) + 0.5f).toInt().coerceIn(0, 255)
                    plane[i] = sharp.toByte()
                }
            }
        } else {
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
    }

    /**
     * Removes fold, crease and crumple shadows from the normalised grey image. A crease shadow is
     * a long, soft, neutral light-grey band; text strokes are either much darker (strong ink with
     * anti-aliased edges protected around it) or short, and coloured ink is excluded. Candidate
     * shadow pixels are grouped into connected components (after a small dilation so a crease
     * interrupted by text still reads as one line); long, thin, elongated components are whitened.
     */
    private fun whitenFoldShadows(plane: ByteArray, w: Int, h: Int, neutralAt: ((Int, Int) -> Boolean)?) {
        val n = w * h
        // Strong ink pixels (text cores, printed dark rules) must never be treated as shadow.
        val strong = BooleanArray(n)
        for (i in 0 until n) {
            val v = plane[i].toInt() and 0xFF
            if (v < FOLD_STRONG_INK) strong[i] = true
        }
        // Multi-scale localized paper background (morphological max on a 4x4 grid, dilated then
        // smoothed). A soft crease is much narrower than this window, so it is estimated as paper
        // and filled with the surrounding paper brightness instead of a hard-coded white.
        val bgCell = 4
        val bgW = (w + bgCell - 1) / bgCell
        val bgH = (h + bgCell - 1) / bgCell
        val bgGrid = FloatArray(bgW * bgH)
        for (gy in 0 until bgH) {
            val y1 = minOf(h, (gy + 1) * bgCell)
            for (gx in 0 until bgW) {
                val x1 = minOf(w, (gx + 1) * bgCell)
                var m = 0
                for (y in gy * bgCell until y1) {
                    val row = y * w
                    for (x in gx * bgCell until x1) {
                        val v = plane[row + x].toInt() and 0xFF
                        if (v > m) m = v
                    }
                }
                bgGrid[gy * bgW + gx] = m.toFloat()
            }
        }
        // Separable morphological max with a 2-cell radius (~8 px) then 3x3 smoothing.
        val bgTmp = FloatArray(bgW * bgH)
        val bgMax = FloatArray(bgW * bgH)
        for (gy in 0 until bgH) {
            val row = gy * bgW
            for (gx in 0 until bgW) {
                var m = 0f
                for (d in -2..2) {
                    val xx = (gx + d).coerceIn(0, bgW - 1)
                    val v = bgGrid[row + xx]
                    if (v > m) m = v
                }
                bgTmp[row + gx] = m
            }
        }
        for (gy in 0 until bgH) {
            val row = gy * bgW
            for (gx in 0 until bgW) {
                var m = 0f
                for (d in -2..2) {
                    val yy = (gy + d).coerceIn(0, bgH - 1)
                    val v = bgTmp[yy * bgW + gx]
                    if (v > m) m = v
                }
                bgMax[row + gx] = m
            }
        }
        val bg = FloatArray(bgW * bgH)
        for (gy in 0 until bgH) {
            val row = gy * bgW
            for (gx in 0 until bgW) {
                var sum = 0f
                var cnt = 0
                for (yy in maxOf(0, gy - 1)..minOf(bgH - 1, gy + 1)) {
                    val r = yy * bgW
                    for (xx in maxOf(0, gx - 1)..minOf(bgW - 1, gx + 1)) {
                        sum += bgMax[r + xx]
                        cnt++
                    }
                }
                bg[row + gx] = sum / cnt
            }
        }
        val cand = BooleanArray(n)
        val protect = BooleanArray(n)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val i = row + x
                val v = plane[i].toInt() and 0xFF
                if (v < FOLD_SHADOW_MIN || v > FOLD_SHADOW_MAX) continue
                if (neutralAt != null && !neutralAt(x, y)) continue
                cand[i] = true
                // Leave a 2-px halo around strong ink alone: this is anti-aliasing/fringe of text.
                val ya = maxOf(0, y - 2)
                val yb = minOf(h - 1, y + 2)
                val xa = maxOf(0, x - 2)
                val xb = minOf(w - 1, x + 2)
                loop@ for (yy in ya..yb) {
                    val r = yy * w
                    for (xx in xa..xb) {
                        if (strong[r + xx]) { protect[i] = true; break@loop }
                    }
                }
            }
        }
        // Dilate the candidate mask so a crease interrupted by text lines still connects as one
        // long component. The dilation only joins components; only real candidate pixels whiten.
        val radius = (minOf(w, h) / 150).coerceIn(4, 10)
        val temp = BooleanArray(n)
        for (y in 0 until h) {
            val row = y * w
            var last = -1
            for (x in 0 until w) {
                if (cand[row + x]) last = x
                if (last >= 0 && x - last <= radius) temp[row + x] = true
            }
            last = -1
            for (x in w - 1 downTo 0) {
                if (cand[row + x]) last = x
                if (last >= 0 && last - x <= radius) temp[row + x] = true
            }
        }
        val bridged = BooleanArray(n)
        for (x in 0 until w) {
            var last = -1
            for (y in 0 until h) {
                if (temp[y * w + x]) last = y
                if (last >= 0 && y - last <= radius) bridged[y * w + x] = true
            }
            last = -1
            for (y in h - 1 downTo 0) {
                if (temp[y * w + x]) last = y
                if (last >= 0 && last - y <= radius) bridged[y * w + x] = true
            }
        }
        val visited = BooleanArray(n)
        val stack = IntArray(n)
        val comp = IntArray(n)
        val minLong = maxOf(24, (maxOf(w, h) * 0.08f).toInt())
        for (start in 0 until n) {
            if (!bridged[start] || visited[start]) continue
            var top = 0
            stack[top++] = start
            visited[start] = true
            var count = 0
            while (top > 0) {
                val i = stack[--top]
                comp[count++] = i
                val x = i % w
                val y = i / w
                val ya = maxOf(0, y - 1)
                val yb = minOf(h - 1, y + 1)
                val xa = maxOf(0, x - 1)
                val xb = minOf(w - 1, x + 1)
                for (yy in ya..yb) {
                    val r = yy * w
                    for (xx in xa..xb) {
                        val j = r + xx
                        if (bridged[j] && !visited[j]) {
                            visited[j] = true
                            stack[top++] = j
                        }
                    }
                }
            }
            if (count == 0) continue
            // Shape stats over real candidate pixels.
            var real = 0
            var minX = Int.MAX_VALUE
            var maxX = -1
            var minY = Int.MAX_VALUE
            var maxY = -1
            var rsx = 0.0
            var rsy = 0.0
            var rsxx = 0.0
            var rsyy = 0.0
            var rsxy = 0.0
            var sumV = 0L
            for (k in 0 until count) {
                val i = comp[k]
                if (!cand[i]) continue
                val x = i % w
                val y = i / w
                real++
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                rsx += x.toDouble(); rsy += y.toDouble()
                rsxx += x.toDouble() * x; rsyy += y.toDouble() * y; rsxy += x.toDouble() * y
                sumV += plane[i].toInt() and 0xFF
            }
            if (real < 24) continue
            val bboxW = maxX - minX + 1
            val bboxH = maxY - minY + 1
            val longSide = maxOf(bboxW, bboxH)
            if (longSide < minLong) continue
            if (real > n / 10) continue
            // Principal-axis elongation: folds/creases are long and thin, text blobs are compact.
            val mx = rsx / real
            val my = rsy / real
            val vxx = rsxx / real - mx * mx
            val vyy = rsyy / real - my * my
            val vxy = rsxy / real - mx * my
            val trace = vxx + vyy
            val det = vxx * vyy - vxy * vxy
            val disc = kotlin.math.sqrt(maxOf(0.0, trace * trace / 4.0 - det))
            val l1 = trace / 2.0 + disc
            val l2 = maxOf(0.0, trace / 2.0 - disc)
            val aspect = if (l2 > 1e-6) l1 / l2 else 100.0
            val avgWidth = real.toDouble() / longSide.coerceAtLeast(1)
            if (aspect < 5.0 && avgWidth > 14.0) continue
            if (longSide < maxOf(32, (maxOf(w, h) * 0.14f).toInt()) && aspect < 8.0) continue
            // A fold is soft and light-grey; crisp dark lines are ink and stay.
            if (sumV.toDouble() / real < 118.0) continue
            for (k in 0 until count) {
                val i = comp[k]
                if (!cand[i] || protect[i]) continue
                val x = i % w
                val y = i / w
                val v = (bg[(y / bgCell) * bgW + (x / bgCell)] + 2f).toInt().coerceIn(0, 255)
                // Fill with local paper brightness (never darker than what was there).
                if (v > (plane[i].toInt() and 0xFF)) plane[i] = v.toByte()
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

    /** Output of [straightenPaper]: perspective-straightened & edge-dewarped ARGB pixels. */
    class StraightenedPage(val pixels: IntArray, val width: Int, val height: Int)

    private class PageRegion(
        val gw: Int,
        val gh: Int,
        val label: IntArray,
        val bestLabel: Int,
        val quad: FloatArray,
    )

    /**
     * Detects only a real paper sheet resting on a contrasting background (Stage A of [autoCrop]).
     * Returns `[tlX, tlY, trX, trY, brX, brY, blX, blY]` normalised 0..1, or null when no contrasting
     * page boundary is found. Used for automatic perspective straightening of imported photos.
     */
    fun detectPaperQuad(argb: IntArray, w: Int, h: Int): FloatArray? {
        if (w <= 0 || h <= 0 || argb.size < w * h) return null
        return detectPageRegion(argb, w, h)?.quad
    }

    /**
     * Perspective-straightens a photographed paper sheet AND smoothly dewarps slightly curved
     * outer edges (e.g. a sheet resting on a soft bag/bed) using a Coons-patch contour blend.
     * Returns `null` when no contrasting paper sheet is found (e.g. close-up notebook photo).
     */
    fun straightenPaper(argb: IntArray, w: Int, h: Int): StraightenedPage? {
        if (w <= 0 || h <= 0 || argb.size < w * h) return null
        val region = detectPageRegion(argb, w, h) ?: return null
        val q = region.quad
        for (v in q) if (v.isNaN() || v < -0.01f || v > 1.01f) return null
        val tlX = q[0].coerceIn(0f, 1f); val tlY = q[1].coerceIn(0f, 1f)
        val trX = q[2].coerceIn(0f, 1f); val trY = q[3].coerceIn(0f, 1f)
        val brX = q[4].coerceIn(0f, 1f); val brY = q[5].coerceIn(0f, 1f)
        val blX = q[6].coerceIn(0f, 1f); val blY = q[7].coerceIn(0f, 1f)

        val wf = w.toFloat(); val hf = h.toFloat()
        val topLen = kotlin.math.hypot(((trX - tlX) * wf).toDouble(), ((trY - tlY) * hf).toDouble())
        val botLen = kotlin.math.hypot(((brX - blX) * wf).toDouble(), ((brY - blY) * hf).toDouble())
        val leftLen = kotlin.math.hypot(((blX - tlX) * wf).toDouble(), ((blY - tlY) * hf).toDouble())
        val rightLen = kotlin.math.hypot(((brX - trX) * wf).toDouble(), ((brY - trY) * hf).toDouble())

        var outW = kotlin.math.round(maxOf(topLen, botLen)).toInt()
        var outH = kotlin.math.round(maxOf(leftLen, rightLen)).toInt()
        if (outW < w / 4 || outH < h / 4) return null
        if (outW.toLong() * outH < w.toLong() * h * 25 / 100) return null
        val maxPixels = 8_700_000L
        if (outW.toLong() * outH > maxPixels) {
            val s = kotlin.math.sqrt(maxPixels.toDouble() / (outW.toLong() * outH))
            outW = (outW * s).toInt().coerceAtLeast(1)
            outH = (outH * s).toInt().coerceAtLeast(1)
        }

        // Exact inverse projective homography: output rect -> source pixel coords.
        val H = solveHomography(
            doubleArrayOf(0.0, 0.0, outW.toDouble(), 0.0, outW.toDouble(), outH.toDouble(), 0.0, outH.toDouble()),
            doubleArrayOf(
                (tlX * wf).toDouble(), (tlY * hf).toDouble(),
                (trX * wf).toDouble(), (trY * hf).toDouble(),
                (brX * wf).toDouble(), (brY * hf).toDouble(),
                (blX * wf).toDouble(), (blY * hf).toDouble(),
            ),
        ) ?: return null

        // Sample 25 boundary residual points along each edge in grid space (Coons-patch dewarp).
        val m = 25
        val gw = region.gw
        val gh = region.gh
        val lbl = region.label
        val best = region.bestLabel

        fun isPaper(gx: Int, gy: Int): Boolean {
            if (gx !in 0 until gw || gy !in 0 until gh) return false
            return lbl[gy * gw + gx] == best
        }

        fun scanEdge(u: Float, v: Float, nx: Float, ny: Float, maxStep: Int, inset: Float): Float {
            val ox = u * outW
            val oy = v * outH
            val den = H[6] * ox + H[7] * oy + 1.0
            val sx = ((H[0] * ox + H[1] * oy + H[2]) / den).toFloat()
            val sy = ((H[3] * ox + H[4] * oy + H[5]) / den).toFloat()
            val baseGx = sx * (gw - 1) / (w - 1).coerceAtLeast(1)
            val baseGy = sy * (gh - 1) / (h - 1).coerceAtLeast(1)
            // Only apply contour tracking if the edge isn't hugging the outer image frame.
            val nearOuter = baseGx < 2f || baseGx > gw - 3f || baseGy < 2f || baseGy > gh - 3f
            if (nearOuter) return 0f

            // Walk outward/inward along normal (nx, ny pointing INWARD into the page) to locate
            // the transition from non-paper -> paper.
            var found: Int? = null
            for (d in -maxStep..maxStep) {
                val gx = kotlin.math.round(baseGx + nx * d).toInt()
                val gy = kotlin.math.round(baseGy + ny * d).toInt()
                if (isPaper(gx, gy)) {
                    found = d
                    break
                }
            }
            val rawGridShift = found?.toFloat() ?: 0f
            // Convert grid shift back to pixel shift along the normal, adding subtle inward inset
            // on edges bordering dark desk background so stray dark slivers stay outside the page.
            val pxPerGrid = if (kotlin.math.abs(nx) > kotlin.math.abs(ny)) w.toFloat() / gw else h.toFloat() / gh
            val maxClamp = minOf(w, h) * 0.045f
            return (rawGridShift * pxPerGrid + inset).coerceIn(-maxClamp, maxClamp)
        }

        val maxScanX = maxOf(4, (gw * 0.07f).toInt())
        val maxScanY = maxOf(4, (gh * 0.07f).toInt())
        val insetX = w * 0.011f
        val insetY = h * 0.011f

        val topRes = FloatArray(m) { k -> scanEdge(k.toFloat() / (m - 1), 0f, 0f, 1f, maxScanY, insetY) }
        val botRes = FloatArray(m) { k -> scanEdge(k.toFloat() / (m - 1), 1f, 0f, -1f, maxScanY, -insetY) }
        val leftRes = FloatArray(m) { k -> scanEdge(0f, k.toFloat() / (m - 1), 1f, 0f, maxScanX, insetX) }
        val rightRes = FloatArray(m) { k -> scanEdge(1f, k.toFloat() / (m - 1), -1f, 0f, maxScanX, -insetX) }

        fun smoothEdge(arr: FloatArray): FloatArray {
            // 3-point median rejects single-pixel glitches, then two [0.25, 0.5, 0.25] passes.
            val med = FloatArray(arr.size) { i ->
                val a = arr[(i - 1).coerceAtLeast(0)]
                val b = arr[i]
                val c = arr[(i + 1).coerceAtMost(arr.lastIndex)]
                maxOf(minOf(a, b), minOf(maxOf(a, b), c))
            }
            var cur = med
            var nxt = FloatArray(arr.size)
            repeat(2) {
                for (i in cur.indices) {
                    val a = cur[(i - 1).coerceAtLeast(0)]
                    val b = cur[i]
                    val c = cur[(i + 1).coerceAtMost(cur.lastIndex)]
                    nxt[i] = 0.25f * a + 0.5f * b + 0.25f * c
                }
                val t = cur; cur = nxt; nxt = t
            }
            // Taper endpoints smoothly to 0 so corners stay anchored to the fitted quad.
            cur[0] = 0f
            cur[cur.lastIndex] = 0f
            return cur
        }

        val sTop = smoothEdge(topRes)
        val sBot = smoothEdge(botRes)
        val sLeft = smoothEdge(leftRes)
        val sRight = smoothEdge(rightRes)

        fun interp(arr: FloatArray, t: Float): Float {
            val pos = t.coerceIn(0f, 1f) * (arr.size - 1)
            val i0 = pos.toInt().coerceAtMost(arr.size - 1)
            val i1 = (i0 + 1).coerceAtMost(arr.size - 1)
            val f = pos - i0
            return arr[i0] * (1f - f) + arr[i1] * f
        }

        val outPx = IntArray(outW * outH)
        val invW = if (outW > 1) 1f / (outW - 1) else 0f
        val invH = if (outH > 1) 1f / (outH - 1) else 0f
        val duTop = FloatArray(outW) { x -> interp(sTop, x * invW) }
        val duBot = FloatArray(outW) { x -> interp(sBot, x * invW) }

        for (y in 0 until outH) {
            val v = y * invH
            val oneMinusV = 1f - v
            val dL = interp(sLeft, v)
            val dR = interp(sRight, v)
            val row = y * outW
            val yd = y.toDouble()
            for (x in 0 until outW) {
                val u = x * invW
                val xd = x.toDouble()
                val denom = H[6] * xd + H[7] * yd + 1.0
                val dxShift = (1f - u) * dL + u * dR
                val dyShift = oneMinusV * duTop[x] + v * duBot[x]
                val sx = (H[0] * xd + H[1] * yd + H[2]) / denom + dxShift
                val sy = (H[3] * xd + H[4] * yd + H[5]) / denom + dyShift
                outPx[row + x] = sampleBilinear(argb, w, h, sx, sy)
            }
        }
        return StraightenedPage(outPx, outW, outH)
    }

    /**
     * Removes stray dark/coloured wood/desk wedges and strips touching the outermost 3-pixel border
     * after warping/cleaning, while preserving thin 1–2 px printed table lines touching an edge.
     * Flood-fill stays strictly inside the outer 6% margin and discards any component larger than
     * 6% of total pixels so real document content is never touched.
     */
    fun cleanBorderArtifactsInPlace(argb: IntArray, w: Int, h: Int) {
        if (w < 24 || h < 24 || argb.size < w * h) return
        val n = w * h
        val mx = maxOf(8, (w * 0.06f).toInt())
        val my = maxOf(8, (h * 0.06f).toInt())
        val maxComp = (n * 0.06f).toInt().coerceAtLeast(1)
        val visited = BooleanArray(n)
        val queue = IntArray(minOf(n, maxComp + 16))
        val white = (0xFF shl 24) or 0x00FFFFFF

        fun lumOf(p: Int): Int {
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            return (r * 299 + g * 587 + b * 114) / 1000
        }

        fun satOf(p: Int): Int {
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val mxC = if (r > g) (if (r > b) r else b) else (if (g > b) g else b)
            val mnC = if (r < g) (if (r < b) r else b) else (if (g < b) g else b)
            return if (mxC > 0) ((mxC - mnC) * 255) / mxC else 0
        }

        fun isNonWhite(p: Int): Boolean = lumOf(p) < 215 || satOf(p) > 28

        // Thin 1–2 px printed table lines cover <= 67% of their 3x3 neighbourhood (3/9 or 6/9);
        // solid wood/desk strips and corner wedges cover >= 70% (7/9 interior, 5/6 edge). The
        // final 1-px halo pass cleans the outermost row of each removed strip/wedge.
        fun isSolidBorderPixel(x: Int, y: Int): Boolean {
            if (!isNonWhite(argb[y * w + x])) return false
            var count = 0
            var total = 0
            val y0 = if (y > 0) y - 1 else 0
            val y1 = if (y + 1 < h) y + 1 else h - 1
            val x0 = if (x > 0) x - 1 else 0
            val x1 = if (x + 1 < w) x + 1 else w - 1
            for (ny in y0..y1) {
                val nr = ny * w
                for (nx in x0..x1) {
                    total++
                    if (isNonWhite(argb[nr + nx])) count++
                }
            }
            return count * 10 >= total * 7
        }

        fun inMargin(x: Int, y: Int): Boolean =
            x < mx || x >= w - mx || y < my || y >= h - my

        fun flood(startX: Int, startY: Int) {
            val start = startY * w + startX
            if (visited[start] || !isSolidBorderPixel(startX, startY)) return
            var head = 0
            var tail = 0
            var aborted = false
            visited[start] = true
            queue[tail++] = start
            while (head < tail) {
                val idx = queue[head++]
                val ix = idx % w
                val iy = idx / w
                if (ix > 0 && inMargin(ix - 1, iy)) {
                    val ni = idx - 1
                    if (!visited[ni] && isSolidBorderPixel(ix - 1, iy)) {
                        if (tail >= maxComp) { aborted = true; break }
                        visited[ni] = true; queue[tail++] = ni
                    }
                }
                if (ix + 1 < w && inMargin(ix + 1, iy)) {
                    val ni = idx + 1
                    if (!visited[ni] && isSolidBorderPixel(ix + 1, iy)) {
                        if (tail >= maxComp) { aborted = true; break }
                        visited[ni] = true; queue[tail++] = ni
                    }
                }
                if (iy > 0 && inMargin(ix, iy - 1)) {
                    val ni = idx - w
                    if (!visited[ni] && isSolidBorderPixel(ix, iy - 1)) {
                        if (tail >= maxComp) { aborted = true; break }
                        visited[ni] = true; queue[tail++] = ni
                    }
                }
                if (iy + 1 < h && inMargin(ix, iy + 1)) {
                    val ni = idx + w
                    if (!visited[ni] && isSolidBorderPixel(ix, iy + 1)) {
                        if (tail >= maxComp) { aborted = true; break }
                        visited[ni] = true; queue[tail++] = ni
                    }
                }
            }
            if (aborted) return
            for (k in 0 until tail) {
                val idx = queue[k]
                argb[idx] = white
                // Clean 1-pixel non-white anti-aliasing halo right next to removed strip/wedge.
                val ix = idx % w
                val iy = idx / w
                for (dy in -1..1) {
                    val ny = iy + dy
                    if (ny !in 0 until h) continue
                    for (dx in -1..1) {
                        val nx = ix + dx
                        if (nx !in 0 until w || !inMargin(nx, ny)) continue
                        val ni = ny * w + nx
                        if (argb[ni] != white && isNonWhite(argb[ni]) && !isSolidBorderPixel(nx, ny)) {
                            argb[ni] = white
                        }
                    }
                }
            }
        }

        for (y in 0 until h) {
            if (y < 3 || y >= h - 3) {
                for (x in 0 until w) flood(x, y)
            } else {
                for (x in 0 until 3) flood(x, y)
                for (x in (w - 3) until w) flood(x, y)
            }
        }

        // Remove tiny isolated dark/bag specks living entirely inside the outermost 1.5% strip.
        val speckStrip = maxOf(6, (minOf(w, h) * 0.015f).toInt())
        val sVis = BooleanArray(w * h)
        val sQueue = IntArray(200)
        fun inOuterStrip(x: Int, y: Int): Boolean =
            x < speckStrip || x >= w - speckStrip || y < speckStrip || y >= h - speckStrip
        for (y in 0 until h) {
            val yOuter = y < speckStrip || y >= h - speckStrip
            for (x in 0 until w) {
                if (!yOuter && x >= speckStrip && x < w - speckStrip) continue
                val start = y * w + x
                if (sVis[start] || argb[start] == white || !isNonWhite(argb[start])) continue
                var head = 0
                var tail = 0
                var touchesInterior = false
                var tooBig = false
                var minX = x; var maxX = x; var minY = y; var maxY = y
                sVis[start] = true
                sQueue[tail++] = start
                while (head < tail) {
                    val idx = sQueue[head++]
                    val ix = idx % w
                    val iy = idx / w
                    if (ix < minX) minX = ix
                    if (ix > maxX) maxX = ix
                    if (iy < minY) minY = iy
                    if (iy > maxY) maxY = iy
                    for (d in 0 until 4) {
                        val nx = ix + when (d) { 0 -> -1; 1 -> 1; else -> 0 }
                        val ny = iy + when (d) { 2 -> -1; 3 -> 1; else -> 0 }
                        if (nx !in 0 until w || ny !in 0 until h) continue
                        val ni = ny * w + nx
                        if (argb[ni] == white || !isNonWhite(argb[ni])) continue
                        if (!inOuterStrip(nx, ny)) { touchesInterior = true; continue }
                        if (sVis[ni]) continue
                        if (tail >= sQueue.size || tail >= 140) { tooBig = true; break }
                        sVis[ni] = true
                        sQueue[tail++] = ni
                    }
                    if (tooBig) break
                }
                if (!tooBig && !touchesInterior && maxOf(maxX - minX + 1, maxY - minY + 1) <= 18) {
                    for (k in 0 until tail) argb[sQueue[k]] = white
                }
            }
        }
    }

    /**
     * Straightens internal tilted/wavy text rows caused by 3D paper curl on a soft surface (e.g.,
     * a bag or bed). Uses 10 horizontal bands with full vertical row sampling (`stepY = 1`) and a
     * projection-profile angle search (`-6°..+6°`, `0.25°` steps). Stamp-only bands that do not
     * beat `0°` by >12% are interpolated smoothly from confident text bands.
     */
    fun deskewTextBandsInPlace(argb: IntArray, w: Int, h: Int) {
        if (w < 80 || h < 120 || argb.size < w * h) return
        val bands = 10
        val bh = h / bands
        if (bh < 12) return

        val rawAngles = DoubleArray(bands)
        val confident = BooleanArray(bands)
        val centers = DoubleArray(bands)
        val stepX = maxOf(1, maxOf(w, h) / 450)
        val xMin = w / 20
        val xMax = w - w / 20
        val halfW = w * 0.5
        val pad = maxOf(40, w / 10)
        val histLen = bh / 2 + pad * 2 + 4
        val hist = IntArray(histLen)

        fun lumOf(p: Int): Int =
            (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000

        for (b in 0 until bands) {
            val y0 = b * bh
            val y1 = if (b == bands - 1) h else (b + 1) * bh
            centers[b] = (y0 + y1) * 0.5
            val cap = ((xMax - xMin + stepX - 1) / stepX) * (y1 - y0) + 16
            val xs = IntArray(cap)
            val ys = IntArray(cap)
            var n = 0
            // stepY MUST stay 1 to avoid even-row projection aliasing on thin horizontal text/rules.
            for (y in y0 until y1) {
                val row = y * w
                var x = xMin
                while (x < xMax) {
                    if (lumOf(argb[row + x]) < 170 && n < cap) {
                        xs[n] = x - w / 2
                        ys[n] = y - y0
                        n++
                    }
                    x += stepX
                }
            }
            if (n < 40) continue

            var bestAngle = 0.0
            var bestScore = -1.0
            var zeroScore = 1.0
            for (a in -24..24) {
                val deg = a * 0.25
                val tanA = kotlin.math.tan(Math.toRadians(deg))
                hist.fill(0)
                for (i in 0 until n) {
                    val py = kotlin.math.round((ys[i] - xs[i] * tanA) / 2.0).toInt() + pad
                    if (py in 0 until histLen) hist[py]++
                }
                var score = 0.0
                for (v in hist) score += v.toDouble() * v
                if (a == 0) zeroScore = score.coerceAtLeast(1.0)
                score *= (1.0 - kotlin.math.abs(deg) * 0.002)
                if (score > bestScore) {
                    bestScore = score
                    bestAngle = deg
                }
            }
            val bins = maxOf(1, (y1 - y0) / 2)
            val uniformScore = (n.toDouble() * n) / bins
            if (n >= 80 && bestScore > uniformScore * 1.6) {
                // Keep already-level horizontal text bands anchored at 0° instead of overwriting
                // them with a neighbouring band's tilt during interpolation.
                confident[b] = true
                rawAngles[b] = if (bestScore > zeroScore * 1.08) bestAngle else 0.0
            }
        }

        // Fill unconfident bands (e.g., blank or stamp-only bands) from nearest confident neighbours.
        val filled = DoubleArray(bands)
        if (!confident.any { it }) return
        for (i in 0 until bands) {
            if (confident[i]) {
                filled[i] = rawAngles[i]
                continue
            }
            var prev = i - 1
            while (prev >= 0 && !confident[prev]) prev--
            var next = i + 1
            while (next < bands && !confident[next]) next++
            filled[i] = when {
                prev >= 0 && next < bands -> {
                    val t = (i - prev).toDouble() / (next - prev)
                    rawAngles[prev] * (1.0 - t) + rawAngles[next] * t
                }
                prev >= 0 -> rawAngles[prev]
                next < bands -> rawAngles[next]
                else -> 0.0
            }
        }

        // Smooth with 3-tap median followed by [0.25, 0.5, 0.25].
        val med = DoubleArray(bands) { i ->
            val a = filled[(i - 1).coerceAtLeast(0)]
            val b = filled[i]
            val c = filled[(i + 1).coerceAtMost(bands - 1)]
            maxOf(minOf(a, b), minOf(maxOf(a, b), c))
        }
        val smooth = DoubleArray(bands) { i ->
            val a = med[(i - 1).coerceAtLeast(0)]
            val b = med[i]
            val c = med[(i + 1).coerceAtMost(bands - 1)]
            0.25 * a + 0.5 * b + 0.25 * c
        }

        if (smooth.maxOf { kotlin.math.abs(it) } < 0.45) return

        val src = argb.copyOf()
        for (y in 0 until h) {
            val deg = when {
                y <= centers[0] -> smooth[0]
                y >= centers[bands - 1] -> smooth[bands - 1]
                else -> {
                    var v = smooth[0]
                    for (b in 0 until bands - 1) {
                        if (y <= centers[b + 1]) {
                            val t = (y - centers[b]) / (centers[b + 1] - centers[b])
                            v = smooth[b] * (1.0 - t) + smooth[b + 1] * t
                            break
                        }
                    }
                    v
                }
            }
            val tanA = kotlin.math.tan(Math.toRadians(deg))
            val row = y * w
            for (x in 0 until w) {
                val sy = y + (x - halfW) * tanA
                argb[row + x] = sampleBilinear(src, w, h, x.toDouble(), sy)
            }
        }
    }

    private fun sampleBilinear(px: IntArray, w: Int, h: Int, x: Double, y: Double): Int {
        if (x < 0.0 || y < 0.0 || x >= w - 1 || y >= h - 1) return (0xFF shl 24) or 0x00FFFFFF
        val x0 = x.toInt()
        val y0 = y.toInt()
        val fx = x - x0
        val fy = y - y0
        val w00 = (1.0 - fx) * (1.0 - fy)
        val w10 = fx * (1.0 - fy)
        val w01 = (1.0 - fx) * fy
        val w11 = fx * fy
        val row0 = y0 * w + x0
        val row1 = row0 + w
        val c00 = px[row0]; val c10 = px[row0 + 1]
        val c01 = px[row1]; val c11 = px[row1 + 1]
        val r = (((c00 shr 16) and 0xFF) * w00 + ((c10 shr 16) and 0xFF) * w10 +
            ((c01 shr 16) and 0xFF) * w01 + ((c11 shr 16) and 0xFF) * w11).toInt().coerceIn(0, 255)
        val g = (((c00 shr 8) and 0xFF) * w00 + ((c10 shr 8) and 0xFF) * w10 +
            ((c01 shr 8) and 0xFF) * w01 + ((c11 shr 8) and 0xFF) * w11).toInt().coerceIn(0, 255)
        val b = ((c00 and 0xFF) * w00 + (c10 and 0xFF) * w10 +
            (c01 and 0xFF) * w01 + (c11 and 0xFF) * w11).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun solveHomography(s: DoubleArray, d: DoubleArray): DoubleArray? {
        val a = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val sx = s[i * 2]; val sy = s[i * 2 + 1]
            val dx = d[i * 2]; val dy = d[i * 2 + 1]
            a[i * 2] = doubleArrayOf(sx, sy, 1.0, 0.0, 0.0, 0.0, -dx * sx, -dx * sy, dx)
            a[i * 2 + 1] = doubleArrayOf(0.0, 0.0, 0.0, sx, sy, 1.0, -dy * sx, -dy * sy, dy)
        }
        for (col in 0 until 8) {
            var piv = col
            for (r in col + 1 until 8) if (kotlin.math.abs(a[r][col]) > kotlin.math.abs(a[piv][col])) piv = r
            if (kotlin.math.abs(a[piv][col]) < 1e-10) return null
            val tmp = a[col]; a[col] = a[piv]; a[piv] = tmp
            val div = a[col][col]
            for (j in col until 9) a[col][j] /= div
            for (r in 0 until 8) if (r != col) {
                val f = a[r][col]
                for (j in col until 9) a[r][j] -= f * a[col][j]
            }
        }
        return DoubleArray(8) { i -> a[i][8] }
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

    private fun detectPageQuad(argb: IntArray, w: Int, h: Int): FloatArray? =
        detectPageRegion(argb, w, h)?.quad

    /**
     * Stage A: finds a paper sheet resting on a contrasting background (dark/wooden/coloured desk).
     * Downscales to <= 200 px max side so it runs in a few milliseconds on any phone.
     */
    private fun detectPageRegion(argb: IntArray, w: Int, h: Int): PageRegion? {
        val maxSide = maxOf(w, h)
        val scale = if (maxSide > 200) 200f / maxSide else 1f
        val gw = (w * scale).toInt().coerceIn(24, w)
        val gh = (h * scale).toInt().coerceIn(24, h)
        val gn = gw * gh
        val rs = IntArray(gn)
        val gs = IntArray(gn)
        val bs = IntArray(gn)
        val lum = IntArray(gn)
        val skin = BooleanArray(gn)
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
                skin[i] = isSkinTone(r, g, b)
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
                // Ignore fingers/thumbs on the border so they do not shift the desk colour.
                if (skin[i]) continue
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
                if (skin[i]) continue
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
            // Skin/thumb overlapping the page edge is not part of the paper shape.
            if (skin[i]) continue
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
        return if (nearFull) null else PageRegion(gw, gh, label, bestLabel, candidate)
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

        // 0 = light paper, 1 = dark content, 2 = ignored scanner-border artifact.
        var darkTotal = 0
        for (i in 0 until n) {
            val dark = (lum[i].toInt() and 0xFF) < threshold
            lum[i] = if (dark) 1 else 0
            if (dark) darkTotal++
        }
        if (darkTotal == 0) return null
        if (darkTotal.toLong() * 100 >= n.toLong() * 80) return null

        // Scanner apps often leave a dark desk/ADF background strip along one or more edges,
        // sometimes behind a 1-2 px white frame. Flood-fill dark pixels connected to the outer
        // frame (within an outer band, so real table lines crossing the edge survive) and ignore
        // them while measuring the document content.
        val band = maxOf(8, (minOf(w, h) * 0.08f).toInt()).coerceAtMost(minOf(w, h))
        val seed = maxOf(4, (minOf(w, h) * 0.006f).toInt()).coerceAtMost(band)
        val innerW = (w - 2 * band).coerceAtLeast(0)
        val innerH = (h - 2 * band).coerceAtLeast(0)
        val bandArea = (n.toLong() - innerW.toLong() * innerH).coerceIn(1L, n.toLong()).toInt()
        val queue = IntArray(bandArea)
        var head = 0
        var tail = 0

        fun seedIfDark(x: Int, y: Int) {
            val idx = y * w + x
            if (lum[idx].toInt() == 1) {
                lum[idx] = 2
                queue[tail++] = idx
            }
        }

        for (y in 0 until minOf(seed, h)) for (x in 0 until w) seedIfDark(x, y)
        if (h > seed) for (y in h - seed until h) for (x in 0 until w) seedIfDark(x, y)
        for (y in 0 until h) {
            for (x in 0 until minOf(seed, w)) seedIfDark(x, y)
            if (w > seed) for (x in w - seed until w) seedIfDark(x, y)
        }

        fun inBand(px: Int, py: Int) =
            px < band || py < band || px >= w - band || py >= h - band

        while (head < tail) {
            val idx = queue[head++]
            val x = idx % w
            val y = idx / w
            if (x > 0 && inBand(x - 1, y)) {
                val ni = idx - 1
                if (lum[ni].toInt() == 1) { lum[ni] = 2; queue[tail++] = ni }
            }
            if (x + 1 < w && inBand(x + 1, y)) {
                val ni = idx + 1
                if (lum[ni].toInt() == 1) { lum[ni] = 2; queue[tail++] = ni }
            }
            if (y > 0 && inBand(x, y - 1)) {
                val ni = idx - w
                if (lum[ni].toInt() == 1) { lum[ni] = 2; queue[tail++] = ni }
            }
            if (y + 1 < h && inBand(x, y + 1)) {
                val ni = idx + w
                if (lum[ni].toInt() == 1) { lum[ni] = 2; queue[tail++] = ni }
            }
        }

        val rowCount = IntArray(h)
        var anyDark = false
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if (lum[row + x].toInt() == 1) {
                    rowCount[y]++
                    anyDark = true
                }
            }
        }
        if (!anyDark) return null
        val minRowDark = maxOf(2, w / 250)
        val minColDark = maxOf(2, h / 250)
        val gap = maxOf(8, (maxOf(w, h) * 0.02f).toInt())

        fun buildGroups(counts: IntArray, minCount: Int): List<IntArray> {
            val groups = ArrayList<IntArray>()
            var start = -1
            var last = -1
            var mass = 0
            for (i in counts.indices) {
                if (counts[i] < minCount) continue
                if (start < 0) {
                    start = i; last = i; mass = counts[i]
                } else if (i - last <= gap) {
                    last = i; mass += counts[i]
                } else {
                    groups.add(intArrayOf(start, last, mass))
                    start = i; last = i; mass = counts[i]
                }
            }
            if (start >= 0) groups.add(intArrayOf(start, last, mass))
            return groups
        }

        // Detached scanner shadow lines / desk slivers near the frame edge form tiny clusters
        // apart from the main document. Drop clusters smaller than 0.1% of the largest one for
        // any noise, and small (<2.5%) clusters sitting entirely in the outer 6% edge zone.
        fun meaningfulGroups(groups: List<IntArray>, dim: Int): List<IntArray> {
            if (groups.isEmpty()) return groups
            var maxMass = 0
            for (g in groups) if (g[2] > maxMass) maxMass = g[2]
            val kept = ArrayList<IntArray>()
            for (g in groups) {
                val mass = g[2].toLong()
                if (mass * 1000L < maxMass.toLong()) continue
                val inEdgeZone = g[1] < dim * 0.06f || g[0] >= dim * 0.94f
                if (inEdgeZone && mass * 200L < maxMass.toLong() * 5L) continue
                kept.add(g)
            }
            if (kept.isEmpty()) {
                var best = groups[0]
                for (g in groups) if (g[2] > best[2]) best = g
                kept.add(best)
            }
            return kept
        }

        val rowGroups = meaningfulGroups(buildGroups(rowCount, minRowDark), h)
        var top: Int
        var bottom: Int
        if (rowGroups.isEmpty()) {
            // Fall back to any dark pixel when content is very thin (e.g., 1px line).
            top = (0 until h).first { rowCount[it] >= 1 }
            bottom = (h - 1 downTo 0).first { rowCount[it] >= 1 }
        } else {
            top = h - 1
            bottom = 0
            for (g in rowGroups) {
                if (g[0] < top) top = g[0]
                if (g[1] > bottom) bottom = g[1]
            }
        }

        // Restrict column measurement to kept rows so side artifacts in detached top/bottom
        // bands cannot widen the crop, while side ink/notes aligned with real content survive.
        val colCount = IntArray(w)
        for (y in top..bottom) {
            val row = y * w
            for (x in 0 until w) {
                if (lum[row + x].toInt() == 1) colCount[x]++
            }
        }
        val colGroups = meaningfulGroups(buildGroups(colCount, minColDark), w)
        var left: Int
        var right: Int
        if (colGroups.isEmpty()) {
            left = (0 until w).firstOrNull { colCount[it] >= 1 } ?: -1
            right = (w - 1 downTo 0).firstOrNull { colCount[it] >= 1 } ?: -1
            if (left < 0 || right < left) {
                left = (0 until w).first { colCount[it] >= 1 }
                right = (w - 1 downTo 0).first { colCount[it] >= 1 }
            }
        } else {
            left = w - 1
            right = 0
            for (g in colGroups) {
                if (g[0] < left) left = g[0]
                if (g[1] > right) right = g[1]
            }
        }
        if (top < 0 || bottom < top || left < 0 || right < left) return null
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
