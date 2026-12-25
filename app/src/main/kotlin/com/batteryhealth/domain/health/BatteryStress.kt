package com.batteryhealth.domain.health

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/**
 * Relative internal resistance in mΩ from two consecutive samples, or null when they are not a valid pair.
 * Whole-volt voltage is rejected: one step would read as hundreds of mΩ.
 */
fun internalResistanceMohm(a: NormalizedReading, b: NormalizedReading): Double? {
    if (segmentMs(a, b) == null || !inResistanceWindow(a) || !inResistanceWindow(b)) return null
    if (a.voltage.lowPrecision || b.voltage.lowPrecision || a.voltage.scope != b.voltage.scope) return null
    val deltaMv = (b.voltage.millivolts ?: return null) - (a.voltage.millivolts ?: return null)
    val deltaMa = (b.currentMa ?: return null) - (a.currentMa ?: return null)
    if (abs(deltaMa) < 500) return null
    // More charge current must raise the voltage. Zero or the opposite is a stale or noisy reading.
    return (deltaMv / deltaMa * 1000).takeIf { it > 0 }
}

private fun inResistanceWindow(r: NormalizedReading): Boolean =
    r.socPercent != null && r.socPercent in 40.0..60.0 && r.tempC != null && r.tempC in 22.0..32.0

/** One median per calendar day, oldest first. Single pairs are noisy; a day's median is not. */
fun dailyMedians(samples: List<Pair<Long, Double>>, zone: ZoneId): List<Pair<LocalDate, Double>> =
    samples.groupBy({ Instant.ofEpochMilli(it.first).atZone(zone).toLocalDate() }, { it.second })
        .map { (day, values) -> day to median(values) }
        .sortedBy { it.first }

/** Habit statistics. Never part of SoH. */
data class WearStats(
    val chargingAbove35Ms: Long = 0,
    val chargingAbove40Ms: Long = 0,
    val above80SocMs: Long = 0,
) {
    /**
     * Adds the time between two consecutive samples. Time above 40 °C also counts as above 35 °C.
     *
     * shortcut: steps over 30 s are skipped, so high-SoC time in Doze is undercounted; allow longer steps for SoC
     * if the logged totals turn out too low.
     */
    fun plus(a: NormalizedReading, b: NormalizedReading): WearStats {
        val dt = segmentMs(a, b) ?: return this
        val chargingTemp = if (a.raw.status == ChargeStatus.CHARGING && b.raw.status == ChargeStatus.CHARGING) {
            mean(a.tempC, b.tempC)
        } else {
            null
        }
        val soc = mean(a.socPercent, b.socPercent)
        return WearStats(
            chargingAbove35Ms = chargingAbove35Ms + if (chargingTemp != null && chargingTemp > 35) dt else 0,
            chargingAbove40Ms = chargingAbove40Ms + if (chargingTemp != null && chargingTemp > 40) dt else 0,
            above80SocMs = above80SocMs + if (soc != null && soc > 80) dt else 0,
        )
    }

    private fun mean(a: Double?, b: Double?): Double? = if (a == null || b == null) null else (a + b) / 2
}
