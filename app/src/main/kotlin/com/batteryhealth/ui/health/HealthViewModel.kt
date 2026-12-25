package com.batteryhealth.ui.health

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.batteryhealth.data.BatteryMonitor
import com.batteryhealth.data.capacityEstimates
import com.batteryhealth.data.db.BatterySampleDao
import com.batteryhealth.data.db.BatterySessionDao
import com.batteryhealth.data.db.BatterySessionEntity
import com.batteryhealth.data.db.InternalResistanceSampleDao
import com.batteryhealth.data.db.InternalResistanceSampleEntity
import com.batteryhealth.data.db.SampleAverage
import com.batteryhealth.data.db.SessionType
import com.batteryhealth.data.sanityOf
import com.batteryhealth.data.summarize
import com.batteryhealth.domain.health.DesignCapacity
import com.batteryhealth.domain.health.HealthSummary
import com.batteryhealth.domain.health.RawBatteryReading
import com.batteryhealth.domain.health.SanityRatio
import com.batteryhealth.domain.health.TrendPoint
import com.batteryhealth.domain.health.WearStats
import com.batteryhealth.domain.health.dailyMedians
import com.batteryhealth.domain.health.healthTrend
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

data class HealthState(
    /** Null while the design capacity is unknown. */
    val summary: HealthSummary?,
    val trend: List<TrendPoint>,
    val sanity: SanityRatio?,
    val wear: WearStats,
    val resistanceByDay: List<Pair<LocalDate, Double>>,
    /** Raw cycle count and charge counter. */
    val raw: RawBatteryReading?,
    val profiles: List<BatterySessionEntity>,
    val selectedProfile: Long?,
)

class HealthViewModel(
    private val monitor: BatteryMonitor,
    sessionDao: BatterySessionDao,
    resistanceDao: InternalResistanceSampleDao,
    private val sampleDao: BatterySampleDao,
    design: Flow<DesignCapacity?>,
) : ViewModel() {
    private val raw = flow {
        while (true) {
            emit(monitor.peek()?.raw)
            delay(10_000)
        }
    }
    private val selected = MutableStateFlow<Long?>(null)

    /** Null until loaded. */
    val state: StateFlow<HealthState?> =
        combine(sessionDao.observeAll(), resistanceDao.observeAll(), design, raw, selected, ::build)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val profile: StateFlow<List<SampleAverage>> = state
        .map { s -> s?.profiles?.find { it.id == s.selectedProfile }?.let { it.startTimestamp to it.endTimestamp } }
        .distinctUntilChanged()
        .mapLatest { range -> range?.let { sampleDao.averageBySoc(it.first, it.second) }.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun selectProfile(id: Long) {
        selected.value = id
    }

    private fun build(
        sessions: List<BatterySessionEntity>,
        resistances: List<InternalResistanceSampleEntity>,
        design: DesignCapacity?,
        raw: RawBatteryReading?,
        selected: Long?,
    ): HealthState {
        val profiles = sessions
            .filter { it.type == SessionType.CHARGE && it.endSoc - it.startSoc >= MIN_PROFILE_SOC }
            .take(MAX_PROFILES)
        return HealthState(
            summary = design?.let { summarize(sessions, it) },
            trend = design?.let { healthTrend(capacityEstimates(sessions), it) }.orEmpty(),
            sanity = sanityOf(sessions),
            wear = WearStats(
                chargingAbove35Ms = sessions.sumOf { it.chargingAbove35Ms },
                chargingAbove40Ms = sessions.sumOf { it.chargingAbove40Ms },
                above80SocMs = sessions.sumOf { it.above80SocMs },
            ),
            resistanceByDay = dailyMedians(resistances.map { it.timestamp to it.rIntMohm }, ZoneId.systemDefault()),
            raw = raw,
            profiles = profiles,
            selectedProfile = (profiles.find { it.id == selected } ?: profiles.firstOrNull())?.id,
        )
    }

    private companion object {
        const val MIN_PROFILE_SOC = 5.0
        const val MAX_PROFILES = 5
    }
}
