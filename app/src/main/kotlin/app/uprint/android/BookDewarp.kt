package app.uprint.android

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/** Spine position (0..1) and curve strength (0 = off, 1 = strong) for book-page unrolling. */
data class DewarpParams(val spineX: Float = 0.5f, val curvature: Float = 0f, val auto: Boolean = false)

/**
 * Automatic page straightening detected from the page content itself: curved text baselines
 * (dy as a quadratic in x) and vertically bent rules/spine folds (dx as a quadratic in y), plus
 * an optional cylindrical spine unroll when a broad spine shadow is found. All displacements are
 * in full-resolution pixels.
 */
internal data class AutoDewarp(
    val spineX: Float = 0.5f,
    val curvature: Float = 0f,
    val dyA: Float = 0f,
    val dyB: Float = 0f,
    val dxA: Float = 0f,
    val dxB: Float = 0f,
) {
    val hasCurve: Boolean get() = abs(dyA) + abs(dyB) > 0.01f || abs(dxA) + abs(dxB) > 0.01f
    val hasWarp: Boolean get() = hasCurve || curvature > 0.001f
}

/**
 * Unrolls the curve of a photographed book page around a vertical spine.
 * A photographed page is foreshortened towards its edges, so the source column for an output
 * column is sampled along the cylinder projection sin(u * theta) / sin(theta). Pure pixel math:
 * it has no Android dependency and is tested on the JVM.
 *
 * Also provides fully automatic curve/fold detection from text-line contour profiles and a
 * lightweight 2D mesh-grid warp (no native OpenCV / large model needed; runs in a few ms on a
 * downscaled analysis grid).
 */
object BookDewarp {
    /** Maximum half-angle in radians at curvature = 1 (kept below pi/2 so the mapping is monotonic). */
    private const val MAX_ANGLE = 1.4f

    /** Source column for each output column: identity at curvature 0, the spine maps to itself. */
    internal fun columnMap(w: Int, spineX: Float, curvature: Float): FloatArray {
        if (w < 2) return FloatArray(w) { it.toFloat() }
        val spine = spineX.coerceIn(0.05f, 0.95f) * (w - 1)
        val left = spine.coerceAtLeast(1f)
        val right = ((w - 1) - spine).coerceAtLeast(1f)
        val thetaMax = curvature.coerceIn(0f, 1f) * MAX_ANGLE
        return FloatArray(w) { x ->
            val span = if (x >= spine) right else left
            val u = (x - spine) / span
            val offset = if (thetaMax < 1e-4f) u * span else (sin(u * thetaMax) / sin(thetaMax)) * span
            (spine + offset).coerceIn(0f, (w - 1).toFloat())
        }
    }

    /** Warps [src] (ARGB, w x h) in place and returns it. One extra row is allocated, not a full copy. */
    fun warp(src: IntArray, w: Int, h: Int, spineX: Float, curvature: Float): IntArray {
        if (curvature <= 0.001f || w < 3 || h < 1) return src
        val map = columnMap(w, spineX, curvature)
        val row = IntArray(w)
        for (y in 0 until h) {
            val base = y * w
            System.arraycopy(src, base, row, 0, w)
            for (x in 0 until w) {
                val sx = map[x]
                val x0 = floor(sx).toInt().coerceIn(0, w - 1)
                val x1 = (x0 + 1).coerceAtMost(w - 1)
                val t = (sx - x0).coerceIn(0f, 1f)
                src[base + x] = lerp(row[x0], row[x1], t)
            }
        }
        return src
    }

