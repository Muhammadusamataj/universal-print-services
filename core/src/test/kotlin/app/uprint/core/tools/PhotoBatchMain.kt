package app.uprint.core.tools

import app.uprint.core.DocumentCleaner
import java.awt.image.BufferedImage
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.system.exitProcess

/**
 * Result metrics for one photo in a [PhotoBatch] run. "Before" is the untouched JPEG/PNG;
 * "after" is [DocumentCleaner] output when [cleaned] is true, otherwise the same pixels.
 */
data class PhotoBatchMetrics(
    val index: Int,
    val file: String,
    val name: String,
    val width: Int = 0,
    val height: Int = 0,
    val ms: Long = 0,
    val cleaned: Boolean = false,
    val status: String,
    val whiteBeforePct: Double = 0.0,
    val whiteAfterPct: Double = 0.0,
    val meanLumBefore: Double = 0.0,
    val meanLumAfter: Double = 0.0,
    val darkBeforePct: Double = 0.0,
    val darkAfterPct: Double = 0.0,
    val meanSatBefore: Double = 0.0,
    val meanSatAfter: Double = 0.0,
    val highSatBeforePct: Double = 0.0,
    val highSatAfterPct: Double = 0.0,
    val inkRetainedPct: Double = 0.0,
    val inkDarkenedPct: Double = 0.0,
    val inkDarknessBeforePct: Double = 0.0,
    val inkDarknessAfterPct: Double = 0.0,
    val vividKeptPct: Double = 0.0,
    val paperLiftedPct: Double = 0.0,
    val cleanedFile: String? = null,
    val error: String? = null,
)

data class PhotoBatchResult(
    val entries: List<PhotoBatchMetrics>,
    val reportCsv: File,
    val reportMd: File,
    val reportHtml: File,
    val outDir: File,
) {
    val cleanedCount: Int get() = entries.count { it.cleaned }
    val skippedCount: Int get() = entries.count { !it.cleaned && it.error == null }
    val reviewCount: Int get() = entries.count { it.status == "review" }
    val errorCount: Int get() = entries.count { it.error != null }
}

/**
 * Batch evaluation harness for the pure-Kotlin [DocumentCleaner] on real document photos.
 *
 * Reads JPG/PNG files from a folder (or single file), runs the exact production cleaner on each,
 * saves cleaned copies as PNG, and writes CSV + Markdown + HTML reports with paper whitening,
 * ink retention, colour preservation and timing metrics. Nothing leaves the machine.
 */
object PhotoBatch {
    private val EXTENSIONS = setOf("jpg", "jpeg", "png")

    fun collectFiles(inputs: List<File>): List<File> {
        val found = linkedSetOf<File>()
        inputs.forEach { input ->
            when {
                input.isDirectory -> input.walkTopDown()
                    .filter { it.isFile && it.extension.lowercase(Locale.ROOT) in EXTENSIONS }
                    .forEach { found += it.absoluteFile }
                input.isFile && input.extension.lowercase(Locale.ROOT) in EXTENSIONS -> found += input.absoluteFile
            }
        }
        return found.sortedBy { it.absolutePath.lowercase(Locale.ROOT) }
    }

    fun run(inputs: List<File>, outDir: File): PhotoBatchResult {
        val files = collectFiles(inputs)
        require(files.isNotEmpty()) { "No JPG/PNG photos found in ${inputs.joinToString { it.absolutePath }}" }
        require(outDir.exists() || outDir.mkdirs()) { "Cannot create output folder ${outDir.absolutePath}" }
        val entries = files.mapIndexed { index, file -> analyze(index, file, outDir) }
        val csv = File(outDir, "photo-batch-report.csv")
        val md = File(outDir, "photo-batch-report.md")
        val html = File(outDir, "photo-batch-index.html")
        csv.writeText(buildCsv(entries), Charsets.UTF_8)
        md.writeText(buildMarkdown(entries), Charsets.UTF_8)
        html.writeText(buildHtml(entries), Charsets.UTF_8)
        return PhotoBatchResult(entries, csv, md, html, outDir)
    }

