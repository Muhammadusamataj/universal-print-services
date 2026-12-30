package app.uprint.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentCleanerTest {
    private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or ((r.coerceIn(0, 255)) shl 16) or
        ((g.coerceIn(0, 255)) shl 8) or b.coerceIn(0, 255)

    private fun lum(p: Int) = (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
    private fun sat(p: Int): Int {
        val r = p shr 16 and 0xFF
        val g = p shr 8 and 0xFF
        val b = p and 0xFF
        val mx = maxOf(r, g, b)
        val mn = minOf(r, g, b)
        return if (mx == 0) 0 else (mx - mn) * 255 / mx
    }

    /**
     * 160 synthetic paper photos: 4 lighting patterns x 5 brightness ranges x 4 paper tints x
     * 2 ink layouts (with/without coloured stamps). Paper must turn clean white and ink stay dark.
     */
    @Test
    fun cleansHundredSixtySyntheticDocumentPhotos() {
        val w = 160
        val h = 200
        val lighting = 4
        val brightness = 5
        val tints = listOf(
            Triple(0, 0, 0),
            Triple(10, 3, -8),
            Triple(-6, 2, 9),
            Triple(-8, 8, -4),
        )
        val ranges = listOf(92 to 165, 100 to 190, 115 to 215, 130 to 235, 145 to 245)
        var cases = 0
        for (light in 0 until lighting) for ((lo, hi) in ranges) for ((tr, tg, tb) in tints) for (withStamp in 0..1) {
            val px = IntArray(w * h)
            val ink = BooleanArray(w * h)
            val stamp = BooleanArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                val fx = x.toFloat() / (w - 1)
                val fy = y.toFloat() / (h - 1)
                val f = when (light) {
                    0 -> fx
                    1 -> 1f - fx
                    2 -> fy
                    else -> (1f - fx * 0.55f) * (1f - fy * 0.45f) // corner shadow
                }
                val p = lo + ((hi - lo) * f).toInt()
                var c = argb(p + tr, p + tg, p + tb)
                // Text lines and a diagonal pen stroke.
                val isInk = y in 28..31 || y in 70..73 || y in 120..124 || y in 165..169 ||
                    (x in 20..22 && y in 40..160) ||
                    (y in 95..98 && x in 20 + (y - 95) * 2..24 + (y - 95) * 2)
                if (isInk) {
                    c = argb(22, 22, 22)
                    ink[y * w + x] = true
                }
                if (withStamp == 1 && ((x in 105..145 && y in 135..155) || (x in 35..95 && y in 175..183))) {
                    c = argb(25, 65, 215)
                    stamp[y * w + x] = true
                    ink[y * w + x] = false
                }
                px[y * w + x] = c
            }
            assertTrue("case $cases should be cleaned", DocumentCleaner.cleanInPlace(px, w, h))
            var paperN = 0
            var paperWhite = 0
            var inkN = 0
            var inkDark = 0
            for (i in px.indices) {
                when {
                    stamp[i] -> assertEquals("stamp changed in case $cases", argb(25, 65, 215), px[i])
                    ink[i] -> { inkN++; if (lum(px[i]) < 120) inkDark++ }
                    else -> { paperN++; if (px[i] == argb(255, 255, 255)) paperWhite++ }
                }
            }
            assertTrue("paper not white in case $cases: $paperWhite/$paperN", paperWhite * 100 >= paperN * 90)
            assertTrue("ink faded in case $cases: $inkDark/$inkN", inkDark * 100 >= inkN * 95)
            cases++
        }
        assertEquals(160, cases)
    }

    @Test
    fun colourfulPhotoIsLeftUntouched() {
        val w = 120
        val h = 90
        val px = IntArray(w * h) { i ->
            when ((i % w / 30 + i / w / 30) % 3) {
                0 -> argb(230, 30, 30)
                1 -> argb(30, 220, 30)
                else -> argb(30, 30, 230)
            }
        }
        val before = px.copyOf()
        assertFalse(DocumentCleaner.cleanInPlace(px, w, h))
        assertTrue(before.contentEquals(px))
    }

    @Test
    fun largeSolidDarkAreaStaysDark() {
        val w = 320
        val h = 320
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if (x in 90..230 && y in 90..230) argb(18, 18, 18) else argb(170, 168, 160)
        }
        assertTrue(DocumentCleaner.cleanInPlace(px, w, h))
        assertTrue("dark block turned light: ${lum(px[160 * w + 160])}", lum(px[160 * w + 160]) <= 70)
        assertTrue("paper next to block not white: ${lum(px[40 * w + 40])}", lum(px[40 * w + 40]) >= 240)
    }

    @Test
    fun invalidInputIsRejected() {
        assertFalse(DocumentCleaner.cleanInPlace(IntArray(0), 0, 0))
        assertFalse(DocumentCleaner.cleanInPlace(IntArray(10), 5, 4))
    }

    @Test
    fun autoCropFindsContentWithSafetyMargin() {
        val w = 400
        val h = 500
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if (x in 100..300 && y in 150..350) argb(20, 20, 20) else argb(255, 255, 255)
        }
        val box = DocumentCleaner.autoCrop(px, w, h)
        assertNotNull(box)
        box!!
        assertTrue("left ${box[0]}", box[0] in 1..100)
        assertTrue("top ${box[1]}", box[1] in 1..150)
        assertTrue("right ${box[2]}", box[2] in 301..399)
        assertTrue("bottom ${box[3]}", box[3] in 351..499)
    }

    @Test
    fun autoCropReturnsNullForBlankOrFullPage() {
        val blank = IntArray(200 * 200) { argb(255, 255, 255) }
        assertNull(DocumentCleaner.autoCrop(blank, 200, 200))
        val full = IntArray(200 * 200) { argb(15, 15, 15) }
        assertNull(DocumentCleaner.autoCrop(full, 200, 200))
    }

    @Test
    fun saturatedPaperTintIsStillWhitened() {
        // Warm tinted paper (moderate saturation) with blue ink stamp: paper becomes pure white,
        // stamp keeps its colour.
        val w = 180
        val h = 180
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if (x in 110..160 && y in 110..155) argb(25, 70, 210) else argb(185, 168, 140)
        }
        assertTrue(DocumentCleaner.cleanInPlace(px, w, h))
        assertEquals(argb(255, 255, 255), px[30 * w + 30])
        assertEquals(argb(25, 70, 210), px[130 * w + 130])
        assertTrue(sat(px[130 * w + 130]) > 80)
    }

    /**
     * Regression for a real notebook photo with a very wide lighting range (bright top, deep
     * shadow over the lower two-thirds), faint pencil writing in the bright area, dark ink in the
     * shadow and red printed rules. The old cleaner clamped the shadow background to a high floor,
     * which left grey blotches, and the linear contrast curve left faint pencil almost invisible.
     */
    @Test
    fun heavyShadowPhotoWhitensAllPaperAndStrengthensFaintText() {
        val w = 480
        val h = 320
        val px = IntArray(w * h)
        val pencil = BooleanArray(w * h)
        val shadowInk = BooleanArray(w * h)
        val red = BooleanArray(w * h)
        val redColor = argb(205, 60, 60)
        val white = argb(255, 255, 255)

        fun paperAt(x: Int, y: Int, i: Int): Int {
            val fy = y.toFloat() / (h - 1)
            // 195 at the top -> 82 by mid page -> 66 at the bottom: heavy shadow, still real paper.
            val base = when {
                fy < 0.20f -> 195f - 20f * fy
                fy < 0.42f -> 191f - (fy - 0.20f) / 0.22f * 113f
                else -> 78f - 12f * (fy - 0.42f) / 0.58f
            }
            val noise = ((i * 2654435761L ushr 13) and 7L).toInt() - 3
            val l = (base + noise).toInt()
            return argb(l + 9, l + 3, l - 9) // warm room-light tint
        }

        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            var c = paperAt(x, y, i)
            // Faint pencil strokes in the bright top area: ~74% of the paper brightness.
            if (y in 36..37 || y in 48..49 || y in 60..61) {
                if (x in 60..420) {
                    val p = c
                    val f = 0.74f
                    c = argb(
                        (((p shr 16) and 0xFF) * f).toInt(),
                        (((p shr 8) and 0xFF) * f).toInt(),
                        ((p and 0xFF) * f).toInt(),
                    )
                    pencil[i] = true
                }
            }
            // Dark pen lines in the deep shadow.
            if (y in 205..209 && x in 80..400) {
                c = argb(22, 22, 22)
                shadowInk[i] = true
            }
            // Red printed rules (must stay red and unchanged).
            if (y in 90..93 && x in 20..460) {
                c = redColor
                red[i] = true
            }
            px[i] = c
        }

        val original = px.copyOf()
        assertTrue(DocumentCleaner.cleanInPlace(px, w, h))

        // Paper must become exact white both in the bright top and in the deep shadow (no grey blotches).
        fun whiteShare(y0: Int, y1: Int): Double {
            var n = 0
            var wp = 0
            for (y in y0 until y1) for (x in 20..460) {
                val i = y * w + x
                if (pencil[i] || shadowInk[i] || red[i]) continue
                n++
                if (px[i] == white) wp++
            }
            return wp * 100.0 / n
        }
        assertTrue("bright paper not white: ${whiteShare(8, 28)}%", whiteShare(8, 28) >= 98.0)
        assertTrue("shadowed paper left grey: ${whiteShare(275, 315)}%", whiteShare(275, 315) >= 98.0)

        // Faint pencil must get clearly darker than the original (text improvement, not just paper whitening).
        var pencilBefore = 0L
        var pencilAfter = 0L
        var pencilN = 0
        for (i in px.indices) if (pencil[i]) {
            pencilN++
            pencilBefore += lum(original[i])
            pencilAfter += lum(px[i])
        }
        val before = pencilBefore.toDouble() / pencilN
        val after = pencilAfter.toDouble() / pencilN
        assertTrue("faint pencil was not strengthened: $before -> $after", after <= before - 25.0)

        // Strong ink in shadow stays black.
        var inkN = 0
        var inkDark = 0
        for (i in px.indices) if (shadowInk[i]) {
            inkN++
            if (lum(px[i]) <= 70) inkDark++
        }
        assertEquals(inkN, inkDark)

        // Red printed rules keep their exact colour.
        for (i in px.indices) if (red[i]) assertEquals(redColor, px[i])
    }

    @Test
    fun fadedModeRecoversVeryFaintOldText() {
        // Old paper: very pale pencil (~12% darker than paper) that normal Magic Color treats as
        // paper noise, plus strong ink that must stay black.
        val w = 320
        val h = 140
        val px = IntArray(w * h)
        val faint = BooleanArray(w * h)
        val ink = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val paper = 208 + ((i * 1103515245 + 12345) ushr 16 and 3) - 1 // subtle paper grain
            var c = argb(paper, paper, paper)
            if (y in 30..33 && x in 30..290) {
                val f = 0.88f
                c = argb((paper * f).toInt(), (paper * f).toInt(), (paper * f).toInt())
                faint[i] = true
            }
            if (y in 90..95 && x in 30..290) {
                c = argb(24, 24, 24)
                ink[i] = true
            }
            px[i] = c
        }

        val normal = px.copyOf()
        val faded = px.copyOf()
        assertTrue(DocumentCleaner.cleanInPlace(normal, w, h))
        assertTrue(DocumentCleaner.recoverFadedInPlace(faded, w, h))

        // Normal mode treats 12% darkness as paper noise and whitens it; faded mode brings it back.
        assertTrue("normal mode should whiten faint marks", lum(normal[31 * w + 160]) >= 250)
        val recovered = lum(faded[31 * w + 160])
        assertTrue("faded mode did not recover faint text: $recovered", recovered <= 180)

        // Paper stays white and strong ink stays black in faded mode too.
        var paperN = 0
        var paperWhite = 0
        for (i in faded.indices) {
            if (faint[i] || ink[i]) continue
            paperN++
            if (faded[i] == argb(255, 255, 255)) paperWhite++
        }
        assertTrue("faded mode left paper grey: ${paperWhite * 100 / paperN}%", paperWhite * 100 >= paperN * 97)
        var inkN = 0
        var inkDark = 0
        for (i in faded.indices) if (ink[i]) {
            inkN++
            if (lum(faded[i]) <= 70) inkDark++
        }
        assertEquals(inkN, inkDark)
    }

    @Test
    fun autoModeRecoversFadedOldTextWithoutManualSelection() {
        // Same old page as the faded-mode test: normal Magic Color would treat the faint pencil as
        // paper noise, but the automatic pipeline must notice it and switch to the faded tone itself.
        val w = 320
        val h = 140
        val px = IntArray(w * h)
        val faint = BooleanArray(w * h)
        val ink = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val paper = 208 + ((i * 1103515245 + 12345) ushr 16 and 3) - 1
            var c = argb(paper, paper, paper)
            if (y in 30..33 && x in 30..290) {
                val f = 0.88f
                c = argb((paper * f).toInt(), (paper * f).toInt(), (paper * f).toInt())
                faint[i] = true
            }
            if (y in 90..95 && x in 30..290) {
                c = argb(24, 24, 24)
                ink[i] = true
            }
            px[i] = c
        }

        val manualNormal = px.copyOf()
        val auto = px.copyOf()
        assertTrue(DocumentCleaner.cleanInPlace(manualNormal, w, h))
        assertTrue(DocumentCleaner.autoCleanInPlace(auto, w, h))

        // Manual normal mode whitensthe faint stroke; automatic mode recovers it on its own.
        assertTrue("sanity: normal mode should whiten faint marks", lum(manualNormal[31 * w + 160]) >= 250)
        val recovered = lum(auto[31 * w + 160])
        assertTrue("auto mode did not recover faint text: $recovered", recovered <= 180)

        // Strong ink still black, paper still white.
        assertEquals(0, ink.indices.count { ink[it] && lum(auto[it]) > 70 })
        val paperIdx = (0 until w * h).filter { !faint[it] && !ink[it] }
        val white = paperIdx.count { auto[it] == argb(255, 255, 255) }
        assertTrue("auto mode left paper grey: ${white * 100 / paperIdx.size}%", white * 100 >= paperIdx.size * 97)
    }

    @Test
    fun autoModeMatchesNormalOnCrispTypedPageWithShadowAndGrain() {
        // A normal typed page photographed under a shadow gradient: no isolated faint strokes, so
        // automatic mode must not switch to the faded tone (paper stays clean and identical to normal).
        val w = 260
        val h = 340
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val shade = 120 + (x * 85) / w // dim left, brighter right
            val grain = ((i * 1103515245 + 12345) ushr 16 and 3) - 1
            val g = (shade + grain).coerceIn(0, 255)
            val typedLine = (y in 60..63 || y in 180..183) && x in 25..235
            px[i] = if (typedLine) argb(22, 22, 22) else argb(g, g, g)
        }
        val normal = px.copyOf()
        val auto = px.copyOf()
        assertTrue(DocumentCleaner.cleanInPlace(normal, w, h))
        assertTrue(DocumentCleaner.autoCleanInPlace(auto, w, h))
        assertTrue("auto mode wrongly switched tones on a normal page", normal.contentEquals(auto))
    }

    @Test
    fun autoModeIgnoresBroadGreySmudges() {
        // A wide pale-grey smudge is not thin handwriting: automatic mode must stay on the normal
        // tone so the smudge is whitened instead of kept as grey paper noise.
        val w = 260
        val h = 180
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if (x in 12..34 && y in 20..165) argb(226, 226, 226) else argb(252, 252, 252)
        }
        val normal = px.copyOf()
        val auto = px.copyOf()
        assertTrue(DocumentCleaner.cleanInPlace(normal, w, h))
        assertTrue(DocumentCleaner.autoCleanInPlace(auto, w, h))
        val diffs = normal.indices.filter { normal[it] != auto[it] }
        assertTrue(
            "auto mode changed ${diffs.size} px on a broad smudge, e.g. ${diffs.take(3).map { i -> "(${i % w},${i / w}) ${lum(normal[i])}->${lum(auto[i])}" }}",
            diffs.isEmpty(),
        )
    }

    @Test
    fun autoModeLeavesColourfulPhotosUntouched() {
        val w = 160
        val h = 160
        val px = IntArray(w * h) { i ->
            when (((i % w) / 40 + (i / w) / 40) % 4) {
                0 -> argb(230, 30, 30)
                1 -> argb(30, 220, 30)
                2 -> argb(30, 30, 230)
                else -> argb(240, 210, 20)
            }
        }
        val copy = px.copyOf()
        assertFalse(DocumentCleaner.autoCleanInPlace(px, w, h))
        assertTrue(px.contentEquals(copy))
        assertFalse(DocumentCleaner.looksLikeDocument(px, w, h))
    }

    @Test
    fun autoCropFindsWhitePaperOnDarkDesk() {
        val w = 300
        val h = 400
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if (x in 55..245 && y in 65..335) {
                if (y in 120..124 && x in 80..220) argb(30, 30, 30) else argb(242, 240, 236)
            } else {
                argb(65, 48, 36) // dark wooden desk
            }
        }
        val box = DocumentCleaner.autoCrop(px, w, h)
        assertNotNull("should detect white paper on dark desk", box)
        assertTrue("left off: ${box!![0]}", box[0] in 45..65)
        assertTrue("top off: ${box[1]}", box[1] in 55..75)
        assertTrue("right off: ${box[2]}", box[2] in 235..255)
        assertTrue("bottom off: ${box[3]}", box[3] in 325..345)
    }

    @Test
    fun autoCropIgnoresSinglePixelSpecksOnWhitePage() {
        val w = 300
        val h = 400
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if (x in 80..220 && y in 120..280) argb(25, 25, 25) else argb(255, 255, 255)
        }
        // Single-pixel dust specks in all 4 outer corners.
        px[2 * w + 2] = argb(0, 0, 0)
        px[2 * w + (w - 3)] = argb(0, 0, 0)
        px[(h - 3) * w + 2] = argb(0, 0, 0)
        px[(h - 3) * w + (w - 3)] = argb(0, 0, 0)

        val box = DocumentCleaner.autoCrop(px, w, h)
        assertNotNull("should still crop content despite dust specks", box)
        assertTrue("left hit speck: ${box!![0]}", box[0] in 65..85)
        assertTrue("top hit speck: ${box[1]}", box[1] in 105..125)
        assertTrue("right hit speck: ${box[2]}", box[2] in 215..235)
        assertTrue("bottom hit speck: ${box[3]}", box[3] in 275..295)
    }

    @Test
    fun autoCropIgnoresScannedDarkEdgesBehindThinWhiteFrame() {
        val w = 500
        val h = 600
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            when {
                // Main document text/table lines (sparse enough that the page reads as white).
                x in 100..400 && y in 120..360 && (y % 10) < 6 -> argb(25, 25, 25)
                // Dark scanner/desk strip at the very top, behind a 2 px white frame.
                y in 2..25 -> argb(60, 45, 30)
                // Detached thin scanner shadow line near the bottom edge.
                y in 575..576 && x in 100..400 -> argb(35, 35, 38)
                else -> argb(255, 255, 255)
            }
        }
        val box = DocumentCleaner.autoCrop(px, w, h)
        assertNotNull("scanned page should auto-crop instead of reporting no edges", box)
        assertTrue("left: ${box!![0]}", box[0] in 85..110)
        assertTrue("top: ${box[1]}", box[1] in 100..121)
        assertTrue("right: ${box[2]}", box[2] in 401..420)
        assertTrue("bottom: ${box[3]}", box[3] in 361..380)
    }

    @Test
    fun autoCropKeepsTitleAndSideNotesSeparatedFromMainBlock() {
        val w = 500
        val h = 500
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            when {
                // Title near the top, separated from the body by a white gap.
                x in 180..320 && y in 50..68 -> argb(30, 30, 30)
                // Main body text lines (sparse so the page still reads as white paper).
                x in 90..390 && y in 140..350 && (y % 14) < 4 -> argb(25, 25, 25)
                // Small handwritten note/ink at the side, aligned with the body rows.
                x in 440..462 && y in 190..230 -> argb(35, 55, 140)
                else -> argb(255, 255, 255)
            }
        }
        val box = DocumentCleaner.autoCrop(px, w, h)
        assertNotNull(box)
        box!!
        assertTrue("title cropped off, top=${box[1]}", box[1] in 35..65)
        assertTrue("side note cropped off, right=${box[2]}", box[2] in 463..480)
        assertTrue("bottom=${box[3]}", box[3] in 351..370)
    }

    @Test
    fun detectQuadFindsTiltedPageOnDarkTable() {
        val w = 300
        val h = 360
        // Trapezoid corners (pixel space): TL(70,60), TR(230,75), BR(255,300), BL(45,285)
        val poly = listOf(70f to 60f, 230f to 75f, 255f to 300f, 45f to 285f)
        fun inside(px: Float, py: Float): Boolean {
            for (i in poly.indices) {
                val (ax, ay) = poly[i]
                val (bx, by) = poly[(i + 1) % poly.size]
                if ((bx - ax) * (py - ay) - (by - ay) * (px - ax) < 0f) return false
            }
            return true
        }
        val px = IntArray(w * h) { i ->
            val x = (i % w).toFloat()
            val y = (i / w).toFloat()
            if (inside(x, y)) {
                if (y in 160f..164f && x in 100f..200f) argb(30, 30, 30) else argb(238, 236, 230)
            } else {
                argb(45, 50, 58)
            }
        }
        val q = DocumentCleaner.detectQuad(px, w, h)
        assertNotNull("should detect tilted trapezoid page", q)
        assertEquals(8, q!!.size)
        assertEquals(70f / w, q[0], 0.06f)
        assertEquals(60f / h, q[1], 0.06f)
        assertEquals(230f / w, q[2], 0.06f)
        assertEquals(75f / h, q[3], 0.06f)
        assertEquals(255f / w, q[4], 0.06f)
        assertEquals(300f / h, q[5], 0.06f)
        assertEquals(45f / w, q[6], 0.06f)
        assertEquals(285f / h, q[7], 0.06f)
    }

    @Test
    fun detectQuadFallsBackToContentBoxOnWhitePage() {
        val w = 240
        val h = 300
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if (x in 60..180 && y in 80..220) argb(20, 20, 20) else argb(255, 255, 255)
        }
        val q = DocumentCleaner.detectQuad(px, w, h)
        assertNotNull("should fall back to content rectangle quad", q)
        assertEquals(8, q!!.size)
        assertTrue("left should be inside frame: ${q[0]}", q[0] > 0.15f && q[0] < 0.30f)
        assertTrue("top should be inside frame: ${q[1]}", q[1] > 0.18f && q[1] < 0.32f)
        assertTrue("right should be inside frame: ${q[2]}", q[2] > 0.70f && q[2] < 0.85f)
        assertTrue("bottom should be inside frame: ${q[5]}", q[5] > 0.68f && q[5] < 0.82f)
    }

    @Test
    fun straightenPaperUnwarpsBowedTrapezoidPage() {
        val w = 300
        val h = 380
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val fy = y.toFloat() / (h - 1)
            // Slightly bowed left/right edges on a tilted trapezoid sheet.
            val bow = (kotlin.math.sin(fy * kotlin.math.PI) * 10.0).toFloat()
            val leftEdge = 50f - 12f * fy + bow
            val rightEdge = 250f + 12f * fy - bow
            if (y in 45..335 && x >= leftEdge && x <= rightEdge) {
                if (y in 180..185 && x in 95..205) argb(25, 25, 25) else argb(235, 232, 226)
            } else {
                argb(40, 44, 52)
            }
        }
        val straight = DocumentCleaner.straightenPaper(px, w, h)
        assertNotNull("should straighten tilted/bowed paper sheet", straight)
        straight!!
        assertTrue("warped width reasonable: ${straight.width}", straight.width in 160..260)
        assertTrue("warped height reasonable: ${straight.height}", straight.height in 240..330)
        // Outer center-left paper interior should be bright paper, not dark desk.
        assertTrue("center-left should be paper", lum(straight.pixels[(straight.height / 2) * straight.width + 15]) > 180)
        assertTrue("center-right should be paper", lum(straight.pixels[(straight.height / 2) * straight.width + (straight.width - 16)]) > 180)
    }

    @Test
    fun cleanBorderArtifactsRemovesDarkEdgeWedgeWithoutTouchingInterior() {
        val w = 240
        val h = 300
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val wedge = x + y < 22 // dark corner triangle touching outer top-left border
            val interior = x in 90..150 && y in 120..160
            when {
                wedge -> argb(25, 25, 25)
                interior -> argb(15, 15, 15)
                else -> argb(255, 255, 255)
            }
        }
        DocumentCleaner.cleanBorderArtifactsInPlace(px, w, h)
        assertEquals("border wedge should be whitened", argb(255, 255, 255), px[2 * w + 2])
        assertEquals("edge wedge inner tip should be whitened", argb(255, 255, 255), px[8 * w + 8])
        assertTrue("interior ink must remain dark", lum(px[140 * w + 120]) < 40)
    }

    @Test
    fun lowLightBlueStampAndRedPenKeepVividColor() {
        val w = 240
        val h = 240
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            when {
                // Realistic 4-px stamp/pen strokes (not giant flat walls).
                x in 30..100 && y in 56..59 -> argb(110, 120, 148) // dim blue stamp (sat ~65)
                x in 130..200 && y in 96..99 -> argb(155, 110, 110) // dim red pen (sat ~74)
                x in 40..200 && y in 170..176 -> argb(28, 28, 28) // black ink line
                else -> argb(165, 165, 160) // shadowed off-white paper
            }
        }
        assertTrue(DocumentCleaner.autoCleanInPlace(px, w, h))
        val bluePx = px[57 * w + 65]
        val redPx = px[97 * w + 165]
        val paperPx = px[15 * w + 15]
        val inkPx = px[173 * w + 120]
        val br = (bluePx shr 16) and 0xFF; val bb = bluePx and 0xFF
        val rr = (redPx shr 16) and 0xFF; val rb = redPx and 0xFF
        assertTrue("blue stamp should stay vividly blue: r=$br b=$bb", bb > br + 25)
        assertTrue("red pen should stay vividly red: r=$rr b=$rb", rr > rb + 25)
        assertEquals("paper should become pure white", argb(255, 255, 255), paperPx)
        assertTrue("black ink should stay dark", lum(inkPx) < 70)
    }

    @Test
    fun cleanBorderArtifactsPreservesThinTableLineTouchingEdge() {
        val w = 300
        val h = 240
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            when {
                y in 0..8 -> argb(145, 115, 70) // wood/desk strip along top edge
                x in 1..2 && y in 40..200 -> argb(15, 15, 15) // thin 2px printed table line near left edge
                else -> argb(255, 255, 255)
            }
        }
        DocumentCleaner.cleanBorderArtifactsInPlace(px, w, h)
        assertEquals("top wood strip should be whitened", argb(255, 255, 255), px[3 * w + 150])
        assertEquals("top wood strip bottom should be whitened", argb(255, 255, 255), px[8 * w + 150])
        assertTrue("thin 2px table line near edge must survive", lum(px[120 * w + 1]) < 40)
    }

    @Test
    fun omniFixRemovesCreaseShadowsAndKeepsTextAndStamp() {
        val w = 420
        val h = 540
        val px = IntArray(w * h)
        val text = BooleanArray(w * h)
        val crease = BooleanArray(w * h)
        val stamp = BooleanArray(w * h)
        val stampColor = argb(25, 70, 210)
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val paper = 200 + ((x * 12) / w) // gentle room lighting gradient
            var v = paper
            // Thin vertical and horizontal fold creases (soft ~35% shadow).
            if (x in 210..212) { v = (paper * 0.62f).toInt(); crease[i] = true }
            if (y in 300..302) { v = (paper * 0.66f).toInt(); crease[i] = true }
            var c = argb(v, v, v)
            // Typed text lines crossing the vertical crease.
            if ((y in 100..103 || y in 200..203 || y in 390..393) && x in 50..370) {
                c = argb(24, 24, 24)
                text[i] = true
                crease[i] = false
            }
            if (x in 330..362 && y in 420..452) {
                c = stampColor
                stamp[i] = true
                crease[i] = false
            }
            px[i] = c
        }
        val magic = px.copyOf()
        assertTrue(DocumentCleaner.cleanInPlace(magic, w, h))
        // Normal Magic Color leaves a thin fold shadow as a grey line.
        val magicCreaseLum = lum(magic[250 * w + 211])
        assertTrue("test setup: Magic Color should leave crease grey: $magicCreaseLum", magicCreaseLum < 235)

        assertTrue(DocumentCleaner.omniFixInPlace(px, w, h))
        var creaseN = 0
        var creaseWhite = 0
        for (i in px.indices) if (crease[i]) {
            creaseN++
            if (lum(px[i]) >= 245) creaseWhite++
        }
        assertTrue("crease not whitened: $creaseWhite/$creaseN", creaseWhite * 100 >= creaseN * 95)
        // Strong text stays dark, stamp keeps its exact colour.
        var textN = 0
        var textDark = 0
        for (i in px.indices) if (text[i]) {
            textN++
            if (lum(px[i]) <= 90) textDark++
        }
        assertTrue("text lightened: $textDark/$textN", textDark * 100 >= textN * 95)
        for (i in px.indices) if (stamp[i]) assertEquals(stampColor, px[i])
        // Clean paper stays white.
        assertEquals(argb(255, 255, 255), px[40 * w + 40])
    }

    @Test
    fun omniFixStillLeavesColourfulPhotoUntouched() {
        val w = 160
        val h = 160
        val px = IntArray(w * h) { i ->
            when (((i % w) / 40 + (i / w) / 40) % 4) {
                0 -> argb(230, 30, 30)
                1 -> argb(30, 220, 30)
                2 -> argb(30, 30, 230)
                else -> argb(240, 210, 20)
            }
        }
        val copy = px.copyOf()
        assertFalse(DocumentCleaner.omniFixInPlace(px, w, h))
        assertTrue(px.contentEquals(copy))
    }

    @Test
    fun deskewTextBandsStraightensTiltedTextLines() {
        val w = 320
        val h = 400
        val slope = kotlin.math.tan(Math.toRadians(-3.0))
        val lineYs = listOf(60, 120, 180, 240, 300, 350)
        val px = IntArray(w * h) { argb(255, 255, 255) }
        for (baseY in lineYs) {
            for (x in 30..290) {
                val y = (baseY + (x - w / 2) * slope).toInt()
                for (dy in 0..2) {
                    if (y + dy in 0 until h) px[(y + dy) * w + x] = argb(20, 20, 20)
                }
            }
        }
        DocumentCleaner.deskewTextBandsInPlace(px, w, h)
        // Find centroid y of the middle line (around baseY=180) on left (x=50) and right (x=270).
        fun centroidY(x: Int): Double {
            var sum = 0.0; var cnt = 0
            for (y in 155..205) {
                if (lum(px[y * w + x]) < 120) { sum += y; cnt++ }
            }
            return if (cnt == 0) -1.0 else sum / cnt
        }
        val leftY = centroidY(50)
        val rightY = centroidY(270)
        assertTrue("left line missing: $leftY", leftY > 0)
        assertTrue("right line missing: $rightY", rightY > 0)
        assertTrue("line should be levelled within 3 px: left=$leftY right=$rightY", kotlin.math.abs(leftY - rightY) <= 3.0)
    }

    @Test
    fun eraseEdgeIntrusionsPreservesMarginTextTouchingEdge() {
        val w = 320
        val h = 320
        val px = IntArray(w * h) { argb(255, 255, 255) }
        // Printed 3px margin text strokes reaching right edge (x = 275..319).
        for (y in listOf(90, 102, 114)) {
            for (dy in 0..2) {
                for (x in 275..319) px[(y + dy) * w + x] = argb(25, 25, 25)
            }
        }
        // Solid dark binder clip touching the top edge (24x22).
        for (y in 0..21) for (x in 140..163) px[y * w + x] = argb(40, 40, 40)
        // Skin-tone finger touching the left edge.
        for (y in 180..220) for (x in 0..26) px[y * w + x] = argb(205, 145, 115)

        assertTrue(DocumentCleaner.eraseEdgeIntrusionsInPlace(px, w, h))
        assertTrue("top solid clip should be erased", lum(px[10 * w + 152]) > 240)
        assertTrue("left skin finger should be erased", lum(px[200 * w + 12]) > 240)
        assertTrue("printed 3px margin text touching right edge must survive", lum(px[91 * w + 310]) < 60)
        assertTrue("printed 3px margin text stroke 2 must survive", lum(px[103 * w + 318]) < 60)
    }

    @Test
    fun deskewTextBandsKeepsLevelTopFlatWhileStraighteningTiltedBottom() {
        val w = 320
        val h = 400
        val slope = kotlin.math.tan(Math.toRadians(-3.0))
        val px = IntArray(w * h) { argb(255, 255, 255) }
        // Top 3 lines: perfectly horizontal (0°).
        for (baseY in listOf(50, 90, 130)) {
            for (x in 30..290) {
                for (dy in 0..2) px[(baseY + dy) * w + x] = argb(20, 20, 20)
            }
        }
        // Bottom 3 lines: tilted -3°.
        for (baseY in listOf(250, 290, 330)) {
            for (x in 30..290) {
                val y = (baseY + (x - w / 2) * slope).toInt()
                for (dy in 0..2) {
                    if (y + dy in 0 until h) px[(y + dy) * w + x] = argb(20, 20, 20)
                }
            }
        }
        DocumentCleaner.deskewTextBandsInPlace(px, w, h)
        fun centroidY(x: Int, y0: Int, y1: Int): Double {
            var sum = 0.0; var cnt = 0
            for (y in y0..y1) {
                if (lum(px[y * w + x]) < 120) { sum += y; cnt++ }
            }
            return if (cnt == 0) -1.0 else sum / cnt
        }
        val topL = centroidY(50, 70, 110)
        val topR = centroidY(270, 70, 110)
        val botL = centroidY(50, 265, 315)
        val botR = centroidY(270, 265, 315)
        assertTrue("top line must stay flat: L=$topL R=$topR", topL > 0 && topR > 0 && kotlin.math.abs(topL - topR) <= 3.0)
        assertTrue("bottom line must straighten: L=$botL R=$botR", botL > 0 && botR > 0 && kotlin.math.abs(botL - botR) <= 3.0)
    }
}
