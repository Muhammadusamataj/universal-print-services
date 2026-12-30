package app.uprint.android

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

/** Apple-inspired scan-first home: compact search, tactile quick actions, dual status pills and recent scans above the fold. */
@Composable
fun ScanHomeScreen(
    selectedPrinter: SavedPrinter?,
    esclAvailable: Boolean,
    onScanDocument: () -> Unit,
    onScanIdCard: () -> Unit,
    onImport: () -> Unit,
    onQuickPrint: () -> Unit,
    onEsclScan: () -> Unit,
    onOpenScan: (SavedScan) -> Unit,
    onPrintScan: (SavedScan) -> Unit,
    onViewAll: () -> Unit,
    onSearch: () -> Unit,
    onOpenCounter: () -> Unit = {},
    vm: ScanHomeViewModel = viewModel(),
    printerVm: PrintHomeViewModel = viewModel(),
) {
    val ctx = LocalContext.current
    val store = remember { ScanStore(ctx) }
    val recent by vm.recent.collectAsState()
    val ocr by vm.ocr.collectAsState()
    val statuses by printerVm.statuses.collectAsState()
    LaunchedEffect(Unit) { vm.refresh() }
    LaunchedEffect(selectedPrinter?.endpoint?.id) { selectedPrinter?.let { printerVm.refresh(it) } }
    var grid by rememberSaveable { mutableStateOf(false) }
    val list = recent
    val items = list.orEmpty()
    val tap = rememberHapticTap()

    LazyVerticalGrid(
        columns = GridCells.Fixed(if (grid) 2 else 1),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) { SearchPill(onSearch) }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QuickTile(R.drawable.ic_scan, stringResource(R.string.tile_scan), true, Modifier.weight(1f), onScanDocument)
                QuickTile(R.drawable.ic_id_card, stringResource(R.string.quick_id_title), false, Modifier.weight(1f), onScanIdCard)
                QuickTile(R.drawable.ic_import, stringResource(R.string.quick_import_title), false, Modifier.weight(1f), onImport)
                QuickTile(R.drawable.ic_print, stringResource(R.string.tab_print), false, Modifier.weight(1f), onQuickPrint)
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrinterStatusPill(
                    printer = selectedPrinter,
                    status = statuses[selectedPrinter?.endpoint?.id],
                    modifier = Modifier.weight(1.45f),
                    onClick = onQuickPrint,
                )
                CounterModePill(
                    modifier = Modifier.weight(1f),
                    onClick = onOpenCounter,
                )
            }
        }
        if (esclAvailable) item(span = { GridItemSpan(maxLineSpan) }) {
            TextButton(onClick = { tap(); onEsclScan() }) { Text(stringResource(R.string.tile_escl_scan)) }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(
                Modifier.fillMaxWidth().padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.recent_scans),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { tap(); grid = !grid }) {
                    if (grid) Icon(Icons.AutoMirrored.Filled.List, stringResource(R.string.view_list), Modifier.size(20.dp))
                    else Icon(painterResource(R.drawable.ic_grid), stringResource(R.string.view_grid), Modifier.size(19.dp))
                }
                TextButton(onClick = { tap(); onViewAll() }) { Text(stringResource(R.string.view_all)) }
            }
        }
        when {
            list == null -> item(span = { GridItemSpan(maxLineSpan) }) { RecentSkeleton() }
            items.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
                EmptyState(
                    R.drawable.ic_folder,
                    stringResource(R.string.no_scans_short),
                    stringResource(R.string.no_scans_hint),
                    action = stringResource(R.string.quick_scan_title),
                    onAction = onScanDocument,
                )
            }
            else -> gridItems(items, key = { it.file.path }) { scan ->
                val hasOcr = scan.file.name in ocr
                val onShare: () -> Unit = { runCatching { ctx.startActivity(store.shareIntent(scan)) }; Unit }
                if (grid) ScanGridCard(scan, hasOcr) { onOpenScan(scan) }
                else ScanRow(scan, hasOcr, { onOpenScan(scan) }, { onPrintScan(scan) }, onShare)
            }
        }
    }
}