    private fun analyze(index: Int, file: File, outDir: File): PhotoBatchMetrics {
        return try {
            val img = ImageIO.read(file) ?: error("ImageIO cannot decode this file")
            val w = img.width
            val h = img.height
            require(w > 0 && h > 0) { "Image has no pixels" }
            val before = IntArray(w * h)
            img.getRGB(0, 0, w, h, before, 0, w)
            val beforeStats = Stats.of(before)
            val work = before.copyOf()
            val started = System.nanoTime()
            // Production scans/imports/prints use the automatic pipeline (normal Magic Color, or the
            // stronger faded-ink tone when faint old strokes are detected, plus blur-aware sharpening).
            val cleaned = DocumentCleaner.autoCleanInPlace(work, w, h)
            val ms = (System.nanoTime() - started) / 1_000_000L
            val after = if (cleaned) work else before
            val afterStats = Stats.of(after)

            // Ink candidates are pixels clearly darker than the paper light right around them
            // (local 9x9 maximum). That stays valid when the whole page is in deep shadow, where
            // a fixed luminance threshold would count shadowed paper as ink.
            val lumBefore = IntArray(before.size) { lum(before[it]) }
            val localPaper = localMax9(lumBefore, w, h)
            var inkN = 0
            var inkKept = 0
            var inkDarkened = 0
            var inkDarkBeforeSum = 0L
            var inkDarkAfterSum = 0L
            var vividN = 0
            var vividKept = 0
            var midN = 0
            var midLifted = 0
            for (i in before.indices) {
                val b = before[i]
                val a = after[i]
                val bl = lumBefore[i]
                val al = lum(a)
                val bs = sat(b)
                if (bs > 80) {
                    vividN++
                    if (sameColor(b, a)) vividKept++
                } else if (bl * 100 < localPaper[i] * 78) {
                    // More than 22% darker than nearby paper: ink, pencil or printed line.
                    inkN++
                    inkDarkBeforeSum += 100L * (localPaper[i] - bl) / localPaper[i].coerceAtLeast(1)
                    inkDarkAfterSum += 100L * (255 - al) / 255
                    if (al < 230) inkKept++
                    if (al < bl) inkDarkened++
                }
                if (bs <= 60 && bl in 45..230) {
                    midN++
                    if (isWhite(a)) midLifted++
                }
            }
            val inkRetained = pct(inkKept, inkN)
            val inkDarkBefore = if (inkN == 0) 0.0 else inkDarkBeforeSum.toDouble() / inkN
            val inkDarkAfter = if (inkN == 0) 0.0 else inkDarkAfterSum.toDouble() / inkN

            var outName: String? = null
            if (cleaned) {
                outName = String.format(Locale.US, "%03d-%s-clean.png", index + 1, safeBase(file.nameWithoutExtension))
                val out = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
                out.setRGB(0, 0, w, h, work, 0, w)
                check(ImageIO.write(out, "png", File(outDir, outName))) { "PNG writer unavailable" }
            }

            val status = when {
                cleaned && afterStats.whitePct >= 60.0 && inkRetained >= 90.0 &&
                    inkDarkAfter >= inkDarkBefore && pct(vividKept, vividN) >= 95.0 -> "ok"
                cleaned -> "review"
                beforeStats.meanSat >= 65.0 && beforeStats.highSatPct >= 25.0 -> "colour-photo-skipped"
                else -> "non-document-skipped"
            }
            PhotoBatchMetrics(
                index = index + 1,
                file = file.absolutePath,
                name = file.name,
                width = w,
                height = h,
                ms = ms,
                cleaned = cleaned,
                status = status,
                whiteBeforePct = beforeStats.whitePct,
                whiteAfterPct = afterStats.whitePct,
                meanLumBefore = beforeStats.meanLum,
                meanLumAfter = afterStats.meanLum,
                darkBeforePct = beforeStats.darkPct,
                darkAfterPct = afterStats.darkPct,
                meanSatBefore = beforeStats.meanSat,
                meanSatAfter = afterStats.meanSat,
                highSatBeforePct = beforeStats.highSatPct,
                highSatAfterPct = afterStats.highSatPct,
                inkRetainedPct = inkRetained,
                inkDarkenedPct = pct(inkDarkened, inkN),
                inkDarknessBeforePct = inkDarkBefore,
                inkDarknessAfterPct = inkDarkAfter,
                vividKeptPct = pct(vividKept, vividN),
                paperLiftedPct = pct(midLifted, midN),
                cleanedFile = outName,
            )
        } catch (t: Throwable) {
            PhotoBatchMetrics(
                index = index + 1,
                file = file.absolutePath,
                name = file.name,
                status = "error",
                error = t.message ?: t.javaClass.simpleName,
            )
        }
    }

