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
import androidx.compose.material3.*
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

private enum class Screen { HOME, ADD, PRINT, HISTORY, SETTINGS, SCANS, IDCARD }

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
    BackHandler(enabled = screen != Screen.HOME) { screen = Screen.HOME }
    // Scanning from the home screen saves the scan, then opens "My scans" (print / share / save from there).
    val scanNow = rememberDocumentScanner(onScanned = { screen = Screen.SCANS }, onUnavailable = { screen = Screen.SCANS })
    // ID card copy (front + back on one page) opens the print screen right away.
    val scanIdCard = rememberDocumentScanner(onScanned = { screen = Screen.IDCARD },
        onUnavailable = { screen = Screen.SCANS }, idCard = true)

    // Is our print service switched on in Android settings? Checked again each time the app comes back (e.g. from Settings).
    var serviceOn by remember { mutableStateOf(PrintServiceState.isEnabled(ctx)) }
    @Suppress("DEPRECATION") val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) serviceOn = PrintServiceState.isEnabled(ctx) }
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
        Screen.SCANS -> ScansScreen(onPrint = { file = it; screen = Screen.PRINT }, onIdCard = { screen = Screen.IDCARD }, onBack = { screen = Screen.HOME })
        Screen.IDCARD -> IdCardScreen(onPrint = { file = it; screen = Screen.PRINT }, onBack = { screen = Screen.HOME })
        Screen.HOME -> Scaffold(
            topBar = { TopAppBar(title = { Text(stringResource(R.string.app_name)) }, actions = {
                TextButton(onClick = { screen = Screen.HISTORY }) { Text(stringResource(R.string.history)) }
                TextButton(onClick = { screen = Screen.SETTINGS }) { Text(stringResource(R.string.settings)) }
            }) },
            floatingActionButton = { ExtendedFloatingActionButton(onClick = { details = null; editing = null; screen = Screen.ADD }) { Text(stringResource(R.string.add_printer)) } },
        ) { pad ->
            LazyColumn(Modifier.padding(pad).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 96.dp)) {
                // The main action: print any document or photo on the selected printer (or add a printer first).
                item {
                    Button(modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp), onClick = {
                        if (selected == null) {
                            Toast.makeText(ctx, R.string.pick_printer_first, Toast.LENGTH_SHORT).show()
                            details = null; editing = null; screen = Screen.ADD
                        } else { file = null; screen = Screen.PRINT }
                    }) { Text(stringResource(R.string.print_document), style = MaterialTheme.typography.titleMedium) }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = scanNow, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.scan_document)) }
                        FilledTonalButton(onClick = { screen = Screen.SCANS }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.my_scans)) }
                    }
                }
                item { OutlinedButton(onClick = scanIdCard, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.id_card_copy)) } }
                // Only while our print service is still switched off in Android settings (checked again whenever the app comes back).
                if (!serviceOn) item { OutlinedButton(onClick = { ctx.startActivity(Intent(android.provider.Settings.ACTION_PRINT_SETTINGS)) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.enable_service)) } }
                item { Text(stringResource(R.string.my_printers), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp)) }
                if (printers.isEmpty()) item { Text(stringResource(R.string.no_printers), style = MaterialTheme.typography.bodyMedium) }
                items(printers, key = { it.endpoint.id }) { p ->
                    val isSel = selected?.endpoint?.id == p.endpoint.id
                    Card(Modifier.fillMaxWidth().clickable { selected = p },
                        colors = if (isSel) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else CardDefaults.cardColors()) {
                        Column(Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(p.endpoint.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (isSel) Text("✓ " + stringResource(R.string.printer_selected), style = MaterialTheme.typography.labelMedium)
                            }
                            if (p.endpoint.id == defaultId) Text("★ " + stringResource(R.string.default_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            else TextButton(onClick = { scope.launch { store.setDefault(p.endpoint.id) } }, contentPadding = PaddingValues(0.dp)) { Text("☆ " + stringResource(R.string.set_default)) }
                            Text("${p.endpoint.host} • ${p.profile.displayName}", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Button(onClick = { selected = p; screen = Screen.PRINT }) { Text(stringResource(R.string.print_action)) }
                                TextButton(onClick = { editing = p; details = null; screen = Screen.ADD }) { Text(stringResource(R.string.edit)) }
                                TextButton(onClick = { confirmRemove = p }) { Text(stringResource(R.string.remove)) }
                            }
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
