package app.uprint.android

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.uprint.core.*
import kotlinx.coroutines.*

/** One worker thread for the preview: Android's PdfRenderer must not be used from two threads at once. */
@OptIn(ExperimentalCoroutinesApi::class)
private val previewDispatcher = Dispatchers.IO.limitedParallelism(1)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PrintScreen(printer: SavedPrinter?, file: Uri?, onPick: (Uri) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val runner = remember { PrintRunner(ctx) }
    val history = remember { PrintHistory(ctx) }
    val analytics = remember { Analytics(ctx) }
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
    var moreSettings by remember { mutableStateOf(false) }
    var docMode by remember { mutableStateOf(false) }
    var quality by remember { mutableStateOf(PrintQuality.AUTO) }
    var officeFile by remember { mutableStateOf(false) }
    var followToken by remember { mutableStateOf<CancellationToken?>(null) }
    // IPP job-id returned by the printer: lets the user cancel the job on the printer, not just locally.
    var remoteJob by remember { mutableStateOf<Int?>(null) }
    var remoteCancelling by remember { mutableStateOf(false) }
    val isImage = !testMode && file != null && remember(file) { ctx.contentResolver.getType(file)?.startsWith("image/") == true }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) { testMode = false; pagesText = ""; docMode = false; onPick(u) } }
    var scanTarget by remember { mutableStateOf<android.net.Uri?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = scanTarget
        if (ok && u != null) { testMode = false; pagesText = ""; docMode = true; nUp = 1; onPick(u) }
    }
    fun plainCamera() { runCatching { runner.newScanTarget() }.onSuccess { (_, u) -> scanTarget = u; camera.launch(u) }.onFailure { status = it.message ?: "" } }
    // Proper document scanner (crop + filters) when Play services has it; otherwise the plain camera + document mode.
    val docScanner = rememberDocumentScanner(
        onScanned = { s -> testMode = false; pagesText = ""; nUp = 1; onPick(ScanStore(ctx).uri(s)) },
        onUnavailable = { plainCamera() })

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
    fun closePreview() { val old = preview; preview = null; if (old != null) CoroutineScope(previewDispatcher).launch { runCatching { old.second.close() } } }
    // An ID card copy prints at actual size, so the card on paper has its real dimensions.
    // A two-sided template prints two-sided (flip on the long edge) when the printer can; otherwise in two runs, below.
    val idLayout = remember(file) { ScanStore.idCardLayout(ctx, file) }
    LaunchedEffect(file, printer?.endpoint?.id) {
        if (idLayout != null) { scale = ScaleMode.ACTUAL; nUp = 1; if (idLayout == IdCardSheet.Layout.DUPLEX && canDuplex) duplex = Duplex.LONG_EDGE }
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
    val renderOptions = RenderOptions(scale, nUp, selection, docMode && isImage, quality)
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
    DisposableEffect(Unit) { onDispose { token?.cancel(); followToken?.cancel(); closePreview() } }
    val pageCount = documentPages?.let { n -> ((selection?.size ?: n) + nUp - 1) / nUp }
    val rangeError = documentPages?.let { n -> runCatching { parsePageRanges(pagesText, n) }.exceptionOrNull()?.message }

    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.print_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.printer_label, printer?.endpoint?.name ?: stringResource(R.string.none_selected)), style = MaterialTheme.typography.titleSmall)
        if (printer == null) Text(stringResource(R.string.pick_printer_first), color = MaterialTheme.colorScheme.error)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(enabled = token == null, onClick = { picker.launch(arrayOf("application/pdf", "image/*", "text/plain", "application/msword", "application/vnd.openxmlformats-officedocument.*", "application/vnd.ms-*")) }) {
                Text(stringResource(if (file == null || testMode) R.string.choose_file else R.string.change_file))
            }
            OutlinedButton(enabled = token == null, onClick = docScanner) { Text(stringResource(R.string.scan_button)) }
            OutlinedButton(enabled = token == null, onClick = { testMode = true; pagesText = "" }) { Text(stringResource(R.string.test_page)) }
        }
        if (officeFile) Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.office_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.office_body), style = MaterialTheme.typography.bodySmall)
            }
        }

        // Preview card
        if (testMode || file != null) Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.preview), style = MaterialTheme.typography.titleSmall, modifier = Modifier.fillMaxWidth())
                Box(Modifier.fillMaxWidth().aspectRatio((paper.widthMm / paper.heightMm).toFloat()).background(Color.White), contentAlignment = Alignment.Center) {
                    previewImg?.let { Image(it, null, Modifier.fillMaxSize()) }
                    if (previewLoading) CircularProgressIndicator()
                    previewErr?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(8.dp)) }
                }
                if (pageCount != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(enabled = previewPage > 0, onClick = { previewPage-- }) { Text(stringResource(R.string.prev)) }
                    Text(stringResource(R.string.preview_page, previewPage + 1, pageCount))
                    TextButton(enabled = previewPage < pageCount - 1, onClick = { previewPage++ }) { Text(stringResource(R.string.next)) }
                }
                Text(stringResource(R.string.preview_note), style = MaterialTheme.typography.bodySmall)
                TextButton(enabled = previewImg != null, onClick = { compare = true; comparePrint = true; zoom = 1f; pan = Offset.Zero }) {
                    Text(stringResource(R.string.compare_button))
                }
            }
        }

        // Print quality for the black-and-white path (applies to every document, not just ID cards).
        if ((testMode || file != null) && !showColor) {
            Text(stringResource(R.string.quality_label), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(PrintQuality.AUTO to R.string.quality_auto, PrintQuality.TEXT to R.string.quality_text,
                    PrintQuality.PHOTO to R.string.quality_photo, PrintQuality.INK_SAVER to R.string.quality_ink).forEach { (q, label) ->
                    FilterChip(quality == q, { quality = q }, { Text(stringResource(label)) }, enabled = token == null)
                }
            }
            Text(stringResource(R.string.quality_note), style = MaterialTheme.typography.bodySmall)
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
                    Box(Modifier.fillMaxWidth().aspectRatio((paper.widthMm / paper.heightMm).toFloat())
                        .background(Color.White).clipToBounds(), contentAlignment = Alignment.Center) {
                        val img = if (comparePrint) previewImg else compareBefore
                        if (img != null) Image(img, null, Modifier.fillMaxSize()
                            .graphicsLayer(scaleX = zoom, scaleY = zoom, translationX = pan.x, translationY = pan.y)
                            .pointerInput(Unit) {
                                detectTransformGestures { _, panChange, z, _ ->
                                    zoom = (zoom * z).coerceIn(1f, 8f)
                                    pan = if (zoom <= 1f) Offset.Zero else pan + panChange
                                }
                            })
                        else CircularProgressIndicator()
                    }
                    Text(stringResource(R.string.compare_hint), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton({ compare = false }) { Text(stringResource(R.string.close)) } })


        // Two-sided ID card template on a printer without duplex: print the fronts, flip the paper, print the backs.
        val docPages = documentPages
        if (idLayout == IdCardSheet.Layout.DUPLEX && !canDuplex && docPages != null && docPages >= 2) {
            val odd = (1..docPages step 2).joinToString(","); val even = (2..docPages step 2).joinToString(",")
            LaunchedEffect(docPages) { if (pagesText.isBlank()) pagesText = odd }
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
        } else if (idLayout == IdCardSheet.Layout.DUPLEX && canDuplex)
            Text(stringResource(R.string.id_duplex_auto), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)

        // Everyday choices stay in view; the rest has sensible defaults (A4, all pages, one-sided, fit to page) under "More settings".
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ if (copies > 1) copies-- }, enabled = token == null) { Text("−") }
            Text(stringResource(R.string.copies, copies))
            OutlinedButton({ if (copies < 99) copies++ }, enabled = token == null) { Text("+") }
        }
        if (canColor) {
            Text(stringResource(R.string.color_label), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!color, { color = false }, { Text(stringResource(R.string.mono)) }, enabled = token == null)
                FilterChip(color, { color = true }, { Text(stringResource(R.string.color)) }, enabled = token == null)
            }
        }
        val summary = listOf(paper.name,
            stringResource(if (pagesText.isBlank()) R.string.all_pages else R.string.some_pages),
            stringResource(when (duplex) { Duplex.LONG_EDGE -> R.string.long_edge; Duplex.SHORT_EDGE -> R.string.short_edge; else -> R.string.one_sided }),
            stringResource(when (scale) { ScaleMode.ACTUAL -> R.string.scale_actual; ScaleMode.FILL -> R.string.scale_fill; else -> R.string.scale_fit })
        ).joinToString(" · ")
        TextButton(onClick = { moreSettings = !moreSettings }, contentPadding = PaddingValues(0.dp)) {
            Text((if (moreSettings) "▲ " else "▼ ") + stringResource(R.string.more_settings) + if (moreSettings) "" else ": $summary")
        }
        if (moreSettings) {
        Text(stringResource(R.string.paper), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { papers.forEach { FilterChip(paper == it, { paper = it }, { Text(it.name) }, enabled = token == null) } }
        OutlinedTextField(pagesText, { pagesText = it.take(100) }, label = { Text(stringResource(R.string.pages_label)) }, placeholder = { Text(stringResource(R.string.pages_hint)) },
            singleLine = true, enabled = token == null, isError = rangeError != null, supportingText = rangeError?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii), modifier = Modifier.fillMaxWidth())
        if (canDuplex) {
            Text(stringResource(R.string.sides_label), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(Duplex.NONE to R.string.one_sided, Duplex.LONG_EDGE to R.string.long_edge, Duplex.SHORT_EDGE to R.string.short_edge).forEach { (d, label) ->
                    FilterChip(duplex == d, { duplex = d }, { Text(stringResource(label)) }, enabled = token == null)
                }
            }
        } else Text(stringResource(R.string.no_duplex), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.scale_label), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(ScaleMode.FIT to R.string.scale_fit, ScaleMode.ACTUAL to R.string.scale_actual, ScaleMode.FILL to R.string.scale_fill).forEach { (m, label) ->
                FilterChip(scale == m, { scale = m }, { Text(stringResource(label)) }, enabled = token == null)
            }
        }
        if (!isImage) {
            Text(stringResource(R.string.nup_label), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1, 2, 4).forEach { n -> FilterChip(nUp == n, { nUp = n; previewPage = 0 }, { Text("$n") }, enabled = token == null) }
            }
        } else Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.doc_mode), Modifier.weight(1f)); Switch(docMode, { docMode = it }, enabled = token == null)
        }
        }
        // A page range with a mistake must be visible even while "More settings" is closed.
        if (!moreSettings && rangeError != null) Text(rangeError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = printer != null && (file != null || testMode) && !officeFile && token == null && rangeError == null, onClick = {
                followToken?.cancel(); followToken = null; remoteJob = null; remoteCancelling = false
                val c = CancellationToken(); token = c; status = ctx.getString(R.string.status_rendering)
                val p = printer!!; val ranges = pagesText; val cp = copies; val pp = paper; val test = testMode; val uri = file
                val ro = renderOptions.copy(pages = null); val col = if (showColor) ColorMode.COLOR else ColorMode.MONO; val dx = if (canDuplex) duplex else Duplex.NONE
                scope.launch {
                    var pages = 0
                    var result: JobResult? = null
                    var errorKind: ErrorKind? = null
                    val docName = if (test) ctx.getString(R.string.test_doc_name) else runCatching { runner.displayName(uri!!) }.getOrDefault("document")
                    val msg = withContext(Dispatchers.IO) {
                        try {
                            val (src, closer) = if (test) runner.testDocument(pp, p.profile.rasterDpi) else runner.open(uri!!, null, pp, p.profile.rasterDpi, c)
                            try {
                                val sel = parsePageRanges(ranges, src.documentPages)?.flatMap { it.toList() }
                                src.configure(ro.copy(pages = sel))
                                pages = sel?.size ?: src.documentPages
                                val r = runner.print(p, src, PrintOptions(pp, cp, dx, "PrintScan Pro", color = col), c, object : JobListener {
                                    override fun onRendering(page: Int, total: Int) { scope.launch { status = ctx.getString(R.string.status_rendered, page, total) } }
                                    override fun onSending(bytes: Long, total: Long) { scope.launch { status = ctx.getString(R.string.status_sending, (bytes / 1024).toInt(), (total / 1024).toInt()) } }
                                })
                                result = r; errorKind = r.finalError?.kind
                                if (r.success) ctx.getString(R.string.status_sent, r.transportUsed)
                                else ctx.getString(R.string.status_failed, r.finalError?.message ?: "?") + "\n" + r.attempts.joinToString("\n") { "• ${it.transport}: ${it.error ?: "ok"}" }
                            } finally { closer.close() }
                        } catch (e: PrintException) { errorKind = e.kind; if (e.kind == ErrorKind.CANCELLED) ctx.getString(R.string.status_cancelled) else ctx.getString(R.string.status_failed, e.message) }
                        catch (e: Exception) { ctx.getString(R.string.status_failed, e.message ?: e.javaClass.simpleName) }
                    }
                    status = msg; token = null
                    val ok = result?.success == true
                    if (ok) {
                        val f = CancellationToken(); followToken = f
                        val base = msg
                        val jobId = result?.remoteJobId
                        val kind = p.endpoint.transportOrder.first()
                        if (jobId != null && kind == TransportKind.IPP) remoteJob = jobId
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                if (jobId != null && kind == TransportKind.IPP) runner.followIppJob(p, jobId, f) { j ->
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
                                    }
                                }
                                else if (kind == TransportKind.RAW_9100 || kind == TransportKind.LPD) runner.followPjlPrinter(p, f) { s ->
                                    if (s.state != PrinterStatus.State.UNKNOWN) scope.launch { if (followToken === f) status = "$base\n" + ctx.getString(R.string.printer_says, s.message) }
                                }
                            }
                        }
                    }
                    runCatching {
                        history.add(HistoryEntry(System.currentTimeMillis(), p.endpoint.name, docName, pages, cp, ok, msg.lineSequence().first(), "app"))
                        analytics.log("print_result", mapOf("source" to "app", "ok" to ok, "profile" to p.profileId, "transport" to result?.transportUsed?.substringBefore(' '),
                            "error" to errorKind?.name, "pages" to pages, "copies" to cp, "paper" to pp.name, "ranges" to ranges.isNotBlank(),
                            "color" to (col == ColorMode.COLOR), "duplex" to dx.name, "scale" to ro.scale.name, "nup" to ro.nUp, "doc_mode" to ro.docMode, "quality" to ro.quality.name,
                            "input" to if (test) "test" else ctx.contentResolver.getType(uri!!)?.substringBefore('/')))
                    }
                }
            }) { Text(stringResource(R.string.print_button)) }
            OutlinedButton(enabled = token != null, onClick = { token?.cancel() }) { Text(stringResource(R.string.cancel)) }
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
            TextButton(enabled = token == null && !remoteCancelling, onClick = onBack) { Text(stringResource(R.string.back)) }
        }
        if (token != null) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (status.isNotEmpty()) Card(Modifier.fillMaxWidth(), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) { Text(status, Modifier.padding(12.dp)) }
        if (printer != null && token == null) TextButton(onClick = {
            status = ctx.getString(R.string.status_checking)
            scope.launch { val s = withContext(Dispatchers.IO) { runner.printerStatus(printer) }; status = ctx.getString(R.string.printer_says, s.message) }
        }) { Text(stringResource(R.string.check_status)) }
    }
}
