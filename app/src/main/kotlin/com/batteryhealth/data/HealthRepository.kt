package com.batteryhealth.data

import com.batteryhealth.data.db.BatterySampleDao
import com.batteryhealth.data.db.BatterySessionDao
import com.batteryhealth.data.db.BatterySessionEntity
import com.batteryhealth.data.db.SessionType
import com.batteryhealth.domain.health.CapacityEstimate
import com.batteryhealth.domain.health.ChargeOverSoc
import com.batteryhealth.domain.health.CounterDelta
import com.batteryhealth.domain.health.DesignCapacity
import com.batteryhealth.domain.health.HealthSummary
import com.batteryhealth.domain.health.MahPerPercent
import com.batteryhealth.domain.health.PastSession
import com.batteryhealth.domain.health.SanityRatio
import com.batteryhealth.domain.health.ScreenUse
import com.batteryhealth.domain.health.coulombicSanity
import com.batteryhealth.domain.health.counterDelta
import com.batteryhealth.domain.health.StandbySpan
import com.batteryhealth.domain.health.mahPerPercent
import com.batteryhealth.domain.health.standbyPercentPerHour
import com.batteryhealth.domain.health.standbySpans
import com.batteryhealth.domain.health.summarizeHealth
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow

class HealthRepository(sessionDao: BatterySessionDao, design: Flow<DesignCapacity?>) {
    /** Null while the design capacity is unknown. Recomputed when a session or the design capacity changes. */
    val summary: Flow<HealthSummary?> = combine(sessionDao.observeAll(), design) { sessions, capacity ->
        capacity?.let { summarize(sessions, it) }
    }

    /** For the time estimates. */
    val mahPerPercent: Flow<MahPerPercent> = combine(sessionDao.observeAll(), design) { sessions, capacity ->
        mahPerPercent(sessions.take(MEASURED_HISTORY).map { it.overSoc() }, capacity)
    }

    private companion object {
        /** Follows an ageing battery, and is long enough that short sessions do not matter. */
        const val MEASURED_HISTORY = 50
    }
}

/**
 * Screen-off drain in percent per hour, or null while there is too little standby.
 * Reads only samples that are still complete: after 14 days most are deleted, which could hide that the screen was on.
 */
internal fun standbyPerHour(sessionDao: BatterySessionDao, sampleDao: BatterySampleDao, now: () -> Long): Flow<Double?> = flow {
    // A finished session never changes, and one day holds thousands of samples.
    val finished = mutableMapOf<Pair<Long, Long>, List<StandbySpan>>()
    sessionDao.observeAll().collect { sessions ->
        val spans = sessions
            .filter { it.type == SessionType.DISCHARGE && it.startTimestamp > now() - COMPLETE_SAMPLES_MS }
            .flatMap { s ->
                finished.getOrPut(s.id to s.endTimestamp) {
                    finished.keys.removeAll { it.first == s.id }
                    standbySpans(sampleDao.screenPoints(s.startTimestamp, s.endTimestamp))
                }
            }
        emit(standbyPercentPerHour(spans))
    }
}

/** One day less than the clean-up in BatteryMonitorService. */
private const val COMPLETE_SAMPLES_MS = 13 * 86_400_000L

internal fun summarize(sessions: List<BatterySessionEntity>, design: DesignCapacity): HealthSummary = summarizeHealth(
    estimates = capacityEstimates(sessions),
    totalChargeInMah = sessions.filter { it.type == SessionType.CHARGE }.sumOf { it.integratedMah.coerceAtLeast(0.0) },
    design = design,
)

internal fun capacityEstimates(sessions: List<BatterySessionEntity>): List<CapacityEstimate> = sessions.mapNotNull { s ->
    if (s.type != SessionType.CHARGE || s.estimatedCapacityMah == null || s.healthWeight == null) return@mapNotNull null
    CapacityEstimate(s.endTimestamp, s.estimatedCapacityMah, s.estimatedEnergyWh, s.healthWeight)
}

internal fun sanityOf(sessions: List<BatterySessionEntity>): SanityRatio? = coulombicSanity(
    sessions.map { it.overSoc() },
)

/** Read from the stored samples, so sessions from before this feature have it too. */
internal suspend fun counterDelta(sampleDao: BatterySampleDao, session: BatterySessionEntity): CounterDelta? {
    val first = sampleDao.firstCounter(session.startTimestamp, session.endTimestamp) ?: return null
    val last = sampleDao.lastCounter(session.startTimestamp, session.endTimestamp) ?: return null
    return counterDelta(first, last, session.type == SessionType.CHARGE)
}

internal fun BatterySessionEntity.overSoc(): ChargeOverSoc = object : ChargeOverSoc {
    override val charging = type == SessionType.CHARGE
    override val chargeMah = integratedMah
    override val coveredSoc = this@overSoc.coveredSoc
}

/** @param newestFirst sessions of any type, newest first. */
internal fun pastSessions(newestFirst: List<BatterySessionEntity>, type: SessionType): List<PastSession> =
    newestFirst.filter { it.type == type }.take(RATE_HISTORY).map { s ->
        PastSession(
            socChange = if (type == SessionType.CHARGE) s.endSoc - s.startSoc else s.startSoc - s.endSoc,
            durationMs = s.endTimestamp - s.startTimestamp,
            screenOn = ScreenUse(s.screenOnMs, s.screenOnMeasuredMs, s.screenOnMah),
            screenOff = ScreenUse(s.screenOffMs, s.screenOffMeasuredMs, s.screenOffMah),
        )
    }

/** Recent enough to follow the user's habits, long enough to smooth out one odd day. */
private const val RATE_HISTORY = 10
