package app.uprint.android

import android.app.Activity
import android.app.KeyguardManager
import android.net.Uri
import android.os.Build
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Files tab: the scan library with search, sorting, grid/list, virtual folders and tags, and
 * multi-select for batch share / print / merge / move / delete.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun DocumentManagerScreen(
    onPrint: (Uri) -> Unit,
    onIdCard: () -> Unit,
    onOpenDocument: (SavedScan) -> Unit,
    vm: DocumentManagerViewModel = viewModel(),
    focusSearchTrigger: Int = 0,
) {
    val ctx = LocalContext.current
    val store = remember { ScanStore(ctx) }
    val scope = rememberCoroutineScope()
    val state by vm.state.collectAsState()
    val searchFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { vm.refresh() }
    LaunchedEffect(focusSearchTrigger) {
        if (focusSearchTrigger > 0) runCatching { searchFocus.requestFocus() }
    }

    var message by remember { mutableStateOf<String?>(null) }
    var messageError by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<SavedScan?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var tagging by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    var vaultOpen by remember { mutableStateOf(false) }
    var vaultUnlocked by remember { mutableStateOf(false) }
    var trashOpen by remember { mutableStateOf(false) }

    val unavailable = stringResource(R.string.scanner_unavailable)
    val scan = rememberDocumentScanner(
        onScanned = { vm.refresh(); message = null },
        onUnavailable = { message = unavailable + "\n(" + it + ")"; messageError = true },
    )
    val scanIdCard = rememberDocumentScanner(
        onScanned = { vm.refresh(); message = null; onIdCard() },
        onUnavailable = { message = unavailable + "\n(" + it + ")"; messageError = true },
        idCard = true,
    )
    val keyguard = remember { ctx.getSystemService(KeyguardManager::class.java) }
    val unlockVault = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) { vaultUnlocked = true; vaultOpen = true }
    }
    fun openVault() {
        if (vaultUnlocked) { vaultOpen = true; return }
        if (VaultAuth.ENABLED && Build.VERSION.SDK_INT >= 28 && VaultAuth.canUseAuthPrompt(ctx)) {
            VaultAuth.launch(
                ctx,
                scope,
                onUnlocked = { key -> vm.setVaultKey(key); vaultUnlocked = true; vaultOpen = true },
                onMessage = { message = it; messageError = true },
            )
            return
        }
        @Suppress("DEPRECATION")
        val intent = keyguard?.createConfirmDeviceCredentialIntent(
            ctx.getString(R.string.vault_title),
            ctx.getString(R.string.vault_unlock_body),
        )
        if (intent != null) unlockVault.launch(intent) else { vaultUnlocked = true; vaultOpen = true }
    }

    fun mergeSelected() {
        val list = vm.selectedScans()
        if (list.size < 2) return
        scope.launch {
            message = ctx.getString(R.string.processing); messageError = false
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val tmp = File(ctx.cacheDir, "exports").apply { mkdirs() }.resolve("merge-${System.currentTimeMillis()}.pdf")
                    PdfTools.merge(list.map { it.file }, tmp)
                    val merged = store.importPdf(tmp, "Merged " + SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(Date()))
                    tmp.delete()
                    merged
                }
            }
            vm.clearSelection()
            vm.refresh()
            result.onSuccess { message = ctx.getString(R.string.merge_done, it.name); messageError = false }
                .onFailure { message = ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName); messageError = true }
        }
    }

    fun printSelected() {
        val list = vm.selectedScans()
        if (list.isEmpty()) return
        scope.launch {
            val uri = withContext(Dispatchers.IO) {
                if (list.size == 1) store.uri(list.first())
                else {
                    val out = File(ctx.cacheDir, "scans").apply { mkdirs() }.resolve("batch-${System.currentTimeMillis()}.pdf")
                    PdfTools.merge(list.map { it.file }, out)
                    FileProvider.getUriForFile(ctx, "${ctx.packageName}.exports", out)
                }
            }
            vm.clearSelection()
            onPrint(uri)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.query,
                onValueChange = vm::setQuery,
                modifier = Modifier.fillMaxWidth().focusRequester(searchFocus),
                placeholder = { Text(stringResource(R.string.search_scans)) },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = {
                    if (state.query.isNotEmpty()) IconButton(onClick = { vm.setQuery("") }) {
                        Icon(Icons.Filled.Close, stringResource(R.string.cancel))
                    }
                },
                singleLine = true,
                shape = MaterialTheme.shapes.extraLarge,
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(state.folder == null && state.tag == null, {
                        vm.setFolder(null); vm.setTag(null)
                    }, { Text(stringResource(R.string.all_filter)) })
                    state.folders.forEach { f ->
                        FilterChip(state.folder == f, { vm.setFolder(if (state.folder == f) null else f) }, { Text(f, maxLines = 1) })
                    }
                    state.tags.forEach { t ->
                        FilterChip(state.tag == t, { vm.setTag(if (state.tag == t) null else t) }, { Text("#$t", maxLines = 1) })
                    }
                }
                Box {
                    TextButton(onClick = { sortMenu = true }) { Text(stringResource(sortLabel(state.sort))) }
                    DropdownMenu(sortMenu, onDismissRequest = { sortMenu = false }) {
                        ScanSort.entries.forEach { s ->
                            DropdownMenuItem(
                                text = { Text(stringResource(sortLabel(s))) },
                                onClick = { vm.setSort(s); sortMenu = false },
                                leadingIcon = { if (state.sort == s) Icon(Icons.Filled.Check, null) else Spacer(Modifier.width(24.dp)) },
                            )
                        }
                    }
                }
                IconButton(onClick = vm::toggleGrid) {
                    if (state.grid) Icon(Icons.AutoMirrored.Filled.List, stringResource(R.string.view_list))
                    else Icon(painterResource(R.drawable.ic_grid), stringResource(R.string.view_grid))
                }
                IconButton(onClick = { trashOpen = true }) { Icon(Icons.Filled.Delete, stringResource(R.string.trash_title)) }
                IconButton(onClick = { openVault() }) { Icon(Icons.Filled.Lock, stringResource(R.string.vault_title)) }
            }
            if (state.selecting) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = vm::clearSelection) { Icon(Icons.Filled.Close, stringResource(R.string.cancel)) }
                    Text(stringResource(R.string.selected_count, state.selection.size), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = vm::selectAll) { Text(stringResource(R.string.select_all)) }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = scan, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.tile_scan)) }
                    OutlinedButton(onClick = scanIdCard, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.tile_id_card)) }
                }
                Text(stringResource(R.string.scan_privacy), style = MaterialTheme.typography.bodySmall)
            }
            message?.let {
                Text(
                    it,
                    color = if (messageError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        HorizontalDivider()

        Box(Modifier.weight(1f)) {
            val scans = state.scans
            val visible = state.visible
            when {
                scans == null -> ListSkeleton()
                scans.isEmpty() -> EmptyState(
                    R.drawable.ic_folder,
                    stringResource(R.string.no_scans_short),
                    stringResource(R.string.no_scans),
                    action = stringResource(R.string.scan_new),
                    onAction = scan,
                )
                visible.isEmpty() -> EmptyState(R.drawable.ic_folder, stringResource(R.string.no_results), stringResource(R.string.no_results_hint))
                state.grid -> LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    gridItems(visible, key = { it.file.path }) { s ->
                        ScanGridCard(s, state.metaOf(s), state.hasOcr(s), state.isSelected(s), state.selecting,
                            onClick = { if (state.selecting) vm.toggleSelection(s) else onOpenDocument(s) },
                            onLong = { vm.startSelection(s) },
                            onMenu = { action -> runMenuAction(action, s, store, ctx, vm, onOpenDocument, onPrint, { renaming = s }, { moving = true }, { tagging = true }, { deleting = true }) })
                    }
                }
                else -> LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(visible, key = { it.file.path }) { s ->
                        ScanListCard(s, state.metaOf(s), state.hasOcr(s), state.isSelected(s), state.selecting,
                            onClick = { if (state.selecting) vm.toggleSelection(s) else onOpenDocument(s) },
                            onLong = { vm.startSelection(s) },
                            onMenu = { action -> runMenuAction(action, s, store, ctx, vm, onOpenDocument, onPrint, { renaming = s }, { moving = true }, { tagging = true }, { deleting = true }) })
                    }
                }
            }
        }

        if (state.selecting) {
            Surface(tonalElevation = 3.dp) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { runCatching { ctx.startActivity(store.shareIntent(vm.selectedScans())) } }) { Text(stringResource(R.string.share)) }
                    TextButton(onClick = { printSelected() }) { Text(stringResource(R.string.print_action)) }
                    TextButton(enabled = state.selection.size >= 2, onClick = { mergeSelected() }) { Text(stringResource(R.string.batch_merge)) }
                    TextButton(onClick = {
                        if (VaultKeyring.exists(File(ctx.filesDir, "vault")) && !vaultUnlocked && VaultAuth.ENABLED && Build.VERSION.SDK_INT >= 28 && VaultAuth.canUseAuthPrompt(ctx)) {
                            VaultAuth.launch(
                                ctx,
                                scope,
                                onUnlocked = { key ->
                                    vm.setVaultKey(key)
                                    vaultUnlocked = true
                                    vm.moveSelectedToVault { message = ctx.getString(R.string.vault_moved); messageError = false }
                                },
                                onMessage = { message = it; messageError = true },
                            )
                        } else {
                            vm.moveSelectedToVault { message = ctx.getString(R.string.vault_moved); messageError = false }
                        }
                    }) { Text(stringResource(R.string.vault_move)) }
                    TextButton(onClick = { moving = true }) { Text(stringResource(R.string.batch_move)) }
                    TextButton(onClick = { deleting = true }) {
                        Text(stringResource(R.string.batch_delete), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    if (trashOpen) ModalBottomSheet(
        onDismissRequest = { trashOpen = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        val entries = state.trash.orEmpty()
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.trash_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (entries.isNotEmpty()) TextButton(onClick = { vm.emptyTrash() }) {
                    Text(stringResource(R.string.trash_empty_action), color = MaterialTheme.colorScheme.error)
                }
            }
            Text(stringResource(R.string.trash_body), style = MaterialTheme.typography.bodySmall)
            if (entries.isEmpty()) Text(stringResource(R.string.trash_empty), style = MaterialTheme.typography.bodyMedium)
            entries.forEach { e ->
                Card(Modifier.fillMaxWidth(), border = hairlineBorder()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(e.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            sizeLabel(e.sizeBytes) + " • " + DateUtils.getRelativeTimeSpanString(e.deletedAt),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                vm.restoreTrashEntry(e) { message = ctx.getString(R.string.trash_restored); messageError = false }
                            }) { Text(stringResource(R.string.trash_restore)) }
                            TextButton(onClick = { vm.deleteTrashEntryForever(e) }) {
                                Text(stringResource(R.string.trash_delete_forever), color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }

    if (vaultOpen) ModalBottomSheet(
        onDismissRequest = { vaultOpen = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.vault_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                IconButton(onClick = { vaultOpen = false; vaultUnlocked = false; vm.lockVault() }) {
                    Icon(Icons.Filled.Lock, stringResource(R.string.vault_lock))
                }
            }
            Text(stringResource(R.string.vault_body), style = MaterialTheme.typography.bodySmall)
            val entries = state.vault.orEmpty()
            if (entries.isEmpty()) Text(stringResource(R.string.vault_empty), style = MaterialTheme.typography.bodyMedium)
            entries.forEach { e ->
                Card(Modifier.fillMaxWidth(), border = hairlineBorder()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(e.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            sizeLabel(e.size) + " • " + DateUtils.getRelativeTimeSpanString(e.created),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                vm.restoreVaultEntry(e) { message = ctx.getString(R.string.vault_restored); messageError = false }
                            }) { Text(stringResource(R.string.vault_restore)) }
                            TextButton(onClick = { vm.deleteVaultEntry(e) }) {
                                Text(stringResource(R.string.batch_delete), color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }

    renaming?.let { s ->
        var text by remember(s) { mutableStateOf(s.name) }
        var err by remember(s) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(R.string.rename)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        text, { text = it; err = false }, singleLine = true, isError = err,
                        supportingText = if (err) ({ Text(stringResource(R.string.rename_failed)) }) else null,
                    )
                    val ocr = state.ocr[s.file.name]
                    if (!ocr.isNullOrBlank()) TextButton(onClick = {
                        text = SmartNaming.suggestName(ocr, s.name)
                        err = false
                    }) { Text(stringResource(R.string.smart_name_action)) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.rename(s, text) { ok -> if (ok) renaming = null else err = true }
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text(stringResource(R.string.delete_scan_title)) },
        text = { Text(stringResource(R.string.delete_selected_body, state.selection.size)) },
        confirmButton = {
            TextButton(onClick = {
                deleting = false
                vm.deleteSelected { message = ctx.getString(R.string.trash_moved); messageError = false }
            }) {
                Text(stringResource(R.string.remove), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.cancel)) } },
    )
    if (moving) {
        var text by remember { mutableStateOf(state.folder ?: "") }
        AlertDialog(
            onDismissRequest = { moving = false },
            title = { Text(stringResource(R.string.move_to_folder)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        text, { text = it }, singleLine = true,
                        label = { Text(stringResource(R.string.new_folder)) },
                        supportingText = { Text(stringResource(R.string.subfolder_hint)) },
                    )
                    if (state.folders.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.folders.forEach { f -> FilterChip(text == f, { text = f }, { Text(f) }) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { moving = false; vm.moveSelected(text.trim().ifBlank { null }) }) { Text(stringResource(R.string.batch_move)) }
            },
            dismissButton = { TextButton(onClick = { moving = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (tagging) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { tagging = false },
            title = { Text(stringResource(R.string.add_tag)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(text, { text = it }, singleLine = true, label = { Text(stringResource(R.string.tag_label)) })
                    if (state.tags.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.tags.forEach { t -> FilterChip(text == t, { text = t }, { Text("#$t") }) }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = text.isNotBlank(), onClick = { tagging = false; vm.tagSelected(text.trim()) }) {
                    Text(stringResource(R.string.add_tag))
                }
            },
            dismissButton = { TextButton(onClick = { tagging = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private fun sortLabel(s: ScanSort): Int = when (s) {
    ScanSort.DATE -> R.string.sort_date
    ScanSort.NAME -> R.string.sort_name
    ScanSort.SIZE -> R.string.sort_size
}

private enum class ItemAction { OPEN, PRINT, SHARE, RENAME, MOVE, TAG, DELETE }

private fun runMenuAction(
    action: ItemAction,
    scan: SavedScan,
    store: ScanStore,
    ctx: android.content.Context,
    vm: DocumentManagerViewModel,
    onOpen: (SavedScan) -> Unit,
    onPrint: (Uri) -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onTag: () -> Unit,
    onDelete: () -> Unit,
) {
    when (action) {
        ItemAction.OPEN -> onOpen(scan)
        ItemAction.PRINT -> onPrint(store.uri(scan))
        ItemAction.SHARE -> runCatching { ctx.startActivity(store.shareIntent(scan)) }
        ItemAction.RENAME -> onRename()
        ItemAction.MOVE -> { vm.startSelection(scan); onMove() }
        ItemAction.TAG -> { vm.startSelection(scan); onTag() }
        ItemAction.DELETE -> { vm.startSelection(scan); onDelete() }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ScanListCard(
    s: SavedScan,
    meta: ScanMeta,
    hasOcr: Boolean,
    selected: Boolean,
    selecting: Boolean,
    onClick: () -> Unit,
    onLong: () -> Unit,
    onMenu: (ItemAction) -> Unit,
) {
    Card(
        Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLong),
        colors = if (selected) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else CardDefaults.cardColors(),
        border = hairlineBorder(),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (selecting) Checkbox(selected, onCheckedChange = null)
            Thumb(s, Modifier.size(48.dp, 64.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(s.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    pluralStringResource(R.plurals.scan_pages, s.pages, s.pages) + " • " + sizeLabel(s.sizeBytes) + " • " +
                        DateUtils.getRelativeTimeSpanString(s.file.lastModified()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val extra = listOfNotNull(
                    meta.folder,
                    meta.tags.joinToString(" ") { "#$it" }.takeIf { it.isNotEmpty() },
                ).joinToString(" • ")
                if (extra.isNotEmpty() || hasOcr) Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (extra.isNotEmpty()) Text(
                        extra,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (hasOcr) StatusBadge("OCR", BadgeTone.BLUE)
                }
            }
            if (!selecting) ItemMenu(onMenu)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ScanGridCard(
    s: SavedScan,
    meta: ScanMeta,
    hasOcr: Boolean,
    selected: Boolean,
    selecting: Boolean,
    onClick: () -> Unit,
    onLong: () -> Unit,
    onMenu: (ItemAction) -> Unit,
) {
    Card(
        Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLong),
        colors = if (selected) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else CardDefaults.cardColors(),
        border = hairlineBorder(),
    ) {
        Column {
            Box {
                Thumb(s, Modifier.fillMaxWidth().aspectRatio(0.72f))
                if (selecting) Checkbox(selected, onCheckedChange = null, modifier = Modifier.align(Alignment.TopStart))
                if (!selecting) Box(Modifier.align(Alignment.TopEnd)) { ItemMenu(onMenu) }
            }
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(s.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    pluralStringResource(R.plurals.scan_pages, s.pages, s.pages) + " • " + sizeLabel(s.sizeBytes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
                val extra = listOfNotNull(
                    meta.folder,
                    meta.tags.joinToString(" ") { "#$it" }.takeIf { it.isNotEmpty() },
                ).joinToString(" • ")
                if (extra.isNotEmpty() || hasOcr) Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (extra.isNotEmpty()) Text(
                        extra,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (hasOcr) StatusBadge("OCR", BadgeTone.BLUE)
                }
            }
        }
    }
}

@Composable
private fun ItemMenu(onMenu: (ItemAction) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.more_options)) }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            listOf(
                ItemAction.OPEN to R.string.open_document,
                ItemAction.PRINT to R.string.print_action,
                ItemAction.SHARE to R.string.share,
                ItemAction.RENAME to R.string.rename,
                ItemAction.MOVE to R.string.move_to_folder,
                ItemAction.TAG to R.string.add_tag,
                ItemAction.DELETE to R.string.remove,
            ).forEach { (action, label) ->
                DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = { open = false; onMenu(action) })
            }
        }
    }
}

@Composable
private fun ListSkeleton() {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        repeat(4) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                SkeletonBox(Modifier.size(48.dp, 64.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SkeletonBox(Modifier.fillMaxWidth(0.65f).height(14.dp))
                    SkeletonBox(Modifier.fillMaxWidth(0.45f).height(10.dp))
                }
            }
        }
    }
}

/** Small, locale-independent file size ("820 KB", "4.3 MB"). */
internal fun sizeLabel(bytes: Long): String = when {
    bytes >= 1_048_576 -> String.format(Locale.US, "%.1f MB", bytes / 1_048_576f)
    bytes >= 1024 -> String.format(Locale.US, "%d KB", bytes / 1024)
    else -> "$bytes B"
}
