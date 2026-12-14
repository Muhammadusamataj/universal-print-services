package app.uprint.android

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun HistoryScreen() {
    val ctx = LocalContext.current
    val history = remember { PrintHistory(ctx) }
    val entries by history.flow.collectAsState(initial = emptyList())
    val journal = remember { PrintJobJournal(ctx) }
    val jobs by journal.flow.collectAsState(initial = emptyList())
    val unconfirmed = jobs.filter { it.state == JournalEntry.State.UNKNOWN || it.state == JournalEntry.State.RUNNING }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.history_note),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            if (entries.isNotEmpty()) TextButton(onClick = { scope.launch { history.clear() } }) {
                Text(stringResource(R.string.history_clear))
            }
        }
        if (unconfirmed.isNotEmpty()) Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.journal_warning_title), style = MaterialTheme.typography.titleSmall)
                unconfirmed.take(3).forEach { e ->
                    Text(
                        stringResource(R.string.journal_warning_body, e.document, e.printerName),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                TextButton(onClick = { scope.launch { journal.acknowledgeUnknown() } }) {
                    Text(stringResource(R.string.journal_dismiss))
                }
            }
        }
        if (entries.isEmpty()) EmptyState(
            R.drawable.ic_print,
            stringResource(R.string.history_empty),
            stringResource(R.string.history_note),
        )
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(entries) { e ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                e.document,
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                stringResource(if (e.success) R.string.history_ok else R.string.history_fail),
                                color = if (e.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        Text(
                            "${e.printerName} • " + DateUtils.getRelativeTimeSpanString(e.time),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            if (e.pages > 0) stringResource(R.string.history_pages, e.pages, e.copies)
                            else stringResource(R.string.history_all_pages, e.copies),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (e.source == "system") Text(stringResource(R.string.source_system), style = MaterialTheme.typography.bodySmall)
                        if (!e.success) Text(e.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}
