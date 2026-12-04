package app.uprint.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import app.uprint.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI
import java.util.UUID

private const val MODE_RAW_LPD = "RAW then LPD"
private val MODES = listOf(MODE_RAW_LPD, "RAW", "LPD", "IPP")

private fun modeOf(order: List<TransportKind>) = when (order) {
    listOf(TransportKind.IPP) -> "IPP"
    listOf(TransportKind.RAW_9100) -> "RAW"
    listOf(TransportKind.LPD) -> "LPD"
    else -> MODE_RAW_LPD
}

/** Adds a new printer, or edits [editing] in place (same id, so the Android Print Service keeps it). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddPrinterScreen(store: PrinterStore, presetHost: String = "", presetName: String = "", editing: SavedPrinter? = null, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val e = editing?.endpoint
    var host by remember { mutableStateOf(e?.host ?: presetHost) }
    var name by remember { mutableStateOf(e?.name ?: presetName) }
    var mode by remember { mutableStateOf(e?.let { modeOf(it.transportOrder) } ?: MODE_RAW_LPD) }
    var rawPort by remember { mutableStateOf((e?.rawPort ?: 9100).toString()) }
    var lpdPort by remember { mutableStateOf((e?.lpdPort ?: 515).toString()) }
    var queue by remember { mutableStateOf(e?.lpdQueue ?: "raw") }
    var ippUri by remember { mutableStateOf(e?.ippUri ?: "") }
    var log by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf(editing?.model) }
    var profile by remember { mutableStateOf(editing?.profile) }
    var language by remember { mutableStateOf(e?.forcedLanguage ?: editing?.profile?.languages?.firstOrNull()) }
    val validHost = host.isNotBlank() && host.length <= 253 && host.none { it.isWhitespace() || it in "/\\?#@" }
    val validPorts = rawPort.toIntOrNull() in 1..65535 && lpdPort.toIntOrNull() in 1..65535
    val validUri = runCatching { URI(ippUri).let { it.scheme in listOf("ipp", "ipps") && it.host != null && it.userInfo == null && it.fragment == null && (it.port == -1 || it.port in 1..65535) } }.getOrDefault(false)
    val valid = if (mode == "IPP") validUri else validHost && validPorts && queue.matches(Regex("[A-Za-z0-9_.-]{1,127}"))
    val testingText = stringResource(R.string.testing_log)

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(if (editing != null) R.string.edit_printer else R.string.add_printer), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.connection_type), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { MODES.forEach { value -> FilterChip(mode == value, { mode = value }, { Text(value) }, enabled = !busy) } }
        if (mode == "IPP") OutlinedTextField(ippUri, { ippUri = it.trim() }, label = { Text("ipp(s)://host:631/ipp/print") }, enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        else {
            OutlinedTextField(host, { host = it.trim() }, enabled = !busy, label = { Text(stringResource(R.string.host_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(rawPort, { rawPort = it.filter(Char::isDigit).take(5) }, label = { Text(stringResource(R.string.raw_port)) }, modifier = Modifier.weight(1f), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(lpdPort, { lpdPort = it.filter(Char::isDigit).take(5) }, label = { Text(stringResource(R.string.lpd_port)) }, modifier = Modifier.weight(1f), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
            OutlinedTextField(queue, { queue = it }, label = { Text(stringResource(R.string.lpd_queue)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.name_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        FilledTonalButton(enabled = valid && !busy, onClick = {
            busy = true; log = testingText
            scope.launch {
                try {
                    val result = withContext(Dispatchers.IO) {
                        if (mode == "IPP") {
                            val a = IppClient(ippUri).attributes()
                            val resolutions = a.attributes["pwg-raster-document-resolution-supported"].orEmpty()
                            val pwg300 = resolutions.any { it.bytes.size == 9 && java.nio.ByteBuffer.wrap(it.bytes).let { b -> b.int == 300 && b.int == 300 && b.get().toInt() == 3 } }
                            val detected = DriverRegistry().detect(a.strings("printer-make-and-model").firstOrNull(), a.strings("document-format-supported").toSet(), a.strings("pwg-raster-document-type-supported").toSet(), pwg300)
                            Triple(a.strings("printer-make-and-model").firstOrNull(), detected, "IPP formats: ${a.strings("document-format-supported")}\n${detected.reason}")
                        } else {
                            val ports = PortProbe.probe(host, listOf(rawPort.toInt(), lpdPort.toInt()))
                            val info = if (ports.first().open) PjlProbe.identify(host, rawPort.toInt()) else null
                            val detected = DriverRegistry().detect(info?.model)
                            Triple(info?.model, detected, ports.joinToString("\n") { "Port ${it.port}: ${if (it.open) "open" else "closed (${it.error})"}" } + "\n${detected.reason}")
                        }
                    }
                    model = result.first
                    result.second.profile?.let { profile = it; language = it.languages.firstOrNull() }
                    log = result.third
                } catch (ex: Exception) { log = ctx.getString(R.string.conn_failed, ex.message ?: ex.javaClass.simpleName) }
                finally { busy = false }
            }
        }) { Text(stringResource(if (busy) R.string.testing else R.string.test_conn)) }
        if (log.isNotEmpty()) Card(Modifier.fillMaxWidth()) { Text(log, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall) }
        Text(stringResource(R.string.select_driver), style = MaterialTheme.typography.labelLarge)
        DriverProfiles.all.forEach { p -> FilterChip(profile?.id == p.id, { profile = p; language = p.languages.first() }, { Text(p.displayName) }, enabled = !busy) }
        profile?.let { p ->
            Text(p.notes, style = MaterialTheme.typography.bodySmall)
            if (p.languages.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { p.languages.forEach { lang -> FilterChip(language == lang, { language = lang }, { Text(lang.name) }) } }
        }
        Text(stringResource(R.string.fallback_note), style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = valid && profile != null && !busy && (language != PageLanguage.PWG_RASTER || mode == "IPP"), onClick = {
                busy = true
                scope.launch {
                    try {
                        val p = profile!!
                        val order = when (mode) { "IPP" -> listOf(TransportKind.IPP); "RAW" -> listOf(TransportKind.RAW_9100); "LPD" -> listOf(TransportKind.LPD); else -> listOf(TransportKind.RAW_9100, TransportKind.LPD) }
                        val h = if (mode == "IPP") URI(ippUri).host else host
                        val ep = PrinterEndpoint(e?.id ?: UUID.randomUUID().toString(), name.trim().ifBlank { model ?: h },
                            h, rawPort.toIntOrNull() ?: 9100, lpdPort.toIntOrNull() ?: 515, queue,
                            order, p.id, language, if (mode == "IPP") ippUri else null)
                        store.upsert(SavedPrinter(ep, model, p.id))
                        Analytics(ctx).log(if (editing != null) "printer_edited" else "printer_added", mapOf("profile" to p.id, "mode" to mode, "language" to language?.name, "detected" to (model != null)))
                        onDone()
                    } catch (ex: Exception) { log = ctx.getString(R.string.save_failed, ex.message ?: ex.javaClass.simpleName) }
                    finally { busy = false }
                }
            }) { Text(stringResource(R.string.save_printer)) }
            TextButton(onClick = onDone, enabled = !busy) { Text(stringResource(R.string.back)) }
        }
    }
}
