package app.uprint.android

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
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
    val papers = printer?.profile?.papers?.toList() ?: listOf(PaperSize.A4)
    // Default to A4 only when the printer offers it; otherwise its first supported size.
    var paper by remember(printer?.endpoint?.id) { mutableStateOf(if (PaperSize.A4 in papers) PaperSize.A4 else papers.first()) }
    var copies by remember { mutableIntStateOf(1) }
    var pagesText by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var token by remember { mutableStateOf<CancellationToken?>(null) }
    var testMode by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) { testMode = false; pagesText = ""; onPick(u) } }

    // ---- Preview (rendered through the same raster + dither path the printer gets) ----
    var preview by remember { mutableStateOf<Pair<PageSource, AutoCloseable>?>(null) }
    var previewPage by remember { mutableIntStateOf(0) }
    var previewImg by remember { mutableStateOf<ImageBitmap?>(null) }
    var previewErr by remember { mutableStateOf<String?>(null) }
    var previewLoading by remember { mutableStateOf(false) }
    fun closePreview() { val old = preview; preview = null; if (old != null) CoroutineScope(previewDispatcher).launch { runCatching { old.second.close() } } }
    LaunchedEffect(file, testMode, paper) {
        closePreview(); previewImg = null; previewErr = null; previewPage = 0
        if (!testMode && file == null) return@LaunchedEffect
        previewLoading = true
        preview = withContext(previewDispatcher) {
            runCatching { if (testMode) runner.testDocument(paper, PrintRunner.PREVIEW_DPI) else runner.open(file!!, null, paper, PrintRunner.PREVIEW_DPI) }
                .onFailure { previewErr = it.message ?: it.javaClass.simpleName }.getOrNull()
        }
        if (preview == null) previewLoading = false
    }
    LaunchedEffect(preview, previewPage) {
        val p = preview ?: return@LaunchedEffect
        previewLoading = true
        previewImg = withContext(previewDispatcher) {
            runCatching { PrintRunner.toBitmap(p.first.page(previewPage.coerceIn(0, p.first.pageCount - 1))).asImageBitmap() }
                .onFailure { previewErr = it.message }.getOrNull()
        }
        previewLoading = false
    }
    DisposableEffect(Unit) { onDispose { token?.cancel(); closePreview() } }
    val pageCount = preview?.first?.pageCount
    val rangeError = pageCount?.let { n -> runCatching { parsePageRanges(pagesText, n) }.exceptionOrNull()?.message }

    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.print_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.printer_label, printer?.endpoint?.name ?: stringResource(R.string.none_selected)), style = MaterialTheme.typography.titleSmall)
        if (printer == null) Text(stringResource(R.string.pick_printer_first), color = MaterialTheme.colorScheme.error)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(enabled = token == null, onClick = { picker.launch(arrayOf("application/pdf", "image/*", "text/plain")) }) {
                Text(stringResource(if (file == null || testMode) R.string.choose_file else R.string.change_file))
            }
            OutlinedButton(enabled = token == null, onClick = { testMode = true; pagesText = "" }) { Text(stringResource(R.string.test_page)) }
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
            }
        }

        Text(stringResource(R.string.paper), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { papers.forEach { FilterChip(paper == it, { paper = it }, { Text(it.name) }, enabled = token == null) } }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ if (copies > 1) copies-- }, enabled = token == null) { Text("−") }
            Text(stringResource(R.string.copies, copies))
            OutlinedButton({ if (copies < 99) copies++ }, enabled = token == null) { Text("+") }
        }
        OutlinedTextField(pagesText, { pagesText = it.take(100) }, label = { Text(stringResource(R.string.pages_label)) }, placeholder = { Text(stringResource(R.string.pages_hint)) },
            singleLine = true, enabled = token == null, isError = rangeError != null, supportingText = rangeError?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii), modifier = Modifier.fillMaxWidth())
        if (printer?.profile?.supportsDuplex != true) Text(stringResource(R.string.no_duplex), style = MaterialTheme.typography.bodySmall)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = printer != null && (file != null || testMode) && token == null && rangeError == null, onClick = {
                val c = CancellationToken(); token = c; status = ctx.getString(R.string.status_rendering)
                val p = printer!!; val ranges = pagesText; val cp = copies; val pp = paper; val test = testMode; val uri = file
                scope.launch {
                    var pages = 0
                    var result: JobResult? = null
                    var errorKind: ErrorKind? = null
                    val docName = if (test) ctx.getString(R.string.test_doc_name) else runCatching { runner.displayName(uri!!) }.getOrDefault("document")
                    val msg = withContext(Dispatchers.IO) {
                        try {
                            val (src, closer) = if (test) runner.testDocument(pp, p.profile.rasterDpi) else runner.open(uri!!, null, pp, p.profile.rasterDpi, c)
                            try {
                                val selected = selectPages(src, parsePageRanges(ranges, src.pageCount), src.pageCount)
                                pages = selected.pageCount
                                val r = runner.print(p, selected, PrintOptions(pp, cp, Duplex.NONE, "Universal Print"), c, object : JobListener {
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
                    runCatching {
                        history.add(HistoryEntry(System.currentTimeMillis(), p.endpoint.name, docName, pages, cp, ok, msg.lineSequence().first(), "app"))
                        analytics.log("print_result", mapOf("source" to "app", "ok" to ok, "profile" to p.profileId, "transport" to result?.transportUsed?.substringBefore(' '),
                            "error" to errorKind?.name, "pages" to pages, "copies" to cp, "paper" to pp.name, "ranges" to ranges.isNotBlank(),
                            "input" to if (test) "test" else ctx.contentResolver.getType(uri!!)?.substringBefore('/')))
                    }
                }
            }) { Text(stringResource(R.string.print_button)) }
            OutlinedButton(enabled = token != null, onClick = { token?.cancel() }) { Text(stringResource(R.string.cancel)) }
            TextButton(enabled = token == null, onClick = onBack) { Text(stringResource(R.string.back)) }
        }
        if (token != null) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (status.isNotEmpty()) Card(Modifier.fillMaxWidth(), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) { Text(status, Modifier.padding(12.dp)) }
    }
}
