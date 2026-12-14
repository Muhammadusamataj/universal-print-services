package app.uprint.android

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.uprint.core.IppCapabilities
import app.uprint.core.IppClient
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

    fun refresh() = viewModelScope.launch {
        _recent.value = withContext(Dispatchers.IO) {
            runCatching { store.list().take(RECENT_LIMIT) }.getOrDefault(emptyList())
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
) {
    val folders: List<String> get() = meta.values.mapNotNull { it.folder }.distinct().sorted()
    val tags: List<String> get() = meta.values.flatMap { it.tags }.distinct().sorted()

    val visible: List<SavedScan> get() {
        val q = query.trim()
        val filtered = scans.orEmpty().filter { s ->
            val inside = ocr[s.file.name]?.let { it.contains(q, true) || it.replace('\n', ' ').contains(q, true) } == true
            (q.isEmpty() || s.name.contains(q, true) || meta[s.file.name]?.tags?.any { it.contains(q, true) } == true || inside) &&
                (folder == null || meta[s.file.name]?.folder == folder) &&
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

    fun refresh() = viewModelScope.launch { reload() }

    private suspend fun reload() {
        val (scans, meta, ocr) = withContext(Dispatchers.IO) {
            Triple(store.list(), store.allMeta(), store.allOcr())
        }
        _state.update { it.copy(scans = scans, meta = meta, ocr = ocr) }
    }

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
        withContext(Dispatchers.IO) { list.forEach { store.delete(it) } }
        _state.update { it.copy(selection = emptySet(), selecting = false) }
        reload(); onDone()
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
}

/** Fetches the live IPP state of a printer once per address (printer state rarely changes while idle). */
class PrintHomeViewModel(app: Application) : AndroidViewModel(app) {
    private val _statuses = MutableStateFlow<Map<String, String?>>(emptyMap())
    val statuses: StateFlow<Map<String, String?>> = _statuses.asStateFlow()
    private val fetched = mutableSetOf<String>()

    fun refresh(printer: SavedPrinter) {
        val ippUri = printer.endpoint.ippUri ?: return
        val key = printer.endpoint.id + ippUri
        if (!fetched.add(key)) return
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
