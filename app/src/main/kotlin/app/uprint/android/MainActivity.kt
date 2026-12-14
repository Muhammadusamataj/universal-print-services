package app.uprint.android

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import app.uprint.core.TransportKind
import app.uprint.core.IppCapabilities
import app.uprint.core.IppClient
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    private var shared by mutableStateOf<Uri?>(null)
    private lateinit var playUpdates: PlayUpdates

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        playUpdates = PlayUpdates(this)
        DriveBackup.schedule(applicationContext) // uploads scans still waiting from last time (if backup is on)
        initSupport(this) // Play build: connects Google Play Billing for optional tips; nothing in the GitHub build
        shared = sharedUri(intent)
        val store = PrinterStore(applicationContext)
        setContent { AppTheme { App(store, shared, onSharedConsumed = { shared = null }) } }
    }

    // launchMode=singleTop: sharing a file while the app is open arrives here instead of being lost.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        sharedUri(intent)?.let { shared = it }
    }

    override fun onResume() { super.onResume(); playUpdates.check() }

    private fun sharedUri(i: Intent?): Uri? = if (i?.action == Intent.ACTION_SEND) {
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM)
    } else null
}

private enum class Screen { HOME, ADD, PRINT, HISTORY, SETTINGS, SCANS, IDCARD, EDIT_SCAN, ESCL_SCAN }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App(store: PrinterStore, sharedUri: Uri?, onSharedConsumed: () -> Unit) {
    val ctx = LocalContext.current
    val appSettings = remember { AppSettings(ctx) }
    val analytics = remember { Analytics(ctx) }
    val settings by appSettings.flow.collectAsState(initial = null)
    // Saveable: the phone may recreate this activity while the scanner/camera/file picker is open; the screen that
    // launched it must come back so its result is delivered (otherwise a finished scan was silently dropped).
    var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
    val printers by store.flow.collectAsState(initial = emptyList())
    var selected by remember { mutableStateOf<SavedPrinter?>(null) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var file by rememberSaveable { mutableStateOf<Uri?>(null) }
    var details by remember { mutableStateOf<QuickAddResult.NeedsDetails?>(null) }
    var quickBusy by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<SavedPrinter?>(null) }
    var confirmRemove by remember { mutableStateOf<SavedPrinter?>(null) }
    // An ID card template opened from My scans for editing (its file path; null for a new ID card copy). Saveable so
    // the edit survives an activity recreation (e.g. rotation).
    var editTemplatePath by rememberSaveable { mutableStateOf<String?>(null) }
    val editTemplate = editTemplatePath?.let { SavedScan(java.io.File(it), 0) }
    // A normal saved scan opened in the page editor (crop / rotate / filter), also saveable across recreation.
    var editScanPath by rememberSaveable { mutableStateOf<String?>(null) }
    val found = remember { mutableStateListOf<Found>() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(sharedUri) { if (sharedUri != null) { file = sharedUri; screen = Screen.PRINT; onSharedConsumed() } }
    LaunchedEffect(Unit) { Discovery.scan(ctx).collect { f -> if (found.none { it.host == f.host && it.serviceType == f.serviceType }) found += f } }
    val defaultId by store.defaultFlow.collectAsState(initial = null)
    LaunchedEffect(printers, defaultId) {
        selected = printers.firstOrNull { it.endpoint.id == (selected?.endpoint?.id ?: selectedId) } ?: printers.firstOrNull { it.endpoint.id == defaultId } ?: printers.firstOrNull()
    }
    LaunchedEffect(selected) { selected?.let { selectedId = it.endpoint.id } }
    LaunchedEffect(settings?.consent) {
        if (settings?.consent == Consent.GRANTED) { analytics.log("app_open", mapOf("printers" to store.all().size)); runCatching { analytics.uploadIfPossible() } }
    }
    // Back goes home, except from an edit, which returns to My scans.
    fun goBack() {
        if (screen == Screen.IDCARD && editTemplatePath != null) { editTemplatePath = null; screen = Screen.SCANS }
        else if (screen == Screen.EDIT_SCAN) { editScanPath = null; screen = Screen.SCANS }
        else screen = Screen.HOME
    }
    BackHandler(enabled = screen != Screen.HOME) { goBack() }
    // Scanning from the home screen saves the scan, then opens "My scans" (print / share / save from there).
    val scanNow = rememberDocumentScanner(onScanned = { screen = Screen.SCANS }, onUnavailable = { screen = Screen.SCANS })
    // ID card copy (front + back on one page) opens the print screen right away.
    val scanIdCard = rememberDocumentScanner(onScanned = { editTemplatePath = null; screen = Screen.IDCARD },
        onUnavailable = { screen = Screen.SCANS }, idCard = true)

    // Is our print service switched on in Android settings? Checked again each time the app comes back (e.g. from Settings).
    var serviceOn by remember { mutableStateOf(PrintServiceState.isEnabled(ctx) || PrintServiceState.isDismissed(ctx)) }
    @Suppress("DEPRECATION") val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) serviceOn = PrintServiceState.isEnabled(ctx) || PrintServiceState.isDismissed(ctx) }
        lifecycle.addObserver(obs); onDispose { lifecycle.removeObserver(obs) }
    }

    // One tap on a printer found on the Wi-Fi: set it up and select it; open Advanced only if it needs a driver chosen.
    fun quickAdd(f: Found) {
        quickBusy = f.host
        scope.launch {
            val r = try { QuickAdd.network(ctx, store, f.host, f.name, f.ippPort) } catch (ex: Exception) { QuickAddResult.Failed(ex.message ?: ex.javaClass.simpleName) }
            quickBusy = null
            when (r) {
                is QuickAddResult.Added -> { selected = r.printer; Toast.makeText(ctx, ctx.getString(R.string.printer_added, r.printer.endpoint.name), Toast.LENGTH_LONG).show() }
                is QuickAddResult.NeedsDetails -> { details = r; editing = null; screen = Screen.ADD }
                is QuickAddResult.Failed -> Toast.makeText(ctx, r.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    val s = settings ?: return // still loading (a few ms)
    if (!s.onboardingDone) { Onboarding { consent -> scope.launch { appSettings.finishOnboarding(consent) } }; return }
    GithubUpdatePrompt()

    when (screen) {
        Screen.ADD -> AddPrinterScreen(store, editing, details, found) { screen = Screen.HOME }
        Screen.PRINT -> PrintScreen(selected, file, onPick = { file = it }, onBack = { screen = Screen.HOME })
        Screen.HISTORY -> HistoryScreen { screen = Screen.HOME }
        Screen.SETTINGS -> SettingsScreen(s) { screen = Screen.HOME }
        Screen.SCANS -> ScansScreen(onPrint = { file = it; screen = Screen.PRINT }, onIdCard = { editTemplatePath = null; screen = Screen.IDCARD },
            onEditTemplate = { editTemplatePath = it.file.path; screen = Screen.IDCARD },
            onEditScan = { editScanPath = it.file.path; screen = Screen.EDIT_SCAN }, onBack = { screen = Screen.HOME })
        Screen.IDCARD -> IdCardScreen(
            onPrint = { editTemplatePath = null; file = it; screen = Screen.PRINT },
            onBack = { goBack() },
            editOf = editTemplate,
            onEdited = { editTemplatePath = null; screen = Screen.SCANS })
        Screen.EDIT_SCAN -> editScanPath?.let { path ->
            EditScanScreen(SavedScan(java.io.File(path), 0),
                onSaved = { editScanPath = null; screen = Screen.SCANS }, onBack = { editScanPath = null; screen = Screen.SCANS })
        } ?: run { screen = Screen.SCANS }
        Screen.ESCL_SCAN -> selected?.let { p ->
            EsclScanScreen(p, onScanned = { uri -> file = uri; screen = Screen.PRINT }, onBack = { screen = Screen.HOME })
        } ?: run { screen = Screen.HOME }
        Screen.HOME -> Scaffold(
            topBar = { TopAppBar(title = { Text(stringResource(R.string.app_name)) }, actions = {
                IconButton(onClick = { screen = Screen.HISTORY }) { Icon(Icons.AutoMirrored.Filled.List, stringResource(R.string.history)) }
                IconButton(onClick = { screen = Screen.SETTINGS }) { Icon(Icons.Filled.Settings, stringResource(R.string.settings)) }
            }) },
            // With no printer yet, the empty-state card has the Add button; a second floating one would cover it.
            floatingActionButton = {
                if (printers.isNotEmpty()) ExtendedFloatingActionButton(onClick = { details = null; editing = null; screen = Screen.ADD },
                    icon = { Icon(Icons.Filled.Add, null) }, text = { Text(stringResource(R.string.add_printer)) })
            },
        ) { pad ->
            LazyColumn(Modifier.padding(pad).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(top = 4.dp, bottom = 96.dp)) {
                // The main action: print any document or photo on the selected printer (or add a printer first).
                item {
                    val target = selected
                    Card(Modifier.fillMaxWidth().clickable {
                        if (target == null) {
                            Toast.makeText(ctx, R.string.pick_printer_first, Toast.LENGTH_SHORT).show()
                            details = null; editing = null; screen = Screen.ADD
                        } else { file = null; screen = Screen.PRINT }
                    }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)) {
                        Row(Modifier.padding(horizontal = 20.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Icon(painterResource(R.drawable.ic_print), null, Modifier.size(40.dp))
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.print_document), style = MaterialTheme.typography.titleLarge)
                                Text(if (target != null) stringResource(R.string.prints_on, target.endpoint.name) else stringResource(R.string.add_printer_first_short),
                                    style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        HomeTile(R.drawable.ic_scan, stringResource(R.string.tile_scan), Modifier.weight(1f), onClick = scanNow)
                        HomeTile(R.drawable.ic_id_card, stringResource(R.string.tile_id_card), Modifier.weight(1f), onClick = scanIdCard)
                        HomeTile(R.drawable.ic_folder, stringResource(R.string.my_scans), Modifier.weight(1f)) { screen = Screen.SCANS }
                    }
                }
                // eSCL scan tile: only when the selected printer has a scanner
                if (selected?.endpoint?.esclUrl != null) item {
                    HomeTile(R.drawable.ic_scan, stringResource(R.string.tile_escl_scan), Modifier.fillMaxWidth()) { screen = Screen.ESCL_SCAN }
                }
                // Only while our print service is still switched off in Android settings (checked again whenever the app comes back).
                if (!serviceOn) item {
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.service_title), style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(R.string.service_body), style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                TextButton(onClick = { ctx.startActivity(Intent(android.provider.Settings.ACTION_PRINT_SETTINGS)) }, contentPadding = PaddingValues(0.dp)) {
                                    Text(stringResource(R.string.service_turn_on))
                                }
                                TextButton(onClick = { PrintServiceState.dismiss(ctx); serviceOn = true }, contentPadding = PaddingValues(0.dp)) {
                                    Text(stringResource(R.string.service_hide))
                                }
                            }
                        }
                    }
                }
                item { Text(stringResource(R.string.my_printers), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp)) }
                if (printers.isEmpty()) item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(painterResource(R.drawable.ic_print), null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
                            Text(stringResource(R.string.no_printer_title), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.no_printer_body), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                            Button(onClick = { details = null; editing = null; screen = Screen.ADD }) { Text(stringResource(R.string.add_printer)) }
                        }
                    }
                }
                items(printers, key = { it.endpoint.id }) { p ->
                    val isSel = selected?.endpoint?.id == p.endpoint.id
                    val isDefault = p.endpoint.id == defaultId
                    var printerStatus by remember(p.endpoint.id) { mutableStateOf<String?>(null) }
                    // Fetch IPP printer-state in background when this printer is selected
                    LaunchedEffect(isSel, p.endpoint.ippUri) {
                        if (!isSel || p.endpoint.ippUri == null) return@LaunchedEffect
                        val ippUri = p.endpoint.ippUri!!
                        printerStatus = withContext(Dispatchers.IO) {
                            runCatching {
                                val caps = NetworkUtil.onPrinterNetwork(ctx, p.endpoint.host) { IppCapabilities.from(IppClient(ippUri).attributes()) }
                                when (caps.printerState) {
                                    3 -> ctx.getString(R.string.printer_state_idle)
                                    4 -> ctx.getString(R.string.printer_state_processing)
                                    5 -> ctx.getString(R.string.printer_state_stopped, caps.printerStateReasons.joinToString())
                                    else -> null
                                }
                            }.getOrNull()
                        }
                    }
                    Card(Modifier.fillMaxWidth().clickable { selected = p },
                        colors = if (isSel) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else CardDefaults.cardColors()) {
                        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (isSel) rememberVectorPainter(Icons.Filled.CheckCircle) else painterResource(R.drawable.ic_print), null, Modifier.size(28.dp),
                                tint = if (isSel) MaterialTheme.colorScheme.primary else LocalContentColor.current)
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(p.endpoint.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val how = stringResource(when (p.endpoint.transportOrder.firstOrNull()) {
                                    TransportKind.USB -> R.string.conn_usb; TransportKind.BLUETOOTH -> R.string.conn_bt; else -> R.string.conn_wifi })
                                Text(listOfNotNull(how, if (isSel) stringResource(R.string.printer_selected) else null,
                                    if (isDefault) stringResource(R.string.default_label) else null,
                                    printerStatus).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                            }
                            IconButton(onClick = { scope.launch { store.setDefault(if (isDefault) null else p.endpoint.id) } }) {
                                Icon(Icons.Filled.Star, stringResource(if (isDefault) R.string.default_label else R.string.set_default),
                                    tint = if (isDefault) MaterialTheme.colorScheme.primary else LocalContentColor.current.copy(alpha = 0.35f))
                            }
                            IconButton(onClick = { editing = p; details = null; screen = Screen.ADD }) { Icon(Icons.Filled.Edit, stringResource(R.string.edit)) }
                            IconButton(onClick = { confirmRemove = p }) { Icon(Icons.Filled.Delete, stringResource(R.string.remove)) }
                        }
                    }
                }
                // One card per printer (not one per protocol), and only printers that are not added yet.
                val newFound = found.onePerPrinter().filter { f -> printers.none { it.endpoint.host == f.host } }
                if (found.isEmpty() || newFound.isNotEmpty()) item { Text(stringResource(R.string.found_on_network), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp)) }
                if (found.isEmpty()) item { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Text(stringResource(R.string.searching), style = MaterialTheme.typography.bodySmall) } }
                if (newFound.size >= 2) item {
                    OutlinedButton(enabled = quickBusy == null, modifier = Modifier.fillMaxWidth(), onClick = {
                        quickBusy = "*"
                        scope.launch {
                            val (added, left) = QuickAdd.all(ctx, store, newFound) { quickBusy = it }
                            quickBusy = null
                            val msg = ctx.resources.getQuantityString(R.plurals.printers_added, added, added) +
                                if (left.isEmpty()) "" else "\n" + ctx.getString(R.string.not_automatic, left.joinToString())
                            Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                        }
                    }) { Text(if (quickBusy != null) stringResource(R.string.setting_up) else stringResource(R.string.add_all, newFound.size)) }
                }
                items(newFound, key = { it.host }) { f ->
                    OutlinedCard(Modifier.fillMaxWidth().clickable(enabled = quickBusy == null) { quickAdd(f) }) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(f.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(stringResource(if (quickBusy == f.host) R.string.setting_up else R.string.tap_to_add), style = MaterialTheme.typography.bodySmall)
                            }
                            if (quickBusy == f.host) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            else Text(stringResource(R.string.add_action), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }

    confirmRemove?.let { p ->
        AlertDialog(onDismissRequest = { confirmRemove = null },
            title = { Text(stringResource(R.string.remove_confirm_title)) },
            text = { Text(stringResource(R.string.remove_confirm_body, p.endpoint.name)) },
            confirmButton = { TextButton(onClick = { confirmRemove = null; scope.launch { store.remove(p.endpoint.id) } }) { Text(stringResource(R.string.remove)) } },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

/** A square home-screen shortcut: icon above a short label. */
@Composable
private fun HomeTile(icon: Int, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    ElevatedCard(modifier.heightIn(min = 104.dp).clickable(onClick = onClick)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(icon), null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
            Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Onboarding(onDone: (Consent) -> Unit) {
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.ob_title), style = MaterialTheme.typography.headlineMedium)
        Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.ob_step1)); Text(stringResource(R.string.ob_step2)); Text(stringResource(R.string.ob_step3))
        } }
        Text(stringResource(R.string.ob_data_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.ob_data_body), style = MaterialTheme.typography.bodyMedium)
        // Equal-weight buttons: declining must be as easy as allowing.
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { onDone(Consent.DENIED) }, Modifier.weight(1f)) { Text(stringResource(R.string.ob_deny)) }
            Button(onClick = { onDone(Consent.GRANTED) }, Modifier.weight(1f)) { Text(stringResource(R.string.ob_allow)) }
        }
    }
}

