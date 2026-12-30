package app.uprint.android

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    private var sharedUris by mutableStateOf<List<Uri>>(emptyList())
    private var shortcutAction by mutableStateOf<String?>(null)
    private lateinit var playUpdates: PlayUpdates

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(applicationContext)
        playUpdates = PlayUpdates(this)
        // DriveBackup.schedule() now runs after the first frame (see App), not on the startup path.
        initSupport(this) // Play build: connects Google Play Billing for optional tips; nothing in the GitHub build
        initProBilling(this) // Dormant while PRO_ENABLED is false: no BillingClient, no product query
        sharedUris = extractSharedUris(intent)
        shortcutAction = intent?.getStringExtra("extra_shortcut")
        val store = PrinterStore(applicationContext)
        setContent {
            val appearance = remember { AppearanceStore(this) }
            val themeMode by appearance.mode.collectAsState(initial = ThemeMode.SYSTEM)
            val dark = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            AppTheme(darkTheme = dark) {
                App(
                    store,
                    sharedUris,
                    shortcutAction,
                    appearance,
                    themeMode,
                    onSharedConsumed = { sharedUris = emptyList() },
                    onShortcutConsumed = { shortcutAction = null },
                )
            }
        }
    }

    // launchMode=singleTop: sharing a file while the app is open arrives here instead of being lost.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val uris = extractSharedUris(intent)
        if (uris.isNotEmpty()) sharedUris = uris
        intent.getStringExtra("extra_shortcut")?.let { shortcutAction = it }
    }

    override fun onResume() { super.onResume(); playUpdates.check() }

    override fun onDestroy() {
        stopProBilling()
        super.onDestroy()
    }

    private fun extractSharedUris(i: Intent?): List<Uri> = when (i?.action) {
        Intent.ACTION_SEND -> {
            val u = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM)
            listOfNotNull(u)
        }
        Intent.ACTION_SEND_MULTIPLE -> {
            val list = if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") i.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            list.orEmpty().filterNotNull()
        }
        else -> emptyList()
    }
}

/** Every destination of the app. Top-level routes are the four bottom-bar tabs. */
private object Routes {
    const val SCAN = "scan"
    const val FILES = "files"
    const val TOOLS = "tools"
    const val PRINT_HOME = "print_home"
    const val SETTINGS = "settings"
    const val PRINT_DOC = "print_doc"
    const val ADD_PRINTER = "add_printer"
    const val HISTORY = "history"
    const val ID_CARD = "id_card"
    const val EDIT_SCAN = "edit_scan"
    const val ESCL_SCAN = "escl_scan"
    const val DOCUMENT = "document"
    const val DOCUMENT_PATTERN = "document/{path}"
    const val ANNOTATE = "annotate"
    const val GUIDE = "guide"
    const val COUNTER = "counter"
}

private fun documentRoute(path: String) = Routes.DOCUMENT + "/" + Uri.encode(path)

private data class AppTab(val route: String, val label: Int, val icon: Int)

private val appTabs = listOf(
    AppTab(Routes.SCAN, R.string.tab_home, R.drawable.ic_scan),
    AppTab(Routes.FILES, R.string.tab_files, R.drawable.ic_folder),
    AppTab(Routes.TOOLS, R.string.tab_tools, R.drawable.ic_grid),
    AppTab(Routes.PRINT_HOME, R.string.tab_printers, R.drawable.ic_print),
)
private val topLevelRoutes = appTabs.map { it.route }.toSet()

