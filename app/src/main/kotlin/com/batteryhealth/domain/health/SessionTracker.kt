package com.batteryhealth.domain.health

import kotlin.math.abs

/** Use while the screen was in one state. [mah] covers only [measuredMs], so the two give an honest rate. */
data class ScreenUse(val elapsedMs: Long = 0, val measuredMs: Long = 0, val mah: Double = 0.0) {
    operator fun plus(other: ScreenUse) =
        ScreenUse(elapsedMs + other.elapsedMs, measuredMs + other.measuredMs, mah + other.mah)
}

data class SessionSnapshot(
    val startMs: Long,
    val endMs: Long,
    val startSoc: Double,
    val endSoc: Double,
    val totals: SessionTotals,
    val wear: WearStats,
    val screenOn: ScreenUse,
    val screenOff: ScreenUse,
) {
    val charging: Boolean get() = totals.charging
}

/** Splits the stream of readings into charge and discharge sessions. Call from one coroutine at a time. */
class SessionTracker {
    private var active: ActiveSession? = null

    val current: SessionSnapshot? get() = active?.snapshot()

    /** Returns the session that this reading ended, if any. A paused charge (NOT_CHARGING) does not end one. */
    fun add(reading: NormalizedReading): SessionSnapshot? {
        val charging = when (reading.raw.status) {
            ChargeStatus.CHARGING, ChargeStatus.FULL -> true
            ChargeStatus.DISCHARGING -> false
            ChargeStatus.NOT_CHARGING, ChargeStatus.UNKNOWN -> null
        }
        val running = active
        if (running != null && (charging == null || charging == running.charging)) {
            running.add(reading)
            return null
        }
        active = if (charging != null && reading.socPercent != null) {
            ActiveSession(charging, reading, reading.socPercent)
        } else {
            null
        }
        return running?.snapshot()
    }

    fun finish(): SessionSnapshot? = current.also { active = null }

    private class ActiveSession(val charging: Boolean, private val first: NormalizedReading, private val startSoc: Double) {
        private val integrator = SessionIntegrator(charging).apply { add(first) }
        private var last = first
        private var endSoc = startSoc
        private var wear = WearStats()
        private var screenOn = ScreenUse()
        private var screenOff = ScreenUse()

        fun add(reading: NormalizedReading) {
            val before = integrator.totals()
            integrator.add(reading)
            val after = integrator.totals()
            wear = wear.plus(last, reading)
            // Every screen change triggers a sample, so the older sample's screen state holds for the whole step.
            val step = ScreenUse(
                elapsedMs = after.durationMs - before.durationMs,
                measuredMs = (after.durationMs - after.gapMs) - (before.durationMs - before.gapMs),
                mah = after.chargeMah - before.chargeMah,
            )
            if (last.raw.screenOn) screenOn += step else screenOff += step
            endSoc = reading.socPercent ?: endSoc
            last = reading
        }

        fun snapshot() = SessionSnapshot(
            first.raw.timestampMs, last.raw.timestampMs, startSoc, endSoc, integrator.totals(), wear, screenOn, screenOff,
        )
    }
}

private const val MS_PER_HOUR = 3_600_000.0

/** Whole-percent SoC is too coarse for a rate until it has moved this far. */
private const val MIN_SOC_FOR_RATE = 3.0

/** A few seconds of current swing the estimate by hours. */
private const val MIN_MEASURED_MS_FOR_RATE = 60_000L

/** Percent per hour in the session's own direction. Uses current until SoC has moved enough to be precise. */
fun percentPerHour(session: SessionSnapshot, design: DesignCapacity?): Double? {
    val totals = session.totals
    val socChange = abs(session.endSoc - session.startSoc)
    if (socChange >= MIN_SOC_FOR_RATE && totals.durationMs > 0) {
        val signed = (session.endSoc - session.startSoc) * if (session.charging) 1 else -1
        return signed * MS_PER_HOUR / totals.durationMs
    }
    return currentBasedRate(totals.chargeMah, totals.durationMs - totals.gapMs, design)
}

private fun currentBasedRate(mah: Double, measuredMs: Long, design: DesignCapacity?): Double? {
    if (design == null || measuredMs < MIN_MEASURED_MS_FOR_RATE) return null
    return mah * MS_PER_HOUR / measuredMs / design.mah * 100
}

/** Percent per hour in the session's own direction, split by screen state. */
data class Rates(val screenOn: Double? = null, val screenOff: Double? = null, val combined: Double? = null) {
    fun orElse(other: Rates) =
        Rates(screenOn ?: other.screenOn, screenOff ?: other.screenOff, combined ?: other.combined)
}

fun currentRates(session: SessionSnapshot, design: DesignCapacity?) = Rates(
    screenOn = currentBasedRate(session.screenOn.mah, session.screenOn.measuredMs, design),
    screenOff = currentBasedRate(session.screenOff.mah, session.screenOff.measuredMs, design),
    combined = percentPerHour(session, design),
)

/** A stored session; [socChange] is positive in its own direction. */
data class PastSession(val socChange: Double, val durationMs: Long, val screenOn: ScreenUse, val screenOff: ScreenUse)

/** Typical rates over past sessions of one direction. Long sessions count more than short ones. */
fun historicalRates(sessions: List<PastSession>, design: DesignCapacity?): Rates {
    val on = sessions.fold(ScreenUse()) { sum, s -> sum + s.screenOn }
    val off = sessions.fold(ScreenUse()) { sum, s -> sum + s.screenOff }
    val soc = sessions.sumOf { it.socChange }
    val durationMs = sessions.sumOf { it.durationMs }
    return Rates(
        screenOn = currentBasedRate(on.mah, on.measuredMs, design),
        screenOff = currentBasedRate(off.mah, off.measuredMs, design),
        combined = if (soc >= MIN_SOC_FOR_RATE && durationMs > 0) soc * MS_PER_HOUR / durationMs else null,
    )
}

/** An idle phone with the screen off can really last a week; beyond this the rate is only noise. */
private const val MAX_HOURS_LEFT = 400

/** Time to full or empty, or null when the rate is too low to mean anything. */
fun timeLeftMs(soc: Double, charging: Boolean, percentPerHour: Double?): Long? {
    val remaining = if (charging) 100 - soc else soc
    if (percentPerHour == null || percentPerHour <= 0 || remaining <= 0) return null
    return (remaining / percentPerHour * MS_PER_HOUR).toLong().takeIf { it < MAX_HOURS_LEFT * MS_PER_HOUR }
}
