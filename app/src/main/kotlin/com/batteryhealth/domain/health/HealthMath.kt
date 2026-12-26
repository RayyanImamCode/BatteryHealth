package com.batteryhealth.domain.health

import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

enum class Provenance { REPORTED, CALCULATED, ESTIMATED }

data class DesignCapacity(val mah: Double, val wh: Double?) {
    init {
        require(mah > 0) { "design mAh must be positive" }
        require(wh == null || wh > 0) { "design Wh must be positive" }
    }
}

/** Full capacity implied by one qualifying charge session. */
data class CapacityEstimate(
    val timestampMs: Long,
    val capacityMah: Double,
    /** Null when the session's voltage was too coarse for energy. */
    val energyWh: Double?,
    val weight: Double,
)

/** [percent] can exceed 100: cells are often made slightly above their nominal capacity. */
data class SohEstimate(
    val percent: Double,
    /** Null with a single session, where spread is unknown. */
    val standardError: Double?,
    val sessionsUsed: Int,
    val sessionsRejected: Int,
)

data class ConfidenceGate(val qualifyingSessions: Int, val efc: Double) {
    val missingSessions: Int get() = (MIN_SESSIONS - qualifyingSessions).coerceAtLeast(0)
    val lowAccuracy: Boolean get() = missingSessions > 0 || efc < MIN_EFC
    val provenance: Provenance get() = if (lowAccuracy) Provenance.ESTIMATED else Provenance.CALCULATED

    /** Banner text, or null once accuracy is good enough. */
    val warning: String?
        get() {
            if (!lowAccuracy) return null
            val needed = if (missingSessions > 0) {
                "$missingSessions more qualifying ${if (missingSessions == 1) "charge" else "charges"}"
            } else {
                // Rounded up so it never says 0.0; the epsilon hides floating-point noise.
                String.format(Locale.ROOT, "%.1f more EFC", ceil((MIN_EFC - efc) * 10 - 1e-9) / 10)
            }
            return "Low accuracy — $needed needed (minimum 5 sessions >= 25% SoC and 3.0 EFC)."
        }

    companion object {
        const val MIN_SESSIONS = 5
        const val MIN_EFC = 3.0
    }
}

/**
 * There is no health figure from energy: charging voltage lies above nominal and a partial charge covers only part of
 * the voltage curve, so energy in over design energy reads too high.
 */
data class HealthSummary(
    val sohCharge: SohEstimate?,
    val gate: ConfidenceGate,
    /** SoH points per 30 days. Null while [gate] reports low accuracy. */
    val trendPerMonth: Double?,
)

/** @param totalChargeInMah charge from all charge sessions, including those too small to qualify. */
fun summarizeHealth(
    estimates: List<CapacityEstimate>,
    totalChargeInMah: Double,
    design: DesignCapacity,
): HealthSummary {
    val gate = ConfidenceGate(estimates.size, equivalentFullCycles(totalChargeInMah, design))
    val chargePoints = estimates.map { SohPoint(it.timestampMs, it.capacityMah / design.mah * 100, it.weight) }
    return HealthSummary(
        sohCharge = estimateSoh(chargePoints),
        gate = gate,
        trendPerMonth = if (gate.lowAccuracy) null else slopePerMonth(rejectOutliers(chargePoints)),
    )
}

fun equivalentFullCycles(totalChargeInMah: Double, design: DesignCapacity): Double = abs(totalChargeInMah) / design.mah

internal data class SohPoint(val timestampMs: Long, val percent: Double, val weight: Double)

private fun estimateSoh(points: List<SohPoint>): SohEstimate? {
    val kept = rejectOutliers(points)
    if (kept.isEmpty()) return null
    val mean = weightedMean(kept)
    return SohEstimate(mean, weightedStandardError(kept, mean), kept.size, points.size - kept.size)
}

/**
 * Median Absolute Deviation filter, active from 5 points. The 1% floor stops it from rejecting harmless
 * differences when most points are nearly identical and the MAD is close to zero.
 */
internal fun rejectOutliers(points: List<SohPoint>): List<SohPoint> {
    if (points.size < ConfidenceGate.MIN_SESSIONS) return points
    val center = median(points.map { it.percent })
    val mad = median(points.map { abs(it.percent - center) })
    val limit = maxOf(3 * 1.4826 * mad, 0.01 * center)
    return points.filter { abs(it.percent - center) <= limit }
}

internal fun weightedMean(points: List<SohPoint>): Double =
    points.sumOf { it.weight * it.percent } / points.sumOf { it.weight }

/** Unbiased weighted variance, scaled by the effective number of points. */
internal fun weightedStandardError(points: List<SohPoint>, mean: Double): Double? {
    if (points.size < 2) return null
    val sum = points.sumOf { it.weight }
    val sumSquares = points.sumOf { it.weight * it.weight }
    val variance = points.sumOf { it.weight * (it.percent - mean) * (it.percent - mean) } / (sum - sumSquares / sum)
    return sqrt(variance * sumSquares) / sum
}

