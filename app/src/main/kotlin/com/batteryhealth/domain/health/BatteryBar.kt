package com.batteryhealth.domain.health

enum class BatteryBand { RED, AMBER, GREEN }

fun batteryBand(socPercent: Double): BatteryBand = when {
    socPercent <= 20 -> BatteryBand.RED
    socPercent <= 50 -> BatteryBand.AMBER
    else -> BatteryBand.GREEN
}

/** How much of segment [index] is lit, 0..1. */
fun segmentFill(socPercent: Double, index: Int, segments: Int): Float =
    (socPercent / 100 * segments - index).coerceIn(0.0, 1.0).toFloat()