    /** Android wrapper: a new bitmap, or [bitmap] itself when nothing needs warping. */
    fun warpBitmap(bitmap: Bitmap, params: DewarpParams): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 3 || h < 1) return bitmap
        if (!params.auto && params.curvature <= 0.001f) return bitmap
        val px = IntArray(w * h)
        bitmap.getPixels(px, 0, w, 0, 0, w, h)
        if (params.auto) {
            val warped = autoWarp(px, w, h)
            if (warped != null) {
                val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                out.setPixels(warped, 0, w, 0, 0, w, h)
                return out
            }
            // Auto found nothing confident: fall back to the manual curve only if one is set.
            if (params.curvature <= 0.001f) return bitmap
        }
        warp(px, w, h, params.spineX, params.curvature)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    /**
     * Zero-touch automatic dewarp: analyses a small grid copy of [src], detects curved text
     * baselines and vertical fold bends, and returns a warped copy, or null when the page is
     * already flat / has too little text to judge. The original array is left untouched.
     */
    fun autoWarp(src: IntArray, w: Int, h: Int): IntArray? {
        val det = detectAuto(src, w, h) ?: return null
        if (!det.hasWarp) return null
        return meshWarp(src, w, h, det)
    }

    /** In-place variant of [autoWarp]. Returns true only when the page was actually warped. */
    fun autoWarpInPlace(src: IntArray, w: Int, h: Int): Boolean {
        val out = autoWarp(src, w, h) ?: return false
        System.arraycopy(out, 0, src, 0, w * h)
        return true
    }

    /** True when automatic analysis finds a confident curve/fold/spine on this page. */
    fun hasAutoCurve(src: IntArray, w: Int, h: Int): Boolean =
        detectAuto(src, w, h)?.hasWarp == true

    /**
     * Automatic contour analysis on an analysis grid (longest side <= 220 px):
     * - horizontal text-line profiles per column chunk give a vertical displacement dy(x);
     * - vertical/table-line profiles per row chunk give a horizontal displacement dx(y);
     *   a smooth quadratic is fitted to each and applied only when its amplitude is significant
     *   (so flat typeset pages are never distorted).
     * - a broad, neutral vertical luminance valley near the centre is detected as a book spine.
     */
    internal fun detectAuto(argb: IntArray, w: Int, h: Int): AutoDewarp? {
        if (w < 24 || h < 24 || argb.size < w * h) return null
        val maxSide = 220f
        val scale = if (maxOf(w, h) > maxSide) maxSide / maxOf(w, h) else 1f
        val gw = (w * scale).toInt().coerceIn(24, w)
        val gh = (h * scale).toInt().coerceIn(24, h)
        val gn = gw * gh
        val lum = IntArray(gn)
        for (gy in 0 until gh) {
            val sy = (gy.toLong() * h / gh).toInt().coerceIn(0, h - 1)
            val srow = sy * w
            val drow = gy * gw
            for (gx in 0 until gw) {
                val sx = (gx.toLong() * w / gw).toInt().coerceIn(0, w - 1)
                val p = argb[srow + sx]
                lum[drow + gx] = (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
            }
        }
        // Integral image for adaptive paper background.
        val iw = gw + 1
        val integral = LongArray(iw * (gh + 1))
        for (y in 0 until gh) {
            var rowSum = 0L
            for (x in 0 until gw) {
                rowSum += lum[y * gw + x]
                integral[(y + 1) * iw + (x + 1)] = integral[y * iw + (x + 1)] + rowSum
            }
        }
        val radius = maxOf(2, minOf(gw, gh) / 18)
        val ink = BooleanArray(gn)
        var inkCount = 0
        val marginX = maxOf(2, gw / 28)
        val marginY = maxOf(2, gh / 28)
        for (y in 0 until gh) {
            val y0 = (y - radius).coerceAtLeast(0)
            val y1 = (y + radius).coerceAtMost(gh - 1)
            for (x in 0 until gw) {
                if (x < marginX || x >= gw - marginX || y < marginY || y >= gh - marginY) continue
                val x0 = (x - radius).coerceAtLeast(0)
                val x1 = (x + radius).coerceAtMost(gw - 1)
                val sum = integral[(y1 + 1) * iw + (x1 + 1)] - integral[y0 * iw + (x1 + 1)] -
                    integral[(y1 + 1) * iw + x0] + integral[y0 * iw + x0]
                val count = (y1 - y0 + 1) * (x1 - x0 + 1)
                val bg = sum.toFloat() / count
                val v = lum[y * gw + x]
                if (bg > 95f && v < 208 && v * 100f < bg * 82f) {
                    ink[y * gw + x] = true
                    inkCount++
                }
            }
        }
        if (inkCount < maxOf(24, gn / 300) || inkCount > gn / 2) return null

        // --- Horizontal text lines -> vertical displacement dy(x) -------------------------
        val dy = detectAxisCurve(
            ink, gw, gh, chunks = 12, alongRows = true,
            verticalChunk = true, minInk = maxOf(6, inkCount / 60),
            maxShiftPerChunkBudget = gh * 0.035f,
        )
        val dyA = (dy?.get(0) ?: 0f) * (h.toFloat() / gh)
        val dyB = (dy?.get(1) ?: 0f) * (h.toFloat() / gh)
        val dyValid = dy != null && maxOf(abs(dyA - dyB), abs(dyA + dyB)) >= maxOf(1.5f, h * 0.008f) &&
            maxOf(abs(dyA - dyB), abs(dyA + dyB)) <= h * 0.11f

        // --- Vertical rules / fold bends -> horizontal displacement dx(y) -----------------
        val dx = detectAxisCurve(
            ink, gw, gh, chunks = 10, alongRows = false,
            verticalChunk = false, minInk = maxOf(6, inkCount / 50),
            maxShiftPerChunkBudget = gw * 0.035f,
        )
        val dxA0 = dx?.get(0) ?: 0f
        val dxB0 = dx?.get(1) ?: 0f
        val dxA = dxA0 * w.toFloat() / gw
        val dxB = dxB0 * w.toFloat() / gw
        val dxValid = dx != null && maxOf(abs(dxA - dxB), abs(dxA + dxB)) >= maxOf(1.8f, w * 0.010f) &&
            maxOf(abs(dxA - dxB), abs(dxA + dxB)) <= w * 0.10f

        // --- Broad neutral vertical valley near centre -> book spine ----------------------
        var spineX = 0.5f
        var curvature = 0f
        run {
            val col = FloatArray(gw)
            for (x in 0 until gw) {
                var best = 0
                val hist = IntArray(256)
                for (y in gh / 10 until gh - gh / 10) {
                    val p = argb[((y.toLong() * h / gh).toInt().coerceIn(0, h - 1)) * w +
                        (x.toLong() * w / gw).toInt().coerceIn(0, w - 1)]
                    val r = (p shr 16) and 0xFF
                    val g = (p shr 8) and 0xFF
                    val b = p and 0xFF
                    val mx = maxOf(r, g, b); val mn = minOf(r, g, b)
                    val sat = if (mx > 0) (mx - mn) * 255 / mx else 0
                    if (sat < 55) hist[lum[y * gw + x]]++
                }
                // 70th percentile of neutral pixels = local paper brightness.
                var target = 0
                for (v in 0 until 256) target += hist[v]
                target = (target * 70 + 99) / 100
                var acc = 0
                for (v in 0 until 256) {
                    acc += hist[v]
                    if (acc >= target) { best = v; break }
                }
                col[x] = best.toFloat()
            }
            val sm = FloatArray(gw)
            val rad = maxOf(2, gw / 40)
            for (x in 0 until gw) {
                var s = 0f; var c = 0
                for (d in -rad..rad) {
                    val xx = (x + d).coerceIn(0, gw - 1)
                    s += col[xx]; c++
                }
                sm[x] = s / c
            }
            val c0 = (gw * 0.28f).toInt()
            val c1 = (gw * 0.72f).toInt()
            var valley = c0
            for (x in c0..c1) if (sm[x] < sm[valley]) valley = x
            val sideBlocks = ArrayList<Float>()
            for (x in maxOf(0, valley - gw / 8)..minOf(gw - 1, valley + gw / 8)) {
                if (abs(x - valley) >= gw / 28) sideBlocks.add(sm[x])
            }
            val side = if (sideBlocks.isEmpty()) sm[valley] else sideBlocks.sorted()[sideBlocks.size / 2]
            val depth = side - sm[valley]
            var halfWidth = 0
            if (depth > 0f) {
                val half = side - depth * 0.5f
                var l = valley; while (l > 0 && sm[l] < half) l--
                var r = valley; while (r < gw - 1 && sm[r] < half) r++
                halfWidth = r - l
            }
            if (depth >= 9f && halfWidth >= gw * 0.022f && halfWidth <= gw * 0.22f) {
                spineX = valley.toFloat() / (gw - 1).coerceAtLeast(1)
                curvature = ((depth - 5f) / 55f).coerceIn(0.10f, 0.28f)
            }
        }

        if (!dyValid && !dxValid && curvature <= 0f) return null
        return AutoDewarp(
            spineX = spineX,
            curvature = curvature,
            dyA = if (dyValid) dyA else 0f,
            dyB = if (dyValid) dyB else 0f,
            dxA = if (dxValid) dxA else 0f,
            dxB = if (dxValid) dxB else 0f,
        )
    }

    /**
     * Tracks horizontal or vertical ink profiles chunk by chunk and returns quadratic
     * coefficients `[a, b]` for displacement `a*u^2 + b*u` (grid pixels, u in -1..1), or null.
     */
    private fun detectAxisCurve(
        ink: BooleanArray,
        gw: Int,
        gh: Int,
        chunks: Int,
        alongRows: Boolean,
        verticalChunk: Boolean,
        minInk: Int,
        maxShiftPerChunkBudget: Float,
    ): FloatArray? {
        // alongRows=true: chunks split columns, profiles run over rows (dy per x).
        // alongRows=false: chunks split rows, profiles run over columns (dx per y).
        val chunkCount = chunks
        val profLen = if (alongRows) gh else gw
        val chunkLen = if (alongRows) gw else gh
        if (chunkCount < 4 || chunkLen < chunkCount || profLen < 8) return null
        val profiles = Array(chunkCount) { IntArray(profLen) }
        val totals = IntArray(chunkCount)
        for (k in 0 until chunkCount) {
            val s0 = k * chunkLen / chunkCount
            val s1 = ((k + 1) * chunkLen) / chunkCount
            for (s in s0 until s1) {
                for (t in 0 until profLen) {
                    val x = if (alongRows) s else t
                    val y = if (alongRows) t else s
                    if (ink[y * gw + x]) {
                        profiles[k][t]++
                        totals[k]++
                    }
                }
            }
        }
        val valid = BooleanArray(chunkCount) { totals[it] >= minInk }
        val offsets = FloatArray(chunkCount) { Float.NaN }
        val center = (0 until chunkCount).filter { valid[it] }.minByOrNull { abs(it - chunkCount / 2) } ?: return null
        offsets[center] = 0f

        fun bestShift(p1: IntArray, p2: IntArray, maxShift: Int): Pair<Int, Float>? {
            if (maxShift < 1) return null
            var e1 = 0.0; var e2 = 0.0
            for (v in p1) e1 += v.toDouble() * v
            for (v in p2) e2 += v.toDouble() * v
            if (e1 <= 0.0 || e2 <= 0.0) return null
            var best = 0
            var bestScore = -1.0
            for (sh in -maxShift..maxShift) {
                val lo = maxOf(0, -sh)
                val hi = minOf(profLen, profLen - sh)
                if (hi - lo < profLen / 3) continue
                var dot = 0.0
                for (y in lo until hi) dot += p1[y].toDouble() * p2[y + sh]
                if (dot > bestScore) { bestScore = dot; best = sh }
            }
            if (bestScore <= 0.0) return null
            val cosine = bestScore / sqrt(e1 * e2)
            // Weak correlation (e.g. unrelated words) is ignored.
            if (cosine < 0.30) return null
            return best to cosine.toFloat()
        }

        // Walk outward from the centre chunk, accumulating relative shifts.
        var lastValid = center
        for (k in center + 1 until chunkCount) {
            if (!valid[k]) continue
            val gap = k - lastValid
            if (gap > 2) break
            val maxShift = maxOf(1, (maxShiftPerChunkBudget * gap).toInt())
            val res = bestShift(profiles[lastValid], profiles[k], maxShift) ?: continue
            offsets[k] = offsets[lastValid] + res.first
            lastValid = k
        }
        lastValid = center
        for (k in center - 1 downTo 0) {
            if (!valid[k]) continue
            val gap = lastValid - k
            if (gap > 2) break
            val maxShift = maxOf(1, (maxShiftPerChunkBudget * gap).toInt())
            // p1 = k (left/upper), p2 = lastValid: shift = d_last - d_k.
            val res = bestShift(profiles[k], profiles[lastValid], maxShift) ?: continue
            offsets[k] = offsets[lastValid] - res.first
            lastValid = k
        }
        val xs = ArrayList<Double>()
        val ys = ArrayList<Double>()
        for (k in 0 until chunkCount) {
            if (offsets[k].isNaN()) continue
            xs.add(2.0 * ((k + 0.5) / chunkCount) - 1.0)
            ys.add(offsets[k].toDouble())
        }
        if (xs.size < 5) return null
        if (xs.max() - xs.min() < 0.8) return null
        // Least-squares quadratic y = a*u^2 + b*u + c.
        var s0 = 0.0; var s1 = 0.0; var s2 = 0.0; var s3 = 0.0; var s4 = 0.0
        var t0 = 0.0; var t1 = 0.0; var t2 = 0.0
        val n = xs.size
        for (i in 0 until n) {
            val u = xs[i]; val y = ys[i]
            val u2 = u * u
            s0 += 1.0; s1 += u; s2 += u2; s3 += u2 * u; s4 += u2 * u2
            t0 += y; t1 += u * y; t2 += u2 * y
        }
        val a3 = doubleArrayOf(
            s4, s3, s2, t2,
            s3, s2, s1, t1,
            s2, s1, s0, t0,
        )
        val coef = solve3(a3) ?: return null
        val a = coef[0]; val b = coef[1]; val c = coef[2]
        // Residual check: reject noisy fits that are not a smooth curve.
        var err = 0.0
        for (i in 0 until n) {
            val u = xs[i]
            val pred = a * u * u + b * u + c
            val d = ys[i] - pred
            err += d * d
        }
        val rms = sqrt(err / n)
        val amp = maxOf(abs(a - b), abs(a + b))
        if (amp < maxOf(0.6, profLen * 0.008)) return null
        if (rms > amp * 0.55 + 0.4) return null
        return floatArrayOf(a.toFloat(), b.toFloat())
    }

    private fun solve3(m: DoubleArray): DoubleArray? {
        // Gaussian elimination with partial pivoting on the 3x4 augmented matrix.
        for (col in 0 until 3) {
            var pivot = col
            for (r in col + 1 until 3) if (abs(m[r * 4 + col]) > abs(m[pivot * 4 + col])) pivot = r
            if (abs(m[pivot * 4 + col]) < 1e-9) return null
            if (pivot != col) for (k in 0 until 4) {
                val t = m[col * 4 + k]; m[col * 4 + k] = m[pivot * 4 + k]; m[pivot * 4 + k] = t
            }
            val piv = m[col * 4 + col]
            for (r in col + 1 until 3) {
                val f = m[r * 4 + col] / piv
                for (k in col until 4) m[r * 4 + k] -= f * m[col * 4 + k]
            }
        }
        val x = DoubleArray(3)
        for (r in 2 downTo 0) {
            var s = m[r * 4 + 3]
            for (k in r + 1 until 3) s -= m[r * 4 + k] * x[k]
            x[r] = s / m[r * 4 + r]
        }
        return x
    }

    /** Applies a 2D mesh-grid warp built from [det] using bilinear source sampling. */
    internal fun meshWarp(src: IntArray, w: Int, h: Int, det: AutoDewarp): IntArray {
        val cells = 8
        val nx = cells + 1
        val ny = cells + 1
        val nodeX = FloatArray(nx * ny)
        val nodeY = FloatArray(nx * ny)
        val colMap = if (det.curvature > 0.001f) columnMap(w, det.spineX, det.curvature) else null
        val wMax = (w - 1).coerceAtLeast(1).toFloat()
        val hMax = (h - 1).coerceAtLeast(1).toFloat()
        for (j in 0 until ny) {
            val v = j.toFloat() / cells
            val yOut = v * hMax
            val vn = 2f * v - 1f
            val dx = det.dxA * vn * vn + det.dxB * vn
            for (i in 0 until nx) {
                val u = i.toFloat() / cells
                val xOut = u * wMax
                val un = 2f * u - 1f
                val dy = det.dyA * un * un + det.dyB * un
                val baseX = if (colMap != null) {
                    val xi = xOut.toInt().coerceIn(0, w - 1)
                    val xf = xOut - xi
                    val x1 = (xi + 1).coerceAtMost(w - 1)
                    colMap[xi] * (1f - xf) + colMap[x1] * xf
                } else xOut
                val n = j * nx + i
                nodeX[n] = baseX + dx
                nodeY[n] = yOut + dy
            }
        }
        val out = IntArray(w * h)
        val xScale = cells.toFloat() / wMax
        val yScale = cells.toFloat() / hMax
        for (y in 0 until h) {
            val gy = y * yScale
            val j0 = gy.toInt().coerceIn(0, cells - 1)
            val ty = gy - j0
            val r0 = j0 * nx
            val r1 = (j0 + 1) * nx
            val row = y * w
            for (x in 0 until w) {
                val gx = x * xScale
                val i0 = gx.toInt().coerceIn(0, cells - 1)
                val tx = gx - i0
                val n00 = r0 + i0; val n10 = n00 + 1
                val n01 = r1 + i0; val n11 = n01 + 1
                val x0 = nodeX[n00] * (1f - tx) + nodeX[n10] * tx
                val x1 = nodeX[n01] * (1f - tx) + nodeX[n11] * tx
                val y0 = nodeY[n00] * (1f - tx) + nodeY[n10] * tx
                val y1 = nodeY[n01] * (1f - tx) + nodeY[n11] * tx
                val sx = x0 * (1f - ty) + x1 * ty
                val sy = y0 * (1f - ty) + y1 * ty
                out[row + x] = sampleBilinear(src, w, h, sx, sy)
            }
        }
        return out
    }

    private fun sampleBilinear(src: IntArray, w: Int, h: Int, x: Float, y: Float): Int {
        val cx = x.coerceIn(0f, (w - 1).toFloat())
        val cy = y.coerceIn(0f, (h - 1).toFloat())
        val x0 = cx.toInt().coerceIn(0, w - 1)
        val y0 = cy.toInt().coerceIn(0, h - 1)
        val x1 = (x0 + 1).coerceAtMost(w - 1)
        val y1 = (y0 + 1).coerceAtMost(h - 1)
        val tx = cx - x0
        val ty = cy - y0
        val a = src[y0 * w + x0]
        val b = src[y0 * w + x1]
        val c = src[y1 * w + x0]
        val d = src[y1 * w + x1]
        val top = lerp(a, b, tx)
        val bot = lerp(c, d, tx)
        return lerp(top, bot, ty)
    }

    private fun lerp(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int): Int {
            val ca = (a ushr shift) and 0xFF
            val cb = (b ushr shift) and 0xFF
            return (ca + (cb - ca) * t).toInt().coerceIn(0, 255)
        }
        return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}
