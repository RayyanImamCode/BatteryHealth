package com.batteryhealth.data

import android.util.Log
import com.batteryhealth.data.db.BatterySampleDao
import com.batteryhealth.data.db.BatterySampleEntity
import com.batteryhealth.data.db.BatterySessionDao
import com.batteryhealth.data.db.BatterySessionEntity
import com.batteryhealth.data.db.InternalResistanceSampleDao
import com.batteryhealth.data.db.InternalResistanceSampleEntity
import com.batteryhealth.data.db.SessionType
import com.batteryhealth.domain.health.HealthSummary
import com.batteryhealth.domain.health.LiveStats
import com.batteryhealth.domain.health.MahPerPercent
import com.batteryhealth.domain.health.NormalizedReading
import com.batteryhealth.domain.health.SensorNormalizer
import com.batteryhealth.domain.health.SensorSettings
import com.batteryhealth.domain.health.SessionSnapshot
import com.batteryhealth.domain.health.SessionTracker
import com.batteryhealth.domain.health.internalResistanceMohm
import com.batteryhealth.domain.health.liveStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A reading together with the session that is running, if monitoring is on. */
data class MonitorStatus(val reading: NormalizedReading, val session: SessionSnapshot?)

/** Reads the battery, tracks sessions and stores both. Safe to call from several coroutines. */
class BatteryMonitor(
    private val dataSource: BatteryDataSource,
    private val normalizer: SensorNormalizer,
    private val settingsStore: SensorSettingsStore,
    private val sampleDao: BatterySampleDao,
    private val sessionDao: BatterySessionDao,
    private val resistanceDao: InternalResistanceSampleDao,
    private val health: StateFlow<HealthSummary?>,
    private val mahPerPercent: StateFlow<MahPerPercent?>,
) {
    private val mutex = Mutex()
    private val tracker = SessionTracker()
    private var previous: NormalizedReading? = null
    private var lastSavedMs = 0L

    private val _runningSessionId = MutableStateFlow(0L)

    /** Row of the running session, or 0 while there is none or it is not stored yet. */
    val runningSessionId: StateFlow<Long> = _runningSessionId.asStateFlow()

    private val _live = MutableStateFlow<LiveStats?>(null)
    val live: StateFlow<LiveStats?> = _live.asStateFlow()

    /** Reads without storing a sample, for Diagnostics. */
    suspend fun peek(): NormalizedReading? = mutex.withLock { read() }

    /** Like [peek], plus the running session. */
    suspend fun status(): MonitorStatus? = mutex.withLock { read()?.let { MonitorStatus(it, tracker.current) } }

    /** Ends the running session first, so one session never mixes two unit, sign or cell settings. */
    suspend fun changeSettings(transform: (SensorSettings) -> SensorSettings) = mutex.withLock {
        val old = settingsStore.settings.first()
        if (transform(old) == old) return@withLock
        closeSession()
        settingsStore.update(transform)
    }

    suspend fun record(): NormalizedReading? = mutex.withLock {
        val reading = read() ?: return null
        sampleDao.insert(reading.toEntity())
        previous?.let { internalResistanceMohm(it, reading) }?.let {
            resistanceDao.insert(
                InternalResistanceSampleEntity(
                    timestamp = reading.raw.timestampMs, soc = reading.socPercent!!, tempC = reading.tempC!!, rIntMohm = it,
                ),
            )
        }
        previous = reading

        val ended = tracker.add(reading)
        if (ended != null) {
            save(ended)
            _runningSessionId.value = 0
        }
        val session = tracker.current
        if (session != null) {
            if (session.startMs == session.endMs) lastSavedMs = session.startMs
            if (session.endMs - lastSavedMs >= SAVE_INTERVAL_MS) save(session)
        }
        _live.value = liveStats(reading, session, mahPerPercent.value, health.value)
        reading
    }

    /** Stores the running session and forgets it, so time without monitoring is never counted. */
    suspend fun finish() = mutex.withLock {
        closeSession()
        _live.value = null
    }

    private suspend fun closeSession() {
        tracker.finish()?.let { save(it) }
        _runningSessionId.value = 0
        previous = null
    }

    private suspend fun read(): NormalizedReading? {
        val raw = withContext(Dispatchers.IO) { dataSource.read() } ?: return null
        val reading = normalizer.normalize(raw, settingsStore.settings.first())
        if (reading.learnedScale != null || reading.learnedPolarity != null) {
            settingsStore.update {
                it.copy(
                    calibratedScale = reading.learnedScale ?: it.calibratedScale,
                    calibratedPolarity = reading.learnedPolarity ?: it.calibratedPolarity,
                )
            }
        }
        Log.d(
            "BATTERY_SENSOR",
            "rawV=${raw.rawVoltage} preciseV=${raw.preciseVoltage} rawI=${raw.rawCurrent} status=${raw.status} " +
                "mV=${reading.voltage.millivolts} mA=${reading.currentMa} W=${reading.powerW} soc=${reading.socPercent}",
        )
        return reading
    }

    /** Sessions under a minute are noise, for example a plug that bounces. */
    private suspend fun save(session: SessionSnapshot) {
        if (session.totals.durationMs < SAVE_INTERVAL_MS) return
        val id = _runningSessionId.value
        val entity = session.toEntity(id)
        if (id == 0L) _runningSessionId.value = sessionDao.insert(entity) else sessionDao.update(entity)
        lastSavedMs = session.endMs
    }

    private companion object {
        const val SAVE_INTERVAL_MS = 60_000L
    }
}

private fun NormalizedReading.toEntity() = BatterySampleEntity(
    timestamp = raw.timestampMs,
    level = socPercent,
    status = raw.status,
    rawVoltage = raw.rawVoltage,
    normalizedVoltageMv = voltage.millivolts,
    rawCurrent = raw.rawCurrent,
    normalizedCurrentMa = currentMa,
    powerW = powerW,
    tempC = tempC,
    screenOn = raw.screenOn,
    chargeCounterUah = raw.chargeCounterUah,
    plugType = raw.plugType,
    // Not the flag: it is also set when a precise source replaced the truncated value.
    isTruncatedVoltage = voltage.lowPrecision,
)

internal fun SessionSnapshot.toEntity(id: Long): BatterySessionEntity {
    val estimate = totals.capacityEstimate(endMs)
    return BatterySessionEntity(
        id = id,
        type = if (charging) SessionType.CHARGE else SessionType.DISCHARGE,
        startTimestamp = startMs,
        endTimestamp = endMs,
        startSoc = startSoc,
        endSoc = endSoc,
        integratedMah = totals.chargeMah,
        integratedWh = totals.energyWh,
        peakW = totals.peakW,
        peakTempC = totals.peakTempC,
        avgCurrentMa = totals.avgCurrentMa,
        gapRatio = totals.gapRatio,
        coveredSoc = totals.coveredSoc,
        qualifyingForHealth = totals.qualifiesForHealth,
        healthWeight = estimate?.weight,
        estimatedCapacityMah = estimate?.capacityMah,
        estimatedEnergyWh = estimate?.energyWh,
        chargingAbove35Ms = wear.chargingAbove35Ms,
        chargingAbove40Ms = wear.chargingAbove40Ms,
        above80SocMs = wear.above80SocMs,
        screenOnMs = screenOn.elapsedMs,
        screenOnMeasuredMs = screenOn.measuredMs,
        screenOnMah = screenOn.mah,
        screenOffMs = screenOff.elapsedMs,
        screenOffMeasuredMs = screenOff.measuredMs,
        screenOffMah = screenOff.mah,
    )
}
