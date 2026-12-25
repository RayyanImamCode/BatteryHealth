package com.batteryhealth.data

import com.batteryhealth.data.db.BatterySessionDao
import com.batteryhealth.data.db.BatterySessionEntity
import com.batteryhealth.data.db.SessionType
import com.batteryhealth.domain.health.CapacityEstimate
import com.batteryhealth.domain.health.ChargeOverSoc
import com.batteryhealth.domain.health.DesignCapacity
import com.batteryhealth.domain.health.HealthSummary
import com.batteryhealth.domain.health.PastSession
import com.batteryhealth.domain.health.Rates
import com.batteryhealth.domain.health.SanityRatio
import com.batteryhealth.domain.health.ScreenUse
import com.batteryhealth.domain.health.coulombicSanity
import com.batteryhealth.domain.health.historicalRates
import com.batteryhealth.domain.health.summarizeHealth
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

class HealthRepository(sessionDao: BatterySessionDao, design: Flow<DesignCapacity?>) {
    /** Null while the design capacity is unknown. Recomputed when a session or the design capacity changes. */
    val summary: Flow<HealthSummary?> = combine(sessionDao.observeAll(), design) { sessions, capacity ->
        capacity?.let { summarize(sessions, it) }
    }
}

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
    sessions.map { s ->
        object : ChargeOverSoc {
            override val charging = s.type == SessionType.CHARGE
            override val chargeMah = s.integratedMah
            override val coveredSoc = s.coveredSoc
        }
    },
)

/** @param newestFirst sessions of any type, newest first. */
internal fun typicalRates(newestFirst: List<BatterySessionEntity>, type: SessionType, design: DesignCapacity?): Rates =
    historicalRates(
        newestFirst.filter { it.type == type }.take(RATE_HISTORY).map { s ->
            PastSession(
                socChange = if (type == SessionType.CHARGE) s.endSoc - s.startSoc else s.startSoc - s.endSoc,
                durationMs = s.endTimestamp - s.startTimestamp,
                screenOn = ScreenUse(s.screenOnMs, s.screenOnMeasuredMs, s.screenOnMah),
                screenOff = ScreenUse(s.screenOffMs, s.screenOffMeasuredMs, s.screenOffMah),
            )
        },
        design,
    )

/** Recent enough to follow the user's habits, long enough to smooth out one odd day. */
private const val RATE_HISTORY = 10
