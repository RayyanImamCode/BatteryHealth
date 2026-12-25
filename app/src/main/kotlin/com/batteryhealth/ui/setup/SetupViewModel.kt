package com.batteryhealth.ui.setup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.batteryhealth.data.BatteryMonitor
import com.batteryhealth.data.BatteryProfileStore
import com.batteryhealth.data.DeviceSpec
import com.batteryhealth.data.MonitorSettingsStore
import com.batteryhealth.data.SensorSettingsStore
import com.batteryhealth.domain.health.NormalizedReading
import com.batteryhealth.domain.health.ProbeResult
import com.batteryhealth.domain.health.SensorSettings
import com.batteryhealth.domain.health.number
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ProbeState(val secondsLeft: Int, val result: ProbeResult)

data class SetupState(
    val form: SetupForm,
    val reading: NormalizedReading?,
    val settings: SensorSettings,
    /** Null until the user starts the probe. */
    val probe: ProbeState?,
    val monitoring: Boolean,
)

class SetupViewModel(
    val spec: DeviceSpec?,
    private val profileStore: BatteryProfileStore,
    private val monitorSettings: MonitorSettingsStore,
    private val monitor: BatteryMonitor,
    sensorSettings: SensorSettingsStore,
) : ViewModel() {
    private val form = MutableStateFlow<SetupForm?>(null)
    private val probe = MutableStateFlow<ProbeState?>(null)
    private val reading = flow {
        while (true) {
            emit(monitor.peek())
            delay(1_000)
        }
    }

    /** Null until the stored values are loaded. */
    val state: StateFlow<SetupState?> =
        combine(form, reading, sensorSettings.settings, probe, monitorSettings.enabled) { form, reading, settings, probe, on ->
            form?.let { SetupState(it, reading, settings, probe, on) }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _saved = MutableStateFlow(false)
    val saved: StateFlow<Boolean> = _saved.asStateFlow()

    init {
        viewModelScope.launch {
            val design = profileStore.design.first()
            // On an unknown phone the stored default is only a guess, so the user has to choose.
            val known = spec != null || profileStore.setupDone.first()
            form.value = SetupForm(
                mah = design?.let { number(it.mah, 0) }.orEmpty(),
                wh = design?.wh?.let { number(it, 2) }.orEmpty(),
                dualCell = if (known) sensorSettings.settings.first().isDualCell else null,
            )
        }
    }

    fun edit(change: (SetupForm) -> SetupForm) {
        form.update { it?.let(change) }
    }

    /** Applied at once, so the live card shows the effect. */
    fun setDualCell(dual: Boolean) {
        edit { it.copy(dualCell = dual) }
        viewModelScope.launch { monitor.changeSettings { it.copy(isDualCell = dual) } }
    }

    fun startProbe() {
        val running = probe.value
        if (running != null && running.secondsLeft > 0) return
        probe.value = ProbeState(PROBE_SECONDS, ProbeResult())
        viewModelScope.launch {
            repeat(PROBE_SECONDS) {
                val reading = monitor.peek()
                probe.update { p ->
                    p?.copy(secondsLeft = p.secondsLeft - 1, result = if (reading == null) p.result else p.result.plus(reading))
                }
                delay(1_000)
            }
        }
    }

    fun save(startMonitoring: Boolean) {
        val design = form.value?.takeIf { it.complete }?.design ?: return
        viewModelScope.launch {
            profileStore.completeSetup(design)
            if (startMonitoring) monitorSettings.setEnabled(true)
            _saved.value = true
        }
    }

    private companion object {
        const val PROBE_SECONDS = 30
    }
}
