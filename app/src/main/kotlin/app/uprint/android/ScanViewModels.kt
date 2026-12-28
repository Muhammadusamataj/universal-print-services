package app.uprint.android

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.uprint.core.IppCapabilities
import app.uprint.core.IppClient
import java.io.File
import javax.crypto.SecretKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Loads the newest scans for the scan-first home screen. */
class ScanHomeViewModel(app: Application) : AndroidViewModel(app) {
    private val store = ScanStore(app)
    private val _recent = MutableStateFlow<List<SavedScan>?>(null)
    val recent: StateFlow<List<SavedScan>?> = _recent.asStateFlow()
    private val _ocr = MutableStateFlow<Set<String>>(emptySet())
    val ocr: StateFlow<Set<String>> = _ocr.asStateFlow()

    fun refresh() = viewModelScope.launch {
        _recent.value = withContext(Dispatchers.IO) {
            runCatching { store.list(RECENT_LIMIT) }.getOrDefault(emptyList())
        }
        _ocr.value = withContext(Dispatchers.IO) {
            runCatching { store.allOcr().keys }.getOrDefault(emptySet())
        }
    }

    private companion object { const val RECENT_LIMIT = 5 }
}

/** Loads the full scan library and its folder/tag metadata for the Files tab. */
enum class ScanSort { DATE, NAME, SIZE }

data class DocumentManagerState(
    val scans: List<SavedScan>? = null,
    val meta: Map<String, ScanMeta> = emptyMap(),
    val ocr: Map<String, String> = emptyMap(),
    val query: String = "",
    val sort: ScanSort = ScanSort.DATE,
    val grid: Boolean = false,
    val folder: String? = null,
    val tag: String? = null,
    val selection: Set<String> = emptySet(),
    val selecting: Boolean = false,
    val vault: List<VaultStore.Entry>? = null,
    val trash: List<ScanStore.TrashEntry>? = null,
) {
    /** Unique folder paths including parent prefixes (so "Work/Invoices" also exposes "Work"). */
    val folders: List<String> get() = meta.values
        .mapNotNull { it.folder?.trim('/') }
        .filter { it.isNotEmpty() }
        .flatMap { path ->
            val parts = path.split('/').filter { it.isNotBlank() }
            parts.indices.map { i -> parts.take(i + 1).joinToString("/") }
        }
        .distinct()
        .sorted()
    val tags: List<String> get() = meta.values.flatMap { it.tags }.distinct().sorted()

    val visible: List<SavedScan> get() {
        val q = searchNormalize(query)
        val filtered = scans.orEmpty().filter { s ->
            val inside = ocr[s.file.name]?.let { searchNormalize(it).contains(q) } == true
            val scanFolder = meta[s.file.name]?.folder?.trim('/')
            val folderMatch = folder == null || (scanFolder != null && (scanFolder == folder || scanFolder.startsWith("$folder/")))
            (q.isEmpty() || searchNormalize(s.name).contains(q) || meta[s.file.name]?.tags?.any { searchNormalize(it).contains(q) } == true || inside) &&
                folderMatch &&
                (tag == null || meta[s.file.name]?.tags?.contains(tag) == true)
        }
        return when (sort) {
            ScanSort.DATE -> filtered.sortedByDescending { it.file.lastModified() }
            ScanSort.NAME -> filtered.sortedBy { it.name.lowercase() }
            ScanSort.SIZE -> filtered.sortedByDescending { it.sizeBytes }
        }
    }

    fun isSelected(s: SavedScan) = s.file.path in selection
    fun metaOf(s: SavedScan) = meta[s.file.name] ?: ScanMeta()
    fun hasOcr(s: SavedScan) = !ocr[s.file.name].isNullOrBlank()
}

