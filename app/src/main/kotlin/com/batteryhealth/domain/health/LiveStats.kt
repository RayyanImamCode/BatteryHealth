package com.batteryhealth.domain.health

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/** Everything the notification, widget and live screens show. Positive current means charging. */
data class LiveStats(
    val socPercent: Double?,
    val charging: Boolean?,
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
)

fun liveStats(
    reading: NormalizedReading,
    session: SessionSnapshot?,
    design: DesignCapacity?,
    health: HealthSummary?,
): LiveStats {
    val sign = if (session?.charging == false) -1 else 1
    val rate = session?.let { percentPerHour(it, design) }
    return LiveStats(
        socPercent = reading.socPercent,
        charging = session?.charging,
        currentMa = reading.currentMa,
        powerW = reading.powerW,
        voltageMv = reading.voltage.millivolts,
        approximate = reading.voltage.lowPrecision,
        tempC = reading.tempC,
        avgCurrentMa = session?.totals?.avgCurrentMa?.let { it * sign },
        percentPerHour = rate?.let { it * sign },
        timeLeftMs = if (session != null && reading.socPercent != null) {
            timeLeftMs(reading.socPercent, session.charging, rate)
        } else {
            null
        },
        sessionMah = session?.totals?.chargeMah,
        sessionMs = session?.totals?.durationMs,
        screenOnMs = session?.screenOn?.elapsedMs,
        screenOffMs = session?.screenOff?.elapsedMs,
        healthPercent = health?.sohCharge?.percent,
        healthLowAccuracy = health?.gate?.lowAccuracy ?: true,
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
        Metric.CURRENT_NOW -> stats.currentMa?.let { "${signed(it, 0)}${space}mA" }
        Metric.POWER -> stats.powerW?.let { "$about${signed(it, decimals)}${space}W" }
        Metric.TIME_LEFT -> stats.timeLeftMs?.let {
            duration(it, compact) + if (compact) "" else if (stats.charging == true) " to full" else " left"
        }
        Metric.AVG_CURRENT -> stats.avgCurrentMa?.let { "avg ${signed(it, 0)}${space}mA" }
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

/** ROOT locale keeps the width the same on every phone, so the crop check stays valid. */
internal fun number(value: Double, decimals: Int): String {
    val text = String.format(Locale.ROOT, "%.${decimals}f", abs(value))
    return if (value < 0 && text.any { it in '1'..'9' }) "-$text" else text
}

internal fun signed(value: Double, decimals: Int): String =
    number(value, decimals).let { text -> if (value > 0 && text.any { it in '1'..'9' }) "+$text" else text }

internal fun duration(ms: Long, compact: Boolean): String {
    val minutes = ms / 60_000
    return if (minutes < 60) "${minutes}m" else "${minutes / 60}h${if (compact) "" else " "}${minutes % 60}m"
}
