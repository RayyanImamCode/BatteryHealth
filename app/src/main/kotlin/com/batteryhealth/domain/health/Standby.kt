package com.batteryhealth.domain.health

/** The parts of a stored sample that show whether the phone was idle. */
data class ScreenPoint(val timestamp: Long, val level: Double, val status: ChargeStatus, val screenOn: Boolean)

/** One stretch of discharging in which the screen never came on. */
data class StandbySpan(val elapsedMs: Long, val socDrop: Double)

/**
 * Finds screen-off spans of at least an hour. Long steps between samples are fine, because the battery level needs no
 * sampling in between, and every screen change stores a sample.
 * @param points one discharge session in time order; across sessions the screen state in between is unknown
 */
fun standbySpans(points: List<ScreenPoint>): List<StandbySpan> {
    val spans = mutableListOf<StandbySpan>()
    var start: ScreenPoint? = null
    var end: ScreenPoint? = null
    fun close() {
        val from = start ?: return
        val elapsed = end!!.timestamp - from.timestamp
        if (elapsed >= MIN_SPAN_MS) spans += StandbySpan(elapsed, from.level - end!!.level)
        start = null
    }
    for (point in points) {
        val discharging = point.status == ChargeStatus.DISCHARGING
        // The sample that reports the screen coming on is also the end of the span.
        if (start != null && discharging) end = point
        if (!discharging || point.screenOn) {
            close()
        } else if (start == null) {
            start = point
            end = point
        }
    }
    close()
    return spans
}

/**
 * Screen-off drain as total drop over total time, or null until both add up to enough. A single span may show no
 * drop at all: leaving those out would make standby look worse than it is.
 */
fun standbyPercentPerHour(spans: List<StandbySpan>): Double? {
    val drop = spans.sumOf { it.socDrop }
    val elapsedMs = spans.sumOf { it.elapsedMs }
    return if (drop < MIN_TOTAL_DROP || elapsedMs < MIN_TOTAL_MS) null else drop * 3_600_000 / elapsedMs
}

private const val MIN_SPAN_MS = 3_600_000L

/** The level is a whole percent, so a smaller drop is mostly rounding. */
private const val MIN_TOTAL_DROP = 3.0
private const val MIN_TOTAL_MS = 6 * 3_600_000L
