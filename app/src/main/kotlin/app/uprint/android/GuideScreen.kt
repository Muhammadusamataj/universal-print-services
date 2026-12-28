package app.uprint.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/**
 * In-app guide: short, practical explanations of scanning, fixing wrong edges after saving,
 * when to use Magic Color / Faded ink / AI 4x, automatic print clean-up and the main tools.
 */
@Composable
fun GuideScreen() {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.guide_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        GuideCard(R.string.guide_scan_title, R.string.guide_scan_body)
        GuideCard(R.string.guide_edit_title, R.string.guide_edit_body, highlighted = true)
        GuideCard(R.string.guide_magic_title, R.string.guide_magic_body, highlighted = true)
        GuideCard(R.string.guide_faded_title, R.string.guide_faded_body, highlighted = true)
        GuideCard(R.string.guide_print_title, R.string.guide_print_body)
        GuideCard(R.string.guide_idcard_title, R.string.guide_idcard_body)
        GuideCard(R.string.guide_organize_title, R.string.guide_organize_body)
        GuideCard(R.string.guide_ocr_title, R.string.guide_ocr_body)
        GuideCard(R.string.guide_markup_title, R.string.guide_markup_body)
        GuideCard(R.string.guide_printer_title, R.string.guide_printer_body)
        GuideCard(R.string.guide_backup_title, R.string.guide_backup_body)
        GuideCard(R.string.guide_bridge_title, R.string.guide_bridge_body, highlighted = true)
        GuideCard(R.string.guide_counter_title, R.string.guide_counter_body)
        GuideCard(R.string.guide_v21_tools_title, R.string.guide_v21_tools_body)
        GuideCard(R.string.guide_settings_title, R.string.guide_settings_body)
        GuideCard(R.string.guide_tips_title, R.string.guide_tips_body)
        Card(Modifier.fillMaxWidth(), border = hairlineBorder()) {
            Text(
                stringResource(R.string.guide_tip),
                Modifier.padding(14.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun GuideCard(title: Int, body: Int, highlighted: Boolean = false) {
    val colors = if (highlighted) {
        CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    } else {
        CardDefaults.cardColors()
    }
    Card(Modifier.fillMaxWidth(), border = hairlineBorder(), colors = colors) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(title),
                style = MaterialTheme.typography.titleMedium,
                color = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                stringResource(body),
                style = MaterialTheme.typography.bodySmall,
                color = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
