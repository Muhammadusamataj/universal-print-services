package app.uprint.android

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.uprint.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI
import java.util.UUID

private const val MODE_RAW_LPD = "RAW then LPD"
private const val MODE_USB = "USB"
private const val MODE_BT = "Bluetooth"
private val NETWORK_MODES = listOf(MODE_RAW_LPD, "RAW", "LPD", "IPP")

private fun modeOf(order: List<TransportKind>) = when (order) {
    listOf(TransportKind.IPP) -> "IPP"
    listOf(TransportKind.RAW_9100) -> "RAW"
    listOf(TransportKind.LPD) -> "LPD"
    listOf(TransportKind.USB) -> MODE_USB
    listOf(TransportKind.BLUETOOTH) -> MODE_BT
    else -> MODE_RAW_LPD
}

/** Adds a new printer, or edits [editing] in place (same id, so the Android Print Service keeps it). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddPrinterScreen(store: PrinterStore, presetHost: String = "", presetName: String = "", editing: SavedPrinter? = null, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val e = editing?.endpoint
    var mode by remember { mutableStateOf(e?.let { modeOf(it.transportOrder) } ?: MODE_RAW_LPD) }
    var host by remember { mutableStateOf(e?.host ?: presetHost) }
    var name by remember { mutableStateOf(e?.name ?: presetName) }
    var rawPort by remember { mutableStateOf((e?.rawPort ?: 9100).toString()) }
    var lpdPort by remember { mutableStateOf((e?.lpdPort ?: 515).toString()) }
    var queue by remember { mutableStateOf(e?.lpdQueue ?: "raw") }
    var ippUri by remember { mutableStateOf(e?.ippUri ?: "") }
    var log by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf(editing?.model) }
    var profile by remember { mutableStateOf(editing?.let { DriverProfiles.byId(it.profileId) }) }
    var language by remember { mutableStateOf(e?.forcedLanguage ?: editing?.let { DriverProfiles.byId(it.profileId) }?.languages?.firstOrNull()) }
    var duplex by remember { mutableStateOf(e?.duplex ?: false) }
    var color by remember { mutableStateOf(e?.color ?: false) }
    var dpi by remember { mutableStateOf(e?.dpi) }
    var sheetBack by remember { mutableStateOf(e?.sheetBack) }
    var capsDetected by remember { mutableStateOf(false) }
    // USB / Bluetooth device lists
    var usbDevices by remember { mutableStateOf(UsbPrinters.list(ctx)) }
    var btGranted by remember { mutableStateOf(BluetoothPrinters.hasPermission(ctx)) }
    var btDevices by remember { mutableStateOf(BluetoothPrinters.paired(ctx)) }
    val btPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        btGranted = ok || BluetoothPrinters.hasPermission(ctx); btDevices = BluetoothPrinters.paired(ctx)
    }

    val network = mode in NETWORK_MODES
    val validHost = host.isNotBlank() && host.length <= 253 && host.none { it.isWhitespace() || it in "/\\?#@" }
    val validPorts = rawPort.toIntOrNull() in 1..65535 && lpdPort.toIntOrNull() in 1..65535
    val validUri = runCatching { URI(ippUri).let { it.scheme in listOf("ipp", "ipps") && it.host != null && it.userInfo == null && it.fragment == null && (it.port == -1 || it.port in 1..65535) } }.getOrDefault(false)
    val valid = when (mode) {
        "IPP" -> validUri
        MODE_USB -> host.startsWith("usb:")
        MODE_BT -> host.matches(Regex("([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}"))
        else -> validHost && validPorts && queue.matches(Regex("[A-Za-z0-9_.-]{1,127}"))
    }
    val lang = language ?: profile?.languages?.firstOrNull()
    val colorPossible = lang != null && lang != PageLanguage.PCL5_RASTER
    val testingText = stringResource(R.string.testing_log)

    fun applyDetection(m: String?, d: DriverRegistry.Detection, text: String) {
        model = m ?: model
        d.profile?.let { profile = it; language = it.languages.firstOrNull() }
        log = text
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(if (editing != null) R.string.edit_printer else R.string.add_printer), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.connection_type), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (NETWORK_MODES + MODE_USB + MODE_BT).forEach { value ->
                val label = when (value) { MODE_USB -> stringResource(R.string.mode_usb); MODE_BT -> stringResource(R.string.mode_bt); else -> value }
                FilterChip(mode == value, {
                    if (mode != value && (value == MODE_USB || value == MODE_BT || mode == MODE_USB || mode == MODE_BT)) host = ""
                    mode = value
                }, { Text(label) }, enabled = !busy)
            }
        }

        when (mode) {
            "IPP" -> OutlinedTextField(ippUri, { ippUri = it.trim() }, label = { Text("ipp(s)://host:631/ipp/print") }, enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            MODE_USB -> {
                if (usbDevices.isEmpty()) Text(stringResource(R.string.usb_none), style = MaterialTheme.typography.bodySmall)
                usbDevices.forEach { d ->
                    DeviceRow(d.label, d.key, host == d.key) {
                        host = d.key; if (name.isBlank()) name = d.label
                        UsbPrinters.requestPermission(ctx, d.device) { granted ->
                            if (granted) scope.launch {
                                val id = withContext(Dispatchers.IO) { UsbPrinters.deviceId(ctx, d.device) }
                                if (id != null) { val det = id.detect(); applyDetection(id.makeAndModel, det, "USB: ${id.makeAndModel ?: "?"}\n${id.commands.joinToString()}\n${det.reason}") }
                            }
                        }
                    }
                }
                OutlinedButton(onClick = { usbDevices = UsbPrinters.list(ctx) }) { Text(stringResource(R.string.refresh)) }
            }
            MODE_BT -> {
                Text(stringResource(R.string.bt_note), style = MaterialTheme.typography.bodySmall)
                if (!btGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Button(onClick = { btPermission.launch(Manifest.permission.BLUETOOTH_CONNECT) }) { Text(stringResource(R.string.bt_permission)) }
                else {
                    if (btDevices.isEmpty()) Text(stringResource(R.string.bt_none), style = MaterialTheme.typography.bodySmall)
                    btDevices.forEach { d -> DeviceRow(d.name, d.mac, host == d.mac) { host = d.mac; if (name.isBlank()) name = d.name } }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { btDevices = BluetoothPrinters.paired(ctx) }) { Text(stringResource(R.string.refresh)) }
                        OutlinedButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }) { Text(stringResource(R.string.bt_settings)) }
                    }
                }
            }
            else -> {
                OutlinedTextField(host, { host = it.trim() }, enabled = !busy, label = { Text(stringResource(R.string.host_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(rawPort, { rawPort = it.filter(Char::isDigit).take(5) }, label = { Text(stringResource(R.string.raw_port)) }, modifier = Modifier.weight(1f), singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(lpdPort, { lpdPort = it.filter(Char::isDigit).take(5) }, label = { Text(stringResource(R.string.lpd_port)) }, modifier = Modifier.weight(1f), singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                OutlinedTextField(queue, { queue = it }, label = { Text(stringResource(R.string.lpd_queue)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                WifiDirectCard(onUseAddress = { host = it })
            }
        }
        OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.name_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())

        if (mode != MODE_BT) FilledTonalButton(enabled = valid && !busy, onClick = {
            busy = true; log = testingText
            scope.launch {
                try {
                    when (mode) {
                        "IPP" -> {
                            val a = withContext(Dispatchers.IO) { NetworkUtil.onPrinterNetwork(ctx, URI(ippUri).host) { IppClient(ippUri).attributes() } }
                            val caps = IppCapabilities.from(a)
                            val p = when {
                                caps.pwg && (caps.pwgGray || caps.pwgColor) -> DriverProfiles.GENERIC_PWG
                                caps.postscript -> DriverProfiles.GENERIC_PS
                                caps.pcl -> DriverProfiles.GENERIC_PCL5
                                else -> null
                            }
                            duplex = caps.duplex; sheetBack = caps.sheetBack; dpi = caps.dpi
                            color = if (p == DriverProfiles.GENERIC_PWG) caps.pwgColor else color
                            capsDetected = true
                            applyDetection(caps.model, DriverRegistry.Detection(p, if (p == null) "No supported format advertised" else "IPP"),
                                "IPP formats: ${a.strings("document-format-supported")}\nPWG: ${a.strings("pwg-raster-document-type-supported")} @ ${caps.dpi ?: "-"} dpi\nSides: ${a.strings("sides-supported")}")
                        }
                        MODE_USB -> {
                            val d = UsbPrinters.find(ctx, host)
                            val id = d?.let { withContext(Dispatchers.IO) { UsbPrinters.deviceId(ctx, it) } }
                            if (id == null) log = ctx.getString(R.string.usb_none)
                            else { val det = id.detect(); applyDetection(id.makeAndModel, det, "USB: ${id.makeAndModel ?: "?"}\n${id.commands.joinToString()}\n${det.reason}") }
                        }
                        else -> {
                            val (info, text) = withContext(Dispatchers.IO) {
                                NetworkUtil.onPrinterNetwork(ctx, host) {
                                    val ports = PortProbe.probe(host, listOf(rawPort.toInt(), lpdPort.toInt()))
                                    val info = if (ports.first().open) PjlProbe.identify(host, rawPort.toInt()) else null
                                    info to ports.joinToString("\n") { "Port ${it.port}: ${if (it.open) "open" else "closed (${it.error})"}" }
                                }
                            }
                            val det = DriverRegistry().detect(info?.model)
                            applyDetection(info?.model, det, text + "\n${det.reason}")
                        }
                    }
                } catch (ex: Exception) { log = ctx.getString(R.string.conn_failed, ex.message ?: ex.javaClass.simpleName) }
                finally { busy = false }
            }
        }) { Text(stringResource(if (busy) R.string.testing else R.string.test_conn)) }
        if (log.isNotEmpty()) Card(Modifier.fillMaxWidth()) { Text(log, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall) }

        Text(stringResource(R.string.select_driver), style = MaterialTheme.typography.labelLarge)
        DriverProfiles.all.forEach { p -> FilterChip(profile?.id == p.id, { profile = p; language = p.languages.first() }, { Text(p.displayName) }, enabled = !busy) }
        profile?.let { p ->
            Text(p.notes, style = MaterialTheme.typography.bodySmall)
            if (p.languages.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { p.languages.forEach { l -> FilterChip(language == l, { language = l }, { Text(l.name) }) } }
        }

        Text(stringResource(R.string.caps_title), style = MaterialTheme.typography.labelLarge)
        SwitchRow(stringResource(R.string.cap_duplex), duplex, enabled = !busy) { duplex = it }
        if (colorPossible) SwitchRow(stringResource(R.string.cap_color), color, enabled = !busy) { color = it }
        if (capsDetected) Text(stringResource(R.string.cap_detected), style = MaterialTheme.typography.bodySmall)

        Text(stringResource(R.string.fallback_note), style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = valid && profile != null && !busy && (lang != PageLanguage.PWG_RASTER || mode == "IPP"), onClick = {
                busy = true
                scope.launch {
                    try {
                        val p = profile!!
                        val order = when (mode) {
                            "IPP" -> listOf(TransportKind.IPP); "RAW" -> listOf(TransportKind.RAW_9100); "LPD" -> listOf(TransportKind.LPD)
                            MODE_USB -> listOf(TransportKind.USB); MODE_BT -> listOf(TransportKind.BLUETOOTH)
                            else -> listOf(TransportKind.RAW_9100, TransportKind.LPD)
                        }
                        val h = if (mode == "IPP") URI(ippUri).host else host
                        val ep = PrinterEndpoint(e?.id ?: UUID.randomUUID().toString(), name.trim().ifBlank { model ?: h },
                            h, rawPort.toIntOrNull() ?: 9100, lpdPort.toIntOrNull() ?: 515, queue,
                            order, p.id, language, if (mode == "IPP") ippUri else null,
                            duplex = duplex, color = color && colorPossible, dpi = if (mode == "IPP") dpi else null, sheetBack = if (mode == "IPP") sheetBack else null)
                        store.upsert(SavedPrinter(ep, model, p.id))
                        Analytics(ctx).log(if (editing != null) "printer_edited" else "printer_added", mapOf("profile" to p.id, "mode" to mode, "language" to language?.name,
                            "detected" to (model != null), "duplex" to duplex, "color" to color))
                        onDone()
                    } catch (ex: Exception) { log = ctx.getString(R.string.save_failed, ex.message ?: ex.javaClass.simpleName) }
                    finally { busy = false }
                }
            }) { Text(stringResource(R.string.save_printer)) }
            TextButton(onClick = onDone, enabled = !busy) { Text(stringResource(R.string.back)) }
        }
    }
}

@Composable
private fun DeviceRow(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    val colors = if (selected) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else CardDefaults.cardColors()
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), colors = colors) {
        Column(Modifier.padding(12.dp)) {
            Text((if (selected) "✓ " else "") + title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f)); Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

/** Wi-Fi Direct printers: the phone joins the printer's own network, then the printer is that network's gateway. */
@Composable
private fun WifiDirectCard(onUseAddress: (String) -> Unit) {
    val ctx = LocalContext.current
    var msg by remember { mutableStateOf<String?>(null) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.wifi_direct_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.wifi_direct_body), style = MaterialTheme.typography.bodySmall)
            // Stacked: side by side the second button was squeezed into a tiny circle on normal phones.
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
                    val panel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS
                    ctx.startActivity(Intent(panel))
                }) { Text(stringResource(R.string.wifi_settings)) }
                OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
                    val gw = NetworkUtil.wifiGateway(ctx)
                    if (gw != null) { onUseAddress(gw); msg = null } else msg = ctx.getString(R.string.no_gateway)
                }) { Text(stringResource(R.string.use_gateway)) }
            }
            msg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
    }
}