/** Weighted least-squares slope. Null when all points share one timestamp. */
internal fun slopePerMonth(points: List<SohPoint>): Double? {
    if (points.isEmpty()) return null
    val origin = points.first().timestampMs
    fun months(p: SohPoint) = (p.timestampMs - origin) / MS_PER_MONTH
    val meanX = points.sumOf { it.weight * months(it) } / points.sumOf { it.weight }
    val meanY = weightedMean(points)
    val spread = points.sumOf { it.weight * (months(it) - meanX) * (months(it) - meanX) }
    if (spread == 0.0) return null
    return points.sumOf { it.weight * (months(it) - meanX) * (it.percent - meanY) } / spread
}

private const val MS_PER_MONTH = 30.0 * 24 * 3_600_000

/** One qualifying session on the health chart. [mean] is null when the session was rejected as an outlier. */
data class TrendPoint(
    val timestampMs: Long,
    val percent: Double,
    val mean: Double?,
    /** 0 while only one session is in the window, where spread is unknown. */
    val standardError: Double,
)

/** Weighted mean and standard error over the latest [TREND_WINDOW] accepted sessions, at each session. */
fun healthTrend(estimates: List<CapacityEstimate>, design: DesignCapacity): List<TrendPoint> {
    val points = estimates.sortedBy { it.timestampMs }
        .map { SohPoint(it.timestampMs, it.capacityMah / design.mah * 100, it.weight) }
    val accepted = rejectOutliers(points).toSet()
    val window = ArrayDeque<SohPoint>()
    return points.map { point ->
        if (point !in accepted) return@map TrendPoint(point.timestampMs, point.percent, null, 0.0)
        window.addLast(point)
        if (window.size > TREND_WINDOW) window.removeFirst()
        val mean = weightedMean(window)
        TrendPoint(point.timestampMs, point.percent, mean, weightedStandardError(window, mean) ?: 0.0)
    }
}

private const val TREND_WINDOW = 5

/** Charge and the SoC change it was measured over, both positive in the session's own direction. */
interface ChargeOverSoc {
    val charging: Boolean
    val chargeMah: Double
    val coveredSoc: Double
}

data class SanityRatio(val eta: Double) {
    val warning: Boolean get() = eta !in 0.90..1.08
}

/**
 * Discharge over charge, each per percent of SoC. This equals Q_out / Q_in for matching SoC swings, and it does not
 * raise a false alarm just because the phone is currently fuller or emptier than when logging began.
 * Null until both directions cover at least 25% SoC.
 */
fun coulombicSanity(sessions: List<ChargeOverSoc>): SanityRatio? {
    val (charges, discharges) = sessions.partition { it.charging }
    val inPerSoc = chargePerSoc(charges, SessionTotals.MIN_QUALIFYING_SOC) ?: return null
    val outPerSoc = chargePerSoc(discharges, SessionTotals.MIN_QUALIFYING_SOC) ?: return null
    return if (inPerSoc > 0) SanityRatio(outPerSoc / inPerSoc) else null
}

private fun chargePerSoc(sessions: List<ChargeOverSoc>, minSoc: Double): Double? {
    val soc = sessions.sumOf { it.coveredSoc }
    return if (soc < minSoc) null else sessions.sumOf { it.chargeMah } / soc
}

/** Whole-percent SoC is too coarse to divide by until it has moved this far. */
const val MIN_SOC_FOR_RATE = 3.0

/** mAh per percent of SoC, or null while [soc] is too small to divide by. */
fun perPercent(mah: Double, soc: Double): Double? = if (soc >= MIN_SOC_FOR_RATE) mah / soc else null

/** One stored value of the phone's own charge counter. */
data class CounterPoint(val level: Double, val chargeCounterUah: Int)

/** Change of the phone's charge counter over a session, positive in its direction. A cross-check, never a capacity. */
data class CounterDelta(val mah: Double, val mahPerPercent: Double?)

/** @param first and [last] are the outer samples of the session that have a counter value */
fun counterDelta(first: CounterPoint, last: CounterPoint, charging: Boolean): CounterDelta {
    val direction = if (charging) 1 else -1
    val mah = (last.chargeCounterUah - first.chargeCounterUah) / 1000.0 * direction
    return CounterDelta(mah, perPercent(mah, (last.level - first.level) * direction))
}

/**
 * Charge that moves the battery by one percent, per direction, as our own current integration measures it. The time
 * estimates divide a measured current by it, so both must come from the same sensor: never use the charge counter here.
 */
data class MahPerPercent(val charging: Double?, val discharging: Double?) {
    fun of(charging: Boolean): Double? = if (charging) this.charging else discharging
}

/** Falls back to the design capacity for a direction without measured sessions. */
fun mahPerPercent(sessions: List<ChargeOverSoc>, design: DesignCapacity?): MahPerPercent {
    val (charges, discharges) = sessions.partition { it.charging }
    fun measured(list: List<ChargeOverSoc>) =
        chargePerSoc(list, MIN_SOC_FOR_RATE)?.takeIf { it > 0 } ?: design?.let { it.mah / 100 }
    return MahPerPercent(measured(charges), measured(discharges))
}