@Composable
private fun SearchPill(onSearch: () -> Unit) {
    Surface(
        Modifier.fillMaxWidth().height(44.dp).appleClickable(onClick = onSearch),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Filled.Search, null, Modifier.size(19.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                stringResource(R.string.search_scans),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(painterResource(R.drawable.ic_filter), null, Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun QuickTile(icon: Int, label: String, primary: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        modifier.height(84.dp).appleClickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = if (primary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        contentColor = if (primary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        border = if (primary) null else hairlineBorder(),
        shadowElevation = if (primary) 3.dp else 0.dp,
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(painterResource(icon), null, Modifier.size(24.dp))
            Spacer(Modifier.height(7.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                textAlign = TextAlign.Center,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PrinterStatusPill(printer: SavedPrinter?, status: String?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val idle = stringResource(R.string.printer_state_idle)
    val processing = stringResource(R.string.printer_state_processing)
    val dot = when {
        printer == null || status == null -> MaterialTheme.colorScheme.outline
        status == idle -> MaterialTheme.colorScheme.tertiary
        status == processing -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.error
    }
    Surface(
        modifier.height(44.dp).appleClickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = hairlineBorder(),
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
            Text(
                printer?.endpoint?.name ?: stringResource(R.string.no_printer_title),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.outline,
            )
        }
    }
}

@Composable
private fun CounterModePill(modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        modifier.height(44.dp).appleClickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = hairlineBorder(),
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                painterResource(R.drawable.ic_print),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                stringResource(R.string.counter_pill_short),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.outline,
            )
        }
    }
}

@Composable
private fun ScanRow(scan: SavedScan, hasOcr: Boolean, onOpen: () -> Unit, onPrint: () -> Unit, onShare: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val tap = rememberHapticTap()
    Surface(
        Modifier.fillMaxWidth().appleClickable(onClick = onOpen),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = hairlineBorder(),
    ) {
        Row(
            Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(46.dp, 62.dp)
                    .shadow(2.dp, RoundedCornerShape(6.dp), clip = false)
                    .clip(RoundedCornerShape(6.dp))
                    .border(hairlineBorder(), RoundedCornerShape(6.dp)),
            ) {
                Thumb(scan, Modifier.fillMaxSize())
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(scan.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    pluralStringResource(R.plurals.scan_pages, scan.pages, scan.pages) + " · " + sizeLabel(scan.sizeBytes) + " · " +
                        DateUtils.getRelativeTimeSpanString(scan.file.lastModified()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (hasOcr) StatusBadge("OCR", BadgeTone.BLUE)
            }
            Box {
                IconButton(onClick = { tap(); menu = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.more_options)) }
                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.open_document)) }, onClick = { menu = false; onOpen() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.print_action)) }, onClick = { menu = false; onPrint() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.share)) }, onClick = { menu = false; onShare() })
                }
            }
        }
    }
}

@Composable
private fun ScanGridCard(scan: SavedScan, hasOcr: Boolean, onOpen: () -> Unit) {
    Surface(
        Modifier.fillMaxWidth().appleClickable(onClick = onOpen),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = hairlineBorder(),
    ) {
        Column {
            Thumb(scan, Modifier.fillMaxWidth().aspectRatio(0.72f))
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(scan.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    pluralStringResource(R.plurals.scan_pages, scan.pages, scan.pages) + " · " + sizeLabel(scan.sizeBytes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
                if (hasOcr) StatusBadge("OCR", BadgeTone.BLUE)
            }
        }
    }
}

@Composable
private fun RecentSkeleton() {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        repeat(3) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                SkeletonBox(Modifier.size(46.dp, 62.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SkeletonBox(Modifier.fillMaxWidth(0.6f).height(14.dp))
                    SkeletonBox(Modifier.fillMaxWidth(0.4f).height(10.dp))
                }
            }
        }
    }
}
