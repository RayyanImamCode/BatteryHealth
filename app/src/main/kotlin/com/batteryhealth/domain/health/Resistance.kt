package com.batteryhealth.domain.health

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.floor

/**
 * Relative internal resistance of one cell in mΩ from two consecutive samples, or null when they are not a valid pair.
 *
 * In a 2S pack the same current flows through both cells, so delta V of one cell over delta I of the pack is one cell's
 * resistance. The 1S-equivalent current must never be used here: it would halve the result.
 * Whole-volt voltage is rejected: one step would read as hundreds of mΩ.
 */
fun internalResistanceMohm(a: NormalizedReading, b: NormalizedReading): Double? {
    if (segmentMs(a, b) == null || !usable(a) || !usable(b)) return null
    if (a.voltage.scope != b.voltage.scope || temperatureBucket(a.tempC!!) != temperatureBucket(b.tempC!!)) return null
    val cells = if (a.voltage.scope == VoltageScope.PACK) 2 else 1
    val deltaMv = ((b.voltage.millivolts ?: return null) - (a.voltage.millivolts ?: return null)) / cells
    val deltaMa = (b.currentMa ?: return null) - (a.currentMa ?: return null)
    if (abs(deltaMa) < MIN_JUMP_MA) return null
    // More charge current must raise the voltage. Zero or the opposite is a stale or noisy reading.
    return (deltaMv / deltaMa * 1000).takeIf { it > 0 }
}

private fun usable(r: NormalizedReading): Boolean =
    r.socPercent != null && r.socPercent in 20.0..80.0 && r.tempC != null && !r.voltage.lowPrecision &&
        // Current is read live but voltage can be minutes old. An old voltage belongs to another current.
        r.voltageSinceMs != null && r.raw.timestampMs - r.voltageSinceMs in 0..MAX_VOLTAGE_AGE_MS

private const val MIN_JUMP_MA = 500.0
private const val MAX_VOLTAGE_AGE_MS = 5_000L

/** Resistance depends strongly on temperature, so only values from the same 5 °C step are comparable. */
fun temperatureBucket(tempC: Double): Int = floor(tempC / BUCKET_C).toInt() * BUCKET_C

const val BUCKET_C = 5

data class ResistancePoint(val timestampMs: Long, val tempC: Double, val mohm: Double)

/** Daily medians at [bucketC] up to 5 °C above it, oldest first. */
data class ResistanceTrend(val bucketC: Int, val byDay: List<Pair<LocalDate, Double>>)

/** Uses the temperature step seen on the most days. Null without samples. */
fun resistanceTrend(points: List<ResistancePoint>, zone: ZoneId): ResistanceTrend? =
    points.groupBy { temperatureBucket(it.tempC) }
        .map { (bucket, list) -> ResistanceTrend(bucket, dailyMedians(list, zone)) }
        .maxByOrNull { it.byDay.size }

/** Single pairs are noisy; a day's median is not. */
private fun dailyMedians(points: List<ResistancePoint>, zone: ZoneId): List<Pair<LocalDate, Double>> =
    points.groupBy({ Instant.ofEpochMilli(it.timestampMs).atZone(zone).toLocalDate() }, { it.mohm })
        .map { (day, values) -> day to median(values) }
        .sortedBy { it.first }

/** The parts of a stored sample that show how often the voltage updates. */
data class VoltagePoint(val timestamp: Long, val voltageMv: Double?, val currentMa: Double?)

/** [medianUpdateMs] is null until the voltage changed twice without a gap in the samples. */
data class VoltageCadence(val medianUpdateMs: Long?, val jumps: Int, val staleJumps: Int) {
    /** The phone updates its voltage too rarely to pair it with a current jump. */
    val tooSlow: Boolean
        get() = (medianUpdateMs != null && medianUpdateMs > MAX_MEDIAN_UPDATE_MS) ||
            (jumps >= MIN_JUMPS && staleJumps > MAX_STALE_SHARE * jumps)

    private companion object {
        const val MAX_MEDIAN_UPDATE_MS = 30_000L
        const val MAX_STALE_SHARE = 0.8

        /** One or two stale jumps prove nothing. */
        const val MIN_JUMPS = 5
    }
}

/** @param points in time order */
fun voltageCadence(points: List<VoltagePoint>): VoltageCadence {
    val intervals = mutableListOf<Double>()
    var changedAt: Long? = null
    var jumps = 0
    var staleJumps = 0
    points.zipWithNext { a, b ->
        if (b.timestamp - a.timestamp !in 1..MAX_SEGMENT_MS || a.voltageMv == null || b.voltageMv == null) {
            changedAt = null
            return@zipWithNext
        }
        val changed = a.voltageMv != b.voltageMv
        if (a.currentMa != null && b.currentMa != null && abs(b.currentMa - a.currentMa) >= MIN_JUMP_MA) {
            jumps++
            if (!changed) staleJumps++
        }
        if (changed) {
            changedAt?.let { intervals += (b.timestamp - it).toDouble() }
            changedAt = b.timestamp
        }
    }
    return VoltageCadence(if (intervals.isEmpty()) null else median(intervals).toLong(), jumps, staleJumps)
}
