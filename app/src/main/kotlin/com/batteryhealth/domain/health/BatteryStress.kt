package com.batteryhealth.domain.health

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
