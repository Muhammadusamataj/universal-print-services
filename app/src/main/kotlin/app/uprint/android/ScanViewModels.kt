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

/** Loads the full scan library for the Files tab. */
class FilesViewModel(app: Application) : AndroidViewModel(app) {
    private val store = ScanStore(app)
    private val _scans = MutableStateFlow<List<SavedScan>?>(null)
    val scans: StateFlow<List<SavedScan>?> = _scans.asStateFlow()

    fun refresh() = viewModelScope.launch {
        _scans.value = withContext(Dispatchers.IO) {
            runCatching { store.list() }.getOrDefault(emptyList())
        }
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
