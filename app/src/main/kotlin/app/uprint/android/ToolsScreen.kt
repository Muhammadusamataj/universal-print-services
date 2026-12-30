package app.uprint.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.Card
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import app.uprint.core.CancellationToken
import app.uprint.core.ColorMode
import app.uprint.core.PaperSize
import app.uprint.core.PrintOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Utilities that work on any PDF: merge, compress, the guide and the print history. */
@Composable
fun ToolsScreen(
    selectedPrinter: SavedPrinter? = null,
    onHistory: () -> Unit,
    onGuide: () -> Unit = {},
    onOpenCounter: () -> Unit = {},
    onOpenPrint: (Uri) -> Unit = {},
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var pendingMerge by remember { mutableStateOf<List<Uri>?>(null) }
    var pendingCompress by remember { mutableStateOf<Uri?>(null) }
    var extractFile by remember { mutableStateOf<File?>(null) }
    var extractCount by remember { mutableIntStateOf(0) }
    var extractRange by remember { mutableStateOf("") }
    var extractDialog by remember { mutableStateOf(false) }
    var splitFile by remember { mutableStateOf<File?>(null) }
    var splitCount by remember { mutableIntStateOf(0) }
    var splitAt by remember { mutableStateOf("") }
    var splitDialog by remember { mutableStateOf(false) }
    var wmFile by remember { mutableStateOf<File?>(null) }
    var wmDialog by remember { mutableStateOf(false) }
    var wmText by remember { mutableStateOf("CONFIDENTIAL") }
    var wmAlpha by remember { mutableFloatStateOf(55f) }
    var pnumFile by remember { mutableStateOf<File?>(null) }
    var pnumDialog by remember { mutableStateOf(false) }
    var pnumPos by remember { mutableStateOf(PageNumberPosition.BOTTOM_CENTER) }
    var pnumTotal by remember { mutableStateOf(true) }
    var spreadFile by remember { mutableStateOf<File?>(null) }
    var spreadDialog by remember { mutableStateOf(false) }
    var spreadRatio by remember { mutableFloatStateOf(0.5f) }
    var spreadRtl by remember { mutableStateOf(false) }
    var protectFile by remember { mutableStateOf<File?>(null) }
    var protectDialog by remember { mutableStateOf(false) }
    var protectPassword by remember { mutableStateOf("") }
    var pendingLongImage by remember { mutableStateOf<Uri?>(null) }
    var pendingDocx by remember { mutableStateOf<Uri?>(null) }
    var compressFile by remember { mutableStateOf<File?>(null) }
    var compressDialog by remember { mutableStateOf(false) }
    var compressPreset by remember { mutableStateOf(CompressPreset.BALANCED) }
    var normalizeFile by remember { mutableStateOf<File?>(null) }
    var normalizeDialog by remember { mutableStateOf(false) }
    var normalizeSize by remember { mutableStateOf(NormalizePageSize.A4) }
    var qrResult by remember { mutableStateOf<String?>(null) }
    var wifiOpen by remember { mutableStateOf(false) }
    var unlockFile by remember { mutableStateOf<File?>(null) }
    var unlockDialog by remember { mutableStateOf(false) }
    var unlockPassword by remember { mutableStateOf("") }
    var passportUri by remember { mutableStateOf<Uri?>(null) }
    var passportDialog by remember { mutableStateOf(false) }
    var passportSize by remember { mutableStateOf(PassportSize.STANDARD_35X45) }
    var passportCopies by remember { mutableIntStateOf(8) }
    var splitSizeFile by remember { mutableStateOf<File?>(null) }
    var splitSizeDialog by remember { mutableStateOf(false) }
    var splitSizeLimit by remember { mutableStateOf(SplitSizeLimit.MB_1) }
    var expenseDialog by remember { mutableStateOf(false) }
    var expenseEntries by remember { mutableStateOf<List<ExpenseEntry>>(emptyList()) }
    var expenseBusy by remember { mutableStateOf(false) }
    var expiryDialog by remember { mutableStateOf(false) }
    var expiryItems by remember { mutableStateOf<List<ExpiryReminder>>(emptyList()) }
    val scanQr = rememberQrScanner(
        onResult = { value -> qrResult = value },
        onError = { msg -> status = ctx.getString(R.string.qr_unavailable, msg) },
    )

    fun copyIn(uri: Uri): File {
        val f = File(ctx.cacheDir, "tool-${System.currentTimeMillis()}-${uri.hashCode()}.pdf")
        ctx.contentResolver.openInputStream(uri)?.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
            ?: error("Cannot read the file")
        return f
    }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { target ->
        val merge = pendingMerge
        val compress = pendingCompress
        pendingMerge = null
        pendingCompress = null
        if (target == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val out = File(ctx.cacheDir, "tool-out-${System.currentTimeMillis()}.pdf")
                    when {
                        merge != null -> {
                            val inputs = merge.map { copyIn(it) }
                            try { PdfTools.merge(inputs, out) } finally { inputs.forEach { it.delete() } }
                        }
                        compress != null -> {
                            val src = copyIn(compress)
                            try { PdfPro.compress(ctx, src, out) } finally { src.delete() }
                        }
                        else -> error("Nothing to do")
                    }
                    try { PdfTools.copyTo(ctx.contentResolver, out, target) } finally { out.delete() }
                }
            }
            busy = false
            status = r.fold(
                { ctx.getString(R.string.export_done) },
                { ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) },
            )
        }
    }

    val pickMerge = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) { pendingMerge = uris; save.launch("merged.pdf") }
    }
    val pickCompress = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val f = withContext(Dispatchers.IO) { runCatching { copyIn(uri) } }
            busy = false
            f.onSuccess { compressFile = it; compressDialog = true }
                .onFailure { status = ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) }
        }
    }
    val saveCompress = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { target ->
        val file = compressFile; compressFile = null
        if (target == null || file == null) { file?.delete(); return@rememberLauncherForActivityResult }
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val out = File(ctx.cacheDir, "compress-tool-${System.currentTimeMillis()}.pdf")
                    try {
                        PdfPro.compressPreset(ctx, file, out, compressPreset)
                        PdfTools.copyTo(ctx.contentResolver, out, target)
                    } finally {
                        out.delete(); file.delete()
                    }
                }
            }
            busy = false
            status = r.fold({ ctx.getString(R.string.export_done) }, { ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) })
        }
    }
    val pickNormalize = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val f = withContext(Dispatchers.IO) { runCatching { copyIn(uri) } }
            busy = false
            f.onSuccess { normalizeFile = it; normalizeDialog = true }
                .onFailure { status = ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) }
        }
    }
    val saveNormalize = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { target ->
        val file = normalizeFile; normalizeFile = null
        if (target == null || file == null) { file?.delete(); return@rememberLauncherForActivityResult }
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val out = File(ctx.cacheDir, "resize-tool-${System.currentTimeMillis()}.pdf")
                    try {
                        PdfPro.normalizePageSize(ctx, file, out, normalizeSize)
                        PdfTools.copyTo(ctx.contentResolver, out, target)
                    } finally {
                        out.delete(); file.delete()
                    }
                }
            }
            busy = false
            status = r.fold({ ctx.getString(R.string.export_done) }, { ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) })
        }
    }
    val pickExtract = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                val info = withContext(Dispatchers.IO) {
                    runCatching { val f = copyIn(uri); f to PdfTools.pageCount(f) }
                }
                busy = false
                info.onSuccess { (f, n) -> extractFile = f; extractCount = n; extractRange = ""; extractDialog = true }
                    .onFailure { status = ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) }
            }
        }
    }
    val saveExtract = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { target ->
        val file = extractFile
        extractFile = null
        if (target == null || file == null) { file?.delete(); return@rememberLauncherForActivityResult }
        val indexes = extractPageIndexes(extractRange, extractCount)
        if (indexes == null) { file.delete(); return@rememberLauncherForActivityResult }
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val out = File(ctx.cacheDir, "tool-out-${System.currentTimeMillis()}.pdf")
                    try {
                        PdfTools.extractPages(file, indexes, out)
                        PdfTools.copyTo(ctx.contentResolver, out, target)
                    } finally {
                        out.delete(); file.delete()
                    }
                }
            }
            busy = false
            status = r.fold(
                { ctx.getString(R.string.export_done) },
                { ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) },
            )
        }
    }
    val pickSplit = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                val info = withContext(Dispatchers.IO) {
                    runCatching { val f = copyIn(uri); f to PdfTools.pageCount(f) }
                }
                busy = false
                info.onSuccess { (f, n) -> splitFile = f; splitCount = n; splitAt = (n / 2).toString(); splitDialog = true }
                    .onFailure { status = ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) }
            }
        }
    }
    val saveSplit = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { target ->
        val file = splitFile
        splitFile = null
        val at = splitAt.toIntOrNull()
        val ranges = if (at != null) splitIndexes(splitCount, at) else null
        if (target == null || file == null || ranges == null) { file?.delete(); return@rememberLauncherForActivityResult }
        val splitPoint = ranges.first.size
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val p1 = File(ctx.cacheDir, "split-1-${System.currentTimeMillis()}.pdf")
                    val p2 = File(ctx.cacheDir, "split-2-${System.currentTimeMillis()}.pdf")
                    val zip = File(ctx.cacheDir, "split-${System.currentTimeMillis()}.zip")
                    try {
                        PdfTools.split(file, splitPoint, p1, p2)
                        PdfTools.zip(zip, listOf("part-1.pdf" to p1, "part-2.pdf" to p2))
                        PdfTools.copyTo(ctx.contentResolver, zip, target)
                    } finally {
                        p1.delete(); p2.delete(); zip.delete(); file.delete()
                    }
                }
            }
            busy = false
            status = r.fold(
                { ctx.getString(R.string.export_done) },
                { ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) },
            )
        }
    }

    var pendingText by remember { mutableStateOf<String?>(null) }
    val saveText = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { target ->
        val text = pendingText
        pendingText = null
        if (target == null || text == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openOutputStream(target)?.use { it.write(text.toByteArray()) } ?: error("Cannot write the file")
                }
            }
            busy = false
            status = r.fold(
                { ctx.getString(R.string.export_done) },
                { ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) },
            )
        }
    }
    val pickText = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                val r = withContext(Dispatchers.IO) {
                    runCatching {
                        val f = copyIn(uri)
                        try { PdfPro.extractText(ctx, f) } finally { f.delete() }
                    }
                }
                busy = false
                r.onSuccess { text ->
                    if (documentTextIsUsable(text)) { pendingText = text; saveText.launch("document.txt") }
                    else status = ctx.getString(R.string.pdf_text_empty)
                }.onFailure { status = ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) }
            }
        }
    }

    val saveWm = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { target ->
        val file = wmFile; wmFile = null
        val txt = wmText.trim()
        if (target == null || file == null || txt.isEmpty()) { file?.delete(); return@rememberLauncherForActivityResult }
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val out = File(ctx.cacheDir, "wm-tool-${System.currentTimeMillis()}.pdf")
                    try {
                        PdfExtras.addWatermark(file, out, txt, alpha = wmAlpha.toInt(), ctx = ctx)
                        PdfTools.copyTo(ctx.contentResolver, out, target)
                    } finally {
                        out.delete(); file.delete()
                    }
                }
            }
            busy = false
            status = r.fold({ ctx.getString(R.string.export_done) }, { ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) })
        }
    }
    val pickWm = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val f = withContext(Dispatchers.IO) { runCatching { copyIn(uri) } }
            busy = false
            f.onSuccess { wmFile = it; wmDialog = true }
                .onFailure { status = ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) }
        }
    }

    val savePnum = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { target ->
        val file = pnumFile; pnumFile = null
        if (target == null || file == null) { file?.delete(); return@rememberLauncherForActivityResult }
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val out = File(ctx.cacheDir, "pnum-tool-${System.currentTimeMillis()}.pdf")
                    try {
                        PdfExtras.addPageNumbers(file, out, pnumPos, pnumTotal, ctx = ctx)
                        PdfTools.copyTo(ctx.contentResolver, out, target)
                    } finally {
                        out.delete(); file.delete()
                    }
                }
            }
            busy = false
            status = r.fold({ ctx.getString(R.string.export_done) }, { ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) })
        }
    }
    val pickPnum = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val f = withContext(Dispatchers.IO) { runCatching { copyIn(uri) } }
            busy = false
            f.onSuccess { pnumFile = it; pnumDialog = true }
                .onFailure { status = ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) }
        }
    }

    val saveSpread = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { target ->
        val file = spreadFile; spreadFile = null
        if (target == null || file == null) { file?.delete(); return@rememberLauncherForActivityResult }
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val out = File(ctx.cacheDir, "spread-tool-${System.currentTimeMillis()}.pdf")
                    try {
                        PdfExtras.splitSpreads(file, out, spreadRatio, spreadRtl)
                        PdfTools.copyTo(ctx.contentResolver, out, target)
                    } finally {
                        out.delete(); file.delete()
                    }
                }
            }
            busy = false
            status = r.fold({ ctx.getString(R.string.export_done) }, { ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) })
        }
    }
    val pickSpread = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val f = withContext(Dispatchers.IO) { runCatching { copyIn(uri) } }
            busy = false
            f.onSuccess { spreadFile = it; spreadDialog = true }
                .onFailure { status = ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) }
        }
    }

    val saveLongImage = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")) { target ->
        val srcUri = pendingLongImage; pendingLongImage = null
        if (target == null || srcUri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val f = copyIn(srcUri)
                    try {
                        ctx.contentResolver.openOutputStream(target)?.use { out -> PdfExtras.exportLongImage(f, out) }
                            ?: error("Cannot write the file")
                    } finally {
                        f.delete()
                    }
                }
            }
            busy = false
            status = r.fold({ ctx.getString(R.string.export_done) }, { ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) })
        }
    }
    val pickLongImage = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { pendingLongImage = uri; saveLongImage.launch("long-image.jpg") }
    }

    val saveDocx = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    ) { target ->
        val srcUri = pendingDocx; pendingDocx = null
        if (target == null || srcUri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val f = copyIn(srcUri)
                    try {
                        val embeddedText = runCatching { PdfPro.extractText(ctx, f) }.getOrNull()
                        val textPages = if (!embeddedText.isNullOrBlank()) listOf(embeddedText) else emptyList()
                        ctx.contentResolver.openOutputStream(target)?.use { out ->
                            DocxExporter.writeFromPdf(f, "Document", textPages, out)
                        } ?: error("Cannot write the file")
                    } finally {
                        f.delete()
                    }
                }
            }
            busy = false
            status = r.fold({ ctx.getString(R.string.export_done) }, { ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) })
        }
    }
    val pickDocx = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { pendingDocx = uri; saveDocx.launch("document.docx") }
    }

    val saveProtect = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { target ->
        val file = protectFile; protectFile = null
        val pw = protectPassword; protectPassword = ""
        if (target == null || file == null || pw.isBlank()) { file?.delete(); return@rememberLauncherForActivityResult }
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val out = File(ctx.cacheDir, "protect-tool-${System.currentTimeMillis()}.pdf")
                    try {
                        PdfPro.protect(ctx, file, pw, out)
                        PdfTools.copyTo(ctx.contentResolver, out, target)
                    } finally {
                        out.delete(); file.delete()
                    }
                }
            }
            busy = false
            status = r.fold({ ctx.getString(R.string.export_done) }, { ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) })
        }
    }
    val pickProtect = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val f = withContext(Dispatchers.IO) { runCatching { copyIn(uri) } }
            busy = false
            f.onSuccess { protectFile = it; protectPassword = ""; protectDialog = true }
                .onFailure { status = ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) }
        }
    }
    val saveUnlock = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { target ->
        val file = unlockFile; unlockFile = null
        val pw = unlockPassword; unlockPassword = ""
        if (target == null || file == null || pw.isEmpty()) { file?.delete(); return@rememberLauncherForActivityResult }
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val out = File(ctx.cacheDir, "unlock-tool-${System.currentTimeMillis()}.pdf")
                    try {
                        PdfPro.unlock(ctx, file, pw, out)
                        PdfTools.copyTo(ctx.contentResolver, out, target)
                    } finally {
                        out.delete(); file.delete()
                    }
                }
            }
            busy = false
            status = r.fold({ ctx.getString(R.string.export_done) }, { ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) })
        }
    }
    val pickUnlock = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val f = withContext(Dispatchers.IO) { runCatching { copyIn(uri) } }
            busy = false
            f.onSuccess { unlockFile = it; unlockPassword = ""; unlockDialog = true }
                .onFailure { status = ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) }
        }
    }
    val pickPassport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { passportUri = uri; passportDialog = true }
    }
    val saveSplitSize = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { target ->
        val file = splitSizeFile; splitSizeFile = null
        if (target == null || file == null) { file?.delete(); return@rememberLauncherForActivityResult }
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val outDir = File(ctx.cacheDir, "splitsize-${System.currentTimeMillis()}").apply { mkdirs() }
                    val zip = File(ctx.cacheDir, "splitsize-${System.currentTimeMillis()}.zip")
                    try {
                        val parts = PdfPro.splitByMaxSize(ctx, file, splitSizeLimit.bytes, outDir)
                        PdfTools.zip(zip, parts.map { it.name to it })
                        PdfTools.copyTo(ctx.contentResolver, zip, target)
                    } finally {
                        outDir.deleteRecursively(); zip.delete(); file.delete()
                    }
                }
            }
            busy = false
            status = r.fold({ ctx.getString(R.string.export_done) }, { ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) })
        }
    }
    val pickSplitSize = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val f = withContext(Dispatchers.IO) { runCatching { copyIn(uri) } }
            busy = false
            f.onSuccess { splitSizeFile = it; splitSizeDialog = true }
                .onFailure { status = ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) }
        }
    }
    val saveExpenseCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { target ->
        if (target == null) return@rememberLauncherForActivityResult
        val rows = expenseEntries
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val csv = ExpenseParser.toCsv(rows)
                    ctx.contentResolver.openOutputStream(target)?.use { it.write(csv.toByteArray(Charsets.UTF_8)) }
                        ?: error("Cannot write CSV")
                }
            }
            status = r.fold({ ctx.getString(R.string.export_done) }, { ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) })
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        if (busy) SmoothLinearProgress(0.65f, Modifier.fillMaxWidth())
        AnimatedFloatingBanner(text = status, modifier = Modifier.align(Alignment.CenterHorizontally))

        InsetGroup(title = stringResource(R.string.tools_group_shop)) {
            InsetRow(
                title = stringResource(R.string.counter_mode_title),
                subtitle = stringResource(R.string.counter_mode_subtitle),
                icon = { Icon(painterResource(R.drawable.ic_print), null, Modifier.size(19.dp)) },
                iconBg = androidx.compose.ui.graphics.Color(0xFF10B981),
                onClick = onOpenCounter,
            )
            InsetRow(
                title = stringResource(R.string.qr_tool_title),
                subtitle = stringResource(R.string.qr_tool_body),
                icon = { Icon(painterResource(R.drawable.ic_scan), null, Modifier.size(19.dp)) },
                iconBg = androidx.compose.ui.graphics.Color(0xFF2563EB),
                onClick = scanQr,
            )
            InsetRow(
                title = stringResource(R.string.wifi_transfer_title),
                subtitle = stringResource(R.string.wifi_transfer_body),
                icon = { Icon(painterResource(R.drawable.ic_share), null, Modifier.size(19.dp)) },
                iconBg = androidx.compose.ui.graphics.Color(0xFF4F46E5),
                onClick = { wifiOpen = true },
            )
            InsetRow(
                title = stringResource(R.string.passport_tool_title),
                subtitle = stringResource(R.string.passport_tool_body),
                icon = { Icon(painterResource(R.drawable.ic_id_card), null, Modifier.size(19.dp)) },
                iconBg = androidx.compose.ui.graphics.Color(0xFF9333EA),
                onClick = { pickPassport.launch(arrayOf("image/*")) },
            )
            InsetRow(
                title = stringResource(R.string.expense_summary_title),
                subtitle = stringResource(R.string.expense_summary_body),
                icon = { Icon(painterResource(R.drawable.ic_ocr), null, Modifier.size(19.dp)) },
                iconBg = androidx.compose.ui.graphics.Color(0xFFD97706),
                onClick = {
                    expenseDialog = true
                    expenseBusy = true
                    scope.launch {
                        expenseEntries = withContext(Dispatchers.IO) {
                            val s = ScanStore(ctx)
                            s.list().mapNotNull { scan ->
                                val text = runCatching { s.ocrTextOf(scan) }.getOrNull().orEmpty()
                                ExpenseParser.parseReceipt(scan.file.name, scan.name, scan.file.lastModified(), text)
                            }
                        }
                        expenseBusy = false
                    }
                },
            )
            InsetRow(
                title = stringResource(R.string.expiry_reminder_title),
                subtitle = stringResource(R.string.expiry_tools_body),
                icon = { Icon(painterResource(R.drawable.ic_scan), null, Modifier.size(19.dp)) },
                iconBg = androidx.compose.ui.graphics.Color(0xFFE11D48),
                showDivider = false,
                onClick = { expiryItems = ExpiryStore(ctx).list(); expiryDialog = true },
            )
        }

        InsetGroup(title = stringResource(R.string.tools_group_pdf)) {
            InsetRow(
                title = stringResource(R.string.tool_merge_title),
                subtitle = stringResource(R.string.tool_merge_body),
                icon = { Icon(painterResource(R.drawable.ic_add_page), null, Modifier.size(19.dp)) },
                iconBg = androidx.compose.ui.graphics.Color(0xFF2563EB),
                onClick = { pickMerge.launch(arrayOf("application/pdf")) },
            )
            InsetRow(
                title = stringResource(R.string.tool_compress_title),
                subtitle = stringResource(R.string.tool_compress_body),
                icon = { Icon(painterResource(R.drawable.ic_filter), null, Modifier.size(19.dp)) },
                iconBg = androidx.compose.ui.graphics.Color(0xFF0D9488),
                onClick = { pickCompress.launch(arrayOf("application/pdf")) },
            )
            InsetRow(
                title = stringResource(R.string.normalize_size_title),
                subtitle = stringResource(R.string.normalize_size_body),
                icon = { Icon(painterResource(R.drawable.ic_grid), null, Modifier.size(19.dp)) },
                iconBg = androidx.compose.ui.graphics.Color(0xFF4F46E5),
                onClick = { pickNormalize.launch(arrayOf("application/pdf")) },
            )
            InsetRow(
                title = stringResource(R.string.extract_pages_title),
                subtitle = stringResource(R.string.extract_pages_body),
                icon = { Icon(painterResource(R.drawable.ic_ocr), null, Modifier.size(19.dp)) },
                iconBg = androidx.compose.ui.graphics.Color(0xFF0EA5E9),
                onClick = { pickExtract.launch(arrayOf("application/pdf")) },
            )
            InsetRow(
                title = stringResource(R.string.split_title),
                subtitle = stringResource(R.string.split_body),
                icon = { Icon(painterResource(R.drawable.ic_compare), null, Modifier.size(19.dp)) },
                iconBg = androidx.compose.ui.graphics.Color(0xFFEA580C),
                onClick = { pickSplit.launch(arrayOf("application/pdf")) },
            )
            InsetRow(
                title = stringResource(R.string.split_size_title),
                subtitle = stringResource(R.string.split_size_body),
                icon = { Icon(painterResource(R.drawable.ic_import), null, Modifier.size(19.dp)) },
                iconBg = androidx.compose.ui.graphics.Color(0xFFD97706),
                onClick = { pickSplitSize.launch(arrayOf("application/pdf")) },
            )
            InsetRow(
                title = stringResource(R.string.book_split_title),
                subtitle = stringResource(R.string.tool_spread_body),
                icon = { Icon(painterResource(R.drawable.ic_compare), null, Modifier.size(19.dp)) },
                iconBg = androidx.compose.ui.graphics.Color(0xFF7C3AED),
                onClick = { pickSpread.launch(arrayOf("application/pdf")) },
            )
            InsetRow(
                title = stringResource(R.string.watermark_pdf),
                subtitle = stringResource(R.string.tool_watermark_body),
                icon = { Icon(painterResource(R.drawable.ic_annotate), null, Modifier.size(19.dp)) },
                iconBg = androidx.compose.ui.graphics.Color(0xFF64748B),
                onClick = { pickWm.launch(arrayOf("application/pdf")) },
            )
            InsetRow(
                title = stringResource(R.string.page_numbers_pdf),
                subtitle = stringResource(R.string.tool_pagenum_body),
                icon = { Icon(painterResource(R.drawable.ic_grid), null, Modifier.size(19.dp)) },
                iconBg = androidx.compose.ui.graphics.Color(0xFF2563EB),
                showDivider = false,
                onClick = { pickPnum.launch(arrayOf("application/pdf")) },
            )
        }

        InsetGroup(title = stringResource(R.string.tools_group_export)) {
            InsetRow(
                title = stringResource(R.string.export_long_image),
                subtitle = stringResource(R.string.tool_long_image_body),
                icon = { Icon(painterResource(R.drawable.ic_import), null, Modifier.size(19.dp)) },
                iconBg = androidx.compose.ui.graphics.Color(0xFF10B981),
                onClick = { pickLongImage.launch(arrayOf("application/pdf")) },
            )
            InsetRow(
                title = stringResource(R.string.tool_docx_title),
                subtitle = stringResource(R.string.tool_docx_body),
                icon = { Icon(painterResource(R.drawable.ic_ocr), null, Modifier.size(19.dp)) },
                iconBg = androidx.compose.ui.graphics.Color(0xFF2563EB),
                onClick = { pickDocx.launch(arrayOf("application/pdf")) },
            )
            InsetRow(
                title = stringResource(R.string.pdf_text_title),
                subtitle = stringResource(R.string.pdf_text_body),
                icon = { Icon(painterResource(R.drawable.ic_folder), null, Modifier.size(19.dp)) },
                iconBg = androidx.compose.ui.graphics.Color(0xFF64748B),
                showDivider = false,
                onClick = { pickText.launch(arrayOf("application/pdf")) },
            )
        }

        InsetGroup(title = stringResource(R.string.tools_group_security)) {
            InsetRow(
                title = stringResource(R.string.protect_pdf),
                subtitle = stringResource(R.string.protect_pdf_body),
                icon = { Icon(painterResource(R.drawable.ic_lock), null, Modifier.size(19.dp)) },
                iconBg = androidx.compose.ui.graphics.Color(0xFFE11D48),
                onClick = { pickProtect.launch(arrayOf("application/pdf")) },
            )
            InsetRow(
                title = stringResource(R.string.unlock_pdf_title),
                subtitle = stringResource(R.string.unlock_pdf_body),
                icon = { Icon(painterResource(R.drawable.ic_lock), null, Modifier.size(19.dp)) },
                iconBg = androidx.compose.ui.graphics.Color(0xFF10B981),
                onClick = { pickUnlock.launch(arrayOf("application/pdf")) },
            )
            InsetRow(
                title = stringResource(R.string.tool_history_title),
                subtitle = stringResource(R.string.tool_history_body),
                icon = { Icon(Icons.AutoMirrored.Filled.List, null, Modifier.size(19.dp)) },
                iconBg = androidx.compose.ui.graphics.Color(0xFF475569),
                onClick = onHistory,
            )
            InsetRow(
                title = stringResource(R.string.guide_title),
                subtitle = stringResource(R.string.guide_open_body),
                icon = { Icon(painterResource(R.drawable.ic_help), null, Modifier.size(19.dp)) },
                iconBg = androidx.compose.ui.graphics.Color(0xFF2563EB),
                showDivider = false,
                onClick = onGuide,
            )
        }
    }

    if (compressDialog) AlertDialog(
        onDismissRequest = { compressDialog = false; compressFile?.delete(); compressFile = null },
        title = { Text(stringResource(R.string.compress_pdf)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.compress_preset_hint), style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(compressPreset == CompressPreset.BALANCED, { compressPreset = CompressPreset.BALANCED }, { Text(stringResource(R.string.compress_balanced)) })
                    FilterChip(compressPreset == CompressPreset.SMALL_1MB, { compressPreset = CompressPreset.SMALL_1MB }, { Text(stringResource(R.string.compress_1mb)) })
                    FilterChip(compressPreset == CompressPreset.ULTRA_300KB, { compressPreset = CompressPreset.ULTRA_300KB }, { Text(stringResource(R.string.compress_300kb)) })
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { compressDialog = false; saveCompress.launch("compressed.pdf") }) {
                Text(stringResource(R.string.apply_action))
            }
        },
        dismissButton = { TextButton(onClick = { compressDialog = false; compressFile?.delete(); compressFile = null }) { Text(stringResource(R.string.cancel)) } },
    )

    if (normalizeDialog) AlertDialog(
        onDismissRequest = { normalizeDialog = false; normalizeFile?.delete(); normalizeFile = null },
        title = { Text(stringResource(R.string.normalize_size_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.normalize_size_body), style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(normalizeSize == NormalizePageSize.A4, { normalizeSize = NormalizePageSize.A4 }, { Text("A4") })
                    FilterChip(normalizeSize == NormalizePageSize.LETTER, { normalizeSize = NormalizePageSize.LETTER }, { Text("Letter") })
                    FilterChip(normalizeSize == NormalizePageSize.LEGAL, { normalizeSize = NormalizePageSize.LEGAL }, { Text("Legal") })
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { normalizeDialog = false; saveNormalize.launch("resized-${normalizeSize.name.lowercase()}.pdf") }) {
                Text(stringResource(R.string.apply_action))
            }
        },
        dismissButton = { TextButton(onClick = { normalizeDialog = false; normalizeFile?.delete(); normalizeFile = null }) { Text(stringResource(R.string.cancel)) } },
    )

    qrResult?.let { value ->
        AlertDialog(
            onDismissRequest = { qrResult = null },
            title = { Text(stringResource(R.string.qr_result_title)) },
            text = {
                SelectionContainer {
                    Text(value, style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (QrScannerHelpers.isWebUrl(value)) TextButton(onClick = {
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(value.trim()))) }
                        qrResult = null
                    }) { Text(stringResource(R.string.qr_open_link)) }
                    TextButton(onClick = {
                        ctx.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("QR code", value))
                        status = ctx.getString(R.string.ocr_copied)
                        qrResult = null
                    }) { Text(stringResource(R.string.ocr_copy)) }
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        runCatching {
                            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, value)
                            }, null))
                        }
                    }) { Text(stringResource(R.string.share)) }
                    TextButton(onClick = { qrResult = null }) { Text(stringResource(R.string.close)) }
                }
            },
        )
    }

    if (wifiOpen) {
        val bridgePrinter = selectedPrinter
        val server = remember(bridgePrinter?.endpoint?.id) {
            WifiTransferServer(
                store = ScanStore(ctx),
                printerLabel = bridgePrinter?.endpoint?.name,
                onPrintBridge = if (bridgePrinter == null) null else { incoming, jobName ->
                    runCatching {
                        val runner = PrintRunner(ctx)
                        val dpi = bridgePrinter.endpoint.dpi ?: bridgePrinter.profile.rasterDpi
                        val opts = PrintOptions(
                            paper = PaperSize.A4,
                            color = if (bridgePrinter.endpoint.color) ColorMode.COLOR else ColorMode.MONO,
                            jobName = jobName,
                        )
                        val isPdf = incoming.extension.equals("pdf", ignoreCase = true)
                        if (isPdf) {
                            // Copy to temp because PrintRunner.openPdf deletes its input file on close.
                            val tmpPdf = File(ctx.cacheDir, "bridge-job-${System.currentTimeMillis()}.pdf")
                            incoming.copyTo(tmpPdf, overwrite = true)
                            val (source, closer) = runner.openPdf(tmpPdf, PaperSize.A4, dpi)
                            closer.use {
                                val res = runner.print(bridgePrinter, source, opts, CancellationToken())
                                if (!res.success) error(res.finalError?.message ?: "Print failed")
                            }
                        } else {
                            val source = ImageRasterSource(incoming, PaperSize.A4, dpi)
                            val res = runner.print(bridgePrinter, source, opts, CancellationToken())
                            if (!res.success) error(res.finalError?.message ?: "Print failed")
                        }
                        "Sent '$jobName' to ${bridgePrinter.endpoint.name}"
                    }
                },
            )
        }
        var started by remember(server) { mutableStateOf(false) }
        DisposableEffect(server) {
            started = server.start()
            onDispose { server.close() }
        }
        AlertDialog(
            onDismissRequest = { wifiOpen = false },
            title = { Text(stringResource(R.string.wifi_transfer_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val url = server.url
                    if (started && url != null) {
                        Text(stringResource(R.string.wifi_transfer_hint), style = MaterialTheme.typography.bodySmall)
                        SelectionContainer {
                            Text(url, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                        }
                        Text(
                            stringResource(R.string.wifi_transfer_pin, server.pin),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        if (bridgePrinter != null) {
                            Text(
                                stringResource(R.string.wifi_bridge_active, bridgePrinter.endpoint.name),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    } else {
                        Text(stringResource(R.string.wifi_transfer_no_wifi), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            },
            confirmButton = {
                val url = server.url
                if (url != null) TextButton(onClick = {
                    ctx.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText("Wi-Fi Transfer URL", "$url/?pin=${server.pin}"))
                    status = ctx.getString(R.string.ocr_copied)
                }) { Text(stringResource(R.string.ocr_copy)) }
            },
            dismissButton = { TextButton(onClick = { wifiOpen = false }) { Text(stringResource(R.string.close)) } },
        )
    }

    if (splitSizeDialog) AlertDialog(
        onDismissRequest = { splitSizeDialog = false; splitSizeFile?.delete(); splitSizeFile = null },
        title = { Text(stringResource(R.string.split_size_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.split_size_body), style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SplitSizeLimit.entries.forEach { lim ->
                        FilterChip(splitSizeLimit == lim, { splitSizeLimit = lim }, { Text(lim.label) })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { splitSizeDialog = false; saveSplitSize.launch("split-${splitSizeLimit.name.lowercase()}.zip") }) {
                Text(stringResource(R.string.split_action))
            }
        },
        dismissButton = { TextButton(onClick = { splitSizeDialog = false; splitSizeFile?.delete(); splitSizeFile = null }) { Text(stringResource(R.string.cancel)) } },
    )

    if (expenseDialog) AlertDialog(
        onDismissRequest = { expenseDialog = false },
        title = { Text(stringResource(R.string.expense_summary_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (expenseBusy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else if (expenseEntries.isEmpty()) {
                    Text(stringResource(R.string.expense_empty), style = MaterialTheme.typography.bodySmall)
                } else {
                    val totals = ExpenseParser.summarizeByCurrency(expenseEntries)
                    val byMonth = ExpenseParser.summarizeByMonth(expenseEntries)
                    Text(stringResource(R.string.expense_totals), style = MaterialTheme.typography.labelLarge)
                    totals.forEach { (cur, sum) ->
                        Text("$cur ${String.format(java.util.Locale.US, "%,.2f", sum)}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    Text(stringResource(R.string.expense_monthly), style = MaterialTheme.typography.labelLarge)
                    byMonth.forEach { (month, map) ->
                        val summary = map.entries.joinToString(" • ") { (c, v) -> "$c ${String.format(java.util.Locale.US, "%,.2f", v)}" }
                        Text("$month: $summary", style = MaterialTheme.typography.bodySmall)
                    }
                    Text(stringResource(R.string.expense_items, expenseEntries.size), style = MaterialTheme.typography.labelLarge)
                    expenseEntries.sortedByDescending { it.dateIso }.take(30).forEach { e ->
                        Text("${e.dateIso} • ${e.title} — ${e.currency} ${String.format(java.util.Locale.US, "%,.2f", e.amount)}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            if (expenseEntries.isNotEmpty()) TextButton(onClick = { saveExpenseCsv.launch("expenses.csv") }) {
                Text(stringResource(R.string.export_csv))
            }
        },
        dismissButton = { TextButton(onClick = { expenseDialog = false }) { Text(stringResource(R.string.close)) } },
    )

    if (expiryDialog) AlertDialog(
        onDismissRequest = { expiryDialog = false },
        title = { Text(stringResource(R.string.expiry_reminder_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (expiryItems.isEmpty()) {
                    Text(stringResource(R.string.expiry_empty), style = MaterialTheme.typography.bodySmall)
                } else {
                    expiryItems.forEach { r ->
                        val days = ExpiryParser.daysUntil(r.expiryEpochDay)
                        val label = when {
                            days < 0 -> stringResource(R.string.expiry_expired_days, (-days).toInt())
                            days == 0L -> stringResource(R.string.expiry_due_today)
                            else -> stringResource(R.string.expiry_in_days, days.toInt())
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(r.title, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${ExpiryParser.formatIsoDate(r.expiryEpochDay)} • $label",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (days <= 7) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = {
                                ExpiryStore(ctx).remove(r.fileName)
                                expiryItems = ExpiryStore(ctx).list()
                            }) { Text(stringResource(R.string.remove)) }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { expiryDialog = false }) { Text(stringResource(R.string.close)) } },
    )

    if (unlockDialog) AlertDialog(
        onDismissRequest = { unlockDialog = false; unlockFile?.delete(); unlockFile = null },
        title = { Text(stringResource(R.string.unlock_pdf_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.unlock_pdf_body), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    unlockPassword, { unlockPassword = it },
                    label = { Text(stringResource(R.string.password_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = unlockPassword.isNotEmpty(), onClick = { unlockDialog = false; saveUnlock.launch("unlocked.pdf") }) {
                Text(stringResource(R.string.apply_action))
            }
        },
        dismissButton = { TextButton(onClick = { unlockDialog = false; unlockFile?.delete(); unlockFile = null }) { Text(stringResource(R.string.cancel)) } },
    )

    if (passportDialog) AlertDialog(
        onDismissRequest = { passportDialog = false; passportUri = null },
        title = { Text(stringResource(R.string.passport_tool_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PassportSize.entries.forEach { sz ->
                        FilterChip(passportSize == sz, { passportSize = sz }, { Text(sz.label) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(4, 8, 12).forEach { n ->
                        FilterChip(passportCopies == n, { passportCopies = n }, { Text("$n×") })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val u = passportUri; passportUri = null; passportDialog = false
                if (u != null) {
                    busy = true
                    scope.launch {
                        val r = withContext(Dispatchers.IO) {
                            runCatching {
                                val out = File(ctx.cacheDir, "passport-${System.currentTimeMillis()}.pdf")
                                try {
                                    PassportPhoto.writeSheet(ctx, u, passportSize, passportCopies, out)
                                    ScanStore(ctx).importPdf(out, "Passport ${passportSize.label}")
                                } finally {
                                    out.delete()
                                }
                            }
                        }
                        busy = false
                        status = r.fold(
                            { ctx.getString(R.string.book_split_done, it.name) },
                            { ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) },
                        )
                    }
                }
            }) { Text(stringResource(R.string.apply_action)) }
        },
        dismissButton = { TextButton(onClick = { passportDialog = false; passportUri = null }) { Text(stringResource(R.string.cancel)) } },
    )

    if (wmDialog) AlertDialog(
        onDismissRequest = { wmDialog = false; wmFile?.delete(); wmFile = null },
        title = { Text(stringResource(R.string.watermark_pdf)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(wmText, { wmText = it }, label = { Text(stringResource(R.string.watermark_text_hint)) }, singleLine = true)
                Text("${stringResource(R.string.watermark_opacity)}: ${(wmAlpha / 255f * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                Slider(wmAlpha, { wmAlpha = it }, valueRange = 20f..180f)
            }
        },
        confirmButton = {
            TextButton(enabled = wmText.isNotBlank(), onClick = { wmDialog = false; saveWm.launch("watermarked.pdf") }) {
                Text(stringResource(R.string.apply_action))
            }
        },
        dismissButton = { TextButton(onClick = { wmDialog = false; wmFile?.delete(); wmFile = null }) { Text(stringResource(R.string.cancel)) } },
    )

    if (pnumDialog) AlertDialog(
        onDismissRequest = { pnumDialog = false; pnumFile?.delete(); pnumFile = null },
        title = { Text(stringResource(R.string.page_numbers_pdf)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(pnumPos == PageNumberPosition.BOTTOM_LEFT, { pnumPos = PageNumberPosition.BOTTOM_LEFT }, { Text(stringResource(R.string.page_numbers_left)) })
                    FilterChip(pnumPos == PageNumberPosition.BOTTOM_CENTER, { pnumPos = PageNumberPosition.BOTTOM_CENTER }, { Text(stringResource(R.string.page_numbers_center)) })
                    FilterChip(pnumPos == PageNumberPosition.BOTTOM_RIGHT, { pnumPos = PageNumberPosition.BOTTOM_RIGHT }, { Text(stringResource(R.string.page_numbers_right)) })
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.page_numbers_include_total), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Switch(pnumTotal, { pnumTotal = it })
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { pnumDialog = false; savePnum.launch("numbered.pdf") }) {
                Text(stringResource(R.string.apply_action))
            }
        },
        dismissButton = { TextButton(onClick = { pnumDialog = false; pnumFile?.delete(); pnumFile = null }) { Text(stringResource(R.string.cancel)) } },
    )

    if (spreadDialog) AlertDialog(
        onDismissRequest = { spreadDialog = false; spreadFile?.delete(); spreadFile = null },
        title = { Text(stringResource(R.string.book_split_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${stringResource(R.string.book_split_ratio)}: ${(spreadRatio * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                Slider(spreadRatio, { spreadRatio = it }, valueRange = 0.25f..0.75f)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.book_split_rtl), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Switch(spreadRtl, { spreadRtl = it })
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { spreadDialog = false; saveSpread.launch("split-book.pdf") }) {
                Text(stringResource(R.string.apply_action))
            }
        },
        dismissButton = { TextButton(onClick = { spreadDialog = false; spreadFile?.delete(); spreadFile = null }) { Text(stringResource(R.string.cancel)) } },
    )

    if (protectDialog) AlertDialog(
        onDismissRequest = { protectDialog = false; protectFile?.delete(); protectFile = null },
        title = { Text(stringResource(R.string.protect_pdf)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.protect_pdf_body), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    protectPassword, { protectPassword = it },
                    label = { Text(stringResource(R.string.password_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = protectPassword.isNotBlank(), onClick = { protectDialog = false; saveProtect.launch("protected.pdf") }) {
                Text(stringResource(R.string.export_pdf))
            }
        },
        dismissButton = { TextButton(onClick = { protectDialog = false; protectFile?.delete(); protectFile = null }) { Text(stringResource(R.string.cancel)) } },
    )

    if (extractDialog) {
        val valid = extractPageIndexes(extractRange, extractCount) != null
        AlertDialog(
            onDismissRequest = { extractDialog = false; extractFile?.delete(); extractFile = null },
            title = { Text(stringResource(R.string.extract_pages_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.extract_pages_count, extractCount), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        extractRange, { extractRange = it },
                        label = { Text(stringResource(R.string.pages_label)) },
                        placeholder = { Text(stringResource(R.string.pages_hint)) },
                        singleLine = true,
                        isError = extractRange.isNotBlank() && !valid,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = valid, onClick = { extractDialog = false; saveExtract.launch("pages.pdf") }) {
                    Text(stringResource(R.string.export))
                }
            },
            dismissButton = {
                TextButton(onClick = { extractDialog = false; extractFile?.delete(); extractFile = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (splitDialog) {
        val at = splitAt.toIntOrNull()
        val valid = at != null && splitIndexes(splitCount, at) != null
        AlertDialog(
            onDismissRequest = { splitDialog = false; splitFile?.delete(); splitFile = null },
            title = { Text(stringResource(R.string.split_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.split_count, splitCount), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        splitAt, { splitAt = it.filter(Char::isDigit).take(5) },
                        label = { Text(stringResource(R.string.split_after)) },
                        singleLine = true,
                        isError = splitAt.isNotBlank() && !valid,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = valid, onClick = { splitDialog = false; saveSplit.launch("split.zip") }) {
                    Text(stringResource(R.string.split_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { splitDialog = false; splitFile?.delete(); splitFile = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun ToolCard(icon: @Composable () -> Unit, title: String, body: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), border = hairlineBorder()) {
        Row(
            Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onPrimaryContainer) { icon() }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
