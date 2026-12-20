package app.uprint.android

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun SettingsScreen(s: Settings, appearance: AppearanceStore, themeMode: ThemeMode) {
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

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.updates_title), style = MaterialTheme.typography.titleMedium)
        when {
            !BuildConfig.UPDATES_ENABLED -> Text(stringResource(R.string.updates_play), style = MaterialTheme.typography.bodySmall)
            !updater.enabled -> Text(stringResource(R.string.updates_not_configured), style = MaterialTheme.typography.bodySmall)
            else -> OutlinedButton(onClick = {
                scope.launch {
                    info = null
                    runCatching { updater.check(force = true) }
                        .onSuccess { u -> if (u == null) info = ctx.getString(R.string.up_to_date) else manualUpdate = u }
                        .onFailure { info = ctx.getString(R.string.update_failed, it.message) }
                }
            }) { Text(stringResource(R.string.check_updates)) }
        }
        ProSection()

        HorizontalDivider()
        DriveBackupSettings()

        if (BuildConfig.SUPPORT_ENABLED) { HorizontalDivider(); SupportSection() }

        HorizontalDivider()
        Text(stringResource(R.string.appearance_title), style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeMode.entries.forEach { mode ->
                FilterChip(themeMode == mode, { scope.launch { appearance.set(mode) } }, { Text(stringResource(themeLabel(mode))) })
            }
        }

        HorizontalDivider()
        Text(stringResource(R.string.language_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.language_body), style = MaterialTheme.typography.bodySmall)
        if (Build.VERSION.SDK_INT >= 33) OutlinedButton(onClick = {
            ctx.startActivity(Intent(android.provider.Settings.ACTION_APP_LOCALE_SETTINGS, Uri.parse("package:${ctx.packageName}")))
        }) { Text(stringResource(R.string.open_language)) }

        HorizontalDivider()
        Text(stringResource(R.string.about_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.about_body, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodySmall)

        HorizontalDivider()
        Text(stringResource(R.string.diagnostics_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.diagnostics_body), style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = {
            scope.launch {
                info = null
                val uri = withContext(Dispatchers.IO) {
                    runCatching {
                        val f = File(ctx.cacheDir, "exports").apply { mkdirs() }
                            .resolve("PrintScan-diagnostics-${System.currentTimeMillis()}.txt")
                        f.writeText(buildDiagnostics(ctx))
                        FileProvider.getUriForFile(ctx, "${ctx.packageName}.exports", f)
                    }.getOrNull()
                }
                if (uri == null) info = ctx.getString(R.string.diagnostics_failed)
                else ctx.startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                        null,
                    ),
                )
            }
        }) { Text(stringResource(R.string.export_diagnostics)) }

        HorizontalDivider()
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
        Text(
            stringResource(if (BuildConfig.ANALYTICS_URL.isBlank()) R.string.data_server_off else R.string.data_server_on),
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { scope.launch { exported = analytics.exportJson() } }) { Text(stringResource(R.string.data_view)) }
            OutlinedButton(onClick = { scope.launch { analytics.deleteAll(); info = ctx.getString(R.string.data_deleted) } }) {
                Text(stringResource(R.string.data_delete))
            }
        }

        info?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    }

    exported?.let { json ->
        AlertDialog(
            onDismissRequest = { exported = null },
            title = { Text(stringResource(R.string.data_export_title)) },
            text = {
                Text(
                    json.take(20_000),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val f = withContext(Dispatchers.IO) {
                            File(ctx.cacheDir, "exports").apply { mkdirs() }
                                .resolve("universal-print-my-data.json").apply { writeText(json) }
                        }
                        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.exports", f)
                        ctx.startActivity(
                            Intent.createChooser(
                                Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, uri)
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                                null,
                            ),
                        )
                    }
                }) { Text(stringResource(R.string.data_share)) }
            },
            dismissButton = { TextButton(onClick = { exported = null }) { Text(stringResource(R.string.ok)) } },
        )
    }
    manualUpdate?.let { UpdateDialog(it) { manualUpdate = null } }
}

/** GitHub build only: checks Releases at most twice a day and offers the newer APK. */
@Composable
fun GithubUpdatePrompt() {    val ctx = LocalContext.current
    val updater = remember { Updater(ctx) }
    var available by remember { mutableStateOf<UpdateInfo?>(null) }
    LaunchedEffect(Unit) {
        if (updater.enabled) available = runCatching { updater.check() }
            .onFailure { Updater.log("Update check failed", it) }
            .getOrNull()
    }
    available?.let { UpdateDialog(it) { available = null } }
}

@Composable
fun UpdateDialog(u: UpdateInfo, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val updater = remember { Updater(ctx) }
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Float?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (progress == null) onDismiss() },
        title = { Text(stringResource(R.string.update_title, u.version)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (u.notes.isNotBlank()) Text(u.notes, style = MaterialTheme.typography.bodySmall)
                progress?.let {
                    LinearProgressIndicator(progress = { it }, Modifier.fillMaxWidth())
                    Text(stringResource(R.string.update_downloading, (it * 100).toInt()))
                }
                message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = progress == null, onClick = {
                if (!updater.canInstall()) {
                    message = ctx.getString(R.string.update_permission)
                    updater.openInstallPermissionSettings()
                    return@TextButton
                }
                message = null; progress = 0f
                scope.launch {
                    runCatching { updater.download(u) { p -> scope.launch { progress = p.coerceIn(0f, 1f) } } }
                        .onSuccess { apk -> progress = null; updater.install(apk); onDismiss() }
                        .onFailure { progress = null; message = ctx.getString(R.string.update_failed, it.message) }
                }
            }) { Text(stringResource(R.string.update_now)) }
        },
        dismissButton = {
            TextButton(enabled = progress == null, onClick = onDismiss) { Text(stringResource(R.string.later)) }
        },
    )
}

private fun themeLabel(m: ThemeMode): Int = when (m) {
    ThemeMode.SYSTEM -> R.string.theme_system
    ThemeMode.LIGHT -> R.string.theme_light
    ThemeMode.DARK -> R.string.theme_dark
}
