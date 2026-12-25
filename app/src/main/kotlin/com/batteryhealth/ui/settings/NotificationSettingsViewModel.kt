package com.batteryhealth.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.batteryhealth.data.MonitorSettingsStore
import com.batteryhealth.domain.health.LiveStats
import com.batteryhealth.domain.health.Metric
import com.batteryhealth.service.NotificationConfig
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class NotificationSettingsState(val enabled: Boolean, val config: NotificationConfig, val stats: LiveStats)

class NotificationSettingsViewModel(
    private val store: MonitorSettingsStore,
    live: StateFlow<LiveStats?>,
) : ViewModel() {
    /** Null until the stored settings are loaded. */
    val state: StateFlow<NotificationSettingsState?> =
        combine(store.enabled, store.notification, live) { enabled, config, stats ->
            NotificationSettingsState(enabled, config, stats ?: SAMPLE_STATS)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setEnabled(enabled: Boolean) {
        viewModelScope.launch { store.setEnabled(enabled) }
    }

    fun update(transform: (NotificationConfig) -> NotificationConfig) {
        viewModelScope.launch { store.updateNotification(transform) }
    }

}

/** Long but realistic values, so the previews show a demanding case before monitoring starts. */
internal val SAMPLE_STATS = LiveStats(
    socPercent = 61.0, charging = false, currentMa = -1250.0, powerW = -10.1, voltageMv = 4048.0,
    approximate = false, tempC = 27.6, avgCurrentMa = -340.0, percentPerHour = -5.2, timeLeftMs = 42_060_000,
    sessionMah = 812.0, sessionMs = 8_520_000, screenOnMs = 4_260_000, screenOffMs = 4_260_000,
    healthPercent = 95.0,
)

fun List<Metric>.toggle(metric: Metric): List<Metric> = if (metric in this) this - metric else this + metric

/** Moves [metric] by [offset] places; a move past either end does nothing. */
fun List<Metric>.move(metric: Metric, offset: Int): List<Metric> {
    val from = indexOf(metric)
    val to = from + offset
    if (from < 0 || to !in indices) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}
