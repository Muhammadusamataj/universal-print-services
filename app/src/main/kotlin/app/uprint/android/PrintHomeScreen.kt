package app.uprint.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import app.uprint.core.TransportKind

/**
 * Print tab: the selected printer and the one main print action, the saved printer list,
 * printers discovered on the Wi-Fi, and the Android Print Service shortcut.
 */
@Composable
fun PrintHomeScreen(
    printers: List<SavedPrinter>,
    selected: SavedPrinter?,
    defaultId: String?,
    found: List<Found>,
    quickBusy: String?,
    serviceOn: Boolean,
    pendingFile: Boolean,
    onSelect: (SavedPrinter) -> Unit,
    onToggleDefault: (SavedPrinter) -> Unit,
    onEdit: (SavedPrinter) -> Unit,
    onRemove: (SavedPrinter) -> Unit,
    onAddPrinter: () -> Unit,
    onQuickAdd: (Found) -> Unit,
    onAddAll: (List<Found>) -> Unit,
    onPrintNew: () -> Unit,
    onContinuePrint: () -> Unit,
    onDiscardFile: () -> Unit,
    onEnableService: () -> Unit,
    onDismissService: () -> Unit,
    vm: PrintHomeViewModel = viewModel(),
) {
    val statuses by vm.statuses.collectAsState()
    LaunchedEffect(selected?.endpoint?.id, selected?.endpoint?.ippUri) { selected?.let { vm.refresh(it) } }
    val newFound = found.onePerPrinter().filter { f -> printers.none { it.endpoint.host == f.host } }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(
                Modifier.fillMaxWidth().clickable { if (selected == null) onAddPrinter() else onPrintNew() },
                colors = if (selected != null) CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) else CardDefaults.cardColors(),
                border = if (selected != null) null else hairlineBorder(),
            ) {
                Row(
                    Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_print), null, Modifier.size(40.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.print_a_document), style = MaterialTheme.typography.titleLarge)
                        Text(
                            if (selected != null) stringResource(R.string.prints_on, selected.endpoint.name)
                            else stringResource(R.string.add_printer_first_short),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        if (pendingFile) item {
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(painterResource(R.drawable.ic_import), null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.ready_to_print), style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(R.string.print_a_document_sub), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        TextButton(onClick = onDiscardFile) { Text(stringResource(R.string.discard_file)) }
                        FilledTonalButton(onClick = onContinuePrint) { Text(stringResource(R.string.continue_printing)) }
                    }
                }
            }
        }
        if (!serviceOn) item {
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.service_title), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.service_body), style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        TextButton(onClick = onEnableService, contentPadding = PaddingValues(0.dp)) {
                            Text(stringResource(R.string.service_turn_on))
                        }
                        TextButton(onClick = onDismissService, contentPadding = PaddingValues(0.dp)) {
                            Text(stringResource(R.string.service_hide))
                        }
                    }
                }
            }
        }

        item { Text(stringResource(R.string.my_printers), style = MaterialTheme.typography.titleMedium) }
        if (printers.isEmpty()) item {
            Card(Modifier.fillMaxWidth(), border = hairlineBorder()) {
                Column(
                    Modifier.fillMaxWidth().padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_print), null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(stringResource(R.string.no_printer_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.no_printer_body), style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = onAddPrinter) { Text(stringResource(R.string.add_printer)) }
                }
            }
        }
        items(printers, key = { it.endpoint.id }) { p ->
            val isSel = selected?.endpoint?.id == p.endpoint.id
            val isDefault = p.endpoint.id == defaultId
            Card(
                Modifier.fillMaxWidth().clickable { onSelect(p) },
                colors = if (isSel) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                else CardDefaults.cardColors(),
                border = hairlineBorder(),
            ) {
                Row(
                    Modifier.padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (isSel) rememberVectorPainter(Icons.Filled.CheckCircle) else painterResource(R.drawable.ic_print),
                        null,
                        Modifier.size(28.dp),
                        tint = if (isSel) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                    )
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(p.endpoint.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val how = stringResource(
                            when (p.endpoint.transportOrder.firstOrNull()) {
                                TransportKind.USB -> R.string.conn_usb
                                TransportKind.BLUETOOTH -> R.string.conn_bt
                                else -> R.string.conn_wifi
                            },
                        )
                        Text(
                            listOfNotNull(how, statuses[p.endpoint.id]).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (isSel || isDefault) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (isSel) StatusBadge(stringResource(R.string.printer_selected), BadgeTone.GREEN)
                            if (isDefault) StatusBadge(stringResource(R.string.default_label), BadgeTone.BLUE)
                        }
                    }
                    IconButton(onClick = { onToggleDefault(p) }) {
                        Icon(
                            Icons.Filled.Star,
                            stringResource(if (isDefault) R.string.default_label else R.string.set_default),
                            tint = if (isDefault) MaterialTheme.colorScheme.primary else LocalContentColor.current.copy(alpha = 0.35f),
                        )
                    }
                    IconButton(onClick = { onEdit(p) }) { Icon(Icons.Filled.Edit, stringResource(R.string.edit)) }
                    IconButton(onClick = { onRemove(p) }) { Icon(Icons.Filled.Delete, stringResource(R.string.remove)) }
                }
            }
        }

        if (found.isEmpty() || newFound.isNotEmpty()) item {
            Text(stringResource(R.string.found_on_network), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
        }
        if (found.isEmpty()) item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.searching), style = MaterialTheme.typography.bodySmall)
            }
        }
        if (newFound.size >= 2) item {
            OutlinedButton(enabled = quickBusy == null, modifier = Modifier.fillMaxWidth(), onClick = { onAddAll(newFound) }) {
                Text(if (quickBusy != null) stringResource(R.string.setting_up) else stringResource(R.string.add_all, newFound.size))
            }
        }
        items(newFound, key = { it.host }) { f ->
            OutlinedCard(Modifier.fillMaxWidth().clickable(enabled = quickBusy == null) { onQuickAdd(f) }) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(f.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            stringResource(if (quickBusy == f.host) R.string.setting_up else R.string.tap_to_add),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (quickBusy == f.host) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Text(stringResource(R.string.add_action), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        item {
            OutlinedButton(onClick = onAddPrinter, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.add_printer))
            }
        }
    }
}
