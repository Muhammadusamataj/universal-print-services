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
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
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
            { Icon(Icons.AutoMirrored.Filled.List, null, Modifier.size(22.dp)) },
            stringResource(R.string.tool_history_title),
            stringResource(R.string.tool_history_body),
            onHistory,
        )
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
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
