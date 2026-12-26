package com.batteryhealth.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.batteryhealth.data.counterDelta
import com.batteryhealth.data.db.BatterySampleDao
import com.batteryhealth.data.db.BatterySessionDao
import com.batteryhealth.data.db.BatterySessionEntity
import com.batteryhealth.data.db.SampleAverage
import com.batteryhealth.domain.health.CounterDelta
import com.batteryhealth.domain.health.DesignCapacity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HistoryState(val sessions: List<BatterySessionEntity>, val runningId: Long)

class HistoryViewModel(private val sessionDao: BatterySessionDao, runningId: Flow<Long>) : ViewModel() {
    val state: StateFlow<HistoryState?> = combine(sessionDao.observeAll(), runningId, ::HistoryState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Health updates by itself, because it is computed from the sessions that are left. */
    fun setDeleted(id: Long, deleted: Boolean) {
        viewModelScope.launch { sessionDao.setDeleted(id, deleted) }
    }
}

data class SessionDetailState(val session: BatterySessionEntity, val running: Boolean, val design: DesignCapacity?)

class SessionDetailViewModel(
    private val id: Long,
    private val sessionDao: BatterySessionDao,
    private val sampleDao: BatterySampleDao,
    runningId: Flow<Long>,
    design: Flow<DesignCapacity?>,
) : ViewModel() {
    val state: StateFlow<SessionDetailState?> =
        combine(sessionDao.observe(id), runningId, design) { session, running, capacity ->
            session?.let { SessionDetailState(it, it.id == running, capacity) }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** x is minutes since the session started. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val samples: StateFlow<List<SampleAverage>> = state
        .map { s -> s?.session?.let { it.startTimestamp to it.endTimestamp } }
        .distinctUntilChanged()
        .mapLatest { range ->
            if (range == null) return@mapLatest emptyList()
            val bucket = ((range.second - range.first) / MAX_POINTS).coerceAtLeast(5_000)
            sampleDao.averageByTime(range.first, range.second, bucket).map { it.copy(x = it.x * bucket / 60_000) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Null while loading, and on a phone without a charge counter. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val counter: StateFlow<CounterDelta?> = state
        .map { it?.session }
        .distinctUntilChanged()
        .mapLatest { it?.let { session -> counterDelta(sampleDao, session) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setDeleted(deleted: Boolean) {
        viewModelScope.launch { sessionDao.setDeleted(id, deleted) }
    }

    private companion object {
        const val MAX_POINTS = 240
    }
}
