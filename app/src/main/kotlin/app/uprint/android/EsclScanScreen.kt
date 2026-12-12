package app.uprint.android

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.uprint.core.EsclClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EsclScanScreen(printer: SavedPrinter, onScanned: (Uri) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val esclUrl = printer.endpoint.esclUrl ?: return

    var colorMode by remember { mutableStateOf("Grayscale8") }
    var dpi by remember { mutableIntStateOf(300) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var caps by remember { mutableStateOf<app.uprint.core.EsclCapabilities?>(null) }

    LaunchedEffect(esclUrl) {
        caps = withContext(Dispatchers.IO) {
            NetworkUtil.onPrinterNetwork(ctx, printer.endpoint.host) { EsclClient(esclUrl).capabilities() }
        }
        caps?.let { c ->
            if ("Grayscale8" !in c.colorModes) colorMode = c.colorModes.firstOrNull() ?: "Grayscale8"
            dpi = if (300 in c.resolutions) 300 else c.resolutions.lastOrNull() ?: 300
        }
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(stringResource(R.string.escl_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.escl_printer, printer.endpoint.name), style = MaterialTheme.typography.titleSmall)

        val c = caps
        if (c == null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.escl_loading))
            }
        } else {
            Text(stringResource(R.string.escl_color_label), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                c.colorModes.forEach { mode ->
                    val label = when (mode) {
                        "BlackAndWhite1" -> stringResource(R.string.escl_bw)
                        "Grayscale8" -> stringResource(R.string.escl_gray)
                        "RGB24" -> stringResource(R.string.escl_color)
                        else -> mode
                    }
                    FilterChip(colorMode == mode, { colorMode = mode }, { Text(label) }, enabled = !busy)
                }
            }

            Text(stringResource(R.string.escl_dpi_label), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                c.resolutions.forEach { r ->
                    FilterChip(dpi == r, { dpi = r }, { Text("$r dpi") }, enabled = !busy)
                }
            }
        }

        Button(
            enabled = !busy && caps != null,
            onClick = {
                busy = true; status = ctx.getString(R.string.escl_scanning)
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            NetworkUtil.onPrinterNetwork(ctx, printer.endpoint.host) {
                                val client = EsclClient(esclUrl)
                                val format = if (caps?.documentFormats?.contains("application/pdf") == true) "application/pdf" else "image/jpeg"
                                val job = client.createJob(colorMode, dpi, format)
                                val bytes = client.nextDocument(job)
                                val ext = if (format == "application/pdf") "pdf" else "jpg"
                                val file = File(ctx.cacheDir, "escl-scans").apply { mkdirs() }
                                    .resolve("scan-${System.currentTimeMillis()}.$ext")
                                file.writeBytes(bytes)
                                FileProvider.getUriForFile(ctx, "${ctx.packageName}.exports", file)
                            }
                        }
                    }
                    busy = false
                    result.onSuccess { uri ->
                        status = ctx.getString(R.string.escl_done)
                        onScanned(uri)
                    }.onFailure { e ->
                        status = ctx.getString(R.string.escl_failed, e.message ?: e.javaClass.simpleName)
                        Toast.makeText(ctx, status, Toast.LENGTH_LONG).show()
                    }
                }
            }
        ) { Text(stringResource(R.string.escl_scan_button)) }

        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)

        TextButton(enabled = !busy, onClick = onBack) { Text(stringResource(R.string.back)) }
    }
}
