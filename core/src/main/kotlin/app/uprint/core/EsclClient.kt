package app.uprint.core

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Minimal eSCL (AirPrint Scan / Mopria Scan) client.
 * Spec: Mopria eSCL 1.x / Apple AirPrint 1.x — both use the same HTTP+XML protocol.
 */
data class EsclCapabilities(
    val maxWidthPx: Int, val maxHeightPx: Int,
    val colorModes: List<String>,   // e.g. ["BlackAndWhite1", "Grayscale8", "RGB24"]
    val resolutions: List<Int>,     // dpi values, e.g. [75, 150, 300, 600]
    val documentFormats: List<String>, // e.g. ["application/pdf", "image/jpeg"]
)

data class EsclScanJob(val jobUri: String)

class EsclClient(private val baseUrl: String) {
    private val base = baseUrl.trimEnd('/')

    /** GET /eSCL/ScannerCapabilities — returns null if the printer does not speak eSCL. */
    fun capabilities(): EsclCapabilities? = runCatching {
        val xml = get("$base/ScannerCapabilities")
        parseCapabilities(xml)
    }.getOrNull()

    /**
     * POST /eSCL/ScanJobs — starts a scan job.
     * Returns the job URI (Location header) or throws on failure.
     */
    fun createJob(
        colorMode: String = "Grayscale8",
        dpi: Int = 300,
        format: String = "application/pdf",
        widthPx: Int? = null,
        heightPx: Int? = null,
    ): EsclScanJob {
        val w = widthPx ?: (210.0 / 25.4 * dpi).toInt()  // A4 default
        val h = heightPx ?: (297.0 / 25.4 * dpi).toInt()
        val body = """<?xml version="1.0" encoding="UTF-8"?>
<scan:ScanSettings xmlns:scan="http://schemas.hp.com/imaging/escl/2011/05/03"
                   xmlns:pwg="http://www.pwg.org/schemas/2010/12/sm">
  <pwg:Version>2.6</pwg:Version>
  <scan:Intent>Document</scan:Intent>
  <pwg:ScanRegions>
    <pwg:ScanRegion>
      <pwg:XOffset>0</pwg:XOffset>
      <pwg:YOffset>0</pwg:YOffset>
      <pwg:Width>$w</pwg:Width>
      <pwg:Height>$h</pwg:Height>
      <pwg:ContentRegionUnits>escl:ThreeHundredthsOfInches</pwg:ContentRegionUnits>
    </pwg:ScanRegion>
  </pwg:ScanRegions>
  <scan:ColorMode>$colorMode</scan:ColorMode>
  <scan:XResolution>$dpi</scan:XResolution>
  <scan:YResolution>$dpi</scan:YResolution>
  <pwg:DocumentFormat>$format</pwg:DocumentFormat>
</scan:ScanSettings>""".trimIndent()

        val url = URL("$base/ScanJobs")
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 8000; conn.readTimeout = 30000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "text/xml; charset=utf-8")
        conn.setFixedLengthStreamingMode(body.toByteArray().size)
        conn.outputStream.use { it.write(body.toByteArray()) }
        val code = conn.responseCode
        if (code != 201) throw IOException("eSCL ScanJobs returned HTTP $code")
        val loc = conn.getHeaderField("Location") ?: throw IOException("eSCL: no Location header")
        return EsclScanJob(loc)
    }

    /**
     * GET {jobUri}/NextDocument — downloads the scanned page.
     * Returns the raw bytes (PDF or JPEG depending on format requested).
     * Polls until the document is ready (up to [maxWaitMs]).
     */
    fun nextDocument(job: EsclScanJob, maxWaitMs: Long = 60_000): ByteArray {
        val t0 = System.currentTimeMillis()
        while (true) {
            val conn = URL("${job.jobUri}/NextDocument").openConnection() as HttpURLConnection
            conn.connectTimeout = 8000; conn.readTimeout = 30000
            when (val code = conn.responseCode) {
                200 -> return conn.inputStream.use(InputStream::readBytes)
                404 -> {
                    // Job done or not found
                    if (System.currentTimeMillis() - t0 > maxWaitMs) throw IOException("eSCL: scan timed out")
                    Thread.sleep(1500)
                }
                503 -> {
                    if (System.currentTimeMillis() - t0 > maxWaitMs) throw IOException("eSCL: scanner busy, timed out")
                    Thread.sleep(2000)
                }
                else -> throw IOException("eSCL NextDocument HTTP $code")
            }
        }
    }

    /** DELETE {jobUri} — cancel a scan job. Best-effort. */
    fun cancelJob(job: EsclScanJob) = runCatching {
        val conn = URL(job.jobUri).openConnection() as HttpURLConnection
        conn.requestMethod = "DELETE"; conn.connectTimeout = 5000; conn.readTimeout = 5000
        conn.responseCode
    }

    private fun get(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 5000; conn.readTimeout = 10000
        if (conn.responseCode != 200) throw IOException("eSCL GET $url returned ${conn.responseCode}")
        return conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private fun parseCapabilities(xml: String): EsclCapabilities {
        // Real eSCL responses use namespace prefixes (scan:, pwg:); some devices omit them.
        fun allValues(tag: String): List<String> =
            Regex("<(?:[A-Za-z_][\\w.-]*:)?$tag>([^<]+)</(?:[A-Za-z_][\\w.-]*:)?$tag>")
                .findAll(xml).map { it.groupValues[1].trim() }.toList()
        fun firstInt(tag: String) = allValues(tag).firstOrNull()?.toIntOrNull()
        val maxW = firstInt("MaxWidth") ?: 2480
        val maxH = firstInt("MaxHeight") ?: 3508
        val colors = allValues("ColorMode").distinct().ifEmpty { listOf("Grayscale8") }
        val resolutions = allValues("XResolution").mapNotNull { it.toIntOrNull() }.distinct().sorted().ifEmpty { listOf(300) }
        val formats = allValues("DocumentFormat").distinct().ifEmpty { listOf("application/pdf") }
        return EsclCapabilities(maxW, maxH, colors, resolutions, formats)
    }

    companion object {
        /** Probe common eSCL paths; returns the working base URL or null. */
        fun detect(host: String, port: Int = 80): String? {
            for (path in listOf("/eSCL", "/eSCL/", "/escl")) {
                val url = "http://$host:$port$path"
                runCatching {
                    val conn = URL("$url/ScannerCapabilities").openConnection() as HttpURLConnection
                    conn.connectTimeout = 3000; conn.readTimeout = 5000
                    if (conn.responseCode == 200) return url
                }
            }
            return null
        }
    }
}
