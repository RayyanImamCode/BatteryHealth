package com.batteryhealth.domain.health

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/** Everything the notification, widget and live screens show. Positive current means charging. */
data class LiveStats(
    val socPercent: Double?,
    val charging: Boolean?,
    /** Pack current, as the sensor reports it. */
    val currentMa: Double?,
    val powerW: Double?,
    val voltageMv: Double?,
    /** Voltage is known only in whole volts, so voltage and power are approximate. */
    val approximate: Boolean,
    val tempC: Double?,
    val avgCurrentMa: Double? = null,
    val percentPerHour: Double? = null,
    val timeLeftMs: Long? = null,
    val sessionMah: Double? = null,
    val sessionMs: Long? = null,
    val screenOnMs: Long? = null,
    val screenOffMs: Long? = null,
    val healthPercent: Double? = null,
    val healthLowAccuracy: Boolean = true,
    /** Applies to [currentMa] and [avgCurrentMa]; see [NormalizedReading.packMultiplier]. */
    val packMultiplier: Double? = 1.0,
)

fun liveStats(
    reading: NormalizedReading,
    session: SessionSnapshot?,
    mahPerPercent: MahPerPercent?,
    health: HealthSummary?,
): LiveStats {
    val sign = if (session?.charging == false) -1 else 1
    val scale = session?.let { mahPerPercent?.of(it.charging) }
    val average = session?.let { percentPerHour(it, scale) }
    // A charge changes speed as it goes, so its average would mislead.
    val live = session?.takeIf { it.charging }?.let { livePercentPerHour(it, scale) }
    return LiveStats(
        socPercent = reading.socPercent,
        charging = session?.charging,
        currentMa = reading.currentMa,
        powerW = reading.powerW,
        voltageMv = reading.voltage.millivolts,
        approximate = reading.voltage.lowPrecision,
        tempC = reading.tempC,
        avgCurrentMa = session?.totals?.avgCurrentMa?.let { it * sign },
        percentPerHour = average?.let { it * sign },
        timeLeftMs = if (session != null && reading.socPercent != null) {
            timeLeftMs(reading.socPercent, session.charging, live ?: average)
        } else {
            null
        },
        sessionMah = session?.totals?.chargeMah,
        sessionMs = session?.totals?.durationMs,
        screenOnMs = session?.screenOn?.elapsedMs,
        screenOffMs = session?.screenOff?.elapsedMs,
        healthPercent = health?.sohCharge?.percent,
        healthLowAccuracy = health?.gate?.lowAccuracy ?: true,
        packMultiplier = reading.packMultiplier,
    )
}

enum class Metric(val label: String) {
    CURRENT_NOW("Now mA"),
    POWER("Power W"),
    TIME_LEFT("Est. time left"),
    AVG_CURRENT("Avg mA"),
    AVG_PERCENT_PER_HOUR("Avg %/h"),
    MAH_USED("mAh used"),
    TEMPERATURE("Temp °C"),
    VOLTAGE("Voltage V"),
    SOC("SoC %"),
    SESSION_TIMER("Session timer"),
    SCREEN_ON_OFF("Screen on/off"),
    HEALTH("Health %"),
}

/** Null when the value is not known yet. "~" marks an approximate value. */
fun formatMetric(metric: Metric, stats: LiveStats, compact: Boolean, decimals: Int): String? {
    val space = if (compact) "" else " "
    val about = if (stats.approximate) "~" else ""
    return when (metric) {
        Metric.CURRENT_NOW -> stats.currentMa?.let { currentLabel(it, stats.packMultiplier, compact) }
        Metric.POWER -> stats.powerW?.let { "$about${signed(it, decimals)}${space}W" }
        Metric.TIME_LEFT -> stats.timeLeftMs?.let {
            duration(it, compact) + if (compact) "" else if (stats.charging == true) " to full" else " left"
        }
        Metric.AVG_CURRENT -> stats.avgCurrentMa?.let { "avg " + currentLabel(it, stats.packMultiplier, compact) }
        Metric.AVG_PERCENT_PER_HOUR -> stats.percentPerHour?.let { "${signed(it, decimals)}$space%/h" }
        Metric.MAH_USED -> stats.sessionMah?.let {
            "${it.roundToLong()}${space}mAh" + if (compact) "" else if (stats.charging == true) " added" else " used"
        }
        Metric.TEMPERATURE -> stats.tempC?.let { "${number(it, decimals)}$space°C" }
        // One more decimal than the rest: tenths of a volt are too coarse for a Li-ion cell.
        Metric.VOLTAGE -> stats.voltageMv?.let {
            "$about${number(it / 1000, if (stats.approximate) 0 else decimals + 1)}${space}V"
        }
        Metric.SOC -> stats.socPercent?.let { "${number(it, 0)}%" }
        Metric.SESSION_TIMER -> stats.sessionMs?.let { (if (compact) "" else "Session ") + duration(it, compact) }
        Metric.SCREEN_ON_OFF -> if (stats.screenOnMs == null || stats.screenOffMs == null) {
            null
        } else if (compact) {
            "${duration(stats.screenOnMs, true)}/${duration(stats.screenOffMs, true)}"
        } else {
            "Screen on ${duration(stats.screenOnMs, false)}, off ${duration(stats.screenOffMs, false)}"
        }
        Metric.HEALTH -> stats.healthPercent?.let {
            val low = stats.healthLowAccuracy
            (if (compact) "H" else "Health ") + (if (low) "~" else "") + "${number(it, decimals)}%" +
                if (low && !compact) " (low data)" else ""
        }
    }
}

/**
 * A dual-cell pack that reports one cell shows the 1S equivalent, which matches the mAh figures and the design capacity.
 * Its label says so, because the sensor reads half of it. The space inside the brackets does not break the line.
 */
fun currentLabel(packMa: Double, multiplier: Double?, compact: Boolean = false): String = when (multiplier) {
    DUAL_CELL -> (packMa * DUAL_CELL).let {
        if (compact) "${signed(it, 0)}mA 1S" else "${signed(it, 0, grouped = true)} mA (1S\u00A0eq)"
    }
    // Without a usable voltage it is unknown whether the current has to be doubled.
    null -> signed(packMa, 0) + if (compact) "mA pack" else " mA pack"
    else -> signed(packMa, 0) + if (compact) "mA" else " mA"
}

/** What the sensor itself reads, for a dual-cell pack only. */
fun packCurrentDetail(packMa: Double, multiplier: Double?): String? =
    if (multiplier == DUAL_CELL) "${signed(packMa, 0)} mA pack · 2S" else null

private const val DUAL_CELL = 2.0

/** ROOT locale keeps the width the same on every phone, so the crop check stays valid. */
internal fun number(value: Double, decimals: Int, grouped: Boolean = false): String {
    val text = String.format(Locale.ROOT, "%${if (grouped) "," else ""}.${decimals}f", abs(value))
    return if (value < 0 && text.any { it in '1'..'9' }) "-$text" else text
}

internal fun signed(value: Double, decimals: Int, grouped: Boolean = false): String =
    number(value, decimals, grouped).let { text -> if (value > 0 && text.any { it in '1'..'9' }) "+$text" else text }

internal fun duration(ms: Long, compact: Boolean): String {
    val minutes = ms / 60_000
    return if (minutes < 60) "${minutes}m" else "${minutes / 60}h${if (compact) "" else " "}${minutes % 60}m"
}
