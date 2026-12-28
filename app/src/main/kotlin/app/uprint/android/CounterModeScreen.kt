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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.core.content.FileProvider
import app.uprint.core.PageLanguage
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Focused 1-screen Photocopy / Shop Counter Mode: fast CNIC copy, Passport photo sheets,
 * WhatsApp bill/receipt thermal 58/80mm reprint, and clean-and-print without cluttering My scans.
 */
@Composable
fun CounterModeScreen(
    selectedPrinter: SavedPrinter?,
    thermalPrinter: SavedPrinter?,
    autoEnhance: Boolean,
    onIdCard: () -> Unit,
    onChangePrinter: () -> Unit,
    onPrintUri: (Uri, SavedPrinter?) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var passportUri by remember { mutableStateOf<Uri?>(null) }
    var passportDialog by remember { mutableStateOf(false) }
    var passportSize by remember { mutableStateOf(PassportSize.STANDARD_35X45) }
    var passportCopies by remember { mutableIntStateOf(8) }
    var savePassport by remember { mutableStateOf(false) }

    fun tempPdf(prefix: String): File {
        val dir = File(ctx.cacheDir, "scans").apply { mkdirs() }
        return File(dir, "$prefix-${System.currentTimeMillis()}.pdf")
    }

    fun uriFor(f: File): Uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.exports", f)

    val pickPassport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { passportUri = uri; passportDialog = true }
    }

    val pickThermalBill = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true; status = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val mime = ctx.contentResolver.getType(uri).orEmpty()
                    val out = tempPdf("bill-thermal")
                    if (mime.startsWith("image/")) {
                        ImagePdf.write(ctx, listOf(uri), out, autoEnhance = true)
                    } else {
                        ctx.contentResolver.openInputStream(uri)?.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
                            ?: error("Cannot read file")
                    }
                    uriFor(out)
                }
            }
            busy = false
            res.onSuccess { onPrintUri(it, thermalPrinter ?: selectedPrinter) }
                .onFailure { status = ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) }
        }
    }

    val pickQuickPrint = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        busy = true; status = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val allImages = uris.all { ctx.contentResolver.getType(it)?.startsWith("image/") == true }
                    val out = tempPdf("quick-print")
                    if (allImages) {
                        ImagePdf.write(ctx, uris, out, autoEnhance = autoEnhance)
                    } else if (uris.size == 1 && ctx.contentResolver.getType(uris.first()) == "application/pdf") {
                        ctx.contentResolver.openInputStream(uris.first())?.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
                            ?: error("Cannot read PDF")
                    } else {
                        val inputs = uris.mapIndexed { idx, u ->
                            val tmp = File(ctx.cacheDir, "cp-$idx-${System.currentTimeMillis()}.pdf")
                            ctx.contentResolver.openInputStream(u)?.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                                ?: error("Cannot read file")
                            tmp
                        }
                        try { PdfTools.merge(inputs, out) } finally { inputs.forEach { it.delete() } }
                    }
                    uriFor(out)
                }
            }
            busy = false
            res.onSuccess { onPrintUri(it, selectedPrinter) }
                .onFailure { status = ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.counter_mode_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Card(
            Modifier.fillMaxWidth(),
            border = hairlineBorder(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        ) {
            Row(
                Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        selectedPrinter?.endpoint?.name ?: stringResource(R.string.no_printer_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    val thermalName = thermalPrinter?.endpoint?.name
                    if (thermalName != null) {
                        val widthLabel = if (thermalPrinter.endpoint.forcedLanguage == PageLanguage.ESC_POS_80) "80mm" else "58mm"
                        Text(
                            stringResource(R.string.counter_thermal_ready, "$thermalName ($widthLabel)"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                TextButton(onClick = onChangePrinter) {
                    Text(stringResource(if (selectedPrinter == null) R.string.add_action else R.string.change_action))
                }
            }
        }

        CounterCard(R.drawable.ic_id_card, R.string.counter_cnic_title, R.string.counter_cnic_body, onIdCard)
        CounterCard(R.drawable.ic_scan, R.string.counter_passport_title, R.string.counter_passport_body) {
            pickPassport.launch(arrayOf("image/*"))
        }
        CounterCard(R.drawable.ic_print, R.string.counter_thermal_title, R.string.counter_thermal_body) {
            pickThermalBill.launch(arrayOf("image/*", "application/pdf"))
        }
        CounterCard(R.drawable.ic_import, R.string.counter_quick_title, R.string.counter_quick_body) {
            pickQuickPrint.launch(arrayOf("image/*", "application/pdf"))
        }

        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }

    if (passportDialog) AlertDialog(
        onDismissRequest = { passportDialog = false; passportUri = null },
        title = { Text(stringResource(R.string.counter_passport_title)) },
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
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.counter_also_save), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Switch(savePassport, { savePassport = it })
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val u = passportUri; passportUri = null; passportDialog = false
                if (u != null) {
                    busy = true; status = null
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            runCatching {
                                val out = tempPdf("counter-passport")
                                PassportPhoto.writeSheet(ctx, u, passportSize, passportCopies, out)
                                if (savePassport) ScanStore(ctx).importPdf(out, "Passport ${passportSize.label}")
                                uriFor(out)
                            }
                        }
                        busy = false
                        res.onSuccess { onPrintUri(it, selectedPrinter) }
                            .onFailure { status = ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName) }
                    }
                }
            }) { Text(stringResource(R.string.print_action)) }
        },
        dismissButton = { TextButton(onClick = { passportDialog = false; passportUri = null }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun CounterCard(iconRes: Int, titleRes: Int, bodyRes: Int, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), border = hairlineBorder()) {
        Row(
            Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onPrimaryContainer) {
                    Icon(painterResource(iconRes), null, Modifier.size(24.dp))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(titleRes), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(bodyRes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
