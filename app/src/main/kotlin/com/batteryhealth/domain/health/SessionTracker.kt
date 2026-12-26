package com.batteryhealth.domain.health

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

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
    /** Recent current, positive in the session's direction. While discharging it covers screen-on time only. */
    val emaMa: Double? = null,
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
        private val ema = CurrentAverage()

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
            // Samples with the screen off only exist while the phone is briefly awake, so they read far too high.
            if (charging || last.raw.screenOn) ema.add(step)
            endSoc = reading.socPercent ?: endSoc
            last = reading
        }

        fun snapshot() = SessionSnapshot(
            first.raw.timestampMs, last.raw.timestampMs, startSoc, endSoc, integrator.totals(), wear, screenOn, screenOff,
            emaMa = ema.valueMa,
        )
    }
}

/** Average current that forgets old use over about [TIME_CONSTANT_MS], whatever the time between samples. */
private class CurrentAverage {
    private var weighted = 0.0
    private var weight = 0.0
    private var measuredMs = 0L

    fun add(step: ScreenUse) {
        if (step.measuredMs <= 0) return
        val keep = exp(-step.measuredMs / TIME_CONSTANT_MS)
        weighted = weighted * keep + step.mah * MS_PER_HOUR / step.measuredMs * (1 - keep)
        weight = weight * keep + (1 - keep)
        measuredMs += step.measuredMs
    }

    /** Null until there is enough data. Dividing by [weight] makes it a plain average at first. */
    val valueMa: Double? get() = if (measuredMs < MIN_MEASURED_MS_FOR_RATE) null else weighted / weight

    private companion object {
        const val TIME_CONSTANT_MS = 5 * 60_000.0
    }
}

private const val MS_PER_HOUR = 3_600_000.0

/** A few seconds of current swing the estimate by hours. */
private const val MIN_MEASURED_MS_FOR_RATE = 60_000L

/**
 * Average percent per hour in the session's own direction. Uses current until SoC has moved enough to be precise.
 * @param mahPerPercent from [MahPerPercent] for this direction
 */
fun percentPerHour(session: SessionSnapshot, mahPerPercent: Double?): Double? {
    val totals = session.totals
    val socChange = abs(session.endSoc - session.startSoc)
    if (socChange >= MIN_SOC_FOR_RATE && totals.durationMs > 0) {
        val signed = (session.endSoc - session.startSoc) * if (session.charging) 1 else -1
        return signed * MS_PER_HOUR / totals.durationMs
    }
    return currentBasedRate(totals.chargeMah, totals.durationMs - totals.gapMs, mahPerPercent)
}

/** Percent per hour at the current of the last minutes. */
fun livePercentPerHour(session: SessionSnapshot, mahPerPercent: Double?): Double? =
    if (session.emaMa == null || mahPerPercent == null) null else session.emaMa / mahPerPercent

private fun currentBasedRate(use: ScreenUse, mahPerPercent: Double?): Double? =
    currentBasedRate(use.mah, use.measuredMs, mahPerPercent)

private fun currentBasedRate(mah: Double, measuredMs: Long, mahPerPercent: Double?): Double? {
    if (mahPerPercent == null || measuredMs < MIN_MEASURED_MS_FOR_RATE) return null
    return mah * MS_PER_HOUR / measuredMs / mahPerPercent
}

/** Percent per hour in the session's own direction, split by screen state. */
data class Rates(val screenOn: Double? = null, val screenOff: Double? = null, val combined: Double? = null)

/** A stored session; [socChange] is positive in its own direction. */
data class PastSession(val socChange: Double, val durationMs: Long, val screenOn: ScreenUse, val screenOff: ScreenUse)

/** Typical rates over past sessions of one direction. Long sessions count more than short ones. */
fun historicalRates(sessions: List<PastSession>, mahPerPercent: Double?): Rates {
    val soc = sessions.sumOf { it.socChange }
    val durationMs = sessions.sumOf { it.durationMs }
    return Rates(
        screenOn = currentBasedRate(sessions.fold(ScreenUse()) { sum, s -> sum + s.screenOn }, mahPerPercent),
        screenOff = currentBasedRate(sessions.fold(ScreenUse()) { sum, s -> sum + s.screenOff }, mahPerPercent),
        combined = if (soc >= MIN_SOC_FOR_RATE && durationMs > 0) soc * MS_PER_HOUR / durationMs else null,
    )
}

/**
 * Rates for the time estimates of one direction.
 * @param session the running session of this direction, if any
 * @param standbyPerHour from [standbyPercentPerHour]. Discharging with the screen off uses nothing else, because
 * current samples exist only while the phone is briefly awake.
 */
fun estimateRates(
    charging: Boolean, session: SessionSnapshot?, past: List<PastSession>, mahPerPercent: Double?, standbyPerHour: Double?,
): Rates {
    val history = historicalRates(past, mahPerPercent)
    val live = session?.let { livePercentPerHour(it, mahPerPercent) }
    val average = session?.let { percentPerHour(it, mahPerPercent) }
    if (!charging) return Rates(live ?: history.screenOn, standbyPerHour, average ?: history.combined)
    return Rates(
        screenOn = session?.let { currentBasedRate(it.screenOn, mahPerPercent) } ?: history.screenOn,
        screenOff = session?.let { currentBasedRate(it.screenOff, mahPerPercent) } ?: history.screenOff,
        combined = live ?: average ?: history.combined,
    )
}

/** An idle phone with the screen off can really last a week; beyond this the rate is only noise. */
private const val MAX_HOURS_LEFT = 400

/** Time to full or empty, or null when the rate is too low to mean anything. */
fun timeLeftMs(soc: Double, charging: Boolean, percentPerHour: Double?): Long? {
    val remaining = if (charging) 100 - soc else soc
    if (percentPerHour == null || percentPerHour <= 0 || remaining <= 0) return null
    val hours = if (charging) hoursToFull(soc, percentPerHour) else remaining / percentPerHour
    return (hours * MS_PER_HOUR).toLong().takeIf { it < MAX_HOURS_LEFT * MS_PER_HOUR }
}

/**
 * Charging holds its speed until the battery accepts less, then slows down (constant current, then constant voltage).
 * The accepted speed is assumed to fall in a straight line from 1C (100 %/h) at 80% to 0.1C at 100%, so a fast charge
 * slows from 80% on and a slow one hardly at all. A battery that already slows down is not slowed twice.
 */
private fun hoursToFull(soc: Double, percentPerHour: Double): Double {
    val fall = (TAPER_START_RATE - TAPER_END_RATE) / (100 - TAPER_FROM_SOC)
    fun accepted(at: Double) = TAPER_START_RATE - fall * (at - TAPER_FROM_SOC)
    val knee = (TAPER_FROM_SOC + (TAPER_START_RATE - percentPerHour) / fall).coerceIn(TAPER_FROM_SOC, 100.0)
    val steady = (knee - soc).coerceAtLeast(0.0) / percentPerHour
    // Integral of dSoC / accepted(SoC) over the part that slows down.
    return steady + ln(accepted(maxOf(soc, knee)) / TAPER_END_RATE) / fall
}

private const val TAPER_FROM_SOC = 80.0
private const val TAPER_START_RATE = 100.0
private const val TAPER_END_RATE = 10.0
