package app.uprint.android

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.uprint.core.*
import kotlin.math.roundToInt
import kotlinx.coroutines.*

/** One worker thread for the preview: Android's PdfRenderer must not be used from two threads at once. */
@OptIn(ExperimentalCoroutinesApi::class)
private val previewDispatcher = Dispatchers.IO.limitedParallelism(1)

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun PrintScreen(printer: SavedPrinter?, file: Uri?, onPick: (Uri) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val runner = remember { PrintRunner(ctx) }
    val history = remember { PrintHistory(ctx) }
    val analytics = remember { Analytics(ctx) }
    val journal = remember { PrintJobJournal(ctx) }
    val papers = printer?.endpoint?.mediaSizes?.takeIf { it.isNotEmpty() }
        ?: printer?.profile?.papers?.toList()
        ?: listOf(PaperSize.A4)
    // Default to A4 only when the printer offers it; otherwise its first supported size.
    var paper by remember(printer?.endpoint?.id) { mutableStateOf(if (PaperSize.A4 in papers) PaperSize.A4 else papers.first()) }
    var copies by remember { mutableIntStateOf(1) }
    var pagesText by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var token by remember { mutableStateOf<CancellationToken?>(null) }
    var testMode by remember { mutableStateOf(false) }
    val profile = printer?.profile
    val canColor = profile?.supportsColor == true
    val canDuplex = profile?.supportsDuplex == true
    var color by remember(printer?.endpoint?.id) { mutableStateOf(false) }
    var duplex by remember(printer?.endpoint?.id) { mutableStateOf(Duplex.NONE) }
    var scale by remember { mutableStateOf(ScaleMode.FIT) }
    var nUp by remember { mutableIntStateOf(1) }
    var gridRows by remember { mutableIntStateOf(0) }
    var gridCols by remember { mutableIntStateOf(0) }
    var marginMm by remember { mutableFloatStateOf(4f) }
    var cutLines by remember { mutableStateOf(true) }
    var landscape by remember { mutableStateOf(false) }
    val presetStore = remember { PrintPresetStore(ctx) }
    var customPresets by remember { mutableStateOf(presetStore.custom()) }
    var savePresetOpen by remember { mutableStateOf(false) }
    var presetName by remember { mutableStateOf("") }
    fun applyPreset(p: PrintPreset) {
        scale = p.scale
        nUp = p.nUp
        gridRows = p.gridRows
        gridCols = p.gridCols
        marginMm = p.marginMm
        landscape = p.landscape
        cutLines = p.cutLines
        if (canColor) color = p.color
    }
    fun clearGrid() { gridRows = 0; gridCols = 0 }
    var docMode by remember { mutableStateOf(false) }
    var quality by remember { mutableStateOf(PrintQuality.AUTO) }
    // Dark-mode screenshots and receipts print as a black page: each dark page is turned around
    // automatically; the chips in print settings can force it on or off.
    var invertMode by remember(file) { mutableStateOf(InvertMode.AUTO) }
    var officeFile by remember { mutableStateOf(false) }
    var followToken by remember { mutableStateOf<CancellationToken?>(null) }
    // IPP job-id returned by the printer: lets the user cancel the job on the printer, not just locally.
    var remoteJob by remember { mutableStateOf<Int?>(null) }
    var remoteCancelling by remember { mutableStateOf(false) }
    // Print workflow sheets.
    var settingsSheet by remember { mutableStateOf(false) }
    var jobSheet by remember { mutableStateOf(false) }
    var jobProgress by remember { mutableStateOf<Float?>(null) }
    var jobOk by remember { mutableStateOf(false) }
    val isImage = !testMode && file != null && remember(file) { ctx.contentResolver.getType(file)?.startsWith("image/") == true }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) { testMode = false; pagesText = ""; docMode = false; onPick(u) }
    }
    var scanTarget by remember { mutableStateOf<android.net.Uri?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = scanTarget
        if (ok && u != null) { testMode = false; pagesText = ""; docMode = true; nUp = 1; onPick(u) }
    }
    fun plainCamera() {
        runCatching { runner.newScanTarget() }.onSuccess { (_, u) -> scanTarget = u; camera.launch(u) }
            .onFailure { status = it.message ?: "" }
    }
    // Proper document scanner (crop + filters) when Play services has it; otherwise the plain camera + document mode.
    val docScanner = rememberDocumentScanner(
        onScanned = { s -> testMode = false; pagesText = ""; nUp = 1; onPick(ScanStore(ctx).uri(s)) },
        onUnavailable = { plainCamera() },
    )

    // ---- Preview (rendered through the same raster + dither path the printer gets) ----
    var preview by remember { mutableStateOf<Pair<ConfigurableSource, AutoCloseable>?>(null) }
    var previewPage by remember { mutableIntStateOf(0) }
    var previewImg by remember { mutableStateOf<ImageBitmap?>(null) }
    var previewErr by remember { mutableStateOf<String?>(null) }
    var previewLoading by remember { mutableStateOf(false) }
    // Before / after: the page as scanned (colour) against how it will print, with pinch zoom.
    var compare by remember { mutableStateOf(false) }
    var compareBefore by remember { mutableStateOf<ImageBitmap?>(null) }
    var comparePrint by remember { mutableStateOf(true) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    // Main preview zoom.
    var pZoom by remember { mutableFloatStateOf(1f) }
    var pPan by remember { mutableStateOf(Offset.Zero) }
    fun closePreview() { val old = preview; preview = null; if (old != null) CoroutineScope(previewDispatcher).launch { runCatching { old.second.close() } } }
    // An ID card copy prints at actual size, so the card on paper has its real dimensions.
    // A two-sided template prints two-sided (flip on the long edge) when the printer can; otherwise in two runs.
    val idLayout = remember(file) { ScanStore.idCardLayout(ctx, file) }
    LaunchedEffect(preview, idLayout) {
        val src = preview?.first ?: return@LaunchedEffect
        if (idLayout != null) {
            scale = ScaleMode.ACTUAL
            nUp = 1
            gridRows = 0; gridCols = 0
        } else {
            val halfCount = withContext(previewDispatcher) { runCatching { src.halfPageCount }.getOrDefault(0) }
            scale = when {
                halfCount >= 2 -> ScaleMode.HALF_PACK
                halfCount == 1 -> ScaleMode.HALF_TOP
                else -> ScaleMode.FIT
            }
            nUp = 1
            gridRows = 0; gridCols = 0
        }
    }
    LaunchedEffect(file, testMode, paper) {
        closePreview(); previewImg = null; previewErr = null; previewPage = 0; officeFile = false
        if (!testMode && file == null) return@LaunchedEffect
        previewLoading = true
        preview = withContext(previewDispatcher) {
            runCatching { if (testMode) runner.testDocument(paper, PrintRunner.PREVIEW_DPI) else runner.open(file!!, null, paper, PrintRunner.PREVIEW_DPI) }
                .onFailure { if (it is OfficeDocumentException) officeFile = true else previewErr = it.message ?: it.javaClass.simpleName }.getOrNull()
        }
        if (preview == null) previewLoading = false
    }
    val documentPages = preview?.first?.documentPages
    val selection: List<Int>? = documentPages?.let { n -> runCatching { parsePageRanges(pagesText, n)?.flatMap { it.toList() } }.getOrNull() }
    val renderOptions = RenderOptions(
        scale, nUp, selection, docMode && isImage, quality, invertMode,
        gridRows = if (scale == ScaleMode.HALF_PACK || scale == ScaleMode.HALF_TOP || scale == ScaleMode.HALF_DUP) 0 else gridRows,
        gridCols = if (scale == ScaleMode.HALF_PACK || scale == ScaleMode.HALF_TOP || scale == ScaleMode.HALF_DUP) 0 else gridCols,
        marginMm = marginMm, cutLines = cutLines, landscape = landscape,
    )
    val showColor = color && canColor
    LaunchedEffect(preview, previewPage, renderOptions, showColor) {
        val p = preview ?: return@LaunchedEffect
        previewLoading = true; previewErr = null
        previewImg = withContext(previewDispatcher) {
            runCatching {
                p.first.configure(renderOptions)
                val i = previewPage.coerceIn(0, p.first.pageCount - 1)
                (if (showColor) PrintRunner.toBitmap(p.first.rgbPage(i, PrintRunner.PREVIEW_DPI, CancellationToken())) else PrintRunner.toBitmap(p.first.page(i))).asImageBitmap()
            }.onFailure { previewErr = it.message }.getOrNull()
        }
        previewLoading = false
    }
    // The "before" side of the compare dialog: the page in colour, as it is in the document.
    LaunchedEffect(compare, preview, previewPage, renderOptions) {
        if (!compare) return@LaunchedEffect
        val p = preview ?: return@LaunchedEffect
        compareBefore = null
        compareBefore = withContext(previewDispatcher) {
            runCatching {
                p.first.configure(renderOptions)
                PrintRunner.toBitmap(p.first.rgbPage(previewPage.coerceIn(0, p.first.pageCount - 1), PrintRunner.PREVIEW_DPI, CancellationToken())).asImageBitmap()
            }.getOrNull()
        }
    }
    LaunchedEffect(file, printer?.endpoint?.id, idLayout, canDuplex) {
        if (idLayout == IdCardSheet.Layout.DUPLEX && canDuplex) {
            duplex = Duplex.LONG_EDGE
        }
    }
    LaunchedEffect(preview, previewPage) { pZoom = 1f; pPan = Offset.Zero }
    DisposableEffect(Unit) { onDispose { token?.cancel(); followToken?.cancel(); closePreview() } }
    var pageCount by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(preview, renderOptions) {
        val src = preview?.first
        if (src == null) {
            pageCount = null
        } else {
            val count = withContext(previewDispatcher) { runCatching { src.sheetCountFor(renderOptions) }.getOrNull() }
            pageCount = count
            if (count != null && previewPage >= count) previewPage = (count - 1).coerceAtLeast(0)
        }
    }
    val rangeError = documentPages?.let { n -> runCatching { parsePageRanges(pagesText, n) }.exceptionOrNull()?.message }

    // A two-sided ID card template on a printer without duplex prints fronts, then backs.
    LaunchedEffect(idLayout, documentPages, canDuplex) {
        val n = documentPages
        if (idLayout == IdCardSheet.Layout.DUPLEX && !canDuplex && n != null && n >= 2 && pagesText.isBlank()) {
            pagesText = (1..n step 2).joinToString(",")
        }
    }

    fun startPrint() {
        val p = printer ?: return
        if (token != null) return
        followToken?.cancel(); followToken = null; remoteJob = null; remoteCancelling = false
        jobSheet = true; jobOk = false; jobProgress = null
        val c = CancellationToken(); token = c; status = ctx.getString(R.string.status_rendering)
        val ranges = pagesText
        val cp = copies
        val pp = paper
        val test = testMode
        val uri = file
        val ro = renderOptions.copy(pages = null)
        val col = if (showColor) ColorMode.COLOR else ColorMode.MONO
        val dx = if (canDuplex) duplex else Duplex.NONE
        scope.launch {
            var pages = 0
            var result: JobResult? = null
            var errorKind: ErrorKind? = null
            var journalId: String? = null
            val docName = if (test) ctx.getString(R.string.test_doc_name) else runCatching { runner.displayName(uri!!) }.getOrDefault("document")
            val msg = withContext(Dispatchers.IO) {
                try {
                    val (src, closer) = if (test) runner.testDocument(pp, p.profile.rasterDpi) else runner.open(uri!!, null, pp, p.profile.rasterDpi, c)
                    try {
                        val sel = parsePageRanges(ranges, src.documentPages)?.flatMap { it.toList() }
                        src.configure(ro.copy(pages = sel))
                        pages = sel?.size ?: src.documentPages
                        // Best effort: a journal failure must never block or fail the print itself.
                        journalId = runCatching { journal.start(p, docName, pages, cp) }.getOrNull()
                        val r = runner.print(p, src, PrintOptions(pp, cp, dx, "PrintScan Pro", color = col), c, object : JobListener {
                            override fun onRendering(page: Int, total: Int) {
                                scope.launch { status = ctx.getString(R.string.status_rendered, page, total); jobProgress = if (total > 0) page.toFloat() / total else null }
                            }
                            override fun onSending(bytes: Long, total: Long) {
                                scope.launch { status = ctx.getString(R.string.status_sending, (bytes / 1024).toInt(), (total / 1024).toInt()); jobProgress = if (total > 0) bytes.toFloat() / total else null }
                            }
                        })
                        result = r; errorKind = r.finalError?.kind
                        journalId?.let { id ->
                            runCatching {
                                journal.finish(
                                    id,
                                    when {
                                        !r.success && r.finalError?.kind == ErrorKind.CANCELLED -> JournalEntry.State.CANCELLED
                                        !r.success -> JournalEntry.State.FAILED
                                        // An IPP job id means the printer accepted the job; its state is followed below.
                                        r.remoteJobId != null && p.endpoint.transportOrder.first() == TransportKind.IPP -> JournalEntry.State.ACCEPTED
                                        else -> JournalEntry.State.SENT
                                    },
                                    r.finalError?.message ?: r.transportUsed,
                                )
                            }
                        }
                        if (r.success) ctx.getString(R.string.status_sent, r.transportUsed)
                        else ctx.getString(R.string.status_failed, r.finalError?.message ?: "?") + "\n" +
                            r.attempts.joinToString("\n") { "• ${it.transport}: ${it.error ?: "ok"}" }
                    } finally { closer.close() }
                } catch (e: PrintException) {
                    errorKind = e.kind
                    journalId?.let { id -> runCatching { journal.finish(id, if (e.kind == ErrorKind.CANCELLED) JournalEntry.State.CANCELLED else JournalEntry.State.FAILED, e.message) } }
                    if (e.kind == ErrorKind.CANCELLED) ctx.getString(R.string.status_cancelled) else ctx.getString(R.string.status_failed, e.message)
                } catch (e: Exception) {
                    journalId?.let { id -> runCatching { journal.finish(id, JournalEntry.State.FAILED, e.message) } }
                    ctx.getString(R.string.status_failed, e.message ?: e.javaClass.simpleName)
                }
            }
            status = msg; token = null; jobProgress = null
            val ok = result?.success == true
            jobOk = ok
            if (ok) {
                val f = CancellationToken(); followToken = f
                val base = msg
                val remoteId = result?.remoteJobId
                val kind = p.endpoint.transportOrder.first()
                if (remoteId != null && kind == TransportKind.IPP) remoteJob = remoteId
                scope.launch {
                    withContext(Dispatchers.IO) {
                        if (remoteId != null && kind == TransportKind.IPP) runner.followIppJob(p, remoteId, f) { j ->
                            val reasons = j.reasons.filter { it != "none" }.joinToString()
                            val line = when (j.state) {
                                JobProgress.State.PENDING -> ctx.getString(R.string.job_pending)
                                JobProgress.State.PRINTING -> ctx.getString(R.string.job_printing)
                                JobProgress.State.COMPLETED -> ctx.getString(R.string.job_done)
                                JobProgress.State.CANCELED -> ctx.getString(R.string.job_canceled)
                                JobProgress.State.ABORTED -> ctx.getString(R.string.job_aborted, reasons)
                                JobProgress.State.STOPPED -> ctx.getString(R.string.job_stopped, reasons)
                                JobProgress.State.UNKNOWN -> null
                            }
                            if (line != null) scope.launch {
                                if (followToken === f) {
                                    status = "$base\n$line"
                                    if (j.finished) remoteJob = null
                                }
                                val journalState = when (j.state) {
                                    JobProgress.State.PENDING, JobProgress.State.PRINTING -> JournalEntry.State.ACCEPTED
                                    JobProgress.State.COMPLETED -> JournalEntry.State.PRINTED
                                    JobProgress.State.CANCELED -> JournalEntry.State.CANCELLED
                                    JobProgress.State.ABORTED, JobProgress.State.STOPPED -> JournalEntry.State.FAILED
                                    JobProgress.State.UNKNOWN -> null
                                }
                                journalId?.let { id -> journalState?.let { st -> runCatching { journal.update(id, st, "IPP " + j.state.name) } } }
                            }
                        } else if (kind == TransportKind.RAW_9100 || kind == TransportKind.LPD) runner.followPjlPrinter(p, f) { s ->
                            if (s.state != PrinterStatus.State.UNKNOWN) scope.launch {
                                if (followToken === f) status = "$base\n" + ctx.getString(R.string.printer_says, s.message)
                                journalId?.let { id -> runCatching { journal.update(id, JournalEntry.State.SENT, s.message) } }
                            }
                        }
                    }
                }
            }
            runCatching {
                history.add(HistoryEntry(System.currentTimeMillis(), p.endpoint.name, docName, pages, cp, ok, msg.lineSequence().first(), "app"))
                analytics.log(
                    "print_result",
                    mapOf(
                        "source" to "app", "ok" to ok, "profile" to p.profileId, "transport" to result?.transportUsed?.substringBefore(' '),
                        "error" to errorKind?.name, "pages" to pages, "copies" to cp, "paper" to pp.name, "ranges" to ranges.isNotBlank(),
                        "color" to (col == ColorMode.COLOR), "duplex" to dx.name, "scale" to ro.scale.name, "nup" to ro.effectiveNUp,
                        "doc_mode" to ro.docMode, "quality" to ro.quality.name,
                        "input" to if (test) "test" else ctx.contentResolver.getType(uri!!)?.substringBefore('/'),
                    ),
                )
            }
        }
    }

    val canPrint = printer != null && (file != null || testMode) && !officeFile && token == null && rangeError == null

    Column(Modifier.fillMaxSize()) {
        val tap = rememberHapticTap()
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (printer == null) Text(stringResource(R.string.pick_printer_first), color = MaterialTheme.colorScheme.error)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(enabled = token == null, shape = androidx.compose.foundation.shape.RoundedCornerShape(50), onClick = {
                    tap()
                    picker.launch(arrayOf("application/pdf", "image/*", "text/plain", "application/msword", "application/vnd.openxmlformats-officedocument.*", "application/vnd.ms-*"))
                }) { Text(stringResource(if (file == null || testMode) R.string.choose_file else R.string.change_file)) }
                OutlinedButton(enabled = token == null, shape = androidx.compose.foundation.shape.RoundedCornerShape(50), onClick = { tap(); docScanner() }) {
                    Text(stringResource(R.string.scan_button))
                }
                OutlinedButton(enabled = token == null, shape = androidx.compose.foundation.shape.RoundedCornerShape(50), onClick = { tap(); testMode = true; pagesText = "" }) {
                    Text(stringResource(R.string.test_page))
                }
            }
            if (officeFile) Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.office_title), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.office_body), style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        // AirPrint-style floating paper preview stage, pinch to zoom.
        PaperStage(Modifier.weight(1f).fillMaxWidth()) {
            if (testMode || file != null) {
                Box(
                    Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp)
                        .pointerInput(Unit) {
                            detectTransformGestures { _, panChange, z, _ ->
                                pZoom = (pZoom * z).coerceIn(1f, 6f)
                                pPan = if (pZoom <= 1f) Offset.Zero else pPan + panChange
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
                        color = Color.White,
                        shadowElevation = 6.dp,
                        modifier = Modifier.fillMaxSize().clipToBounds(),
                    ) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            androidx.compose.animation.Crossfade(
                                targetState = previewImg,
                                animationSpec = androidx.compose.animation.core.tween(180),
                                label = "printPreview",
                            ) { img ->
                                if (img != null) {
                                    Image(
                                        img,
                                        stringResource(R.string.preview),
                                        Modifier.fillMaxSize().graphicsLayer(scaleX = pZoom, scaleY = pZoom, translationX = pPan.x, translationY = pPan.y),
                                        contentScale = ContentScale.Fit,
                                    )
                                }
                            }
                            if (previewLoading) CircularProgressIndicator()
                            previewErr?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(8.dp)) }
                        }
                    }
                    if (previewImg != null) Surface(
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.80f),
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 8.dp).appleClickable {
                            compare = true; comparePrint = true; zoom = 1f; pan = Offset.Zero
                        },
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                androidx.compose.ui.res.painterResource(R.drawable.ic_compare),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                stringResource(R.string.compare_button),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.inverseOnSurface,
                            )
                        }
                    }
                    val pc = pageCount
                    if (pc != null) Surface(
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.80f),
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                        ) {
                            IconButton(enabled = previewPage > 0, onClick = { tap(); previewPage-- }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.prev), tint = MaterialTheme.colorScheme.inverseOnSurface, modifier = Modifier.size(18.dp))
                            }
                            Text(
                                stringResource(R.string.preview_page, previewPage + 1, pc),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.padding(horizontal = 6.dp),
                            )
                            IconButton(enabled = previewPage < pc - 1, onClick = { tap(); previewPage++ }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.next), tint = MaterialTheme.colorScheme.inverseOnSurface, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            } else {
                EmptyState(R.drawable.ic_import, stringResource(R.string.print_a_document), stringResource(R.string.quick_import_subtitle))
            }
        }

        // Visual mini-layout preset strip (AirPrint voucher/sheet selector).
        if ((testMode || file != null) && idLayout == null && !officeFile) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!isImage && (documentPages ?: 0) >= 2) LayoutMiniCard(
                    label = stringResource(R.string.preset_2_a4_short),
                    rows = 2, cols = 1, fillSlots = 2, dashed = cutLines,
                    selected = scale == ScaleMode.HALF_PACK && nUp == 1 && gridRows == 0,
                    enabled = token == null,
                ) { scale = ScaleMode.HALF_PACK; nUp = 1; clearGrid(); previewPage = 0 }
                LayoutMiniCard(
                    label = stringResource(R.string.preset_half_short),
                    rows = 2, cols = 1, fillSlots = 1, dashed = cutLines,
                    selected = scale == ScaleMode.HALF_TOP && nUp == 1 && gridRows == 0,
                    enabled = token == null,
                ) { scale = ScaleMode.HALF_TOP; nUp = 1; clearGrid(); previewPage = 0 }
                LayoutMiniCard(
                    label = stringResource(R.string.preset_dup_short),
                    rows = 2, cols = 1, fillSlots = 2, dashed = cutLines, duplicate = true,
                    selected = scale == ScaleMode.HALF_DUP && nUp == 1 && gridRows == 0,
                    enabled = token == null,
                ) { scale = ScaleMode.HALF_DUP; nUp = 1; clearGrid(); previewPage = 0 }
                LayoutMiniCard(
                    label = stringResource(R.string.preset_full_short),
                    rows = 1, cols = 1, fillSlots = 1, dashed = false,
                    selected = scale == ScaleMode.FIT && nUp == 1 && gridRows == 0,
                    enabled = token == null,
                ) { scale = ScaleMode.FIT; nUp = 1; clearGrid(); previewPage = 0 }
                if (!isImage) {
                    LayoutMiniCard(
                        label = stringResource(R.string.preset_2x2_short),
                        rows = 2, cols = 2, fillSlots = 4, dashed = cutLines,
                        selected = scale == ScaleMode.FIT && gridRows == 2 && gridCols == 2,
                        enabled = token == null,
                    ) { scale = ScaleMode.FIT; nUp = 4; gridRows = 2; gridCols = 2; previewPage = 0 }
                    LayoutMiniCard(
                        label = stringResource(R.string.preset_4x2_short),
                        rows = 4, cols = 2, fillSlots = 8, dashed = cutLines,
                        selected = scale == ScaleMode.FIT && gridRows == 4 && gridCols == 2,
                        enabled = token == null,
                    ) { scale = ScaleMode.FIT; nUp = 8; gridRows = 4; gridCols = 2; previewPage = 0 }
                }
                FilterChip(
                    selected = cutLines,
                    enabled = token == null,
                    onClick = { tap(); cutLines = !cutLines },
                    label = { Text(stringResource(R.string.cut_lines)) },
                )
                customPresets.forEach { p ->
                    FilterChip(false, enabled = token == null, onClick = { tap(); applyPreset(p); previewPage = 0 }, label = { Text(p.name) })
                }
                FilterChip(
                    selected = false,
                    enabled = token == null,
                    onClick = { tap(); savePresetOpen = true },
                    label = { Text("+ " + stringResource(R.string.preset_save_short)) },
                )
            }
        }
        if (savePresetOpen) AlertDialog(
            onDismissRequest = { savePresetOpen = false },
            title = { Text(stringResource(R.string.save_preset_title)) },
            text = {
                OutlinedTextField(
                    presetName, { presetName = it.take(40) },
                    label = { Text(stringResource(R.string.preset_name)) },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(enabled = presetName.isNotBlank(), onClick = {
                    val p = PrintPreset(
                        name = presetName.trim(), scale = scale, nUp = nUp,
                        gridRows = if (scale == ScaleMode.FIT) gridRows else 0,
                        gridCols = if (scale == ScaleMode.FIT) gridCols else 0,
                        marginMm = marginMm, landscape = landscape, cutLines = cutLines, color = color && canColor,
                    )
                    presetStore.save(p)
                    customPresets = presetStore.custom()
                    presetName = ""
                    savePresetOpen = false
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { savePresetOpen = false }) { Text(stringResource(R.string.cancel)) } },
        )

        // Page filmstrip.
        val pc = pageCount
        val src = preview?.first
        if ((testMode || file != null) && pc != null && pc > 0 && src != null && previewImg != null) {
            LazyRow(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(pc) { i -> PrintPageThumb(src, i, i == previewPage) { previewPage = i } }
            }
        }

        // Sticky primary action bar.
        Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Column {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                if (token != null) LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            printer?.endpoint?.name ?: stringResource(R.string.none_selected),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${paper.name} · ${stringResource(if (pagesText.isBlank()) R.string.all_pages else R.string.some_pages)} · " +
                                pluralStringResource(R.plurals.copies_count, copies, copies),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(enabled = token == null, onClick = { settingsSheet = true }) {
                        Icon(Icons.Filled.Settings, stringResource(R.string.print_settings))
                    }
                    if (token != null) OutlinedButton(
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                        onClick = { jobSheet = true },
                    ) { Text(stringResource(R.string.view_job)) }
                    else Button(
                        enabled = canPrint,
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 22.dp, vertical = 10.dp),
                        onClick = { tap(); startPrint() },
                    ) { Text(stringResource(R.string.print_button)) }
                }
            }
        }
    }

    if (compare) AlertDialog(
        onDismissRequest = { compare = false },
        title = { Text(stringResource(R.string.compare_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!comparePrint, { comparePrint = false; zoom = 1f; pan = Offset.Zero }, { Text(stringResource(R.string.compare_original)) })
                    FilterChip(comparePrint, { comparePrint = true; zoom = 1f; pan = Offset.Zero }, { Text(stringResource(R.string.compare_print)) })
                }
                Box(
                    Modifier.fillMaxWidth().aspectRatio((paper.widthMm / paper.heightMm).toFloat())
                        .background(Color.White).clipToBounds(),
                    contentAlignment = Alignment.Center,
                ) {
                    val img = if (comparePrint) previewImg else compareBefore
                    if (img != null) Image(
                        img, null,
                        Modifier.fillMaxSize()
                            .graphicsLayer(scaleX = zoom, scaleY = zoom, translationX = pan.x, translationY = pan.y)
                            .pointerInput(Unit) {
                                detectTransformGestures { _, panChange, z, _ ->
                                    zoom = (zoom * z).coerceIn(1f, 8f)
                                    pan = if (zoom <= 1f) Offset.Zero else pan + panChange
                                }
                            },
                    ) else CircularProgressIndicator()
                }
                Text(stringResource(R.string.compare_hint), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton({ compare = false }) { Text(stringResource(R.string.close)) } },
    )

    if (settingsSheet) ModalBottomSheet(
        onDismissRequest = { settingsSheet = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.print_settings), style = MaterialTheme.typography.titleLarge)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ if (copies > 1) copies-- }, enabled = token == null) { Text("−") }
                Text(pluralStringResource(R.plurals.copies_count, copies, copies), style = MaterialTheme.typography.titleMedium)
                OutlinedButton({ if (copies < 99) copies++ }, enabled = token == null) { Text("+") }
            }
            Text(stringResource(R.string.paper), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                papers.forEach { FilterChip(paper == it, { paper = it }, { Text(it.name) }, enabled = token == null) }
            }
            OutlinedTextField(
                pagesText, { pagesText = it.take(100) },
                label = { Text(stringResource(R.string.pages_label)) },
                placeholder = { Text(stringResource(R.string.pages_hint)) },
                singleLine = true,
                enabled = token == null,
                isError = rangeError != null,
                supportingText = rangeError?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                modifier = Modifier.fillMaxWidth(),
            )
            if (canColor) {
                Text(stringResource(R.string.color_label), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!color, { color = false }, { Text(stringResource(R.string.mono)) }, enabled = token == null)
                    FilterChip(color, { color = true }, { Text(stringResource(R.string.color)) }, enabled = token == null)
                }
            }
            if (!showColor) {
                Text(stringResource(R.string.quality_label), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        PrintQuality.AUTO to R.string.quality_auto,
                        PrintQuality.TEXT to R.string.quality_text,
                        PrintQuality.PHOTO to R.string.quality_photo,
                        PrintQuality.INK_SAVER to R.string.quality_ink,
                    ).forEach { (q, label) -> FilterChip(quality == q, { quality = q }, { Text(stringResource(label)) }, enabled = token == null) }
                }
                Text(stringResource(R.string.quality_note), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.dark_pages_label), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        InvertMode.AUTO to R.string.invert_auto,
                        InvertMode.ON to R.string.invert_on,
                        InvertMode.OFF to R.string.invert_off,
                    ).forEach { (im, label) ->
                        FilterChip(invertMode == im, { invertMode = im }, { Text(stringResource(label)) }, enabled = token == null)
                    }
                }
            }
            if (canDuplex) {
                Text(stringResource(R.string.sides_label), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(Duplex.NONE to R.string.one_sided, Duplex.LONG_EDGE to R.string.long_edge, Duplex.SHORT_EDGE to R.string.short_edge)
                        .forEach { (d, label) -> FilterChip(duplex == d, { duplex = d }, { Text(stringResource(label)) }, enabled = token == null) }
                }
            } else Text(stringResource(R.string.no_duplex), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.scale_label), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    ScaleMode.FIT to R.string.scale_fit,
                    ScaleMode.HALF_PACK to R.string.scale_half_pack,
                    ScaleMode.HALF_TOP to R.string.scale_half_page,
                    ScaleMode.HALF_DUP to R.string.scale_half_dup,
                    ScaleMode.ACTUAL to R.string.scale_actual,
                    ScaleMode.FILL to R.string.scale_fill,
                ).forEach { (m, label) ->
                    FilterChip(
                        scale == m && (m != ScaleMode.FIT || gridRows == 0 || (gridRows == 1 && gridCols == 1)),
                        {
                            scale = m
                            if (m == ScaleMode.HALF_PACK || m == ScaleMode.HALF_TOP || m == ScaleMode.HALF_DUP) {
                                nUp = 1
                                clearGrid()
                            }
                            previewPage = 0
                        },
                        { Text(stringResource(label)) },
                        enabled = token == null,
                    )
                }
            }
            if (!isImage) {
                Text(stringResource(R.string.grid_label), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1 to 1, 1 to 2, 2 to 2, 4 to 2).forEach { (r, c) ->
                        val selected = scale == ScaleMode.FIT && gridRows == r && gridCols == c
                        FilterChip(
                            selected,
                            { scale = ScaleMode.FIT; nUp = r * c; gridRows = r; gridCols = c; previewPage = 0 },
                            { Text(if (r == 1 && c == 1) "1×1" else "$r×$c") },
                            enabled = token == null,
                        )
                    }
                }
            } else Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.doc_mode), Modifier.weight(1f))
                Switch(docMode, { docMode = it }, enabled = token == null)
            }
            Text(stringResource(R.string.margin_label, marginMm.roundToInt()), style = MaterialTheme.typography.labelLarge)
            Slider(
                value = marginMm,
                onValueChange = { marginMm = it.coerceIn(0f, 20f) },
                valueRange = 0f..20f,
                steps = 19,
                enabled = token == null,
            )
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.cut_lines), Modifier.weight(1f))
                Switch(cutLines, { cutLines = it }, enabled = token == null)
            }
            Text(stringResource(R.string.orientation_label), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!landscape, { landscape = false; previewPage = 0 }, { Text(stringResource(R.string.portrait)) }, enabled = token == null)
                FilterChip(landscape, { landscape = true; previewPage = 0 }, { Text(stringResource(R.string.landscape)) }, enabled = token == null)
            }
            Text(stringResource(R.string.presets_label), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (PrintPresets.builtIn + customPresets).forEach { p ->
                    FilterChip(false, { applyPreset(p); previewPage = 0 }, { Text(p.name) }, enabled = token == null)
                }
            }
            OutlinedButton(enabled = token == null, onClick = { presetName = ""; savePresetOpen = true }) {
                Text(stringResource(R.string.save_preset))
            }

            val docPages = documentPages
            if (idLayout == IdCardSheet.Layout.DUPLEX && !canDuplex && docPages != null && docPages >= 2) {
                val odd = (1..docPages step 2).joinToString(",")
                val even = (2..docPages step 2).joinToString(",")
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.id_manual_title), style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(R.string.id_manual_body), style = MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(pagesText == odd, { pagesText = odd; previewPage = 0 }, { Text(stringResource(R.string.id_side1)) }, enabled = token == null)
                            FilterChip(pagesText == even, { pagesText = even; previewPage = 0 }, { Text(stringResource(R.string.id_side2)) }, enabled = token == null)
                        }
                    }
                }
            } else if (idLayout == IdCardSheet.Layout.DUPLEX && canDuplex) {
                Text(stringResource(R.string.id_duplex_auto), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }

            Button(enabled = token == null, onClick = { settingsSheet = false }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ok)) }
        }
    }

    if (jobSheet) ModalBottomSheet(
        onDismissRequest = { if (token == null) jobSheet = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.print_job), style = MaterialTheme.typography.titleLarge)
            Text(printer?.endpoint?.name ?: "", style = MaterialTheme.typography.titleSmall)
            if (token != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    AnimatedScanCard(Modifier.size(44.dp, 58.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val prog = jobProgress
                        if (prog != null) SmoothLinearProgress(prog, Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(status, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { token?.cancel() }) { Text(stringResource(R.string.cancel)) }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (jobOk) AnimatedSuccessCheckmark()
                    Text(
                        stringResource(if (jobOk) R.string.job_success else R.string.job_failed),
                        style = MaterialTheme.typography.titleMedium,
                        color = if (jobOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                }
                Text(status, style = MaterialTheme.typography.bodySmall)
                if (!jobOk) {
                    Text(stringResource(R.string.retry_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!jobOk) Button(onClick = { startPrint() }) { Text(stringResource(R.string.retry)) }
                    OutlinedButton(onClick = { jobSheet = false }) { Text(stringResource(R.string.close)) }
                }
                if (remoteJob != null) OutlinedButton(enabled = !remoteCancelling, onClick = {
                    val p = printer ?: return@OutlinedButton
                    val id = remoteJob ?: return@OutlinedButton
                    remoteCancelling = true
                    followToken?.cancel(); followToken = null
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { runner.cancelIppJob(p, id) }
                        status = ctx.getString(if (ok) R.string.remote_cancel_sent else R.string.remote_cancel_failed)
                        remoteJob = null; remoteCancelling = false
                    }
                }) { Text(stringResource(if (remoteCancelling) R.string.remote_cancelling else R.string.cancel_on_printer)) }
                if (printer != null) TextButton(onClick = {
                    status = ctx.getString(R.string.status_checking)
                    scope.launch {
                        val s = withContext(Dispatchers.IO) { runner.printerStatus(printer) }
                        status = ctx.getString(R.string.printer_says, s.message)
                    }
                }) { Text(stringResource(R.string.check_status)) }
            }
        }
    }
}

/** A thumbnail of one output page in the filmstrip. */
@Composable
private fun PrintPageThumb(source: ConfigurableSource, index: Int, selected: Boolean, onClick: () -> Unit) {
    var bmp by remember(source, index) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(source, index) {
        bmp = withContext(previewDispatcher) {
            runCatching {
                val full = PrintRunner.toBitmap(source.page(index))
                val small = Bitmap.createScaledBitmap(full, (full.width / 4).coerceAtLeast(1), (full.height / 4).coerceAtLeast(1), true)
                if (small !== full) full.recycle()
                small.asImageBitmap()
            }.getOrNull()
        }
    }
    val desc = stringResource(R.string.page_n, index + 1)
    Box(
        Modifier.size(48.dp, 64.dp)
            .border(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
            .clickable(onClick = onClick)
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) {
        bmp?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        Text(
            "${index + 1}",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.BottomEnd)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))
                .padding(horizontal = 3.dp),
        )
    }
}

