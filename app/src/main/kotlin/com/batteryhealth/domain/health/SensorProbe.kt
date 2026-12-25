package com.batteryhealth.domain.health

import kotlin.math.abs

/** What the onboarding probe has seen so far. Each count is a sample with a clear current in that state. */
data class ProbeResult(
    val chargingSamples: Int = 0,
    val dischargingSamples: Int = 0,
    val wrongSignSamples: Int = 0,
) {
    val sawCharging: Boolean get() = chargingSamples > 0
    val sawDischarging: Boolean get() = dischargingSamples > 0

    /**
     * Most samples contradict the status Android reports, so the sign is probably wrong. A few are normal: status
     * lags the current when a cable moves.
     */
    val signSuspicious: Boolean get() = wrongSignSamples * 2 > chargingSamples + dischargingSamples

    val confirmed: Boolean get() = sawCharging && sawDischarging && !signSuspicious

    fun plus(reading: NormalizedReading): ProbeResult {
        val current = reading.currentMa ?: return this
        // Near-zero readings say nothing about the sign.
        if (abs(current) < MIN_CLEAR_MA) return this
        return when (reading.raw.status) {
            ChargeStatus.CHARGING ->
                copy(chargingSamples = chargingSamples + 1, wrongSignSamples = wrongSignSamples + if (current < 0) 1 else 0)
            ChargeStatus.DISCHARGING ->
                copy(dischargingSamples = dischargingSamples + 1, wrongSignSamples = wrongSignSamples + if (current > 0) 1 else 0)
            else -> this
        }
    }

    private companion object {
        const val MIN_CLEAR_MA = 50.0
    }
}