    private class Stats(
        val whitePct: Double,
        val meanLum: Double,
        val darkPct: Double,
        val meanSat: Double,
        val highSatPct: Double,
    ) {
        companion object {
            fun of(argb: IntArray): Stats {
                val n = argb.size
                if (n == 0) return Stats(0.0, 0.0, 0.0, 0.0, 0.0)
                var white = 0
                var lumSum = 0L
                var dark = 0
                var satSum = 0L
                var highSat = 0
                for (p in argb) {
                    if (isWhite(p)) white++
                    val l = lum(p)
                    lumSum += l
                    if (l < 110) dark++
                    val s = sat(p)
                    satSum += s
                    if (s > 80) highSat++
                }
                return Stats(
                    whitePct = white * 100.0 / n,
                    meanLum = lumSum.toDouble() / n,
                    darkPct = dark * 100.0 / n,
                    meanSat = satSum.toDouble() / n,
                    highSatPct = highSat * 100.0 / n,
                )
            }
        }
    }

    /** Max of each pixel's 9x9 neighbourhood (separable horizontal then vertical pass). */
    private fun localMax9(lum: IntArray, w: Int, h: Int): IntArray {
        val tmp = IntArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var m = 0
                val x0 = maxOf(0, x - 4)
                val x1 = minOf(w - 1, x + 4)
                for (xx in x0..x1) {
                    val v = lum[row + xx]
                    if (v > m) m = v
                }
                tmp[row + x] = m
            }
        }
        val out = IntArray(w * h)
        for (y in 0 until h) {
            val y0 = maxOf(0, y - 4)
            val y1 = minOf(h - 1, y + 4)
            val row = y * w
            for (x in 0 until w) {
                var m = 0
                for (yy in y0..y1) {
                    val v = tmp[yy * w + x]
                    if (v > m) m = v
                }
                out[row + x] = m
            }
        }
        return out
    }

    private fun pct(part: Int, total: Int): Double = if (total == 0) 100.0 else part * 100.0 / total

    private fun isWhite(p: Int): Boolean = (p and 0x00FFFFFF) == 0x00FFFFFF

    private fun sameColor(a: Int, b: Int): Boolean =
        ((a shr 16) and 0xFF) == ((b shr 16) and 0xFF) &&
            ((a shr 8) and 0xFF) == ((b shr 8) and 0xFF) &&
            (a and 0xFF) == (b and 0xFF)

    private fun lum(p: Int): Int =
        (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000

    private fun sat(p: Int): Int {
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        val mx = maxOf(r, g, b)
        val mn = minOf(r, g, b)
        return if (mx == 0) 0 else (mx - mn) * 255 / mx
    }

    private fun safeBase(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_', '.').take(60).ifBlank { "photo" }

    private fun csv(value: String?): String {
        val v = value.orEmpty()
        return if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + v.replace("\"", "\"\"") + "\""
        } else v
    }

    private fun f2(v: Double): String = String.format(Locale.US, "%.2f", v)

    private fun buildCsv(entries: List<PhotoBatchMetrics>): String {
        val sb = StringBuilder()
        sb.appendLine(
            "index,file,name,width,height,cleaned,status,ms,white_before_pct,white_after_pct," +
                "mean_lum_before,mean_lum_after,dark_before_pct,dark_after_pct,mean_sat_before,mean_sat_after," +
                "high_sat_before_pct,high_sat_after_pct,ink_retained_pct,ink_darkened_pct," +
                "ink_darkness_before_pct,ink_darkness_after_pct,vivid_kept_pct,paper_lifted_pct,cleaned_file,error",
        )
        entries.forEach { e ->
            sb.appendLine(
                listOf(
                    e.index.toString(), csv(e.file), csv(e.name), e.width.toString(), e.height.toString(),
                    e.cleaned.toString(), csv(e.status), e.ms.toString(),
                    f2(e.whiteBeforePct), f2(e.whiteAfterPct), f2(e.meanLumBefore), f2(e.meanLumAfter),
                    f2(e.darkBeforePct), f2(e.darkAfterPct), f2(e.meanSatBefore), f2(e.meanSatAfter),
                    f2(e.highSatBeforePct), f2(e.highSatAfterPct), f2(e.inkRetainedPct), f2(e.inkDarkenedPct),
                    f2(e.inkDarknessBeforePct), f2(e.inkDarknessAfterPct), f2(e.vividKeptPct),
                    f2(e.paperLiftedPct), csv(e.cleanedFile), csv(e.error),
                ).joinToString(","),
            )
        }
        return sb.toString()
    }

    private fun mdCell(raw: String): String = raw.replace("|", "\\|").replace("\n", " ").replace("\r", " ")

    private fun buildMarkdown(entries: List<PhotoBatchMetrics>): String {
        val totalMs = entries.sumOf { it.ms }
        val sb = StringBuilder()
        sb.appendLine("# Photo batch clean-up report")
        sb.appendLine()
        sb.appendLine("- Generated: ${java.time.Instant.now()}")
        sb.appendLine("- Photos scanned: ${entries.size}")
        sb.appendLine("- Cleaned as documents: ${entries.count { it.cleaned }}")
        sb.appendLine("- Skipped (colour photos / non-documents): ${entries.count { !it.cleaned && it.error == null }}")
        sb.appendLine("- Needs review (cleaned but below target): ${entries.count { it.status == "review" }}")
        sb.appendLine("- Errors: ${entries.count { it.error != null }}")
        sb.appendLine("- Total cleaner time: $totalMs ms")
        sb.appendLine()
        sb.appendLine("| # | Photo | Size | Result | White % (before -> after) | Mean lum (before -> after) | Ink dark % (before -> after) | Ink kept % | Vivid kept % | Paper lifted % | Time ms | Cleaned PNG |")
        sb.appendLine("|---:|---|---|---|---:|---:|---:|---:|---:|---:|---:|---|")
        entries.forEach { e ->
            val size = if (e.width > 0) "${e.width}x${e.height}" else "-"
            val result = if (e.error != null) "error: ${mdCell(e.error)}" else e.status
            sb.appendLine(
                "| ${e.index} | ${mdCell(e.name)} | $size | $result | ${f2(e.whiteBeforePct)} -> ${f2(e.whiteAfterPct)} | " +
                    "${f2(e.meanLumBefore)} -> ${f2(e.meanLumAfter)} | " +
                    "${f2(e.inkDarknessBeforePct)} -> ${f2(e.inkDarknessAfterPct)} | ${f2(e.inkRetainedPct)} | " +
                    "${f2(e.vividKeptPct)} | ${f2(e.paperLiftedPct)} | ${e.ms} | ${e.cleanedFile ?: "-"} |",
            )
        }
        sb.appendLine()
        sb.appendLine("## How to read the metrics")
        sb.appendLine()
        sb.appendLine("- **White %**: pixels that are exact RGB 255/255/255. High after = clean white paper.")
        sb.appendLine("- **Ink dark %**: average darkness of ink candidates relative to the paper around them (local 9x9 max).")
        sb.appendLine("  Paper shadow does not count as ink, so dim photos are scored fairly; after > before means text got stronger.")
        sb.appendLine("- **Ink kept %**: ink candidates that are not erased to paper white after cleaning; target >= 90%.")
        sb.appendLine("- **Vivid kept %**: strongly saturated pixels (stamps/signatures/printed colours) unchanged; target >= 95%.")
        sb.appendLine("- **Paper lifted %**: dim, low-saturation pixels (luminance 45..230) that became pure white.")
        sb.appendLine("- **ok** = cleaned, white >= 60%, ink kept >= 90%, ink dark after >= before, vivid kept >= 95%.")
        sb.appendLine("  **review** = cleaned but below a target; inspect its PNG.")
        sb.appendLine("- **colour-photo-skipped** = left untouched because it looks like a normal colour photo, not a document.")
        sb.appendLine()
        sb.appendLine("Open `photo-batch-index.html` in a browser to compare before and after side by side.")
        return sb.toString()
    }

    private fun htmlEscape(raw: String): String = buildString(raw.length + 16) {
        raw.forEach { ch ->
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    private fun buildHtml(entries: List<PhotoBatchMetrics>): String {
        val sb = StringBuilder(8192)
        sb.appendLine("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">")
        sb.appendLine("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
        sb.appendLine("<title>Photo batch clean-up report</title>")
        sb.appendLine(
            "<style>body{font-family:system-ui,sans-serif;margin:24px;background:#f6f7f9;color:#1f2933}" +
                "h1{font-size:22px}table{border-collapse:collapse;width:100%;background:#fff}" +
                "th,td{border:1px solid #d9dee5;padding:8px;vertical-align:top;font-size:13px}" +
                "th{background:#eef1f5;text-align:left;position:sticky;top:0}" +
                "img{max-width:220px;max-height:300px;display:block;border:1px solid #ccd2da;background:#fff}" +
                ".ok{background:#f1fbf4}.review{background:#fff8e8}.colour-photo-skipped,.non-document-skipped{background:#f7f7f7}" +
                ".error{background:#fff0f0}code{font-size:12px}</style></head><body>")
        sb.appendLine("<h1>Photo batch clean-up report</h1>")
        sb.appendLine(
            "<p>Photos: <b>${entries.size}</b> &middot; Cleaned: <b>${entries.count { it.cleaned }}</b> &middot; " +
                "Skipped: <b>${entries.count { !it.cleaned && it.error == null }}</b> &middot; " +
                "Needs review: <b>${entries.count { it.status == "review" }}</b> &middot; " +
                "Errors: <b>${entries.count { it.error != null }}</b> &middot; Generated: ${htmlEscape(java.time.Instant.now().toString())}</p>",
        )
        sb.appendLine("<table><thead><tr><th>#</th><th>Photo</th><th>Before</th><th>After (cleaned)</th><th>Metrics</th></tr></thead><tbody>")
        entries.forEach { e ->
            val css = when {
                e.error != null -> "error"
                e.cleaned -> e.status
                else -> "colour-photo-skipped"
            }
            val originalUrl = File(e.file).toURI().toASCIIString()
            sb.appendLine("<tr class=\"$css\"><td>${e.index}</td>")
            sb.appendLine("<td><code>${htmlEscape(e.name)}</code><br><small>${htmlEscape(e.file)}</small><br>${e.width}x${e.height} &middot; ${e.ms} ms</td>")
            sb.appendLine("<td><img src=\"${htmlEscape(originalUrl)}\" loading=\"lazy\" alt=\"before\"></td>")
            sb.appendLine(
                if (e.cleanedFile != null) "<td><img src=\"${htmlEscape(e.cleanedFile)}\" loading=\"lazy\" alt=\"cleaned\"></td>"
                else "<td>Not cleaned (${htmlEscape(e.status)})</td>",
            )
            sb.appendLine(
                "<td><b>${htmlEscape(e.status)}</b><br>White ${f2(e.whiteBeforePct)}% &rarr; ${f2(e.whiteAfterPct)}%<br>" +
                    "Ink dark ${f2(e.inkDarknessBeforePct)}% &rarr; ${f2(e.inkDarknessAfterPct)}%<br>" +
                    "Ink kept ${f2(e.inkRetainedPct)}% &middot; darkened ${f2(e.inkDarkenedPct)}%<br>" +
                    "Vivid kept ${f2(e.vividKeptPct)}% &middot; paper lifted ${f2(e.paperLiftedPct)}%<br>" +
                    "Mean lum ${f2(e.meanLumBefore)} &rarr; ${f2(e.meanLumAfter)}" +
                    (if (e.error != null) "<br><b>${htmlEscape(e.error)}</b>" else "") + "</td>",
            )
            sb.appendLine("</tr>")
        }
        sb.appendLine("</tbody></table></body></html>")
        return sb.toString()
    }
}

fun main(args: Array<String>) {
    if (args.size != 2) {
        System.err.println("Usage: PhotoBatchMainKt <photo-or-folder> <report-output-folder>")
        exitProcess(2)
    }
    val input = File(args[0])
    val outDir = File(args[1])
    val files = PhotoBatch.collectFiles(listOf(input))
    if (files.isEmpty()) {
        System.err.println("No JPG/PNG photos found in: ${input.absolutePath}")
        System.err.println("Drop real document photos into that folder (or pass one photo file) and run again.")
        exitProcess(1)
    }
    val result = PhotoBatch.run(listOf(input), outDir)
    println("Photo batch: ${result.entries.size} photo(s), cleaned ${result.cleanedCount}, skipped ${result.skippedCount}, review ${result.reviewCount}, errors ${result.errorCount}")
    result.entries.forEach { e ->
        if (e.error != null) {
            println(String.format(Locale.US, "  #%d %-32s ERROR %s", e.index, e.name, e.error))
        } else {
            println(
                String.format(
                    Locale.US, "  #%d %-32s %-24s white %.1f%% -> %.1f%% | ink dark %.1f%% -> %.1f%% | ink kept %.1f%% | vivid kept %.1f%% | %d ms",
                    e.index, e.name, e.status, e.whiteBeforePct, e.whiteAfterPct,
                    e.inkDarknessBeforePct, e.inkDarknessAfterPct, e.inkRetainedPct, e.vividKeptPct, e.ms,
                ),
            )
        }
    }
    println("Reports: ${result.reportHtml.absolutePath}")
    println("         ${result.reportMd.absolutePath}")
    println("         ${result.reportCsv.absolutePath}")
    if (result.errorCount > 0) exitProcess(1)
}