class DocumentManagerViewModel(app: Application) : AndroidViewModel(app) {
    private val store = ScanStore(app)
    private val _state = MutableStateFlow(DocumentManagerState())
    val state: StateFlow<DocumentManagerState> = _state.asStateFlow()
    private var unlockedVaultKey: SecretKey? = null

    fun setVaultKey(key: SecretKey) {
        unlockedVaultKey = key
        refresh()
    }

    fun lockVault() {
        unlockedVaultKey = null
        _state.update { it.copy(vault = emptyList()) }
    }

    private fun activeVaultKey(app: Application): SecretKey? {
        unlockedVaultKey?.let { return it }
        return if (!VaultKeyring.exists(File(app.filesDir, "vault"))) VaultKey.get() else null
    }

    fun refresh() = viewModelScope.launch { reload() }

    private suspend fun reload() {
        val app = getApplication<Application>()
        val data = withContext(Dispatchers.IO) {
            val vKey = activeVaultKey(app)
            val entries = if (vKey != null) {
                runCatching { VaultStore(File(app.filesDir, "vault"), vKey).list() }.getOrDefault(emptyList())
            } else emptyList()
            Loaded(
                store.list(), store.allMeta(), store.allOcr(),
                entries,
                runCatching { store.listTrash() }.getOrDefault(emptyList()),
            )
        }
        _state.update { it.copy(scans = data.scans, meta = data.meta, ocr = data.ocr, vault = data.vault, trash = data.trash) }
    }

    private data class Loaded(
        val scans: List<SavedScan>,
        val meta: Map<String, ScanMeta>,
        val ocr: Map<String, String>,
        val vault: List<VaultStore.Entry>,
        val trash: List<ScanStore.TrashEntry>,
    )

    fun setQuery(q: String) = _state.update { it.copy(query = q) }
    fun setSort(s: ScanSort) = _state.update { it.copy(sort = s) }
    fun toggleGrid() = _state.update { it.copy(grid = !it.grid) }
    fun setFolder(f: String?) = _state.update { it.copy(folder = f) }
    fun setTag(t: String?) = _state.update { it.copy(tag = t) }

    fun startSelection(s: SavedScan) = _state.update { it.copy(selecting = true, selection = it.selection + s.file.path) }
    fun toggleSelection(s: SavedScan) = _state.update { st ->
        val next = if (s.file.path in st.selection) st.selection - s.file.path else st.selection + s.file.path
        st.copy(selection = next, selecting = next.isNotEmpty())
    }
    fun clearSelection() = _state.update { it.copy(selection = emptySet(), selecting = false) }
    fun selectAll() = _state.update { it.copy(selection = it.visible.map { s -> s.file.path }.toSet(), selecting = true) }

    fun selectedScans(): List<SavedScan> {
        val st = _state.value
        return st.scans.orEmpty().filter { it.file.path in st.selection }
    }

    fun rename(s: SavedScan, name: String, onResult: (Boolean) -> Unit) = viewModelScope.launch {
        val ok = withContext(Dispatchers.IO) { store.rename(s, name) }
        reload()
        onResult(ok)
    }

    fun deleteSelected(onDone: () -> Unit = {}) = viewModelScope.launch {
        val list = selectedScans()
        withContext(Dispatchers.IO) { list.forEach { store.moveToTrash(it) } }
        _state.update { it.copy(selection = emptySet(), selecting = false) }
        reload(); onDone()
    }

    fun restoreTrashEntry(entry: ScanStore.TrashEntry, onDone: () -> Unit = {}) = viewModelScope.launch {
        withContext(Dispatchers.IO) { runCatching { store.restoreFromTrash(entry) } }
        reload(); onDone()
    }

    fun deleteTrashEntryForever(entry: ScanStore.TrashEntry) = viewModelScope.launch {
        withContext(Dispatchers.IO) { runCatching { store.deleteTrashForever(entry) } }
        reload()
    }

    fun emptyTrash() = viewModelScope.launch {
        withContext(Dispatchers.IO) { runCatching { store.emptyTrash() } }
        reload()
    }

