package com.batteryhealth.domain.health

/** Longest step between two samples that still counts as continuous. */
const val MAX_SEGMENT_MS = 30_000L

private const val MS_PER_HOUR = 3_600_000.0

/** Time between samples, or null when the step is a dropout or the clock moved backwards. */
internal fun segmentMs(previous: NormalizedReading, current: NormalizedReading): Long? =
    (current.raw.timestampMs - previous.raw.timestampMs).takeIf { it in 1..MAX_SEGMENT_MS }

/** Charge, energy and SoC are positive in the session's own direction. */
data class SessionTotals(
    override val charging: Boolean,
    val durationMs: Long,
    /** Time with no usable charge measurement. */
    val gapMs: Long,
    /** Includes the dual-cell multiplier, so it compares directly with design capacity. */
    override val chargeMah: Double,
    val energyWh: Double,
    /** False when too much of the session had missing or whole-volt voltage. Then [energyWh] is only a rough value. */
    val energyReliable: Boolean,
    /** SoC change inside measured segments only, so charge lost in a gap does not make the battery look worn. */
    override val coveredSoc: Double,
    val peakW: Double?,
    val peakTempC: Double?,
    /** As the pack reports it, without the dual-cell multiplier. */
    val avgCurrentMa: Double?,
    /** Reached 100% but the system never reported FULL. */
    val saturationUnverified: Boolean,
) : ChargeOverSoc {
    val gapRatio: Double get() = if (durationMs == 0L) 0.0 else gapMs.toDouble() / durationMs

    val qualifiesForHealth: Boolean get() = charging && coveredSoc >= MIN_QUALIFYING_SOC && chargeMah > 0

    fun capacityEstimate(timestampMs: Long): CapacityEstimate? {
        if (!qualifiesForHealth) return null
        val fraction = coveredSoc / 100.0
        var weight = fraction * fraction
        if (gapRatio > MAX_CLEAN_GAP_RATIO) weight *= 1 - gapRatio
        if (saturationUnverified) weight *= UNVERIFIED_SATURATION_FACTOR
        return CapacityEstimate(
            timestampMs = timestampMs,
            capacityMah = chargeMah / fraction,
            energyWh = if (energyReliable && energyWh > 0) energyWh / fraction else null,
            weight = weight,
        )
    }

    companion object {
        const val MIN_QUALIFYING_SOC = 25.0
        const val MAX_CLEAN_GAP_RATIO = 0.05
        private const val UNVERIFIED_SATURATION_FACTOR = 0.5
    }
}

/** Trapezoidal charge and energy counter for one session. Call [add] in time order. */
class SessionIntegrator(private val charging: Boolean) {
    private val direction = if (charging) 1 else -1
    private var previous: NormalizedReading? = null
    private var durationMs = 0L
    private var gapMs = 0L
    private var unreliableEnergyMs = 0L
    private var chargeMah = 0.0
    private var packMah = 0.0
    private var energyWh = 0.0
    private var coveredSoc = 0.0
    private var peakW: Double? = null
    private var peakTempC: Double? = null
    private var reached100 = false
    private var reportedFull = false

    fun add(sample: NormalizedReading) {
        if (belongs(sample)) {
            sample.powerW?.let { peakW = maxOf(peakW ?: 0.0, it * direction) }
            if (charging) {
                if (sample.socPercent != null && sample.socPercent >= 100) reached100 = true
                if (sample.raw.status == ChargeStatus.FULL) reportedFull = true
            }
        }
        sample.tempC?.let { peakTempC = maxOf(peakTempC ?: it, it) }
        previous?.let { integrate(it, sample) }
        previous = sample
    }

    fun totals(): SessionTotals {
        val measuredMs = durationMs - gapMs
        return SessionTotals(
            charging = charging,
            durationMs = durationMs,
            gapMs = gapMs,
            chargeMah = chargeMah,
            energyWh = energyWh,
            energyReliable = measuredMs > 0 &&
                unreliableEnergyMs <= measuredMs * SessionTotals.MAX_CLEAN_GAP_RATIO,
            coveredSoc = coveredSoc,
            peakW = peakW,
            peakTempC = peakTempC,
            avgCurrentMa = if (measuredMs > 0) packMah * MS_PER_HOUR / measuredMs else null,
            saturationUnverified = reached100 && !reportedFull,
        )
    }

    private fun integrate(a: NormalizedReading, b: NormalizedReading) {
        val elapsed = (b.raw.timestampMs - a.raw.timestampMs).coerceAtLeast(0)
        durationMs += elapsed
        val dt = segmentMs(a, b)
        val chargeA = a.equivalentCurrentMa()
        val chargeB = b.equivalentCurrentMa()
        if (dt == null || !belongs(a) || !belongs(b) || chargeA == null || chargeB == null ||
            a.socPercent == null || b.socPercent == null
        ) {
            gapMs += elapsed
            return
        }
        val hours = direction * dt / MS_PER_HOUR
        chargeMah += (chargeA + chargeB) / 2 * hours
        packMah += (a.currentMa!! + b.currentMa!!) / 2 * hours
        coveredSoc += (b.socPercent - a.socPercent) * direction
        if (a.powerW != null && b.powerW != null) energyWh += (a.powerW + b.powerW) / 2 * hours
        if (a.powerW == null || b.powerW == null || a.voltage.lowPrecision || b.voltage.lowPrecision) {
            unreliableEnergyMs += dt
        }
    }

    private fun belongs(sample: NormalizedReading): Boolean = when (sample.raw.status) {
        ChargeStatus.CHARGING, ChargeStatus.FULL -> charging
        ChargeStatus.DISCHARGING -> !charging
        ChargeStatus.NOT_CHARGING, ChargeStatus.UNKNOWN -> false
    }

    private fun NormalizedReading.equivalentCurrentMa(): Double? =
        if (currentMa == null || packMultiplier == null) null else currentMa * packMultiplier
}
