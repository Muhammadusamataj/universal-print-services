package app.uprint.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.uprint.android.IdCardSheet.Enhance
import app.uprint.android.IdCardSheet.Layout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * After an ID card scan: pick a template (one copy / many copies on one side / real-card style on both sides of the
 * paper), the size and the number of copies, with a preview. The result is saved in My scans (print it again any time)
 * and opens in the print screen, which sets actual size and two-sided printing by itself.
 *
 * When [editOf] is a saved template from My scans, its settings and card sides are loaded instead, and saving replaces
 * the old template ([onEdited] is called afterwards).
 */
@Composable
fun IdCardScreen(onPrint: (Uri) -> Unit, editOf: SavedScan? = null, onEdited: (() -> Unit)? = null, autoEnhance: Boolean = true) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { ScanStore(ctx) }
    val edit = remember(editOf) { editOf?.let { runCatching { store.templateOf(it) }.getOrNull() } }
    var sides by remember { mutableStateOf<List<Bitmap>?>(null) }
    var layout by rememberSaveable(editOf) { mutableStateOf(edit?.layout ?: Layout.MULTI) }
    var copies by rememberSaveable(editOf) { mutableIntStateOf(edit?.copies ?: 4) }
    var large by rememberSaveable(editOf) { mutableStateOf(edit?.large ?: false) }
    // Automatic Magic Color by default (manual chips below still override it any time).
    var enhance by rememberSaveable(editOf, autoEnhance) {
        mutableStateOf(edit?.enhance ?: if (autoEnhance) Enhance.MAGIC else Enhance.ORIGINAL)
    }
    var front by remember { mutableStateOf<Bitmap?>(null) }
    var back by remember { mutableStateOf<Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // The cleaned-up sides for the selected preset, so switching layout / copies does not redo an AI run.
    var shown by remember { mutableStateOf<Pair<Enhance, List<Bitmap>>?>(null) }
    var aiBusy by remember { mutableStateOf(false) }
    var aiProgress by remember { mutableStateOf(0f) }
    var aiError by remember { mutableStateOf(false) }
    val ai = remember { AiUpscaler(ctx) }
    val labels = stringResource(R.string.id_front) to stringResource(R.string.id_back)

    LaunchedEffect(editOf) {
        sides = withContext(Dispatchers.IO) {
            if (editOf != null) edit?.sideFiles?.mapNotNull { BitmapFactory.decodeFile(it.path) }.orEmpty()
            else IdCardSheet.loadSides(ctx)
        }
    }
    LaunchedEffect(sides) { if (sides?.size == 1 && layout == Layout.DUPLEX) layout = Layout.MULTI }
    // Start each template with a full sheet of paper (4 copies on one side, 8 on both sides). Editing keeps the saved
    // values until the user changes the layout.
    var skipFirstAdjust by remember(editOf) { mutableStateOf(edit != null) }
    LaunchedEffect(layout) {
        if (skipFirstAdjust) { skipFirstAdjust = false; return@LaunchedEffect }
        if (layout == Layout.DUPLEX && copies == 4) copies = 8 else if (layout == Layout.MULTI && copies == 8) copies = 4
    }
    DisposableEffect(Unit) { onDispose { sides?.forEach { it.recycle() }; ai.close() } }
    // Clean up the card sides once per preset. AI is slow, so its result is kept and reused for the previews.
    LaunchedEffect(sides, enhance) {
        val s = sides?.takeIf { it.isNotEmpty() } ?: return@LaunchedEffect
        if (enhance == Enhance.AI) { aiBusy = true; aiProgress = 0f }
        try {
            val e = if (enhance == Enhance.AI) withContext(Dispatchers.Default) {
                s.mapIndexed { i, bmp -> ai.upscale(bmp) { p -> aiProgress = (i + p) / s.size } }
            } else withContext(Dispatchers.Default) { s.map { IdCardSheet.enhance(it, enhance) } }
            shown = enhance to e
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            aiError = true
            enhance = Enhance.MAGIC // the normal clean-up takes over
        } finally {
            aiBusy = false
        }
    }
    LaunchedEffect(shown, layout, copies, large) {
        val e = shown?.second?.takeIf { it.isNotEmpty() } ?: return@LaunchedEffect
        front = withContext(Dispatchers.Default) { IdCardSheet.preview(e, copies, large, layout, labels, 700) }
        back = if (layout == Layout.DUPLEX) withContext(Dispatchers.Default) { IdCardSheet.preview(e, copies, large, layout, labels, 700, backSide = true) } else null
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val s = sides
        when {
            s == null -> CircularProgressIndicator()
            s.isEmpty() -> Text(stringResource(R.string.id_card_missing), color = MaterialTheme.colorScheme.error)
            else -> {
                Text(stringResource(R.string.id_template), style = MaterialTheme.typography.labelLarge)
                TemplateRow(stringResource(R.string.id_tpl_single), stringResource(R.string.id_tpl_single_desc), layout == Layout.SINGLE, !busy) { layout = Layout.SINGLE }
                TemplateRow(stringResource(R.string.id_tpl_multi), stringResource(if (s.size == 1) R.string.id_layout_one_side else R.string.id_tpl_multi_desc),
                    layout == Layout.MULTI, !busy) { layout = Layout.MULTI }
                TemplateRow(stringResource(R.string.id_tpl_duplex),
                    stringResource(if (s.size == 2) R.string.id_tpl_duplex_desc else R.string.id_tpl_duplex_needs_back),
                    layout == Layout.DUPLEX, !busy && s.size == 2) { layout = Layout.DUPLEX }

                // Preview: the first sheet of paper (both sides for the two-sided template). Labels are not printed.
                if (layout == Layout.DUPLEX) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SheetPreview(front, stringResource(R.string.id_paper_front), Modifier.weight(1f))
                    SheetPreview(back, stringResource(R.string.id_paper_back), Modifier.weight(1f))
                } else SheetPreview(front, null, Modifier.fillMaxWidth())
                // A card is about 1.58 wide; a very different shape means the scanner cut a side or a corner.
                if (s.any { abs(it.width.toFloat() / it.height - IdCardSheet.CARD_RATIO) > IdCardSheet.CARD_RATIO * 0.25f })
                    Text(stringResource(R.string.id_cut_hint), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)

                Text(stringResource(R.string.id_clean_label), style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Enhance.values().forEach { mode ->
                        FilterChip(enhance == mode, { aiError = false; enhance = mode }, { Text(stringResource(mode.label())) }, enabled = !busy)
                    }
                }
                if (aiBusy) {
                    LinearProgressIndicator(progress = { aiProgress }, modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.id_ai_progress, (aiProgress * 100).toInt()), style = MaterialTheme.typography.bodySmall)
                }
                if (aiError) Text(stringResource(R.string.id_ai_failed), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)

                Text(stringResource(R.string.id_size), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!large, { large = false }, { Text(stringResource(R.string.id_size_real)) }, enabled = !busy)
                    FilterChip(large, { large = true }, { Text(stringResource(R.string.id_size_large)) }, enabled = !busy)
                }

                if (layout != Layout.SINGLE) {
                    Text(stringResource(R.string.id_copies_label), style = MaterialTheme.typography.labelLarge)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton({ if (copies > 1) copies-- }, enabled = !busy && copies > 1) { Text("−") }
                        Text("$copies", style = MaterialTheme.typography.headlineSmall)
                        OutlinedButton({ if (copies < 40) copies++ }, enabled = !busy && copies < 40) { Text("+") }
                    }
                }
                val sheets = IdCardSheet.sheetsFor(copies, s.size, large, layout)
                Text(pluralStringResource(R.plurals.id_sheets, sheets, sheets, IdCardSheet.copiesPerSheet(s.size, large, layout)),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                if (layout == Layout.DUPLEX) Text(stringResource(R.string.id_duplex_note), style = MaterialTheme.typography.bodySmall)

                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(enabled = !busy && !aiBusy, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), onClick = {
                    busy = true; error = null
                    val n = if (layout == Layout.SINGLE) 1 else copies
                    // File names stay in English (the print screen and Drive copies rely on them), e.g. "ID card 8 copies two-sided".
                    val name = when (layout) {
                        Layout.SINGLE -> "1 copy"
                        Layout.MULTI -> "$n copies"
                        Layout.DUPLEX -> "$n copies two-sided"
                    } + if (large) " large" else ""
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { runCatching {
                            // Reuse the previewed AI result when it matches, so saving does not run the model again.
                            val ready = shown?.takeIf { it.first == enhance }?.second
                            val e = ready ?: withContext(Dispatchers.Default) {
                                s.map { if (enhance == Enhance.AI) ai.upscale(it) {} else IdCardSheet.enhance(it, enhance) }
                            }
                            try {
                                val scan = store.saveIdCardTemplate(s, e, n, large, layout, enhance, name)
                                editOf?.let { store.delete(it) } // the edited template replaces the old one
                                scan
                            } finally { if (ready == null) e.forEachIndexed { i, b -> if (b !== s[i]) b.recycle() } }
                        } }
                        busy = false
                        r.onSuccess { scan ->
                            Toast.makeText(ctx, if (editOf != null) R.string.id_updated else R.string.id_saved, Toast.LENGTH_SHORT).show()
                            Analytics(ctx).log("id_card_template", mapOf("layout" to layout.name, "copies" to n, "large" to large, "sides" to s.size, "sheets" to sheets, "enhance" to enhance.name, "edited" to (editOf != null)))
                            if (editOf != null) onEdited?.invoke() else onPrint(store.uri(scan))
                        }.onFailure { error = it.message ?: it.javaClass.simpleName }
                    }
                }) { Text(stringResource(if (busy) R.string.setting_up else if (editOf != null) R.string.id_save_changes else R.string.id_save_print)) }
            }
        }
    }
}

@Composable
private fun TemplateRow(title: String, desc: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = if (selected) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else CardDefaults.cardColors()
    Card(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick), colors = colors) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected, onClick, enabled = enabled)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(desc, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

internal fun Enhance.label(): Int = when (this) {
    Enhance.ORIGINAL -> R.string.id_clean_original
    Enhance.CLEAN -> R.string.id_clean_clean
    Enhance.MAGIC -> R.string.id_clean_magic
    Enhance.OMNI_FIX -> R.string.id_clean_omnifix
    Enhance.FADED -> R.string.id_clean_faded
    Enhance.GRAY -> R.string.id_clean_gray
    Enhance.B_W -> R.string.id_clean_bw
    Enhance.AI -> R.string.id_clean_ai
}

@Composable
private fun SheetPreview(bmp: Bitmap?, caption: String?, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        caption?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
        Box(Modifier.fillMaxWidth().aspectRatio(IdCardSheet.PAGE_W / IdCardSheet.PAGE_H.toFloat())
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant).background(Color.White), contentAlignment = Alignment.Center) {
            bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) } ?: CircularProgressIndicator()
        }
    }
}
