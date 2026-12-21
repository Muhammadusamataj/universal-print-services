package app.uprint.android

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.Card
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Utilities that work on any PDF: merge, compress and the print history. */
@Composable
fun ToolsScreen(onHistory: () -> Unit) {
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
        if (uri != null) { pendingCompress = uri; save.launch("compressed.pdf") }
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

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ToolCard(
            { Icon(painterResource(R.drawable.ic_folder), null, Modifier.size(22.dp)) },
            stringResource(R.string.tool_merge_title),
            stringResource(R.string.tool_merge_body),
        ) { pickMerge.launch(arrayOf("application/pdf")) }
        ToolCard(
            { Icon(painterResource(R.drawable.ic_print), null, Modifier.size(22.dp)) },
            stringResource(R.string.tool_compress_title),
            stringResource(R.string.tool_compress_body),
        ) { pickCompress.launch(arrayOf("application/pdf")) }
        ToolCard(
            { Icon(painterResource(R.drawable.ic_grid), null, Modifier.size(22.dp)) },
            stringResource(R.string.extract_pages_title),
            stringResource(R.string.extract_pages_body),
        ) { pickExtract.launch(arrayOf("application/pdf")) }
        ToolCard(
            { Icon(painterResource(R.drawable.ic_import), null, Modifier.size(22.dp)) },
            stringResource(R.string.split_title),
            stringResource(R.string.split_body),
        ) { pickSplit.launch(arrayOf("application/pdf")) }
        ToolCard(
            { Icon(painterResource(R.drawable.ic_import), null, Modifier.size(22.dp)) },
            stringResource(R.string.pdf_text_title),
            stringResource(R.string.pdf_text_body),
        ) { pickText.launch(arrayOf("application/pdf")) }
        ToolCard(
            { Icon(Icons.AutoMirrored.Filled.List, null, Modifier.size(22.dp)) },
            stringResource(R.string.tool_history_title),
            stringResource(R.string.tool_history_body),
            onHistory,
        )
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }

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
