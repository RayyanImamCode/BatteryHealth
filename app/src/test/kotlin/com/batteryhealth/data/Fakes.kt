package com.batteryhealth.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.batteryhealth.data.db.BatterySampleDao
import com.batteryhealth.data.db.BatterySampleEntity
import com.batteryhealth.data.db.BatterySessionDao
import com.batteryhealth.data.db.BatterySessionEntity
import com.batteryhealth.data.db.InternalResistanceSampleDao
import com.batteryhealth.data.db.InternalResistanceSampleEntity
import com.batteryhealth.data.db.SampleAverage
import com.batteryhealth.domain.health.CounterPoint
import com.batteryhealth.domain.health.ScreenPoint
import com.batteryhealth.domain.health.VoltagePoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** In memory: on Windows the real file store cannot replace its file, so a second write fails. */
class InMemoryDataStore : DataStore<Preferences> {
    override val data = MutableStateFlow(emptyPreferences())
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        transform(data.value).also { data.value = it }
}

class FakeSampleDao : BatterySampleDao {
    val rows = mutableListOf<BatterySampleEntity>()
    override suspend fun insert(sample: BatterySampleEntity): Long = rows.add(sample).let { rows.size.toLong() }
    override suspend fun between(fromMs: Long, toMs: Long) = rows.filter { it.timestamp in fromMs..toMs }
    override suspend fun page(afterId: Long, limit: Int) = rows.filter { it.id > afterId }.take(limit)
    override suspend fun averageByTime(fromMs: Long, toMs: Long, bucketMs: Long) = emptyList<SampleAverage>()
    override suspend fun averageBySoc(fromMs: Long, toMs: Long) = emptyList<SampleAverage>()
    override suspend fun firstCounter(fromMs: Long, toMs: Long) = counters(fromMs, toMs).firstOrNull()
    override suspend fun lastCounter(fromMs: Long, toMs: Long) = counters(fromMs, toMs).lastOrNull()
    private suspend fun counters(fromMs: Long, toMs: Long) =
        between(fromMs, toMs).mapNotNull { s -> s.chargeCounterUah?.let { CounterPoint(s.level!!, it) } }
    override suspend fun screenPoints(fromMs: Long, toMs: Long) =
        between(fromMs, toMs).map { ScreenPoint(it.timestamp, it.level!!, it.status, it.screenOn) }
    override suspend fun latestVoltages(limit: Int) = emptyList<VoltagePoint>()
    override suspend fun downsample(beforeMs: Long, bucketMs: Long) = Unit
}

class FakeSessionDao : BatterySessionDao {
    val rows = MutableStateFlow<List<BatterySessionEntity>>(emptyList())
    override suspend fun insert(session: BatterySessionEntity): Long {
        val id = rows.value.size + 1L
        rows.value += session.copy(id = id)
        return id
    }
    override suspend fun update(session: BatterySessionEntity) {
        rows.value = rows.value.map { if (it.id == session.id) session else it }
    }
    override fun observeAll() = rows.map { all -> all.filter { !it.userDeleted } }
    override fun observe(id: Long) = rows.map { all -> all.find { it.id == id } }
    override suspend fun setDeleted(id: Long, deleted: Boolean) {
        rows.value = rows.value.map { if (it.id == id) it.copy(userDeleted = deleted) else it }
    }
}

class FakeResistanceDao : InternalResistanceSampleDao {
    val rows = MutableStateFlow<List<InternalResistanceSampleEntity>>(emptyList())
    override suspend fun insert(sample: InternalResistanceSampleEntity): Long {
        rows.value += sample
        return rows.value.size.toLong()
    }
    override fun observeAll() = rows
}