    fun moveSelected(folder: String?, onDone: () -> Unit = {}) = viewModelScope.launch {
        val list = selectedScans()
        withContext(Dispatchers.IO) { store.moveToFolder(list, folder) }
        _state.update { it.copy(selection = emptySet(), selecting = false) }
        reload(); onDone()
    }

    fun tagSelected(tag: String, onDone: () -> Unit = {}) = viewModelScope.launch {
        val list = selectedScans()
        withContext(Dispatchers.IO) { store.addTag(list, tag) }
        reload(); onDone()
    }

    /** Encrypts the selected documents into the vault, then removes the plaintext originals. */
    fun moveSelectedToVault(onDone: () -> Unit = {}) = viewModelScope.launch {
        val list = selectedScans()
        val app = getApplication<Application>()
        val vKey = activeVaultKey(app) ?: return@launch
        withContext(Dispatchers.IO) {
            val vault = VaultStore(File(app.filesDir, "vault"), vKey)
            list.forEach { s ->
                val meta = store.metaOf(s)
                val ocr = store.ocrTextOf(s)
                runCatching { vault.put(s.file, s.file.name, meta.folder, meta.tags, ocr) }.onSuccess { store.delete(s) }
            }
        }
        _state.update { it.copy(selection = emptySet(), selecting = false) }
        reload(); onDone()
    }

    fun restoreVaultEntry(entry: VaultStore.Entry, onDone: () -> Unit = {}) = viewModelScope.launch {
        val app = getApplication<Application>()
        val vKey = activeVaultKey(app) ?: return@launch
        withContext(Dispatchers.IO) {
            runCatching {
                val vault = VaultStore(File(app.filesDir, "vault"), vKey)
                val tmp = File(app.cacheDir, "vault-restore-${System.currentTimeMillis()}.pdf")
                try {
                    vault.restore(entry, tmp)
                    val scan = store.importPdf(tmp, entry.name.removeSuffix(".pdf"))
                    if (entry.folder != null || entry.tags.isNotEmpty()) store.setMeta(scan, ScanMeta(entry.folder, entry.tags))
                    entry.ocr?.let { store.setOcrText(scan, it) }
                    vault.delete(entry)
                } finally {
                    tmp.delete()
                }
            }
        }
        reload(); onDone()
    }

    fun deleteVaultEntry(entry: VaultStore.Entry) = viewModelScope.launch {
        val app = getApplication<Application>()
        val vKey = activeVaultKey(app) ?: return@launch
        withContext(Dispatchers.IO) { runCatching { VaultStore(File(app.filesDir, "vault"), vKey).delete(entry) } }
        reload()
    }
}

/** Fetches the live IPP state of a printer once per address (printer state rarely changes while idle). */
class PrintHomeViewModel(app: Application) : AndroidViewModel(app) {
    private val _statuses = MutableStateFlow<Map<String, String?>>(emptyMap())
    val statuses: StateFlow<Map<String, String?>> = _statuses.asStateFlow()

    fun refresh(printer: SavedPrinter) {
        val ippUri = printer.endpoint.ippUri ?: return
        // No "already fetched" cache: re-entering the printers screen re-checks live state,
        // otherwise a printer that went offline keeps showing its old status.
        val app = getApplication<Application>()
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    NetworkUtil.onPrinterNetwork(app, printer.endpoint.host) {
                        val caps = IppCapabilities.from(IppClient(ippUri).attributes())
                        when (caps.printerState) {
                            3 -> app.getString(R.string.printer_state_idle)
                            4 -> app.getString(R.string.printer_state_processing)
                            5 -> app.getString(R.string.printer_state_stopped, caps.printerStateReasons.joinToString())
                            else -> null
                        }
                    }
                }.getOrNull()
            }
            _statuses.update { it + (printer.endpoint.id to text) }
        }
    }
}
