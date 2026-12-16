package app.uprint.android

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

/** Scan-first home: the three ways to get a document in, then the newest scans. */
@Composable
fun ScanHomeScreen(
    esclAvailable: Boolean,
    onScanDocument: () -> Unit,
    onScanIdCard: () -> Unit,
    onImport: () -> Unit,
    onEsclScan: () -> Unit,
    onOpenScan: (SavedScan) -> Unit,
    onViewAll: () -> Unit,
    vm: ScanHomeViewModel = viewModel(),
) {
    val recent by vm.recent.collectAsState()
    LaunchedEffect(Unit) { vm.refresh() }
    val list = recent

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(
                Modifier.fillMaxWidth().clickable(onClick = onScanDocument),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
                Row(
                    Modifier.padding(20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_scan), null, Modifier.size(40.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(R.string.quick_scan_title), style = MaterialTheme.typography.titleLarge)
                        Text(stringResource(R.string.quick_scan_subtitle), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                QuickActionCard(
                    R.drawable.ic_id_card,
                    stringResource(R.string.quick_id_title),
                    stringResource(R.string.quick_id_subtitle),
                    Modifier.weight(1f),
                    onScanIdCard,
                )
                QuickActionCard(
                    R.drawable.ic_import,
                    stringResource(R.string.quick_import_title),
                    stringResource(R.string.quick_import_subtitle),
                    Modifier.weight(1f),
                    onImport,
                )
            }
        }
        if (esclAvailable) item {
            QuickActionCard(
                R.drawable.ic_printer,
                stringResource(R.string.tile_escl_scan),
                stringResource(R.string.scan_from_printer_sub),
                Modifier.fillMaxWidth(),
                onEsclScan,
            )
        }
        item { SectionHeader(stringResource(R.string.recent_scans), stringResource(R.string.view_all), onViewAll) }
        when {
            list == null -> item { RecentSkeleton() }
            list.isEmpty() -> item {
                EmptyState(
                    R.drawable.ic_folder,
                    stringResource(R.string.no_scans_short),
                    stringResource(R.string.no_scans_hint),
                    action = stringResource(R.string.quick_scan_title),
                    onAction = onScanDocument,
                )
            }
            else -> items(list, key = { it.file.path }) { scan -> RecentScanRow(scan) { onOpenScan(scan) } }
        }
    }
}

@Composable
private fun QuickActionCard(icon: Int, title: String, subtitle: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Card(modifier.heightIn(min = 118.dp).clickable(onClick = onClick), border = hairlineBorder()) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(icon), null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RecentScanRow(scan: SavedScan, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), border = hairlineBorder()) {
        Row(
            Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Thumb(scan, Modifier.size(44.dp, 58.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(scan.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    pluralStringResource(R.plurals.scan_pages, scan.pages, scan.pages) + " • " +
                        DateUtils.getRelativeTimeSpanString(scan.file.lastModified()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                painterResource(R.drawable.ic_print),
                null,
                Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun RecentSkeleton() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(3) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SkeletonBox(Modifier.size(44.dp, 58.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SkeletonBox(Modifier.fillMaxWidth(0.6f).height(14.dp))
                    SkeletonBox(Modifier.fillMaxWidth(0.4f).height(10.dp))
                }
            }
        }
    }
}