@Composable
private fun HistoryScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val history = remember { PrintHistory(ctx) }
    val entries by history.flow.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.history), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            if (entries.isNotEmpty()) TextButton(onClick = { scope.launch { history.clear() } }) { Text(stringResource(R.string.history_clear)) }
        }
        Text(stringResource(R.string.history_note), style = MaterialTheme.typography.bodySmall)
        if (entries.isEmpty()) Text(stringResource(R.string.history_empty))
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(entries) { e ->
                Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(e.document, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(stringResource(if (e.success) R.string.history_ok else R.string.history_fail),
                            color = if (e.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
                    }
                    Text("${e.printerName} • " + DateUtils.getRelativeTimeSpanString(e.time), style = MaterialTheme.typography.bodySmall)
                    Text(if (e.pages > 0) stringResource(R.string.history_pages, e.pages, e.copies) else stringResource(R.string.history_all_pages, e.copies), style = MaterialTheme.typography.bodySmall)
                    if (e.source == "system") Text(stringResource(R.string.source_system), style = MaterialTheme.typography.bodySmall)
                    if (!e.success) Text(e.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                } }
            }
        }
        TextButton(onClick = onBack) { Text(stringResource(R.string.back)) }
    }
}

@Composable
private fun SettingsScreen(s: Settings, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val appSettings = remember { AppSettings(ctx) }
    val analytics = remember { Analytics(ctx) }
    val updater = remember { Updater(ctx) }
    val scope = rememberCoroutineScope()
    var pending by remember { mutableIntStateOf(0) }
    var exported by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var manualUpdate by remember { mutableStateOf<UpdateInfo?>(null) }
    LaunchedEffect(s.consent, info) { pending = analytics.pendingCount() }

    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.settings), style = MaterialTheme.typography.headlineSmall)

        Text(stringResource(R.string.data_title), style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.data_switch), Modifier.weight(1f))
            Switch(checked = s.consent == Consent.GRANTED, onCheckedChange = { on ->
                scope.launch {
                    appSettings.setConsent(if (on) Consent.GRANTED else Consent.DENIED)
                    if (!on) analytics.deleteAll() // withdrawing consent removes what was collected
                    info = null
                }
            })
        }
        Text(stringResource(R.string.ob_data_body), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.data_pending, pending), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(if (BuildConfig.ANALYTICS_URL.isBlank()) R.string.data_server_off else R.string.data_server_on), style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { scope.launch { exported = analytics.exportJson() } }) { Text(stringResource(R.string.data_view)) }
            OutlinedButton(onClick = { scope.launch { analytics.deleteAll(); info = ctx.getString(R.string.data_deleted) } }) { Text(stringResource(R.string.data_delete)) }
        }

        HorizontalDivider()
        Text(stringResource(R.string.updates_title), style = MaterialTheme.typography.titleMedium)
        when {
            !BuildConfig.UPDATES_ENABLED -> Text(stringResource(R.string.updates_play), style = MaterialTheme.typography.bodySmall)
            !updater.enabled -> Text(stringResource(R.string.updates_not_configured), style = MaterialTheme.typography.bodySmall)
            else -> OutlinedButton(onClick = { scope.launch {
                info = null
                runCatching { updater.check(force = true) }
                    .onSuccess { u -> if (u == null) info = ctx.getString(R.string.up_to_date) else manualUpdate = u }
                    .onFailure { info = ctx.getString(R.string.update_failed, it.message) }
            } }) { Text(stringResource(R.string.check_updates)) }
        }

        HorizontalDivider()
        DriveBackupSettings()

        if (BuildConfig.SUPPORT_ENABLED) { HorizontalDivider(); SupportSection() }

        HorizontalDivider()
        Text(stringResource(R.string.language_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.language_body), style = MaterialTheme.typography.bodySmall)
        if (Build.VERSION.SDK_INT >= 33) OutlinedButton(onClick = {
            ctx.startActivity(Intent(android.provider.Settings.ACTION_APP_LOCALE_SETTINGS, Uri.parse("package:${ctx.packageName}")))
        }) { Text(stringResource(R.string.open_language)) }

        HorizontalDivider()
        Text(stringResource(R.string.about_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.about_body, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodySmall)

        info?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        TextButton(onClick = onBack) { Text(stringResource(R.string.back)) }
    }

    exported?.let { json ->
        AlertDialog(onDismissRequest = { exported = null }, title = { Text(stringResource(R.string.data_export_title)) },
            text = { Text(json.take(20_000), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, modifier = Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = {
                scope.launch {
                    val f = withContext(Dispatchers.IO) { File(ctx.cacheDir, "exports").apply { mkdirs() }.resolve("universal-print-my-data.json").apply { writeText(json) } }
                    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.exports", f)
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
                }
            }) { Text(stringResource(R.string.data_share)) } },
            dismissButton = { TextButton(onClick = { exported = null }) { Text(stringResource(R.string.ok)) } })
    }
    manualUpdate?.let { UpdateDialog(it) { manualUpdate = null } }
}

