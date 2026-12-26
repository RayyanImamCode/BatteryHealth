package com.batteryhealth.ui.live

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.batteryhealth.data.BatteryMonitor
import com.batteryhealth.data.MonitorStatus
import com.batteryhealth.data.db.BatterySampleDao
import com.batteryhealth.data.db.BatterySessionDao
import com.batteryhealth.data.db.BatterySessionEntity
import com.batteryhealth.data.db.SampleAverage
import com.batteryhealth.data.db.SessionType
import com.batteryhealth.data.pastSessions
import com.batteryhealth.data.standbyPerHour
import com.batteryhealth.data.toEntity
import com.batteryhealth.domain.health.ChargeStatus
import com.batteryhealth.domain.health.LiveStats
import com.batteryhealth.domain.health.MahPerPercent
import com.batteryhealth.domain.health.estimateRates
import com.batteryhealth.domain.health.historicalRates
import com.batteryhealth.domain.health.liveStats
import com.batteryhealth.domain.health.percentPerHour
import com.batteryhealth.domain.health.timeLeftMs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

/** Time to full or empty in ms, per screen state. */
data class TimeLeft(val screenOn: Long?, val screenOff: Long?, val combined: Long?)

data class LiveState(
    val stats: LiveStats,
    val status: ChargeStatus,
    /** The pack holds two cells and the phone reports the voltage of one. */
    val doubled: Boolean,
    val monitoring: Boolean,
    /** The running session of this tab's direction, else the last stored one. */
    val session: BatterySessionEntity?,
    val running: Boolean,
    val percentPerHour: Double?,
    val timeLeft: TimeLeft,
    /** There is no screen-off estimate yet, because the phone has not idled long enough. */
    val collectingStandby: Boolean,
) {
    /** The battery is moving in this tab's direction right now. */
    fun active(charging: Boolean): Boolean = when (status) {
        ChargeStatus.CHARGING, ChargeStatus.FULL -> charging
        ChargeStatus.DISCHARGING -> !charging
        ChargeStatus.NOT_CHARGING, ChargeStatus.UNKNOWN -> false
    }
}

/** Serves the Charging tab or the Discharging tab. */
class LiveViewModel(
    private val charging: Boolean,
    private val monitor: BatteryMonitor,
    monitoring: Flow<Boolean>,
    sessionDao: BatterySessionDao,
    private val sampleDao: BatterySampleDao,
    mahPerPercent: Flow<MahPerPercent?>,
) : ViewModel() {
    private val standby = if (charging) flowOf(null) else standbyPerHour(sessionDao, sampleDao, System::currentTimeMillis)

    /** Reads on its own, so the tab is live even while monitoring is off. */
    private val status = flow {
        while (true) {
            emit(monitor.status())
            delay(2_000)
        }
    }

    /** Null until the first reading, and on a device without a battery. */
    val state: StateFlow<LiveState?> =
        combine(status, monitoring, sessionDao.observeAll(), mahPerPercent, standby) { status, on, sessions, scale, standby ->
            status?.let { build(it, on, sessions, scale, standby) }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Refreshed at most every 10 s while the session runs. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val history: StateFlow<List<SampleAverage>> = state
        .map { s -> s?.session?.let { it.startTimestamp to if (s.running) it.endTimestamp / 10_000 * 10_000 else it.endTimestamp } }
        .distinctUntilChanged()
        .mapLatest { range ->
            if (range == null || range.second <= range.first) return@mapLatest emptyList()
            val bucket = ((range.second - range.first) / SPARKLINE_POINTS).coerceAtLeast(5_000)
            sampleDao.averageByTime(range.first, range.second, bucket)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private fun build(
        status: MonitorStatus, monitoring: Boolean, sessions: List<BatterySessionEntity>, mahPerPercent: MahPerPercent?,
        standbyPerHour: Double?,
    ): LiveState {
        val type = if (charging) SessionType.CHARGE else SessionType.DISCHARGE
        val running = status.session?.takeIf { it.charging == charging }
        val runningId = monitor.runningSessionId.value
        val past = sessions.filter { it.type == type && it.id != runningId }
        val session = running?.toEntity(runningId) ?: past.firstOrNull()
        val scale = mahPerPercent?.of(charging)
        val rates = estimateRates(charging, running, pastSessions(past, type), scale, standbyPerHour)
        val soc = status.reading.socPercent
        fun left(rate: Double?) = soc?.let { timeLeftMs(it, charging, rate) }
        return LiveState(
            stats = liveStats(status.reading, status.session, mahPerPercent, health = null),
            status = status.reading.raw.status,
            doubled = status.reading.packMultiplier == 2.0,
            monitoring = monitoring,
            session = session,
            running = running != null,
            percentPerHour = if (running != null) {
                percentPerHour(running, scale)
            } else {
                session?.let { historicalRates(pastSessions(listOf(it), type), scale).combined }
            },
            timeLeft = TimeLeft(left(rates.screenOn), left(rates.screenOff), left(rates.combined)),
            collectingStandby = !charging && rates.screenOff == null,
        )
    }

    private companion object {
        const val SPARKLINE_POINTS = 120
    }
}
