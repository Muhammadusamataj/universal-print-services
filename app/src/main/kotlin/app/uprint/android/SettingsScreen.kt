package app.uprint.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import javax.crypto.SecretKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun SettingsScreen(s: Settings, appearance: AppearanceStore, themeMode: ThemeMode, onGuide: () -> Unit = {}) {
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
        Text(stringResource(R.string.guide_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.guide_open_body), style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = onGuide) { Text(stringResource(R.string.guide_title)) }

        HorizontalDivider()
        Text(stringResource(R.string.auto_clean_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.auto_clean_body), style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Switch(
                checked = s.autoEnhance,
                onCheckedChange = { on -> scope.launch { appSettings.setAutoEnhance(on) } },
            )
            Text(stringResource(if (s.autoEnhance) R.string.auto_clean_on else R.string.auto_clean_off), style = MaterialTheme.typography.bodyMedium)
        }

        HorizontalDivider()
        Text(stringResource(R.string.auto_ocr_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.auto_ocr_body), style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(
                checked = s.autoOcr,
                onCheckedChange = { on -> scope.launch { appSettings.setAutoOcr(on) } },
            )
            Text(stringResource(if (s.autoOcr) R.string.auto_ocr_on else R.string.auto_ocr_off), style = MaterialTheme.typography.bodyMedium)
        }

        HorizontalDivider()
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

        HorizontalDivider()
        SyncSection()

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

@Composable
private fun SyncSection() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { SyncPrefs(ctx) }
    val tree by prefs.treeUri.collectAsState(initial = null)
    val mode by prefs.mode.collectAsState(initial = SyncPrefs.MODE_SAF)
    val savedUrl by prefs.davUrl.collectAsState(initial = "")
    val savedUser by prefs.davUser.collectAsState(initial = "")
    var davUrl by remember { mutableStateOf("") }
    var davUser by remember { mutableStateOf("") }
    var davPassword by remember { mutableStateOf("") }
    // Hydrate once from storage, then persist edits (debounced); the password is never stored.
    LaunchedEffect(savedUrl) { if (davUrl.isEmpty() && savedUrl.isNotEmpty()) davUrl = savedUrl }
    LaunchedEffect(savedUser) { if (davUser.isEmpty() && savedUser.isNotEmpty()) davUser = savedUser }
    LaunchedEffect(davUrl, davUser) {
        if (davUrl == savedUrl && davUser == savedUser) return@LaunchedEffect
        delay(500)
        prefs.setDavUrl(davUrl)
        prefs.setDavUser(davUser)
    }
    var passphrase by remember { mutableStateOf("") }
    var recoveryInput by remember { mutableStateOf("") }
    var unlocked by remember { mutableStateOf<SecretKey?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var recoveryToShow by remember { mutableStateOf<String?>(null) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            scope.launch { prefs.setTree(uri.toString()) }
        }
    }

    fun storageOrNull(): SyncStorage? = when (mode) {
        SyncPrefs.MODE_WEBDAV -> if (davUrl.isNotBlank() && davPassword.isNotBlank())
            WebDavSyncStorage(davUrl.trim(), davUser.trim().ifBlank { null }, davPassword) else null
        else -> tree?.let { SafSyncStorage(ctx, Uri.parse(it)) }
    }

    fun runSync(messageRes: Int, block: (SecretKey, SyncStorage) -> Int) {
        val key = unlocked ?: return
        val storage = storageOrNull() ?: return
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { block(key, storage) } }
            busy = false
            status = r.fold(
                { ctx.getString(messageRes, it) },
                { ctx.getString(R.string.sync_failed, it.message ?: it.javaClass.simpleName) },
            )
        }
    }

    Text(stringResource(R.string.sync_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.sync_body), style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(mode == SyncPrefs.MODE_SAF, {
            scope.launch { prefs.setMode(SyncPrefs.MODE_SAF) }; unlocked = null
        }, { Text(stringResource(R.string.sync_saf)) })
        FilterChip(mode == SyncPrefs.MODE_WEBDAV, {
            scope.launch { prefs.setMode(SyncPrefs.MODE_WEBDAV) }; unlocked = null
        }, { Text(stringResource(R.string.sync_webdav)) })
    }
    if (mode == SyncPrefs.MODE_SAF) {
        val treeUri = tree
        if (treeUri == null) {
            OutlinedButton(onClick = { pick.launch(null) }) { Text(stringResource(R.string.sync_choose_folder)) }
        } else Text(stringResource(R.string.sync_folder_ready), style = MaterialTheme.typography.bodySmall)
    } else {
        OutlinedTextField(davUrl, { davUrl = it }, label = { Text(stringResource(R.string.sync_url)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(davUser, { davUser = it }, label = { Text(stringResource(R.string.sync_username)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            davPassword, { davPassword = it },
            label = { Text(stringResource(R.string.sync_password)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        Text(stringResource(R.string.sync_password_note), style = MaterialTheme.typography.bodySmall)
    }
    val canConnect = if (mode == SyncPrefs.MODE_WEBDAV) davUrl.isNotBlank() && davPassword.isNotBlank() else tree != null
    if (canConnect) {
        if (unlocked == null) {
            OutlinedTextField(
                passphrase, { passphrase = it },
                label = { Text(stringResource(R.string.sync_passphrase)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(enabled = passphrase.isNotBlank() && !busy, onClick = {
                val storage = storageOrNull() ?: return@Button
                busy = true
                scope.launch {
                    val r = withContext(Dispatchers.IO) {
                        runCatching {
                            val keyring = SyncKeyring(storage)
                            if (keyring.exists()) keyring.unlock(passphrase)
                            else keyring.setup(passphrase).also { recoveryToShow = it.second }.first
                        }
                    }
                    busy = false
                    r.onSuccess { unlocked = it; status = ctx.getString(R.string.sync_unlocked); passphrase = "" }
                        .onFailure { status = ctx.getString(R.string.sync_bad_passphrase) }
                }
            }) { Text(stringResource(R.string.sync_unlock)) }
            OutlinedTextField(
                recoveryInput, { recoveryInput = it },
                label = { Text(stringResource(R.string.sync_recovery_input)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            TextButton(enabled = recoveryInput.isNotBlank() && !busy, onClick = {
                val storage = storageOrNull() ?: return@TextButton
                busy = true
                scope.launch {
                    val r = withContext(Dispatchers.IO) { runCatching { SyncKeyring(storage).unlockWithRecovery(recoveryInput) } }
                    busy = false
                    r.onSuccess { unlocked = it; status = ctx.getString(R.string.sync_unlocked); recoveryInput = "" }
                        .onFailure { status = ctx.getString(R.string.sync_bad_passphrase) }
                }
            }) { Text(stringResource(R.string.sync_use_recovery)) }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(enabled = !busy, onClick = {
                    runSync(R.string.sync_backed_up) { key, s -> SyncEngine(ScanStore(ctx).dir, s, key).backup() }
                }) { Text(stringResource(R.string.sync_backup)) }
                OutlinedButton(enabled = !busy, onClick = {
                    runSync(R.string.sync_restored) { key, s -> SyncEngine(ScanStore(ctx).dir, s, key).restore() }
                }) { Text(stringResource(R.string.sync_restore)) }
                TextButton(onClick = { unlocked = null }) { Text(stringResource(R.string.sync_lock)) }
            }
        }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

    recoveryToShow?.let { key ->
        AlertDialog(
            onDismissRequest = { recoveryToShow = null },
            title = { Text(stringResource(R.string.sync_recovery_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.sync_recovery_body), style = MaterialTheme.typography.bodySmall)
                    SelectionContainer { Text(key, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Recovery key", key))
                    recoveryToShow = null
                }) { Text(stringResource(R.string.ocr_copy)) }
            },
            dismissButton = { TextButton(onClick = { recoveryToShow = null }) { Text(stringResource(R.string.close)) } },
        )
    }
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