/** GitHub build only: checks Releases at most twice a day and offers the newer APK. */
@Composable
private fun GithubUpdatePrompt() {
    val ctx = LocalContext.current
    val updater = remember { Updater(ctx) }
    var available by remember { mutableStateOf<UpdateInfo?>(null) }
    LaunchedEffect(Unit) { if (updater.enabled) available = runCatching { updater.check() }.onFailure { Updater.log("Update check failed", it) }.getOrNull() }
    available?.let { UpdateDialog(it) { available = null } }
}

@Composable
private fun UpdateDialog(u: UpdateInfo, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val updater = remember { Updater(ctx) }
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Float?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = { if (progress == null) onDismiss() },
        title = { Text(stringResource(R.string.update_title, u.version)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (u.notes.isNotBlank()) Text(u.notes, style = MaterialTheme.typography.bodySmall)
            progress?.let { LinearProgressIndicator(progress = { it }, Modifier.fillMaxWidth()); Text(stringResource(R.string.update_downloading, (it * 100).toInt())) }
            message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } },
        confirmButton = { TextButton(enabled = progress == null, onClick = {
            if (!updater.canInstall()) { message = ctx.getString(R.string.update_permission); updater.openInstallPermissionSettings(); return@TextButton }
            message = null; progress = 0f
            scope.launch {
                runCatching { updater.download(u) { p -> scope.launch { progress = p.coerceIn(0f, 1f) } } }
                    .onSuccess { apk -> progress = null; updater.install(apk); onDismiss() }
                    .onFailure { progress = null; message = ctx.getString(R.string.update_failed, it.message) }
            }
        }) { Text(stringResource(R.string.update_now)) } },
        dismissButton = { TextButton(enabled = progress == null, onClick = onDismiss) { Text(stringResource(R.string.later)) } })
}
