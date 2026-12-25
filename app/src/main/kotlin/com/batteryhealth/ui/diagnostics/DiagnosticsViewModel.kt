package com.batteryhealth.ui.diagnostics

import android.content.ContentResolver
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.batteryhealth.data.BatteryMonitor
import com.batteryhealth.data.LifecycleLog
import com.batteryhealth.data.SAMPLE_CSV_HEADER
import com.batteryhealth.data.SensorSettingsStore
import com.batteryhealth.data.db.BatterySampleDao
import com.batteryhealth.data.db.DiagnosticLogEntity
import com.batteryhealth.data.toCsvLine
import com.batteryhealth.domain.health.SensorSettings
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DiagnosticsState(
    val rows: List<DiagnosticRow>,
    val settings: SensorSettings,
    val log: List<DiagnosticLogEntity>,
)

class DiagnosticsViewModel(
    private val monitor: BatteryMonitor,
    settingsStore: SensorSettingsStore,
    private val sampleDao: BatterySampleDao,
    log: LifecycleLog,
) : ViewModel() {
    /** Reads on its own, so this screen is live even while monitoring is off. */
    private val rows = flow {
        while (true) {
            emit(monitor.peek()?.let(::diagnosticRows).orEmpty())
            delay(2_000)
        }
    }

    val state: StateFlow<DiagnosticsState?> = combine(rows, settingsStore.settings, log.latest, ::DiagnosticsState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _exportResult = MutableStateFlow<String?>(null)
    val exportResult: StateFlow<String?> = _exportResult.asStateFlow()

    fun update(transform: (SensorSettings) -> SensorSettings) {
        viewModelScope.launch { monitor.changeSettings(transform) }
    }

    fun export(resolver: ContentResolver, target: Uri) {
        viewModelScope.launch {
            _exportResult.value = "Exporting…"
            _exportResult.value = try {
                "Exported ${writeCsv(resolver, target)} samples"
            } catch (e: IOException) {
                exportFailed(e)
            } catch (e: SecurityException) {
                exportFailed(e)
            }
        }
    }

    private fun exportFailed(e: Exception): String {
        Log.w("Diagnostics", "CSV export failed", e)
        return "Export failed: ${e.message}"
    }

    private suspend fun writeCsv(resolver: ContentResolver, target: Uri): Int = withContext(Dispatchers.IO) {
        val stream = resolver.openOutputStream(target, "wt") ?: throw IOException("cannot open the file")
        var count = 0
        stream.bufferedWriter().use { out ->
            out.appendLine(SAMPLE_CSV_HEADER)
            var page = sampleDao.page(afterId = 0, limit = PAGE)
            while (page.isNotEmpty()) {
                page.forEach { out.appendLine(it.toCsvLine()) }
                count += page.size
                page = sampleDao.page(afterId = page.last().id, limit = PAGE)
            }
        }
        count
    }

    private companion object {
        const val PAGE = 1_000
    }
}