@Composable
private fun App(
    store: PrinterStore,
    sharedUris: List<Uri>,
    shortcutAction: String?,
    appearance: AppearanceStore,
    themeMode: ThemeMode,
    onSharedConsumed: () -> Unit,
    onShortcutConsumed: () -> Unit,
) {
    val ctx = LocalContext.current
    val appSettings = remember { AppSettings(ctx) }
    val analytics = remember { Analytics(ctx) }
    val settings by appSettings.flow.collectAsState(initial = null)
    val nav = rememberNavController()
    val printers by store.flow.collectAsState(initial = emptyList())
    val defaultId by store.defaultFlow.collectAsState(initial = null)
    var selected by remember { mutableStateOf<SavedPrinter?>(null) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var file by rememberSaveable { mutableStateOf<Uri?>(null) }
    var details by remember { mutableStateOf<QuickAddResult.NeedsDetails?>(null) }
    var quickBusy by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<SavedPrinter?>(null) }
    var confirmRemove by remember { mutableStateOf<SavedPrinter?>(null) }
    // An ID card template or a normal scan opened for editing. Saveable so the edit survives a rotation
    // while the scanner/camera activity is in front.
    var editTemplatePath by rememberSaveable { mutableStateOf<String?>(null) }
    val editTemplate = editTemplatePath?.let { SavedScan(File(it), 0) }
    var editScanPath by rememberSaveable { mutableStateOf<String?>(null) }
    // Page being annotated (signature / pen / text) and its document.
    var annotatePath by rememberSaveable { mutableStateOf<String?>(null) }
    var annotatePage by rememberSaveable { mutableIntStateOf(0) }
    val found = remember { mutableStateListOf<Found>() }
    val scope = rememberCoroutineScope()
    val navEntry by nav.currentBackStackEntryAsState()
    val route = navEntry?.destination?.route
    val documentTitle = navEntry?.arguments?.getString("path")?.let { File(it).nameWithoutExtension }

    fun navigateTop(target: String) {
        nav.navigate(target) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    // Opens the print screen with [uri] (null = pick a file there). Without a printer the user is sent to
    // the Print tab first; the chosen file stays pending and can be continued from there.
    fun openPrint(uri: Uri?) {
        file = uri
        if (selected == null) {
            Toast.makeText(ctx, R.string.pick_printer_first, Toast.LENGTH_SHORT).show()
            navigateTop(Routes.PRINT_HOME)
        } else nav.navigate(Routes.PRINT_DOC)
    }

    LaunchedEffect(printers, defaultId) {
        selected = printers.firstOrNull { it.endpoint.id == (selected?.endpoint?.id ?: selectedId) }
            ?: printers.firstOrNull { it.endpoint.id == defaultId }
            ?: printers.firstOrNull()
    }
    LaunchedEffect(selected) { selected?.let { selectedId = it.endpoint.id } }
    LaunchedEffect(Unit) {
        // A job left RUNNING by a previous process is unconfirmed, not a silent retry.
        PrintJobJournal(ctx).markStaleUnknown()
        // Pro is dormant today, but the install time is recorded once now so grandfathering can work later.
        runCatching { EntitlementStore(ctx).ensureFirstInstall() }
        Discovery.scan(ctx).collect { f ->
            if (found.none { it.host == f.host && it.serviceType == f.serviceType }) found += f
        }
    }
    LaunchedEffect(settings?.consent) {
        if (settings?.consent == Consent.GRANTED) {
            analytics.log("app_open", mapOf("printers" to store.all().size))
            runCatching { analytics.uploadIfPossible() }
        }
    }

    // Is our print service switched on in Android settings? Checked again each time the app comes back.
    var serviceOn by remember { mutableStateOf(PrintServiceState.isEnabled(ctx) || PrintServiceState.isDismissed(ctx)) }
    @Suppress("DEPRECATION") val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                serviceOn = PrintServiceState.isEnabled(ctx) || PrintServiceState.isDismissed(ctx)
            }
        }
        lifecycle.addObserver(obs); onDispose { lifecycle.removeObserver(obs) }
    }

    // One tap on a printer found on the Wi-Fi: set it up and select it; open Advanced only if it needs a driver.
    fun quickAdd(f: Found) {
        quickBusy = f.host
        scope.launch {
            val r = try { QuickAdd.network(ctx, store, f.host, f.name, f.ippPort) }
            catch (ex: Exception) { QuickAddResult.Failed(ex.message ?: ex.javaClass.simpleName) }
            quickBusy = null
            when (r) {
                is QuickAddResult.Added -> {
                    selected = r.printer
                    Toast.makeText(ctx, ctx.getString(R.string.printer_added, r.printer.endpoint.name), Toast.LENGTH_LONG).show()
                }
                is QuickAddResult.NeedsDetails -> { details = r; editing = null; nav.navigate(Routes.ADD_PRINTER) }
                is QuickAddResult.Failed -> Toast.makeText(ctx, r.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    // Scanning from the Scan tab saves the scan, optionally runs background OCR, then opens it directly.
    val scanNow = rememberDocumentScanner(
        onScanned = { saved ->
            if (settings?.autoOcr == true) {
                val appCtx = ctx.applicationContext
                scope.launch(Dispatchers.Default) {
                    runCatching {
                        val txt = OcrEngine.recognize(appCtx, saved.file, OcrLanguage.LATIN)
                        if (txt.isNotBlank()) ScanStore(appCtx).setOcrText(saved, txt)
                    }
                }
            }
            nav.navigate(documentRoute(saved.file.path))
        },
        onUnavailable = { Toast.makeText(ctx, R.string.scanner_unavailable, Toast.LENGTH_LONG).show() },
        autoClean = settings?.autoEnhance ?: true,
    )
    val scanIdCard = rememberDocumentScanner(
        onScanned = { editTemplatePath = null; nav.navigate(Routes.ID_CARD) },
        onUnavailable = { Toast.makeText(ctx, R.string.scanner_unavailable, Toast.LENGTH_LONG).show() },
        idCard = true,
        autoClean = settings?.autoEnhance ?: true,
    )
    var pendingShared by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var searchFocusTrigger by remember { mutableIntStateOf(0) }
    // Pictures picked on the Scan tab become one PDF in My scans; a single PDF offers Save/Edit/Print.
    var importBusy by remember { mutableIntStateOf(0) } // number of pictures being turned into a PDF, 0 = idle
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val pictures = uris.all { ctx.contentResolver.getType(it)?.startsWith("image/") == true }
        val singlePdf = uris.size == 1 && ctx.contentResolver.getType(uris.first()) == "application/pdf"
        when {
            pictures -> {
                importBusy = uris.size
                scope.launch {
                    val made = withContext(Dispatchers.IO) {
                        runCatching { ScanStore(ctx).saveImagesAsPdf(uris, autoEnhance = settings?.autoEnhance ?: true) }
                    }
                    importBusy = 0
                    made.onSuccess { s ->
                        Toast.makeText(ctx, ctx.getString(R.string.photos_pdf_saved, s.name), Toast.LENGTH_LONG).show()
                        nav.navigate(documentRoute(s.file.path))
                    }.onFailure {
                        Toast.makeText(ctx, ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName), Toast.LENGTH_LONG).show()
                    }
                }
            }
            singlePdf -> pendingShared = uris
            uris.size == 1 -> openPrint(uris.first())
            else -> Toast.makeText(ctx, R.string.import_one_file, Toast.LENGTH_LONG).show()
        }
    }

    val s = settings ?: return // still loading (a few ms)
    if (!s.onboardingDone) {
        Onboarding { consent -> scope.launch { appSettings.finishOnboarding(consent) } }
        return
    }
    GithubUpdatePrompt()
    // After onboarding: show a chooser dialog for shared / imported files instead of forcing print.
    LaunchedEffect(sharedUris) { if (sharedUris.isNotEmpty()) { pendingShared = sharedUris; onSharedConsumed() } }
    // Handle static app icon shortcuts (long-press launcher icon) & home widget buttons.
    LaunchedEffect(shortcutAction) {
        when (shortcutAction) {
            "scan" -> { onShortcutConsumed(); scanNow() }
            "id_card" -> { onShortcutConsumed(); scanIdCard() }
            "tools" -> { onShortcutConsumed(); navigateTop(Routes.TOOLS) }
            "counter" -> { onShortcutConsumed(); nav.navigate(Routes.COUNTER) }
        }
    }
    // Non-critical startup work runs after the first frame, and marks the startup as fully drawn.
    LaunchedEffect(Unit) {
        DriveBackup.schedule(ctx.applicationContext)
        ExpiryReminders.schedule(ctx.applicationContext)
        (ctx as? android.app.Activity)?.reportFullyDrawn()
    }

    Scaffold(
        topBar = {
            AppTopBar(
                route = route,
                editingPrinter = editing != null,
                documentTitle = documentTitle,
                onBack = { nav.navigateUp() },
                onSettings = { nav.navigate(Routes.SETTINGS) },
                onGuide = { nav.navigate(Routes.GUIDE) },
            )
        },
        bottomBar = {
            if (route == null || route in topLevelRoutes) AppBottomBar(route, { navigateTop(it) }, onScan = scanNow)
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad ->
        NavHost(
            navController = nav,
            startDestination = Routes.SCAN,
            modifier = Modifier.padding(pad),
            enterTransition = { fadeIn(tween(200)) + slideInHorizontally(tween(240)) { it / 18 } },
            exitTransition = { fadeOut(tween(130)) },
            popEnterTransition = { fadeIn(tween(190)) },
            popExitTransition = { fadeOut(tween(130)) + slideOutHorizontally(tween(240)) { it / 18 } },
        ) {
            composable(Routes.SCAN) {
                ScanHomeScreen(
                    selectedPrinter = selected,
                    esclAvailable = selected?.endpoint?.esclUrl != null,
                    onScanDocument = scanNow,
                    onScanIdCard = scanIdCard,
                    onImport = { importLauncher.launch(arrayOf("application/pdf", "image/*", "text/plain")) },
                    onQuickPrint = { navigateTop(Routes.PRINT_HOME) },
                    onEsclScan = { nav.navigate(Routes.ESCL_SCAN) },
                    onOpenScan = { scan -> nav.navigate(documentRoute(scan.file.path)) },
                    onPrintScan = { scan -> openPrint(ScanStore(ctx).uri(scan)) },
                    onViewAll = { navigateTop(Routes.FILES) },
                    onSearch = { searchFocusTrigger++; navigateTop(Routes.FILES) },
                    onOpenCounter = { nav.navigate(Routes.COUNTER) },
                )
            }
            composable(Routes.FILES) {
                DocumentManagerScreen(
                    onPrint = { openPrint(it) },
                    onIdCard = { editTemplatePath = null; nav.navigate(Routes.ID_CARD) },
                    onOpenDocument = { scan -> nav.navigate(documentRoute(scan.file.path)) },
                    focusSearchTrigger = searchFocusTrigger,
                )
            }
            composable(Routes.PRINT_HOME) {
                PrintHomeScreen(
                    printers = printers,
                    selected = selected,
                    defaultId = defaultId,
                    found = found,
                    quickBusy = quickBusy,
                    serviceOn = serviceOn,
                    pendingFile = file != null,
                    onSelect = { selected = it },
                    onToggleDefault = { p ->
                        scope.launch { store.setDefault(if (p.endpoint.id == defaultId) null else p.endpoint.id) }
                    },
                    onEdit = { editing = it; details = null; nav.navigate(Routes.ADD_PRINTER) },
                    onRemove = { confirmRemove = it },
                    onAddPrinter = { editing = null; details = null; nav.navigate(Routes.ADD_PRINTER) },
                    onQuickAdd = { quickAdd(it) },
                    onAddAll = { list ->
                        quickBusy = "*"
                        scope.launch {
                            val (added, left) = QuickAdd.all(ctx, store, list) { quickBusy = it }
                            quickBusy = null
                            val msg = ctx.resources.getQuantityString(R.plurals.printers_added, added, added) +
                                if (left.isEmpty()) "" else "\n" + ctx.getString(R.string.not_automatic, left.joinToString())
                            Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                        }
                    },
                    onPrintNew = { file = null; nav.navigate(Routes.PRINT_DOC) },
                    onContinuePrint = { nav.navigate(Routes.PRINT_DOC) },
                    onDiscardFile = { file = null },
                    onEnableService = { ctx.startActivity(Intent(android.provider.Settings.ACTION_PRINT_SETTINGS)) },
                    onDismissService = { PrintServiceState.dismiss(ctx); serviceOn = true },
                )
            }
            composable(Routes.TOOLS) {
                ToolsScreen(
                    selectedPrinter = selected,
                    onHistory = { nav.navigate(Routes.HISTORY) },
                    onGuide = { nav.navigate(Routes.GUIDE) },
                    onOpenCounter = { nav.navigate(Routes.COUNTER) },
                    onOpenPrint = { u -> openPrint(u) },
                )
            }
            composable(Routes.COUNTER) {
                val thermal = printers.firstOrNull {
                    it.endpoint.forcedLanguage == app.uprint.core.PageLanguage.ESC_POS_58 ||
                        it.endpoint.forcedLanguage == app.uprint.core.PageLanguage.ESC_POS_80
                }
                CounterModeScreen(
                    selectedPrinter = selected,
                    thermalPrinter = thermal,
                    autoEnhance = s.autoEnhance,
                    onIdCard = { editTemplatePath = null; nav.navigate(Routes.ID_CARD) },
                    onChangePrinter = { navigateTop(Routes.PRINT_HOME) },
                    onPrintUri = { uri, target ->
                        if (target != null) selected = target
                        openPrint(uri)
                    },
                )
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(s, appearance, themeMode, onGuide = { nav.navigate(Routes.GUIDE) })
            }
            composable(Routes.GUIDE) { GuideScreen() }
            composable(Routes.PRINT_DOC) {
                PrintScreen(selected, file, onPick = { file = it })
            }
            composable(Routes.ADD_PRINTER) {
                AddPrinterScreen(store, editing, details, found) { nav.popBackStack() }
            }
            composable(Routes.HISTORY) { HistoryScreen() }
            composable(Routes.DOCUMENT_PATTERN) { entry ->
                val path = entry.arguments?.getString("path")
                if (path != null) DocumentDetailScreen(
                    SavedScan(File(path), 0),
                    onPrint = { openPrint(it) },
                    onEditTemplate = { editTemplatePath = it.file.path; nav.navigate(Routes.ID_CARD) },
                    onEditScan = { editScanPath = it.file.path; nav.navigate(Routes.EDIT_SCAN) },
                    onAnnotate = { s, page ->
                        annotatePath = s.file.path
                        annotatePage = page
                        nav.navigate(Routes.ANNOTATE)
                    },
                ) else LaunchedEffect(Unit) { nav.popBackStack() }
            }
            composable(Routes.ANNOTATE) {
                val path = annotatePath
                if (path != null) AnnotateScreen(
                    SavedScan(File(path), 0),
                    annotatePage,
                    onSaved = { annotatePath = null; nav.popBackStack() },
                ) else LaunchedEffect(Unit) { nav.popBackStack() }
            }
            composable(Routes.ID_CARD) {
                IdCardScreen(
                    onPrint = { uri ->
                        file = uri
                        nav.navigate(Routes.PRINT_DOC) { popUpTo(Routes.ID_CARD) { inclusive = true } }
                    },
                    editOf = editTemplate,
                    onEdited = { editTemplatePath = null; nav.popBackStack() },
                    autoEnhance = s.autoEnhance,
                )
            }
            composable(Routes.EDIT_SCAN) {
                val path = editScanPath
                if (path != null) EditScanScreen(
                    SavedScan(File(path), 0),
                    onSaved = { editScanPath = null; nav.popBackStack() },
                ) else LaunchedEffect(Unit) { nav.popBackStack() }
            }
            composable(Routes.ESCL_SCAN) {
                val p = selected
                if (p != null) EsclScanScreen(
                    p,
                    onScanned = { uri ->
                        file = uri
                        nav.navigate(Routes.PRINT_DOC) { popUpTo(Routes.ESCL_SCAN) { inclusive = true } }
                    },
                ) else LaunchedEffect(Unit) { nav.popBackStack() }
            }
        }
    }

    if (pendingShared.isNotEmpty()) {
        val urisToHandle = pendingShared
        fun saveShared(thenEdit: Boolean) {
            pendingShared = emptyList()
            importBusy = urisToHandle.size
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        val scanStore = ScanStore(ctx)
                        val allImages = urisToHandle.all { ctx.contentResolver.getType(it)?.startsWith("image/") == true }
                        when {
                            allImages -> scanStore.saveImagesAsPdf(urisToHandle, autoEnhance = s.autoEnhance)
                            urisToHandle.size == 1 -> scanStore.importPdfUri(urisToHandle.first(), autoClean = s.autoEnhance)
                            else -> {
                                val inputs = urisToHandle.mapIndexed { idx, u ->
                                    val tmp = File(ctx.cacheDir, "shared-in-${System.currentTimeMillis()}-$idx.pdf")
                                    ctx.contentResolver.openInputStream(u)?.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                                        ?: error("Cannot read shared file")
                                    tmp
                                }
                                val merged = File(ctx.cacheDir, "shared-merged-${System.currentTimeMillis()}.pdf")
                                try {
                                    PdfTools.merge(inputs, merged)
                                    scanStore.importPdf(merged, "Shared " + java.text.SimpleDateFormat("yyyy-MM-dd HH.mm", java.util.Locale.US).format(java.util.Date()), autoClean = s.autoEnhance)
                                } finally {
                                    inputs.forEach { it.delete() }
                                    merged.delete()
                                }
                            }
                        }
                    }
                }
                importBusy = 0
                res.onSuccess { saved ->
                    if (thenEdit) {
                        editScanPath = saved.file.path
                        nav.navigate(Routes.EDIT_SCAN)
                    } else {
                        nav.navigate(documentRoute(saved.file.path))
                    }
                }.onFailure {
                    Toast.makeText(ctx, ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName), Toast.LENGTH_LONG).show()
                }
            }
        }
        val canSaveAsScan = urisToHandle.all { u ->
            val mime = ctx.contentResolver.getType(u).orEmpty()
            mime.startsWith("image/") || mime == "application/pdf"
        }
        AlertDialog(
            onDismissRequest = { pendingShared = emptyList() },
            title = { Text(stringResource(R.string.share_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(pluralStringResource(R.plurals.share_dialog_count, urisToHandle.size, urisToHandle.size), style = MaterialTheme.typography.bodyMedium)
                    if (canSaveAsScan) {
                        Button(onClick = { saveShared(thenEdit = false) }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.share_save_open))
                        }
                        OutlinedButton(onClick = { saveShared(thenEdit = true) }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.share_save_edit))
                        }
                    }
                    OutlinedButton(onClick = {
                        pendingShared = emptyList()
                        if (urisToHandle.size == 1) {
                            openPrint(urisToHandle.first())
                        } else {
                            importBusy = urisToHandle.size
                            scope.launch {
                                val outUri = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val dir = File(ctx.cacheDir, "scans").apply { mkdirs() }
                                        val outPdf = File(dir, "shared-print-${System.currentTimeMillis()}.pdf")
                                        val allImages = urisToHandle.all { ctx.contentResolver.getType(it)?.startsWith("image/") == true }
                                        if (allImages) {
                                            ImagePdf.write(ctx, urisToHandle, outPdf, autoEnhance = s.autoEnhance)
                                        } else {
                                            val inputs = urisToHandle.mapIndexed { idx, u ->
                                                val tmp = File(ctx.cacheDir, "sp-$idx-${System.currentTimeMillis()}.pdf")
                                                ctx.contentResolver.openInputStream(u)?.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                                                    ?: error("Cannot read file")
                                                tmp
                                            }
                                            try { PdfTools.merge(inputs, outPdf) } finally { inputs.forEach { it.delete() } }
                                        }
                                        androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.exports", outPdf)
                                    }
                                }
                                importBusy = 0
                                outUri.onSuccess { openPrint(it) }
                                    .onFailure { Toast.makeText(ctx, ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName), Toast.LENGTH_LONG).show() }
                            }
                        }
                    }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.print_action))
                    }
                    val thermalSharePrinter = printers.firstOrNull {
                        it.endpoint.forcedLanguage == app.uprint.core.PageLanguage.ESC_POS_58 ||
                            it.endpoint.forcedLanguage == app.uprint.core.PageLanguage.ESC_POS_80
                    }
                    if (thermalSharePrinter != null && urisToHandle.size == 1) {
                        OutlinedButton(onClick = {
                            pendingShared = emptyList()
                            val u = urisToHandle.first()
                            val mime = ctx.contentResolver.getType(u).orEmpty()
                            if (mime.startsWith("image/")) {
                                importBusy = 1
                                scope.launch {
                                    val cleaned = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val dir = File(ctx.cacheDir, "scans").apply { mkdirs() }
                                            val outPdf = File(dir, "thermal-share-${System.currentTimeMillis()}.pdf")
                                            ImagePdf.write(ctx, listOf(u), outPdf, autoEnhance = true)
                                            androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.exports", outPdf)
                                        }
                                    }
                                    importBusy = 0
                                    cleaned.onSuccess { uri ->
                                        selected = thermalSharePrinter
                                        openPrint(uri)
                                    }.onFailure {
                                        Toast.makeText(ctx, ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName), Toast.LENGTH_LONG).show()
                                    }
                                }
                            } else {
                                selected = thermalSharePrinter
                                openPrint(u)
                            }
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.share_print_thermal, thermalSharePrinter.endpoint.name))
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { pendingShared = emptyList() }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (importBusy > 0) AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.processing)) },
        text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                AnimatedScanCard(Modifier.size(56.dp, 74.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(pluralStringResource(R.plurals.photos_pdf_working, importBusy, importBusy))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {},
    )

    confirmRemove?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text(stringResource(R.string.remove_confirm_title)) },
            text = { Text(stringResource(R.string.remove_confirm_body, p.endpoint.name)) },
            confirmButton = {
                TextButton(onClick = { confirmRemove = null; scope.launch { store.remove(p.endpoint.id) } }) {
                    Text(stringResource(R.string.remove))
                }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppTopBar(route: String?, editingPrinter: Boolean, documentTitle: String?, onBack: () -> Unit, onSettings: () -> Unit, onGuide: () -> Unit) {
    val titleRes = when (route) {
        Routes.SCAN -> R.string.app_name
        Routes.FILES -> R.string.my_scans
        Routes.PRINT_HOME, Routes.PRINT_DOC -> R.string.print_title
        Routes.TOOLS -> R.string.tab_tools
        Routes.SETTINGS -> R.string.settings
        Routes.ADD_PRINTER -> if (editingPrinter) R.string.edit_printer else R.string.add_printer
        Routes.HISTORY -> R.string.history
        Routes.ID_CARD -> R.string.id_card_title
        Routes.EDIT_SCAN -> R.string.edit_title
        Routes.ESCL_SCAN -> R.string.escl_title
        Routes.ANNOTATE -> R.string.annotate_title
        Routes.DOCUMENT_PATTERN -> R.string.document_detail
        Routes.GUIDE -> R.string.guide_title
        Routes.COUNTER -> R.string.counter_mode_title
        else -> R.string.app_name
    }
    val baseTitle = stringResource(titleRes)
    val guideTitle = stringResource(R.string.guide_title)
    val title = if (route == Routes.DOCUMENT_PATTERN && documentTitle != null) documentTitle else baseTitle
    val isTop = route == null || route in topLevelRoutes
    Column {
        TopAppBar(
            title = {
                Text(
                    title,
                    style = if (route == Routes.SCAN) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            navigationIcon = {
                if (!isTop) IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                }
            },
            actions = {
                if (route == Routes.SCAN) {
                    IconButton(onClick = onGuide) {
                        Icon(
                            painterResource(R.drawable.ic_help),
                            contentDescription = guideTitle,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Filled.Settings, stringResource(R.string.settings), Modifier.size(22.dp))
                    }
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.background,
                scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                titleContentColor = MaterialTheme.colorScheme.onBackground,
            ),
        )
        if (route != Routes.SCAN) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
private fun AppBottomBar(currentRoute: String?, onSelect: (String) -> Unit, onScan: () -> Unit) {
    val tap = rememberHapticTap()
    Box(Modifier.fillMaxWidth()) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 0.dp) {
                AppTabItem(appTabs[0], currentRoute) { tap(); onSelect(it) }
                AppTabItem(appTabs[1], currentRoute) { tap(); onSelect(it) }
                Spacer(Modifier.weight(1f))
                AppTabItem(appTabs[2], currentRoute) { tap(); onSelect(it) }
                AppTabItem(appTabs[3], currentRoute) { tap(); onSelect(it) }
            }
        }
        // Centred scan action overlapping the bar.
        FloatingActionButton(
            onClick = { tap(); onScan() },
            modifier = Modifier.align(Alignment.TopCenter).offset(y = (-18).dp),
            shape = CircleShape,
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ) {
            Icon(painterResource(R.drawable.ic_scan), stringResource(R.string.quick_scan_title), Modifier.size(26.dp))
        }
    }
}

@Composable
private fun RowScope.AppTabItem(tab: AppTab, currentRoute: String?, onSelect: (String) -> Unit) {
    NavigationBarItem(
        selected = currentRoute == tab.route,
        onClick = { onSelect(tab.route) },
        icon = { Icon(painterResource(tab.icon), null, Modifier.size(22.dp)) },
        label = { Text(stringResource(tab.label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        alwaysShowLabel = true,
        colors = NavigationBarItemDefaults.colors(
            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
            selectedTextColor = MaterialTheme.colorScheme.primary,
            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    )
}

@Composable
private fun Onboarding(onDone: (Consent) -> Unit) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) { Icon(painterResource(R.drawable.ic_scan), null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer) }
            Text(stringResource(R.string.ob_title), style = MaterialTheme.typography.headlineMedium)
            Text(
                stringResource(R.string.ob_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Card(Modifier.fillMaxWidth(), border = hairlineBorder()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                OnboardingStep("1", R.string.ob_step1)
                OnboardingStep("2", R.string.ob_step2)
                OnboardingStep("3", R.string.ob_step3)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Lock, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Text(
                stringResource(R.string.ob_privacy_short),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Card(Modifier.fillMaxWidth(), border = hairlineBorder()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.ob_data_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.ob_data_body), style = MaterialTheme.typography.bodySmall)
                // Equal-weight buttons: declining must be as easy as allowing.
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { onDone(Consent.DENIED) }, Modifier.weight(1f)) { Text(stringResource(R.string.ob_deny)) }
                    Button(onClick = { onDone(Consent.GRANTED) }, Modifier.weight(1f)) { Text(stringResource(R.string.ob_allow)) }
                }
            }
        }
    }
}

@Composable
private fun OnboardingStep(number: String, textRes: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(26.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) { Text(number, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimary) }
        Text(stringResource(textRes), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}