/** AirPrint-style miniature paper layout thumbnail card with optional dashed cut lines. */
@Composable
private fun LayoutMiniCard(
    label: String,
    rows: Int,
    cols: Int,
    fillSlots: Int,
    dashed: Boolean,
    duplicate: Boolean = false,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    val bgColor = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surface
    val slotColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    val dashColor = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.7f) else MaterialTheme.colorScheme.outline
    Surface(
        modifier = Modifier
            .width(62.dp)
            .height(66.dp)
            .appleClickable(enabled = enabled, onClick = onClick),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
        color = bgColor,
        border = BorderStroke(if (selected) 2.dp else 1.dp, borderColor),
    ) {
        Column(
            Modifier.fillMaxSize().padding(vertical = 6.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            androidx.compose.foundation.Canvas(Modifier.size(28.dp, 36.dp)) {
                val w = size.width
                val h = size.height
                drawRoundRect(
                    color = Color.White,
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(3f, 3f),
                )
                drawRoundRect(
                    color = borderColor,
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(3f, 3f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.4f),
                )
                val pad = 3.5f
                val cellW = (w - pad * (cols + 1)) / cols
                val cellH = (h - pad * (rows + 1)) / rows
                var slot = 0
                for (r in 0 until rows) {
                    for (c in 0 until cols) {
                        if (slot < fillSlots) {
                            drawRoundRect(
                                color = if (duplicate && slot > 0) slotColor.copy(alpha = 0.65f) else slotColor,
                                topLeft = Offset(pad + c * (cellW + pad), pad + r * (cellH + pad)),
                                size = androidx.compose.ui.geometry.Size(cellW, cellH),
                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.5f, 1.5f),
                            )
                        }
                        slot++
                    }
                }
                if (dashed && (rows > 1 || cols > 1)) {
                    val effect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(3f, 2.5f))
                    for (r in 1 until rows) {
                        val yy = pad * 0.5f + r * (cellH + pad)
                        drawLine(dashColor, Offset(1f, yy), Offset(w - 1f, yy), strokeWidth = 1.2f, pathEffect = effect)
                    }
                    for (c in 1 until cols) {
                        val xx = pad * 0.5f + c * (cellW + pad)
                        drawLine(dashColor, Offset(xx, 1f), Offset(xx, h - 1f), strokeWidth = 1.2f, pathEffect = effect)
                    }
                }
            }
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
